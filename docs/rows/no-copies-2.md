# Rows from branch no-copies-2

Words and figures Android had its own copy of, now read from the rulebook (1.176.0).

## docs/ANDROID_KNOWN_ISSUES.md

| 960 | What an empty Tasks list says, on the hub and on a job's Tasks page (parity A42). **The words are now the rulebook's and the website's** (branch `no-copies-2`, `TASK_COPY.empty`, picked as web `TaskList` picks them): "Nothing assigned to you" / "Tasks assigned to you will show here.", "No active tasks" / "Create a task to get work moving.", "Nothing overdue" / "Every active task is on time.", "No completed tasks yet" / "Completed tasks show here with who finished them.". Without an answer the page says "Couldn't load the rules — try again". [Certain, from both sources] The iPhone still has longer sentences of its own (`TasksDetailView.swift` :415, `ProjectDetailView.swift` :2799), for example "No overdue tasks" and "No completed tasks"; Android had copied those. | Low | Nothing on Android. For an iOS session: read `TASK_COPY.empty` in both views, so all three apps say the same. |
