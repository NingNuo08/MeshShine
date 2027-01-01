using System;
using System.Collections.Generic;
using System.IO;
using System.Globalization;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shell;
using System.Windows.Threading;

namespace MeshShine.WindowsClient {
    // Synthetic-only visual acceptance. Compile with VisualPrototypeEntry as the
    // test entry point; never opens the installed core, clipboard, or browser.
    internal static class VisualPrototypeEntry {
        static int passed;
        static void Check(string name,bool value){if(!value)throw new InvalidOperationException("FAIL "+name);Console.WriteLine("PASS "+name);passed++;}
        static List<Button> Buttons(DependencyObject root){
            var result=new List<Button>();var b=root as Button;if(b!=null)result.Add(b);
            for(int i=0;i<VisualTreeHelper.GetChildrenCount(root);i++)result.AddRange(Buttons(VisualTreeHelper.GetChild(root,i)));return result;
        }
        // RenderTargetBitmap lays out a detached tree; IsVisible can be false merely
        // because no presentation source hosts it. Check actual layout and ancestors.
        static bool Rendered(FrameworkElement value){
            if(value.ActualWidth<=0||value.ActualHeight<=0)return false;
            for(DependencyObject node=value;node!=null;node=VisualTreeHelper.GetParent(node)){
                var element=node as UIElement;if(element!=null&&element.Visibility!=Visibility.Visible)return false;
            }
            return true;
        }
        static Button Find(ShellView v,string name){
            return Buttons(v).FirstOrDefault(b=>AutomationProperties.GetName(b)==name&&Rendered(b));
        }
        static Button PeerCard(ShellView v,string name){
            return Buttons(v).FirstOrDefault(b=>AutomationProperties.GetName(b).StartsWith(name+" ",StringComparison.Ordinal)&&Rendered(b));
        }
        static bool FullLabel(Button b) {
            if(b==null||!(b.Content is string))return false;
            var ft=new FormattedText((string)b.Content,CultureInfo.CurrentUICulture,b.FlowDirection,new Typeface(b.FontFamily,b.FontStyle,b.FontWeight,b.FontStretch),b.FontSize,b.Foreground,1);
            double room=b.ActualWidth-b.Padding.Left-b.Padding.Right-b.BorderThickness.Left-b.BorderThickness.Right;
            return ft.WidthIncludingTrailingWhitespace<=room+1;
        }
        static bool FitsViewport(ShellView view,Button b,bool avoidCaption=false) {
            if(b==null||!Rendered(b))return false;
            Rect r=b.TransformToAncestor(view).TransformBounds(new Rect(0,0,b.ActualWidth,b.ActualHeight));
            return r.Left>=-0.5&&r.Top>=-0.5&&r.Right<=view.ActualWidth-(avoidCaption?view.CaptionReserve:0)+.5&&r.Bottom<=view.ActualHeight+.5;
        }
        static void Arrange(FrameworkElement view,int width,int height){
            view.Measure(new Size(width,height));view.Arrange(new Rect(0,0,width,height));view.UpdateLayout();
            // The responsive side/bottom pane and grid may invalidate during SizeChanged.
            view.UpdateLayout();
        }
        static void Capture(FrameworkElement view,string path,int width,int height,double dpi=96){
            Arrange(view,width,height);var bitmap=new RenderTargetBitmap((int)Math.Round(width*dpi/96),(int)Math.Round(height*dpi/96),dpi,dpi,PixelFormats.Pbgra32);
            bitmap.Render(view);var enc=new PngBitmapEncoder();enc.Frames.Add(BitmapFrame.Create(bitmap));
            using(var outFile=File.Create(path))enc.Save(outFile);
            Check("actual WPF fixture render "+Path.GetFileName(path),new FileInfo(path).Length>10000);
        }
        static void Pump(int ms){
            var frame=new DispatcherFrame();var timer=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(ms)};
            timer.Tick+=(s,e)=>{timer.Stop();frame.Continue=false;};timer.Start();Dispatcher.PushFrame(frame);
        }
        sealed class NoNetworkCore:ICoreClient {
            public int Reads,Pings;
            public Task<Snapshot> Read(CancellationToken token){Reads++;return Task.FromResult(Fixture.Parse(Fixture.Data()));}
            public Task<double?> Ping(string target,CancellationToken token){Pings++;return Task.FromResult<double?>(22);}
        }
        [StructLayout(LayoutKind.Sequential)]struct PixelRect{public int Left,Top,Right,Bottom;}
        [DllImport("dwmapi.dll")]static extern int DwmGetWindowAttribute(IntPtr h,int attr,out PixelRect rect,int size);
        [DllImport("user32.dll")]static extern bool GetWindowRect(IntPtr h,out PixelRect rect);
        [DllImport("user32.dll",EntryPoint="GetWindowLongPtrW")]static extern IntPtr GetWindowLongPtr(IntPtr h,int n);
        [DllImport("user32.dll")]static extern IntPtr SendMessageTimeout(IntPtr h,int msg,IntPtr wp,IntPtr lp,int flags,int timeout,out IntPtr result);
        static int Hit(IntPtr hwnd,int x,int y){
            IntPtr value;int packed=unchecked((int)(((uint)y&0xffff)<<16)|((int)x&0xffff));
            if(SendMessageTimeout(hwnd,0x84,IntPtr.Zero,new IntPtr(packed),2,1000,out value)==IntPtr.Zero)return -999;
            return value.ToInt32();
        }
        static void NativeHitTests(){
            var core=new NoNetworkCore();bool consent=false;
            var win=new MainWindow(core,new MemoryLinks(),()=>consent){ShowInTaskbar=false,ShowActivated=false,
                Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000};
            try{
                win.Show();Pump(180);var shell=(ShellView)win.Content;var hwnd=new WindowInteropHelper(win).Handle;
                Check("hidden real Window with zero core calls",hwnd!=IntPtr.Zero&&core.Reads==0&&core.Pings==0);
                long styles=GetWindowLongPtr(hwnd,-16).ToInt64();const long required=0x00080000L|0x00040000L|0x00020000L|0x00010000L;
                Check("OS system menu, resizing and caption buttons retained",(styles&required)==required&&win.WindowStyle==WindowStyle.SingleBorderWindow);
                var chrome=WindowChrome.GetWindowChrome(win);
                if(chrome==null){Check("safe native-frame fallback",!shell.CaptionBandVisible);return;}
                Check("Windows native caption button handling retained",chrome.UseAeroCaptionButtons&&chrome.GlassFrameThickness.Top>=shell.CaptionBandHeight);
                var rect=new PixelRect();Check("real native frame bounds",GetWindowRect(hwnd,out rect));
                Point cp=win.PointToScreen(new Point(240,shell.CaptionBandHeight/2));
                int title=Hit(hwnd,(int)cp.X,(int)cp.Y);
                Check("native caption hit-test (drag, double-click and menu region)",title==2);
                int midX=(rect.Left+rect.Right)/2,midY=(rect.Top+rect.Bottom)/2;
                int[] hits={Hit(hwnd,rect.Left+1,midY),Hit(hwnd,rect.Right-2,midY),
                    Hit(hwnd,midX,rect.Top+1),Hit(hwnd,midX,rect.Bottom-2),
                    Hit(hwnd,rect.Left+1,rect.Top+1),Hit(hwnd,rect.Right-2,rect.Top+1),
                    Hit(hwnd,rect.Left+1,rect.Bottom-2),Hit(hwnd,rect.Right-2,rect.Bottom-2)};
                Console.WriteLine("Eight native edge hits: "+String.Join(",",hits.Select(x=>x.ToString())));
                Check("all eight native resize zones",hits.SequenceEqual(new[]{10,11,12,15,13,14,16,17}));
                var caption=new PixelRect();
                if(DwmGetWindowAttribute(hwnd,5,out caption,Marshal.SizeOf(typeof(PixelRect)))==0&&caption.Right>caption.Left&&caption.Bottom>caption.Top){
                    int width=caption.Right-caption.Left, y=rect.Top+(caption.Top+caption.Bottom)/2;
                    int[] buttonHits={Hit(hwnd,rect.Left+caption.Left+width/6,y),
                        Hit(hwnd,rect.Left+caption.Left+width/2,y),Hit(hwnd,rect.Left+caption.Left+width*5/6,y)};
                    Console.WriteLine("DWM reported caption-button hit map: "+String.Join(",",buttonHits.Select(x=>x.ToString())));
                    Check("native caption buttons hit-test",buttonHits.SequenceEqual(new[]{8,9,20}));
                }else Console.WriteLine("SKIP live DWM button map (off-screen HWND did not expose bounds); retain native controls, manual Snap test required.");
                // Existing MainWindow/Watch contract, still using the injected fake core.
                var start=Find(shell,shell.Words.T("watchStart"));Check("visible foreground-watch action",start!=null);
                var startScreen=start.PointToScreen(new Point(start.ActualWidth/2,start.ActualHeight/2));
                Check("interactive watch button receives native client hit",Hit(hwnd,(int)startScreen.X,(int)startScreen.Y)==1);

                start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                Check("refused watch produces no core calls",core.Reads==0&&core.Pings==0);
                consent=true;start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(180);
                Check("explicit consent opens fake foreground session but not details",shell.Observing&&core.Reads>0&&!shell.DetailOpen);
                var peer=PeerCard(shell,"Home NAS");Check("actual window exposes clickable fixture card",peer!=null);
                peer.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                var esc=new KeyEventArgs(Keyboard.PrimaryDevice,PresentationSource.FromVisual(shell),Environment.TickCount,Key.Escape){RoutedEvent=Keyboard.PreviewKeyDownEvent};
                shell.RaiseEvent(esc);Pump(80);
                Check("routed Escape closes detail without network action",esc.Handled&&!shell.DetailOpen&&core.Pings==0);
                peer=PeerCard(shell,"Home NAS");peer.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                var measure=Find(shell,shell.Words.T("ping"));Check("real window exposes original explicit latency action",measure!=null&&measure.IsEnabled);
                measure.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(180);
                Check("real window dispatches only synthetic core and revalidates action",core.Pings==1&&core.Reads>=3);
                var pause=Find(shell,shell.Words.T("watchPause"));Check("foreground-session pause retained",pause!=null);
                pause.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                Check("session pause clears selected-pane visibility",!shell.Observing&&!shell.DetailOpen);
            }finally{win.Close();}
        }
        [STAThread]
        static int Main(string[] args){
            try{
                if(args.Length!=1)throw new ArgumentException("Fixture screenshot directory required");
                string dir=Path.GetFullPath(args[0]);Directory.CreateDirectory(dir);
                var app=new Application{ShutdownMode=ShutdownMode.OnExplicitShutdown};
                var m=Fixture.Demo();int ping=0,open=0;
                var actions=new ShellActions{Watch=()=>{},ToggleConnection=()=>{},Ping=(s,id)=>ping++,Open=(s,id)=>open++,CopyAddress=(s,id)=>{},
                    CopyLink=(s,id)=>{},Remove=(s,id)=>{},Add=(s,id)=>{},Appearance=(l,c)=>{}};
                var v=new ShellView(m,actions,false,true,"overview",false);
                Capture(v,Path.Combine(dir,"01-synthetic-wide-dark.png"),1180,810);
                Check("64 DIP navigation rail and initially full canvas",v.ColumnDefinitions[0].Width.Value==64&&!v.DetailOpen);
                Check("collapsed detail exposes no hidden action controls",!Buttons(v).Any(b=>AutomationProperties.GetName(b)==v.Words.T("ping")));
                Check("caption reserve contains no fake titlebar buttons",v.CaptionBandVisible&&v.CaptionReserve>=160);
                Check("responsive width boundaries",VisualGrid.DeviceColumns(399)==1&&VisualGrid.DeviceColumns(400)==2&&VisualGrid.DeviceColumns(620)==3&&VisualGrid.SideDetail(980)&&!VisualGrid.SideDetail(979));
                Check("system fallback contract",!NativeWindowFrame.CanExtend(true,true)&&!NativeWindowFrame.CanExtend(false,false)&&NativeWindowFrame.CanExtend(false,true));
                var card=PeerCard(v,"Home NAS");Check("visible card can open details",card!=null);
                card.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Capture(v,Path.Combine(dir,"02-synthetic-detail-side-dark.png"),1180,810);
                Check("explicit detail opened to side",v.DetailOpen&&v.DetailAtSide);
                var pingButton=Find(v,v.Words.T("ping"));Check("existing manual latency control visible",pingButton!=null&&pingButton.IsEnabled);
                pingButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Check("manual action reaches only its existing callback",ping==1);
                Capture(v,Path.Combine(dir,"03-synthetic-detail-single-dark.png"),970,650);
                Check("narrow details replace canvas without a second scroll pane",v.DetailReplacesPage);
                Check("narrow direct latency action within visible canvas",FitsViewport(v,Find(v,v.Words.T("ping"))));
                Check("narrow copy and service action visible",FitsViewport(v,Find(v,v.Words.T("copy")))&&Buttons(v).Any(x=>AutomationProperties.GetName(x).StartsWith(v.Words.T("open"),StringComparison.Ordinal)&&FitsViewport(v,x)));
                var close=Find(v,v.Words.T("closeDetail"));Check("close details is available",close!=null);close.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));v.UpdateLayout();
                Check("closing detail reclaims workspace",!v.DetailOpen);
                card=PeerCard(v,"Home NAS");card.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Arrange(v,1180,810);
                Check("reopening details remains opt-in",v.DetailOpen);
                m.Accept(Fixture.Parse(Fixture.Data(5,"lab-visual-other")),90);v.Update();Arrange(v,1180,810);
                Check("identity change closes prior details",!v.DetailOpen);
                m.Accept(Fixture.Parse(Fixture.Data(6)),93);v.Update();Arrange(v,1180,810);
                v.Navigate("devices",false);Capture(v,Path.Combine(dir,"04-synthetic-device-directory.png"),1180,810);
                Check("navigation and directory remain visible",PeerCard(v,"Home NAS")!=null);
                v.Navigate("services",false);Capture(v,Path.Combine(dir,"05-synthetic-service-links.png"),1180,810);
                Check("rendering did not open external links",open==0);
                v.Navigate("about",false);Capture(v,Path.Combine(dir,"06-synthetic-settings.png"),970,650);
                var light=new ShellView(Fixture.Demo(false),actions,true,false,"overview",false);
                Capture(light,Path.Combine(dir,"07-synthetic-light-english.png"),970,650);
                var disconnect=Find(light,light.Words.T("disconnect"));
                var closeSession=Find(light,light.Words.T("watchPause"));
                Check("English disconnect label completely visible and avoids caption",FullLabel(disconnect)&&FitsViewport(light,disconnect,true));
                Check("session close clearly differs, fits and discloses effect",FullLabel(closeSession)&&FitsViewport(light,closeSession,true)&&AutomationProperties.GetHelpText(closeSession).Contains("may disconnect"));

                var high=new ShellView(Fixture.Demo(false),actions,false,false,"overview",true);
                Capture(high,Path.Combine(dir,"08-system-palette-fixture.png"),1180,810);
                Check("system palette avoids custom titleband",!high.CaptionBandVisible&&high.CaptionBandHeight==0);
                var p=new Palette(false,true);Check("high contrast maps system colors",Object.Equals(p.Fore,SystemColors.WindowTextBrush)&&Object.Equals(p.Background,SystemColors.WindowBrush));
                var off=new Workspace(new MemoryLinks());off.Accept(Snapshot.Empty(CoreState.Paused),0);
                var paused=new ShellView(off,actions,false,true,"overview",false);
                Capture(paused,Path.Combine(dir,"09-synthetic-paused.png"),970,650);
                Capture(new ShellView(Fixture.Demo(),actions,false,false,"overview",false),Path.Combine(dir,"10-synthetic-144dpi.png"),1180,810,144);
                Check("missing state never exposes a detail pane",!paused.DetailOpen);
                NativeHitTests();Console.WriteLine("TOTAL PASS "+passed);app.Shutdown();return 0;
            }catch(Exception e){Console.Error.WriteLine(e);return 1;}
        }
    }
}
