package com.freevpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.freevpn.R
import com.freevpn.data.VpnRepositories
import com.freevpn.data.model.ConnectionStatus
import com.freevpn.data.vpn.ConfigPreparationStatus
import com.freevpn.data.vpn.OpenvpnConfigPreparer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * VPN service for FreeVPN, backed by the native OpenVPN 3 core.
 *
 * Lifecycle:
 *  - decodes and inspects the published Base64 profile before any native call,
 *    so unusable configuration never reaches the engine,
 *  - creates a session ([Ovpn3Engine.create]) bound to an [OvpnTunnel], which
 *    owns the tun descriptor and maps the core's tun lines onto
 *    [VpnService.Builder],
 *  - publishes CONNECTED only from the core's CONNECTION_INFO event: starting
 *    is asynchronous, so nothing here assumes the tunnel came up,
 *  - refuses duplicate starts through [VpnStatusRegistry] and never auto-restarts
 *    (START_NOT_STICKY): a killed session stays down until asked for again.
 *
 * Retries (bounded, Kotlin-side only -- the native callback ABI is frozen):
 *  - at most [RetryPolicy.MAX_ATTEMPTS] attempts per connect command, each
 *    bounded by [RetryPolicy.CONNECT_TIMEOUT_MILLIS] and separated by
 *    [RetryPolicy.RETRY_DELAY_MILLIS], so a hung handshake can never leave the
 *    UI in CONNECTING forever,
 *  - only server-attributable failures are retried ([RetryPolicy.isRetryable]):
 *    a rejected profile or refused credentials do not improve by retrying and
 *    are reported immediately,
 *  - the next attempt is chosen from the repository's ranked published list, so
 *    a server that keeps failing is deprioritised rather than hammered, and the
 *    first attempt is always the server the user selected,
 *  - a user disconnect cancels the retry loop immediately ([RetryController]),
 *  - every attempt starts from a clean state: the previous session and its tun
 *    descriptor are fully destroyed before the next session is created, and the
 *    attempt count is published for the UI through [ConnectionAttempts].
 *
 * Cleanup: the native session is destroyed and the tun descriptor is closed
 * exactly once, off the main thread, in every exit path (disconnect, engine
 * failure, exhausted retries, unknown command, onDestroy). A core that
 * tight-loops failing TUN writes is detected through the tunnel's log stream
 * and answered with one best-effort teardown per session
 * ([handleTunWriteStuck]); its KDoc records the app-level ceiling.
 */
class FreeVpnService : VpnService() {

    private val registry = VpnStatus.registry
    private val attempts = ConnectionAttempts.registry
    private val mainThread = Handler(Looper.getMainLooper())

    /**
     * One native session: its handle, the tun owner it was created with, and the
     * outcome the connect loop is waiting for. Null between attempts and after
     * teardown, so no exit path can destroy a session twice.
     */
    private val sessionLock = Any()

    @Volatile
    private var session: Session? = null

    /**
     * Country shown in the connected notification. Updated when a retry lands on
     * another server, so the disclosure always describes the live tunnel.
     */
    private var serverCountry: String? = null

    /** Attempt bookkeeping for the command currently running; reset on every new
     *  CONNECT, so a fresh request starts from zero attempts. */
    private val retryController = RetryController()

    /** Worker scope for the connect command: config preparation, native calls,
     *  ranking and the retry pause all run here, never on the UI thread. */
    private val connectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectJob: Job? = null

    /** True once a CONNECTED session is deliberately left running; the command's
     *  unwinding must then not destroy it. Cleared on disconnect, so a
     *  stuck-TUN report for the session just released is not read as live. */
    private var sessionLeftRunning = false

    /**
     * Commands accepted so far. A teardown belongs to the command that started
     * it: a newer CONNECT takes this service over while an older teardown is
     * still running, and stopping the service then would kill the tunnel that
     * the newer command established.
     */
    private var commandGeneration = 0

