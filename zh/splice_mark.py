"""Canonical Splice mark. Runtime builds use committed resources; Pillow only generates them."""
from pathlib import Path
import math
import re
import xml.etree.ElementTree as ET

SVG = Path(__file__).with_name("meshshine_splice.svg")
NS = "{http://www.w3.org/2000/svg}"
ROOT = ET.parse(SVG).getroot()
assert ROOT.attrib["viewBox"] == "0 0 100 100"
PATH = next(ROOT.iter(NS + "path")).attrib
SPINE = PATH["d"]
assert SPINE == "M27 24 V41 Q27 50 36 50 H64 Q73 50 73 59 V76"
STROKE = float(PATH["stroke-width"])
assert STROKE == 18 and PATH["stroke-linecap"] == PATH["stroke-linejoin"] == "round"
DOTS = tuple(tuple(float(c.attrib[a]) for a in ("cx","cy","r")) for c in ROOT.iter(NS+"circle"))
assert DOTS == ((73,24,9),(27,76,9))
OFFLINE = SPINE.replace("H64", "M64 50")
BG = "#080808"
WHITE = "#FFFFFF"
INK = "#161616"
ADAPTIVE_SCALE = .63
STATUS_SCALE = .23
ICON_SCALE = .78

def dot_path():
    return " ".join(f"M{cx-r:g},{cy:g} A{r:g},{r:g} 0 1,0 {cx+r:g},{cy:g} A{r:g},{r:g} 0 1,0 {cx-r:g},{cy:g} Z" for cx,cy,r in DOTS)

def mark_groups(dp, offline=False, color=WHITE, scale=None):
    scale = (STATUS_SCALE if dp==24 else ADAPTIVE_SCALE) if scale is None else scale
    move=dp/2-50*scale
    return f"""<group android:scaleX="{scale:g}" android:scaleY="{scale:g}" android:translateX="{move:g}" android:translateY="{move:g}">
        <path android:pathData="{OFFLINE if offline else SPINE}" android:strokeColor="{color}" android:strokeWidth="18" android:strokeLineCap="round" android:strokeLineJoin="round"/>
        <path android:pathData="{dot_path()}" android:fillColor="{color}"/>
    </group>"""

def vector(dp,color=WHITE,animated=False,offline=False):
    data=mark_groups(dp,offline,color)
    if animated: data='<group android:name="mark" android:pivotX="54" android:pivotY="54">\n    '+data+'\n    </group>'
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{dp}dp" android:height="{dp}dp"
    android:viewportWidth="{dp}" android:viewportHeight="{dp}">
    {data}
</vector>
'''

def path_samples(path):
    """Sample the approved SVG's two quadratic turns, preserving move (disconnected) segments."""
    tokens=iter(re.findall(r"[MVHQ]|-?\d+(?:\.\d+)?",path))
    result=[]
    for cmd in tokens:
        def n(): return float(next(tokens))
        if cmd=="M":
            result.append([(n(),n())])
        elif cmd in "VH":
            x,y=result[-1][-1]
            result[-1].append((x,n()) if cmd=="V" else (n(),y))
        elif cmd=="Q":
            x,y=result[-1][-1]; a,b,c,d=n(),n(),n(),n()
            for i in range(1,33):
                t=i/32;u=1-t
                result[-1].append((u*u*x+2*u*t*a+t*t*c,u*u*y+2*u*t*b+t*t*d))
        else: raise ValueError(cmd)
    return result

def render_mark(size,viewport=108,scale=ADAPTIVE_SCALE,color=WHITE,offline=False):
    from PIL import Image,ImageDraw
    supersample=8 if size<=64 else 4
    n=size*supersample
    image=Image.new("RGBA",(n,n))
    d=ImageDraw.Draw(image)
    s=n*scale/viewport
    move=n/2-50*s
    def point(p):return move+p[0]*s,move+p[1]*s
    def circle(x,y,r):
        a,b=point((x,y));q=r*s
        d.ellipse((a-q,b-q,a+q,b+q),fill=color)
    for part in path_samples(OFFLINE if offline else SPINE):
        d.line([point(p) for p in part],fill=color,width=round(STROKE*s),joint="curve")
        for x,y in part:circle(x,y,STROKE/2)
    for x,y,r in DOTS:circle(x,y,r)
    return image.resize((size,size),Image.Resampling.LANCZOS)

def icon(size,shape="roundrect",themed=False,light=False):
    from PIL import Image,ImageDraw
    n=size*4
    foreground=INK if (themed or light) else WHITE
    fill="#DDE7C5" if themed else "#F5F5F5" if light else BG
    im=Image.new("RGBA",(n,n),fill)
    mask=Image.new("L",(n,n))
    d=ImageDraw.Draw(mask)
    if shape=="circle":d.ellipse((0,0,n-1,n-1),fill=255)
    else:d.rounded_rectangle((0,0,n-1,n-1),radius=round(n*.235),fill=255)
    im.putalpha(mask);im=im.resize((size,size),Image.Resampling.LANCZOS)
    im.alpha_composite(render_mark(size,108,ICON_SCALE,foreground))
    return im

def metadata_icon(root):
    p=Path(root)/"metadata/en-US/images/icon.png"
    icon(512).save(p,optimize=True)

def windows_icons(root):
    root=Path(root)
    metadata_icon(root)
    frames=[icon(n) for n in (16,24,32,48,64,128,256)]
    ico=root/"windows/assets/MeshShine.ico"
    frames[-1].save(ico,format="ICO",sizes=[i.size for i in frames],append_images=frames[:-1])
    from PIL import Image
    with Image.open(ico) as loaded:
        assert loaded.ico.sizes()=={i.size for i in frames},loaded.ico.sizes()
        for frame in frames:
            actual=loaded.ico.getimage(frame.size).convert("RGBA")
            assert actual.tobytes()==frame.tobytes(),frame.size
if __name__=="__main__":
    import sys
    if sys.argv[1:]!=["--windows"]:
        raise SystemExit("Usage: python zh/splice_mark.py --windows")
    windows_icons(Path(__file__).resolve().parent.parent)
    print("Splice metadata and seven Windows ICO frames generated")
