# Sirr — Private Android Vault

Sirr is an offline-first Android vault project. Its goal is to store imported files, photos, documents, and APK files encrypted in app-private storage.

## Security status

This repository is an initial project setup, not a production-ready security product. The starter implementation must be built, tested, and reviewed before use with sensitive data.

- Password-based encryption using AES-256-GCM.
- Password-derived keys using PBKDF2-HMAC-SHA256.
- Local encrypted storage; no paid cloud service or remote backend is required.
- Imported APK files are stored as encrypted files only; the app does not hide installed applications.
- There is no password recovery. Losing the password can make the vault data inaccessible.

## Build

The GitHub Actions workflow in `.github/workflows/android.yml` is intended to build a debug APK. Check the workflow run and test the resulting APK on a device before relying on it.

## Planned validation

- Verify Android Gradle build and dependency compatibility.
- Test import, encrypted storage, listing, deletion, and export/open flows.
- Review key derivation, nonce handling, file integrity, and error handling.
- Test on supported Android versions and devices.
- Add safe lock/recovery behavior before considering launcher-icon hiding.



## Transparent seven-tap home-screen widget

After the first setup and password creation, add the **transparent widget** from the Android home-screen widget picker before hiding the Sirr launcher icon. Its default minimum footprint is 1×1 cells; the launcher may allow resizing it larger (for example 2×2).

The widget's first tap opens a fully transparent touch surface and counts as the first tap. Six more quick taps in the same small touch area (within about 48 dp) complete the seven-tap sequence and open Sirr's password screen. A gap longer than 1.5 seconds or tapping outside that area restarts the count. Press Back to cancel the transparent surface.

Only after confirming the widget works should the user hide the Sirr launcher icon. To restore the icon, invoke the widget, complete the seven taps, unlock Sirr, and choose **Restore Sirr icon**. Removing the widget does not delete vault files, but the launcher icon may need to be restored through Android's app settings or by reinstalling/enabling the launcher component; therefore keep the widget in place.

Android launchers vary: widget sizing, placement, and visibility may differ. This hides the launcher icon only; Sirr may remain visible in Android Settings, app management, and widget/share pickers. The transparent widget does not create a truly empty launcher area and its touch surface temporarily intercepts screen taps while the seven-tap gate is active.


## Session exit and future cloud phase

The unlocked vault screen provides **Hide vault and log out**. Activating it clears the in-memory session password, returns the UI to the locked state, and disables the normal launcher alias. The transparent home-screen widget remains the intended entry route. Users should add and test the widget before hiding the launcher icon.

Cloud sync, remote backup, accounts, and server integration are intentionally out of scope for this phase. The current release remains local/offline-first. A later, separately planned phase may add cloud connectivity after storage, encryption, recovery, and local behavior are validated; no paid service or cloud provider is to be activated without the user's explicit approval.


## Lock and hide after a storage session

Use **إخفاء الخزنة وتسجيل الخروج** when finished. The app clears its in-memory session password, disables the normal launcher alias, and closes the visible vault activity. The transparent widget remains the intended entry route. After seven taps, the password screen appears; after unlocking, **Restore Sirr icon** can re-enable the launcher icon. The hide action does not delete vault contents.


## Launcher hiding verification

The launcher-hiding workflow now runs the crypto unit tests and an Android emulator instrumentation test before building and uploading the APK. The instrumentation test checks the launcher-visible activity list after hiding and restoring the launcher alias. This is a regression check; final confirmation is still required on a physical Samsung device.

The app manifest removes the AndroidX Core dynamic-receiver permission request because this app does not use the corresponding ContextCompat dynamic receiver API. CI checks the built APK permission table and fails if any permission request remains.

A stable update signature is not configured by default. Do not uninstall an existing installation or replace it with this APK until signing compatibility and a safe copy of vault data are confirmed.
