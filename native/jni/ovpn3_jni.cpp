// JNI bridge between the FreeVPN Android app and the OpenVPN 3 core.
//
// The core revision in .native_build is header-only apart from
// client/ovpncli.cpp and openvpn/crypto/data_epoch.cpp, so this translation
// unit instantiates openvpn::Client::OpenVPNClient directly.
//
// ovpncli.cpp defines USE_TUN_BUILDER, so the client itself is the tun builder
// (cc.builder = this) as well as the event/log receiver. Every tun property
// and every core event therefore arrives here and is translated into a call on
// the Kotlin callback com.freevpn.vpn.Ovpn3Callback, which drives
// android.net.VpnService.
//
// Threading: connect() blocks and runs on a std::thread owned by the session,
// so event()/log()/socket_protect()/tun_builder_* are delivered on that worker
// thread and must attach to the JVM first. stop() is documented as callable
// from another thread.
//
// The TUN descriptor is owned by Kotlin (ParcelFileDescriptor): this file
// records the fd returned by tun_builder_establish() but never closes it, so
// the fd is closed exactly once by the service on every exit path.
//
// The published Base64 profile is decoded in Kotlin and fed to Config::content
// verbatim; nothing is written to disk.

#include <initializer_list>

#include <jni.h>

#include <atomic>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <utility>
#include <vector>

// The ClientAPI header lives in <openvpn3>/client, which CMake puts on the
// include path, so it is included as <ovpncli.hpp> (upstream's ovpncli.cpp
// includes it the same way, as "ovpncli.hpp").
#include <ovpncli.hpp>

namespace {

// The core's public API namespace is ClientAPI (ovpncli.hpp closes with
// "} // namespace ClientAPI"), not Client.
using openvpn::ClientAPI::AppCustomControlMessageEvent;
using openvpn::ClientAPI::Config;
using openvpn::ClientAPI::ConnectionInfo;
using openvpn::ClientAPI::EvalConfig;
using openvpn::ClientAPI::Event;
using openvpn::ClientAPI::ExternalPKICertRequest;
using openvpn::ClientAPI::ExternalPKISignRequest;
using openvpn::ClientAPI::LogInfo;
using openvpn::ClientAPI::OpenVPNClient;
using openvpn::ClientAPI::ProvideCreds;
using openvpn::ClientAPI::Status;

// Upper bound for a published profile; refuses absurd inputs.
constexpr long kMaxProfileSize = 512 * 1024;

JavaVM *jvm = nullptr;

// Attaches the calling thread to the JVM when it is not already attached.
// The connect() worker thread is unknown to JNI, so callbacks need this.
class Attach {
  public:
    Attach() {
        if (jvm == nullptr) return;
        JNIEnv *env = nullptr;
        if (jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) {
            env_ = env;
        } else if (jvm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
            env_ = env;
            detached_ = true;
        }
    }
    ~Attach() {
        if (detached_ && jvm != nullptr) jvm->DetachCurrentThread();
    }
    Attach(const Attach &) = delete;
    Attach &operator=(const Attach &) = delete;

    JNIEnv *env() const { return env_; }
    bool valid() const { return env_ != nullptr; }

  private:
    JNIEnv *env_ = nullptr;
    bool detached_ = false;
};

// Cached Kotlin callback object (strong global) and its method ids.
class Callbacks {
  public:
    Callbacks() = default;
    ~Callbacks() { release(); }
    Callbacks(const Callbacks &) = delete;
    Callbacks &operator=(const Callbacks &) = delete;
    // The destructor below suppresses the implicit move operations, so they
    // must be declared explicitly or returning/forwarding a Callbacks fails.
    // Move operations transfer ownership of the strong global ref; the source
    // is nullified so its destructor does not DeleteGlobalRef on a ref that
    // now belongs to the destination (double-delete would abort the process).
    Callbacks(Callbacks &&other) noexcept
        : cls(std::exchange(other.cls, nullptr)),
          on_event(std::exchange(other.on_event, nullptr)),
          on_log(std::exchange(other.on_log, nullptr)),
          on_tun_line(std::exchange(other.on_tun_line, nullptr)),
          establish_tun(std::exchange(other.establish_tun, nullptr)),
          protect_socket(std::exchange(other.protect_socket, nullptr)) {}
    Callbacks &operator=(Callbacks &&other) noexcept {
        if (this != &other) {
            release();
            cls = std::exchange(other.cls, nullptr);
            on_event = std::exchange(other.on_event, nullptr);
            on_log = std::exchange(other.on_log, nullptr);
            on_tun_line = std::exchange(other.on_tun_line, nullptr);
            establish_tun = std::exchange(other.establish_tun, nullptr);
            protect_socket = std::exchange(other.protect_socket, nullptr);
        }
        return *this;
    }

