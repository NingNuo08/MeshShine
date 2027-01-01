"""Generate the README illustration from the current theme palette and brand artwork.

Requires Pillow and Microsoft YaHei (or equivalent font files passed with --font).
This is a diagram, not a device screenshot. All device names and metrics are fictional.
"""
from pathlib import Path
import argparse
import math
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument("--font", default=r"C:\Windows\Fonts\msyh.ttc")
parser.add_argument("--bold", default=r"C:\Windows\Fonts\msyhbd.ttc")
args = parser.parse_args()
S = 2
W, H = 1320, 900
im = Image.new("RGB", (W*S, H*S), "#0F1622")
d = ImageDraw.Draw(im)

def coord(v): return int(round(v*S))
def box(b): return tuple(coord(x) for x in b)
def font(size, bold=False): return ImageFont.truetype(args.bold if bold else args.font, coord(size))
def text(x, y, value, size=15, fill="#F3F7FC", bold=False, anchor="la"):
    d.text((coord(x),coord(y)), value, font=font(size,bold), fill=fill, anchor=anchor)
def rect(b, fill, radius=0, outline=None, width=1):
    d.rounded_rectangle(box(b), radius=coord(radius), fill=fill, outline=outline, width=coord(width))
def ellipse(x,y,r,fill,outline=None,width=1):
    d.ellipse(box((x-r,y-r,x+r,y+r)),fill=fill,outline=outline,width=coord(width))
def line(points,fill,width=1):
    d.line([(coord(x),coord(y)) for x,y in points],fill=fill,width=coord(width),joint="curve")
def mix(a,b,t):
    return tuple(round(int(a[i:i+2],16)*(1-t)+int(b[i:i+2],16)*t) for i in (1,3,5))
def center(x,y,value,size,fill,bold=False):
    text(x,y,value,size,fill,bold,"mm")
def icon(x,y,size):
    artwork=Image.open(ROOT/"metadata/en-US/images/icon.png").convert("RGBA")
    artwork=artwork.resize((coord(size),coord(size)),Image.Resampling.LANCZOS)
    im.paste(artwork,(coord(x),coord(y)),artwork)
def eye(cx,cy,c):
    line([(cx-10,cy),(cx-5,cy-5),(cx,cy-7),(cx+5,cy-5),(cx+10,cy),(cx+5,cy+5),(cx,cy+7),(cx-5,cy+5),(cx-10,cy)],c,1.6)
    ellipse(cx,cy,2.7,c)
def bell(cx,cy,c):
    line([(cx-7,cy+5),(cx-5,cy+2),(cx-5,cy-4),(cx-2,cy-7),(cx+2,cy-7),(cx+5,cy-4),(cx+5,cy+2),(cx+7,cy+5),(cx-7,cy+5)],c,1.5)
    ellipse(cx,cy+8,1.4,c)
def gear(cx,cy,c):
    for j in range(8):
        a=j*math.pi/4
        line([(cx+6*math.cos(a),cy+6*math.sin(a)),(cx+9*math.cos(a),cy+9*math.sin(a))],c,2)
    ellipse(cx,cy,6,None,c,1.5); ellipse(cx,cy,2.2,c)
def switch(x,y,t):
    rect((x,y,x+48,y+27),t["primary"],14)
    ellipse(x+34.5,y+13.5,10.1,"#FFFFFF")
def pill(x,y,label,t,dim=False):
    bg=t["tag"]
    tw=d.textlength(label,font=font(12,True))/S
    rect((x,y,x+tw+29,y+26),bg,13)
    ellipse(x+11,y+13,3,t["mint"])
    text(x+20,y+4,label,12,t["mint"],True)
