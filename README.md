# Universal Remote

A native Android remote for Samsung TVs on a home network. No sign-in, ads, analytics, subscriptions or cloud relay. This test build targets the Tizen WebSocket family, generally 2016 and newer. Older PIN-pairing sets and pre-Tizen protocols are outside this build.

**Android 8.0+ · target Android 17 · `dev.ross.remote` · 0.1.0-rc4**

[Download RC4](https://github.com/CigThePig/Universal-remote/releases/download/v0.1.0-rc4/UniversalRemote-0.1.0-rc4.apk) · [Install and try it](TESTING.md) · [Screens and recordings](https://github.com/CigThePig/Universal-remote/releases/tag/v0.1.0-rc4) · [Signing](SIGNING.md)

**Coming from RC3?** The public builds use different temporary keys. Read the guide before uninstalling. Keep one phone paired while setting up the other.

## Everyday controls

* **Power** checks the paired TV on demand. An offline tap requests wake, a standby report requests Screen on, and a fresh On report allows the existing power key. When uncertain, the remote asks. Neither connectivity nor a sent packet proves the screen changed. Manual options remain under Settings → Advanced.
* **Apps** opens a favorite in one tap. Secure UN55NU7100 profiles prefer HTTPS. Other TVs start with the app's native or deep link method. Manage lets you test alternatives and remember a choice per app and TV. No blind retries or assumed success.
* **Quick access** offers a silent expandable notification, a compact dark remote, a Quick Settings tile and two widgets. Arrows, OK, Back, Home, Play, Pause, mute and volume go straight to the shared controller. Swipe to dismiss at any time. Select 30 minutes, two hours or three days. Locked use, locked power and phone volume keys on the locked compact remote each require opt-in. Anyone holding the locked phone can use enabled controls. No pairing, settings or diagnostics appear on this remote. System policies can require unlocking.
* **Remote & display** controls the theme, haptics, phone volume buttons, swipe sensitivity and quick button. Hold an arrow or rocker to repeat. Focus a field on the TV before sending text. Third-party keyboards vary.

On December 14, 2026 the owner demonstrated discovery, approval, persistent pairing, standard controls, app launch, text, shutdown and wake in RC2 on a Wi-Fi Samsung UN55NU7100 (2018, Android 17 phone, secure port 8002). Power On with Mobile and First Time Only helped. HTTPS worked best for this TV. On Samsung One UI with Android 17 the owner could use the RC3 notification, but opening the compact remote required an unlock. RC3 tested an already-open activity. RC4 gives opted-in shortcuts a private [manifest-declared lock-screen activity](https://android-developers.googleblog.com/2025/03/widgets-on-lock-screen-faq.html) so Android can evaluate eligibility before launch. The activity checks consent again. This corrects a timing gap. The exact One UI cause and RC4 behavior remain unconfirmed.

## Build and verify

Use JDK 21, Android SDK platform 37.2 and Build Tools 36.0.0. Run `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest` (Windows uses `gradlew.bat`). With an Android emulator attached, `./gradlew connectedDebugAndroidTest` runs UI and Keystore checks. CI uses a disposable Android 17 emulator for `ci/screens.sh`, which clears app data and changes the virtual display size.

CI runs unit tests, lint and an install/start check of the signed release. It then exercises the same revision's debug UI with a simulated TV at two densities, including a separate disposable PIN test. Never run the CI screen script on a personal device. Each package carries a checksum, revision and run ID. The owner signing lane is opt-in.

## How it works

* The application owns one Session and RemoteController. Activities and short receiver actions share a connection. The last screen releases it immediately. Receiver taps can wait up to 4.5 seconds for their original connection attempt, then expire. Actions use explicit immutable intents with an allowlist. The notification and widget hold no socket or periodic work.
* A phone-local notification ticket is bound to the selected TV and the chosen lifetime. Dismissal invalidates the ticket. The compact activity uses Android's show-when-locked API without dismissing keyguard. The tile requires the system binding permission. Each new connection gets its own command queue. A disconnected command is never replayed.
* These are stateless shortcuts. There is no media session, polling service, promoted Live Update, Now Bar integration, device-control toggle or battery exemption. The volume strip and navigation pad declare both home and keyguard support. The [Samsung picker](https://www.samsung.com/au/support/mobile-devices/add-widgets-to-lock-screen/) controls availability. See [notification eligibility](https://developer.android.com/develop/ui/views/notifications/live-update), [tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles) and [local network permissions](https://developer.android.com/privacy-and-security/local-network-permission).
* `Provider` separates Samsung communication from screens and saved devices. `SamsungNetwork` sends SSDP searches and checks private IPv4 reply sources with the local device API. It ignores advertised URLs. `Protocol` maps keys and parses events. A socket opening alone does not establish authorization.
* `Vault` stores small private profiles in SharedPreferences. AES-GCM under Android Keystore protects each pairing token, bound to the TV identifier and certificate fingerprint. Backup and transfer of preferences are excluded. Forgetting a TV removes the local record. Remove the authorization on the TV separately.
* The encrypted channel on 8002 uses first-use trust per TV. Initial pairing needs a trusted network. A changed leaf certificate blocks reuse. No system-wide TLS policy is modified. Android permits cleartext for dynamic addresses. LocalServices adds explicit HTTP app controls on 8001 or 8080 and read-only audio requests on 9197. HTTPS app requests on 8002 require the paired certificate. The client restricts endpoints to private IPv4, disables proxies and redirects, and sends no saved tokens over cleartext. Device metadata can be read over HTTP. Unencrypted control requires an explicit choice and exposes commands and typed text to the LAN.
* SSDP replies arrive by unicast. No Wi-Fi scan, multicast lock, location permission or background service. Android 17 requests local access at runtime. Booting a sleeping TV requires an explicit wake action.

Unit tests use original fixtures, loopback HTTP, self-signed TLS and real OkHttp WebSockets. Instrumented tests run the actual Compose interface with an injected TV and exercise Android Keystore. These checks do not establish compatibility with a particular firmware or app.

## References and licensing

[Dependencies, protocol references and license recommendation](NOTICE.md). The owner has not selected a license for the application.
