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


## Fixed PhonePe capture zones (semantic anchors)
The two supplied reference screenshots define these capture areas:
- Zone A — Search/contact screen: read the mobile number in the top search field and the matching contact name + displayed mobile number in the result row.
- Zone B — Transfer screen: read the complete value following `Banking name:` and the amount shown in the amount-entry row.
- Values are identified using visible text labels and nearby Accessibility nodes, not hard-coded pixel coordinates. This is intentional: screen resolution, font scale, and device layout can change, while absolute coordinates would become unreliable.


## Zone B wrapped-name handling
The `Banking name:` value is assembled across adjacent Accessibility text nodes when PhonePe wraps the beneficiary name. For the supplied example, `SNEHA RAHUL JAGTAP` + `PATIL` is treated as one complete name. The amount is read separately from the ₹ amount field. This uses semantic text nodes rather than screen coordinates.


## Immediate session close
After the first screen is recognized, the app temporarily stores the mobile number. On the second screen it captures the complete Banking Name and amount. As soon as all three values are available and the local database insert succeeds, it clears temporary values and marks the PhonePe capture session inactive. Further PhonePe events are ignored until a new first-screen search result (`Select contact to pay` / `New Mobile Number` with a valid mobile number) is detected. The Android Accessibility service remains enabled so a future capture can start without asking the user to re-enable it.


## Accessibility enable button fix (V6)
The main-screen button now checks Android's enabled Accessibility Services list before opening Settings. If the service is already enabled, tapping the button only shows an "already enabled" message and does not reopen the consent screen. If Android/Vivo actually disables the service, the button opens Accessibility Settings so the user can re-enable it. The app does not silently grant or bypass Accessibility permission.


## V7 parsing corrections
- Beneficiary name parsing prioritizes the explicit `Banking name:` label and joins wrapped continuation lines (example: `SNEHA RAHUL JAGTAP` + `PATIL`).
- Search-result name parsing checks the last mobile-number occurrence first, which is typically the contact row rather than the search input.
- Amount parsing now selects the last currency value in Accessibility traversal order, to avoid taking an older ₹1 bubble displayed above the amount-entry field. This is still dependent on the PhonePe Accessibility tree order; verify on device.
- Android Accessibility permission is controlled by Android/Vivo. The app cannot grant or retain that permission if the OS turns it off or resets it after reinstall/update. The in-app button only opens Settings when the service is not enabled.


## Accessibility diagnostics button (V8)
The app includes an `Accessibility Logs` button. It records timestamped app observations and service lifecycle callbacks (`onServiceConnected`, `onInterrupt`, `onUnbind`, `onDestroy`), plus observed changes to Android's enabled-accessibility-services setting while the app is foregrounded (2-second polling). Logs are stored privately in app storage and can be viewed, cleared, or exported as a text file.

Important platform limitation: Android does not tell an ordinary app which other app/person/system component changed the secure Accessibility setting, nor does it provide a reliable reason code. Therefore the log can show when the app observed the service enabled/disabled and whether Android invoked lifecycle callbacks, but it cannot conclusively name the actor or cause. If the toggle is switched off while Maha UPI Tracker is not running, the next app open records the current OFF state but cannot reconstruct the exact time/actor.
