MAHA UPI TRACKER - PHONEPE OCR FEASIBILITY PROTOTYPE

Purpose
- Adds an opt-in Android MediaProjection capture path and on-device Google ML Kit OCR.
- Keeps the existing AccessibilityService source in the project.
- This is an OCR feasibility/diagnostics prototype only. It does NOT insert transactions.

How to test
1. Build and install the APK using the existing GitHub Actions workflow.
2. Open Maha UPI Tracker and tap "Start PhonePe OCR Prototype".
3. Accept Android's screen-capture permission prompt.
4. Open PhonePe and navigate through the recipient and transfer composer screens.
5. Look for Toast messages such as RECIPIENT, TRANSFER_COMPOSER, SUCCESS_RECEIPT.
6. Tap "Stop OCR Prototype" when finished.

Capture behavior
- Screen frames are analyzed on-device in memory.
- Recognized raw text and screenshots are not written to disk or diagnostic logs.
- Only screen category and non-sensitive line count are stored for diagnostics.
- OCR results containing PIN/OTP/password-related phrases are discarded.
- OCR is rate-limited to approximately one processing pass per second.
- Android may show an ongoing foreground notification while projection is active.
- Android can stop projection; user may need to grant permission again.

Important limitations
- OCR classification is heuristic and may miss or misclassify PhonePe layouts.
- MediaProjection is user-consented and not guaranteed to survive all app/device transitions.
- No transaction save is implemented in this prototype. Successful receipt OCR must be validated on-device before integrating the existing transaction database.
- This project has not been built or tested on a physical Vivo device in this environment.
