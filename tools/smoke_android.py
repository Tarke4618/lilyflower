"""End-to-end test of the optimized APK on fresh disposable Android emulators."""
from pathlib import Path
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

PACKAGE = "io.github.tarke4618.lilyflower"
OUT = Path("build/smoke")


def adb(*args, timeout=45):
    return subprocess.check_output(["adb", *args], timeout=timeout, text=True).strip()


def shell(*args):
    return adb("shell", *args)


def app_running():
    result = subprocess.run(["adb", "shell", "pidof", PACKAGE], capture_output=True, text=True, timeout=10)
    # pidof returns 1 for no match. Keep ADB connection failures visible.
    if result.returncode == 1 and not result.stdout.strip() and not result.stderr.strip():
        return False
    result.check_returncode()
    return bool(result.stdout.strip())


def complete_png(data):
    """An Android 7 exec-out stream can lose bytes even when adb exits successfully."""
    if not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"):
        return False
    view = memoryview(data)
    offset = 8
    pixels = False
    while offset + 12 <= len(data):
        length, kind = struct.unpack_from(">I4s", data, offset)
        end = offset + 8 + length
        if end + 4 > len(data) or zlib.crc32(view[offset + 4:end]) != struct.unpack_from(">I", data, end)[0]:
            return False
        if kind == b"IDAT" and length:
            pixels = True
        if kind == b"IEND":
            return pixels and length == 0 and end + 4 == len(data)
        offset = end + 4
    return False


def capture(name):
    # Only repeat the screenshot, never the tap or file operation that led to it.
    for attempt in range(3):
        data = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
        if complete_png(data):
            (OUT / f"{name}.png").write_bytes(data)
            return
        print(f"Damaged screenshot {name}, attempt {attempt + 1}", flush=True)
    raise RuntimeError(f"Could not capture a complete screenshot: {name}")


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


def find(label, timeout=30, *, consent=False, album_access=None, decline=False, editor=False, focused=False):
    deadline = time.monotonic() + timeout
    seen = []
    restarted_launcher = False
    while time.monotonic() < deadline:
        if not app_running():
            raise RuntimeError(f"Lilyflower exited while waiting for {label!r}")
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
            # Compose can expose the floating label separately from the input.
            # Address the editable control on the named screen and check focus
            # before injecting hardware keystrokes into the emulator.
            if editor and label in xml and node.get("package") == PACKAGE and \
                    node.get("class") == "android.widget.EditText" and node.get("enabled") == "true" and \
                    (not focused or node.get("focused") == "true"):
                bounds = [int(v) for v in re.findall(r"\d+", node.get("bounds"))]
                if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1]:
                    print(f"Editor: {label}, focused={node.get('focused')}, bounds={bounds}", flush=True)
                    return bounds
            if decline and node.get("package") in (
                "com.android.providers.media.module", "com.google.android.providers.media.module",
            ) and node.get("resource-id", "").endswith(":id/button2"):
                print("Declining emulator trash request:", node.get("text"), flush=True)
                tap_bounds([int(v) for v in re.findall(r"\d+", node.get("bounds"))])
                decline = False
                break
            # Android 10 needs a temporary DocumentsUI grant for other apps'
            # files. Only approve the named disposable album and its follow-up
            # confirmation. Never grant access to a parent folder or volume.
            if album_access and node.get("package") in ("com.android.documentsui", "com.google.android.documentsui") \
                    and node.get("resource-id") == "android:id/button1":
                text = node.get("text", "").casefold()
                if text == f'allow access to "{album_access.casefold()}"':
                    capture("album-permission")
                    tap_bounds([int(v) for v in re.findall(r"\d+", node.get("bounds"))])
                    break
                if text == "allow" and f'"{album_access}"' in xml.replace("&quot;", '"') and "Lilyflower" in xml:
                    print("Approving temporary album access:", album_access, flush=True)
                    tap_bounds([int(v) for v in re.findall(r"\d+", node.get("bounds"))])
                    album_access = None
                    break
            # AOSP may grant a request for app-owned files immediately. Only
            # accept a system permission button during the explicit action
            # under test, never an unrelated dialog or a gallery confirmation.
            if consent and node.get("package") in (
                "com.android.providers.media.module", "com.google.android.providers.media.module",
                "com.android.providers.media", "com.android.packageinstaller",
                "com.android.permissioncontroller",
            ) and node.get("resource-id", "").endswith((":id/button1", ":id/permission_allow_button")):
                print("Approving emulator file request:", node.get("text"), flush=True)
                tap_bounds([int(v) for v in re.findall(r"\d+", node.get("bounds"))])
                consent = False
                break
            for key in ("text", "content-desc"):
                text = node.get(key, "")
                if text:
                    seen.append(text)
                # A MediaStore confirmation includes the same filename as
                # the gallery. Wait until we're back in the app to match it.
                in_gallery = not (consent or album_access) or node.get("package") == PACKAGE
                if not editor and not decline and in_gallery and (text == label or text.startswith(label + ",")):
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
    status = shell("am", "start", "-W", "-n", f"{PACKAGE}/lilyflower.MainActivity")
    # On Android 10, start -W can return before pidof sees a newly forked
    # process after force-stop. Only allow this delay during explicit launches.
    deadline = time.monotonic() + 5
    while not app_running():
        if time.monotonic() >= deadline:
            raise RuntimeError(f"Lilyflower failed to start: {status}")
        time.sleep(0.1)


