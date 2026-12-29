ACCESSIBILITY EVENT FILTER FIX - V2

Replace:
app/src/main/res/xml/phonepe_accessibility_service.xml

This version removes android:packageNames so the diagnostic service can verify
whether Android delivers accessibility events at all, including events from
Settings. The Kotlin service still processes transaction content only when
event.packageName equals com.phonepe.app.

After replacing:
1. Build and install the APK.
2. Android Settings > Accessibility > Maha UPI Tracker service: turn OFF, then ON.
3. Open Android Settings or another screen, then return to the tracker.
4. Open View Capture Diagnostics.
Expected diagnostic: "Non-PhonePe accessibility event received".
5. Then open PhonePe and check for "PHONEPE EVENT RECEIVED".

If no event appears, send the new log. Do not make another payment yet.

This patch is not compiled/device-tested. The visible diagnostic log formatting
may still show literal \n characters; that does not affect event reception.
