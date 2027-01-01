import sys
sys.dont_write_bytecode = True
from splice_mark import render_mark, icon, ADAPTIVE_SCALE, STATUS_SCALE, BG, WHITE, INK
from PIL import Image
from pathlib import Path
import math, sys
def components(mask):
    remaining={(x,y) for y in range(mask.height) for x in range(mask.width) if mask.getpixel((x,y))>=128}
    sizes=[]
    while remaining:
        stack=[remaining.pop()]; n=0
        while stack:
            x,y=stack.pop();n+=1
            for p in ((x-1,y),(x+1,y),(x,y-1),(x,y+1)):
                if p in remaining:remaining.remove(p);stack.append(p)
        sizes.append(n)
    return sorted(sizes,reverse=True)
def lum(color):
    def l(v):
        v=v/255
        return v/12.92 if v<=.04045 else ((v+.055)/1.055)**2.4
    return sum(l(v)*w for v,w in zip(color,(.2126,.7152,.0722)))
def contrast(a,b):
    a,b=sorted((lum(a),lum(b)))
    return (b+.05)/(a+.05)
def main(argv):
    root=Path(__file__).resolve().parent.parent
    assert argv in (["--android"],["--windows"]), "choose a platform"
    adaptive=render_mark(108)
    alpha=adaptive.getchannel("A")
    radius=max(math.hypot(x+.5-54,y+.5-54) for y in range(108) for x in range(108) if alpha.getpixel((x,y))>12)
    assert radius<33,radius
    print("adaptive nontransparent radius",round(radius,2),"< 33")
    for size in (16,24,32):
        scale=STATUS_SCALE*size/24
        for offline in (False,True):
            white=render_mark(size,size,scale,color=WHITE,offline=offline)
            black=render_mark(size,size,scale,color=INK,offline=offline)
            assert white.getchannel("A").tobytes()==black.getchannel("A").tobytes()
            parts=components(white.getchannel("A"))
            assert len(parts)==(4 if offline else 3), (size,offline,parts)
            assert min(parts)>=1,(size,parts)
            print(size,"offline" if offline else "online","opaque component areas",parts)
    assert contrast((255,255,255),(8,8,8))>19
    assert contrast((22,22,22),(245,245,245))>15
    print("both glyph palettes exceed 15:1 contrast")
    expected=icon(512)
    actual=Image.open(root/"metadata/en-US/images/icon.png").convert("RGBA")
    assert actual.tobytes()==expected.tobytes()
    if argv==["--windows"]:
        frames=(16,24,32,48,64,128,256)
        with Image.open(root/"windows/assets/MeshShine.ico") as ico:
            assert ico.ico.sizes()=={(n,n) for n in frames}
            for size in frames:
                assert ico.ico.getimage((size,size)).convert("RGBA").tobytes()==icon(size).tobytes(),size
        print("7 ICO frames match independently rendered images")
    else:
        res=root/"android/src/main/res"
        for name,shape in (("ic_launcher","roundrect"),("ic_launcher_round","circle")):
            for density,px in (("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)):
                actual=Image.open(res/f"mipmap-{density}/{name}.webp").convert("RGBA")
                assert actual.tobytes()==icon(px,shape).tobytes(),(density,name)
        print("10 Android WebP launcher variants match independently rendered images")
if __name__=="__main__":main(sys.argv[1:])
