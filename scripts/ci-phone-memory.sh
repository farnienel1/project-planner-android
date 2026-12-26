#!/bin/bash
# The Android 10 emulator image doesn't read the memory size today's emulator gives it, so every program there, Android's own
# system too, gets 16 MB and the phone falls over ("Failed to allocate ... growth limit 16777216"). This sets what a real phone
# of 2019 has and starts Android again with it. Only for a test emulator: it needs `adb root`.
set -euo pipefail
adb root
adb wait-for-device
adb shell setprop dalvik.vm.heapgrowthlimit 256m
adb shell setprop dalvik.vm.heapsize 512m
adb shell stop
adb shell setprop sys.boot_completed 0
adb shell start
timeout 240 adb shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done'
timeout 60 adb shell 'while ! pm path android >/dev/null 2>&1; do sleep 1; done'
adb shell input keyevent 82
echo "Memory for one program: $(adb shell getprop dalvik.vm.heapgrowthlimit) (at most $(adb shell getprop dalvik.vm.heapsize))"
