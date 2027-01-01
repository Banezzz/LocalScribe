"""Exercise the installed IME against an independent, empty emulator fixture."""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

HOST = "org.localscribe.fixture"
SERVICE = "/org.localscribe.DictationKeyboard"
SERIAL = os.environ.get("ANDROID_SERIAL", "")
if not re.fullmatch(r"emulator-\d+", SERIAL):
    raise SystemExit("Set ANDROID_SERIAL to the dedicated test emulator.")


def shell(*args):
    return subprocess.check_output(["adb", "-s", SERIAL, "shell", *args], text=True).strip()


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def check_target():
    require(HOST + "/" in shell("dumpsys", "activity", "top").split("ACTIVITY ")[-1].splitlines()[0],
            "Test fixture must be the top activity")
    require(shell("settings", "get", "secure", "default_input_method") == IME,
            "Select the LocalScribe keyboard in full Pinyin mode")


def snapshot():
    check_target()
    filename = "/data/local/tmp/localscribe-ime-fixture.xml"
    shell("uiautomator", "dump", filename)
    tree = ET.fromstring(shell("cat", filename))
    return [n for n in tree.iter("node") if n.get("package") == HOST]


def fields():
    return [n for n in snapshot() if n.get("class") == "android.widget.EditText"]


def await_editor(index):
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline:
        nodes = snapshot()
        editors = [n for n in nodes if n.get("class") == "android.widget.EditText"]
        if (len(editors) > index and editors[index].get("focused") == "true"
                and any(n.get("content-desc") == f"fixture-ime-ready-{index}" for n in nodes)
                and "mInputShown=true" in shell("dumpsys", "input_method")):
            return
    raise SystemExit(f"Waiting for editor {index} focus and settled IME insets")


def expect(value):
    active = [n for n in fields() if n.get("focused") == "true"]
    require(len(active) == 1 and active[0].get("text") == value,
            "Typing mismatch in synthetic editor")
    print("PASS editor content")


def taps(*positions):
    check_target()
    shell("; ".join(f"input tap {x} {y}" for x, y in positions))


def restart():
    shell("am", "start", "-S", "-W", "-n", HOST + "/.Fixture")
    await_editor(0)
    taps((140, 352))
    await_editor(1)
    taps((140, 214))
    await_editor(0)


require(shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "35",
        "Use an isolated Android 15 emulator")
IME = shell("settings", "get", "secure", "default_input_method")
require(IME in ("org.localscribe" + SERVICE, "org.localscribe.keyboard" + SERVICE,
                "org.localscribe/.DictationKeyboard"), "Select the offline LocalScribe keyboard")
if sys.argv[1:] == ["--hold"]:
    # Requires the emulator to have host audio input disabled and the APK
    # to have the starter model, microphone permission and default gestures.
    output = shell("am", "instrument", "-w", "-r", "-e", "keyboard", IME.split("/")[0],
                   "-e", "hold", "true", HOST + "/.KeyboardCheck")
    require("INSTRUMENTATION_RESULT: result=PASS keyboard" in output
            and "INSTRUMENTATION_CODE: -1" in output, output)
    print("PASS real space taps, cursor movement, restricted fields, slide cancel and hold-to-talk")
    raise SystemExit(0)
if sys.argv[1:] == ["--extended"]:
    # Requires the new fixture APK, a fresh keyboard profile and the integrated
    # engine. Unlike the old smoke run, it measures the actual keys at runtime.
    output = shell("am", "instrument", "-w", "-r", "-e", "keyboard", IME.split("/")[0],
                   HOST + "/.KeyboardCheck")
    require("INSTRUMENTATION_RESULT: result=PASS keyboard" in output
            and "INSTRUMENTATION_CODE: -1" in output, output)
    print("PASS cross-app typing, privacy, Wubi, glide and handwriting")
    raise SystemExit(0)
require(len(sys.argv) == 1, "Expected no options, --extended or --hold")
require(shell("wm", "size") == "Physical size: 720x1600"
        and shell("wm", "density") == "Physical density: 320", "Use the fixture display profile")
n, i, h, a, o = (500, 1339), (535, 1133), (429, 1236), (76, 1236), (605, 1133)
space, raw = (384, 1442), (646, 1442)
restart()
taps(*([n] * 20))
fields()
taps(raw)
expect("n" * 20)
restart()
for count in range(1, 6):
    taps(n, h, space, n, i, h, a, o, space)
    expect("你好你好" * count)
restart()
taps(n, i, h, a, o)
fields()
taps((668, 1040))
fields()
taps((126, 1132))
expect("你好")
taps(n, i, h, a, o)
fields()
taps((140, 352))
await_editor(1)
taps(n, h, space)
expect("你好")
require(fields()[0].get("text") == "你好", "Old editor changed after switching focus")
