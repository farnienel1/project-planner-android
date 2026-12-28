#!/usr/bin/env python3
"""Steps 52 and 62 of docs/release/PHONE_WALKTHROUGH.md on the walk's phone emulator, done from the computer.

usage: whole-app-walk-hand.py WALK_DIR

Both steps stop the app itself (swiped away; killed behind the camera), and a test lives and dies with the app it tests. So
this drives the app as a finger does: what is on the screen comes from `uiautomator dump`, taps go through `input`, the
finger on the sensor through the emulator's console. The walk's own build talks to the Firebase emulators also when it is
started from its icon (WalkStart.kt), and WalkAdminHandTest has signed the admin in. Writes WALK_DIR/part-5-admin-hand
as WalkBook.kt does: progress.tsv, pictures, and `finished` at the end.
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "us.projectplanner.android"
CAMERA = "com.android.camera2"
PIN = "1111"
folder = pathlib.Path(sys.argv[1]) / "part-5-admin-hand"
folder.mkdir(parents=True, exist_ok=True)
log = (folder / "hand.log").open("a", encoding="utf-8")


def adb(*args, seconds=40, binary=False):
    try:
        done = subprocess.run(["adb", *args], capture_output=True, timeout=seconds)
    except subprocess.TimeoutExpired:
        print("too long:", args, file=log, flush=True)
        return b"" if binary else ""
    return done.stdout if binary else (done.stdout + done.stderr).decode("utf-8", "replace").strip()


def shell(command, seconds=40):
    return adb("shell", command, seconds=seconds)


class Node:
    def __init__(self, raw):
        self.text = raw.get("text") or ""
        self.hint = raw.get("hint") or ""
        self.said = raw.get("content-desc") or ""
        self.id = raw.get("resource-id") or ""
        self.kind = raw.get("class") or ""
        self.app = raw.get("package") or ""
        self.checkable = raw.get("checkable") == "true"
        self.checked = raw.get("checked") == "true"
        self.box = tuple(int(n) for n in re.findall(r"-?\d+", raw.get("bounds") or "[0,0][0,0]"))

    @property
    def middle(self):
        x1, y1, x2, y2 = self.box
        return (x1 + x2) // 2, (y1 + y2) // 2

    def holds(self, other):
        return self.box[0] <= other.box[0] and self.box[1] <= other.box[1] and self.box[2] >= other.box[2] and self.box[3] >= other.box[3]


def screen():
    """Everything in the window in front. Asked again while the page does not come to rest."""
    for _ in range(4):
        said = shell("rm -f /sdcard/walk.xml; uiautomator dump /sdcard/walk.xml >/dev/null 2>&1; cat /sdcard/walk.xml")
        start = said.find("<?xml")
        if start >= 0 and "</hierarchy>" in said:
            try:
                return [Node(n) for n in ET.fromstring(said[start:said.rindex("</hierarchy>") + 12]).iter("node")]
            except ET.ParseError as problem:
                print("dump:", problem, file=log, flush=True)
        time.sleep(1)
    return []


def words(nodes):
    seen = []
    for n in nodes:
        for w in (n.text, n.said):
            if w and w not in seen:
                seen.append(w)
    return seen


def find(nodes, pattern):
    """The last (topmost) thing with these words; its text first, then what it is called for a screen reader."""
    at = [n for n in nodes if re.fullmatch(pattern, n.text)] or [n for n in nodes if re.fullmatch(pattern, n.said)]
    return at[-1] if at else None


def wait(pattern, seconds=30):
    end = time.time() + seconds
    while True:
        nodes = screen()
        if find(nodes, pattern) or time.time() > end:
            return nodes


class NotThere(Exception):
    pass


pictures = 0


def shot(name):
    global pictures
    pictures += 1
    time.sleep(0.7)
    (folder / f"{pictures:03d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def press(node):
    x, y = node.middle
    shell(f"input tap {x} {y}")
    time.sleep(1.2)


def tap(pattern, seconds=30, scroll=False):
    end = time.time() + seconds
    while True:
        nodes = screen()
        node = find(nodes, pattern)
        # Not half under the bar at the bottom.
        if node and (not scroll or node.middle[1] < 2000):
            press(node)
            return node
        if time.time() > end:
            raise NotThere(f'"{pattern}" is not on the screen: {words(nodes)[:18]}')
        if scroll:
            shell("input swipe 540 1700 540 1000 400")
        time.sleep(0.8)


def finger():
    """A finger on the sensor, and off it."""
    print("finger:", adb("emu", "finger", "touch", "1"), file=log, flush=True)
    time.sleep(0.5)
    adb("emu", "finger", "remove")
    time.sleep(1)


def running():
    return shell(f"pidof {APP}")


def among_the_open_apps():
    """Whether the phone's list of open apps has the app's card."""
    return re.search(r"Recent #\d+: Task\{[^\n]*\b" + re.escape(APP) + r"(?![\w.])", shell("dumpsys activity recents")) is not None


def start_the_app():
    print(shell(f"monkey -p {APP} -c android.intent.category.LAUNCHER 1")[-200:], file=log, flush=True)
    time.sleep(4)


def home_page(seconds=60):
    end = time.time() + seconds
    while True:
        nodes = screen()
        if find(nodes, "Not now"):  # The app's own offer to lock it, now that the phone has a screen lock.
            shot("the-offer-to-lock")
            press(find(nodes, "Not now"))
            continue
        if find(nodes, "Hi, Ada"):
            return nodes
        if time.time() > end:
            raise NotThere(f"Home does not show: {words(nodes)[:18]}")
        if find(nodes, "Home") and find(nodes, "More"):
            press(find(nodes, "Home"))
            shell("input swipe 540 700 540 1700 300")
        time.sleep(1)


def write(*cells):
    with (folder / "progress.tsv").open("a", encoding="utf-8") as book:
        book.write("\t".join(re.sub(r"[\t\n\r]+", " ", c).strip() for c in cells) + "\n")


def step(number, did, body):
    """`body` adds what is wrong to its first list, and what this phone could not do to its second."""
    write("start", number, "ada", did)
    wrong, blocked = [], []
    try:
        saw = body(wrong, blocked)
    except Exception as problem:  # noqa: BLE001 - whatever stops a step is its result
        wrong.append(str(problem) if isinstance(problem, NotThere) else f"{type(problem).__name__}: {problem}")
        shot(f"{number}-stopped")
        saw = f"on the screen: {words(screen())[:15]}"
    result = "FAULT" if wrong else "BLOCKED HERE" if blocked else "OK"
    write("done", number, "ada", did, " / ".join(wrong + [f"blocked here: {b}" for b in blocked] + [saw])[:900], result)
    print(number, result, wrong, blocked, saw, flush=True)


def a_finger_the_phone_knows():
    """Sets a PIN and enrols a finger in the phone's settings. True when the phone knows the finger."""
    print("set-pin:", shell(f"locksettings set-pin {PIN}"), file=log, flush=True)
    shell("am start -a android.settings.FINGERPRINT_ENROLL")
    end = time.time() + 180
    touches = 0
    while time.time() < end:
        nodes = screen()
        now = words(nodes)
        print("enrol:", now[:12], file=log, flush=True)
        if any(re.search("fingerprint added", w, re.I) for w in now):
            shot("a-finger-the-phone-knows")
            button = find(nodes, "(?i)done")
            if button:
                press(button)
            break
        typed = [n for n in nodes if "EditText" in n.kind]
        if typed:
            shell(f"input text {PIN}")
            shell("input keyevent ENTER")
            time.sleep(2)
            continue
        button = find(nodes, "(?i)(i agree|agree|more|next|start|continue|ok|got it)")
        if button and touches == 0:
            press(button)
            continue
        finger()
        touches += 1
    shell("input keyevent HOME")
    known = re.search(r'"count":(\d+)', shell("dumpsys fingerprint"))
    print("fingers known:", known and known.group(0), file=log, flush=True)
    return bool(known and int(known.group(1)) > 0)


