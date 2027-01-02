using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using System.Reflection;
using System.Globalization;

namespace MeshShine.WindowsClient {
    internal sealed class MainWindow : Window {
        readonly ICoreClient core;
        readonly Workspace model;
        readonly CancellationTokenSource lifetime=new CancellationTokenSource();
        readonly System.Collections.Generic.List<CancellationTokenSource> retired=new System.Collections.Generic.List<CancellationTokenSource>();
        readonly Stopwatch time=Stopwatch.StartNew();
        readonly DispatcherTimer timer;
        readonly Func<bool> consentOverride;
        readonly Func<bool,bool> connectionConsentOverride;
        readonly Func<bool,string,bool> exitConsentOverride;
        readonly Func<bool> loginConsentOverride;
        readonly Func<Uri,Task<bool>> loginOpenOverride;
        readonly DesktopHost desktop;
        readonly ILocalEntrySource entrySource;LocalEntryStatus entryStatus;bool entryChecking;
        double lastObservedAt=-1;
        ShellView view;
        bool closed,busy,everConnected;
        double watchStarted;
        Task refreshing;
        CancellationTokenSource watching;
        public MainWindow(ICoreClient core,ILinkStore store,Func<bool> consentOverride=null,Func<bool,bool> connectionConsentOverride=null,Func<bool,string,bool> exitConsentOverride=null,Func<bool> loginConsentOverride=null,Func<Uri,Task<bool>> loginOpenOverride=null,DesktopHost desktop=null) {
            this.core=core;this.consentOverride=consentOverride;this.connectionConsentOverride=connectionConsentOverride;this.exitConsentOverride=exitConsentOverride;this.loginConsentOverride=loginConsentOverride;this.loginOpenOverride=loginOpenOverride;this.desktop=desktop;entrySource=core as ILocalEntrySource;entryStatus=new LocalEntryStatus(entrySource==null?LocalEntryKind.LegacyReference:LocalEntryKind.Checking);model=new Workspace(store);
            model.Accept(Snapshot.Empty(CoreState.Paused),0);
            Title="MeshShine · Windows";Width=1180;Height=810;MinWidth=970;MinHeight=610;
            WindowStartupLocation=WindowStartupLocation.CenterScreen;
            try {
                var img=new BitmapImage();img.BeginInit();img.CacheOption=BitmapCacheOption.OnLoad;
                using(var s=Assembly.GetExecutingAssembly().GetManifestResourceStream("MeshShine.logo.png")) {img.StreamSource=s;img.EndInit();}
                Icon=img;
            } catch(System.IO.IOException) {}
            ShowView(false,CultureInfo.CurrentUICulture.Name.StartsWith("zh",StringComparison.OrdinalIgnoreCase),"overview");
            timer=new DispatcherTimer(DispatcherPriority.Background){Interval=TimeSpan.FromSeconds(3)};
            timer.Tick+=(s,e)=>{Refresh();UpdateDesktop();};
            Loaded+=(s,e)=>{ApplyTitleBar();timer.Start();if(entrySource!=null)Dispatcher.BeginInvoke(new Action(InspectEntry),DispatcherPriority.Background);};
            StateChanged+=(s,e)=>{if(WindowState!=WindowState.Minimized)Refresh();};
            Closed+=(s,e)=>{closed=true;timer.Stop();lifetime.Cancel();if(watching!=null)watching.Cancel();};
            if(desktop!=null)desktop.Attach(this,()=>watching!=null,()=>busy,()=>view.Words.Chinese,
                ()=>TrayStatus.Fresh(watching!=null,WindowState==WindowState.Minimized,
                    lastObservedAt<0?-1:time.Elapsed.TotalSeconds-lastObservedAt,model.Current.State),
                ()=>StopObservation(Snapshot.Empty(CoreState.Paused)));
        }
        void UpdateDesktop(){if(desktop!=null)desktop.Update();}
        void ShowView(bool light,bool chinese,string page) {
            var actions=new ShellActions{
                Watch=ToggleObservation, RefreshEntry=entrySource==null?null:(Action)InspectEntry, Ping=Ping, Open=OpenLink, CopyLink=CopyLink, Remove=RemoveLink,
                Add=AddLink, CopyAddress=CopyAddress,
                ToggleConnection=core is IConnectionControl?(Action)ToggleConnection:null,
                ChooseExit=core is IExitControl?(Action<string,string,bool>)ChooseExit:null,
                ResumeLogin=core is IExistingLoginControl?(Action)ResumeLogin:null,
                Appearance=(a,b)=>{var destination=view.CurrentPage;ShowView(a,b,destination);ApplyTitleBar();}
            };
            view=new ShellView(model,actions,light,chinese,page);
            view.Observing=watching!=null;view.BusyAction=busy;view.Entry=entryStatus;view.EntryChecking=entryChecking;view.Update();if(watching==null&&model.Current.State==CoreState.Paused&&entrySource==null)view.Notify(view.Words.T("watchHint"));Background=new Palette(light).Background;Content=view;UpdateDesktop();
        }
        void ApplyTitleBar() {
            if(SystemParameters.HighContrast)return;
            try {var h=new WindowInteropHelper(this).Handle;if(h!=IntPtr.Zero){int v=view.Light?0:1;DwmSetWindowAttribute(h,20,ref v,sizeof(int));}}catch(DllNotFoundException){}catch(EntryPointNotFoundException){}
        }
        [DllImport("dwmapi.dll")]static extern int DwmSetWindowAttribute(IntPtr hwnd,int attr,ref int value,int size);
        async void InspectEntry(){
            if(closed||entrySource==null||entryChecking||watching!=null)return;
            entryChecking=true;entryStatus=new LocalEntryStatus(LocalEntryKind.Checking);view.Entry=entryStatus;view.EntryChecking=true;view.Update();
            LocalEntryStatus result=null;
            try{result=await entrySource.InspectLocal(lifetime.Token);}
            catch(OperationCanceledException){return;}
            catch(Exception ex){if(!(ex is InvalidOperationException||ex is System.IO.IOException||ex is Win32Exception||ex is UnauthorizedAccessException||ex is System.Security.SecurityException))throw;}
            finally{entryChecking=false;}
            if(closed||watching!=null)return;
            entryStatus=result??new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);view.Entry=entryStatus;view.EntryChecking=false;view.Notify("");view.Update();
        }
        void ToggleObservation(){
            if(closed)return;
            if(watching!=null){StopObservation(Snapshot.Empty(CoreState.Paused));return;}
            if(entrySource!=null&&(entryChecking||!entryStatus.CanObserve))return;
            if(busy||refreshing!=null&&!refreshing.IsCompleted){view.Notify(view.Words.T("watchClosing"));return;}
            CleanupRetired();
            // MeshShine now owns one explicit foreground session. The official
            // service may select/release the user profile on first/last request;
            // never establish that session automatically at startup.
            bool agreed=consentOverride!=null?consentOverride():
                MessageBox.Show(this,view.Words.T(entryStatus.Mode==LocalServiceMode.Owned?"entry.ownedWatchConsent":"watchConsent"),view.Words.T("watchTitle"),MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
            if(!agreed||closed)return;
            watching=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
            if(entrySource!=null&&!entrySource.BindObservation(entryStatus,watching.Token)){watching.Dispose();watching=null;entryStatus=new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);view.Entry=entryStatus;view.Update();return;}
            everConnected=false;lastObservedAt=-1;watchStarted=time.Elapsed.TotalSeconds;
            view.Observing=true;view.Notify(view.Words.T("fresh"));view.Update();UpdateDesktop();Refresh();
        }
        void CleanupRetired(){
            if(busy||refreshing!=null&&!refreshing.IsCompleted)return;
            foreach(var c in retired)c.Dispose();retired.Clear();
        }
        void StopObservation(Snapshot state){
            var old=watching;watching=null;lastObservedAt=-1;
            if(old!=null){old.Cancel();retired.Add(old);}
            model.Accept(state,time.Elapsed.TotalSeconds);
            if(closed)return;
            if(entrySource!=null&&state.State!=CoreState.Paused)entryStatus=LocalEntryStatus.AfterFailure(state.State);
            view.Entry=entryStatus;view.Observing=false;view.ResetSearch();view.Notify(state.State==CoreState.Paused?(entrySource==null?view.Words.T("watchHint"):""):view.Words.T("watchStopped"));
            view.Update();UpdateDesktop();
        }
        void Refresh(){
            if(closed||watching==null||busy||!IsVisible||WindowState==WindowState.Minimized||refreshing!=null&&!refreshing.IsCompleted)return;
            refreshing=ReadFresh();
        }
        async Task ReadFresh(){
            var session=watching;if(session==null)return;
            Snapshot snapshot;
            try {snapshot=await core.Read(session.Token);}
            catch(OperationCanceledException){return;}
            catch(Exception ex) {
                if(ex is InvalidOperationException || ex is System.IO.IOException || ex is Win32Exception || ex is UnauthorizedAccessException)
                    snapshot=Snapshot.Empty(CoreState.Unavailable);
                else throw;
            }
            if(closed||watching!=session||session.IsCancellationRequested)return;
            lastObservedAt=time.Elapsed.TotalSeconds;
            // A known profile may take a short time to become available once
            // the official foreground watch is established. The same watch
            // remains open, never retry a lost or unavailable session.
            if(!snapshot.Connected){
                if(snapshot.State==CoreState.Stopped||snapshot.State==CoreState.Starting||
                    snapshot.State==CoreState.NeedsLogin||snapshot.State==CoreState.NeedsMachineAuth||
                    (!everConnected&&time.Elapsed.TotalSeconds-watchStarted<20&&snapshot.State==CoreState.NoState)){
                    // Preserve the user-authorized watch across a legitimate stopped or
                    // login-required state. Drop all peer data; never synthesize connection.
                    if(model.Accept(snapshot,time.Elapsed.TotalSeconds))view.ResetSearch();
                    view.ClearNotice(view.Words.T("fresh"));view.Update();UpdateDesktop();return;
                }
                StopObservation(snapshot);return;
            }
            everConnected=true;
            bool identityChanged=model.Accept(snapshot,time.Elapsed.TotalSeconds);
            if(identityChanged) {view.Notify("");view.ResetSearch();}
            if(snapshot.HealthWarning)view.Notify(view.Words.T("health"));else view.ClearNotice(view.Words.T("health"));
            if(snapshot.Connected&&!model.StoreAvailable)view.Notify(view.Words.T("linkStore"));
            view.ClearNotice(view.Words.T("fresh"));view.Update();UpdateDesktop();
        }
        // Distinct from opening/closing the watch. A prepared capability only
        // produces an official WantRunning PATCH after additional explicit consent.
        sealed class ControlAttempt { public string Capability; public bool Committed; }
        void ShowUnknownControl(CancellationTokenSource session) {
            if(closed)return;
            string text=view.Words.T("controlUnknown");
            if(watching!=session||session.IsCancellationRequested)text=view.Words.T("watchStopped")+" "+text;
            view.Notify(text);
        }
        async void ToggleConnection(){
            var control=core as IConnectionControl;
            if(control==null||closed||busy||watching==null)return;
            bool connect=model.Current.State==CoreState.Stopped;
            if(!connect&&!model.Current.Connected)return;
            var session=watching;
            // Bind the click to the account and observed identity it came from.
            // Do not prepare a newly switched account merely because it is also Running.
            string clickedScope=model.Current.Scope, clickedEpoch=model.Current.Epoch;
            busy=true;view.BusyAction=true;view.Update();
            var attempt=new ControlAttempt();
            Exception unexpected=null;
            try { await PerformConnection(control,session,connect,clickedScope,clickedEpoch,attempt); }
            catch(OperationCanceledException) {
                if(attempt.Committed)ShowUnknownControl(session);
            }catch(Exception ex) {
                if(ex is InvalidOperationException||ex is System.IO.IOException||ex is Win32Exception||
                    ex is UnauthorizedAccessException||ex is System.Security.SecurityException){
                    if(attempt.Committed)ShowUnknownControl(session);
                    else if(!closed)view.Notify(view.Words.T("controlUnavailable"));
                }else unexpected=ex;
            }
            // C# 5 cannot await in finally. Keep the UI busy while invalidating
            // any unconfirmed capability, so no later Prepare can race this cleanup.
            try {
                if(attempt.Capability!=null&&!attempt.Committed&&watching==session&&!session.IsCancellationRequested)
                    await control.CancelConnection(session.Token);
            }catch(OperationCanceledException){}catch(System.IO.IOException){}
            catch(InvalidOperationException){}
            finally { EndAction(); }
            if(unexpected!=null)throw unexpected;
        }

