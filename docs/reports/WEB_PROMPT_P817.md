# Web prompt: P817, two answers Android still works out itself (the rest of P18)

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026: rulebook 1.179.0 (web 3c9d670), the iPhone's main
(ffb6a1c), Android's branch `rules-left`. Nobody has tried it. Rulebook, tests and the website's own calls only: no Firebase rules, index or
Functions change.

The rulebook has no function for either answer, so each app has its own. These are the two decisions left in Android's Kotlin.

## (a) One person with two accounts on one email: which one is the admin's

`rosterPeople(docs)` joins the accounts that share an email and keeps one. It keeps an admin's first, but it does not know who is an admin: the
caller must mark each row (`admin`, and `listed` for a late tie). Whose name, line manager and id a page shows then depends on who marked it.

| Where | `admin` is | `listed` is |
|---|---|---|
| Website, the roster (`lib/staff/userRosterUtils.ts:96`) | Super Admin, admin access, or the role `admin` | that, or manager, or operative mode |
| Rulebook, the lists on People (`rosterLists.ts:77`) | on the Admins list, **active and signed up** | always |
| Rulebook, Schedule booking (`bookingWizard.ts:107`) | `permissionLevelOf` is `admin` | can be booked at all |
| iPhone, the roster (`FirebaseBackend.swift:5411`) and Warnings (`WarningsComputation.swift:1007`) | as the website's roster | as the website's roster |
| Android: Warnings and the Weekly report (`withAdminMarks`, `ClashWarningRows.kt:26`) | `accountKind` from `parseUserDocument` is `admin` | not said |
| Android: 20 other places (Daily Overview, Home, Book labour, Timesheets, Deadlines, leave, search ...) | **not said** | not said |

So on Android, an older admin account and a newer manager account on one email give one person on Warnings and the other on Daily Overview. The
website and the iPhone keep the admin's on both.

**Please add** `rosterPeopleFromUsers(users)`:

- **Takes** the rows `parseUserDocument` gives, as they are.
- **Works out** `admin` and `listed` itself, as the website's roster does today, then folds with `rosterPeople`.
- **Answers** what `rosterPeople` answers: `{ people, userIdAliases }`, each person being the row that was kept, with every field it came with.

The website's `foldedRoster` calls it, so the rule is in one place. `rosterPeople` stays for callers that mark the rows themselves. People's lists
and Schedule booking keep their own meaning unless the owner says otherwise.

**Contract samples**, two accounts on one email unless it says so:

| Case | Kept |
|---|---|
| an older admin (signed up), a newer manager (signed up) | the admin |
| an admin by role only, a newer manager | the admin |
| a Super Admin with nothing else stored, a newer manager | the Super Admin |
| an admin who never signed up, a manager who has | the admin, as the website's roster today |
| a deactivated admin, an active manager | the admin, as the website's roster today |
| two managers, one signed up | the signed-up one |
| two managers, both signed up, one saved later | the later one |
| the same email in capitals and with a space after it | one person |
| no email on either | two people |
| three accounts | one person, two entries in `userIdAliases` |

**Question for the owner:** the fourth and fifth cases. People's lists already prefer the account that is in use; the roster does not. Should the
roster do the same? Until he says, it stays as the website's roster is today.

## (b) When Daily Overview may name who is unbooked

"Unbooked" is everybody who is in neither booking list. A list that has not arrived yet looks like an empty one, and then everybody is unbooked.

| Where | While a booking list is still empty and not answered | While the bank holidays load |
|---|---|---|
| Website (`dailyOverviewMayPublish`, `lib/daily-overview/buildDailyOverview.ts:439`, asked by Daily Overview and Home) | the day shows as soon as either list has a booking; the unbooked figure is "…" and nobody is named | the same: "…", nobody named |
| Android (`DailyOverviewData.kt:157`, the same test) | **the whole day waits** at "Loading…" | the day shows, with names |
| iPhone (`DailyOverviewView.swift`, `overviewInput`) | **does not ask**: it waits for the viewer's profile only, so everybody can be named as unbooked until the bookings arrive | does not ask |

**Without a signal** Android's test can never pass while either list has nothing saved on the phone. A company that has no manager bookings at all
would see "Loading…" for as long as the phone is offline, though its other bookings are saved. RULEBOOK §2 says Daily Overview shows the last
synced data. [Likely: read in the code, not tried.]

**Please add** `dailyOverviewShows(input)` to `lib/canonical/dailyOverview.ts`, and have the website call it:

- **Takes** `{ bookingsLoading, bookingCount, managerLoading, managerBookingCount, bankHolidaysLoading, offline }`. "Loading" means that the
  server has not answered yet. Bank holidays that could not be fetched are not loading. Without `offline` it is false.
- **Answers** `{ day, unbooked }`: whether the day may show, and whether the unbooked figure, the names and "Half-day unbooked" may.
- **Rule**, the website's today: `unbooked` is true when neither list is both loading and empty, and the bank holidays are not loading. `day` is
  true when `unbooked` is, or when either list has a booking.

**Contract samples:**

| Labour bookings | Manager bookings | Bank holidays | Signal | `day` | `unbooked` |
|---|---|---|---|---|---|
| loading, 0 | loading, 0 | loaded | yes | no | no |
| answered, 4 | loading, 0 | loaded | yes | yes | no |
| loading, 0 | answered, 1 | loaded | yes | yes | no |
| answered, 0 | answered, 0 | loaded | yes | yes | yes |
| loading, 2 | loading, 1 | loaded | yes | yes | yes |
| answered, 4 | answered, 1 | loading | yes | yes | no |
| answered, 0 | answered, 0 | loading | yes | no | no |
| loading, 4 | loading, 0 | loaded | **no** | yes | the owner's answer |
| loading, 0 | loading, 0 | loaded | **no** | the owner's answer | no |

**Questions for the owner**, both without a signal:

1. Bookings are saved on the phone, but one of the two lists is empty. Suggested: show the day, and "…" for unbooked, because the phone cannot
   know. The iPhone names people today.
2. Nothing is saved at all. Suggested: say that the day needs a connection, in place of "Loading…". The words belong in the rulebook too.

## After it

- **Android:** `withAdminMarks` goes, and every page that folds the roster asks `rosterPeopleFromUsers` (known issue #10). Daily Overview asks
  `dailyOverviewShows` (known issue #1290).
- **iPhone, in an iOS session:** `foldRosterBySameEmail` and `unbookedPeopleOnePerEmail` stop marking rows in Swift; Daily Overview asks
  `dailyOverviewShows` before it names anybody.
