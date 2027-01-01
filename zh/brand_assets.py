"""Generate the original MeshShine angular monogram and exact raster fallbacks.

Only locally authored filled polygons are used; no third-party marks or artwork.
The 108dp adaptive layer fits its 66dp central safe circle. Pillow is needed
only to regenerate committed image resources and the resource inspection sheet.
"""
from pathlib import Path
import math
import os
import re
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "android/src/main/res"
BG = "#080808"
WHITE = "#FFFFFF"
INK = "#161616"
LIME = "#C7FF33"
MARK = [[(31,70),(35,40),(42,35),(54,48),(66,35),(73,40),(77,70),(66,70),(64,53),(54,63),(44,53),(42,70)]]
SMALL = [[(3,20),(5,6),(8,4),(12,9),(16,4),(19,6),(21,20),(17,20),(16,11),(12,15),(8,11),(7,20)]]
OFF = [[(3,20),(5,6),(8,4),(11,8),(11,14),(8,11),(7,20)],[(21,20),(19,6),(16,4),(13,8),(13,14),(16,11),(17,20)]]
DENSITIES = {"mdpi":48,"hdpi":72,"xhdpi":96,"xxhdpi":144,"xxxhdpi":192}


def write(rel, text):
    p=RES/rel;p.parent.mkdir(parents=True, exist_ok=True);p.write_text(text,encoding="utf-8",newline="\n")


def paths(polygons):
    return " ".join("M" + " L".join(f"{x},{y}" for x,y in polygon) + " Z" for polygon in polygons)