def devicon(cx,cy,i,c):
    if i=="nas":
        rect((cx-9,cy-10,cx+9,cy+10),None,3,c,1.5)
        line([(cx-5,cy-4),(cx+4,cy-4)],c,1.5); ellipse(cx+4,cy+3,1.5,c)
    elif i=="pc":
        rect((cx-10,cy-8,cx+10,cy+5),None,2,c,1.5)
        line([(cx,cy+5),(cx,cy+10)],c,1.5); line([(cx-6,cy+10),(cx+6,cy+10)],c,1.5)
    elif i=="phone":
        rect((cx-6,cy-11,cx+6,cy+11),None,2,c,1.5); ellipse(cx,cy+7,1,c)
    else:
        rect((cx-10,cy-8,cx+10,cy+8),None,3,c,1.5)
        line([(cx-6,cy-1),(cx+6,cy-1)],c,1.5); ellipse(cx+5,cy+4,1.2,c)
dark={"bg":"#0F1622","surface":"#182231","low":"#152030","title":"#F3F7FC","muted":"#B2C0D3","edge":"#2B3B50","mint":"#72E6BC","blue":"#83B7FF","primary":"#3E5DB3","tag":"#203A3E","nav":"#222D3B","navsel":"#3C495A","action":"#BDD5FF"}
light={"bg":"#F2F5F9","surface":"#FFFFFF","low":"#F2F5F9","title":"#182333","muted":"#516174","edge":"#DDE4EE","mint":"#087867","blue":"#225FAF","primary":"#355BB2","tag":"#E1F1ED","nav":"#E2E9F2","navsel":"#CDD9EA","action":"#284B99"}
PANEL_W=382
PANEL_H=765

def card(x,y,w,h,t,accent=False):
    rect((x,y,x+w,y+h),t["surface"],20,t["edge"] if not accent else mix(t["edge"],t["mint"],.45))
def phone(x,y,t):
    rect((x-2,y-2,x+PANEL_W+2,y+PANEL_H+2),"#2D465A",32)
    rect((x,y,x+PANEL_W,y+PANEL_H),t["bg"],30)
    # Only a schematic system status area, not a captured device status bar.
    text(x+20,y+15,"19:20",12,t["title"],True)
    for i in range(3): rect((x+310+i*4,y+25-i*3,x+312+i*4,y+25),t["muted"],1)
    rect((x+332,y+17,x+350,y+25),None,2,t["muted"],1)
    rect((x+334,y+19,x+346,y+23),t["muted"],1)
def header(x,y,t,compact=False):
    if compact:
        rect((x,y+37,x+PANEL_W,y+89),t["surface"],0)
        line([(x,y+89),(x+PANEL_W,y+89)],t["edge"])
        ellipse(x+20,y+63,4,t["mint"])
        text(x+33,y+50,"已连接",16,t["title"],True)
        eye(x+271,y+63,t["muted"]); switch(x+309,y+50,t)
        return
    cx=x+14; cy=y+39
    card(cx,cy,354,103,t,True)
    icon(cx+12,cy+11,38)
    text(cx+60,cy+10,"MeshShine",18,t["title"],True)
    text(cx+60,cy+36,"studio.example",12,t["muted"])
    eye(cx+229,cy+31,t["muted"]); bell(cx+275,cy+31,t["muted"]); gear(cx+320,cy+31,t["muted"])
    pill(cx+12,cy+65,"已连接",t); switch(cx+292,cy+63,t)
def heading(x,y,name,t):
    text(x+18,y,name,21,t["title"],True)
    text(x+18,y+30,"●  4 / 5 在线",12,t["mint"],True)
def exitcard(x,y,t):
    card(x+14,y,354,108,t,True)
    text(x+28,y+11,"出口节点",13,t["muted"])
    text(x+28,y+34,"Cloud · HK",18,t["title"],True)
    line([(x+337,y+36),(x+344,y+43),(x+351,y+36)],t["muted"],1.6)
    pill(x+28,y+71,"正在使用",t); text(x+319,y+73,"停用",14,t["action"],True)
