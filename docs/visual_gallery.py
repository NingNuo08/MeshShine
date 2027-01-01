"""Compose a gallery from checked-in host-rendered production previews."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parents[1]
refs = root / "android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt"
shots = [("HomeTwoActiveDark", "BOARD"), ("DeviceList360Dark", "DEVICES"), ("TopologyDark", "TOPOLOGY"), ("Events360Dark", "EVENTS")]
canvas = Image.new("RGB", (1480, 880), "#171717")
draw = ImageDraw.Draw(canvas)
font = ImageFont.load_default(size=18)
for i,(prefix,title) in enumerate(shots):
    (source,) = refs.glob(prefix+"_*.png")
    with Image.open(source) as preview:
        im=preview.convert("RGB"); im.thumbnail((350,795),Image.Resampling.LANCZOS)
    x=20+i*365
    canvas.paste(im,(x,42)); draw.text((x+175,21),title,anchor="mm",fill="#FFFFFF",font=font)
draw.text((740,855),"ACTUAL COMPOSE HOST RENDER  /  SYNTHETIC FIXTURE  /  GPU FALLBACK",anchor="mm",fill="#AAAAAA",font=font)
version = next(line.split("=",1)[1] for line in (root/"zh/version.properties").read_text().splitlines()
               if line.startswith("CLIENT_VERSION="))
canvas.save(root/f"docs/visual-preview-{version}.png",optimize=True)
