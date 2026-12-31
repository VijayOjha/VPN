# FreeVPN Android

An Android VPN client built on **Kotlin + Android VpnService**, integrating the **OpenVPN 3 core engine** via a JNI bridge. The app discovers public OpenVPN servers from the VPNGate feed, filters and ranks them by reliability, and establishes VPN connections through the native OpenVPN engine.

> **Status note:** The connection pipeline is validated up to the TLS handshake ("Session is ACTIVE"). VPNGate public servers require credentials, so the server returns `AUTH_FAILED` after the handshake — this is correctly handled as an ERROR state. Full tunnel traffic (TUN establishment, IP change, DNS-through-VPN) requires a server that accepts unauthenticated or credentialed connections. See [`TASK_7_FINAL_REPORT.md`](TASK_7_FINAL_REPORT.md) for the detailed runtime validation results.

## Architecture

```
┌─────────────────────────────────────────────────────────┐
│  Kotlin / Android (app/src/main)                         │
│  ├── VpnService (Android VPN subsystem)                 │
│  ├── VPNGate server discovery & ranking                  │
│  ├── OpenVPN config parsing & conversion                 │
│  ├── Socket protection via VpnService.protect()          │
│  └── TUN fd ownership (Kotlin exclusively)               │
├─────────────────────────────────────────────────────────┤
│  JNI Bridge (native/jni/ovpn3_jni.cpp)                   │
│  ├── nativeCreate / nativeDestroy lifecycle              │
│  ├── Strong global refs + move semantics (ref safety)    │
│  └── Callback thread safety (Attach class)               │
├─────────────────────────────────────────────────────────┤
│  Native C++ (OpenVPN 3 core)                            │
│  ├── libovpn3core.so (arm64-v8a, x86_64)                │
│  ├── OpenVPN session management                         │
│  └── Static deps via vcpkg (asio, lz4, fmt, jsoncpp,   │
│       openssl, xxhash)                                  │
└─────────────────────────────────────────────────────────┘
```

## Features

| Feature | Status |
|---------|--------|
| VPNGate public server discovery | ✅ |
| Server filtering, ranking & reliability scoring | ✅ |
| OpenVPN config retrieval & parsing | ✅ |
| OpenVPN config → engine conversion | ✅ |
| Native engine init / destroy lifecycle | ✅ |
| JNI nativeCreate invocation | ✅ |
| Socket protection (`VpnService.protect()`) | ✅ |
| Connection callbacks | ✅ |
| Android VPN routing & DNS configuration | ✅ |
| Disconnect & cleanup | ✅ |
| TUN interface establishment | ⚠️ Requires server without `AUTH_FAILED` |
| Traffic transmission through tunnel | ⚠️ Depends on TUN establishment |

## Prerequisites

- **Android SDK** (referenced in `local.properties` → `sdk.dir`)
- **Android NDK** (for native C++ compilation)
- **CMake** (3.22+)
- **vcpkg** (installed at `.native_build/vcpkg/`, with `vcpkg.exe`)
- **OpenVPN 3 source tree** (fetched into `.native_build/openvpn3/`)
- **Gradle 8.9** wrapper (included: `gradlew`, `gradle/wrapper/`)

## Build

### Android APK (debug)

```powershell
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

### Native library (OpenVPN 3 core)

```powershell
# arm64 (physical device)
./native/build-android.ps1 -Abi arm64-v8a -Triplet arm64-android

# x86_64 (emulator)
./native/build-android.ps1 -Abi x86_64 -Triplet x64-android
```

The script installs vcpkg dependencies (from `.native_build/android-deps/vcpkg.json`), configures CMake, and builds `libovpn3core.so` into `native/build/<abi>/`.

### Helper scripts

Useful scripts live in [`scripts/`](scripts/):

| Script | Purpose |
|--------|---------|
| `build_apk.ps1` | Build debug APK via Gradle |
| `build_x64.ps1` | Build native library for x86_64 emulator |
| `task7d_flow.ps1` | End-to-end connection verification (dump→tap→consent→poll→teardown) |
| `verify_install.ps1` | APK ABI inspection + install + launch |
| `connect_flow.ps1` | Generic dump→tap→consent-poll UI automation helper |

## Testing

```powershell
# Unit tests (19 test classes, no device required)
./gradlew test

# Lint
./gradlew lintDebug
```

Instrumentation tests require a connected device/emulator.

## Project Structure

```
Hide_VPN/
├── app/
│   ├── src/main/          # Kotlin sources, AndroidManifest, res/
│   ├── src/test/          # Unit tests
│   └── build.gradle.kts   # App module Gradle config
├── native/
│   ├── CMakeLists.txt     # Native build definition
│   ├── build-android.ps1  # Reproducible native builder
│   └── jni/
│       └── ovpn3_jni.cpp  # JNI bridge to OpenVPN 3 core
├── scripts/               # Reusable build/test/deploy scripts
├── gradle/wrapper/        # Gradle wrapper (8.9)
├── build.gradle.kts       # Root Gradle config (AGP 8.5.0, Kotlin 2.1.10)
├── settings.gradle.kts    # Module settings
├── gradle.properties      # Gradle/AGP properties
├── TASK_7_FINAL_REPORT.md # OpenVPN 3 runtime validation report
└── .gitignore
```

## Key Technical Decisions

- **JNI reference safety:** Weak global refs (`jweak`) were replaced with strong global refs (`jobject`) with explicit move operations that nullify the source, preventing double-delete crashes (`DeleteWeakGlobalRef` on the same ref). See [`TASK_7_FINAL_REPORT.md`](TASK_7_FINAL_REPORT.md) §1.
- **TUN ownership:** Kotlin exclusively owns the TUN file descriptor; native code never closes Kotlin-owned descriptors, preventing leaks and double-closes.
- **Socket protection:** All sockets are protected via `VpnService.protect()` to prevent routing loops.
- **No plaintext fallback:** Failed servers (e.g., `AUTH_FAILED`) transition to ERROR state without falling back to unencrypted traffic.
- **No credentials in logs:** Credentials and certificates are never logged.