def the_lock_switch():
    """Settings' "Lock with …" and whether it is on."""
    home_page()
    tap("More")
    tap("Settings", scroll=True)
    end = time.time() + 40
    while True:
        nodes = screen()
        row = find(nodes, "Lock with .*")
        if row:
            switch = [n for n in nodes if n.checkable and (n.holds(row) or row.holds(n))]
            return row, bool(switch and switch[0].checked)
        if time.time() > end:
            raise NotThere(f"The lock is not in Settings: {words(nodes)[:18]}")
        shell("input swipe 540 1500 540 1000 400")
        time.sleep(0.8)


def confirm(known):
    """The phone's own question: the finger, or the PIN when the phone knows no finger."""
    time.sleep(2)
    nodes = screen()
    asked = words(nodes)
    if known:
        finger()
        time.sleep(2)
        if find(screen(), "(?i)use pin"):
            finger()
    else:
        shell(f"input text {PIN}")
        shell("input keyevent ENTER")
    time.sleep(2)
    return asked


def the_phones_question(title, seconds=12):
    """The words of the phone's own question [title] over the app (a window of the phone's, not the app's); [] when it does not come."""
    end = time.time() + seconds
    while True:
        asked = words([n for n in screen() if n.app and n.app != APP])
        if title in asked:
            return asked
        if time.time() > end:
            return []
        time.sleep(1)


