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
