# Project implementation notes

## Source ZIP review
The supplied archive contained only `PhonePeGooglePayHistory.kt`. It mixed Kotlin, AndroidManifest XML and layout XML in one file; used invalid AndroidX package references; attempted undocumented PhonePe/Google Pay intents; and inserted placeholder transactions after receiving a response. The new project separates Android resources and Kotlin source, removes the unsupported intents and never inserts sample/fake transactions.

## Data model
Amounts are stored as integer paise (`Long`) to avoid floating-point rounding in database storage. Display formatting converts to INR. Dates use ISO `yyyy-MM-dd` for reliable sorting and CSV output.

## Privacy
No INTERNET, READ_SMS, RECEIVE_SMS, READ_CALL_LOG, notification-listener, or accessibility permission is declared. The only external file operation is user-initiated CSV export through Android's Storage Access Framework.
