"""End-to-end test of the optimized APK on fresh disposable Android emulators."""
from pathlib import Path
import re
import struct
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


def video_pixels():
    # Sample only the 16:9 picture, excluding controls and system bars. The
    # screencap added a color space field after Android 7's 12-byte header.
    raw = subprocess.check_output(["adb", "exec-out", "screencap"], timeout=30)
    width, height, fmt = struct.unpack_from("<III", raw)
    header = len(raw) - width * height * 4
    assert fmt in (1, 2) and header in (12, 16)
    values = []
    for y in range(height * 42 // 100, height * 58 // 100, 20):
        for x in range(width // 10, width * 9 // 10, 20):
            offset = header + (y * width + x) * 4
            values.extend(raw[offset:offset + 3])
    assert sum(values) / len(values) > 15, "Video content appears black"
    return values


def tap_bounds(bounds):
    x1, y1, x2, y2 = bounds
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def find(label, timeout=30):
    deadline = time.monotonic() + timeout
    seen = []
    restarted_launcher = False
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
        close_launcher = None
        for node in nodes:
            for key in ("text", "content-desc"):
                text = node.get(key, "")
                if text:
                    seen.append(text)
                if text == label or text.startswith(label + ","):
                    print(f"Found: {text}", flush=True)
                    return [int(v) for v in re.findall(r"\d+", node.get("bounds"))]
                if text == "Close app" and node.get("package") == "android":
                    close_launcher = [int(v) for v in re.findall(r"\d+", node.get("bounds"))]
        # Quickstep can hang during a fresh emulator boot. "Wait" keeps
        # redisplaying this dialog. Close only that launcher on this emulator;
        # a crash or ANR in Lilyflower must still fail the test.
        if not restarted_launcher and close_launcher and "Quickstep isn't responding" in seen:
            restarted_launcher = True
            print("Closing stalled Quickstep launcher", flush=True)
            tap_bounds(close_launcher)
    raise AssertionError(f"Missing {label!r}; visible labels: {seen}")


def tap(label):
    tap_bounds(find(label))


def hold(label):
    x1, y1, x2, y2 = find(label)
    x, y = str((x1 + x2) // 2), str((y1 + y2) // 2)
    shell("input", "swipe", x, y, x, y, "800")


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
    sdk = int(shell("getprop", "ro.build.version.sdk"))
    print(f"Testing Android API {sdk}", flush=True)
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
    capture("results")
    tap("photo_1025.jpg")
    find("Favorite")
    capture("viewer")
    tap("Zoom")
    find("Reset")
    capture("zoom")
    tap("Reset")
    find("Zoom")
    tap("Details")
    find("Sample date")
    capture("details")
    tap("Dismiss")
    tap("Close viewer")
    tap("Clear query")
    tap("Boat on water")
    find("photo_124.jpg")
    capture("second-query")
    tap("Search filters")
    find("Apply filters")
    capture("filters")
    tap("Dismiss")
    tap("Close search")
    tap("Albums")
    find("Coast")
    capture("albums")
    tap("Photos")
    hold("photo_1025.jpg")
    find("1 selected")
    tap("Select all")
    find("15 selected")
    capture("selection")
    tap("Cancel selection")
    shell("am", "force-stop", PACKAGE)
    install_fixtures()
    permissions = ["READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"] if sdk >= 33 else ["READ_EXTERNAL_STORAGE"]
    for permission in permissions:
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
    find("Share")
    tap("Favorite")
    find("Unfavorite")
    tap("Close viewer")
    tap("Close search")
    tap("Videos")
    find("VID_0004.mp4")
    capture("videos")
    tap("VID_0004.mp4")
    find("Play video")
    capture("player")
    first = video_pixels()
    tap("Play video")
    find("Replay video", timeout=35)
    capture("ended")
    last = video_pixels()
    assert sum(abs(a - b) for a, b in zip(first, last)) / len(first) > 1, "Video frame did not change"
    tap("Details")
    find("Duration")
    find("0:05")
    capture("video-details")
    shell("am", "force-stop", PACKAGE)
    launch()
    tap("Favorites")
    find("IMG_0001.jpg")
    capture("favorites")
    # A full library may skip unchanged scans on resume. A newly scanned
    # image while the app is backgrounded must invalidate that shortcut.
    shell("input", "keyevent", "KEYCODE_HOME")
    added = "/sdcard/DCIM/LilyTest/IMG_0005.jpg"
    adb("push", "shared/sample/photo_1035.jpg", added)
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
          "-d", f"file://{added}")
    launch()
    tap("Photos")
    find("IMG_0005.jpg")
    capture("refreshed")
    tap("Settings")
    find("5 items indexed on this device", timeout=90)
    tap("Charcoal")
    tap("Dismiss")
    find("IMG_0005.jpg")
    capture("charcoal")
    print("Android smoke test passed")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    try:
        smoke(sys.argv[1])
    except Exception:
        capture("failure")
        (OUT / "logcat.txt").write_text(adb("logcat", "-d", "-t", "1200"))
        (OUT / "crash.txt").write_text(adb("logcat", "-d", "-b", "crash"))
        raise