def install_fixtures():
    # Give the files neutral names: a description match must come from their pixels.
    root = "/sdcard/DCIM/LilyTest"
    for folder in (root, "/sdcard/DCIM/Prints", "/sdcard/DCIM/Lilyflower", "/sdcard/DCIM/Highlights"):
        shell(f"test ! -e {folder}")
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


def check_share(mime, *sources):
    tap("Share")
    tap("ShareProbe")
    expected = sorted(f"{zlib.crc32(Path('shared/sample', name).read_bytes()):x}" for name in sources)
    find(f"Received {mime} [{', '.join(expected)}]")
    shell("input", "keyevent", "KEYCODE_BACK")


def verify_file(path, source):
    actual = subprocess.check_output(["adb", "exec-out", "cat", f"/sdcard/DCIM/{path}"], timeout=15)
    assert actual == Path("shared/sample", source).read_bytes(), f"Incorrect file: {path}"


def jpeg_size(data):
    """Read the frame size from the exported JPEG independently of MediaStore."""
    assert data.startswith(b"\xff\xd8") and data.endswith(b"\xff\xd9"), "Incomplete JPEG"
    offset = 2
    while offset + 4 <= len(data):
        marker, length = struct.unpack_from(">HH", data, offset)
        assert marker >= 0xff00 and length >= 2 and offset + 2 + length <= len(data)
        if marker in (0xffc0, 0xffc2):  # Baseline or progressive frame
            assert length >= 8
            height, width = struct.unpack_from(">HH", data, offset + 5)
            return width, height
        if marker == 0xffda:  # Start of scan
            break
        offset += length + 2
    raise AssertionError("Missing JPEG frame")


