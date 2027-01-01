"""Validate stable device rows across actual Compose host-rendered probe states.

Run after update/validateDebugScreenshotTest; this does not simulate a tap or a real GPU.
The horizontal row dividers in each fixture are rendered with the production theme color.
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont, ImageChops

ROOT = Path(__file__).resolve().parents[1]
REFS = ROOT / "android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt"
GROUPS = [
    ("360dp dark", ("DeviceList360Dark", "DevicesProbing360Dark", "DevicesMeasured360Dark"), (41, 41, 41), 6),
    ("360dp 200% text", ("DeviceList360LargeFont", "DevicesProbingLargeFont", "DevicesMeasuredLargeFont"), (41, 41, 41), 1),
    ("320dp English light", ("DevicesIdle320English", "DevicesProbing320English", "DevicesMeasured320English"), (218, 218, 218), 6),
]


def divider_rows(im, color):
    w, h = im.size
    pixels = im.load()
    xs = range(round(.24 * w), round(.90 * w), 2)
    return [y for y in range(round(.26 * h), round(.89 * h))
            if sum(pixels[x, y] == color for x in xs) >= len(xs) * .95]


def load(prefix):
    (file,) = REFS.glob(prefix + "_*.png")
    return Image.open(file).convert("RGB")


for title, prefixes, color, minimum in GROUPS:
    imgs = [load(p) for p in prefixes]
    rows = [divider_rows(im, color) for im in imgs]
    assert all(im.size == imgs[0].size for im in imgs), title
    assert rows[0] and rows[0] == rows[1] == rows[2], (title, rows)
    distinct = [y for i, y in enumerate(rows[0]) if i == 0 or y != rows[0][i-1] + 1]
    assert len(distinct) >= minimum, (title, distinct)
    # Device name/icon columns of all subsequent visible rows are pixel-identical.
    # The status lane is excluded because changing the measurement is the point of the test.
    w, h = imgs[0].size
    if len(distinct) > 1:
        box = (0, rows[0][1]+1, int(w*.52), rows[0][-1])
        assert all(ImageChops.difference(imgs[0].crop(box), im.crop(box)).getbbox() is None
                   for im in imgs[1:]), title
    print(f"{title}: {len(distinct)} visible separators at identical pixel coordinates {distinct}")
    if title == "360dp dark":
        canvas = Image.new("RGB", (1128, 840), "#171717")
        draw = ImageDraw.Draw(canvas)
        font = ImageFont.load_default(size=19)
        for index, (im, label) in enumerate(zip(imgs, ("BEFORE", "PROBING", "RESULTS"))):
            im.thumbnail((360,780), Image.Resampling.LANCZOS)
            x = 12 + 376*index
            canvas.paste(im, (x,35))
            draw.text((x+180,17), label, anchor="mm", fill="#FFFFFF", font=font)
        draw.text((564,825), "ACTUAL COMPOSE HOST / SYNTHETIC DATA / STABLE ROW GEOMETRY",
                  anchor="mm", fill="#AAAAAA", font=font)
        canvas.save(ROOT/"docs/probe-layout-1.3.1.png", optimize=True)
