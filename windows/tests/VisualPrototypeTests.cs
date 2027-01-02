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
        static T Element<T>(DependencyObject root) where T:DependencyObject {
            var typed=root as T;if(typed!=null)return typed;
            for(int i=0;i<VisualTreeHelper.GetChildrenCount(root);i++){var child=Element<T>(VisualTreeHelper.GetChild(root,i));if(child!=null)return child;}
            return null;
        }
        static Snapshot TopologyFixture(int sample=1,string scope="topo-lab",bool many=false){
            var data=Fixture.Data(sample,scope);var peers=(Dictionary<string,object>)data["Peer"];
            var phone=(Dictionary<string,object>)peers["fake-phone-key"];phone["CurAddr"]="";phone["PeerRelay"]="fixture";
            var unknown=(Dictionary<string,object>)peers["fake-new-key"];unknown["Online"]=true;
            // A stale direct path on an offline peer is not a drawable line.
            var laptop=(Dictionary<string,object>)peers["fake-laptop-key"];laptop["Active"]=true;laptop["CurAddr"]="192.0.2.9:41641";
            var value=Fixture.Parse(data);
            if(many)for(int j=0;j<6;j++)value.Peers.Add(new Peer{Id="synthetic-extra-"+j,Epoch="fixture-extra-"+j,Name="Lab device "+j,OS=j%2==0?"Android":"Linux",Online=j%3==0?(bool?)null:true,Path=j%2==0?"unknown":"direct",Rx=0,Tx=0});
            return value;
        }
        static void TopologyTests(string dir){
            var first=TopologyFixture(1);var second=TopologyFixture(2);
            var nas=second.Peers.Single(x=>x.Name=="Home NAS");var phone=second.Peers.Single(x=>x.Name=="Pixel 9");var cloud=second.Peers.Single(x=>x.Name=="Cloud HK");
            var unknown=second.Peers.Single(x=>x.Name=="New device");var offline=second.Peers.Single(x=>x.Name=="Travel Mac");
            Check("actual projected direct / peer relay / DERP only",TopologyEvidence.Link(nas)=="direct"&&TopologyEvidence.Link(phone)=="peer-relay"&&TopologyEvidence.Link(cloud)=="derp");
            Check("unknown-active and offline stale path draw no edge",TopologyEvidence.Link(unknown)==null&&TopologyEvidence.Link(offline)==null&&TopologyEvidence.Link(new Peer{Online=null,Path="direct"})==null);
            var rates=new TrafficModel();rates.Accept(first,1);rates.Accept(second,4);
            var active=TopologyEvidence.Activity(first,second,rates.Frames.Last());
            Check("comparable positive deltas drive only proven stable links",active.SetEquals(new[]{nas.Id,phone.Id,cloud.Id}));
            Check("no pulse with no sample, initial sample or unchanged counters",TopologyEvidence.Activity(first,second,null).Count==0&&TopologyEvidence.Activity(null,second,rates.Frames.Last()).Count==0&&TopologyEvidence.Activity(first,second,new Signal()).Count==0);
            var changed=TopologyFixture(3);changed.Peers.Single(x=>x.Id==phone.Id).Path="derp";
            Check("path change / scope change do not animate stale sample",!TopologyEvidence.Activity(second,changed,rates.Frames.Last()).Contains(phone.Id)&&TopologyEvidence.Activity(second,TopologyFixture(3,"other-lab"),rates.Frames.Last()).Count==0);
            int sideEffects=0;var actions=new ShellActions{Watch=()=>sideEffects++,ToggleConnection=()=>sideEffects++,Ping=(a,b)=>sideEffects++,Open=(a,b)=>sideEffects++,CopyAddress=(a,b)=>sideEffects++,CopyLink=(a,b)=>sideEffects++,Remove=(a,b)=>sideEffects++,Add=(a,b)=>sideEffects++,Appearance=(a,b)=>sideEffects++};
            var workspace=new Workspace(new MemoryLinks());workspace.Accept(first,1);workspace.Accept(second,4);
            var view=new ShellView(workspace,actions,false,true,"topology",false);
            Capture(view,Path.Combine(dir,"11-topology-wide-dark.png"),1180,810);
            var graph=Element<TopologyCanvas>(view);
            Check("real topology page shows only local-observed edges",graph!=null&&graph.EdgeCount==3&&graph.EdgeKinds.Contains("peer-relay")&&graph.PagePeerCount==5);
            Check("topology has no duplicate latency buttons",Find(view,view.Words.T("ping"))==null);
            var target=PeerCard(view,"Home NAS");Check("node tile is an actual focusable button",target!=null&&target.Focusable&&FitsViewport(view,target));
            target.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Capture(view,Path.Combine(dir,"12-topology-existing-detail.png"),1180,810);
            Check("node click opens existing details without any network action",view.DetailOpen&&view.DetailAtSide&&sideEffects==0);
            Capture(view,Path.Combine(dir,"13-topology-narrow-detail.png"),970,650);
            Check("970 DIP details preserve native single pane",view.DetailReplacesPage);
            Find(view,view.Words.T("closeDetail")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            Capture(view,Path.Combine(dir,"14-topology-narrow-dark.png"),970,650);
            Check("narrow graph restores node and has no extra action",!view.DetailOpen&&FitsViewport(view,PeerCard(view,"Pixel 9"))&&sideEffects==0);
            workspace.Accept(TopologyFixture(3,"topo-lab",true),7);view.Update();
            Capture(view,Path.Combine(dir,"15-topology-paged-eight.png"),1180,810);
            graph=Element<TopologyCanvas>(view);Check("large roster bounded to eight remote nodes per graph",graph.TotalPeers==11&&graph.PagePeerCount==8&&Find(view,view.Words.T("topology.next"))!=null);
            Find(view,view.Words.T("topology.next")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Arrange(view,1180,810);
            Check("pagination retains local and remaining three remote nodes",graph.PagePeerCount==3&&PeerCard(view,"Studio-PC")!=null);
            // Roster grows only beyond the visible page: count/pagination must still update.
            var exactlyEight=TopologyFixture(4,"second-topo",true);
            exactlyEight.Peers.RemoveAll(x=>x.Id.StartsWith("synthetic-extra-")&&x.Name.CompareTo("Lab device 2")>0);
            workspace.Accept(exactlyEight,10);view.Update();Arrange(view,1180,810);
            Check("eight remote nodes fit one page",graph.TotalPeers==8&&!graph.CanAdvance);
            var ninth=TopologyFixture(5,"second-topo",true);
            ninth.Peers.RemoveAll(x=>x.Id.StartsWith("synthetic-extra-")&&x.Name.CompareTo("Lab device 2")>0);
            ninth.Peers.Add(new Peer{Id="zz-extra",Epoch="zz",Name="ZZ fixture",OS="Linux",Online=true,Path="unknown"});
            workspace.Accept(ninth,13);view.Update();Arrange(view,1180,810);
            Check("off-page growth updates pagination with unchanged visible set",graph.TotalPeers==9&&graph.CanAdvance);

            workspace.Accept(Snapshot.Empty(CoreState.Paused),9);view.Update();Capture(view,Path.Combine(dir,"16-topology-paused.png"),970,650);
            Check("paused projection clears every prior edge and node",graph.EdgeCount==0&&graph.TotalPeers==0&&PeerCard(view,"Home NAS")==null);
            var light=new Workspace(new MemoryLinks());light.Accept(second,1);
            Capture(new ShellView(light,actions,true,false,"topology",false),Path.Combine(dir,"17-topology-light-en.png"),970,650,144);
            Check("all topology fixture interactions made no core/ping/external action",sideEffects==0);
            // Hosted, off-screen WPF window; real timer and rendered controls, no installed core.
            var observed=new Workspace(new MemoryLinks());observed.Accept(TopologyFixture(1),1);
            var hosted=new ShellView(observed,actions,false,false,"topology",false);
            var window=new Window{Content=hosted,Width=970,Height=650,ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000};
            try{
                window.Show();Pump(120);var live=Element<TopologyCanvas>(hosted);
                Check("opening graph does not animate historical samples",live!=null&&!live.PulseRunning);
                observed.Accept(TopologyFixture(2),4);hosted.Update();
                Check("actual animation follows new measured activity and system motion setting",live.PulseRunning==SystemParameters.ClientAreaAnimation);
                Pump(740);Check("activity pulse is finite and returns to idle",!live.PulseRunning);
                observed.Accept(TopologyFixture(2),7);hosted.Update();Check("measured zero does not restart pulse",!live.PulseRunning);
            } finally {window.Close();}

        }
        static bool HasText(DependencyObject node,string target){
            var text=node as TextBlock;if(text!=null&&Rendered(text)&&text.Text==target)return true;
            for(int i=0;i<VisualTreeHelper.GetChildrenCount(node);i++)if(HasText(VisualTreeHelper.GetChild(node,i),target))return true;
            return false;
        }
        sealed class EntryFixtureCore:ICoreClient,ILocalEntrySource {
            public int MetadataCalls,BindCalls,ReadCalls,Pings;public TaskCompletionSource<LocalEntryStatus> Pending;
            public Task<LocalEntryStatus> InspectLocal(CancellationToken token){MetadataCalls++;Pending=new TaskCompletionSource<LocalEntryStatus>();return Pending.Task;}
            public bool BindObservation(LocalEntryStatus expected,CancellationToken token){BindCalls++;return expected.CanObserve&&!token.IsCancellationRequested;}
            public Task<Snapshot> Read(CancellationToken token){ReadCalls++;return Task.FromResult(Fixture.Parse(Fixture.Data()));}
            public Task<double?> Ping(string addr,CancellationToken token){Pings++;return Task.FromResult<double?>(null);}
        }
        static string OwnedLine(string state,string v,bool can){return "{\"schema\":1,\"state\":\""+state+"\",\"version\":\""+v+"\",\"canObserve\":"+(can?"true":"false")+"}\n";}
        static void LocalEntryTests(string dir){
            Check("owned canonical running proof only enables observe",LocalEntryEvidence.ParseOwned(OwnedLine("running","1.106.7",true)).CanObserve);
            Check("owned stopped verified but not observable",LocalEntryEvidence.ParseOwned(OwnedLine("stopped","1.106.7",false)).Kind==LocalEntryKind.OwnedStopped&&!LocalEntryEvidence.ParseOwned(OwnedLine("stopped","1.106.7",false)).CanObserve);
            Check("owned held is not installed or observable",LocalEntryEvidence.ParseOwned(OwnedLine("held","",false)).Kind==LocalEntryKind.OwnedHeld&&!LocalEntryEvidence.ParseOwned(OwnedLine("held","",false)).CanObserve);
            Check("untrusted and ordinary metadata failures distinct",LocalEntryEvidence.ParseOwned(OwnedLine("untrusted","",false)).Kind==LocalEntryKind.Untrusted&&LocalEntryEvidence.ParseOwned(OwnedLine("unavailable","",false)).Kind==LocalEntryKind.MetadataUnavailable);
            foreach(string invalid in new[]{OwnedLine("running","1.106.6",true),OwnedLine("running","1.106.7",false),OwnedLine("held","1.106.7",false),OwnedLine("stopped","1.106.7",true),OwnedLine("held","",true),OwnedLine("running","1.106.7",true)+"\n",OwnedLine("running","1.106.7",true).Replace("\"schema\":1","\"schema\":1,\"schema\":1"),OwnedLine("running","1.106.7",true).Replace("\"schema\":1","\"schema\":\"1\""),OwnedLine("running","1.106.7",true).Replace("true","\"true\""),OwnedLine("running","1.106.7",true).Replace("\"state\"","\"unexpected\":1,\"state\"")})
                Check("strict preflight rejects malformed/inconsistent schema",!LocalEntryEvidence.ParseOwned(invalid).CanObserve&&LocalEntryEvidence.ParseOwned(invalid).Kind==LocalEntryKind.MetadataUnavailable);
            string official=@"C:\Program Files\Tailscale\tailscaled.exe",owned=@"C:\Program Files\MeshShine\Core\tailscaled.exe";
            Check("original official path and quoted path remain accepted",LocalEntryEvidence.ConfiguredMode(official,"LocalSystem",official,owned)==LocalServiceMode.Official&&LocalEntryEvidence.ConfiguredMode("\""+official+"\"","LocalSystem",official,owned)==LocalServiceMode.Official);
            Check("owned requires exact quoted configuration and LocalSystem",LocalEntryEvidence.ConfiguredMode("\""+owned+"\"","LocalSystem",official,owned)==LocalServiceMode.Owned&&LocalEntryEvidence.ConfiguredMode(owned,"LocalSystem",official,owned)==LocalServiceMode.Unknown&&LocalEntryEvidence.ConfiguredMode("\""+owned+"\" --other","LocalSystem",official,owned)==LocalServiceMode.Unknown&&LocalEntryEvidence.ConfiguredMode("\""+owned+"\"","OtherUser",official,owned)==LocalServiceMode.Unknown);
            Check("missing service proven only by affirmative absence",LocalEntryEvidence.MissingOrUnknown(ServicePresence.Missing,false)==LocalEntryKind.NoService&&LocalEntryEvidence.MissingOrUnknown(ServicePresence.Missing,true)==LocalEntryKind.Conflict&&LocalEntryEvidence.MissingOrUnknown(ServicePresence.Unknown,false)==LocalEntryKind.MetadataUnavailable&&LocalEntryEvidence.MissingOrUnknown(ServicePresence.Present,false)==LocalEntryKind.MetadataUnavailable);
            var info=LocalEntryEvidence.OwnedPreflightInfo();Check("owned preflight process fixed metadata-only argument",info.FileName==BridgeBinary.PathName&&info.Arguments=="--preflight-owned"&&!info.UseShellExecute&&info.CreateNoWindow&&info.RedirectStandardOutput);
            Check("fixed per-mode child arguments, unknown cannot launch",BridgeSession.StartInfo(LocalServiceMode.Official).Arguments=="--stdio-official"&&BridgeSession.StartInfo(LocalServiceMode.Owned).Arguments=="--stdio-owned"&&BridgeSession.StartInfo(LocalServiceMode.Unknown)==null);
            int launches=0;var launchedMode=LocalServiceMode.Unknown;var ready=new Preflight{Entry=new LocalEntryStatus(LocalEntryKind.OfficialRunning,"1.106.7"),Version="1.106.7"};
            var isolated=new StandaloneCore(()=>ready,(mode,t)=>{launchedMode=mode;launches++;return null;});
            using(var watch=new CancellationTokenSource()){
                Check("inspect local is not a bridge watch",isolated.InspectLocal(watch.Token).GetAwaiter().GetResult().Mode==LocalServiceMode.Official&&launches==0);
                Check("explicit reviewed entry binds mode",isolated.BindObservation(ready.Entry,watch.Token));
                ready=new Preflight{Entry=new LocalEntryStatus(LocalEntryKind.OwnedRunning,"1.106.7"),Version="1.106.7"};
                Check("same-version service mode swap before Open denied",isolated.Read(watch.Token).GetAwaiter().GetResult().State==CoreState.Untrusted&&launches==0);
            }
            using(var watch=new CancellationTokenSource()){
                Check("new actual reviewed entry can be bound",isolated.BindObservation(ready.Entry,watch.Token));
                Check("matching mode reaches existing launch boundary only",isolated.Read(watch.Token).GetAwaiter().GetResult().State==CoreState.Untrusted&&launches==1&&launchedMode==LocalServiceMode.Owned);
            }
            var none=new Workspace(new MemoryLinks());none.Accept(Snapshot.Empty(CoreState.Paused),0);int fakeActions=0;
            var actions=new ShellActions{Watch=()=>fakeActions++,RefreshEntry=()=>fakeActions++,Ping=(a,b)=>fakeActions++,Open=(a,b)=>fakeActions++,Appearance=(a,b)=>{}};
            foreach(var kind in new[]{LocalEntryKind.NoService,LocalEntryKind.OwnedHeld,LocalEntryKind.Conflict,LocalEntryKind.Untrusted,LocalEntryKind.MetadataUnavailable,LocalEntryKind.OfficialStopped,LocalEntryKind.OwnedStopped,LocalEntryKind.OfficialRunning}){
                var v=new ShellView(none,actions,false,true,"overview",false){Entry=new LocalEntryStatus(kind,kind==LocalEntryKind.OfficialRunning||kind==LocalEntryKind.OfficialStopped||kind==LocalEntryKind.OwnedStopped?"1.106.7":null)};v.Update();
                Capture(v,Path.Combine(dir,"entry-"+kind+".png"),970,650);
                Check("real local first-run surface "+kind,HasText(v,v.Words.T("entry.standaloneHeld"))&&HasText(v,v.Words.T("entry.state."+kind))&&Find(v,v.Words.T("entry.recheck"))!=null);
                Check("only verified existing running watch visible "+kind,(Find(v,v.Words.T("watchStart"))!=null)==(kind==LocalEntryKind.OfficialRunning));
                Check("no device metrics while local "+kind,!HasText(v,v.Words.T("onlineDevices")));
            }
            Check("rendering local states performs no action",fakeActions==0);
            var light=new ShellView(none,actions,true,false,"overview",false){Entry=new LocalEntryStatus(LocalEntryKind.MetadataUnavailable)};light.Update();Capture(light,Path.Combine(dir,"entry-metadata-light-144dpi.png"),970,650,144);
            var fake=new EntryFixtureCore();bool consent=false;var window=new MainWindow(fake,new MemoryLinks(),()=>consent){ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000};
            try{
                var shell=(ShellView)window.Content;Arrange(shell,970,650);
                Check("actual App constructor first paint local before metadata or network",fake.MetadataCalls==0&&fake.ReadCalls==0&&HasText(shell,shell.Words.T("entry.state.Checking")));
                window.Show();Pump(170);Check("actual startup invokes only one local metadata fake",fake.MetadataCalls==1&&fake.ReadCalls==0&&fake.BindCalls==0);
                fake.Pending.SetResult(new LocalEntryStatus(LocalEntryKind.NoService));Pump(100);Arrange(shell,970,650);
                Check("actual no-service state no watch or account action",Find(shell,shell.Words.T("watchStart"))==null&&HasText(shell,shell.Words.T("entry.standaloneHeld")));
                Find(shell,shell.Words.T("entry.recheck")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(50);
                Check("refresh only checks metadata",fake.MetadataCalls==2&&fake.ReadCalls==0&&fake.BindCalls==0);
                fake.Pending.SetResult(new LocalEntryStatus(LocalEntryKind.OfficialRunning,"1.106.7"));Pump(100);Arrange(shell,970,650);
                Check("actual existing official watch appears",Find(shell,shell.Words.T("watchStart"))!=null);
                Find(shell,shell.Words.T("watchStart")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(50);Check("refused consent no bind or read",fake.ReadCalls==0&&fake.BindCalls==0);
                consent=true;Find(shell,shell.Words.T("watchStart")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(160);Arrange(shell,970,650);
                Check("approved existing official entry restores real overview",fake.BindCalls==1&&fake.ReadCalls==1&&HasText(shell,shell.Words.T("onlineDevices"))&&fake.Pings==0);
                Find(shell,shell.Words.T("watchPause")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(80);Arrange(shell,970,650);
                Check("explicit close returns to local first page",!HasText(shell,shell.Words.T("onlineDevices"))&&HasText(shell,shell.Words.T("entry.standaloneHeld")));
            }finally{window.Close();}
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
                TopologyTests(dir);LocalEntryTests(dir);NativeHitTests();DesktopHostTests.Run(Check);Console.WriteLine("TOTAL PASS "+passed);app.Shutdown();return 0;
            }catch(Exception e){Console.Error.WriteLine(e);return 1;}
        }
    }
}