def check_actions(sdk, receiver):
    tap("Select")
    find("Select items")
    tap("IMG_0002.jpg")
    find("Edit photo")
    copy_button = find("Copy to album")
    delete_button = find("Delete")
    capture("single-selection")
    tap("Edit photo")
    find("Rotate clockwise")
    tap("Cancel")
    find("1 selected")
    tap("IMG_0003.jpg")
    find("2 selected")
    find("Move to album")
    assert find("Copy to album") == copy_button, "Copy moved when the selection grew"
    assert find("Delete") == delete_button, "Delete moved when the selection grew"
    capture("selected-files")
    tap("Selection details")
    find("Earliest")
    capture("selection-details")
    tap("Dismiss")
    if receiver:
        check_share("image/*", "photo_124.jpg", "photo_106.jpg")
        hold("IMG_0002.jpg")
        tap("IMG_0003.jpg")
    tap("Copy to album")
    find("New album")
    find("LilyTest")
    capture("copy")
    tap("New album")
    find("Create a folder in DCIM.")
    shell("input", "text", "Prints")
    tap("Copy")
    find("Search gallery", consent=sdk <= 28)
    for folder in ("LilyTest", "Prints"):
        verify_file(f"{folder}/IMG_0002.jpg", "photo_124.jpg")
        verify_file(f"{folder}/IMG_0003.jpg", "photo_106.jpg")

    # Rename and move a file created by another app, exercising system consent.
    hold("IMG_0005.jpg")
    tap("More actions")
    find("Rename")
    capture("more")
    tap("Rename")
    find("Save")
    shell("input", "text", "Summit")
    find("Save")
    capture("rename")
    tap("Save")
    find("Summit.jpg", consent=True)
    verify_file("LilyTest/Summit.jpg", "photo_1035.jpg")
    shell("test ! -e /sdcard/DCIM/LilyTest/IMG_0005.jpg")
    hold("Summit.jpg")
    tap("More actions")
    tap("Move to album")
    tap("Prints")
    find("Search gallery", consent=True)
    verify_file("Prints/Summit.jpg", "photo_1035.jpg")
    shell("test ! -e /sdcard/DCIM/LilyTest/Summit.jpg")

    # First dismiss the confirmation and verify that the same batch is selected.
    tap("Albums")
    tap("Prints")
    tap("Summit.jpg")
    tap("Favorite")
    tap("Close viewer")
    hold("Summit.jpg")
    tap("Select all")
    find("3 selected")
    tap("Delete")
    find("3 of 3 selected")
    tap("Keep favorites")
    find("2 of 3 selected")
    tap("IMG_0002.jpg")
    find("1 of 3 selected")
    find("Cancel")
    capture("delete")
    tap("IMG_0003.jpg")
    find("0 of 3 selected")
    capture("delete-empty")
    tap("Move to trash" if sdk >= 30 else "Delete permanently")
    find("0 of 3 selected")
    tap("IMG_0003.jpg")
    find("1 of 3 selected")
    tap("Cancel")
    find("3 selected")
    verify_file("Prints/Summit.jpg", "photo_1035.jpg")
    tap("Delete")
    find("3 of 3 selected")
    if sdk >= 30:
        # Reject Android's request after narrowing the batch. Nothing was
        # authorized, so the original grid selection and all bytes must remain.
        tap("IMG_0002.jpg")
        find("2 of 3 selected")
        tap("Move to trash")
        find("3 selected", decline=True)
        verify_file("Prints/Summit.jpg", "photo_1035.jpg")
        verify_file("Prints/IMG_0002.jpg", "photo_124.jpg")
        verify_file("Prints/IMG_0003.jpg", "photo_106.jpg")
        tap("Delete")
        find("3 of 3 selected")
    tap("Move to trash" if sdk >= 30 else "Delete permanently")
    if sdk >= 30:
        undo = find("Undo", consent=True)
    else:
        find("Search gallery", album_access="Prints" if sdk == 29 else None)
    for name in ("Summit.jpg", "IMG_0002.jpg", "IMG_0003.jpg"):
        shell(f"test ! -e /sdcard/DCIM/Prints/{name}")
    if sdk >= 30:
        tap_bounds(undo)
        find("Prints", consent=True)
        verify_file("Prints/Summit.jpg", "photo_1035.jpg")
        verify_file("Prints/IMG_0002.jpg", "photo_124.jpg")
        verify_file("Prints/IMG_0003.jpg", "photo_106.jpg")
    verify_file("LilyTest/IMG_0002.jpg", "photo_124.jpg")
    verify_file("LilyTest/IMG_0003.jpg", "photo_106.jpg")
    tap("Settings")
    find(f"{7 if sdk >= 30 else 4} items indexed on this device", timeout=90)
    tap("Dismiss")

    if sdk >= 30:
        # Restore a favorite after restarting, without the transient Undo button.
        tap("Photos")
        tap("IMG_0001.jpg")
        tap("Delete")
        tap("Move to trash")
        find("Undo", consent=True)
        shell("test ! -e /sdcard/DCIM/LilyTest/IMG_0001.jpg")
        shell("am", "force-stop", PACKAGE)
        launch()
        tap("Settings")
        tap("Trash")
        find("IMG_0001.jpg")
        find("0 selected")
        tap("IMG_0001.jpg")
        find("1 selected")
        tap("Clear selection")
        find("0 selected")
        tap("Select all")
        find("1 selected")
        capture("trash")
        tap("Restore")
        find("Favorites", consent=True)
        tap("Favorites")
        find("IMG_0001.jpg")
        verify_file("LilyTest/IMG_0001.jpg", "photo_1025.jpg")

    # Exercise the offline editor through the viewer. Inspect the newly
    # encoded file and verify the unmodified source independently.
    tap("Photos")
    tap("IMG_0001.jpg")
    tap("Edit photo")
    tap("Rotate clockwise")
    tap("Flip horizontally")
    tap("1:1")
    find("Save copy")
    capture("editor")
    tap("Save copy")
    tap("View")
    tap("Details")
    find("IMG_0001-edited.jpg")
    verify_file("LilyTest/IMG_0001.jpg", "photo_1025.jpg")
    exported = subprocess.check_output(
        ["adb", "exec-out", "cat", "/sdcard/DCIM/Lilyflower/IMG_0001-edited.jpg"], timeout=15,
    )
    (OUT / "export.jpg").write_bytes(exported)
    size = jpeg_size(exported)
    print("Saved JPEG dimensions:", size, flush=True)
    assert size == (853, 853), f"Unexpected square crop: {size}"
    find("853 × 853")
    capture("edited")
    tap("Dismiss")
    tap("Close viewer")

    # Jump from a video into its album, then act on a photo and video together.
    tap("Videos")
    tap("VID_0004.mp4")
    tap("More actions")
    tap("Show in album")
    find("LilyTest")
    hold("VID_0004.mp4")
    tap("IMG_0001.jpg")
    find("2 selected")
    tap("Selection details")
    find("Video duration")
    find("0:05")
    capture("mixed-details")
    # Open the review from Details. Each shortcut should start with the
    # original pair, so switching from photos to videos keeps just the clip.
    tap("Review selection")
    find("2 of 2 selected")
    tap("Photos only")
    find("1 of 2 selected")
    tap("Videos only")
    find("1 of 2 selected")
    capture("mixed-review")
    tap("Apply")
    find("1 selected")
    if receiver:
        check_share("video/mp4", "flower.mp4")
        hold("VID_0004.mp4")
    tap("IMG_0001.jpg")
    find("2 selected")
    if receiver:
        check_share("*/*", "photo_1025.jpg", "flower.mp4")
        hold("VID_0004.mp4")
        tap("IMG_0001.jpg")
    tap("Copy to album")
    tap("New album")
    find("Create a folder in DCIM.")
    shell("input", "text", "Highlights")
    tap("Copy")
    tap("View album")
    find("Highlights")
    capture("mixed-album")
    pair = [("IMG_0001.jpg", "photo_1025.jpg"), ("VID_0004.mp4", "flower.mp4")]
    for name, source in pair:
        verify_file(f"Highlights/{name}", source)
    tap("Select")
    tap("Select all")
    find("2 selected")
    tap("Delete")
    tap("Move to trash" if sdk >= 30 else "Delete permanently")
    if sdk >= 30:
        undo = find("Undo", consent=True)
    else:
        find("Search gallery", album_access="Highlights" if sdk == 29 else None)
    for name, source in pair:
        shell(f"test ! -e /sdcard/DCIM/Highlights/{name}")
        verify_file(f"LilyTest/{name}", source)
    if sdk >= 30:
        tap_bounds(undo)
        find("Highlights", consent=True)
        for name, source in pair:
            verify_file(f"Highlights/{name}", source)