    // Called from JNI, where an env is already available.
    static Callbacks create(JNIEnv *env, jobject callback) {
        Callbacks c;
        if (env == nullptr || callback == nullptr) return c;
        jclass local = env->GetObjectClass(callback);
        if (local == nullptr) return c;
        // Method ids must be resolved from a jclass while it is alive; only the
        // strong reference survives past this call.
        c.on_event = env->GetMethodID(local, "onEvent",
                                      "(Ljava/lang/String;Ljava/lang/String;ZZ)V");
        c.on_log = env->GetMethodID(local, "onLog", "(Ljava/lang/String;)V");
        c.on_tun_line = env->GetMethodID(local, "onTunLine", "(Ljava/lang/String;)V");
        c.establish_tun = env->GetMethodID(local, "establishTun", "()I");
        c.protect_socket = env->GetMethodID(local, "protectSocket", "(I)Z");
        // Strong global ref to the callback *instance* (not its class), so
        // that NewLocalRef returns the instance on which the cached instance
        // method ids can be invoked. A ref to the class would make
        // CallVoidMethod dispatch on the wrong object. The strong ref keeps
        // the callback object alive for the session's lifetime; it is released
        // when the native session is destroyed.
        c.cls = env->NewGlobalRef(callback);
        env->DeleteLocalRef(local);
        return c;
    }

    /** True when the callback object and its event method resolved. */
    bool bound() const { return cls != nullptr && on_event != nullptr; }

    void event(const std::string &name, const std::string &info, bool error, bool fatal) {
        if (on_event == nullptr) return;
        Attach a;
        if (!a.valid()) return;
        jobject obj = local();
        if (obj == nullptr) return;
        jstring n = a.env()->NewStringUTF(name.c_str());
        jstring i = a.env()->NewStringUTF(info.c_str());
        a.env()->CallVoidMethod(obj, on_event, n, i,
                                error ? JNI_TRUE : JNI_FALSE,
                                fatal ? JNI_TRUE : JNI_FALSE);
        clear(a.env(), n, i, obj);
    }

    void log(const std::string &text) {
        if (on_log == nullptr) return;
        Attach a;
        if (!a.valid()) return;
        jobject obj = local();
        if (obj == nullptr) return;
        jstring t = a.env()->NewStringUTF(text.c_str());
        a.env()->CallVoidMethod(obj, on_log, t);
        clear(a.env(), t, obj);
    }

    // Dependency-free tun property protocol (HAVE_JSON is undefined here).
    void tunLine(const std::string &line) {
        if (on_tun_line == nullptr) return;
        Attach a;
        if (!a.valid()) return;
        jobject obj = local();
        if (obj == nullptr) return;
        jstring l = a.env()->NewStringUTF(line.c_str());
        a.env()->CallVoidMethod(obj, on_tun_line, l);
        clear(a.env(), l, obj);
    }

    // Asks Kotlin to open the tun fd; -1 when it is unavailable.
    int establishTun() {
        if (establish_tun == nullptr) return -1;
        Attach a;
        if (!a.valid()) return -1;
        jobject obj = local();
        if (obj == nullptr) return -1;
        jint fd = a.env()->CallIntMethod(obj, establish_tun);
        clear(a.env(), obj);
        if (a.env()->ExceptionCheck()) {
            a.env()->ExceptionClear();
            return -1;
        }
        return fd;
    }

    // Excludes a transport socket from the tunnel; true means unprotected.
    bool protectSocket(int fd) {
        if (protect_socket == nullptr) return true;
        Attach a;
        if (!a.valid()) return true;
        jobject obj = local();
        if (obj == nullptr) return true;
        jboolean ok = a.env()->CallBooleanMethod(obj, protect_socket, static_cast<jint>(fd));
        clear(a.env(), obj);
        if (a.env()->ExceptionCheck()) {
            a.env()->ExceptionClear();
            return true; // never fail the connection over a protect error
        }
        return ok == JNI_TRUE;
    }

  private:
    jobject cls = nullptr;
    jmethodID on_event = nullptr;
    jmethodID on_log = nullptr;
    jmethodID on_tun_line = nullptr;
    jmethodID establish_tun = nullptr;
    jmethodID protect_socket = nullptr;

