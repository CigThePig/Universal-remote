# Universal Remote

A native Android remote for Samsung TVs on a home network. No sign-in, ads, analytics, subscriptions or cloud relay. This test build targets the Tizen WebSocket family, generally 2016 and newer. Older PIN-pairing sets and pre-Tizen protocols are outside this build.

**Android 8.0+ · target Android 17 · `dev.ross.remote` · 0.1.0-rc2**

## RC2 changes

On December 14, 2026 the owner demonstrated discovery, approval, secure control and power-off on a Wi-Fi UN55NU7100 (2018, Android 17, WSS 8002, token support) with RC1 at `d0478f554088`. Individual keys were not exhaustively tested. App opening, text entry and wake failed. RC2 addresses specific gaps in the code. All three outcomes still need a TV test.

* **Power** separates the working toggle from Screen on. Offline wake uses the active LAN, private subnet and limited broadcasts on UDP 9 and 7, three rounds at most. After authorized reconnection it requests `KEY_POWERON` once. Check the display yourself.
* **Apps** separates Smart Hub, enumeration and direct launch. Try an installed app, a catalog candidate or an ID. Choose one WebSocket, REST or eligible DIAL method per tap. A read-only state check can show running or visible where supported.
* **Text** preserves whitespace and Unicode. The optional input-end message follows text on the same queue. Enter stays separate. Focus a field on the TV first.
* **Settings** adds swipe sensitivity, pairing reset, wake address selection, observed capabilities, on-demand audio status and a 14-item checklist. No background polling.

## Try it

Get the APK from the latest successful [Android run](https://github.com/CigThePig/Universal-remote/actions/workflows/android.yml?query=branch%3Afeature%2Fsamsung-android). Sign in to GitHub, open the **UniversalRemote-0.1.0-rc2** artifact, extract it and tap the APK. The same run has **Remote-screens** with real emulator captures using simulated TV responses. See the [one-session test guide](TESTING.md).

The remote reconnects to the last saved TV. Tap its name to switch. Hold an arrow or volume/channel button to repeat, long-press OK for a timed hold, or switch to the swipe pad. **More** has Guide, Exit, colours and input keys. Star up to six apps per TV and promote a favorite to the first slot. **Settings** controls the theme, haptics, phone volume buttons, a customizable shortcut, wake address and diagnostics.

## Build and verify

Use JDK 21, Android SDK platform 37.0 and Build Tools 36.0.0. Run `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest` (Windows uses `gradlew.bat`). With an Android emulator attached, `./gradlew connectedDebugAndroidTest` runs UI and Keystore checks. CI uses a disposable Android 17 emulator for `ci/screens.sh`, which clears app data and changes the virtual display size.

The Gradle wrapper pins the distribution checksum. CI saves the APK, SHA-256, revision and run ID together. CI generates a temporary debug signing key. Another build can require uninstalling the old app, which removes pairing and local results. Export observations first. Use a stable owner-controlled signing key before distributing updates. Never commit the key.

## How it works

* `MainActivity` connects Android permissions, network changes and foreground lifetime to `RemoteController`. Compose reads a StateFlow. Each connection gets its own bounded command queue. No commands are replayed after a disconnect.
* `Provider` separates Samsung communication from screens and saved devices. `SamsungNetwork` sends SSDP searches and checks private IPv4 reply sources with the local device API. It ignores advertised URLs. `Protocol` maps keys and parses events. A socket opening alone does not establish authorization.
* `Vault` stores small private profiles in SharedPreferences. AES-GCM under Android Keystore protects each pairing token, bound to the TV identifier and certificate fingerprint. Backup and transfer of preferences are excluded. Forgetting a TV removes the local record. Remove the authorization on the TV separately.
* The encrypted channel on 8002 uses first-use trust per TV. Initial pairing needs a trusted network. A changed leaf certificate blocks reuse. No system-wide TLS policy is modified. Android permits cleartext for dynamic addresses. LocalServices adds explicit HTTP app controls on 8001 or 8080 and read-only audio requests on 9197. HTTPS app requests on 8002 require the paired certificate. The client restricts endpoints to private IPv4, disables proxies and redirects, and sends no saved tokens over cleartext. Device metadata can be read over HTTP. Unencrypted control requires an explicit choice and exposes commands and typed text to the LAN.
* SSDP replies arrive by unicast. No Wi-Fi scan, multicast lock, location permission or background service. Android 17 requests local access at runtime. Booting a sleeping TV requires an explicit wake action.

Unit tests use original fixtures, loopback HTTP, self-signed TLS and real OkHttp WebSockets. Instrumented tests run the actual Compose interface with an injected TV and exercise Android Keystore. These checks do not establish compatibility with a particular firmware or app.

## References and licensing

[Dependencies, protocol references and license recommendation](NOTICE.md). The owner has not selected a license for the application.
