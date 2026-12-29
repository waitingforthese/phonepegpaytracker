MAHA UPI TRACKER - PHONEPE THREE-SCREEN CAPTURE PATCH

This patch implements the agreed three-screen flow:
1. Recipient/contact screen: capture full mobile number and visible recipient name if exposed.
2. Transfer composer: capture Banking name and amount into the same temporary cache session.
3. Green Payment Successful screen: verify final receipt amount exactly matches composer amount,
   verify masked phone suffix when shown, then save one Debit transaction to SQLite.

Temporary cache:
- Android app-private SharedPreferences (not cloud).
- 5-minute session timeout.
- Cleared after success, failure/cancel, or failed receipt validation.
- New recipient number starts a new session.
- PIN/OTP/password screens are ignored.
- No clicks or payment initiation are automated.

Install:
1. Replace PhonePeCaptureService.kt, MainActivity.kt and phonepe_accessibility_service.xml
   at the exact project paths.
2. Build and install the APK.
3. Re-enable the Accessibility Service once after installing.
4. Run a small test using exactly the three screens.
5. In Maha UPI Tracker, open View Capture Diagnostics and send the log if it does not save.

Important limitations:
- Accessibility text availability varies by PhonePe version and screen.
- The service can only capture text exposed by Android Accessibility. If a screen has no readable
  nodes, OCR would be a separate feature and is not included in this patch.
- The code has not been built or device-tested in this environment. Verify compilation and test
  before relying on transaction capture.
- Do not share PIN/OTP or other credentials.