    /**
     * Releases a held session exactly once, native core first and tun descriptor
     * second. The order is what keeps the core from writing into a descriptor
     * that has already been released.
     */
    private val sessionTeardown = SessionTeardown { handle -> Ovpn3Engine.destroy(handle) }

    /** Daemon executor absorbing the blocking teardown of a stuck session:
      *  destroy() joins the core's worker, which a wedged worker never leaves,
      *  so that join must never run on the caller's thread. */
    private val stuckTeardownExecutor: ExecutorService =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "freevpn-tun-stuck-teardown").apply { isDaemon = true }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (VpnServiceCommands.commandFor(intent?.action)) {
            VpnCommand.CONNECT -> handleConnect(intent)
            VpnCommand.DISCONNECT -> handleDisconnect()
            VpnCommand.NONE -> abandonStart()
        }
        // No automatic redelivery: an unexpectedly killed tunnel stays down.
        return START_NOT_STICKY
    }

    private fun handleConnect(intent: Intent?) {
        serverCountry = intent?.getStringExtra(VpnServiceCommands.EXTRA_SERVER_COUNTRY)
        val serverId = intent?.getStringExtra(VpnServiceCommands.EXTRA_SERVER_ID)
        val serverName = intent?.getStringExtra(VpnServiceCommands.EXTRA_SERVER_NAME)
        val configBase64 = intent?.getStringExtra(VpnServiceCommands.EXTRA_SERVER_CONFIG_BASE64)

        if (!registry.tryBeginConnecting()) {
            // Duplicate start: keep the running session, drop the redundant one.
            if (session != null) return
            abandonStart()
            return
        }

        // A new command replaces whatever an earlier one is still winding down,
        // and its attempts start from zero.
        connectJob?.cancel()
        retryController.reset()
        attempts.reset()
        sessionLeftRunning = false
        // This command supersedes anything still winding down, so a teardown
        // started by an earlier command must not stop this service.
        commandGeneration++

        promoteToForeground(buildNotification(ConnectionStatus.CONNECTING))
        connectJob = connectScope.launch {
            runConnectCommand(ServerCandidate(serverId, serverName, serverCountry, configBase64))
        }
    }

    /**
     * Runs one connect command to completion: bounded attempts, ranked retry
     * candidates, and exactly one published end state.
     */
    private suspend fun runConnectCommand(requested: ServerCandidate) {
        // The published profile is decoded and inspected in memory before the
        // engine is touched: unusable configuration never reaches native code.
        val prepared = OpenvpnConfigPreparer.prepare(requested.configuration)
        val configuration = prepared.configuration?.takeIf { it.isNotBlank() }
        if (prepared.status !is ConfigPreparationStatus.Available || configuration == null) {
            val reason = when (val status = prepared.status) {
                is ConfigPreparationStatus.Invalid -> status.reason
                is ConfigPreparationStatus.Unsupported -> status.reason
                ConfigPreparationStatus.Missing -> "No OpenVPN configuration was published for this server."
                ConfigPreparationStatus.Available -> "The published configuration could not be used."
            }
            Log.w(TAG, "Refusing to connect: $reason")
            // A server with no usable profile is the server's own fault: record it
            // (best effort) and end the command without touching the engine.
            recordFailure(requested, reason)
            attempts.publish(retryController.attempts, reason)
            registry.publish(ConnectionStatus.ERROR)
            abandonStart()
            return
        }

        // The engine consumes the decoded profile, never the published Base64,
        // so every attempt candidate carries the decoded configuration.
        val active = requested.copy(configuration = configuration)

        var lastReason: String? = null
        try {
            while (!retryController.isUserDisconnectRequested()) {
                val candidate = selectCandidate(active)
                if (candidate == null) break
                retryController.markAttempt(candidate.id)
                serverCountry = candidate.country
                attempts.publish(retryController.attempts, lastReason)
                Log.d(
                    TAG,
                    "Attempt ${retryController.attempts}/${RetryPolicy.MAX_ATTEMPTS} on " +
                        "'${candidate.displayName ?: candidate.id}' (${candidate.country ?: "unknown country"})",
                )
                val retrying = retryController.attempts > 1
                promoteToForeground(buildNotification(ConnectionStatus.CONNECTING, retrying))

                when (val outcome = connectOnce(candidate)) {
                    AttemptOutcome.Connected -> {
                        recordSuccess(candidate.id)
                        sessionLeftRunning = true
                        return
                    }
                    is AttemptOutcome.Failed -> {
                        lastReason = outcome.reason
                        attempts.publish(retryController.attempts, lastReason)
                        if (RetryPolicy.isServerAttributable(outcome.failure)) recordFailure(candidate, lastReason)
                        // Full cleanup before the next attempt: the previous session
                        // and its descriptor are gone before a new one is created.
                        teardownAttempt(takeSession())
                        if (!RetryPolicy.isRetryable(outcome.failure)) break
                    }
                    AttemptOutcome.Cancelled -> return // user disconnect: stop, no retry
                }
                if (!canContinue(retryController)) break
                delay(RetryPolicy.RETRY_DELAY_MILLIS)
            }
        } finally {
            // Ends the command owning whatever session it still holds; a connected
            // session is left running, so it is only destroyed on that path.
            if (!sessionLeftRunning) teardownAttempt(takeSession())
        }

        // Attempts exhausted, nothing eligible left, or a non-retryable failure.
        attempts.publish(retryController.attempts, lastReason)
        registry.publish(ConnectionStatus.ERROR)
        promoteToForeground(buildNotification(ConnectionStatus.ERROR))
        abandonStart()
    }

    /** Whether another attempt may start: under the attempt limit and not cancelled. */
    private fun canContinue(retryController: RetryController): Boolean =
        !retryController.isUserDisconnectRequested() &&
            retryController.attempts < RetryPolicy.MAX_ATTEMPTS

    /**
     * The server the next attempt should try.
     *
     * The first attempt is always the server the user selected: substituting a
     * different one silently would contradict the "never replace the selection"
     * rule the rest of the app enforces. Later attempts come from the repository's
     * ranked published list, skipping servers this command already tried, servers
     * whose attempt budget is spent, and servers with no usable profile. Null ends
     * the command.
     */
    private suspend fun selectCandidate(requested: ServerCandidate): ServerCandidate? {
        if (retryController.attempts == 0) return requested
        val repository = VpnRepositories.current() ?: return null
        for (server in repository.rankedCandidates(retryController.triedServerIds())) {
            if (server.id.isBlank()) continue
            val configuration = usableConfiguration(server.openvpnConfigBase64) ?: continue
            if (!retryController.canAttempt(server.id)) continue
            return ServerCandidate(server.id, server.displayName, server.country, configuration)
        }
        return null
    }

    /** A retry candidate's published profile, or null when it cannot be used. */
    private fun usableConfiguration(configBase64: String?): String? {
        val prepared = OpenvpnConfigPreparer.prepare(configBase64)
        if (prepared.status !is ConfigPreparationStatus.Available) return null
        return prepared.configuration?.takeIf { it.isNotBlank() }
    }

    /**
     * One attempt against one server. It resolves with the outcome the core
     * reported, or fails on [RetryPolicy.CONNECT_TIMEOUT_MILLIS] when the
     * handshake never completes, so a silent core cannot hang the command.
     */
    private suspend fun connectOnce(candidate: ServerCandidate): AttemptOutcome {
        val tunnel = OvpnTunnel(this)
        tunnel.onLog = { text -> Log.d(TAG, text) }
        tunnel.onEvent = { name, info, error, _ -> handleEngineEvent(name, info, error) }

        val sessionHandle = runCatching { Ovpn3Engine.create(tunnel) }.getOrDefault(0L)
        if (sessionHandle <= 0L) {
            Log.e(TAG, "Native OpenVPN 3 core unavailable")
            tunnel.close()
            return AttemptOutcome.Failed(ConnectFailure.NATIVE_UNAVAILABLE, "Native OpenVPN 3 core unavailable")
        }
        val created = Session(sessionHandle, tunnel, CompletableDeferred())
        useSession(created)

        // The tunnel reports the core's tight TUN-write error loop from its own
        // worker thread; the handler must never block that thread.
        tunnel.onTunWriteStuck = { handleTunWriteStuck(created) }

        // connect() runs on the core's worker thread; the CONNECTED state is
        // published from the CONNECTION_INFO event, never assumed here.
        Ovpn3Engine.start(sessionHandle, candidate.configuration.orEmpty(), "", "")

        return withTimeoutOrNull(RetryPolicy.CONNECT_TIMEOUT_MILLIS) { session?.outcome?.await() }
            ?: AttemptOutcome.Failed(ConnectFailure.CONNECTION_FAILED, "Connection attempt timed out")
    }

    /** Records a server failure; storage problems never break the connect command. */
    private suspend fun recordFailure(candidate: ServerCandidate?, reason: String) {
        val id = candidate?.id
        if (id.isNullOrBlank()) return
        runCatching { VpnRepositories.current()?.recordFailure(id, reason) }
    }

    /** Clears a server's recorded failures once its session is up. */
    private suspend fun recordSuccess(serverId: String?) {
        if (serverId.isNullOrBlank()) return
        runCatching { VpnRepositories.current()?.recordSuccess(serverId) }
    }

    /**
     * Core events, delivered on the worker thread. They resolve the attempt in
     * flight rather than publishing state directly: the command loop owns the
     * published status, so an error can be retried instead of ending the command.
     */
    private fun handleEngineEvent(name: String, info: String, error: Boolean) {
        val running = session
        when {
            name == EVENT_CONNECTION_INFO -> {
                Log.d(TAG, "Connection CONNECTED (hasDnsServer=${running?.tunnel?.hasDnsServer == true})")
                registry.publish(ConnectionStatus.CONNECTED)
                runOnMain { promoteToForeground(buildNotification(ConnectionStatus.CONNECTED)) }
                running?.outcome?.complete(AttemptOutcome.Connected)
            }
            error -> {
                val reason = "$name: $info"
                Log.w(TAG, "Engine error ($reason)")
                if (running == null) {
                    // Stray error with no attempt in flight: nothing left to retry.
                    registry.publish(ConnectionStatus.ERROR)
                    runOnMain { abandonStart() }
                    return
                }
                // A late failure on a session nobody is waiting for (it was already
                // reported as connected): report the loss and tear it down before the
                // service is stopped, so the tunnel and its descriptor are released
                // and the VPN network is not left registered past the service's death.
                if (!running.outcome.complete(AttemptOutcome.Failed(classifyFailure(name), reason))) {
                    sessionLeftRunning = false
                    registry.publish(ConnectionStatus.ERROR)
                    // Tear the session this event belongs to, not whichever session
                    // happens to be held: a newer command may already own one.
                    stopAndTearDown(running)
                }
            }
            else -> Unit // informational: peer or transport notices need no state change
        }
    }

    /**
     * Maps the core's event names onto this app's failure classes.
     *
     * PROFILE_REJECTED is the core refusing the published profile and
     * CREDS_FAILED is the handshake refusing this server's credentials or
     * certificate material: neither improves by trying again, so both are
     * reported immediately. Anything else reported as an error (peer refused,
     * transport failure, a timeout) may succeed against another server.
     */
    private fun classifyFailure(name: String): ConnectFailure = when (name) {
        EVENT_PROFILE_REJECTED -> ConnectFailure.INVALID_CONFIG
        EVENT_CREDS_FAILED -> ConnectFailure.AUTH_FAILED
        else -> ConnectFailure.CONNECTION_FAILED
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainThread.post(action)
    }

    private fun handleDisconnect() {
        // The retry loop owns the attempts and the session, so a user request
        // cancels it first: no further server may be tried after a disconnect.
        retryController.requestUserDisconnect()
        connectJob?.cancel()

        if (!registry.tryBeginDisconnecting()) {
            // Already disconnected or already disconnecting: nothing to redo, but
            // any session still held is torn down and the service is stopped.
            attempts.reset()
            stopAndTearDown()
            return
        }
        finishDisconnect()
    }

    private fun finishDisconnect() {
        registry.publish(ConnectionStatus.DISCONNECTED)
        attempts.reset()
        // Nothing is deliberately left running any more: the user asked for this
        // session to come down.
        sessionLeftRunning = false
        // Take the session here and hand it to the teardown rather than dropping
        // it: dropping it would leave the native worker and its tun descriptor
        // running past the service, which is the tunnel that stayed alive.
        val inFlight = takeSession()
        // Release the attempt in flight so its command unwinds immediately
        // instead of waiting out its timeout.
        inFlight?.outcome?.complete(AttemptOutcome.Cancelled)
        stopAndTearDown(inFlight)
    }

    /** Takes the session in flight, leaving null behind so it is torn down once. */
    private fun takeSession(): Session? = synchronized(sessionLock) {
        val inFlight = session
        session = null
        inFlight
    }

    private fun useSession(next: Session?) = synchronized(sessionLock) { session = next }

    /** Stops the service once the session this service still holds is released. */
    private fun stopAndTearDown() = stopAndTearDown(takeSession())

    /**
     * Stops the service once [inFlight] is fully released. The blocking destroy
     * (it joins the core's worker, which may still be inside a blocking connect)
     * runs off the main thread to avoid an ANR, but the service is kept alive —
     * foreground — until teardown finishes. This closes the race where the
     * service was torn down while the tunnel was still up, leaving Android's
     * established-VPN network (and the status-bar key) registered past the
     * service's death.
     *
     * A CONNECT issued while this teardown runs takes the service over, and the
     * stop is then skipped: stopping here would kill the tunnel that the newer
     * command established.
     */
    private fun stopAndTearDown(inFlight: Session?) {
        if (inFlight == null) {
            abandonStart()
            return
        }
        val generation = commandGeneration
        Thread {
            destroySession(inFlight)
            runOnUiThreadSafe {
                if (generation != commandGeneration) return@runOnUiThreadSafe
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    /** Runs [block] on the main thread, tolerating a service already destroyed. */
    private fun runOnUiThreadSafe(block: () -> Unit) {
        runOnMain { runCatching { block() } }
    }

    /**
     * Tears an attempt down inside the connect command. Destroy runs first, so the
     * worker is joined before the tun descriptor is released and no callback can
     * reopen or keep using the fd.
     */
    private suspend fun teardownAttempt(inFlight: Session?) {
        if (inFlight == null) return
        // NonCancellable: the command is cancelled on its way out (a user
        // disconnect, a superseding connect), and a teardown that cancellation
        // skips would leave the native worker and its tun descriptor running.
        withContext(NonCancellable + Dispatchers.IO) { destroySession(inFlight) }
    }

    private fun destroySession(inFlight: Session) {
        runCatching { sessionTeardown.release(inFlight) }
            .onFailure { Log.w(TAG, "Session teardown failed", it) }
    }

    /**
     * Best-effort answer to the core's tight TUN-write error loop, reported from
     * the session's own worker thread: it must never block that thread, and
     * destroy() -- which joins the worker -- hangs forever when the worker is
     * wedged, so the teardown is dispatched to a daemon executor instead.
     *
     * Limitation: once the connect loop has torn a failed attempt down, the
     * handle is gone from the native registry and every stop/destroy for it is
     * a no-op, so a wedged worker cannot be force-stopped through this API.
     *
     * The core now bounds this itself: openvpn/tun/builder/client.hpp counts
     * consecutive TUN read/write failures and, at the limit, halts the device
     * and ends the session with a fatal TUN_HALT event -- which arrives here as
     * an error event and is torn down through the connect command's normal
     * path (destroy() joins the worker and now returns). This guard therefore
     * remains only as a safety net for wedges the core does not bound.
     */
    private fun handleTunWriteStuck(running: Session) {
        if (sessionLeftRunning && session === running) {
            // The live tunnel is healthy and deliberately left running: report
            // the flood, but never tear a working session down.
            Log.w(TAG, "TUN write loop reported on the live session (${running.nativeHandle}); leaving it running")
            return
        }
        Log.w(TAG, "TUN write loop on session ${running.nativeHandle}; dispatching best-effort teardown")
        // destroy() joins the core's worker, which a wedged worker never leaves,
        // so the blocking teardown runs on a daemon executor rather than here.
        stuckTeardownExecutor.execute {
            // Releases exactly once, whichever exit path reaches it first: the
            // destroy stops the session and joins its worker, then the tun
            // descriptor is closed. No separate stop() is issued -- on a handle
            // a later session may have reused it, that would reach the wrong one.
            destroySession(running)
        }
    }

    /** Stops a start that will not produce a tunnel (unknown command, etc.). */
    private fun abandonStart() {
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Nothing may keep trying after the service is gone: the retry loop is
        // cancelled and its scope closed before the session is torn down.
        retryController.requestUserDisconnect()
        connectJob?.cancel()
        connectScope.cancel()
        // Interrupt any hung stuck-session teardown so the service's death does
        // not leave daemon threads blocked inside a destroy join.
        stuckTeardownExecutor.shutdownNow()
        // Safety net: if a session is still held when the service is destroyed —
        // e.g. the service was torn down by the system before an awaited teardown
        // could finish — release the native session and tun descriptor here so the
        // VPN network is not left registered past the service's death. takeSession()
        // guarantees the session is destroyed exactly once (the disconnect path
        // already nulls it on the normal route).
        takeSession()?.let { destroySession(it) }
        // Service destruction updates the connection state: a live connection
        // becomes DISCONNECTED. An existing ERROR is preserved so the UI can
        // still show what happened.
        val current = registry.current()
        if (current == ConnectionStatus.CONNECTED ||
            current == ConnectionStatus.CONNECTING ||
            current == ConnectionStatus.DISCONNECTING
        ) {
            registry.publish(ConnectionStatus.DISCONNECTED)
        }
        attempts.reset()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    // --- Foreground notification -------------------------------------------------

    private fun promoteToForeground(notification: Notification) {
        // The typed overload and FOREGROUND_SERVICE_TYPE_DATA_SYNC are API 29;
        // the two-argument form is the only option below it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_service_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    /**
     * The service's status notice. [retrying] keeps the attempt message visible
     * while the command works through further servers, so the user can see that a
     * retry is under way instead of a silent stall.
     */
    private fun buildNotification(status: ConnectionStatus, retrying: Boolean = false): Notification {
        val text = when {
            retrying -> getString(R.string.vpn_notification_retry)
            status == ConnectionStatus.CONNECTED -> connectedText()
            status == ConnectionStatus.ERROR -> getString(R.string.vpn_notification_error)
            else -> getString(R.string.vpn_notification_connecting)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_logo)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(retrying || status == ConnectionStatus.CONNECTED || status == ConnectionStatus.CONNECTING)
            .addAction(disconnectAction())
            .build()
    }

    private fun connectedText(): String {
        val base = getString(R.string.vpn_notification_connected)
        val country = serverCountry?.takeIf { it.isNotBlank() }
        // IPv6 disclosure: Android's VpnService has no IPv6 address/route API,
        // so IPv6 traffic may bypass the tunnel on dual-stack networks. State it
        // in the status notification instead of leaving the limitation implicit.
        val ipv6Note = getString(R.string.vpn_notification_ipv6_note)
        val parts = mutableListOf(base)
        if (country != null) parts += country
        parts += ipv6Note
        // No-DNS disclosure: when the server supplied no usable DNS server, name
        // resolution falls back to the network and may bypass the tunnel. State
        // it rather than implying DNS is protected by the VPN.
        if (session?.tunnel?.hasDnsServer != true) parts += getString(R.string.vpn_notification_dns_note)
        return parts.joinToString(" · ")
    }

    private fun disconnectAction(): NotificationCompat.Action {
        val intent = Intent(this, FreeVpnService::class.java)
            .setAction(VpnServiceCommands.ACTION_DISCONNECT)
        val pending = PendingIntent.getService(this, REQUEST_DISCONNECT, intent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(R.string.vpn_notification_disconnect_action),
            pending,
        )
    }

    // --- Types shared by the connect command -----------------------------------

    /**
     * One server offered as a candidate for a single attempt. Null fields mean the
     * intent or the published list did not carry that value; nothing is invented.
     */
    private data class ServerCandidate(
        val id: String?,
        val displayName: String?,
        val country: String?,
        val configuration: String?,
    )

    /**
     * Outcome of one attempt, resolved by the core's callback or by the attempt
     * timeout. The command loop turns it into published state and retry decisions.
     */
    private sealed class AttemptOutcome {
        /** The core announced a live tunnel. */
        object Connected : AttemptOutcome()

        /** The attempt failed: [failure] decides retrying and bookkeeping. */
        data class Failed(val failure: ConnectFailure, val reason: String) : AttemptOutcome()

        /** Cancelled by the user or by service teardown: never retried. */
        object Cancelled : AttemptOutcome()
    }

    /**
     * One in-flight attempt: the native session handle, the tun descriptor owner
     * it was created with, and the channel the connect command awaits.
     */
    private data class Session(
        val handle: Long,
        val tunnel: OvpnTunnel,
        val outcome: CompletableDeferred<AttemptOutcome>,
    ) : ReleasableSession {
        /** The core's handle for this session; non-positive when it never bound one. */
        override val nativeHandle: Long get() = handle

        /** Releases the descriptor this session was created with. */
        override fun closeTun() = tunnel.close()
    }

    companion object {
        private const val TAG = "FreeVPNService"
        private const val CHANNEL_ID = "freevpn_vpn_status"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_DISCONNECT = 1

        /** Core event names published by native/jni/ovpn3_jni.cpp. */
        private const val EVENT_CONNECTION_INFO = "CONNECTION_INFO"
        private const val EVENT_PROFILE_REJECTED = "PROFILE_REJECTED"
        private const val EVENT_CREDS_FAILED = "CREDS_FAILED"

        /**
         * Starts a real OpenVPN 3 session for the selected server. The caller must
         * have obtained VPN permission first (VpnService.prepare + consent flow).
         * [configBase64] is the published profile; [serverId] and [serverName]
         * identify it for failure bookkeeping and diagnostics only and are never
         * handed to the engine. Duplicate calls are ignored by the service's guards.
         */
        fun connect(
            context: Context,
            serverId: String?,
            serverName: String?,
            serverCountry: String?,
            configBase64: String?,
        ) {
            val intent = Intent(context, FreeVpnService::class.java)
                .setAction(VpnServiceCommands.ACTION_CONNECT)
                .putExtra(VpnServiceCommands.EXTRA_SERVER_ID, serverId)
                .putExtra(VpnServiceCommands.EXTRA_SERVER_NAME, serverName)
                .putExtra(VpnServiceCommands.EXTRA_SERVER_COUNTRY, serverCountry)
                .putExtra(VpnServiceCommands.EXTRA_SERVER_CONFIG_BASE64, configBase64)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Asks a running tunnel to close; idempotent while already down. */
        fun disconnect(context: Context) {
            val intent = Intent(context, FreeVpnService::class.java)
                .setAction(VpnServiceCommands.ACTION_DISCONNECT)
            context.startService(intent)
        }
    }
}