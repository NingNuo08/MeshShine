"""Compose a gallery from the checked-in, host-rendered production previews."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parents[1]
refs = root / "android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt"
shots = [("DeviceList360Dark", "DEVICES / DARK"), ("Events360Dark", "EVENTS / DARK"), ("DeviceList360Light", "DEVICES / LIGHT")]
canvas = Image.new("RGB", (1080, 856), "#111823")
draw = ImageDraw.Draw(canvas)
font = ImageFont.load_default(size=19)
for i, (prefix, title) in enumerate(shots):
    (source,) = refs.glob(prefix + "_*.png")
    with Image.open(source) as preview:
        im = preview.convert("RGB")
        im.thumbnail((330, 744), Image.Resampling.LANCZOS)
    x = i * 350 + 15
    canvas.paste(im, (x + (350 - im.width) // 2, 51))
    draw.text((x + 175, 26), title, anchor="mm", fill="#CBDCF2", font=font)
draw.text((540, 819), "PRODUCTION COMPOSE  /  HOST RENDERING  /  SYNTHETIC DATA", anchor="mm", fill="#A2B3C9", font=font)
canvas.save(root / "docs/visual-preview-1.2.5.png", optimize=True)
