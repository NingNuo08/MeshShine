using System;
using System.ComponentModel;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Threading;
using Forms=System.Windows.Forms;
using Draw=System.Drawing;

namespace MeshShine.WindowsClient {
    internal enum DesktopEnd { Hide, Stop, Exit }
    internal static class TrayStatus {
        public static string Text(bool chinese,bool observing,CoreState? state){
            if(!observing)return chinese?"MeshShine：观察已暂停，网络未知":"MeshShine: observation off, network unknown";
            if(!state.HasValue)return chinese?"MeshShine：观察中，状态待确认":"MeshShine: observing, state unconfirmed";
            switch(state.Value){
                case CoreState.Running:return chinese?"MeshShine：已观察到连接":"MeshShine: observed connected";
                case CoreState.Stopped:return chinese?"MeshShine：已观察到停止":"MeshShine: observed stopped";
                case CoreState.Starting:return chinese?"MeshShine：已观察到启动中":"MeshShine: observed starting";
                case CoreState.NeedsLogin:
                case CoreState.NeedsMachineAuth:return chinese?"MeshShine：已观察到需要登录/授权":"MeshShine: observed sign-in/approval required";
                default:return chinese?"MeshShine：观察中，状态待确认":"MeshShine: observing, state unconfirmed";
            }
        }
        public static CoreState? Fresh(bool observing,bool minimized,double age,CoreState state){
            return observing&&!minimized&&age>=0&&age<=7? (CoreState?)state:null;
        }
    }
    // Native notification-area surface uses the executable's already-reviewed multi-size icon.
    // Fixture mode builds the same menu/buttons, but does not publish to the user's actual tray.
    internal sealed class TraySurface:IDisposable{
        readonly Forms.NotifyIcon notice;
        readonly Forms.ContextMenuStrip menu;
        readonly Draw.Icon glyph;
        public readonly Forms.ToolStripMenuItem Status=new Forms.ToolStripMenuItem{Enabled=false};
        public readonly Forms.ToolStripMenuItem ShowItem=new Forms.ToolStripMenuItem();
        public readonly Forms.ToolStripMenuItem HideItem=new Forms.ToolStripMenuItem();
        public readonly Forms.ToolStripMenuItem StopItem=new Forms.ToolStripMenuItem();
        public readonly Forms.ToolStripMenuItem ExitItem=new Forms.ToolStripMenuItem();
        readonly Forms.ToolStripMenuItem explanation=new Forms.ToolStripMenuItem{Enabled=false};
        public TraySurface(bool publish,Action show,Action hide,Action stop,Action exit){
            try{
                glyph=Draw.Icon.ExtractAssociatedIcon(Assembly.GetExecutingAssembly().Location);
                if(glyph==null)throw new InvalidOperationException("No executable icon");
                menu=new Forms.ContextMenuStrip();
                menu.Items.AddRange(new Forms.ToolStripItem[]{Status,new Forms.ToolStripSeparator(),ShowItem,HideItem,StopItem,new Forms.ToolStripSeparator(),ExitItem,explanation});
                ShowItem.Click+=(s,e)=>show();HideItem.Click+=(s,e)=>hide();StopItem.Click+=(s,e)=>stop();ExitItem.Click+=(s,e)=>exit();
                notice=new Forms.NotifyIcon{Icon=glyph,ContextMenuStrip=menu,Text="MeshShine",Visible=false};
                notice.DoubleClick+=(s,e)=>show();notice.Visible=publish;
            }catch{
                if(notice!=null)notice.Dispose();if(menu!=null)menu.Dispose();if(glyph!=null)glyph.Dispose();throw;
            }
        }
        public void Update(bool chinese,bool observing,bool visible,bool actionBusy,CoreState? state){
            string value=TrayStatus.Text(chinese,observing,state);
            // .NET Framework NotifyIcon requires at most 63 characters.
            if(value.Length<=63&&notice.Text!=value)notice.Text=value;
            Status.Text=value;
            ShowItem.Text=chinese?"打开 MeshShine":"Open MeshShine";
            HideItem.Text=chinese?"隐藏到托盘（结束观察）":"Hide to tray (ends observation)";
            StopItem.Text=chinese?"结束观察会话":"End observation";
            ExitItem.Text=chinese?"退出 MeshShine":"Exit MeshShine";
            explanation.Text=chinese?"关闭窗口会退出 MeshShine。":"Closing the window exits MeshShine.";
            HideItem.Enabled=visible&&!actionBusy;StopItem.Enabled=observing&&!actionBusy;
        }
        public void Dispose(){notice.Visible=false;notice.Dispose();menu.Dispose();glyph.Dispose();}
    }
    internal sealed class DesktopHost {
        readonly IPlacementStore placement;
        readonly bool publishTray;
        readonly Func<DesktopEnd,bool> confirmOverride;
        Window owner;
        WindowMemory memory;
        TraySurface tray;
        Func<bool> observing,busy,chinese;
        Func<CoreState?> state;
        Action stop;
        bool closed,systemEnding;
        HwndSource native;
        Application app;
        public DesktopHost(IPlacementStore placement,bool publishTray=true,Func<DesktopEnd,bool> confirmOverride=null){
            this.placement=placement;this.publishTray=publishTray;this.confirmOverride=confirmOverride;
        }
        internal TraySurface Tray{get{return tray;}}
        public void Attach(Window window,Func<bool> watch,Func<bool> actionBusy,Func<bool> useChinese,Func<CoreState?> observed,Action end){
            owner=window;observing=watch;busy=actionBusy;chinese=useChinese;state=observed;stop=end;
            memory=new WindowMemory(window,placement);
            owner.SourceInitialized+=(s,e)=>{
                native=HwndSource.FromHwnd(new WindowInteropHelper(owner).Handle);
                if(native!=null)native.AddHook(SystemSession);
            };
            app=Application.Current;
            if(app!=null)app.SessionEnding+=OnSessionEnding;
            owner.Loaded+=(s,e)=>{
                if(tray!=null){Update();return;}
                try{tray=new TraySurface(publishTray,ShowWindow,HideWindow,EndFromMenu,ExitWindow);Update();}
                catch(Exception ex){if(!(ex is InvalidOperationException||ex is Win32Exception||ex is ArgumentException||
                    ex is System.IO.IOException||ex is System.Security.SecurityException||ex is ExternalException))throw;}
            };
            owner.Closing+=OnClosing;
            owner.Closed+=(s,e)=>Dispose();
            owner.StateChanged+=(s,e)=>Update();
            owner.IsVisibleChanged+=(s,e)=>Update();
        }
        void OnSessionEnding(object sender,SessionEndingCancelEventArgs e){systemEnding=true;}
        IntPtr SystemSession(IntPtr hwnd,int msg,IntPtr wp,IntPtr lp,ref bool handled){
            if(msg==0x0011)systemEnding=true; // WM_QUERYENDSESSION: do not delay Windows shutdown.
            if(msg==0x0016&&wp==IntPtr.Zero)systemEnding=false; // shutdown cancelled
            return IntPtr.Zero;
        }
        void OnClosing(object sender,CancelEventArgs e){
            if(!systemEnding&&observing()&&!Confirm(DesktopEnd.Exit)){e.Cancel=true;return;}
            memory.Save();
        }
        bool Confirm(DesktopEnd reason){
            if(!observing())return true;
            if(confirmOverride!=null)return confirmOverride(reason);
            bool zh=chinese();
            string action=reason==DesktopEnd.Hide?(zh?"隐藏窗口":"Hide the window"):reason==DesktopEnd.Stop?(zh?"结束观察":"End observation"):(zh?"退出 MeshShine":"Exit MeshShine");
            string body=zh?"此操作只结束 MeshShine 观察，不发送 VPN 连接或断开命令。Windows 官方服务在最后一个观察会话退出时可能切换配置，影响已有连接。继续？":
                "This ends MeshShine's observation without sending a VPN connect or disconnect command. The official Windows service may change its active profile or connectivity when the last observation session closes. Continue?";
            if(busy())body+="\n"+(zh?"已有动作的结果可能尚未确认。":"An in-progress action may not yet have a confirmed outcome.");
            return MessageBox.Show(owner,body,action,MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
        }
        public void Update(){
            if(closed||tray==null)return;
            tray.Update(chinese(),observing(),owner.IsVisible,busy(),state());
        }
        public void ShowWindow(){
            if(closed)return;
            if(!owner.IsVisible){
                // WPF disallows showing a maximized non-activating window. Show it normally
                // and restore its previous state afterwards in this special case.
                bool deferMax=owner.WindowState==WindowState.Maximized&&!owner.ShowActivated;
                if(deferMax)owner.WindowState=WindowState.Normal;
                owner.Show();if(deferMax)owner.WindowState=WindowState.Maximized;
            }
            if(owner.WindowState==WindowState.Minimized)owner.WindowState=WindowState.Normal;
            // Bringing the window forward never starts observation.
            if(publishTray)owner.Activate();Update();
        }
        void HideWindow(){
            if(closed||tray==null||!owner.IsVisible||busy())return;
            if(!Confirm(DesktopEnd.Hide)||busy()||closed)return;
            if(observing())stop();
            memory.Save();owner.Hide();Update();
        }
        void EndFromMenu(){
            if(closed||!observing()||busy()||!Confirm(DesktopEnd.Stop)||busy()||closed||!observing())return;
            stop();Update();
        }
        void ExitWindow(){if(!closed)owner.Close();}
        void Dispose(){
            if(closed)return;closed=true;
            if(native!=null&&!native.IsDisposed)native.RemoveHook(SystemSession);
            if(app!=null)app.SessionEnding-=OnSessionEnding;
            if(tray!=null){tray.Dispose();tray=null;}
        }
    }
}
