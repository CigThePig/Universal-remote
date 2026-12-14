# Universal Remote

A native Android remote for Samsung TVs on a home network. No sign-in, ads, analytics, subscriptions or cloud relay. This first test build targets the Tizen WebSocket family, generally 2016 and newer. Older PIN-pairing sets and pre-Tizen protocols are outside this build.

**Android 8.0+ · target Android 17 · `dev.ross.remote` · 0.1.0-rc1**

## Try it

Get the APK from the latest successful [Android run](https://github.com/CigThePig/Universal-remote/actions/workflows/android.yml?query=branch%3Afeature%2Fsamsung-android). Sign in to GitHub, open the **UniversalRemote-0.1.0-rc1** artifact, extract it and tap the APK. The same run has **Remote-screens** with real emulator captures using simulated TV responses. See the [one-session test guide](TESTING.md).

The remote reconnects to the last saved TV. Tap its name to switch. Hold an arrow or volume/channel button to repeat, long-press OK for a timed hold, or switch to the swipe pad. **More** has Guide, Exit, colours and input keys. Star apps reported by the TV. **Settings** controls the theme, haptics, phone volume buttons, a customizable shortcut, wake address and diagnostics.

## Build and verify

Use JDK 21, Android SDK platform 37.0 and Build Tools 36.0.0. Run `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest` (Windows uses `gradlew.bat`). With an Android emulator attached, `./gradlew connectedDebugAndroidTest` runs UI and Keystore checks. CI uses a disposable emulator for `ci/screens.sh`, which clears app data and changes the virtual display size.

The Gradle wrapper pins the distribution checksum. CI saves the APK, SHA-256, revision and run ID together. CI generates a temporary debug signing key. Another build can require uninstalling the old app, which removes pairing and local results. Export observations first. Use a stable owner-controlled signing key before distributing updates. Never commit the key.

## How it works

* `MainActivity` connects Android permissions, network changes and foreground lifetime to `RemoteController`. Compose reads a StateFlow. Each connection gets its own bounded command queue. No commands are replayed after a disconnect.
* `Provider` separates Samsung communication from screens and saved devices. `SamsungNetwork` sends SSDP searches and checks private IPv4 reply sources with the local device API. It ignores advertised URLs. `Protocol` maps keys and parses events. A socket opening alone does not establish authorization.
* `Vault` stores small private profiles in SharedPreferences. AES-GCM under Android Keystore protects each pairing token, bound to the TV identifier and certificate fingerprint. Backup and transfer of preferences are excluded. Forgetting a TV removes the local record. Remove the authorization on the TV separately.
* The encrypted channel on 8002 uses first-use trust per TV. Initial pairing needs a trusted network. A changed leaf certificate blocks reuse. No system-wide TLS policy is modified. The Android network configuration allows cleartext for dynamic addresses on 8001. The client restricts endpoints to private IPv4, disables proxies and redirects, and sends no saved tokens over cleartext. Device metadata can be read over HTTP. Unencrypted control requires an explicit choice and exposes commands and typed text to the LAN.
* SSDP replies arrive by unicast. No Wi-Fi scan, multicast lock, location permission or background service. Android 17 requests local access at runtime. Booting a sleeping TV requires an explicit wake action.

Unit tests use original fixtures, loopback HTTP, self-signed TLS and real OkHttp WebSockets. Instrumented tests run the actual Compose interface with an injected TV and exercise Android Keystore. No physical TV has been verified.

## References and licensing

[Dependencies, protocol references and license recommendation](NOTICE.md). The owner has not selected a license for the application.
