# Rows from branch review-lows-help-gate-close

## docs/ANDROID_KNOWN_ISSUES.md

| 442 | A gate's Delete my account (A4, A5, A22) bar title: iOS `GateAccountActions` puts `DeleteMyAccountView` (whose own `.navigationTitle` is "Delete your account?", `.inline`) in a sheet and sets `.navigationTitle("Delete my account")` on it again from outside (`GateAccountActions.swift` :66–78); Android shows "Delete your account?" everywhere, as Settings › Delete my account on both apps. "Close" is now at the start of the bar with the title centred, as iOS `.cancellationAction` (branch `review-lows-help-gate-close`) | [Guessing] which of the two titles SwiftUI shows for the outer and inner `.navigationTitle` was not seen on a phone; wording only | Compare on a real iPhone (owner check); if iOS shows "Delete my account" on the gates, Android passes that UI text to the gate's page. |
