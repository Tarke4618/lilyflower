"""End-to-end test of the optimized APK on a fresh disposable Android 15 emulator."""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "io.github.tarke4618.lilyflower"
OUT = Path("build/smoke")


def adb(*args, timeout=45):
    return subprocess.check_output(["adb", *args], timeout=timeout, text=True).strip()


def shell(*args):
    return adb("shell", *args)


def capture(name):
    with (OUT / f"{name}.png").open("wb") as dest:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, stdout=dest, timeout=20)


def find(label, timeout=30):
    deadline = time.monotonic() + timeout
    seen = []
    while time.monotonic() < deadline:
        if not shell("pidof", PACKAGE):
            raise RuntimeError("Lilyflower exited")
        try:
            result = shell("uiautomator", "dump", "/sdcard/lily-test.xml")
            if "dumped" not in result:
                continue
            xml = shell("cat", "/sdcard/lily-test.xml")
            nodes = ET.fromstring(xml).iter("node")
        except (subprocess.CalledProcessError, ET.ParseError):
            continue
        seen = []
        for node in nodes:
            for key in ("text", "content-desc"):
                text = node.get(key, "")
                if text:
                    seen.append(text)
                if text == label or text.startswith(label + ","):
                    print(f"Found: {text}", flush=True)
                    return [int(v) for v in re.findall(r"\d+", node.get("bounds"))]
    raise AssertionError(f"Missing {label!r}; visible labels: {seen}")


def tap(label):
    x1, y1, x2, y2 = find(label)
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def launch():
    shell("am", "start", "-W", "-n", f"{PACKAGE}/lilyflower.MainActivity")


def install_fixtures():
    # Give the files neutral names: a description match must come from their pixels.
    root = "/sdcard/DCIM/LilyTest"
    shell("mkdir", "-p", root)
    for source, dest in [
        ("photo_1025.jpg", "IMG_0001.jpg"),
        ("photo_124.jpg", "IMG_0002.jpg"),
        ("photo_106.jpg", "IMG_0003.jpg"),
        ("flower.mp4", "VID_0004.mp4"),
    ]:
        adb("push", f"shared/sample/{source}", f"{root}/{dest}")
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
              "-d", f"file://{root}/{dest}")


def smoke(apk):
    assert "1" in (shell("getprop", "ro.kernel.qemu"), shell("getprop", "ro.boot.qemu")), "Use a disposable emulator only"
    assert not shell("pm", "list", "packages", PACKAGE), "Use a fresh device"
    adb("install", apk, timeout=120)
    shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    launch()
    find("Open my gallery")
    capture("welcome")
    tap("Explore sample gallery")
    find("photo_1025.jpg")
    tap("Settings")
    find("16 items indexed on this device", timeout=120)
    capture("settings")
    tap("Dismiss")
    find("Search gallery")
    capture("photos")
    tap("Search gallery")
    find("A dog in a blanket")
    capture("search")
    tap("A dog in a blanket")
    find("Results")
    tap("photo_1025.jpg")
    tap("Details")
    find("Sample date")
    capture("details")
    tap("Dismiss")
    tap("Close viewer")
    tap("Close search")
    tap("Albums")
    find("Coast")
    capture("albums")
    shell("am", "force-stop", PACKAGE)
    install_fixtures()
    for permission in ["READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"]:
        shell("pm", "grant", PACKAGE, f"android.permission.{permission}")
    launch()
    find("IMG_0001.jpg")
    tap("Settings")
    find("4 items indexed on this device", timeout=90)
    tap("Dismiss")
    tap("Search gallery")
    find("Search library")
    shell("input", "text", "dog%sin%sa%sblanket")
    find("Results")
    tap("IMG_0001.jpg")
    tap("Favorite")
    find("Unfavorite")
    tap("Close viewer")
    tap("Close search")
    tap("Videos")
    tap("VID_0004.mp4")
    find("Details")
    capture("player")
    tap("Details")
    find("Duration")
    find("0:05")
    capture("video-details")
    shell("am", "force-stop", PACKAGE)
    launch()
    tap("Favorites")
    find("IMG_0001.jpg")
    capture("favorites")
    print("Android smoke test passed")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    try:
        smoke(sys.argv[1])
    except Exception:
        capture("failure")
        (OUT / "logcat.txt").write_text(adb("logcat", "-d", "-t", "1200"))
        raise
