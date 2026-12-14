# Universal Remote 0.1.0-rc2 · one TV session

## Before removing RC1

The CI builds use different temporary signing keys. Android cannot install RC2 over RC1. Keep RC1 until you can select **Allow** on the TV again. Uninstalling erases saved TVs, pairing tokens, favorites and observations. Save any RC1 results using **Settings → Diagnostics → Share safe report**. If you entered a wake address manually, note it privately.

1. With the TV on, check **Settings → General → Network → Expert Settings → Power On with Mobile**. Enable it if available. Newer sets may put Network under Connection. Keep a way to operate the TV nearby. The TV controller or a supported USB keyboard with arrows and Enter may help with approval, depending on the model.
2. Download **UniversalRemote-0.1.0-rc2.apk**. If using GitHub, extract the APK artifact first. Uninstall RC1, then tap the APK. If asked, temporarily allow installation from the app that opened it. Turn that permission back off afterward.
3. Join the same home Wi-Fi, outside a guest network or VPN. Choose **Allow access & search** on Android 17, grant local access, select the TV and approve **Universal Remote** on the TV. If discovery fails, enter the private IPv4 address from TV Network Status. If denied, check External Device Manager → Device Connect Manager → Device List for a blocked entry, clear it and try **Pair again**. If a saved certificate changes, verify the TV and network first.

## Try these in order

Use **Settings → Compatibility test** to record Pass, Fail or N/A. Leave untouched items blank. The checklist itself sends nothing.

1. **Basics** · Try arrows, OK, volume, mute, Home and Back. Leave the app and reopen it. Expect reconnection without a new prompt. Try a swipe in Touchpad. In **Settings → Diagnostics**, try **Refresh TV** and **Read audio** once. Audio status is a snapshot.
2. **Apps** · Choose **Apps → Open Smart Hub**. This sends Home. Then reopen Apps and see if **On TV** lists anything. Pick a known installed app, preferably Netflix. If missing, use **Catalog**. Tap **Launch app** once. Wait and look at the TV. If nothing happens, try **Native** or **Deep link**, then **DIAL** for Netflix if offered. HTTPS and local REST also have **Check state only**. A running app can be in the background. Stop after one method works. Use Home and arrows if all fail.
3. **Text** · Focus a field in Samsung Internet until the TV keyboard appears. Open **Text**, send a harmless word and watch for insertion. If absent, refocus and try with **Finish TV input after sending** off. **Enter / OK** is separate. Compare with a streaming search box. Some apps only accept their own directional keyboard. Never send passwords. Try Play/Pause during video or channels on live TV if convenient.
4. **Power last** · In app Settings, compare the wake address with the TV's active **Wi-Fi** MAC. Override only if needed. While the display is on, choose **Power → Send power toggle** once. Wait for standby. If disconnected, choose **Power → Wake TV** once and keep the app open for up to a minute. If still connected with a dark display, use **Screen on**. Avoid another toggle. A live socket or a sent packet cannot prove the screen lit up.
5. **Save evidence** · Record what you saw, then use **Settings → Diagnostics → Share safe report** before switching TVs or closing the app. Include which launch method worked and whether text appeared in each field. The last 60 events are kept in memory. The export omits names, addresses, titles, typed text, tokens, model and firmware. Avoid sharing screenshots with network details.

If wake fails, use the TV's physical controls and recheck Power On with Mobile, the active Wi-Fi versus wired MAC and whether the TV remains on the same LAN in standby. Deep sleep, Wi-Fi disconnects, guest isolation and router filtering can block wake. No router ports need opening. Direct inputs, text, state queries and app launch all vary by TV and region. Unencrypted options expose their commands to the local network.
