using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Security.Cryptography;
using System.ServiceProcess;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using Microsoft.Win32;

namespace MeshShine.WindowsClient {
    internal sealed class Preflight {
        public string Version;
        public CoreState Error;
        public bool Ready { get { return Version != null; } }
    }
    internal static class ServicePreflight {
        public static string SupportedVersion(string candidate) {
            if(String.IsNullOrEmpty(candidate)||candidate.Length>100)return null;
            // Windows file-version metadata can include a fourth zero component.
            var m=System.Text.RegularExpressions.Regex.Match(candidate,
                @"^(1\.104\.6|1\.106\.7)(?:\.0)?(?:-[a-zA-Z0-9.\-]+)?$",
                System.Text.RegularExpressions.RegexOptions.CultureInvariant);
            return m.Success?m.Groups[1].Value:null;
        }
        internal static bool ConfiguredService(string raw,string account,string expected) {
            if(String.IsNullOrEmpty(raw)||String.IsNullOrEmpty(account))return false;
            return (String.Equals(raw,expected,StringComparison.OrdinalIgnoreCase)||
                String.Equals(raw,"\""+expected+"\"",StringComparison.OrdinalIgnoreCase))&&
                (String.Equals(account,"LocalSystem",StringComparison.OrdinalIgnoreCase)||
                String.Equals(account,@"NT AUTHORITY\SYSTEM",StringComparison.OrdinalIgnoreCase));
        }
        public static Preflight Check() {
            try {
                // Read only; never start, stop, reconfigure, elevate or query LocalAPI.
                string expected=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"Tailscale","tailscaled.exe");
                using(var service=new ServiceController("Tailscale")) {
                    if(service.Status!=ServiceControllerStatus.Running)return new Preflight{Error=CoreState.Unavailable};
                }
                using(var k=Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Services\Tailscale",false)) {
                    if(k==null||!ConfiguredService(k.GetValue("ImagePath") as string,k.GetValue("ObjectName") as string,expected))
                        return new Preflight{Error=CoreState.Untrusted};
                }
                if(!File.Exists(expected)||!SignedOfficialFile.NoReparse(expected))return new Preflight{Error=CoreState.Untrusted};
                using(var locked=new FileStream(expected,FileMode.Open,FileAccess.Read,FileShare.Read)) {
                    if(!SignedOfficialFile.Verify(expected))return new Preflight{Error=CoreState.Untrusted};
                    var f=FileVersionInfo.GetVersionInfo(expected);
                    string v=SupportedVersion(f.ProductVersion)??SupportedVersion(f.FileVersion);
                    return v==null?new Preflight{Error=CoreState.Incompatible}:new Preflight{Version=v};
                }
            }catch(Exception ex) {
                if(ex is IOException||ex is UnauthorizedAccessException||ex is InvalidOperationException||
                    ex is System.ComponentModel.Win32Exception||ex is System.Security.SecurityException||ex is CryptographicException)
                    return new Preflight{Error=CoreState.Unavailable};
                throw;
            }
        }
    }
    internal static class BridgeBinary {
        public static string PathName {get{return Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"MeshShine.Session.exe");}}
        public static bool Verify(Stream stream,string expected) {
            if(expected==null||expected.Length!=64||stream==null)return false;
            using(var sha=SHA256.Create()){
                var actual=String.Concat(sha.ComputeHash(stream).Select(x=>x.ToString("x2")));
                return String.Equals(actual,expected,StringComparison.OrdinalIgnoreCase);
            }
        }
        public static FileStream Lock() {
            FileStream locked=null;
            try {
                if(!File.Exists(PathName)||!SignedOfficialFile.NoReparse(PathName))return null;
                string sha;
                using(var stream=Assembly.GetExecutingAssembly().GetManifestResourceStream("MeshShine.session.sha256")){
                    if(stream==null)return null;
                    using(var reader=new StreamReader(stream,Encoding.ASCII))sha=reader.ReadToEnd().Trim();
                }
                locked=new FileStream(PathName,FileMode.Open,FileAccess.Read,FileShare.Read);
                if(!Verify(locked,sha)){locked.Dispose();return null;}
                return locked;
            }catch(Exception ex) {
                if(locked!=null)locked.Dispose();
                if(ex is IOException||ex is UnauthorizedAccessException||ex is System.Security.SecurityException||ex is CryptographicException)return null;
                throw;
            }
        }
    }
    internal sealed class BridgeSession : IDisposable {
        readonly Process child;
        readonly CancellationTokenSource lifetime;
        CancellationTokenRegistration cancel;
        readonly TaskCompletionSource<bool> stopped=new TaskCompletionSource<bool>();
        public Task<bool> Stopped {get{return stopped.Task;}}
        readonly FileStream locked;
        readonly Stream input,output;
        readonly Task<byte[]> stderr;
        readonly byte[] incoming=new byte[8192];
        int cursor,end,id,disposed;
        readonly JavaScriptSerializer json=new JavaScriptSerializer{MaxJsonLength=StatusParser.MaxStatus,RecursionLimit=40};
        internal static ProcessStartInfo StartInfo() {
            var info=new ProcessStartInfo {FileName=BridgeBinary.PathName,Arguments="--stdio",
                WorkingDirectory=AppDomain.CurrentDomain.BaseDirectory,UseShellExecute=false,CreateNoWindow=true,
                RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true};
            foreach(var k in info.EnvironmentVariables.Keys.Cast<string>().ToArray())
                if(k.StartsWith("TS_",StringComparison.OrdinalIgnoreCase)||k.StartsWith("TAILSCALE_",StringComparison.OrdinalIgnoreCase))
                    info.EnvironmentVariables.Remove(k);
            return info;
        }
        internal BridgeSession(ProcessStartInfo info,FileStream binary,CancellationToken token) {
            locked=binary;
            lifetime=CancellationTokenSource.CreateLinkedTokenSource(token);
            child=new Process{StartInfo=info};
            try {
                token.ThrowIfCancellationRequested();
                if(!child.Start())throw new IOException("Bridge start failed");
                input=child.StandardInput.BaseStream;output=child.StandardOutput.BaseStream;
                stderr=ProcessBoundary.Bounded(child.StandardError.BaseStream,64*1024,lifetime.Token);
                cancel=token.Register(()=>Dispose());
            }catch {
                Dispose();
                throw;
            }
        }
        public bool Alive {
            get {
                if(Volatile.Read(ref disposed)!=0||lifetime.IsCancellationRequested)return false;
                try{return !child.HasExited&&!stderr.IsFaulted;}catch(InvalidOperationException){return false;}
            }
        }
        async Task<string> Line() {
            using(var bytes=new MemoryStream()){
                while(Volatile.Read(ref disposed)==0&&!lifetime.IsCancellationRequested){
                    if(cursor==end){
                        end=await output.ReadAsync(incoming,0,incoming.Length,lifetime.Token).ConfigureAwait(false);cursor=0;
                        if(end==0)throw new IOException("Bridge EOF");
                    }
                    int stop=cursor;
                    while(stop<end&&incoming[stop]!=10)stop++;
                    if(bytes.Length+stop-cursor>StatusParser.MaxStatus)throw new IOException("Bridge output limit");
                    bytes.Write(incoming,cursor,stop-cursor);cursor=stop;
                    if(cursor<end){cursor++;return new UTF8Encoding(false,true).GetString(bytes.ToArray());}
                }
                throw new IOException("Bridge lost");
            }
        }
        // Private commands only, serialized by StandaloneCore; no endpoint, argument or header injection.
        public async Task<IDictionary<string,object>> Request(string op,string argument,int timeout) {
            if(!Alive)return null;
            var args=new Dictionary<string,object>{{"id",++id},{"op",op}};
            if(op=="open")args["version"]=argument;
            if(op=="ping")args["address"]=argument;
            if(op=="commit-control"||op=="commit-exit"||op=="commit-login")args["token"]=argument;
            if(op=="prepare-exit-select"||op=="prepare-exit-clear")args["peerToken"]=argument;
            if(op=="prepare-login")args["entryStamp"]=argument;
            try {
                var b=Encoding.UTF8.GetBytes(json.Serialize(args)+"\n");
                using(var deadline=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token)){
                    deadline.CancelAfter(timeout);
                    var exchange=Exchange(b);
                    var stop=Task.Delay(Timeout.Infinite,deadline.Token);
                    if(await Task.WhenAny(exchange,stop).ConfigureAwait(false)!=exchange){
                        Observe(exchange);
                        Dispose();return null;
                    }
                    var reply=await exchange.ConfigureAwait(false);
                    var result=json.DeserializeObject(reply) as IDictionary<string,object>;
                    object value,ok;
                    if(result==null||!result.TryGetValue("id",out value)||!(value is int)||(int)value!=id||
                        !result.TryGetValue("ok",out ok)||!(ok is bool)){
                        Dispose();return null;
                    }
                    return result;
                }
            }catch(Exception ex) {
                if(ex is IOException||ex is OperationCanceledException||ex is InvalidOperationException||ex is ArgumentException||ex is ObjectDisposedException){
                    Dispose();return null;
                }
                throw;
            }
        }
        static void Observe(Task t){t.ContinueWith(x=>{var ignored=x.Exception;},TaskContinuationOptions.OnlyOnFaulted);}
        async Task<string> Exchange(byte[] b) {
            await input.WriteAsync(b,0,b.Length,lifetime.Token).ConfigureAwait(false);
            await input.FlushAsync(lifetime.Token).ConfigureAwait(false);
            return await Line().ConfigureAwait(false);
        }
        public void Dispose() {
            if(Interlocked.Exchange(ref disposed,1)!=0)return;
            // Use stdin EOF for a normal session close. Never kill the official service or GUI.
            lifetime.Cancel();
            try {if(input!=null)input.Close();}catch(IOException){}
            // Do not block the UI/cancellation callback. Keep the hash-checked
            // binary locked until our particular child has actually exited.
            Task.Run(()=>{
                bool ended=false;
                try{if(!child.HasExited&&!child.WaitForExit(1500)){child.Kill();child.WaitForExit(1500);}ended=child.HasExited;}
                catch(InvalidOperationException){ended=true;}catch(System.ComponentModel.Win32Exception){}
                finally{
                    if(stderr!=null)stderr.ContinueWith(t=>{var ignored=t.Exception;},TaskContinuationOptions.OnlyOnFaulted);
                    child.Dispose();
                    if(locked!=null)locked.Dispose();
                    cancel.Dispose();
                    lifetime.Dispose();
                    stopped.TrySetResult(ended);
                }
            });
        }
    }
    internal sealed class StandaloneCore : ICoreClient, IConnectionControl, IExitControl, IExistingLoginControl {
        readonly SemaphoreSlim gate=new SemaphoreSlim(1,1);
        readonly Func<Preflight> preflight;
        readonly Func<CancellationToken,BridgeSession> launch;
        BridgeSession session;
        Task<bool> previous=Task.FromResult(true);
        CancellationToken consent;
        string sessionVersion;
        bool attempted;
        CoreState failure=CoreState.Unavailable;
        public StandaloneCore():this(ServicePreflight.Check,Start){}
        internal StandaloneCore(Func<Preflight> check,Func<CancellationToken,BridgeSession> launch){preflight=check;this.launch=launch;}
        static BridgeSession Start(CancellationToken token) {
            var file=BridgeBinary.Lock();
            if(file==null)return null;
            try{return new BridgeSession(BridgeSession.StartInfo(),file,token);}
            catch{file.Dispose();throw;}
        }
        static bool OK(IDictionary<string,object> r) {return r!=null&&r.ContainsKey("ok")&&Object.Equals(r["ok"],true);}
        static CoreState MapFailure(IDictionary<string,object> r) {
            object code;
            switch(r!=null&&r.TryGetValue("code",out code)?code as string:null){
                case "policy":return CoreState.PolicyRestricted;
                case "other-user":return CoreState.OtherUser;
                case "incompatible":return CoreState.Incompatible;
                case "lost":return CoreState.WaitingForOfficial;
                default:return CoreState.Unavailable;
            }
        }
        void Close(CoreState reason){failure=reason;sessionVersion=null;if(session!=null){previous=session.Stopped;session.Dispose();session=null;}}
        async Task<bool> Open(CancellationToken token) {
            if(token.IsCancellationRequested)return false;
            if(!attempted||consent!=token){
                Close(CoreState.Unavailable);consent=token;attempted=false;
            }
            if(attempted){if(session!=null&&!session.Alive)Close(CoreState.WaitingForOfficial);return session!=null&&session.Alive;}
            attempted=true;
            if(!await previous.ConfigureAwait(false)){failure=CoreState.Unavailable;return false;}
            if(token.IsCancellationRequested)return false;
            var ready=await Task.Run(preflight,token).ConfigureAwait(false);
            if(!ready.Ready){failure=ready.Error;return false;}
            token.ThrowIfCancellationRequested();
            session=await Task.Run(()=>launch(token),token).ConfigureAwait(false);
            if(session==null){failure=CoreState.Untrusted;return false;}
            var r=await session.Request("open",ready.Version,8000).ConfigureAwait(false);
            if(!OK(r)){Close(MapFailure(r));return false;}
            sessionVersion=ready.Version;
            return true;
        }
        public async Task<Snapshot> Read(CancellationToken token) {
            await gate.WaitAsync(token).ConfigureAwait(false);
            try {
                if(!await Open(token).ConfigureAwait(false))return Snapshot.Empty(failure);
                var r=await session.Request("status",null,6500).ConfigureAwait(false);
                if(!OK(r)||!r.ContainsKey("status")){Close(MapFailure(r));return Snapshot.Empty(failure);}
                var data=new JavaScriptSerializer{MaxJsonLength=StatusParser.MaxStatus,RecursionLimit=40}.Serialize(r["status"]);
                return StatusParser.Parse(data);
            }catch(Exception ex){
                if(ex is IOException||ex is UnauthorizedAccessException||ex is InvalidOperationException||ex is ArgumentException||ex is System.ComponentModel.Win32Exception){
                    Close(CoreState.Unavailable);return Snapshot.Empty(failure);
                }
                throw;
            }finally{gate.Release();}
        }
        internal static bool ValidControlToken(string s) {
            return s!=null&&s.Length==64&&s.All(c=>(c>='0'&&c<='9')||(c>='a'&&c<='f'));
        }
        async Task<bool> VerifyExistingService(CancellationToken token) {
            // Control is never the first request; another foreground session must
            // be explicitly opened first. Recheck the signed official executable
            // and current service configuration independently of the bridge IPC.
            if(token!=consent||session==null||!session.Alive||token.IsCancellationRequested)return false;
            var live=await Task.Run(preflight,token).ConfigureAwait(false);
            return live.Ready&&live.Version==sessionVersion&&session!=null&&session.Alive&&!token.IsCancellationRequested;
        }
        public async Task<string> PrepareConnection(bool connect,CancellationToken token) {
            await gate.WaitAsync(token).ConfigureAwait(false);
            try {
                if(!await VerifyExistingService(token).ConfigureAwait(false))return null;
                var result=await session.Request(connect?"prepare-connect":"prepare-disconnect",null,13000).ConfigureAwait(false);
                object value;
                if(!OK(result)||!result.TryGetValue("controlToken",out value)||!ValidControlToken(value as string))return null;
                return (string)value;
            }finally{gate.Release();}
        }
        public async Task<ControlOutcome> CommitConnection(string confirmedToken,CancellationToken token) {
            if(!ValidControlToken(confirmedToken))return ControlOutcome.Denied;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try {
                if(!await VerifyExistingService(token).ConfigureAwait(false))return ControlOutcome.Denied;
                var result=await session.Request("commit-control",confirmedToken,16000).ConfigureAwait(false);
                if(OK(result))return ControlOutcome.Accepted;
                object code;
                return result!=null&&result.TryGetValue("code",out code)&&Object.Equals(code,"control-denied")?
                    ControlOutcome.Denied:ControlOutcome.Unknown;
            }finally{gate.Release();}
        }
        public async Task CancelConnection(CancellationToken token) {
            await gate.WaitAsync(token).ConfigureAwait(false);
            try {
                if(token==consent&&session!=null&&session.Alive&&!token.IsCancellationRequested)
                    await session.Request("cancel-control",null,1800).ConfigureAwait(false);
            }finally{gate.Release();}
        }
        public async Task<string> PrepareExit(bool clear,string peerToken,CancellationToken token) {
            if(!ValidControlToken(peerToken))return null;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try{
                if(!await VerifyExistingService(token).ConfigureAwait(false))return null;
                var r=await session.Request(clear?"prepare-exit-clear":"prepare-exit-select",peerToken,13000).ConfigureAwait(false);
                object value;
                return OK(r)&&r.TryGetValue("controlToken",out value)&&ValidControlToken(value as string)?(string)value:null;
            }finally{gate.Release();}
        }
        public async Task<ControlOutcome> CommitExit(string confirmedToken,CancellationToken token){
            if(!ValidControlToken(confirmedToken))return ControlOutcome.Denied;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try{
                if(!await VerifyExistingService(token).ConfigureAwait(false))return ControlOutcome.Denied;
                var r=await session.Request("commit-exit",confirmedToken,20000).ConfigureAwait(false);
                if(OK(r))return ControlOutcome.Accepted;
                object code;
                return r!=null&&r.TryGetValue("code",out code)&&Object.Equals(code,"control-denied")?ControlOutcome.Denied:ControlOutcome.Unknown;
            }finally{gate.Release();}
        }
        public Task CancelExit(CancellationToken token){return CancelConnection(token);}
        public async Task<string> PrepareExistingLogin(string stamp,CancellationToken token){
            if(!ValidControlToken(stamp))return null;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try{
                if(!await VerifyExistingService(token).ConfigureAwait(false))return null;
                var r=await session.Request("prepare-login",stamp,13000).ConfigureAwait(false);object value;
                return OK(r)&&r.TryGetValue("controlToken",out value)&&ValidControlToken(value as string)?(string)value:null;
            }finally{gate.Release();}
        }
        public async Task<AuthHandoff> CommitExistingLogin(string capability,CancellationToken token){
            if(!ValidControlToken(capability))return null;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try{
                if(!await VerifyExistingService(token).ConfigureAwait(false))return null;
                var r=await session.Request("commit-login",capability,13000).ConfigureAwait(false);object value;
                if(!OK(r)||token.IsCancellationRequested||session==null||!session.Alive||
                    !r.TryGetValue("authURL",out value))return null;
                return AuthHandoff.Parse(value as string);
            }finally{gate.Release();}
        }
        public Task CancelExistingLogin(CancellationToken token){return CancelConnection(token);}
        public async Task<double?> Ping(string address,CancellationToken token) {
            var a=StatusParser.TailAddress(address);if(a==null)return null;
            await gate.WaitAsync(token).ConfigureAwait(false);
            try {
                // A probe may never open or re-open any session.
                if(token!=consent||session==null||!session.Alive)return null;
                var r=await session.Request("ping",a,4500).ConfigureAwait(false);
                if(!OK(r)){if(r==null||MapFailure(r)!=CoreState.Unavailable)Close(MapFailure(r));return null;}
                object value;if(!r.TryGetValue("latency",out value)||!(value is int||value is long||value is double||value is decimal))return null;
                var v=Convert.ToDouble(value,System.Globalization.CultureInfo.InvariantCulture);
                return !Double.IsNaN(v)&&!Double.IsInfinity(v)&&v>=0&&v<=3500?(double?)v:null;
            }finally{gate.Release();}
        }
    }
}
