# Maha UPI Tracker – Fresh 3 Fields

Package: `com.mahaesuvidha.upitracker`

## Saved data
Only these three transaction fields are stored:
- Mobile Number
- Name
- Amount

No payment status, UTR, transaction ID, date, note, or payment outcome is stored.

## Capture behaviour
- Reads PhonePe Accessibility text only.
- Uses nearby text around a mobile number to identify contact/search-result names.
- Rejects common interface labels such as `ALL CONTACTS`, `Search`, and `Recent` as names.
- Stores a record when mobile number, name, and amount are available.
- Ignores configured receipt/result screen terms and credential-related screens.

## Accessibility service reliability
Android controls whether an Accessibility Service remains enabled. An app cannot silently re-enable its own Accessibility Service after Android or the user turns it off. If the service switches off:
1. Open Android Settings > Accessibility > Downloaded/Installed apps > Maha UPI Tracker.
2. Enable the service again.
3. On Vivo devices, also check Settings > Battery > Background power consumption / App battery management and allow background operation for Maha UPI Tracker. Menu names vary by Funtouch OS version.

The app's button now distinguishes a recently active service heartbeat from a service that is merely marked enabled. This is diagnostic only; it does not force-start or bypass Android settings.

## Build
Open the project root in Android Studio, sync Gradle, then Build > Make Project.
