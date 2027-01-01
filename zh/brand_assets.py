"""Generate MeshShine brand resources and documentation preview (Pillow, no network).

PNG/WebP assets are committed. Run from the project root with Python + Pillow
to regenerate them; normal builds and upstream CI only need zh/check.py.
The preview's old assets come from the exact 1.2.1 Git commit, not a mock logo.
"""
from pathlib import Path
import io
import math
import os
import re
import subprocess
from PIL import Image, ImageDraw, ImageFont, ImageColor

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "android/src/main/res"
BG = "#101622"
BLUE, MINT = "#6996FF", "#6FE5B8"
MARK = [(34, 71), (34, 39), (54, 58), (74, 39), (74, 71)]
MARK_PATH = "M34,71 L34,39 L54,58 L74,39 L74,71"
MARK_WIDTH = 9.5
SMALL_PATH = "M5,19 L5,6 L12,13 L19,6 L19,19"
OFF_PATH = "M5,19 L5,6 L9,10 M15,10 L19,6 L19,19"
SMALL = [(5,19),(5,6),(12,13),(19,6),(19,19)]
OFF = [[(5,19),(5,6),(9,10)],[(15,10),(19,6),(19,19)]]
SCALE = 4
OLD = "a2fdfa4d79488af6f2cefa5612c39b789512d51c"
DENSITIES = {"mdpi":48,"hdpi":72,"xhdpi":96,"xxhdpi":144,"xxxhdpi":192}


def write(rel, text):
    path = RES / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