def step_52(wrong, blocked):
    known = a_finger_the_phone_knows()
    if not known:
        blocked.append("the fingerprint: this phone took no finger (hand.log), so the lock was tried with its PIN")
    how = "fingerprint" if known else "screen lock"
    start_the_app()
    row, on = the_lock_switch()
    # A phone made for a face too (Android 14's emulator says so of itself) has "biometrics" for the two (AndroidDeviceLock.kt).
    face_too = "android.hardware.biometrics.face" in shell("pm list features")
    name = "biometrics" if face_too else "fingerprint"
    if known and name not in row.text + row.said:
        wrong.append(f"The phone knows a finger{' and can know a face' if face_too else ''}, but the switch says {row.text or row.said}")
    if on:
        wrong.append("The lock was on to begin with")
    press(row)
    confirm(known)
    row, on = the_lock_switch()
    shot("the-lock-is-on")
    if not on:
        wrong.append("The switch is not on")
    # Swiped away, from the list of open apps.
    if not among_the_open_apps():
        wrong.append("The app is not in the phone's list of open apps, so nothing says whether the swipe takes it away")
    shell("input keyevent HOME")
    time.sleep(1.5)
    shell("input keyevent APP_SWITCH")
    time.sleep(2.5)
    shot("the-open-apps")
    # The phone's own tip over the list ("Select text and images …", shown once) takes the first touch: then once more.
    shell("input swipe 540 1200 540 100 250")
    time.sleep(3)
    away = "swiped away"
    if among_the_open_apps():
        # The test phone's list took that quick swipe as a touch and put the card back: now a finger held down, moved up and let go.
        shell("input motionevent DOWN 540 1500; for y in 1400 1250 1100 950 800 650 500 350 200 100; do input motionevent MOVE 540 $y; done; input motionevent UP 540 100")
        time.sleep(3)
        shot("the-open-apps-after-the-swipe")
    if among_the_open_apps():
        # What the list itself asks of Android when a card is swiped off it.
        for task in re.findall(r"Recent #\d+: Task\{\S+ #(\d+)[^\n]*\b" + re.escape(APP) + r"(?![\w.])", shell("dumpsys activity recents")):
            print("task", task, "taken off the list:", shell(f"am stack remove {task}"), file=log, flush=True)
        time.sleep(3)
        away = "taken off the list of open apps by Android's own order (the test phone's list put the card back after each swipe)"
    if among_the_open_apps():
        wrong.append("The app is still among the open apps after the swipe")
    if running():
        # Android may keep the process of an app that is gone from the list, until it needs the room: that end is brought on here.
        shell("input keyevent HOME")
        time.sleep(2)
        shell(f"am kill {APP}")
        time.sleep(1)
        away += "; its process stayed, so it was closed as Android does"
        if running():
            wrong.append("The app is still running after the swipe")
    shell("input keyevent HOME")
    start_the_app()
    shot("opened-again")
    asked = words(screen())
    # The phone's question is over the page: go back from it, as a person would to read the page.
    if not any("is locked" in w for w in asked):
        shell("input keyevent BACK")
        time.sleep(2)
    nodes = wait("Project Planner is locked", 15)
    shot("project-planner-is-locked")
    if not find(nodes, "Project Planner is locked"):
        wrong.append(f"It does not say Project Planner is locked: {words(nodes)[:10]}")
    button = find(nodes, "Unlock with .*")
    if not button:
        raise NotThere(f"There is no Unlock button: {words(nodes)[:10]}")
    label = button.text or button.said
    press(button)
    question = the_phones_question("Unlock Project Planner")
    if not question:
        wrong.append(f"{label} did not make the phone ask for the {how}: {words(screen())[:8]}")
    confirm(known)
    try:
        home_page(40)
    except NotThere as problem:
        wrong.append(f"It did not open: {problem}")
    shot("unlocked")
    row, on = the_lock_switch()
    press(row)
    confirm(known)
    row, on = the_lock_switch()
    if on:
        wrong.append("The switch did not go off again")
    shot("the-lock-is-off-again")
    return f"With the {how}. {away}. Opened again it asked {asked[:4]}, then the page: {words(nodes)[:5]}. {label} asked {question[:4]}, then opened Home. The switch is off again"


