Fresh implementation scope: only Mobile Number, Name and Amount are persisted. The first screen supplies recipient details; the second screen supplies amount and triggers local save. Later result/receipt screens are ignored. No OCR, MediaProjection, export, manual transaction entry, payment status, transaction identifiers, dates, notes, or payment-source fields remain.


## Amount capture validation update (2026-12-31)
- Amount is read only from the editable `ENTER AMOUNT OR CHAT` input node (or its matching accessibility hint/description).
- Accept 1 to 6 whole-number digits; optional 1-2 decimal digits are supported. Values with more than 6 whole-number digits are rejected.
- Save is delayed until the input value remains unchanged for 800 ms, then the current PhonePe screen, Banking Name, and amount are rechecked before inserting.
- After a successful insert, the capture session preferences are cleared. Android Accessibility Service remains enabled; only this capture session ends.
- Device-level Accessibility tree behavior and the 800 ms quiet period require real PhonePe device testing.