    jobject local() {
        Attach a;
        if (!a.valid() || cls == nullptr) return nullptr;
        return a.env()->NewLocalRef(cls);
    }

    // Mixed JNI pointer types (jstring/jobject) do not convert to each other,
    // so deletion is variadic rather than fixed-arity.
    template <typename... Args>
    void clear(JNIEnv *env, Args... refs) {
        if (env == nullptr) return;
        (void)std::initializer_list<int>{(env->DeleteLocalRef(refs), 0)...};
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    void release() {
        if (cls == nullptr || jvm == nullptr) return;
        Attach a;
        if (!a.valid()) return;
        jobject old = cls;
        cls = nullptr; // Nullify before delete so a double-release is a no-op.
        a.env()->DeleteGlobalRef(old);
    }
};

// OpenVPNClient subclass: tun builder, event receiver and log receiver.
// OpenVPNClient only implements sign(); pause_on_connection_timeout(),
// event(), acc_event() and log() are pure virtual, so they must be provided.
class JniClient : public OpenVPNClient {
  public:
    explicit JniClient(Callbacks callbacks) : cb(std::move(callbacks)) {}

    // ---- LogReceiver
    void log(const LogInfo &info) override { cb.log(info.text); }

    // ---- events, delivered on the connect() worker thread
    void event(const Event &e) override {
        cb.event(e.name, e.info, e.error, e.fatal);
        // CONNECTED is the first point at which negotiated values exist, so
        // publish them here; connect() only returns at disconnect.
        if (e.name == "CONNECTED") publish_connection_info(connection_info());
    }

    void acc_event(const AppCustomControlMessageEvent &e) override {
        cb.event("ACC_EVENT", e.protocol + "|" + e.payload, false, false);
    }

    // External PKI is not used by this app (profiles are self-contained), but
    // both are pure virtual, so they must be overridden to stay instantiable.
    void external_pki_cert_request(ExternalPKICertRequest &req) override {
        (void)req;
        cb.event("EXTERNAL_PKI_UNSUPPORTED", "cert request", true, false);
    }

    void external_pki_sign_request(ExternalPKISignRequest &req) override {
        (void)req;
        cb.event("EXTERNAL_PKI_UNSUPPORTED", "sign request", true, false);
    }

    // No pause-and-wait on timeout: report the timeout and disconnect.
    bool pause_on_connection_timeout() override { return false; }

    // Transport sockets must be excluded from the tunnel. POSIX
    // openvpn_io::detail::socket_type is a plain int fd, so no conversion.
    bool socket_protect(openvpn_io::detail::socket_type socket,
                        std::string remote, bool ipv6) override {
        (void)remote;
        (void)ipv6;
        return cb.protectSocket(static_cast<int>(socket));
    }

    // ---- tun builder. USE_TUN_BUILDER makes this object the builder, and
    // almost every TunBuilderBase default returns false, so each property the
    // profile requires must be answered with true. Properties are published to
    // Kotlin as a flat line protocol; the Kotlin side applies them to
    // VpnService.Builder and opens the fd inside establishTun().
    bool tun_builder_new() override { return true; }

    bool tun_builder_set_remote_address(const std::string &address, bool ipv6) override {
        cb.tunLine("remote " + address + " ipv6 " + (ipv6 ? "1" : "0"));
        return true;
    }

    bool tun_builder_add_address(const std::string &address, int prefix_length,
                                 const std::string &gateway, bool ipv6, bool net30) override {
        cb.tunLine("address " + address + "/" + std::to_string(prefix_length) +
                   " gw " + gateway + " ipv6 " + (ipv6 ? "1" : "0") +
                   " net30 " + (net30 ? "1" : "0"));
        return true;
    }

    bool tun_builder_set_route_metric_default(int metric) override {
        cb.tunLine("route_metric " + std::to_string(metric));
        return true;
    }

    bool tun_builder_add_route(const std::string &address, int prefix_length,
                               int metric, bool ipv6) override {
        cb.tunLine("route " + address + "/" + std::to_string(prefix_length) +
                   " metric " + std::to_string(metric) + " ipv6 " + (ipv6 ? "1" : "0"));
        return true;
    }

    bool tun_builder_exclude_route(const std::string &address, int prefix_length,
                                   int metric, bool ipv6) override {
        cb.tunLine("exclude_route " + address + "/" + std::to_string(prefix_length) +
                   " metric " + std::to_string(metric) + " ipv6 " + (ipv6 ? "1" : "0"));
        return true;
    }