def step_62(wrong, _blocked):
    shell(f"am force-stop {APP}")
    start_the_app()
    home_page()
    tap("Projects")
    tap("All · .*")
    tap(".*Harbour Street.*")
    tap("My Tasks", scroll=True)
    tap("New task")
    nodes = wait("New task", 20)
    field = [n for n in nodes if "EditText" in n.kind]
    if not field:
        raise NotThere(f"There is nothing to type in: {words(nodes)[:15]}")
    press(field[0])
    shell("input text Fit%sthe%shandrail")
    time.sleep(1)
    shell("input keyevent BACK")  # The keyboard.
    time.sleep(1)
    shot("new-task-typed")
    tap("Take photo", scroll=True, seconds=60)
    end = time.time() + 40
    while CAMERA not in {n.app for n in screen()} and time.time() < end:
        time.sleep(1)
    before = running()
    for _ in range(5):
        time.sleep(3)
        shell(f"am kill {APP}")
        time.sleep(1)
        if not running():
            break
    if not before or running():
        wrong.append(f"The app was not closed behind the camera (its process: {before!r}, then {running()!r})")
    shot("the-camera-after-am-kill")
    end = time.time() + 60
    pressed = 0
    while True:
        nodes = screen()
        done = [n for n in nodes if n.id.endswith("/done_button")]
        shutter = [n for n in nodes if n.id.endswith("/shutter_button")]
        if done:
            shot("the-photo-taken")
            press(done[0])
            break
        if shutter and time.time() - pressed > 8:
            press(shutter[0])
            pressed = time.time()
        if time.time() > end:
            raise NotThere(f"The camera took no photo: {words(nodes)[:12]}")
        time.sleep(1)
    time.sleep(5)
    if find(screen(), "Project Planner is locked"):
        wrong.append("The app was still locked although step 52 turned the lock off")
    # The form comes back where it was left, half way down: its photo first, then up to its title and what was typed.
    wait("Create task", 60)
    shot("the-app-again")
    # On the way up a swipe can count as a tap on the box for details: the keyboard opened on 28 December, the swipes down again
    # typed "TT TT" and the photo, which had been on the screen, was not found. So it is looked for before the way up.
    for _ in range(4):
        shell("input swipe 540 1700 540 900 400")
    time.sleep(1)
    low = words(screen())
    shot("the-app-again-its-photo")
    # The photo's own line, by the name the form gives it. (Its help line, "Photos (JPG, PNG, WebP, HEIC) or PDF, up to 10 MB", is always there.)
    photo = [w for w in low if re.fullmatch(r"(?i)photo\.jpe?g", w.strip())]
    if not photo:
        wrong.append(f"The photo is not on the form: {low[:20]}")
    for _ in range(8):
        shell("input swipe 540 900 540 1900 300")
    nodes = wait("New task", 10)
    shot("the-app-again-its-top")
    top = words(nodes)
    if not find(nodes, "New task"):
        wrong.append(f"The app does not open on New task: {top[:12]}")
    typed = [n.text for n in nodes if "EditText" in n.kind]
    if not any("Fit the handrail" in t for t in typed):
        wrong.append(f"What was typed is gone: {typed[:4]}")
    return f"Closed behind the camera (process {before}). Back on New task with {typed[:1]} and the photo {photo[:3]}"


shell("settings put system screen_off_timeout 1800000")
shell("svc power stayon true")
shell("wm dismiss-keyguard")
step("52", "Settings, Lock with fingerprint on; swipe the app away, open it, unlock; off again", step_52)
step("62", "New task, typed; Take photo; the app closed behind the open camera (am kill); the photo taken and accepted", step_62)
(folder / "finished").write_text("yes")
