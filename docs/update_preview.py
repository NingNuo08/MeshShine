"""Create a gallery from actual Layoutlib production About fixtures (not device captures)."""
from pathlib import Path
from PIL import Image,ImageDraw,ImageFont
root=Path(__file__).resolve().parents[1]
d=root/"android/src/screenshotTestDebug/reference/com/tailscale/ipn/ui/dashboard/MeshVisualTestKt"
names=[("UpdateAvailableDark","AVAILABLE"),("UpdateDownloadingDark","DOWNLOADING"),
    ("UpdateVerifiedDark","VERIFIED"),("UpdateInvalidLight","REJECTED"),("UpdatePermissionLargeFont","200% TEXT")]
canvas=Image.new("RGB",(1560,770),"#171717")
draw=ImageDraw.Draw(canvas)
font=ImageFont.load_default(size=18)
for i,(name,label) in enumerate(names):
    (source,)=d.glob(name+"_*.png")
    with Image.open(source) as preview:
        im=preview.convert("RGB");im.thumbnail((300,700),Image.Resampling.LANCZOS)
    x=12+310*i
    canvas.paste(im,(x+(300-im.width)//2,38))
    draw.text((x+150,18),label,anchor="mm",fill="white",font=font)
draw.text((780,754),"ACTUAL COMPOSE ABOUT VIEW / SYNTHETIC RELEASE / NO SYSTEM INSTALLER OR NETWORK",
    anchor="mm",fill="#AAAAAA",font=font)
canvas.save(root/"docs/update-preview-1.3.2.png",optimize=True)