def metrics(x,y,t):
    text(x+28,y+12,"节点流量",14,t["muted"],True)
    for dx,label,value,color in ((28,"↓ 接收","1.2 MB/s",t["blue"]),(203,"↑ 发送","284 KB/s",t["mint"])):
        rect((x+dx,y+40,x+dx+150,y+105),t["low"],15)
        text(x+dx+11,y+48,label,12,color,True)
        text(x+dx+11,y+69,value,18,t["title"],True)
def nav(x,y,t,active):
    xx=x+14; yy=y+PANEL_H-80
    rect((xx,yy,xx+354,64+yy),t["nav"],32,t["edge"],1)
    slot=354/4
    rect((xx+4+slot*active,yy+4,xx+slot*(active+1)-4,yy+60),t["navsel"],28)
    for j,label in enumerate(["仪表盘","设备","拓扑","日志"]):
        cx=xx+slot*(j+.5); cy=yy+20
        c=t["title"] if j==active else t["muted"]
        if j==0:
            for dx,dy in [(-6,-6),(6,-6),(-6,6),(6,6)]: rect((cx+dx-4,cy+dy-4,cx+dx+4,cy+dy+4),None,2,c,1.5)
        elif j==1: devicon(cx,cy,"pc",c)
        elif j==2:
            for dx,dy in [(-8,-7),(8,-7),(0,9)]:
                line([(cx,cy),(cx+dx,cy+dy)],c,1.5); ellipse(cx+dx,cy+dy,3,c)
            ellipse(cx,cy,3,c)
        else:
            for offset in (-6,0,6): line([(cx-8,cy+offset),(cx+8,cy+offset)],c,1.4)
        center(cx,yy+46,label,12,c,j==active)
    rect((x+142,y+PANEL_H-7,x+240,y+PANEL_H-4),t["muted"],2)
def row(x,y,t,name,detail,status,kind="server",online=True):
    rect((x+14,y,x+368,y+57),t["surface"],17,t["edge"])
    color=t["mint"] if online else t["muted"]
    devicon(x+37,y+28,kind,t["blue"] if online else t["muted"])
    text(x+60,y+8,name,15,t["title"],True)
    text(x+60,y+30,detail,11,t["muted"])
    text(x+347,y+19,status,13,color,True,"ra")
def dotted_grid(x0,y0,x1,y1,points,t):
    for gy in range(y0,y1,8):
        for gx in range(x0,x1,8):
            color=mix(t["surface"],t["muted"],.18); r=1.05
            for px,py in points:
                ds=math.hypot(gx-px,gy-py)
                if 19<ds<34:
                    gain=.63*(1-abs(ds-26)/8)
                    color=mix(t["surface"],t["blue"] if gy<=py else t["mint"],max(.18,gain)); r=1.25
            ellipse(gx,gy,r,color)
def overview(x,y,t):
    phone(x,y,t); header(x,y,t); heading(x,y+154,"My Phone",t); exitcard(x,y+210,t)
    yy=y+330
    card(x+14,yy,354,218,t); metrics(x,yy,t)
    points=[(x+76,yy+145),(x+191,yy+145),(x+306,yy+145)]
    dotted_grid(x+26,yy+111,x+356,yy+179,points,t)
    for (px,py),name in zip(points,["Home NAS","Cloud · HK","Work PC"]):
        ellipse(px,py,12,mix(t["surface"],t["mint"],.17)); ellipse(px,py,4.8,t["mint"])
        center(px,py+22,name,11,t["title"],True)
    text(x+28,yy+190,"点击节点查看收发速率",12,t["muted"])
    text(x+23,y+560,"设备地址",12,t["muted"])
    text(x+23,y+580,"100.64.0.42",18,t["title"],True)
    text(x+23,y+617,"所有设备  ›",13,t["title"],True)
    text(x+351,y+617,"全部测延迟",13,t["action"],True,"ra")
    row(x,y+642,t,"Home NAS","100.64.0.8 · 直连","12 ms","nas")
    # Navigation overlaps only the last fictional list row as in the scrolling UI.
    nav(x,y,t,0)