def focus_album_search():
    tap_bounds(find("Find an album", editor=True))
    find("Copy to album", editor=True, focused=True)


def check_same_named_albums():
    """Exercise the picker with identical folder names and immediate parents."""
    shell("am", "force-stop", PACKAGE)
    root = "LilyTrips"
    shell(f"test ! -e /sdcard/DCIM/{root}")
    for year, name, source in [("2024", "Coast.jpg", "photo_108.jpg"), ("2025", "Boat.jpg", "photo_124.jpg")]:
        folder = f"/sdcard/DCIM/{root}/{year}/Trips/Camera"
        shell("mkdir", "-p", folder)
        adb("push", f"shared/sample/{source}", f"{folder}/{name}")
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
              "-d", f"file://{folder}/{name}")
    launch()
    tap("Albums")
    find("2024/Trips")
    find("2025/Trips")
    capture("same-name-albums")
    tap("2025/Trips")
    find("Boat.jpg")
    find("2025/Trips")
    capture("album-title")
    tap("Select")
    tap("Select all")
    tap("Clear all")
    find("Select items")
    tap("Boat.jpg")
    tap("Copy to album")
    find("Find an album")
    capture("album-picker")
    focus_album_search()
    shell("input", "text", "MissingAlbum")
    find("No matching albums")
    capture("album-empty")
    tap("Clear album search")
    # Clear should return keyboard focus without a second tap on the field.
    shell("input", "text", "2024")
    find("2024/Trips/Camera")
    capture("album-filter")
    tap("2024/Trips/Camera")
    tap("View album")
    find("2024/Trips")
    capture("album-destination")
    find("Boat.jpg")
    find("Coast.jpg")
    for year in ("2024", "2025"):
        verify_file(f"{root}/{year}/Trips/Camera/Boat.jpg", "photo_124.jpg")
    verify_file(f"{root}/2024/Trips/Camera/Coast.jpg", "photo_108.jpg")

    # A failed search can prefill a new album. Only the final Copy button
    # should create it, and both existing files must remain intact.
    shell("test ! -e /sdcard/DCIM/Weekend")
    hold("Boat.jpg")
    tap("Copy to album")
    focus_album_search()
    shell("input", "text", "Weekend")
    tap("Create “Weekend”")
    find("Create a folder in DCIM.")
    find("Weekend")
    capture("album-create")
    shell("test ! -e /sdcard/DCIM/Weekend")
    tap("Copy")
    tap("View album")
    find("Weekend")
    find("Boat.jpg")
    verify_file("Weekend/Boat.jpg", "photo_124.jpg")
    verify_file(f"{root}/2024/Trips/Camera/Boat.jpg", "photo_124.jpg")
    verify_file(f"{root}/2024/Trips/Camera/Coast.jpg", "photo_108.jpg")


