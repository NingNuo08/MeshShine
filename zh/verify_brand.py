"""Check brand resource masks, dimensions, and links without Android or Pillow."""
from pathlib import Path
import struct
import re
import math
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"


def attr(e, name):
    return e.get(NS + name)


def webp_size(path):
    data = path.read_bytes()
    assert data[:4] == b"RIFF" and data[8:12] == b"WEBP", path
    i = 12
    while i + 8 <= len(data):
        tag = data[i:i+4]
        size = int.from_bytes(data[i+4:i+8], "little")
        chunk = data[i+8:i+8+size]
        if tag == b"VP8X":
            return 1 + int.from_bytes(chunk[4:7], "little"), 1 + int.from_bytes(chunk[7:10], "little")
        if tag == b"VP8L":
            assert chunk[0] == 0x2f, path
            bits = int.from_bytes(chunk[1:5], "little")
            return 1 + (bits & 0x3fff), 1 + ((bits >> 14) & 0x3fff)
        i += 8 + size + (size & 1)
    raise AssertionError(path)


def check_brand_assets(res):
    res = Path(res)
    def xml(rel):
        return ET.parse(res / rel).getroot()
    def check_vector(name, size, mono):
        root = xml("drawable/" + name + ".xml")
        assert root.tag == "vector", name
        for dimension in ("width", "height"):
            assert attr(root, dimension) == str(size) + "dp", name
        for axis in ("viewportWidth", "viewportHeight"):
            assert attr(root, axis) == str(size), name
        paths = root.findall("path")
        assert len(paths) == 1, name
        if mono:
            assert not list(root.iter("gradient")), name
            assert attr(paths[0], "strokeColor") == "#FFFFFFFF", name
            assert attr(paths[0], "fillColor") is None, name
        else:
            assert len(list(root.iter("gradient"))) == 1, name
        return attr(paths[0], "pathData")
    foreground = check_vector("ic_launcher_foreground", 108, False)
    monochrome = check_vector("ic_launcher_mono", 108, True)
    assert foreground == monochrome
    coords = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", foreground)]
    assert len(coords) % 2 == 0
    # A 66dp safe circle centered in the 108dp adaptive layer.
    stroke = float(attr(xml("drawable/ic_launcher_foreground.xml").find("path"), "strokeWidth"))
    for x, y in zip(coords[::2], coords[1::2]):
        assert math.hypot(x - 54, y - 54) + stroke / 2 <= 33, (x, y)
    linked = check_vector("ic_notification", 24, True)
    unlinked = check_vector("ic_notification_disabled", 24, True)
    assert linked != unlinked and unlinked.count("M") == 2
    assert check_vector("ic_tile", 24, True) == linked
    for path in (linked, unlinked):
        coords = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", path)]
        assert all(1.5 < v < 22.5 for v in coords)
    manifest = ET.parse(res.parent / "AndroidManifest.xml").getroot()
    app = manifest.find("application")
    assert attr(app, "icon") == "@mipmap/ic_launcher"
    assert attr(app, "roundIcon") == "@mipmap/ic_launcher_round"
    assert attr(app, "banner") == "@drawable/tv_banner"
    tile = next(e for e in app.findall("service") if attr(e, "name") == ".QuickToggleService")
    assert attr(tile, "icon") == "@drawable/ic_tile"
    splash = xml("values/splash.xml")
    items = {e.get("name"): e.text for e in splash.findall("style/item")}
    assert items["windowSplashScreenAnimatedIcon"] == "@drawable/ic_launcher_foreground"
    assert items["windowSplashScreenBackground"] == "@color/ic_launcher_background"
    variants = 0
    for name in ("ic_launcher", "ic_launcher_round"):
        adaptive = xml("mipmap-anydpi-v26/" + name + ".xml")
        assert attr(adaptive.find("background"), "drawable") == "@color/ic_launcher_background"
        assert attr(adaptive.find("foreground"), "drawable") == "@drawable/ic_launcher_foreground"
        assert attr(adaptive.find("monochrome"), "drawable") == "@drawable/ic_launcher_mono"
        variants += 1
    for density, px in (("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)):
        p = res / ("mipmap-" + density)
        normal = p / "ic_launcher.webp"
        round_icon = p / "ic_launcher_round.webp"
        assert webp_size(normal) == webp_size(round_icon) == (px, px), density
        assert normal.read_bytes() != round_icon.read_bytes(), density
        variants += 2
    banner = (res / "drawable-xhdpi/tv_banner.png").read_bytes()
    assert banner[:8] == bytes.fromhex("89504e470d0a1a0a") and struct.unpack(">II", banner[16:24]) == (320, 180)
    return variants + 6  # 12 launch variants, 5 vectors, 1 banner
