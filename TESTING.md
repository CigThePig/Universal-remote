# First TV session

1. Open **UniversalRemote-0.1.0-rc1.apk** on the phone. If prompted, allow installation from the app that opened this file. Turn that permission off again afterward. This is a development build.
2. Turn on the TV with the original remote. Connect the phone to the same home network. Avoid guest Wi-Fi, device isolation and VPNs for the first try.
3. Open **Universal Remote**. Choose **Allow access & search** on Android 17 or **Find TVs** on earlier versions. Choose the TV. Select **Allow** on the TV for **Universal Remote**. Keep the original remote handy.
4. Try arrows and OK, then volume, mute, Home and Back. Leave the app, come back and check it reconnects. Stop here if the connection is unreliable and share diagnostics.
5. Open **Settings → Compatibility test**. Record Pass, Fail or N/A (unsupported). You can close it and return between groups. Test channels on live TV, media in a playing video, Apps, and a single harmless word in a selected TV search field. A queued command does not prove the TV acted.
6. Test power last, only when convenient. Check **Settings** for the TV’s MAC first. Use the MAC of its active network interface. If available, enable **Power On with Mobile** under Network → Expert Settings. Tap Power and confirm. If the TV disconnects, use **Wake TV** and confirm the wake packet. Allow up to a minute. Use the original remote if needed.
7. Go to **Settings → Diagnostics → Share safe report**. Choose where to send or save the text. Include the model code and any unusual on-screen messages separately if comfortable. The report deliberately leaves out identifiers, TV names, raw network responses, tokens and text. Avoid sharing screenshots containing network details.

## If something fails

| Symptom | What to try |
| --- | --- |
| Empty search | Enter the private IPv4 address from TV Network status → IP settings. If the TV returns no details, tap the address to try the socket directly. |
| Access denied | In Android App info → Permissions allow local network or nearby access. The exact label varies. |
| No approval prompt | Check Samsung External Device Manager → Device Connect Manager → Device List. Remove a denied entry, then pair again. Keep access notifications enabled. |
| Certificate changed | Verify the physical TV and network first. Forget and pair again only if the change is expected. |
| Encrypted connection unavailable | If offered, try 8001 only on trusted Wi-Fi. Never enter sensitive text. A TV asking for a legacy PIN is outside this build. |
| No apps or text | Try Home and the directional pad. Not every model returns apps or accepts text. Some apps disable text and playback keys. Previous/Next map to channel keys and HDMI keys may be ignored. |
| Wake fails | Check the active Wi-Fi or Ethernet MAC, network standby and router broadcast settings. Some sets disable networking in standby. A disconnected TV may still be on. |
| Install conflict after an update | Development signatures can differ. Export results before uninstalling. Reinstalling requires pairing again. |

Local discovery currently covers ordinary private IPv4 addresses. Internet-only, isolated, IPv6-only and some routed networks will not work. Samsung menus vary by year and region.