def smoke(apk, receiver=None):
    assert "1" in (shell("getprop", "ro.kernel.qemu"), shell("getprop", "ro.boot.qemu")), "Use a disposable emulator only"
    assert not shell("pm", "list", "packages", PACKAGE), "Use a fresh device"
    sdk = int(shell("getprop", "ro.build.version.sdk"))
    print(f"Testing Android API {sdk}", flush=True)
    print("Heap growth limit:", shell("getprop", "dalvik.vm.heapgrowthlimit"), flush=True)
    # Stage the large APK locally on older images. A streaming install can
    # stall while the Android 7 package manager is still finishing first boot.
    options = ("--no-streaming",) if sdk <= 28 else ()
    adb("install", *options, apk, timeout=300)
    if receiver:
        adb("install", *options, receiver, timeout=90)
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
    find("Edit photo")
    capture("viewer")
    if receiver:
        check_share("image/jpeg", "photo_1025.jpg")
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
    tap("Favorite")
    hold("photo_1025.jpg")
    # Select through the first photo of the previous day. Review edits
    # are a draft; an empty Apply and then Cancel must leave all four selected.
    hold("photo_1067.jpg")
    find("4 selected")
    capture("range")
    tap("4 selected")
    find("4 of 4 selected")
    tap("Clear all")
    find("0 of 4 selected")
    tap("Apply")
    find("0 of 4 selected")
    tap("photo_1041.jpg")
    find("1 of 4 selected")
    capture("selection-review")
    tap("Cancel")
    find("4 selected")
    # Toggle today's six photos without losing yesterday's endpoint.
    tap("Select day")
    find("7 selected")
    tap("Deselect day")
    find("1 selected")
    tap("Select all")
    find("15 selected")
    capture("selection")
    tap("Delete")
    tap("Keep favorites")
    find("14 of 15 selected")
    capture("sample-review")
    tap("Remove")
    # Confirm the narrowed batch in the demo. Exactly the starred photo
    # should remain, and Undo should put the other fourteen back.
    find("1 photo")
    assert "photo_1025.jpg" in shell("cat", "/sdcard/lily-test.xml")
    capture("sample-kept")
    tap("Undo")
    find("6 photos")
    find("photo_124.jpg")
    find("photo_1025.jpg")
    hold("photo_1025.jpg")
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
    find("Open with")
    capture("player")
    if receiver:
        check_share("video/mp4", "flower.mp4")
        find("Play video")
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
    check_actions(sdk, receiver)
    if sdk >= 30:
        # The restored albums above bring this fixture to six destinations,
        # the point at which the picker offers a search field.
        check_same_named_albums()
    print("Android smoke test passed")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    try:
        smoke(*sys.argv[1:])
    except Exception:
        try:
            capture("failure")
        except (RuntimeError, subprocess.SubprocessError) as error:
            print("Could not capture the failure screen:", error, flush=True)
        (OUT / "logcat.txt").write_text(adb("logcat", "-d", "-t", "1200"))
        (OUT / "crash.txt").write_text(adb("logcat", "-d", "-b", "crash"))
        # The last successful dump can belong to a previous activity or process.
        subprocess.run(["adb", "pull", "/sdcard/lily-test.xml", str(OUT / "last.xml")], timeout=15)
        try:
            if "dumped" in shell("uiautomator", "dump", "/sdcard/lily-failure.xml"):
                adb("pull", "/sdcard/lily-failure.xml", str(OUT / "failure.xml"))
        except subprocess.SubprocessError as error:
            print("Could not capture the failure layout:", error, flush=True)
        raise
