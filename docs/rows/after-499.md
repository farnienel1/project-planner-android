# Rows from branch after-499

## docs/ANDROID_KNOWN_ISSUES.md

| 2009 | **A quote whose signal goes right after its email marks its lines later, also one a colleague ordered in between** (28 Dec 2026; found by comparing with the iPhone's waiting branch, not seen happening). Each sent line's new status is handed to Firestore at once, from the list as the phone shows it, as on the website. Without a signal it goes out later, and a line a colleague ordered meanwhile would go from ordered back to sent for quote. The iPhone's next version doesn't mark a quote's lines without the server's answer | [Certain, from the code] It takes the signal going between the email and the marking, and a colleague ordering the same line before it is back | After launch: leave a quote's status unwritten when the server doesn't answer, as the iPhone (`MaterialRequestSender.recordStatuses`) |
