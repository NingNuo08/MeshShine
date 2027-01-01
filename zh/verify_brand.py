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
    def check_vector(name, size, color="#FFFFFFFF"):
        root = xml("drawable/" + name + ".xml")
        assert root.tag == "vector", name
        for dimension in ("width", "height"):
            assert attr(root, dimension) == str(size) + "dp", name
        for axis in ("viewportWidth", "viewportHeight"):
            assert attr(root, axis) == str(size), name
        paths = list(root.iter("path"))
        assert len(paths) == 1 and not list(root.iter("gradient")), name
        fill = attr(paths[0], "fillColor")
        assert fill in (color, color.replace("#FF", "#", 1)), (name, fill)
        assert attr(paths[0], "strokeColor") is None, name
        return attr(paths[0], "pathData")
    foreground = check_vector("ic_launcher_foreground", 108)
    monochrome = check_vector("ic_launcher_mono", 108)
    assert foreground == monochrome
    coords = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", foreground)]
    assert len(coords) % 2 == 0
    for x,y in zip(coords[::2],coords[1::2]):
        assert math.hypot(x-54,y-54) <= 33, (x,y)
    linked = check_vector("ic_notification", 24)
    unlinked = check_vector("ic_notification_disabled", 24)
    assert linked != unlinked and unlinked.count("M") == 2
    assert check_vector("ic_tile", 24) == linked
    assert check_vector("mesh_notice_connected", 24) == linked
    assert check_vector("mesh_notice_disconnected", 24) == unlinked
    badge = res/"drawable-nodpi/mesh_notice_badge.webp"
    assert webp_size(badge) == (192,192)
    assert badge.read_bytes() == (res/"mipmap-xxxhdpi/ic_launcher.webp").read_bytes()
    for path in (res.parent/"java").rglob("*"):
        if path.suffix in (".kt",".java"):
            assert b"R.drawable.ic_notification" not in path.read_bytes(), path
    for path in (linked,unlinked):
        coords=[float(x) for x in re.findall(r"-?\d+(?:\.\d+)?",path)]
        assert all(1.5 < v < 22.5 for v in coords)
    assert check_vector("mesh_splash_mark",108,"@color/mesh_splash_ink") == foreground
    splash_vector=xml("drawable/mesh_splash_mark.xml")
    assert attr(splash_vector.find("group"),"name") == "mark"
    animated=xml("drawable/mesh_splash_animated.xml")
    assert attr(animated,"drawable") == "@drawable/mesh_splash_mark"
    assert attr(animated.find("target"),"name") == "mark"
    assert attr(animated.find("target"),"animation") == "@animator/mesh_splash_appear"
    animators=xml("animator/mesh_splash_appear.xml").findall("objectAnimator")
    assert {attr(a,"propertyName") for a in animators} == {"scaleX","scaleY"}
    assert all(120 <= int(attr(a,"duration")) <= 250 for a in animators)
    manifest = ET.parse(res.parent / "AndroidManifest.xml").getroot()
    app = manifest.find("application")
    assert attr(app, "icon") == "@mipmap/ic_launcher"
    assert attr(app, "roundIcon") == "@mipmap/ic_launcher_round"
    assert attr(app, "banner") == "@drawable/tv_banner"
    tile = next(e for e in app.findall("service") if attr(e, "name") == ".QuickToggleService")
    assert attr(tile, "icon") == "@drawable/ic_tile"
    for directory,drawable in (("values","mesh_splash_mark"),("values-v31","mesh_splash_animated")):
        splash=xml(directory+"/splash.xml")
        items={e.get("name"):e.text for e in splash.findall("style/item")}
        assert items["windowSplashScreenAnimatedIcon"] == "@drawable/"+drawable
        assert items["windowSplashScreenBackground"] == "@color/mesh_splash_background"
    assert {e.get("name"):e.text for e in xml("values/mesh_splash_colors.xml")} == {"mesh_splash_background":"#FFFFFF","mesh_splash_ink":"#161616"}
    assert {e.get("name"):e.text for e in xml("values-night/mesh_splash_colors.xml")} == {"mesh_splash_background":"#080808","mesh_splash_ink":"#FFFFFF"}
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
    playstore = (res.parent/"ic_launcher-playstore.png").read_bytes()
    assert playstore[:8] == bytes.fromhex("89504e470d0a1a0a") and struct.unpack(">II", playstore[16:24]) == (512,512)
    return variants + 17  # launcher variants, shared brand vectors, explicit notification assets, TV and splash
