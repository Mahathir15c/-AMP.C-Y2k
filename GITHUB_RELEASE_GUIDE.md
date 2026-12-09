# Publishing an AMP.C update on GitHub (10.2 updater)

Repository: https://github.com/Mahathir15c/-AMP.C-Y2k

The app reads `https://api.github.com/repos/Mahathir15c/-AMP.C-Y2k/releases/latest`. GitHub returns only the newest
**published, non-draft, non-pre-release** release there.

## Steps for every release (example: 10.2, versionCode 46)
1. Build with the Colab notebook (`AMP.C_Build_og23.ipynb`) using **the same signing key as the installed app**.
   It produces `AMP.C-10_2.apk` and `AMP.C-10_2.apk.sha256`.
2. GitHub > Releases > **Draft a new release**.
3. Tag: `v10.2` (create it on publish). Title: `AMP.C 10.2`.
4. Description - write the notes, and add this line exactly (the app compares this number, not the name):
   `versionCode: 46`
5. Attach **both** files: `AMP.C-10_2.apk` and `AMP.C-10_2.apk.sha256`.
   (Without a checksum the app refuses to download. GitHub's automatic asset digest is accepted as a fallback.)
6. Leave "Set as a pre-release" **off** and do **not** save as draft. Click **Publish release**.
7. Test: on a phone with the previous build open Settings > About > App Updates > Check for updates.

## Rules the app enforces
- versionCode must be higher than the installed one; same applicationId `com.aura.player`; same signing certificate.
- The APK must come from github.com / githubusercontent.com over HTTPS.
- A wrong checksum, wrong package, lower versionCode or different certificate deletes the file and shows an error.
- Never upload keystores, passwords or `keystore.properties` to the repository or a release.
