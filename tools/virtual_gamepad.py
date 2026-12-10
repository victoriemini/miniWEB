#!/usr/bin/env python3
"""Virtual gamepad for the Android emulator: prints a script for Android's `uinput` command (the shell user can use
it on the emulator), which creates a real input device and plays a sequence with exact timing.

  python3 tools/virtual_gamepad.py <sequence> [seed] > pad.jsonl
  adb -s emulator-5554 push pad.jsonl /data/local/tmp/
  adb -s emulator-5554 shell "uinput - < /data/local/tmp/pad.jsonl"

Sequences:
  roll   up, up-right, right, release: two keys overlap and "up" is released first (the case of the stuck key
         fixed in 0.14.0: before, the character kept running right)
  fast   quick alternating taps, direct left/right flips and diagonals
  mash   120 random D-pad changes 8-15 ms apart (seed: random seed)

DPAD=hat (default) reports the D-pad as an axis (ABS_HAT0X/Y, like most controllers); DPAD=keys as BTN_DPAD_* keys;
DPAD=both as both. Note: the emulator's key layouts do not translate BTN_DPAD_*, so "keys" arrives as KEYCODE_UNKNOWN.
Turn on the debug log (Settings -> Advanced) to see the live panel and export what happened.
"""
import json
import os
import random
import sys

EV_SYN, EV_KEY, EV_ABS = 0, 1, 3
HX, HY = 16, 17
DPAD = os.environ.get("DPAD", "hat")
out = [{"id": 1, "command": "register", "name": "miniWEB Test Pad", "vid": 0x1209, "pid": 0x7357, "bus": "usb",
        "configuration": [{"type": 100, "data": [EV_KEY, EV_ABS]},   # UI_SET_EVBIT
                          {"type": 101, "data": [304, 305, 307, 308, 310, 311, 314, 315, 316, 544, 545, 546, 547]},   # UI_SET_KEYBIT
                          {"type": 103, "data": [0, 1, 2, 5, HX, HY]}],   # UI_SET_ABSBIT
        "abs_info": [{"code": c, "info": {"value": 0, "minimum": -32768, "maximum": 32767, "fuzz": 16, "flat": 128, "resolution": 0}}
                     for c in (0, 1, 2, 5)]
                    + [{"code": c, "info": {"value": 0, "minimum": -1, "maximum": 1, "fuzz": 0, "flat": 0, "resolution": 0}}
                       for c in (HX, HY)]},
       {"id": 1, "command": "delay", "duration": 2500}]
state = {"x": 0, "y": 0}


def hat(x, y, wait):
    ev = []
    if DPAD in ("hat", "both"):
        ev += [EV_ABS, HX, x, EV_ABS, HY, y]
    if DPAD in ("keys", "both"):
        for code, before, now in ((546, state["x"] == -1, x == -1), (547, state["x"] == 1, x == 1),
                                  (544, state["y"] == -1, y == -1), (545, state["y"] == 1, y == 1)):
            if before != now:
                ev += [EV_KEY, code, 1 if now else 0]
    state["x"], state["y"] = x, y
    out.append({"id": 1, "command": "inject", "events": ev + [EV_SYN, 0, 0]})
    out.append({"id": 1, "command": "delay", "duration": wait})


seq = sys.argv[1] if len(sys.argv) > 1 else "roll"
if seq == "roll":
    hat(0, -1, 120); hat(1, -1, 60); hat(1, 0, 120); hat(0, 0, 300)
elif seq == "fast":
    for _ in range(15):
        hat(-1, 0, 40); hat(1, 0, 30); hat(1, -1, 20); hat(0, 0, 25); hat(-1, 1, 35); hat(0, 0, 15)
elif seq == "mash":
    random.seed(int(sys.argv[2]) if len(sys.argv) > 2 else 1)
    for _ in range(120):
        hat(random.choice((-1, 0, 1)), random.choice((-1, 0, 0, 1)), random.randint(8, 15))
else:
    sys.exit(__doc__)
hat(0, 0, 1000)
print("\n".join(json.dumps(x) for x in out))
