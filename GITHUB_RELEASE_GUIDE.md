# Publishing an AMP.C update on GitHub (11 updater)

Repository: https://github.com/Mahathir15c/-AMP.C-Y2k

The app reads `https://api.github.com/repos/Mahathir15c/-AMP.C-Y2k/releases/latest`. GitHub returns only the newest
**published, non-draft, non-pre-release** release there.

## Steps for every release (example: 11.1, versionCode 55)
1. Build with the Colab notebook (`AMP_C_Build_og29.ipynb`) using **the same signing key as the installed app**.
   It produces `AMP.C-11.1.apk` and `AMP.C-11.1.apk.sha256`.
2. GitHub > Releases > **Draft a new release**.
3. Tag: `v11.1` (create it on publish). Title: `AMP.C 11.1`.
4. Description - write the notes, and add this line exactly (the app compares this number, not the name):
   `versionCode: 55`
5. Attach **both** files: `AMP.C-11.1.apk` and `AMP.C-11.1.apk.sha256`.
   (Without a checksum the app refuses to download. GitHub's automatic asset digest is accepted as a fallback.)
6. Leave "Set as a pre-release" **off** and do **not** save as draft. Click **Publish release**.
7. Test: on a phone with the previous build open Settings > About > App Updates > Check for updates.

## Rules the app enforces
- versionCode must be higher than the installed one; same applicationId `com.aura.player`; same signing certificate.
- The APK must come from github.com / githubusercontent.com over HTTPS.
- A wrong checksum, wrong package, lower versionCode or different certificate deletes the file and shows an error.
- Never upload keystores, passwords or `keystore.properties` to the repository or a release.

## Important for apps that are already installed (10.1 - 10.3)
Those apps still run their old updater. To make them offer 11 and accept the download:
- Upload the files with their **exact** names, `AMP.C-11.1.apk` and `AMP.C-11.1.apk.sha256`. Do not download and re-upload them from a phone
  (phones rename the dots to underscores: `AMP_C-11_apk.sha256`, which old apps cannot match).
- Also paste this line in the release description as a safety net (old apps read it): `SHA-256: <the 64 hex characters from the .sha256 file>`
- Keep `versionCode: 55` in the description. Old apps check at most every 12 h (and the dialog appears about 10 s after opening the app); open
  Settings > About > App Updates > Check for updates to see it at once. From 10.4 on, every launch checks.

Note: versionCode jumps from 49 (10.5) to 55 (11.1) because 10.6 - 10.8 were not released from this source line. The updater compares versionCode only, so 55 is correctly newer than 54 (11), 53 (10.9) and 49.