    bool tun_builder_reroute_gw(bool ipv4, bool ipv6, unsigned int flags) override {
        cb.tunLine(std::string("reroute_gw ipv4 ") + (ipv4 ? "1" : "0") +
                   " ipv6 " + (ipv6 ? "1" : "0") +
                   " flags " + std::to_string(flags));
        return true;
    }

    bool tun_builder_set_mtu(int mtu) override {
        cb.tunLine("mtu " + std::to_string(mtu));
        return true;
    }

    bool tun_builder_set_session_name(const std::string &name) override {
        cb.tunLine("session_name " + name);
        return true;
    }

    bool tun_builder_set_allow_family(int af, bool allow) override {
        cb.tunLine("allow_family " + std::to_string(af) + " allow " + (allow ? "1" : "0"));
        return true;
    }

    bool tun_builder_set_allow_local_dns(bool allow) override {
        cb.tunLine(std::string("allow_local_dns ") + (allow ? "1" : "0"));
        return true;
    }

    bool tun_builder_set_dns_options(const openvpn::DnsOptions &dns) override {
        std::string servers;
        for (const auto &[priority, server] : dns.servers) {
            for (const auto &a : server.addresses) {
                if (!servers.empty()) servers += ',';
                servers += a.address;
            }
        }
        std::string domains;
        for (const auto &d : dns.search_domains) {
            if (!domains.empty()) domains += ',';
            domains += d.domain;
        }
        // Empty groups are omitted instead of emitted blank: the Kotlin parser
        // reads the token following the key, so a blank "servers" would make it
        // read "domains" as a server address.
        std::string line = "dns";
        if (!servers.empty()) line += " servers " + servers;
        if (!domains.empty()) line += " domains " + domains;
        cb.tunLine(line);
        return true;
    }

    // Called last. Kotlin opens the fd here; the returned fd is recorded but
    // never closed by this file, so the service closes it exactly once.
    int tun_builder_establish() override { return cb.establishTun(); }

    // Android reuses the tun fd only when nothing changed; keep it simple and
    // rebuild the descriptor on every session instead.
    bool tun_builder_persist() override { return false; }

    std::vector<std::string> tun_builder_get_local_networks(bool) override { return {}; }

    void tun_builder_establish_lite() override {}

    // Nothing to release: the descriptor belongs to Kotlin, not to the core.
    void tun_builder_teardown(bool) override {}

    // Negotiated values published once after CONNECTED; display only.
    void publish_connection_info(const ConnectionInfo &ci) {
        cb.event("CONNECTION_INFO",
                 "ip4=" + ci.vpnIp4 + " ip6=" + ci.vpnIp6 + " gw4=" + ci.gw4 +
                 " gw6=" + ci.gw6 + " mtu=" + ci.vpnMtu + " tun=" + ci.tunName +
                 " user=" + ci.user + " server=" + ci.serverHost + ":" + ci.serverPort,
                 false, false);
    }

