# Keeping updates installable

Test builds of RC4, RC5.1, RC5.2, RC6 and RC6.1 have separate temporary certificates. RC6.1 uses a separate package, `dev.ross.remote.rc61`. CI deletes each test key. RC6 installs beside RC5.2 using `dev.ross.remote.rc6` so you can keep the paired copy. Each installation has private storage. Uninstalling erases its pairing and settings. The optional household workflow keeps `dev.ross.remote` and omits the side-by-side suffix. Changing signer under the same package requires a fresh installation.

## One-time owner setup

1. On a trusted computer with a JDK, open PowerShell in a **private folder outside the repository**. Use a unique password when prompted. Back up the key and password securely in separate places. Never send them in chat.

   ```powershell
   keytool -genkeypair -storetype PKCS12 -keystore household.p12 -alias household -keyalg RSA -keysize 4096 -validity 15000 -dname "CN=Universal Remote"
   keytool -list -v -keystore household.p12 -alias household
   ```

2. In repository Settings → Environments, create **household**. Limit deployments to the exact development branch and require owner approval. Only approve trusted revisions after checking the workflow and APK source. If these protections are unavailable, keep the key offline.
3. In this environment, set the variable **HOUSEHOLD_SHA256** to the certificate SHA256 fingerprint in lowercase with spaces and colons removed. Add secrets **HOUSEHOLD_PASSWORD** and **HOUSEHOLD_P12**. For the latter, use the following command with clipboard sharing and history off, paste directly into the secret, then clear the clipboard. Base64 is as sensitive as the key.

   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path household.p12).Path)) | Set-Clipboard
   ```

4. Set the repository Actions **variable** HOUSEHOLD_SIGNING to true. Re-run all jobs on the reviewed branch push or use the next reviewed push. Approve the household environment after verification. Use **Household-signed** from that run for both phones. Keep using this lane for subsequent higher version codes. The standard APK and public tag retain the temporary certificate.

The signing job downloads the tested APK without checking out or running project code. It verifies the input checksum and revision, signs a copy, verifies its certificate against your fingerprint and records the new checksum. The artifact contains the APK and public verification data. Anyone with read access may download it. Only the public test build has an emulator install check. See [Android signing](https://developer.android.com/studio/publish/app-signing).