def vector(polygons,dp,color=WHITE,group=False):
    data=f'    <path android:pathData="{paths(polygons)}" android:fillColor="{color}"/>\n'
    if group: data='    <group android:name="mark" android:pivotX="54" android:pivotY="54">\n'+data+'    </group>\n'
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{dp}dp" android:height="{dp}dp"
    android:viewportWidth="{dp}" android:viewportHeight="{dp}">
{data}</vector>
'''


def render(polygons,size,viewport,origin=0,color=WHITE):
    scale=size*4/viewport
    im=Image.new("RGBA",(size*4,size*4));draw=ImageDraw.Draw(im)
    for poly in polygons:draw.polygon([((x-origin)*scale,(y-origin)*scale) for x,y in poly],fill=color)
    return im.resize((size,size),Image.Resampling.LANCZOS)


def icon(size,shape="roundrect",themed=False):
    n=size*4;im=Image.new("RGBA",(n,n),"#DDE7C5" if themed else BG)
    mask=Image.new("L",(n,n));d=ImageDraw.Draw(mask)
    if shape=="circle":d.ellipse((0,0,n-1,n-1),fill=255)
    else:d.rounded_rectangle((0,0,n-1,n-1),radius=round(n*.23),fill=255)
    im.putalpha(mask);im=im.resize((size,size),Image.Resampling.LANCZOS)
    im.alpha_composite(render(MARK,size,72,18,INK if themed else WHITE));return im


def font(size,bold=False):
    path=Path(os.getenv("WINDIR","C:/Windows"))/"Fonts"/("segoeuib.ttf" if bold else "segoeui.ttf")
    return ImageFont.truetype(str(path),size) if path.exists() else ImageFont.load_default(size=size)


def banner():
    im=Image.new("RGBA",(1280,720),BG);d=ImageDraw.Draw(im)
    im.alpha_composite(render(MARK,270,72,18),((1280-270)//2,105))
    d.text((640,430),"MeshShine",anchor="mm",font=font(96,True),fill=WHITE)
    return im.convert("RGB").resize((320,180),Image.Resampling.LANCZOS)


def preview():
    im=Image.new("RGBA",(1100,730),"#101010");d=ImageDraw.Draw(im)
    d.text((36,28),"MeshShine / Angular mark",font=font(40,True),fill=WHITE)
    d.text((38,82),"Original resource rendering · not device screenshots",font=font(19),fill="#AAAAAA")
    for i,(shape,themed,name) in enumerate([("roundrect",False,"Rounded"),("circle",False,"Circular"),("roundrect",True,"Themed mono")]):
        x=70+i*340;im.alpha_composite(icon(180,shape,themed),(x,132));d.text((x+90,333),name,font=font(20),fill=WHITE,anchor="mm")
    d.line((36,370,1064,370),fill="#333333",width=2)
    d.text((36,397),"24dp notification / tile",font=font(25,True),fill=WHITE)
    for i,(p,name) in enumerate([(SMALL,"Connected"),(OFF,"Disconnected")]):
        x=57+i*240
        im.alpha_composite(render(p,24,24),(x,467));im.alpha_composite(render(p,72,24),(x+42,443));d.text((x+52,548),name,font=font(16),fill="#BBBBBB",anchor="mm")
    d.text((600,397),"Standard splash · same mark",font=font(25,True),fill=WHITE)
    for i,(bg,fg) in enumerate([(BG,WHITE),(WHITE,INK)]):
        x=635+i*200;d.rounded_rectangle((x,448,x+160,652),radius=21,fill=bg,outline="#454545",width=2)
        im.alpha_composite(render(MARK,124,108,color=fg),(x+18,488))
    d.text((36,685),"Adaptive safety · independent mono · no added splash wait",font=font(18),fill=LIME)
    im.convert("RGB").save(ROOT/"docs/icon-system-1.3.0.png",optimize=True)


def main():
    write("values/ic_launcher_background.xml",f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">{BG}</color>\n</resources>\n')
    write("drawable/ic_launcher_foreground.xml", vector(MARK,108))
    write("drawable/ic_launcher_mono.xml",vector(MARK,108))
    write("drawable/ic_notification.xml",vector(SMALL,24))
    write("drawable/ic_notification_disabled.xml",vector(OFF,24))
    write("drawable/ic_tile.xml",vector(SMALL,24))
    write("drawable/mesh_notice_connected.xml",vector(SMALL,24))
    write("drawable/mesh_notice_disconnected.xml",vector(OFF,24))
    for density,size in DENSITIES.items():
        for name,shape in (("ic_launcher","roundrect"),("ic_launcher_round","circle")):
            icon(size,shape).save(RES/f"mipmap-{density}/{name}.webp",lossless=True,method=6)
    badge=RES/"drawable-nodpi/mesh_notice_badge.webp"
    badge.parent.mkdir(parents=True,exist_ok=True)
    badge.write_bytes((RES/"mipmap-xxxhdpi/ic_launcher.webp").read_bytes())
    banner().save(RES/"drawable-xhdpi/tv_banner.png",optimize=True)
    icon(512).save(ROOT/"metadata/en-US/images/icon.png",optimize=True)
    (ROOT/"android/src/main/ic_launcher-playstore.png").write_bytes((ROOT/"metadata/en-US/images/icon.png").read_bytes())
    write("values/mesh_splash_colors.xml",f'<resources><color name="mesh_splash_background">{WHITE}</color><color name="mesh_splash_ink">{INK}</color></resources>\n')
    write("values-night/mesh_splash_colors.xml",f'<resources><color name="mesh_splash_background">{BG}</color><color name="mesh_splash_ink">{WHITE}</color></resources>\n')
    write("drawable/mesh_splash_mark.xml",vector(MARK,108,"@color/mesh_splash_ink",group=True))
    write("animator/mesh_splash_appear.xml",'''<set xmlns:android="http://schemas.android.com/apk/res/android" android:ordering="together">
    <objectAnimator android:propertyName="scaleX" android:valueFrom="0.90" android:valueTo="1.0" android:valueType="floatType" android:duration="160" android:interpolator="@android:interpolator/fast_out_slow_in"/>
    <objectAnimator android:propertyName="scaleY" android:valueFrom="0.90" android:valueTo="1.0" android:valueType="floatType" android:duration="160" android:interpolator="@android:interpolator/fast_out_slow_in"/>
</set>\n''')
    write("drawable/mesh_splash_animated.xml",'''<animated-vector xmlns:android="http://schemas.android.com/apk/res/android" android:drawable="@drawable/mesh_splash_mark">
    <target android:name="mark" android:animation="@animator/mesh_splash_appear"/>
</animated-vector>\n''')
    for directory,drawable in [("values","mesh_splash_mark"),("values-v31","mesh_splash_animated")]:
        write(directory+"/splash.xml",f'''<?xml version="1.0" encoding="utf-8"?>
<resources>
<style name="Theme.App.SplashScreen" parent="Theme.SplashScreen">
    <item name="windowSplashScreenBackground">@color/mesh_splash_background</item>
    <item name="windowSplashScreenAnimatedIcon">@drawable/{drawable}</item>
    <item name="postSplashScreenTheme">@style/Theme.AppCompat.DayNight.NoActionBar</item>
</style>
</resources>
''')
    preview()
    print("Original monogram, launcher, splash and notification assets generated")

if __name__=="__main__":main()
