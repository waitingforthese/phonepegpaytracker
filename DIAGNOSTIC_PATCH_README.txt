MAHA UPI TRACKER - PHONEPE DIAGNOSTIC PATCH

Replace these two files in the existing project:
1. app/src/main/java/com/mahaesuvidha/upitracker/PhonePeCaptureService.kt
2. app/src/main/java/com/mahaesuvidha/upitracker/MainActivity.kt

Build and install the APK. Confirm PhonePe Live Capture Accessibility is enabled.
Perform one small test payment. Open Maha UPI Tracker > View Capture Diagnostics.
Use Copy Log and paste the log into this chat.

Privacy: diagnostics store only event types, node counts, boolean detection results,
save-check results and database insert status. No screen text, names, phone numbers,
UPI IDs, PINs, OTPs or account details are recorded.

This is a diagnostic build patch, not a tested production release. Accessibility
parsing is best-effort. It does not click or initiate payments and skips PIN/OTP screens.
