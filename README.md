# Maha UPI Tracker – Fresh Capture Build

Package: `com.mahaesuvidha.upitracker`

## Scope
- Reads PhonePe Accessibility text only; it does not click controls or initiate payments.
- Caches Mobile Number and Name from the first recipient/contact screen.
- Reads Amount from the next transfer/composer screen and saves one local record.
- Does not process receipt/result screens (successful, failed, cancelled, etc.). The record is saved before the later payment outcome screen, so the outcome does not control saving.
- The SQLite `transactions` table has exactly three declared columns: `mobile_number`, `name`, and `amount_paise`. SQLite's implicit `rowid` is used internally for listing/deleting and is not an additional declared field.
- No transaction ID, UTR, status, date, payment source, note, or other transaction data is stored.

## Setup
1. Open this project in Android Studio and allow Gradle sync.
2. Build and install the app.
3. Open Android Settings → Accessibility → Installed/Downloaded apps → Maha UPI Tracker and enable its service.
4. Return to the app. The button should show `PhonePe Capture Enabled`.

## Important limitations
- Capture depends on text exposed by PhonePe to Android Accessibility. If PhonePe hides a field or changes its screen layout, that field may not be detected.
- The first-two-screen classification is heuristic: the service stores a phone/name pair when found, then saves when a currency amount appears. Test with a non-sensitive low-value workflow before operational use.
- The schema upgrade resets the older database because the new requirement excludes all old columns. Existing records from the earlier schema are not retained.
- This source was reviewed and rewritten, but an Android build/device test could not be run in this environment because Gradle/Android SDK tooling is unavailable here.


## Updated Screen 1 / Screen 2 capture rule
- Screen 1 is recognized by `Select contact to pay`; only the mobile number is cached temporarily.
- Screen 2 is recognized by `Transfer Money to` plus `Banking name`; the Banking Name is extracted from its label/value.
- Amount extraction is restricted to Accessibility text nodes occurring after the Banking Name value.
- The record is saved when mobile number, Banking Name, and the amount below that name are all available.
- No third/result-screen terms are used.

Note: Accessibility traversal order is used as the available positional signal. Actual visual placement and event behavior must be verified on the target PhonePe version/device.