def vector(path, dp, width, gradient=None):
    if gradient:
        extra = ' xmlns:aapt="http://schemas.android.com/aapt"'
        body = f'''    <path android:pathData="{path}" android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round">
        <aapt:attr name="android:strokeColor">
            <gradient android:startX="30" android:startY="36" android:endX="78" android:endY="73"
                android:startColor="{BLUE}" android:endColor="{MINT}"/>
        </aapt:attr>
    </path>'''
    else:
        extra = ""
        body = f'''    <path android:pathData="{path}" android:strokeColor="#FFFFFFFF"
        android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round"/>'''
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"{extra}
    android:width="{dp}dp" android:height="{dp}dp"
    android:viewportWidth="{dp}" android:viewportHeight="{dp}">
{body}
</vector>
'''


def render_paths(size, view, paths, width, color, origin=(0,0), gradient=None):
    # Same stroke geometry as the Android vectors, with supersampling.
    n = size * SCALE
    factor = n / view
    mask = Image.new("L", (n,n), 0)
    draw = ImageDraw.Draw(mask)
    w = round(width*factor)
    for points in paths:
        pts = [((x-origin[0])*factor,(y-origin[1])*factor) for x,y in points]
        draw.line(pts, fill=255, width=w, joint="curve")
        r=w/2
        for x,y in pts:
            draw.ellipse((x-r,y-r,x+r,y+r), fill=255)
    if gradient:
        x1,y1,x2,y2,c1,c2=gradient
        c1,c2=ImageColor.getrgb(c1),ImageColor.getrgb(c2)
        dx,dy=x2-x1,y2-y1
        den=dx*dx+dy*dy
        pixels=[]
        for iy in range(n):
            y=iy/factor+origin[1]
            for ix in range(n):
                x=ix/factor+origin[0]
                t=max(0,min(1,((x-x1)*dx+(y-y1)*dy)/den))
                pixels.append(tuple(round(a+(b-a)*t) for a,b in zip(c1,c2)))
        fill=Image.new("RGB",(n,n))
        fill.putdata(pixels)
        fill=fill.convert("RGBA")
    else:
        fill=Image.new("RGBA",(n,n),color)
    fill.putalpha(mask)
    return fill.resize((size,size),Image.Resampling.LANCZOS)


def shape_icon(size, shape="rounded", themed=False):
    n=size*SCALE
    bg="#D6E6DF" if themed else BG
    base=Image.new("RGBA",(n,n),bg)
    mask=Image.new("L",(n,n),0)
    d=ImageDraw.Draw(mask)
    if shape=="circle":
        d.ellipse((0,0,n-1,n-1),fill=255)
    else:
        d.rounded_rectangle((0,0,n-1,n-1),radius=round(n*.23),fill=255)
    base.putalpha(mask)
    base=base.resize((size,size),Image.Resampling.LANCZOS)
    grad=None if themed else (30,36,78,73,BLUE,MINT)
    # Adaptive layers are 108x108; centered 72x72 is the ordinary mask viewport.
    mark=render_paths(size,72,[MARK],MARK_WIDTH,"#31564D",origin=(18,18),gradient=grad)
    base.alpha_composite(mark)
    return base


def font(size, bold=False):
    paths=[Path(os.getenv("WINDIR","C:/Windows"))/"Fonts"/("segoeuib.ttf" if bold else "segoeui.ttf")]
    paths+=[Path("/usr/share/fonts/truetype/dejavu")/("DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf")]
    for p in paths:
        if p.exists():
            return ImageFont.truetype(str(p),size)
    return ImageFont.load_default(size=size)


def banner():
    out=Image.new("RGBA",(1280,720),BG)
    d=ImageDraw.Draw(out)
    # Safe center: simple logo and brand, no network status or promotional claims.
    icon=render_paths(248,72,[MARK],MARK_WIDTH,BLUE,origin=(18,18),gradient=(30,36,78,73,BLUE,MINT))
    out.alpha_composite(icon,((1280-248)//2,110))
    d.text((640,421),"MeshShine",font=font(96,True),fill="#F3F7FC",anchor="mm")
    return out.convert("RGB").resize((320,180),Image.Resampling.LANCZOS)


def old_blob(rel):
    return subprocess.check_output(["git","-C",str(ROOT),"show",f"{OLD}:{rel}"])


def parse_simple_path(d):
    # Old adaptive foreground uses absolute M/C/L only. Sample cubic curves.
    tokens=re.findall(r"[MCL]|-?\d+(?:\.\d+)?",d)
    points=[];i=0;cur=None
    while i<len(tokens):
        cmd=tokens[i];i+=1
        if cmd in ("M","L"):
            cur=(float(tokens[i]),float(tokens[i+1]));i+=2;points.append(cur)
        elif cmd=="C":
            a=cur;b=(float(tokens[i]),float(tokens[i+1]));c=(float(tokens[i+2]),float(tokens[i+3]));e=(float(tokens[i+4]),float(tokens[i+5]));i+=6
            for k in range(1,61):
                t=k/60;u=1-t
                points.append(tuple(u**3*a[j]+3*u*u*t*b[j]+3*u*t*t*c[j]+t**3*e[j] for j in range(2)))
            cur=e
        else:
            raise ValueError(cmd)
    return points


def old_adaptive(size):
    import xml.etree.ElementTree as ET
    ns="{http://schemas.android.com/apk/res/android}"
    root=ET.fromstring(old_blob("android/src/main/res/drawable/ic_launcher_foreground.xml"))
    out=Image.new("RGBA",(size,size),BG)
    mask=Image.new("L",(size*SCALE,size*SCALE),0)
    ImageDraw.Draw(mask).rounded_rectangle((0,0,size*SCALE-1,size*SCALE-1),radius=round(size*SCALE*.23),fill=255)
    out.putalpha(mask.resize((size,size),Image.Resampling.LANCZOS))
    for p in root.findall("path"):
        pts=parse_simple_path(p.get(ns+"pathData"))
        stroke=float(p.get(ns+"strokeWidth"))
        g=next(p.iter("gradient"),None);gradient=None
        if g is not None:
            gradient=(float(g.get(ns+"startX")),float(g.get(ns+"startY")),float(g.get(ns+"endX")),float(g.get(ns+"endY")),g.get(ns+"startColor"),g.get(ns+"endColor"))
        out.alpha_composite(render_paths(size,72,[pts],stroke,p.get(ns+"strokeColor","#FFFFFF"),origin=(18,18),gradient=gradient))
    return out


def old_notification(size, disabled=False):
    import xml.etree.ElementTree as ET
    ns="{http://schemas.android.com/apk/res/android}"
    rel="android/src/main/res/drawable/ic_notification"+("_disabled" if disabled else "")+".xml"
    root=ET.fromstring(old_blob(rel))
    n=size*SCALE;out=Image.new("RGBA",(n,n));draw=ImageDraw.Draw(out)
    for p in root.findall("path"):
        v=re.match(r"M(-?[\d.]+),([\d.]+)a([\d.]+),",p.get(ns+"pathData"))
        if not v: raise ValueError(p.get(ns+"pathData"))
        x,y,r=map(float,v.groups())
        x+=r;scale=n/100
        draw.ellipse(((x-r)*scale,(y-r)*scale,(x+r)*scale,(y+r)*scale),fill=(255,255,255,round(255*float(p.get(ns+"fillAlpha","1")))))
    return out.resize((size,size),Image.Resampling.LANCZOS)


def preview():
    canvas=Image.new("RGBA",(1320,870),"#0D131E")
    d=ImageDraw.Draw(canvas)
    title=font(45,True);head=font(24,True);body=font(18);small=font(15)
    fg="#F3F7FC";muted="#A9B8CB"
    d.text((36,25),"MeshShine / Icon system",font=title,fill=fg)
    d.text((40,85),"1.2.2  ·  resource rendering, not a device screenshot",font=body,fill=muted)
    def panel(x,y,w,h,name):
        d.rounded_rectangle((x,y,x+w,y+h),radius=24,fill="#172231",outline="#26384C",width=2)
        d.text((x+22,y+18),name,font=head,fill=fg)
    panel(36,132,395,285,"Before")
    panel(449,132,835,285,"After · adaptive + themed")
    old=Image.open(io.BytesIO(old_blob("android/src/main/res/mipmap-xxxhdpi/ic_launcher.webp"))).convert("RGBA").resize((132,132),Image.Resampling.LANCZOS)
    canvas.alpha_composite(old,(76,204))
    canvas.alpha_composite(old_adaptive(132),(253,204))
    d.text((142,351),"Legacy nine dots",font=small,fill=muted,anchor="mm")
    d.text((319,351),"Old adaptive",font=small,fill=muted,anchor="mm")
    for i,(shape,themed,name) in enumerate([("circle",False,"Circular mask"),("rounded",False,"Rounded mask"),("rounded",True,"Themed mono")]):
        x=505+i*257
        canvas.alpha_composite(shape_icon(156,shape,themed),(x,190))
        d.text((x+78,364),name,font=body,fill=muted,anchor="mm")
    panel(36,435,806,398,"Notifications · system-tinted silhouette")
    panel(860,435,424,398,"Legacy / TV")
    d.text((61,496),"Previous 24 px",font=body,fill=muted)
    for x,off,name in [(250,False,"Connected"),(572,True,"Disconnected")]:
        canvas.alpha_composite(old_notification(24,off),(x,500))
        d.text((x+32,499),name,font=small,fill=muted)
    d.text((61,554),"New icon 24 px, 72 px detail",font=body,fill=muted)
    for x,paths,name in [(250,[SMALL],"Linked M"),(572,OFF,"Open center")]:
        canvas.alpha_composite(render_paths(24,24,paths,3,"#FFFFFF"),(x,594))
        canvas.alpha_composite(render_paths(72,24,paths,3,"#FFFFFF"),(x+45,570))
        d.text((x+82,671),name,font=small,fill=muted,anchor="mm")
    d.rounded_rectangle((62,715,814,793),radius=18,fill="#F1F5FB")
    d.text((80,742),"Light system surface",font=body,fill="#34455C")
    for x,paths in [(425,[SMALL]),(588,OFF)]:
        canvas.alpha_composite(render_paths(24,24,paths,3,"#182332"),(x,742))
    canvas.alpha_composite(shape_icon(104,"rounded"),(890,500))
    canvas.alpha_composite(shape_icon(104,"circle"),(1020,500))
    canvas.alpha_composite(shape_icon(48,"rounded"),(1162,528))
    d.text((1080,630),"48–192 px · both shapes",font=small,fill=muted,anchor="mm")
    tv=banner().convert("RGBA").resize((276,155),Image.Resampling.LANCZOS)
    canvas.alpha_composite(tv,(934,657))
    d.text((1072,817),"Android TV banner",font=small,fill=muted,anchor="mm")
    canvas.convert("RGB").save(ROOT/"docs/icon-comparison.png",optimize=True)


def main():
    write("values/ic_launcher_background.xml", '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">' + BG + '</color>\n</resources>\n')
    write("drawable/ic_launcher_foreground.xml",vector(MARK_PATH,108,MARK_WIDTH,True))
    write("drawable/ic_launcher_mono.xml",vector(MARK_PATH,108,MARK_WIDTH))
    write("drawable/ic_notification.xml",vector(SMALL_PATH,24,3))
    write("drawable/ic_notification_disabled.xml",vector(OFF_PATH,24,3))
    write("drawable/ic_tile.xml",vector(SMALL_PATH,24,3))
    for name in ("ic_launcher","ic_launcher_round"):
        write(f"mipmap-anydpi-v26/{name}.xml",'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background"/>
    <foreground android:drawable="@drawable/ic_launcher_foreground"/>
    <monochrome android:drawable="@drawable/ic_launcher_mono"/>
</adaptive-icon>
''')
    for dpi,size in DENSITIES.items():
        for name,shape in (("ic_launcher","rounded"),("ic_launcher_round","circle")):
            shape_icon(size,shape).save(RES/f"mipmap-{dpi}/{name}.webp",lossless=True,method=6)
    banner().save(RES/"drawable-xhdpi/tv_banner.png",optimize=True)
    shape_icon(512).save(ROOT/"metadata/en-US/images/icon.png",optimize=True)
    preview()
    print("Brand assets and preview generated.")


if __name__=="__main__":
    main()