def devices(x,y,t):
    phone(x,y,t); header(x,y,t,True); heading(x,y+103,"设备",t)
    rect((x+14,y+158,x+368,y+211),None,15,t["edge"],1.5)
    ellipse(x+36,y+183,7,None,t["muted"],1.6); line([(x+41,y+188),(x+47,y+194)],t["muted"],1.6)
    text(x+57,y+175,"搜索设备名称或 IP",14,t["muted"])
    text(x+28,y+227,"测出口延迟",13,t["action"],True)
    text(x+176,y+227,"打开出口设置",13,t["action"],True)
    text(x+28,y+255,"Cloud · HK",14,t["title"])
    text(x+351,y+255,"35 ms",14,t["mint"],True,"ra")
    text(x+351,y+290,"全部测延迟",13,t["action"],True,"ra")
    for i,r in enumerate([
        ("My Phone","100.64.0.42","本机","phone",True),
        ("Home NAS","100.64.0.8 · 直连","12 ms","nas",True),
        ("Cloud · HK","100.64.0.20 · 出口节点 · 直连","35 ms","server",True),
        ("Work PC","100.64.0.13 · DERP","78 ms","pc",True),
        ("Laptop","100.64.0.18","离线","pc",False),
    ]): row(x,y+319+i*66,t,*r)
    nav(x,y,t,1)
def topology(x,y,t):
    phone(x,y,t); header(x,y,t); heading(x,y+154,"拓扑",t)
    yy=y+210
    card(x+14,yy,354,448,t); metrics(x,yy,t)
    cx=x+191; cy=yy+278
    pts=[(cx,yy+180),(cx+107,cy),(cx,yy+376),(cx-107,cy)]
    dotted_grid(x+26,yy+117,x+356,yy+420,pts[:3],t)
    for i,(px,py) in enumerate(pts):
        if i==3: continue
        if i==2:
            for step in range(0,100,13):
                f=step/100; g=min(1,(step+7)/100)
                line([(cx+(px-cx)*f,cy+(py-cy)*f),(cx+(px-cx)*g,cy+(py-cy)*g)],t["mint"],1.4)
        else:
            line([(cx,cy),(px,py)],t["mint"],1.4)
        f=.42 if i==0 else .67
        ellipse(cx+(px-cx)*f,cy+(py-cy)*f,3.1,t["blue"] if i==0 else t["mint"])
    for i,((px,py),name,status) in enumerate(zip(pts,["Home NAS","Cloud · HK","Work PC","Laptop"],["12 ms","35 ms","78 ms","离线"])):
        c=t["mint"] if i<3 else t["muted"]
        ellipse(px,py,14,mix(t["surface"],c,.16)); ellipse(px,py,5,c)
        center(px,py+22,name,11,t["title"],True)
        center(px,py+39,status,11,c)
    rect((cx-42,cy-30,cx+42,cy+27),t["low"],13,t["edge"])
    center(cx,cy-14,"●",13,t["blue"])
    center(cx,cy+9,"本机",13,t["title"],True)
    text(x+28,yy+425,"直连实线 · 中继虚线 · 路径未知为点线",11,t["muted"])
    nav(x,y,t,2)

for row_y in range(H):
    color=mix("#0D1420","#162332",row_y/H)
    d.line([(0,coord(row_y)),(W*S,coord(row_y))],fill=color,width=S)
text(58,23,"MESHSHINE  /  DESIGN PREVIEW",14,"#83B7FF",True)
text(1262,23,"界面设计示意 · 虚构数据",14,"#B2C0D3",False,"ra")
xs=[58,469,880]
overview(xs[0],61,dark)
devices(xs[1],61,light)
topology(xs[2],61,dark)
for xx,title,sub in zip(xs,["01  仪表盘","02  设备管理","03  网络拓扑"],["连接与流量，一眼看清","节点状态与延迟，集中控制","网络路径，直观呈现"]):
    text(xx+2,840,title,18,"#F3F7FC",True)
    text(xx+2,866,sub,13,"#B2C0D3")
im.save(ROOT/"docs/showcase.png", optimize=True)
