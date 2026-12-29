# Maha UPI Tracker

A local-first Android application for manually recording UPI and other payment transactions.

## Features
- Record Credit and Debit transactions.
- Select PhonePe, Google Pay, Other UPI, Cash or Bank as the source.
- Store transaction date, person/business, amount and optional note.
- Search by name, note or date; filter by payment source.
- Credit/debit summary totals.
- Tap a transaction to view details or delete it.
- Export all records to CSV using Android's document picker.
- SQLite storage on the device; no account, server or network permission required.

## Important scope
The app does not connect to PhonePe or Google Pay and cannot import their private transaction histories. All records are entered by the user. No SMS, Call Log, Accessibility or notification permissions are requested. The database is local to the app and is removed if app data is cleared or the app is uninstalled (unless separately backed up by the user).

## Build in Android Studio
1. Install Android Studio with Android SDK Platform 35 and JDK 17.
2. Open this project folder (`MahaUPITracker`).
3. Allow Gradle sync to finish.
4. Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
5. The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, compile/target SDK 35 and minimum SDK 23.

## GitHub Actions
Push this folder to a GitHub repository. The workflow at `.github/workflows/android.yml` builds a debug APK on pushes to `main`/`master`, pull requests, and manual workflow dispatch. Download the artifact named `Maha-UPI-Tracker-debug-apk` from the completed Actions run.

## Package
`com.mahaesuvidha.upitracker`
