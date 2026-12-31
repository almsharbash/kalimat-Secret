# Sirr — Private Android Vault

Sirr is an offline-first Android vault for storing files in app-private storage. The launcher camouflage name is **الأدوات**.

## File storage policy

- Imported files are stored byte-for-byte in their original, unencrypted form.
- Exporting a file copies the original bytes back out; no file decryption is performed.
- The app-entry password is only a local access gate. Its salted SHA-256 verifier is not used to encrypt files.
- No cloud account or paid backend is required for local use.
- The app does not hide or run other installed applications.

## Backup and restore

- The vault can create a portable ZIP backup containing the original stored file bytes.
- A backup can be saved through Android's document picker to a local location or a connected document provider. If Google Drive is available as a document provider on the device, it can be selected there.
- Restore reads a previously created Sirr ZIP backup and imports its files into the local vault.
- Backup and restore are user-initiated. Automatic cloud sync and a dedicated Google Drive API integration are not yet implemented.
- Backups are unencrypted, so anyone with access to the backup file may be able to read its contents. Store and share them accordingly.

## Launcher camouflage

The launcher label is **الأدوات**. The app uses a transparent home-screen widget as its intended invocation route. The first tap opens a transparent touch surface; six more quick taps in the same small area complete the seven-tap sequence and open the password screen. A long pause or tapping outside the area restarts the count.

Add and test the widget before hiding the launcher icon. The hide action clears the in-memory session password, disables the normal launcher alias, and closes the visible vault activity. The widget remains the intended entry route.

Android launchers vary. This hides the launcher icon only; the app may remain visible in Android Settings, app management, and widget/share pickers. It does not provide system-wide invisibility.

## Build and validation

The GitHub Actions workflow in `.github/workflows/android.yml` runs unit tests, builds a debug APK, checks the APK permission table, and uploads the APK artifact. Check the workflow run and test the resulting APK on a physical device before relying on it.

A stable update signature is not configured by default. Do not uninstall an existing installation or replace it with this APK until signing compatibility and a safe copy of vault data are confirmed.

## Future cloud phase

A dedicated cloud integration, automatic backup scheduling, and additional providers are future work. No paid service or cloud provider is to be activated without the user's explicit approval.
