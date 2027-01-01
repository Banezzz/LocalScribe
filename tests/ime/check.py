"""Exercise the installed IME against an independent, empty emulator fixture."""
import os
import re
import subprocess
import sys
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


def fields():
    check_target()
    filename = "/data/local/tmp/localscribe-ime-fixture.xml"
    shell("uiautomator", "dump", filename)
    tree = ET.fromstring(shell("cat", filename))
    return [n for n in tree.iter("node") if n.get("package") == HOST
            and n.get("class") == "android.widget.EditText"]


def expect(value):
    active = [n for n in fields() if n.get("focused") == "true"]
    require(len(active) == 1 and active[0].get("text") == value,
            "Typing mismatch, expected " + value)
    print("PASS", value)


def taps(*positions):
    check_target()
    shell("; ".join(f"input tap {x} {y}" for x, y in positions))


def restart():
    shell("am", "start", "-S", "-W", "-n", HOST + "/.Fixture")
    taps((140, 352))
    fields()
    taps((140, 214))
    require(fields()[0].get("focused") == "true", "Cannot focus first editor")
    require("mInputShown=true" in shell("dumpsys", "input_method"), "IME not shown")


require(shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "35",
        "Use an isolated Android 15 emulator")
IME = shell("settings", "get", "secure", "default_input_method")
require(IME in ("org.localscribe" + SERVICE, "org.localscribe.keyboard" + SERVICE,
                "org.localscribe/.DictationKeyboard"), "Select the offline LocalScribe keyboard")
if sys.argv[1:] == ["--extended"]:
    # Requires the new fixture APK, a fresh keyboard profile and the integrated
    # engine. Unlike the old smoke run, it measures the actual keys at runtime.
    output = shell("am", "instrument", "-w", "-r", "-e", "keyboard", IME.split("/")[0],
                   HOST + "/.KeyboardCheck")
    require("INSTRUMENTATION_RESULT: result=PASS keyboard" in output
            and "INSTRUMENTATION_CODE: -1" in output, output)
    print("PASS cross-app typing, privacy, Wubi, glide and handwriting")
    raise SystemExit(0)
require(len(sys.argv) == 1, "Expected no options or --extended")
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
fields()
taps(n, h, space)
expect("你好")
require(fields()[0].get("text") == "你好", "Old editor changed after switching focus")