  private:
    Callbacks cb;
};

// ---- sessions ------------------------------------------------------------

// Each session owns one client plus the worker thread running the blocking
// connect(). Sessions are keyed by a jlong handle handed to Kotlin.
struct Session {
    std::unique_ptr<JniClient> client;
    std::thread worker;
    std::atomic<bool> stopping{false};
};

std::mutex registry_mutex;
std::map<jlong, std::unique_ptr<Session>> sessions;
jlong next_handle = 1;

std::string jstring_to_string(JNIEnv *env, jstring js) {
    if (env == nullptr || js == nullptr) return {};
    const char *chars = env->GetStringUTFChars(js, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(js, chars);
    return out;
}

void report_event(JniClient &c, const std::string &name, const std::string &info,
                  bool error, bool fatal) {
    Event e{}; // braces: value-init, the bool members have no default initialiser
    e.error = error;
    e.fatal = fatal;
    e.name = name;
    e.info = info;
    c.event(e);
}

// Runs on the session worker thread: eval, credentials, then the blocking
// connect(). The decoded profile is fed to Config::content verbatim, so no
// profile ever touches disk.
void run_session(Session &s, const std::string &content, const std::string &username,
                 const std::string &password) {
    JniClient &c = *s.client;

    Config config;
    config.content = content;
    const EvalConfig eval = c.eval_config(config);
    if (eval.error) {
        report_event(c, "PROFILE_REJECTED", eval.message, true, true);
        return;
    }

    if (!eval.autologin) {
        ProvideCreds creds;
        creds.username = username;
        creds.password = password;
        const Status st = c.provide_creds(creds);
        if (st.error) {
            report_event(c, st.status.empty() ? "CREDS_FAILED" : st.status,
                         st.message, true, true);
            return;
        }
    }

    const Status st = c.connect();
    if (s.stopping) return; // torn down while connecting; nothing to publish

    if (st.error) {
        report_event(c, st.status.empty() ? "CONNECT_FAILED" : st.status,
                     st.message, true, true);
        return;
    }

    // Connection info was already published by event() on CONNECTED; Kotlin can
    // also poll it through nativeConnectionInfo(handle).
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    jvm = vm;
    return JNI_VERSION_1_6;
}

// jlong nativeCreate(jobject callback)
extern "C" JNIEXPORT jlong JNICALL
Java_com_freevpn_vpn_Ovpn3Engine_nativeCreate(JNIEnv *env, jclass, jobject callback) {
    Callbacks cb = Callbacks::create(env, callback);
    if (!cb.bound()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        jclass ex = env->FindClass("java/lang/IllegalStateException");
        if (ex != nullptr)
            env->ThrowNew(ex, "Ovpn3Callback methods could not be resolved");
        return -1;
    }
    auto session = std::make_unique<Session>();
    session->client = std::make_unique<JniClient>(std::move(cb));

    std::lock_guard<std::mutex> lock(registry_mutex);
    const jlong handle = next_handle++;
    sessions.emplace(handle, std::move(session));
    return handle;
}

// nativeStart(handle, configContent, username, password)
extern "C" JNIEXPORT void JNICALL
Java_com_freevpn_vpn_Ovpn3Engine_nativeStart(JNIEnv *env, jclass, jlong handle,
                                             jstring config_content,
                                             jstring username, jstring password) {
    const std::string content = jstring_to_string(env, config_content);
    const std::string user = jstring_to_string(env, username);
    const std::string pass = jstring_to_string(env, password);

    std::lock_guard<std::mutex> lock(registry_mutex);
    auto it = sessions.find(handle);
    if (it == sessions.end()) return; // session already destroyed: nothing to report
    Session *s = it->second.get();
    // A refused start must never be silent: the service would otherwise sit in
    // CONNECTING forever. Report a fatal error event instead; the callback only
    // posts to the main thread, so it cannot re-enter the registry here.
    if (content.empty() || static_cast<long>(content.size()) > kMaxProfileSize) {
        report_event(*s->client, "PROFILE_REJECTED",
                     "profile is empty or exceeds the allowed size", true, true);
        return;
    }
    if (s->worker.joinable()) return; // already started; duplicate ignored
    s->worker = std::thread([s, content, user, pass] { run_session(*s, content, user, pass); });
}

// nativeStop(handle): asynchronous, safe from any thread.
extern "C" JNIEXPORT void JNICALL
Java_com_freevpn_vpn_Ovpn3Engine_nativeStop(JNIEnv *, jclass, jlong handle) {
    std::lock_guard<std::mutex> lock(registry_mutex);
    auto it = sessions.find(handle);
    if (it == sessions.end()) return;
    it->second->stopping = true;
    it->second->client->stop();
}

// nativeDestroy(handle): stop, join the worker, then destroy the client.
extern "C" JNIEXPORT void JNICALL
Java_com_freevpn_vpn_Ovpn3Engine_nativeDestroy(JNIEnv *, jclass, jlong handle) {
    std::unique_ptr<Session> session;
    {
        std::lock_guard<std::mutex> lock(registry_mutex);
        auto it = sessions.find(handle);
        if (it == sessions.end()) return;
        session = std::move(it->second);
        sessions.erase(it);
    }
    session->stopping = true;
    session->client->stop();
    if (session->worker.joinable()) session->worker.join();
}

// nativeConnectionInfo(handle): negotiated values, "" when unavailable.
extern "C" JNIEXPORT jstring JNICALL
Java_com_freevpn_vpn_Ovpn3Engine_nativeConnectionInfo(JNIEnv *env, jclass, jlong handle) {
    std::lock_guard<std::mutex> lock(registry_mutex);
    auto it = sessions.find(handle);
    if (it == sessions.end()) return env->NewStringUTF("");
    const ConnectionInfo ci = it->second->client->connection_info();
    if (!ci.defined) return env->NewStringUTF("");
    return env->NewStringUTF(("ip4=" + ci.vpnIp4 + " gw4=" + ci.gw4 +
                              " mtu=" + ci.vpnMtu + " tun=" + ci.tunName).c_str());
}