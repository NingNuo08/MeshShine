"""Rebuild Android brand resources from the approved shared Splice SVG.

The existing manifest, package identity and splash timings are not changed.
Pillow is used only for explicit regeneration of committed raster fallbacks.
"""
from pathlib import Path
import os
from PIL import Image, ImageDraw, ImageFont
from splice_mark import (
    vector, render_mark, icon, metadata_icon, BG, WHITE, INK, ADAPTIVE_SCALE, STATUS_SCALE,
)

ROOT=Path(__file__).resolve().parent.parent
RES=ROOT/"android/src/main/res"
DENSITIES={"mdpi":48,"hdpi":72,"xhdpi":96,"xxhdpi":144,"xxxhdpi":192}
LIME="#C7FF33"

def write(rel,text):
    p=RES/rel
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(text,encoding="utf-8",newline="\n")

def font(size,bold=False):
    path=Path(os.getenv("WINDIR","C:/Windows"))/"Fonts"/("segoeuib.ttf" if bold else "segoeui.ttf")
    return ImageFont.truetype(str(path),size) if path.exists() else ImageFont.load_default(size=size)

def banner():
    im=Image.new("RGBA",(1280,720),BG);d=ImageDraw.Draw(im)
    im.alpha_composite(render_mark(270,108,.78),((1280-270)//2,105))
    d.text((640,430),"MeshShine",anchor="mm",font=font(96,True),fill=WHITE)
    return im.convert("RGB").resize((320,180),Image.Resampling.LANCZOS)

def preview():
    im=Image.new("RGBA",(1100,800),"#101010");d=ImageDraw.Draw(im)
    d.text((36,28),"MeshShine / Splice",font=font(40,True),fill=WHITE)
    d.text((38,82),"Rendered from the approved SVG; not a device screenshot",font=font(19),fill="#AAAAAA")
    for i,(shape,themed,name) in enumerate([("roundrect",False,"Rounded"),("circle",False,"Circular"),("roundrect",True,"Themed mono")]):
        x=70+i*340;im.alpha_composite(icon(180,shape,themed),(x,132))
        d.text((x+90,333),name,font=font(20),fill=WHITE,anchor="mm")
    d.line((36,370,1064,370),fill="#333333",width=2)
    d.text((36,397),"Status / real 24px and pixel view",font=font(24,True),fill=WHITE)
    for i,(offline,name) in enumerate([(False,"Connected"),(True,"Disconnected")]):
        x=57+i*240
        mark=render_mark(24,24,STATUS_SCALE,offline=offline)
        im.alpha_composite(mark,(x,467))
        im.alpha_composite(mark.resize((96,96),Image.Resampling.NEAREST),(x+42,443))
        d.text((x+72,556),name,font=font(16),fill="#BBBBBB",anchor="mm")
    d.text((600,397),"System splash - same mark",font=font(25,True),fill=WHITE)
    for i,(bg,fg) in enumerate([(BG,WHITE),(WHITE,INK)]):
        x=635+i*200;d.rounded_rectangle((x,448,x+160,652),radius=21,fill=bg,outline="#454545",width=2)
        im.alpha_composite(render_mark(124,108,ADAPTIVE_SCALE,fg),(x+18,488))
    d.text((38,610),"Actual launcher pixels",font=font(20,True),fill=WHITE)
    for i,size in enumerate((16,24,32,48,128)):
        tile=icon(size);x=44+i*98
        im.alpha_composite(tile,(x,635+(128-size)//2))
        d.text((x,766),str(size)+"px",font=font(14),fill="#AAAAAA")
    d.text((612,702),"Adaptive safe circle | No added startup waiting",font=font(18),fill=LIME)
    im.convert("RGB").save(ROOT/"docs/icon-system-splice.png",optimize=True)

def main():
    # Foreground and themed layer use exactly the approved connected geometry.
    write("drawable/ic_launcher_foreground.xml",vector(108))
    write("drawable/ic_launcher_mono.xml",vector(108))
    for name in ("ic_notification","ic_tile","mesh_notice_connected"):
        write("drawable/"+name+".xml",vector(24))
    for name in ("ic_notification_disabled","mesh_notice_disconnected"):
        write("drawable/"+name+".xml",vector(24,offline=True))
    for density,size in DENSITIES.items():
        for name,shape in (("ic_launcher","roundrect"),("ic_launcher_round","circle")):
            icon(size,shape).save(RES/f"mipmap-{density}/{name}.webp",lossless=True,method=6)
    # Retain a compatibility artwork file for the existing rebuild overlay: the notification
    # builder never uses it as a large icon.
    badge=RES/"drawable-nodpi/mesh_notice_badge.webp"
    badge.write_bytes((RES/"mipmap-xxxhdpi/ic_launcher.webp").read_bytes())
    banner().save(RES/"drawable-xhdpi/tv_banner.png",optimize=True)
    metadata_icon(ROOT)
    (ROOT/"android/src/main/ic_launcher-playstore.png").write_bytes((ROOT/"metadata/en-US/images/icon.png").read_bytes())
    # Reuse the existing 160 ms native splash animation without a service/startup delay.
    write("drawable/mesh_splash_mark.xml",vector(108,"@color/mesh_splash_ink",animated=True))
    preview()
    print("Splice Android launcher, notification, tile, splash and banner generated")

if __name__=="__main__":main()
