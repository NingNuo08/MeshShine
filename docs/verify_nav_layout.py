"""Inspect static, real Compose screenshots. This checks ink placement, never GPU effects.

Run after updateDebugScreenshotTest; requires Pillow. Reference previews use synthetic labels.
"""
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
REF = ROOT / "android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/NavFallbackVisualTestKt"


def image(name):
    files = list(REF.glob(name + "_*.png"))
    assert len(files) == 1, (name, files)
    with Image.open(files[0]) as src:
        return src.convert("RGB")


def band(im, x0, x1, y0, y1, is_ink):
    w, h = im.size
    top, end = round(h * y0), round(h * y1)
    pix = im.load()
    return [y for y in range(top, end)
            if sum(is_ink(pix[x, y]) for x in range(round(w*x0), round(w*x1))) >= 2]


def run():
    im = image("NavFallbackDark")
    # Chinese full-width labels have different glyph ink, but share one baseline.
    white = lambda rgb: min(rgb) > 150 and max(rgb) - min(rgb) < 12
    cols = [(0.08, .24), (.32, .46), (.55, .68), (.77, .9)]
    rows = [band(im, a, b, .51, .82, white) for a, b in cols]
    assert all(rows), "All four visual labels must remain visible"
    bottoms = [r[-1] for r in rows]
    assert max(bottoms) - min(bottoms) <= max(4, im.height * .032), bottoms

    im = image("NavFallbackLightLargeFont")
    black = lambda rgb: max(rgb) < 91 and max(rgb) - min(rgb) < 15
    # The large-font overflow layout puts icons in the same top band and the selected
    # page's full name below. An orphan final 's' in column two used to violate this.
    icons = [band(im, a, b, .08, .45, black) for a, b in cols]
    assert all(icons), "Missing accessible-size icon"
    centers = [(r[0] + r[-1]) / 2 for r in icons]
    assert max(centers) - min(centers) <= im.height * .05, centers
    assert band(im, .32, .71, .53, .87, black), "Missing current page name"
    assert not band(im, .05, .28, .54, .9, black), "Unexpected left title/orphan"
    assert not band(im, .73, .95, .54, .9, black), "Unexpected right title/orphan"

    im = image("NavFallbackCompactRtl")
    mid = im.height // 2
    # Sample the thumb to the right of its icon, not the icon or border.
    left = im.getpixel((int(im.width * .235), mid))[0]
    right = im.getpixel((int(im.width * .927), mid))[0]
    assert right >= left + 7, (left, right)
    print("Chinese baselines, large-font legend and compact RTL placement passed")


if __name__ == "__main__":
    run()
