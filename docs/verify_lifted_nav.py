"""Verify the production lifted layout's geometry-only host fixtures after rendering.

Never treat these solid test capsules as evidence of actual phone shader or motion quality.
"""
from pathlib import Path
from PIL import Image

REF = Path(__file__).resolve().parents[1] / (
    "android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/"
    "NavLiftedGeometryVisualTestKt"
)


def bounds(image, value):
    xs, ys = [], []
    pix = image.load()
    for y in range(image.height):
        for x in range(image.width):
            if pix[x, y] == (value, value, value):
                xs.append(x)
                ys.append(y)
    assert xs and ys, "Fixture did not draw its diagnostic material"
    return min(xs), min(ys), max(xs), max(ys)


def sample(name):
    files = list(REF.glob(name + "_*.png"))
    assert len(files) == 1, (name, files)
    image = Image.open(files[0]).convert("RGB")
    track, lens = bounds(image, 30), bounds(image, 184)
    scale = image.width / 320
    upper, lower = (track[1] - lens[1]) / scale, (lens[3] - track[3]) / scale
    return image, track, lens, upper, lower


def run():
    _, _, _, upper, lower = sample("RaisedLensRestGeometry")
    assert upper <= .5 and lower <= .5, (upper, lower)
    _, _, _, up, down = sample("RaisedLensHeldGeometry")
    assert 6 <= up <= 8.5 and 6 <= down <= 8.5, (up, down)
    image, track, lens, up, down = sample("RaisedLensLeadingRtlGeometry")
    assert 6 <= up <= 8.5 and 6 <= down <= 8.5, (up, down)
    assert (lens[2] - track[2]) / (image.width / 320) >= 1.7
    assert lens[0] > image.width / 2  # RTL leading edge maps to the physical right
    assert lens[2] < image.width
    print("Rest, held 6–8.5dp protrusion, and RTL leading placement verified (geometry only).")


if __name__ == "__main__":
    run()