        async Task PerformConnection(IConnectionControl control,CancellationTokenSource session,bool connect,string clickedScope,string clickedEpoch,ControlAttempt attempt){
            if(refreshing!=null&&!refreshing.IsCompleted)await refreshing;
            if(closed||watching!=session)return;
            await ReadFresh();
            if(closed||watching!=session)return;
            if(connect?model.Current.State!=CoreState.Stopped:
                !model.Current.Connected||model.Current.Scope!=clickedScope||model.Current.Epoch!=clickedEpoch){
                view.Notify(view.Words.T("controlTargetChanged"));return;
            }
            attempt.Capability=await control.PrepareConnection(connect,session.Token);
            if(closed||watching!=session||session.IsCancellationRequested)return;
            if(attempt.Capability==null){view.Notify(view.Words.T("controlUnavailable"));return;}
            bool approved=connectionConsentOverride!=null?connectionConsentOverride(connect):
                MessageBox.Show(this,view.Words.T(connect?"connectConsent":"disconnectConsent"),
                    view.Words.T(connect?"connect":"disconnect"),MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
            if(!approved||closed||watching!=session||session.IsCancellationRequested)return;
            attempt.Committed=true;
            var outcome=await control.CommitConnection(attempt.Capability,session.Token);
            if(closed)return;
            if(watching!=session){ShowUnknownControl(session);return;}
            await ReadFresh();
            if(closed)return;
            if(watching!=session||session.IsCancellationRequested){
                // An acknowledgement followed by a lost watch is not a proven result.
                // Preserve the session failure guidance instead of replacing it with success.
                if(outcome!=ControlOutcome.Denied)ShowUnknownControl(session);
                return;
            }
            if(outcome!=ControlOutcome.Denied&&!connect&&model.Current.Connected&&
                (model.Current.Scope!=clickedScope||model.Current.Epoch!=clickedEpoch)){
                ShowUnknownControl(session);return;
            }
            view.Notify(view.Words.T(outcome==ControlOutcome.Accepted?"controlAccepted":
                outcome==ControlOutcome.Denied?"controlUnavailable":"controlUnknown"));
        }
        string ExitSelectionStamp() {
            var selected=model.Current.Peers.Where(p=>p.Exit).ToList();
            if(selected.Count>1)return null;
            return selected.Count==0?"":Hashing.Of(selected[0].Id,selected[0].Epoch,selected[0].ExitToken);
        }
        static bool ValidExitPeer(Peer p,bool clear) {
            return p!=null&&!p.IsSelf&&StandaloneCore.ValidControlToken(p.ExitToken)&&
                (clear?p.Exit:!p.Exit&&p.ExitOption&&p.Online==true);
        }
        void ShowUnknownExit(CancellationTokenSource session) {
            if(closed)return;
            string text=view.Words.T("exitUnknown");
            if(watching!=session||session.IsCancellationRequested)text=view.Words.T("watchStopped")+" "+text;
            view.Notify(text);
        }
        async void ChooseExit(string scope,string id,bool clear){
            var control=core as IExitControl;
            if(control==null||closed||busy||watching==null||!model.Current.Connected||model.Current.Scope!=scope)return;
            var chosen=PeerFor(scope,id);var oldExit=ExitSelectionStamp();
            if(!model.Current.ExitVisible||!ValidExitPeer(chosen,clear)||oldExit==null)return;
            var session=watching;string clickedEpoch=model.Current.Epoch,peerEpoch=chosen.Epoch,peerToken=chosen.ExitToken;
            busy=true;view.BusyAction=true;view.Update();
            var attempt=new ControlAttempt();Exception unexpected=null;
            try{await PerformExit(control,session,scope,id,clear,clickedEpoch,peerEpoch,peerToken,oldExit,attempt);}
            catch(OperationCanceledException){if(attempt.Committed)ShowUnknownExit(session);}
            catch(Exception ex){
                if(ex is InvalidOperationException||ex is System.IO.IOException||ex is Win32Exception||
                    ex is UnauthorizedAccessException||ex is System.Security.SecurityException){
                    if(attempt.Committed)ShowUnknownExit(session);else if(!closed)view.Notify(view.Words.T("exitUnavailable"));
                }else unexpected=ex;
            }
            try{
                if(attempt.Capability!=null&&!attempt.Committed&&watching==session&&!session.IsCancellationRequested)
                    await control.CancelExit(session.Token);
            }catch(OperationCanceledException){}catch(System.IO.IOException){}catch(InvalidOperationException){}
            finally{EndAction();}
            if(unexpected!=null)throw unexpected;
        }
        async Task PerformExit(IExitControl control,CancellationTokenSource session,string scope,string id,bool clear,
            string epoch,string peerEpoch,string peerToken,string oldExit,ControlAttempt attempt){
            if(refreshing!=null&&!refreshing.IsCompleted)await refreshing;
            if(closed||watching!=session)return;
            await ReadFresh();
            if(closed||watching!=session)return;
            var peer=PeerFor(scope,id);
            if(!model.Current.ExitVisible||model.Current.Epoch!=epoch||!ValidExitPeer(peer,clear)||peer.Epoch!=peerEpoch||
                peer.ExitToken!=peerToken||ExitSelectionStamp()!=oldExit){
                view.Notify(view.Words.T("controlTargetChanged"));return;
            }
            attempt.Capability=await control.PrepareExit(clear,peerToken,session.Token);
            if(closed||watching!=session||session.IsCancellationRequested)return;
            if(attempt.Capability==null){view.Notify(view.Words.T("exitUnavailable"));return;}
            string label=StatusParser.Clean(peer.Name,100);
            if(String.IsNullOrWhiteSpace(label))label=peer.Address??view.Words.T("unknown");
            bool approved=exitConsentOverride!=null?exitConsentOverride(clear,label):
                MessageBox.Show(this,String.Format(view.Words.T(clear?"exitClearConsent":"exitSelectConsent"),label+(peer.Address==null?"":" ("+peer.Address+")")),
                    view.Words.T(clear?"exitClear":"exitSelect"),MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
            if(!approved||closed||watching!=session||session.IsCancellationRequested)return;
            attempt.Committed=true;
            var outcome=await control.CommitExit(attempt.Capability,session.Token);
            if(closed)return;
            if(watching!=session){if(outcome!=ControlOutcome.Denied)ShowUnknownExit(session);return;}
            await ReadFresh();if(closed)return;
            if(watching!=session||session.IsCancellationRequested){if(outcome!=ControlOutcome.Denied)ShowUnknownExit(session);return;}
            var selected=model.Current.Peers.Where(p=>p.Exit).ToList();
            bool exact=model.Current.Connected&&model.Current.ExitVisible&&model.Current.Scope==scope&&model.Current.Epoch==epoch&&
                (clear?selected.Count==0:selected.Count==1&&selected[0].Id==id&&selected[0].Epoch==peerEpoch&&selected[0].ExitToken==peerToken);
            if(outcome==ControlOutcome.Unknown||outcome==ControlOutcome.Accepted&&!exact){ShowUnknownExit(session);return;}
            view.Notify(view.Words.T(outcome==ControlOutcome.Accepted?"exitAccepted":"exitUnavailable"));
        }
        async void ResumeLogin(){
            var control=core as IExistingLoginControl;
            if(control==null||closed||busy||watching==null||model.Current.State!=CoreState.NeedsLogin||
                !StandaloneCore.ValidControlToken(model.Current.LoginStamp))return;
            var session=watching;string clicked=model.Current.LoginStamp;
            busy=true;view.BusyAction=true;view.Update();
            var attempt=new ControlAttempt();Exception unexpected=null;
            try{await PerformExistingLogin(control,session,clicked,attempt);}
            catch(OperationCanceledException){}
            catch(Exception ex){
                if(ex is InvalidOperationException||ex is System.IO.IOException||ex is Win32Exception||
                    ex is UnauthorizedAccessException||ex is System.Security.SecurityException){
                    if(!closed&&watching==session)view.Notify(view.Words.T("resumeLoginFailed"));
                }else unexpected=ex;
            }
            try{
                if(attempt.Capability!=null&&!attempt.Committed&&watching==session&&!session.IsCancellationRequested)
                    await control.CancelExistingLogin(session.Token);
            }catch(OperationCanceledException){}catch(System.IO.IOException){}catch(InvalidOperationException){}
            finally{EndAction();}
            if(unexpected!=null)throw unexpected;
        }
        async Task PerformExistingLogin(IExistingLoginControl control,CancellationTokenSource session,string clicked,ControlAttempt attempt){
            if(refreshing!=null&&!refreshing.IsCompleted)await refreshing;
            if(closed||watching!=session)return;
            await ReadFresh();if(closed||watching!=session)return;
            if(model.Current.State!=CoreState.NeedsLogin||model.Current.LoginStamp!=clicked){
                view.Notify(view.Words.T("controlTargetChanged"));return;
            }
            attempt.Capability=await control.PrepareExistingLogin(clicked,session.Token);
            if(closed||watching!=session||session.IsCancellationRequested)return;
            if(attempt.Capability==null){view.Notify(view.Words.T("resumeLoginFailed"));return;}
            // The notice is reserved one time, even if consent is refused.
            model.Current.LoginStamp=null;view.Update();
            bool approved=loginConsentOverride!=null?loginConsentOverride():MessageBox.Show(this,view.Words.T("resumeLoginConsent"),
                view.Words.T("resumeLogin"),MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
            if(!approved||closed||watching!=session||session.IsCancellationRequested)return;
            attempt.Committed=true;
            var handoff=await control.CommitExistingLogin(attempt.Capability,session.Token);
            if(closed||watching!=session||session.IsCancellationRequested)return;
            if(handoff==null||AuthHandoff.Parse(handoff.Uri.AbsoluteUri)==null){
                view.Notify(view.Words.T("resumeLoginFailed"));return;
            }
            // No shell command, no auth token clipboard/storage/logging or
            // default browser launch before an explicitly confirmed capability.
            // Windows and the browser may manage their own subsequent redirection/history.
            bool opened=loginOpenOverride!=null?await loginOpenOverride(handoff.Uri):await BrowserLinks.Open(handoff.Uri);
            handoff=null;
            if(closed||watching!=session||session.IsCancellationRequested)return;
            await ReadFresh();if(closed||watching!=session)return;
            view.Notify(view.Words.T(opened?"resumeLoginOpened":"resumeLoginFailed"));
        }
        // Every foreground action also revalidates the current profile.
        async Task<bool> BeginAction(string scope) {
            if(closed||watching==null||busy||!model.Current.Connected||model.Current.Scope!=scope)return false;
            var session=watching;busy=true;view.BusyAction=true;view.Update();
            try {
                if(refreshing!=null&&!refreshing.IsCompleted)await refreshing;
                if(closed||watching!=session){EndAction();return false;}
                await ReadFresh();
                if(closed||watching!=session||model.Current.Scope!=scope||!model.Current.Connected){EndAction();return false;}
                return true;
            }catch{EndAction();throw;}
        }
        void EndAction(){busy=false;if(!closed){view.BusyAction=false;view.BusyPeer=null;view.Update();CleanupRetired();}}
        Peer PeerFor(string scope,string id){return model.Current.Connected&&model.Current.Scope==scope?model.Current.Peers.FirstOrDefault(p=>p.Id==id):null;}
        async void Ping(string scope,string id){
            if(!await BeginAction(scope))return;
            try {
                var p=PeerFor(scope,id);if(p==null||p.IsSelf||p.Online!=true||p.Address==null)return;
                var session=watching;if(session==null)return;
                string epoch=model.Current.Epoch,peerEpoch=p.Epoch,address=p.Address;view.BusyPeer=id;view.Update();
                double? result=await core.Ping(address,session.Token);
                if(closed||watching!=session)return;await ReadFresh();
                var still=PeerFor(scope,id);
                if(watching==session&&still!=null&&still.Online==true&&still.Epoch==peerEpoch&&still.Address==address&&model.Current.Epoch==epoch)
                    model.RecordLatency(id,result,time.Elapsed.TotalSeconds);
            }finally{EndAction();}
        }
        async void OpenLink(string scope,string id){
            if(!await BeginAction(scope))return;
            try {
                var link=model.VisibleLink(scope,id);
                if(link==null){view.Notify(view.Words.T("linkUnavailable"));return;}
                var u=LinkRules.Parse(link.Url); if(u==null)return;
                if(!await BrowserLinks.Open(u)&&!closed)view.Notify(view.Words.T("browserFailed"));
            }finally{EndAction();}
        }
        async void CopyLink(string scope,string id){
            if(!await BeginAction(scope))return;
            try{var link=model.VisibleLink(scope,id);if(link!=null)Copy(link.Url);else view.Notify(view.Words.T("linkUnavailable"));}finally{EndAction();}
        }
        async void CopyAddress(string scope,string id){
            if(!await BeginAction(scope))return;
            try{var p=PeerFor(scope,id);if(p!=null&&p.Address!=null)Copy(p.Address);}finally{EndAction();}
        }
        void Copy(string text){
            try{Clipboard.SetText(text);view.Notify(view.Words.T("copied"));}catch(ExternalException){view.Notify(view.Words.T("copyFailed"));}
        }
        async void RemoveLink(string scope,string id){
            if(!await BeginAction(scope))return;
            try{if(model.VisibleLink(scope,id)==null||!model.Remove(scope,id))view.Notify(view.Words.T("linkUnavailable"));}finally{EndAction();}
        }
        async void AddLink(string scope,string id){
            var peer=PeerFor(scope,id);if(peer==null||busy||closed||watching==null||!model.StoreAvailable)return;
            var dialog=new LinkEditorWindow(view.Light,view.Words,peer.Name){Owner=this};
            if(dialog.ShowDialog()!=true)return;
            if(!await BeginAction(scope)){if(!closed)view.Notify(view.Words.T("addFailed"));return;}
            try {if(!model.Add(scope,id,dialog.Label,dialog.Url))view.Notify(view.Words.T("addFailed"));}finally{EndAction();}
        }
    }

    internal sealed class LinkEditor : StackPanel {
        readonly Words w;
        readonly TextBox name,url;
        readonly TextBlock problem;
        public Action<bool> Done;
        public string Label {get{return StatusParser.Clean(name.Text,70);}}
        public string Url {get{return url.Text;}}
        public LinkEditor(bool light,Words words,string peer){
            w=words;var p=new Palette(light);Background=p.Background;Margin=new Thickness(24);
            var title=Text(w.T("add"),23,p.Fore);title.FontWeight=FontWeights.SemiBold;Children.Add(title);
            var target=Text(peer,13,p.Secondary);target.Margin=new Thickness(0,3,0,20);Children.Add(target);
            Children.Add(Text(w.T("linkName"),12,p.Secondary));name=Field(p,w.T("linkName"),70);Children.Add(name);
            Children.Add(Text(w.T("linkUrl"),12,p.Secondary));url=Field(p,w.T("linkUrl"),2048);Children.Add(url);
            Children.Add(Text(w.T("linkExample"),12,p.Secondary));problem=Text("",12,p.Accent);problem.MinHeight=23;problem.Margin=new Thickness(0,8,0,0);Children.Add(problem);
            var buttons=new StackPanel{Orientation=Orientation.Horizontal,HorizontalAlignment=HorizontalAlignment.Right,Margin=new Thickness(0,18,0,0)};
            var cancel=new Button{Content=w.T("cancel"),MinWidth=90,Padding=new Thickness(10,7,10,7),Background=p.Surface,Foreground=p.Fore,BorderBrush=p.Line,IsCancel=true};cancel.Click+=(s,e)=>{if(Done!=null)Done(false);};buttons.Children.Add(cancel);
            var save=new Button{Content=w.T("save"),MinWidth=90,Padding=new Thickness(10,7,10,7),Background=p.AccentFill,Foreground=p.OnAccent,BorderBrush=p.AccentFill,Margin=new Thickness(9,0,0,0),IsDefault=true};
            save.Click+=(s,e)=>{if(Label.Length==0||LinkRules.Parse(Url)==null){problem.Text=w.T("invalidLink");return;}if(Done!=null)Done(true);};buttons.Children.Add(save);Children.Add(buttons);
        }
        static TextBlock Text(string text,double size,Brush color){return new TextBlock{Text=text,FontFamily=new FontFamily("Segoe UI, Microsoft YaHei UI"),FontSize=size,Foreground=color,TextWrapping=TextWrapping.Wrap};}
        static TextBox Field(Palette p,string label,int max){var t=new TextBox{Background=p.Surface,Foreground=p.Fore,BorderBrush=p.Line,CaretBrush=p.Accent,MinHeight=37,Padding=new Thickness(9),FontSize=14,MaxLength=max,Margin=new Thickness(0,5,0,15)};AutomationProperties.SetName(t,label);return t;}
    }
    internal sealed class LinkEditorWindow : Window {
        readonly LinkEditor editor;
        public string Label{get{return editor.Label;}}public string Url{get{return editor.Url;}}
        public LinkEditorWindow(bool light,Words words,string peer){
            Title=words.T("add");Width=470;SizeToContent=SizeToContent.Height;ResizeMode=ResizeMode.NoResize;WindowStartupLocation=WindowStartupLocation.CenterOwner;
            Background=new Palette(light).Background;editor=new LinkEditor(light,words,peer);editor.Done=x=>DialogResult=x;Content=editor;
        }
    }
    internal static class Entry {
        [STAThread]
        static int Main(string[] args){
            // Passive only; neither bridge nor LocalAPI is launched.
            if(args.Length==1&&args[0]=="--check"){
                var p=ServicePreflight.Check();
                if(!p.Ready)return p.Error==CoreState.Incompatible?5:3;
                using(var bridge=BridgeBinary.Lock())return bridge==null?4:0;
            }
            if(args.Length!=0)return 2;
            bool created;
            using(var instance=new Mutex(true,@"Local\MeshShine.Windows",out created)){
                const string activateName=@"Local\MeshShine.Windows.Activate";
                if(!created){
                    try{using(var signal=EventWaitHandle.OpenExisting(activateName))signal.Set();}
                    catch(WaitHandleCannotBeOpenedException){}catch(UnauthorizedAccessException){}
                    return 0;
                }
                var app=new Application{ShutdownMode=ShutdownMode.OnMainWindowClose};
                var desktop=new DesktopHost(new PlacementStore());
                var window=new MainWindow(new StandaloneCore(),new PrivateLinkStore(),desktop:desktop);
                EventWaitHandle activation=null;RegisteredWaitHandle registration=null;
                try{
                    // A second launch can recover a hidden window even after Explorer restarts.
                    // This signal only raises the existing UI; it sends no LocalAPI request.
                    try{
                        activation=new EventWaitHandle(false,EventResetMode.AutoReset,activateName);
                        registration=ThreadPool.RegisterWaitForSingleObject(activation,(s,t)=>{
                            try {
                                if(!app.Dispatcher.HasShutdownStarted&&!app.Dispatcher.HasShutdownFinished)
                                    app.Dispatcher.BeginInvoke(new Action(desktop.ShowWindow));
                            }catch(InvalidOperationException){}
                        },null,Timeout.Infinite,false);
                    }catch(UnauthorizedAccessException){}catch(WaitHandleCannotBeOpenedException){}
                    app.Run(window);return 0;
                }finally{if(registration!=null)registration.Unregister(null);if(activation!=null)activation.Dispose();}
            }
        }
    }
}
