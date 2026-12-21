# Universal Remote

A native Android remote for Samsung TVs on a home network. No sign-in, ads, analytics, subscriptions or cloud relay. This test build targets the Tizen WebSocket family, generally 2016 and newer. Older PIN-pairing sets and pre-Tizen protocols are outside this build.

**Android 8.0+ · target Android 17 · `dev.ross.remote` · 0.1.0-rc6.1**

[Install and try RC6.1](TESTING.md) · [Android builds](https://github.com/CigThePig/Universal-remote/actions/workflows/android.yml) · [Signing](SIGNING.md)

## Shows

Tap **Shows** to speak, or hold it to type without giving microphone permission. Say **“Play Stranger Things on Netflix”**, **“Find The Office”** or **“Open YouTube”**. The English commands are fixed. No voice profiles, personalized phrases, wake word or recurring recorder.

* **Play** requests a unique exact Netflix match after a one-time choice for this TV. **Find**, a bare title or a close match shows choices. Add a year to distinguish remakes. Netflix decides availability and resume position. For a missing title, paste its full Netflix link or use **Search on TV** with the search field selected.
* **Voice** uses [Android’s on-device recognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer#createOnDeviceSpeechRecognizer(android.content.Context)) on Android 12+ when installed. This build won't substitute a network recognizer. Typing works on older Android releases too. The app neither stores speech or search history nor includes them in diagnostics.
* **Local matching** uses 30,401 English title records bundled in the APK. The [Wikidata snapshot](NOTICE.md) includes titles from other countries and expired licenses. The phone does not contact Netflix or a metadata service to search. Streaming on the TV still needs internet.
* **Playback** needs a paired secure TV session. The default method sends a Netflix catalog link containing the title ID over unencrypted home LAN DIAL. The paired method uses a link inside the existing encrypted channel. See [the launch options and test sequence](TESTING.md). A positive transport response cannot verify playback. The remote never guesses a profile, enters a PIN or chooses the first search result for you.
* **Locked access** requires separate consent under **Quick access**. Set up voice and a launch method on the full remote first. Locked controls cannot edit the launch method or send arbitrary keyboard text. Anyone holding the phone can use enabled controls.
* **Other services** support app launch and assisted TV search where the TV accepts text. Specific episode selection, watch history and cross-service availability are outside this build.

## Everyday controls

* **Power** checks the paired TV on demand. An offline tap requests wake, a standby report requests Screen on, and a fresh On report allows the existing power key. When uncertain, the remote asks. Neither connectivity nor a sent packet proves the screen changed. Manual options remain under Settings → Advanced.
* **Apps** opens a favorite in one tap. Secure UN55NU7100 profiles prefer HTTPS. Other TVs start with the app's native or deep link method. Manage lets you test alternatives and remember a choice per app and TV. No blind retries or assumed success.
* **Quick access** offers a silent expandable notification, a theme-aware compact remote, a Quick Settings tile and three widgets. Arrows, OK, Back, Home, Play, Pause, mute and volume go straight to the shared controller. Swipe to dismiss at any time. Select 30 minutes, two hours or three days. Locked use, locked power and phone volume keys on the locked compact remote each require opt-in. Anyone holding the locked phone can use enabled controls. No pairing, settings or diagnostics appear on this remote. System policies can require unlocking.
* **Remote & display** controls the theme, haptics, phone volume buttons, swipe sensitivity and quick button. Hold an arrow or rocker to repeat. Focus a field on the TV before sending text. Third-party keyboards vary.

On December 14, 2026 the owner demonstrated discovery, approval, persistent pairing, standard controls, app launch, text, shutdown and wake in RC2 on a Wi-Fi Samsung UN55NU7100 (2018, Android 17 phone, secure port 8002). Power On with Mobile and First Time Only helped. HTTPS worked best for this TV. On Samsung One UI with Android 17 the owner could use the RC3 notification, but opening the compact remote required an unlock. The owner opened RC4 from the notification without unlocking. Reaching the shade was too slow, and neither widget was listed by the stock Galaxy picker.

## RC5.2 access options

* Leave the compact remote in front during a show. The activity releases its session when stopped and reconnects on return. Wait for the green Ready label before pressing a key. No wake lock, overlay or background listener. Close it to return to keyguard.
* The optional TV Quick launcher opens only the restricted remote. It accepts no commands from callers. Try a [Galaxy corner](https://www.samsung.com/us/support/answer/ANS10001362/) or [side button](https://www.samsung.com/ae/support/mobile-devices/customizing-the-side-button-on-my-samsung-phone/). The system can require authentication first.
* [Device controls](https://developer.android.com/develop/ui/views/device-control) on Android 11+ use stateless actions for volume, mute, play and pause. Android 13+ can allow actions without unlocking if the host and user agree. Browsing favorites opens no socket. Changing TV or certificate invalidates the previous controls until the matching profile returns. Power and TV selection stay out of the provider.
* The [collapsed notification](https://developer.android.com/develop/ui/views/notifications/custom-notification) has a 48 dp action strip when locked access is enabled. The host controls visibility. A one-cell Mute TV widget tests smaller slots beside the larger layouts. [Android keyguard metadata](https://android-developers.googleblog.com/2025/03/widgets-on-lock-screen-faq.html) cannot force the phone to list a widget.

## Build and verify

Use JDK 21, Android SDK platform 37.2 and Build Tools 36.0.0. Run `./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest` (Windows uses `gradlew.bat`). With an Android emulator attached, `./gradlew connectedDebugAndroidTest` runs UI and Keystore checks. CI uses a disposable Android 17 emulator for `ci/screens.sh`, which clears app data and changes the virtual display size.

CI runs unit tests, lint and an install/start check of the signed release. A separate emulator pairs the signed test APK to a simulated Samsung TV over TLS and checks PIN-locked wake, commands and recovery. CI also exercises the same revision's debug UI with a simulated TV at two densities, including a separate disposable PIN test. Never run the CI screen script on a personal device. Each package carries a checksum, revision and run ID. The owner signing lane is opt-in.

## How it works

* The application owns one Session and RemoteController. Activities and short receiver actions share a connection. The last screen releases it immediately. Receiver taps can wait up to 4.5 seconds for their original connection attempt, then expire. Actions use explicit immutable intents with an allowlist. The notification and widget hold no socket or periodic work.
* A phone-local notification ticket is bound to the selected TV and the chosen lifetime. Dismissal invalidates the ticket. The compact activity uses Android's show-when-locked API without dismissing keyguard. The tile requires the system binding permission. Each new connection gets its own command queue. A disconnected command is never replayed.
* These are stateless shortcuts. There is no media session, polling service, promoted Live Update, Now Bar integration, battery exemption or simulated playback. The three widgets declare both home and keyguard support. The [Samsung picker](https://www.samsung.com/au/support/mobile-devices/add-widgets-to-lock-screen/) controls availability. See [notification eligibility](https://developer.android.com/develop/ui/views/notifications/live-update), [tiles](https://developer.android.com/develop/ui/views/quicksettings-tiles) and [local network permissions](https://developer.android.com/privacy-and-security/local-network-permission).
* `Provider` separates Samsung communication from screens and saved devices. `SamsungNetwork` sends SSDP searches and checks private IPv4 reply sources with the local device API. It ignores advertised URLs. `Protocol` maps keys and parses events. A socket opening alone does not establish authorization.
* `Vault` stores small private profiles in SharedPreferences. AES-GCM under Android Keystore protects each pairing token, bound to the TV identifier and certificate fingerprint. Backup and transfer of preferences are excluded. Forgetting a TV removes the local record. Remove the authorization on the TV separately.
* The encrypted channel on 8002 uses first-use trust per TV. Initial pairing needs a trusted network. A changed leaf certificate blocks reuse. No system-wide TLS policy is modified. Android permits cleartext for dynamic addresses. LocalServices adds explicit HTTP app controls on 8001 or 8080 and read-only audio requests on 9197. HTTPS app requests on 8002 require the paired certificate. The client restricts endpoints to private IPv4, disables proxies and redirects, and sends no saved tokens over cleartext. Device metadata can be read over HTTP. Unencrypted control requires an explicit choice and exposes commands and typed text to the LAN.
* SSDP replies arrive by unicast. No Wi-Fi scan, multicast lock, location permission or background service. Android 17 requests local access at runtime. Booting a sleeping TV requires an explicit wake action.

Unit tests use original fixtures, loopback HTTP, self-signed TLS and real OkHttp WebSockets. Instrumented tests run the actual Compose interface with an injected TV and exercise Android Keystore. These checks do not establish compatibility with a particular firmware or app.

## References and licensing

[Dependencies, protocol references and license recommendation](NOTICE.md). The owner has not selected a license for the application.
