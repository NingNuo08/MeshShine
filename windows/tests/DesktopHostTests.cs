using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Threading;
using Draw=System.Drawing;
using Forms=System.Windows.Forms;

namespace MeshShine.WindowsClient {
    internal static class DesktopHostTests {
        sealed class MemoryPlacement:IPlacementStore{
            public DeskBounds Value;
            public int Writes;
            public DeskBounds Read(){return Value;}
            public void Write(DeskBounds b){Value=b;Writes++;}
        }
        sealed class SyntheticCore:ICoreClient{
            public int Reads,Pings,Cancelled;
            public Task<Snapshot> Read(CancellationToken token){
                Reads++;
                token.Register(()=>Cancelled++);
                return Task.FromResult(Fixture.Parse(Fixture.Data()));
            }
            public Task<double?> Ping(string target,CancellationToken token){Pings++;return Task.FromResult<double?>(null);}
        }
        [StructLayout(LayoutKind.Sequential)]struct PixelRect{public int Left,Top,Right,Bottom;}
        [DllImport("user32.dll")]static extern bool GetWindowRect(IntPtr h,out PixelRect r);
        static void Pump(int ms){
            var f=new DispatcherFrame();var t=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(ms)};
            t.Tick+=(s,e)=>{t.Stop();f.Continue=false;};t.Start();Dispatcher.PushFrame(f);
        }
        static T Descendant<T>(DependencyObject node,Func<T,bool> predicate) where T:DependencyObject{
            var match=node as T;if(match!=null&&predicate(match))return match;
            for(int i=0;i<VisualTreeHelper.GetChildrenCount(node);i++){
                var r=Descendant(VisualTreeHelper.GetChild(node,i),predicate);if(r!=null)return r;
            }return null;
        }
        static void Start(Window window){
            var shell=(ShellView)window.Content;window.UpdateLayout();
            var button=Descendant<Button>(shell,b=>String.Equals(System.Windows.Automation.AutomationProperties.GetName(b),shell.Words.T("watchStart"))||
                (b.Content as string)==shell.Words.T("watchStart"));
            if(button==null)throw new InvalidOperationException("missing real Watch button");
            button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
        }
        static bool Contains(Draw.Rectangle work,DeskBounds b){return b!=null&&work.Contains(new Draw.Rectangle(b.X,b.Y,b.Width,b.Height));}
        public static void Run(Action<string,bool> check){
            var main=new Draw.Rectangle(0,0,1920,1040);var other=new Draw.Rectangle(-1280,0,1280,984);
            var saved=new DeskBounds(-1200,50,1100,700,true);var decoded=DeskBounds.Decode(saved.Encode());
            check("placement versioned roundtrip",decoded!=null&&decoded.Encode()==saved.Encode());
            check("reject invalid/oversized placement",new[]{"","MSW1 0 0 0 800 0","MSW1 999999 0 800 800 0","MSW1 0 0 900 900 2","MSW1 NaN 0 900 900 0","MSW2 0 0 900 900 0",new string('x',101)}.All(x=>DeskBounds.Decode(x)==null));
            var fitted=saved.Fit(new[]{main,other},main);
            check("multi-monitor negative coordinates preserved",fitted.X==saved.X&&fitted.Y==saved.Y&&fitted.Maximized);
            fitted=saved.Fit(new[]{main},main);
            check("unplugged monitor returns on primary",Contains(main,fitted)&&fitted.Maximized);
            fitted=new DeskBounds(1,1,4000,2500,false).Fit(new[]{main},main);
            check("oversized window clamps to visible working area",Contains(main,fitted)&&fitted.Width==main.Width&&fitted.Height==main.Height);
            var d=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"placement-fixture-"+Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(d);
            var path=Path.Combine(d,"window-placement.v1");
            try{
                var store=new PlacementStore(d);check("missing fixture preferences do not invent bounds",store.Read()==null);
                store.Write(saved);check("bounded local preference roundtrip",store.Read().Encode()==saved.Encode());
                store.Write(fitted);check("atomic placement replacement",store.Read().Encode()==fitted.Encode());
                File.WriteAllText(path,new string('x',128));check("bounded read ignores malformed oversized preference",store.Read()==null);
            }finally{if(File.Exists(path))File.Delete(path);Directory.Delete(d);}
            check("stale or minimized state becomes unknown",TrayStatus.Fresh(true,true,0,CoreState.Running)==null&&TrayStatus.Fresh(true,false,8,CoreState.Running)==null);
            check("paused tooltip never claims VPN stopped",TrayStatus.Text(false,false,CoreState.Stopped).Contains("unknown"));
            var work=Forms.Screen.PrimaryScreen.WorkingArea;
            var memory=new MemoryPlacement{Value=new DeskBounds(work.Left+17,work.Top+17,Math.Min(1200,work.Width-34),Math.Min(780,work.Height-34),false)};
            var core=new SyntheticCore();bool allow=false;int confirm=0;
            var host=new DesktopHost(memory,false,reason=>{confirm++;return allow;});
            var window=new MainWindow(core,new MemoryLinks(),()=>true,desktop:host){ShowActivated=false,ShowInTaskbar=false,Opacity=0};
            bool closed=false;window.Closed+=(s,e)=>closed=true;
            try{
                window.Show();Pump(180);
                check("host fixture loads tray menu without any LocalAPI or synthetic core call",host.Tray!=null&&core.Reads==0&&core.Pings==0&&!host.Tray.StopItem.Enabled);
                PixelRect actual;var hwnd=new WindowInteropHelper(window).Handle;GetWindowRect(hwnd,out actual);
                var visible=Draw.Rectangle.Intersect(work,new Draw.Rectangle(actual.Left,actual.Top,actual.Right-actual.Left,actual.Bottom-actual.Top));
                check("native remembered placement restores near requested work area",Math.Abs(actual.Left-memory.Value.X)<=8&&Math.Abs(actual.Top-memory.Value.Y)<=8&&Math.Abs(actual.Right-actual.Left-memory.Value.Width)<=8&&Math.Abs(actual.Bottom-actual.Top-memory.Value.Height)<=8&&visible.Width>=200&&visible.Height>=150);
                window.WindowState=WindowState.Maximized;Pump(100);
                host.Tray.HideItem.PerformClick();Pump(100);
                check("non-watching hide preserves maximized restore bounds",!window.IsVisible&&memory.Value.Maximized&&core.Reads==0);
                host.Tray.ShowItem.PerformClick();Pump(100);
                check("restore keeps maximized presentation and no observation",window.IsVisible&&window.WindowState==WindowState.Maximized&&core.Reads==0);
                window.WindowState=WindowState.Normal;Pump(100);
                Start(window);check("existing explicit watch populates tray only from observed snapshot",core.Reads>0&&host.Tray.StopItem.Enabled&&host.Tray.Status.Text==TrayStatus.Text(((ShellView)window.Content).Words.Chinese,true,CoreState.Running));
                host.Tray.HideItem.PerformClick();Pump(50);
                check("refused tray hide keeps window and observation",confirm==1&&window.IsVisible&&core.Cancelled==0&&host.Tray.StopItem.Enabled);
                allow=true;host.Tray.HideItem.PerformClick();Pump(100);
                check("approved hide stops observation before hiding",!window.IsVisible&&core.Cancelled>0&&!host.Tray.StopItem.Enabled&&memory.Writes>0);
                int reads=core.Reads;host.Tray.ShowItem.PerformClick();Pump(100);
                check("native menu restore does not silently establish observation",window.IsVisible&&core.Reads==reads&&!host.Tray.StopItem.Enabled);
                Start(window);allow=false;host.Tray.StopItem.PerformClick();Pump(50);
                check("refused stop leaves observation active",host.Tray.StopItem.Enabled);
                allow=true;host.Tray.StopItem.PerformClick();Pump(50);
                check("explicit tray stop leaves app window open and status unknown",window.IsVisible&&!host.Tray.StopItem.Enabled&&host.Tray.Status.Text==TrayStatus.Text(((ShellView)window.Content).Words.Chinese,false,null));
                Start(window);allow=false;host.Tray.ExitItem.PerformClick();Pump(50);
                check("refused tray exit retains the existing window",!closed&&window.IsVisible&&host.Tray.StopItem.Enabled);
                allow=true;host.Tray.ExitItem.PerformClick();Pump(50);
                check("confirmed tray exit closes the real fixture window",closed&&host.Tray==null&&memory.Value.Valid);
                check("tray never sends synthetic ping or explicit connection commands",core.Pings==0);
            }finally{allow=true;if(!closed)window.Close();}
        }
    }
}
