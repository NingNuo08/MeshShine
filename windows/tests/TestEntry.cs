using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace MeshShine.WindowsClient {
    internal sealed class MemoryLinks : ILinkStore {
        readonly Dictionary<string,List<ServiceLink>> byScope=new Dictionary<string,List<ServiceLink>>();
        public List<ServiceLink> Load(string id) {return byScope.ContainsKey(id)?byScope[id].ToList():new List<ServiceLink>();}
        public void Save(string id,List<ServiceLink> links){byScope[id]=links.ToList();}
    }
    internal static class Fixture {
        // All names, addresses, keys, profiles, counters and measurements are
        // synthetic. This class is compiled only into the test executable.
        static Dictionary<string,object> Peer(string id,string name,string os,string address,bool online,string path,long? rx,long? tx) {
            var d=new Dictionary<string,object>{{"ID",id},{"HostName",name},{"OS",os},{"TailscaleIPs",new[]{address}},{"Online",online},{"Active",path!="unknown"},{"CurAddr",path=="direct"?"192.0.2.1:41641":""},{"Relay",path=="derp"?"lab":""},{"PeerRelay",path=="peer-relay"?"192.0.2.2:1234":""},{"RxBytes",rx},{"TxBytes",tx}};
            return d;
        }
        public static Dictionary<string,object> Data(int sample=0,string scope="lab-1",int user=123) {
            var self=Peer("local","Studio-PC","windows","100.64.0.1",true,"unknown",null,null);self["UserID"]=user;self["PublicKey"]="fake-self-key";
            var peers=new Dictionary<string,object>();
            peers["fake-nas-key"]=Peer("nas","Home NAS","linux","100.64.0.2",true,"direct",sample*123456L,sample*12543L);
            peers["fake-phone-key"]=Peer("phone","Pixel 9","android","100.64.0.3",true,"direct",sample*8192L,sample*1948L);
            peers["fake-cloud-key"]=Peer("cloud","Cloud HK","linux","100.64.0.4",true,"derp",sample*16543L,sample*100000L);
            peers["fake-laptop-key"]=Peer("laptop","Travel Mac","macos","100.64.0.5",false,"unknown",0L,0L);
            peers["fake-new-key"]=Peer("new","New device","other","fd7a:115c:a1e0::6",false,"unknown",null,null);
            var shared=Peer("sharee","do-not-show","windows","100.64.0.7",true,"direct",0L,0L);shared["ShareeNode"]=true;peers["shared"]=shared;
            ((Dictionary<string,object>)peers["fake-cloud-key"])["ExitNode"]=true;
            return new Dictionary<string,object>{{"BackendState","Running"},{"Version","1.106.7-demo"},{"Self",self},{"CurrentTailnet",new Dictionary<string,object>{{"Name","synthetic-example"},{"StableID",scope},{"MagicDNSSuffix","synthetic.invalid"}}},{"Peer",peers},{"AuthURL","https://do-not-persist.invalid/private"},{"Health",new object[0]}};
        }
        public static Dictionary<string,object> ExitData(string selected="",string scope="lab-1",bool rotated=false){
            var d=Data(0,scope);d["ExitVisible"]=true;
            var peers=(Dictionary<string,object>)d["Peer"];
            var nas=(Dictionary<string,object>)peers["fake-nas-key"];peers.Remove("fake-nas-key");
            string nk=new string(rotated?'4':'2',64);nas["ExitToken"]=nk;nas["ExitOption"]=true;nas["ExitNode"]=selected=="nas";peers[nk]=nas;
            var cloud=(Dictionary<string,object>)peers["fake-cloud-key"];peers.Remove("fake-cloud-key");
            string ck=new string('3',64);cloud["ExitToken"]=ck;cloud["ExitOption"]=true;cloud["ExitNode"]=selected=="cloud";peers[ck]=cloud;
            return d;
        }
        public static Dictionary<string,object> LoginData(string stamp=null,string state="NeedsLogin"){
            var d=new Dictionary<string,object>{{"BackendState",state},{"Version","1.106.7-demo"}};
            if(stamp!=null)d["LoginStamp"]=stamp;return d;
        }
        public static Snapshot Parse(Dictionary<string,object> d){return StatusParser.Parse(new JavaScriptSerializer().Serialize(d));}
        public static Workspace Demo(bool chinese=true) {
            var m=new Workspace(new MemoryLinks());
            // Feed real counter deltas through the same parser and sampler as
            // production. Vary increments in a deterministic synthetic history.
            long nasRx=0,nasTx=0,phoneRx=0,phoneTx=0,cloudRx=0,cloudTx=0;
            for(int i=0;i<=20;i++){
                var d=Data(i);var peers=(Dictionary<string,object>)d["Peer"];
                nasRx+=(i%5==0||i%5==1)?487231:0;nasTx+=(i%5==0)?19023:0;
                phoneRx+=(i%4==1||i%4==2)?53201:0;phoneTx+=i%4==1?1282:0;
                cloudRx+=(i%3==0||i%3==1)?292817:0;cloudTx+=i%3==1?92116:0;
                var nas=(Dictionary<string,object>)peers["fake-nas-key"];nas["RxBytes"]=nasRx;nas["TxBytes"]=nasTx;
                var phone=(Dictionary<string,object>)peers["fake-phone-key"];phone["RxBytes"]=phoneRx;phone["TxBytes"]=phoneTx;
                var cloud=(Dictionary<string,object>)peers["fake-cloud-key"];cloud["RxBytes"]=cloudRx;cloud["TxBytes"]=cloudTx;
                m.Accept(Parse(d),i*3);
            }
            m.Selected=Hashing.Of("nas");m.RecordLatency(m.Selected,12.4,60);
            if(!m.Add(m.Current.Scope,m.Selected,chinese?"NAS 控制台":"NAS console","https://nas.example:5001/"))throw new Exception("fixture");
            if(!m.Add(m.Current.Scope,Hashing.Of("cloud"),chinese?"服务面板":"Service dashboard","https://cloud.example:8443/"))throw new Exception("fixture");
            return m;
        }
    }
    internal static class TestEntry {
        static int passed;
        static void Check(string name,bool b){if(!b)throw new Exception("FAIL "+name);Console.WriteLine("PASS "+name);passed++;}
        static bool Eq(double? a,double? b){return a.HasValue==b.HasValue&&(!a.HasValue||Math.Abs(a.Value-b.Value)<.0001);}
        [STAThread]
        static int Main(string[] args) {
            if(args.Length==1&&args[0].StartsWith("--child-",StringComparison.Ordinal))return Child(args[0].Substring(8));
            try{
                Parser();Traffic();Links();Processes();GateTests();BridgeTests();ExitBridgeTests();LoginBridgeTests();Render();
                Console.WriteLine("TOTAL PASS "+passed);return 0;
            }catch(Exception e){Console.Error.WriteLine(e.ToString());return 1;}
        }
        static void Parser(){
            var data=Fixture.Data();
            var s=Fixture.Parse(data);
            Check("status running strict",s.Connected&&s.Peers.Count==6&&s.Peers.Count(p=>p.Online==true)==4);
            Check("sharee filtered",!s.Peers.Any(p=>p.Name=="do-not-show"));
            Check("known android and macos mapping",s.Peers.Any(p=>p.OS=="Android")&&s.Peers.Any(p=>p.OS=="macOS")&&s.Peers.Any(p=>p.OS=="—"));
            Check("direct relay local and unknown",s.Peers.Any(p=>p.Path=="direct")&&s.Peers.Any(p=>p.Path=="derp")&&s.Peers.Any(p=>p.Path=="local")&&s.Peers.Any(p=>p.Path=="unknown"));
            Check("ipv6 tail address",s.Peers.Any(p=>p.Address=="fd7a:115c:a1e0::6"));
            Check("reject non-tail destination",StatusParser.TailAddress("8.8.8.8")==null&&StatusParser.TailAddress("192.168.0.1")==null&&StatusParser.TailAddress("-c")==null);
            Check("accept only documented backend state",StatusParser.Parse("{\"BackendState\":\"8\"}").State==CoreState.Incompatible&&StatusParser.Parse("{}").State==CoreState.Incompatible);
            Check("malformed json",StatusParser.Parse("{bad").State==CoreState.Incompatible&&StatusParser.Parse("").State==CoreState.Incompatible);
            Check("size bounded",StatusParser.Parse(new string('x',StatusParser.MaxStatus+1)).State==CoreState.Incompatible);
            foreach(var state in new[]{"NoState","NeedsLogin","NeedsMachineAuth","Stopped","Starting"}){
                data=Fixture.Data();data["BackendState"]=state;var stopped=Fixture.Parse(data);
                Check("no exposed peers for "+state,!stopped.Connected&&stopped.Peers.Count==0&&stopped.Scope==null);
            }
            data=Fixture.Data();data.Remove("CurrentTailnet");Check("unscoped running rejected",!Fixture.Parse(data).Connected);
            data=Fixture.Data();data["Peer"]=new object[0];Check("schema mismatch rejected",!Fixture.Parse(data).Connected);
            data=Fixture.Data();((Dictionary<string,object>)data["Peer"])["duplicate"]=((Dictionary<string,object>)data["Peer"])["fake-nas-key"];Check("duplicate IDs rejected",!Fixture.Parse(data).Connected);
            data=Fixture.Data();((Dictionary<string,object>)data["CurrentTailnet"]).Remove("StableID");
            Check("legacy scope valid",Fixture.Parse(data).Connected&&Fixture.Parse(data).Scope!=s.Scope);
            Check("account switch isolated",Fixture.Parse(Fixture.Data(0,"lab-1",999)).Scope!=s.Scope&&Fixture.Parse(Fixture.Data(0,"lab-2")).Scope!=s.Scope);
            Check("sanitizes bidi/control",StatusParser.Clean("a\u202Eb\u0000c",100)=="abc");
            data=Fixture.Data();var obj=(Dictionary<string,object>)((Dictionary<string,object>)data["Peer"])["fake-nas-key"];obj["Active"]=false;obj["CurAddr"]="192.0.2.1:80";obj["RxBytes"]=-1L;obj["TxBytes"]="100";
            var node=Fixture.Parse(data).Peers.First(p=>p.Id==Hashing.Of("nas"));
            Check("inactive path unknown and invalid counters absent",node.Path=="unknown"&&!node.Rx.HasValue&&!node.Tx.HasValue);
            data=Fixture.Data();obj=(Dictionary<string,object>)((Dictionary<string,object>)data["Peer"])["fake-nas-key"];obj["PeerRelay"]="192.0.2.2:1234";obj["Relay"]="lab";Check("conflicting path uses official CurAddr precedence",Fixture.Parse(data).Peers.First(p=>p.Id==Hashing.Of("nas")).Path=="direct");obj["CurAddr"]="";Check("peer relay precedes DERP when no direct",Fixture.Parse(data).Peers.First(p=>p.Id==Hashing.Of("nas")).Path=="peer-relay");
            data=Fixture.Data();obj=(Dictionary<string,object>)((Dictionary<string,object>)data["Peer"])["fake-nas-key"];obj["ShareeNode"]="true";Check("unexpected sharee flag withheld",Fixture.Parse(data).Peers.All(p=>p.Id!=Hashing.Of("nas")));
        }
        static void Traffic(){
            var t=new TrafficModel();var s=Fixture.Parse(Fixture.Data());t.Accept(s,0);
            Check("first sample is unknown",!t.Rx.HasValue&&!t.Tx.HasValue&&t.Frames[0].Values.Count==0);
            t.Accept(Fixture.Parse(Fixture.Data(1)),3);
            Check("actual counter deltas",Eq(t.Rx,(123456+8192+16543)/3.0)&&Eq(t.Tx,(12543+1948+100000)/3.0)&&t.Frames.Last().Values[Hashing.Of("nas")]>0);
            t.Accept(Fixture.Parse(Fixture.Data(1)),6);Check("true zero distinguished",Eq(t.Rx,0)&&Eq(t.Tx,0)&&t.Frames.Last().Values[Hashing.Of("nas")]==0);
            t.Accept(Fixture.Parse(Fixture.Data(0)),9);Check("reset counter ignored",!t.Frames.Last().Values.ContainsKey(Hashing.Of("nas")));
            t.Accept(Fixture.Parse(Fixture.Data(1)),100);Check("large gap unknown and history expired",!t.Rx.HasValue&&t.Frames.Count==1);
            t.Accept(Fixture.Parse(Fixture.Data(2,"lab-2")),103);Check("scope reset",!t.Rx.HasValue&&t.Frames.Count==1);
            t.Accept(Snapshot.Empty(CoreState.Stopped),105);Check("disconnection purges history",t.Frames.Count==0&&!t.Rx.HasValue);
            var d=Fixture.Data(1);var peers=(Dictionary<string,object>)d["Peer"];var pn=peers["fake-nas-key"];peers.Remove("fake-nas-key");peers["fake-new-nas-key"]=pn;
            t.Accept(s,110);t.Accept(Fixture.Parse(d),113);Check("peer key rotation counter not joined",!t.Frames.Last().Values.ContainsKey(Hashing.Of("nas")));
        }
        static void Links(){
            foreach(string url in new[]{"https://nas.example:5001/","http://100.64.0.2:8080/ui","HTTPS://nas.example/","http://[fd7a:115c:a1e0::2]:5000/"})Check("valid user link "+url,LinkRules.Parse(url)!=null);
            foreach(string url in new[]{"file:///c:/temp/a","javascript:alert(1)","ftp://example.com/","https://user:pass@example.com/","https://@example.com/","https://%40evil.example/","https://","https://example.com\\evil","https://example.com/?token=x","https://example.com/#token","https://example.com/\n"," https://example.com/","http://example.com:0/","https://example.com:70000/","https://example.com/\u202E"})
                Check("reject unsafe URL "+passed,LinkRules.Parse(url)==null);
            Check("IPv6 host display",LinkRules.Host(LinkRules.Parse("http://[fd7a:115c:a1e0::2]:5000/"))=="[fd7a:115c:a1e0::2]:5000");
            var w=new Workspace(new MemoryLinks());var s=Fixture.Parse(Fixture.Data());w.Accept(s,0);string peer=Hashing.Of("nas");
            Check("manual add",w.Add(s.Scope,peer,"NAS","https://nas.example:5001/")&&w.Links.Count==1);
            var item=w.Links[0];Check("duplicate refused",!w.Add(s.Scope,peer,"NAS2","https://nas.example:5001/"));
            Check("wrong scope and peer refused",!w.Add("wrong",peer,"NAS","https://nas.example/")&&!w.Add(s.Scope,"wrong","NAS","https://nas.example/"));
            w.Selected=peer;w.RecordLatency(peer,18,1);w.Accept(Fixture.Parse(Fixture.Data(2,"lab-2")),3);
            Check("profile switch clears links/selection/latency",w.Links.Count==0&&w.Selected==null&&w.Latencies.Count==0&&w.VisibleLink(s.Scope,item.Id)==null);
            w.Accept(s,6);Check("old profile restores exclusively own links",w.Links.Count==1&&w.VisibleLink(s.Scope,item.Id)!=null);
            w.RecordLatency(peer,15,7);w.Accept(Fixture.Parse(Fixture.Data()),310);Check("latency expires",w.Latencies.Count==0);
            w.Accept(Snapshot.Empty(CoreState.Unavailable),311);Check("read failure hides stale links",w.Links.Count==0&&w.VisibleLink(s.Scope,item.Id)==null&&!w.StoreAvailable);
            w.Accept(s,320);Check("explicit remove",w.Remove(s.Scope,item.Id)&&w.Links.Count==0);
            // Actual Windows DPAPI; all files are under the isolated build test directory.
            var root=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"test-state-"+Guid.NewGuid().ToString("N"));var store=new PrivateLinkStore(root);var durable=new Workspace(store);durable.Accept(s,0);
            Check("read-only store no directory creation",durable.StoreAvailable&&!Directory.Exists(root));
            Check("DPAPI save",durable.Add(s.Scope,peer,"NAS","https://nas.example:5001/"));
            var file=Path.Combine(root,s.Scope+".dat");var original=File.ReadAllBytes(file);
            Check("plaintext URL not written",!Encoding.UTF8.GetString(original).Contains("nas.example"));
            var reload=new Workspace(store);reload.Accept(s,1);Check("DPAPI round trip",reload.Links.Count==1&&reload.Links[0].Url=="https://nas.example:5001/");
            var other=Fixture.Parse(Fixture.Data(0,"other"));reload.Accept(other,2);Check("DPAPI isolated scope",reload.Links.Count==0);
            File.WriteAllBytes(file,new byte[]{1,2,3});reload.Accept(s,3);
            Check("corrupt store not overwritten",!reload.StoreAvailable&&!reload.Add(s.Scope,peer,"New","https://example.com/")&&File.ReadAllBytes(file).SequenceEqual(new byte[]{1,2,3}));
            File.Delete(file);Directory.Delete(root); // verified unique test-owned directory, non-recursive.
            var opt=new Windows.System.LauncherOptions{IgnoreAppUriHandlers=true};Check("WinRT browser handler option available",opt.IgnoreAppUriHandlers);
        }
        static ProcessStartInfo ChildInfo(string mode){
            return new ProcessStartInfo{FileName=Assembly.GetExecutingAssembly().Location,Arguments="--child-"+mode,UseShellExecute=false,CreateNoWindow=true,RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true};
        }
        static CommandResult Run(string mode,int max,int timeout,CancellationToken token){
            return ProcessBoundary.Run(ChildInfo(mode),max,timeout,token).GetAwaiter().GetResult();
        }
        static int Child(string mode){
            if(mode.StartsWith("bridge-",StringComparison.Ordinal))return FixtureBridge(mode.Substring(7));
            switch(mode){
                case "normal":Console.Write("ok");return 0;
                case "overflow":Console.Write(new string('x',1024*256));return 0;
                case "stderr":Console.Error.Write(new string('x',1024*128));return 0;
                case "timeout":Thread.Sleep(5000);return 0;
                case "failure":Console.Error.Write("private fake");return 1;
                case "invalid":using(var s=Console.OpenStandardOutput()){s.WriteByte(0xff);}return 0;
                default:return 2;
            }
        }
        static int FixtureBridge(string mode){
            var codec=new JavaScriptSerializer();
            string line;int expected=0;bool pendingControl=false,pendingExit=false,clearExit=false,pendingLogin=false,loginConsumed=false;string exitSelected="";
            while((line=Console.ReadLine())!=null){
                var cmd=codec.DeserializeObject(line) as Dictionary<string,object>;
                expected++;
                if(cmd==null||!Object.Equals(cmd["id"],expected))return 2;
                var operation=cmd["op"] as string;
                var response=new Dictionary<string,object>{{"id",expected},{"ok",true}};
                if(mode=="bad-id")response["id"]=777;
                if(mode=="denied"){response["ok"]=false;response["code"]="policy";}
                if(mode=="timeout"){Thread.Sleep(5000);return 0;}
                if(mode=="overflow"){Console.WriteLine(new string('x',StatusParser.MaxStatus+1));Console.Out.Flush();return 0;}
                if(operation=="status"){
                    if(mode=="lost")return 0;
                    response["status"]=mode.StartsWith("exit-",StringComparison.Ordinal)?Fixture.ExitData(exitSelected):
                        mode.StartsWith("login-",StringComparison.Ordinal)?Fixture.LoginData(loginConsumed?null:new string('c',64)):Fixture.Data();
                }
                if(operation=="ping")response["latency"]=12.4;
                if(operation=="prepare-connect"||operation=="prepare-disconnect"){
                    if(cmd.Count!=2)return 2;
                    pendingExit=false;pendingControl=true;response["controlToken"]=new string('a',64);
                }
                if(operation=="prepare-login"){
                    if(cmd.Count!=3||!Object.Equals(cmd["entryStamp"],new string('c',64)))return 2;
                    pendingControl=false;pendingExit=false;
                    if(loginConsumed){response["ok"]=false;response["code"]="control-denied";}
                    else{loginConsumed=true;pendingLogin=true;response["controlToken"]=new string('c',64);}
                }
                if(operation=="commit-login"){
                    if(cmd.Count!=3||!cmd.ContainsKey("token"))return 2;
                    bool valid=pendingLogin&&Object.Equals(cmd["token"],new string('c',64));
                    pendingLogin=false;pendingControl=false;pendingExit=false;
                    if(!valid){response["ok"]=false;response["code"]="control-denied";}
                    else response["authURL"]=mode=="login-bad"?"https://evil.invalid/a/fake":"https://login.tailscale.com/a/fixture-auth-only";
                }
                if(operation=="prepare-exit-select"||operation=="prepare-exit-clear"){
                    if(cmd.Count!=3||!Object.Equals(cmd["peerToken"],new string('2',64)))return 2;
                    clearExit=operation=="prepare-exit-clear";pendingControl=false;
                    if(clearExit!=(exitSelected=="nas")){response["ok"]=false;response["code"]="control-denied";}
                    else{pendingExit=true;response["controlToken"]=new string('b',64);}
                }
                if(operation=="commit-exit"){
                    if(cmd.Count!=3||!cmd.ContainsKey("token"))return 2;
                    bool valid=pendingExit&&Object.Equals(cmd["token"],new string('b',64));pendingExit=false;pendingControl=false;pendingExit=false;
                    if(!valid){response["ok"]=false;response["code"]="control-denied";}
                    else if(mode=="exit-unknown"){response["ok"]=false;response["code"]="control-unknown";}
                    else exitSelected=clearExit?"":"nas";
                }
                if(operation=="cancel-control"){
                    if(cmd.Count!=2)return 2;
                    pendingControl=false;pendingExit=false;pendingLogin=false;
                }
                if(operation=="commit-control"){
                    if(cmd.Count!=3||!cmd.ContainsKey("token"))return 2;
                    bool valid=pendingControl&&Object.Equals(cmd["token"],new string('a',64));
                    pendingControl=false;pendingExit=false;
                    if(!valid){response["ok"]=false;response["code"]="control-denied";}
                    else if(mode=="control-unknown"){response["ok"]=false;response["code"]="control-unknown";}
                }
                Console.WriteLine(codec.Serialize(response));Console.Out.Flush();
                if(mode=="denied")return 3;
            }
            return 0;
        }
        static void BridgeTests(){
            var preflight=new Func<Preflight>(()=>new Preflight{Version="1.104.6"});
            int launches=0;
            BridgeSession last=null;
            var core=new StandaloneCore(preflight,t=>{launches++;return last=new BridgeSession(ChildInfo("bridge-normal"),null,t);});
            using(var c=new CancellationTokenSource()){
                Check("ping before explicit open never creates a child",!core.Ping("100.64.0.2",c.Token).GetAwaiter().GetResult().HasValue&&launches==0);
                Check("control before explicit open never creates child",core.PrepareConnection(true,c.Token).GetAwaiter().GetResult()==null&&launches==0);
                Check("first explicit read opens controlled pipe",core.Read(c.Token).GetAwaiter().GetResult().Connected&&launches==1);
                Check("second read reuses exact same child",core.Read(c.Token).GetAwaiter().GetResult().Connected&&launches==1);
                Check("explicit latency reply",Eq(core.Ping("100.64.0.2",c.Token).GetAwaiter().GetResult(),12.4));
                string capability=core.PrepareConnection(false,c.Token).GetAwaiter().GetResult();
                Check("actual IPC receives a private prepare capability",StandaloneCore.ValidControlToken(capability));
                Check("actual IPC accepts one confirmed capability",core.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Accepted);
                Check("actual IPC refuses reused capability",core.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                capability=core.PrepareConnection(false,c.Token).GetAwaiter().GetResult();
                core.CancelConnection(c.Token).GetAwaiter().GetResult();
                Check("actual IPC cancellation invalidates capability",core.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                Check("control stays on same child",launches==1);
                c.Cancel();Check("explicit cancellation closes child",last.Stopped.Wait(4000)&&last.Stopped.Result);
            }
            using(var c=new CancellationTokenSource()){
                Check("new consent alone opens a new child",core.Read(c.Token).GetAwaiter().GetResult().Connected&&launches==2);
                last.Dispose();Check("child exit",last.Stopped.Wait(4000)&&last.Stopped.Result);
                Check("lost child may not reopen with same consent",!core.Read(c.Token).GetAwaiter().GetResult().Connected&&launches==2);
            }
            using(var c=new CancellationTokenSource()){
                var mode=new StandaloneCore(preflight,t=>last=new BridgeSession(ChildInfo("bridge-control-unknown"),null,t));
                Check("open synthetic unknown outcome session",mode.Read(c.Token).GetAwaiter().GetResult().Connected);
                var capability=mode.PrepareConnection(false,c.Token).GetAwaiter().GetResult();
                Check("unknown outcome is distinct from accepted or refused",mode.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Unknown);
                Check("unknown result never replays old capability",mode.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                c.Cancel();Check("unknown session fixture closed",last.Stopped.Wait(4000)&&last.Stopped.Result);
            }
            using(var c=new CancellationTokenSource()){
                string version="1.104.6";
                var changed=new StandaloneCore(()=>new Preflight{Version=version},t=>last=new BridgeSession(ChildInfo("bridge-normal"),null,t));
                Check("open synthetic service version check",changed.Read(c.Token).GetAwaiter().GetResult().Connected);
                var capability=changed.PrepareConnection(false,c.Token).GetAwaiter().GetResult();
                version="1.106.7";
                Check("passive service version change prevents commit",changed.CommitConnection(capability,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                c.Cancel();Check("changed service fixture closed",last.Stopped.Wait(4000)&&last.Stopped.Result);
            }
            foreach(var mode in new[]{"bad-id","denied","lost"}){
                using(var c=new CancellationTokenSource()){
                    int opened=0;var check=new StandaloneCore(preflight,t=>{opened++;return last=new BridgeSession(ChildInfo("bridge-"+mode),null,t);});
                    var state=check.Read(c.Token).GetAwaiter().GetResult();
                    Check(mode+" failure with one child",!state.Connected&&opened==1&&(mode!="denied"||state.State==CoreState.PolicyRestricted));
                    Check(mode+" failure does not retry",!check.Read(c.Token).GetAwaiter().GetResult().Connected&&opened==1);
                    c.Cancel();Check(mode+" child closed",last.Stopped.Wait(4000)&&last.Stopped.Result);
                }
            }
            foreach(var mode in new[]{"timeout","overflow"}){
                using(var c=new CancellationTokenSource()){
                    var child=new BridgeSession(ChildInfo("bridge-"+mode),null,c.Token);
                    Check(mode+" response rejected",child.Request("open","1.104.6",mode=="timeout"?250:4000).GetAwaiter().GetResult()==null);
                    Check(mode+" child closed",child.Stopped.Wait(4000)&&child.Stopped.Result);
                }
            }
            using(var source=new MemoryStream(Encoding.ASCII.GetBytes("meshshine"))){
                string sha=String.Concat(System.Security.Cryptography.SHA256.Create().ComputeHash(source).Select(b=>b.ToString("x2")));source.Position=0;
                Check("bridge checksum matches correct file",BridgeBinary.Verify(source,sha));source.Position=0;
                Check("bridge checksum rejects mismatch",!BridgeBinary.Verify(source,new string('0',64)));
            }
        }
        static void GateTests(){
            Check("supported official version",ServicePreflight.SupportedVersion("1.104.6-tabc")== "1.104.6");
            Check("future and malformed versions denied",ServicePreflight.SupportedVersion("1.106.8")==null&&ServicePreflight.SupportedVersion("1.104.6evil")==null);
            string exe=@"C:\Program Files\Tailscale\tailscaled.exe";
            Check("exact service path and account only",ServicePreflight.ConfiguredService("\""+exe+"\"","LocalSystem",exe)&&!ServicePreflight.ConfiguredService(exe+" --unknown","LocalSystem",exe)&&!ServicePreflight.ConfiguredService(exe,"OtherUser",exe));
            int launch=0,checks=0;var core=new StandaloneCore(()=>{checks++;return new Preflight{Error=CoreState.Untrusted};},t=>{launch++;return null;});
            using(var c=new CancellationTokenSource()){
                Check("denied preflight never launches",core.Read(c.Token).GetAwaiter().GetResult().State==CoreState.Untrusted&&launch==0&&checks==1);
                Check("same consent cannot retry",core.Read(c.Token).GetAwaiter().GetResult().State==CoreState.Untrusted&&checks==1);
                Check("ping cannot launch",!core.Ping("100.64.0.2",c.Token).GetAwaiter().GetResult().HasValue&&launch==0);
            }
            var result=ProcessBoundary.Run(ChildInfo("normal"),8192,2000,CancellationToken.None,()=>false).GetAwaiter().GetResult();
            Check("lease denial before child launch",result.Error==CommandError.SessionNotReady&&result.Text==null);
            int gateChecks=0;result=ProcessBoundary.Run(ChildInfo("timeout"),8192,10000,CancellationToken.None,()=>Interlocked.Increment(ref gateChecks)<5).GetAwaiter().GetResult();
            Check("lease loss cancels running controlled child",result.Error==CommandError.SessionNotReady&&gateChecks>=5);
        }
        static void Processes(){
            var none=CancellationToken.None;
            Check("bounded process stdout",Run("normal",8192,10000,none).Text=="ok");
            Check("stdout overflow killed",Run("overflow",8192,10000,none).Error==CommandError.OutputLimit);
            Check("stderr overflow killed",Run("stderr",8192,10000,none).Error==CommandError.OutputLimit);
            Check("process timeout",Run("timeout",8192,350,none).Error==CommandError.Timeout);
            using(var c=new CancellationTokenSource(125))Check("process cancellation",Run("timeout",8192,3000,c.Token).Error==CommandError.Cancelled);
            var fail=Run("failure",8192,10000,none);Check("nonzero hides private output",fail.Error==CommandError.Unavailable&&fail.Text==null);
            Check("invalid UTF-8 rejected",Run("invalid",8192,10000,none).Error==CommandError.Unavailable);
            Check("unsigned executable rejected",!SignedOfficialFile.Verify(Assembly.GetExecutingAssembly().Location));
        }
        static List<Button> Buttons(DependencyObject root){
            var r=new List<Button>();var b=root as Button;if(b!=null)r.Add(b);
            int count=VisualTreeHelper.GetChildrenCount(root);for(int i=0;i<count;i++)r.AddRange(Buttons(VisualTreeHelper.GetChild(root,i)));return r;
        }
        static void Arrange(FrameworkElement view,int width,int height){
            view.Measure(new Size(width,height));view.Arrange(new Rect(0,0,width,height));view.UpdateLayout();
        }
        static void Screenshot(FrameworkElement view,string path,int width=1180,int height=780){
            Arrange(view,width,height);var bmp=new RenderTargetBitmap(width,height,96,96,PixelFormats.Pbgra32);bmp.Render(view);
            var encoder=new PngBitmapEncoder();encoder.Frames.Add(BitmapFrame.Create(bmp));using(var f=File.Create(path))encoder.Save(f);
            Check("WPF real render "+Path.GetFileName(path),new FileInfo(path).Length>10000&&view.RenderSize.Width==width&&view.RenderSize.Height==height);
        }
        sealed class FakeCore : ICoreClient {
            public Snapshot Next=Fixture.Parse(Fixture.Data());
            public int Reads,Pings;
            public Task<Snapshot> Read(CancellationToken token){Reads++;return Task.FromResult(Next);}
            public Task<double?> Ping(string address,CancellationToken token){Pings++;return Task.FromResult<double?>(22.3);}
        }
        static void Pump(int ms) {
            var frame=new System.Windows.Threading.DispatcherFrame();
            var timer=new System.Windows.Threading.DispatcherTimer(System.Windows.Threading.DispatcherPriority.Background){Interval=TimeSpan.FromMilliseconds(ms)};
            timer.Tick+=(s,e)=>{timer.Stop();frame.Continue=false;};timer.Start();
            System.Windows.Threading.Dispatcher.PushFrame(frame);
        }
        static void ExitBridgeTests(){
            int launches=0;BridgeSession last=null;
            var core=new StandaloneCore(()=>new Preflight{Version="1.104.6"},t=>{launches++;return last=new BridgeSession(ChildInfo("bridge-exit-normal"),null,t);});
            using(var c=new CancellationTokenSource()){
                string peer=new string('2',64);
                Check("exit before consent cannot launch",core.PrepareExit(false,peer,c.Token).GetAwaiter().GetResult()==null&&launches==0);
                var snap=core.Read(c.Token).GetAwaiter().GetResult();
                Check("exit projection matches opaque actually visible peer",snap.Connected&&snap.Peers.Any(x=>x.Name=="Home NAS"&&x.ExitOption&&!x.Exit&&x.ExitToken==peer));
                Check("missing exit token unable to request clear",core.PrepareExit(true,null,c.Token).GetAwaiter().GetResult()==null);
                var permit=core.PrepareExit(false,peer,c.Token).GetAwaiter().GetResult();
                Check("real child pipe prepares independent exit capability",StandaloneCore.ValidControlToken(permit)&&launches==1);
                Check("real child pipe accepts one select",core.CommitExit(permit,c.Token).GetAwaiter().GetResult()==ControlOutcome.Accepted);
                Check("real child pipe refuses repeated exit token",core.CommitExit(permit,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                snap=core.Read(c.Token).GetAwaiter().GetResult();
                Check("fresh status observes selected device",snap.Peers.Single(x=>x.Exit).Name=="Home NAS");
                permit=core.PrepareExit(true,peer,c.Token).GetAwaiter().GetResult();
                core.CancelExit(c.Token).GetAwaiter().GetResult();
                Check("cancel invalidates requested clear",core.CommitExit(permit,c.Token).GetAwaiter().GetResult()==ControlOutcome.Denied);
                permit=core.PrepareExit(true,peer,c.Token).GetAwaiter().GetResult();
                Check("explicit clear uses separate selected token",core.CommitExit(permit,c.Token).GetAwaiter().GetResult()==ControlOutcome.Accepted);
                Check("clear observed after same child read",!core.Read(c.Token).GetAwaiter().GetResult().Peers.Any(x=>x.Exit)&&launches==1);
                c.Cancel();Check("exit fixture child ended",last.Stopped.GetAwaiter().GetResult());
            }
        }

        static void LoginBridgeTests(){
            string stamp=new string('c',64);
            Check("strict canonical auth URL allowed",AuthHandoff.Parse("https://login.tailscale.com/a/fixture-auth-only")!=null);
            foreach(string url in new[]{"http://login.tailscale.com/a/x","https://login.tailscale.com.evil/a/x","https://login.tailscale.com/a/x?next=evil","https://login.tailscale.com:443/a/x","https://x@login.tailscale.com/a/x","https://login.tailscale.com/a/%78","https://login.tailscale.com/a/x#","https://login.tailscale.com/a/x/newline\n"}){
                Check("malicious login URL refused",AuthHandoff.Parse(url)==null);
            }
            Check("auth link redacted by diagnostic string",!AuthHandoff.Parse("https://login.tailscale.com/a/fixture-auth-only").ToString().Contains("fixture-auth-only"));
            Check("NoState never displays login stamp",Fixture.Parse(Fixture.LoginData(stamp,"NoState")).LoginStamp==null);
            foreach(string mode in new[]{"login-normal","login-bad"}){
                int launches=0;BridgeSession last=null;
                var core=new StandaloneCore(()=>new Preflight{Version="1.104.6"},t=>{launches++;return last=new BridgeSession(ChildInfo("bridge-"+mode),null,t);});
                using(var c=new CancellationTokenSource()){
                    Check("login before consent cannot launch",core.PrepareExistingLogin(stamp,c.Token).GetAwaiter().GetResult()==null&&launches==0);
                    var snap=core.Read(c.Token).GetAwaiter().GetResult();
                    Check("only opaque existing login stamp projected",snap.State==CoreState.NeedsLogin&&snap.LoginStamp==stamp&&!snap.Connected&&snap.Peers.Count==0);
                    var permit=core.PrepareExistingLogin(stamp,c.Token).GetAwaiter().GetResult();
                    Check("actual child pipe issues one login capability",StandaloneCore.ValidControlToken(permit)&&launches==1);
                    var result=core.CommitExistingLogin(permit,c.Token).GetAwaiter().GetResult();
                    Check("parent revalidates private login URI",mode=="login-normal"?result!=null&&result.Uri.AbsoluteUri=="https://login.tailscale.com/a/fixture-auth-only":result==null);
                    Check("old login capability cannot replay",core.CommitExistingLogin(permit,c.Token).GetAwaiter().GetResult()==null);
                    Check("consumed login event not offered",core.Read(c.Token).GetAwaiter().GetResult().LoginStamp==null);
                    c.Cancel();Check("login fixture child ended",last.Stopped.GetAwaiter().GetResult());
                }
            }
        }

        static void NativeWindowLifecycle() {
            // Exercise the actual Window and dispatcher without displaying or
            // activating any UI on the user's screen. The injected core never
            // accesses the live tailnet or makes a network/clipboard request.
            var core=new FakeCore();var win=new MainWindow(core,new MemoryLinks(),()=>true){
                ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000
            };
            try {
                win.Show();Pump(180);
                var shell=(ShellView)win.Content;
                Check("actual window launch makes no requests",core.Reads==0&&core.Pings==0);
                var start=Buttons(shell).FirstOrDefault(x=>AutomationProperties.GetName(x)==shell.Words.T("watchStart"));
                Check("explicit viewing control available",start!=null&&start.IsEnabled);
                start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("confirmed viewing reads local model",core.Reads>0&&core.Pings==0);
                var peer=Buttons(shell).FirstOrDefault(x=>AutomationProperties.GetName(x).StartsWith("Home NAS ",StringComparison.Ordinal)&&x.IsVisible);
                Check("explicit peer selection before detail actions",peer!=null&&!shell.DetailOpen);
                peer.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                var ping=Buttons(shell).FirstOrDefault(x=>AutomationProperties.GetName(x)==shell.Words.T("ping"));
                Check("actual window action attached",ping!=null&&ping.IsEnabled);
                ping.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("explicit ping uses pre and post status",core.Pings==1&&core.Reads>=3);
                // An old enabled control after a permission/profile failure must
                // not dispatch a new probe. The renderer must clear visible rows.
                var again=Buttons(shell).FirstOrDefault(x=>AutomationProperties.GetName(x)==shell.Words.T("ping"));
                Check("ping button still present after measurement",again!=null&&again.IsEnabled);
                core.Next=Snapshot.Empty(CoreState.WaitingForOfficial);
                again.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("stale action refused and state cleared",core.Pings==1&&!Buttons(shell).Any(x=>AutomationProperties.GetName(x)==shell.Words.T("ping")&&x.IsEnabled));
                int stopped=core.Reads;Pump(3250);Check("gate failure stops all subsequent polling",core.Reads==stopped&&!shell.Observing);
                core.Next=Fixture.Parse(Fixture.Data());start=Buttons(shell).First(x=>AutomationProperties.GetName(x)==shell.Words.T("watchStart"));start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);Check("explicit resume only",core.Reads==stopped+1&&shell.Observing);
                var pause=Buttons(shell).First(x=>AutomationProperties.GetName(x)==shell.Words.T("watchPause"));pause.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));int paused=core.Reads;Pump(3250);Check("manual pause stops polling and clears",core.Reads==paused&&!shell.Observing&&!Buttons(shell).Any(x=>AutomationProperties.GetName(x)==shell.Words.T("ping")&&x.IsEnabled));
            } finally {win.Close();}
        }

        sealed class FakeConnectionCore : ICoreClient,IConnectionControl {
            public Snapshot Next=Snapshot.Empty(CoreState.Stopped);
            public int Reads,Prepares,Commits,Cancels;
            public bool RequestedConnect,Available=true,LoseAfterCommit;
            public ControlOutcome Result=ControlOutcome.Accepted;
            public Task<Snapshot> Read(CancellationToken token){Reads++;return Task.FromResult(Next);}
            public Task<double?> Ping(string a,CancellationToken token){throw new InvalidOperationException("No synthetic ping expected");}
            public Task<string> PrepareConnection(bool connect,CancellationToken token){
                Prepares++;RequestedConnect=connect;return Task.FromResult(Available?new string('a',64):null);
            }
            public Task<ControlOutcome> CommitConnection(string capability,CancellationToken token){
                if(!StandaloneCore.ValidControlToken(capability))throw new InvalidOperationException("bad capability");
                Commits++;
                if(Result==ControlOutcome.Accepted)
                    Next=LoseAfterCommit?Snapshot.Empty(CoreState.WaitingForOfficial):
                        RequestedConnect?Fixture.Parse(Fixture.Data()):Snapshot.Empty(CoreState.Stopped);
                return Task.FromResult(Result);
            }
            public Task CancelConnection(CancellationToken token){Cancels++;return Task.FromResult(0);}
        }
        static bool ShowsText(DependencyObject root,string text){
            var block=root as TextBlock;if(block!=null&&block.Text.Contains(text))return true;
            for(int i=0;i<VisualTreeHelper.GetChildrenCount(root);i++)if(ShowsText(VisualTreeHelper.GetChild(root,i),text))return true;
            return false;
        }
        static Button ActiveButton(ShellView view,string key){
            return Buttons(view).FirstOrDefault(x=>AutomationProperties.GetName(x)==view.Words.T(key)&&x.IsVisible&&x.IsEnabled);
        }
        static void NativeConnectionControl(){
            var core=new FakeConnectionCore();bool approve=false;
            var win=new MainWindow(core,new MemoryLinks(),()=>true,c=>approve){
                ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000
            };
            try{
                win.Show();Pump(120);var shell=(ShellView)win.Content;
                Check("no control at startup",core.Prepares==0&&ActiveButton(shell,"connect")==null);
                ActiveButton(shell,"watchStart").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("stopped state keeps existing foreground watch",shell.Observing&&ActiveButton(shell,"connect")!=null);
                ActiveButton(shell,"connect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("declined connection confirmation performs no mutation",core.Prepares==1&&core.Commits==0&&core.Cancels==1&&shell.Observing);
                approve=true;core.Available=false;
                ActiveButton(shell,"connect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("failed proof refuses confirmation and write",core.Prepares==2&&core.Commits==0);
                core.Available=true;ActiveButton(shell,"connect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("explicit connect requests once and displays observed result",core.Commits==1&&core.RequestedConnect&&ActiveButton(shell,"disconnect")!=null);
                int beforePrepare=core.Prepares;
                core.Next=Fixture.Parse(Fixture.Data(0,"other-current-profile"));
                ActiveButton(shell,"disconnect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("click-to-refresh changed scope refuses new target",core.Prepares==beforePrepare&&core.Commits==1&&ShowsText(shell,shell.Words.T("controlTargetChanged")));
                core.Result=ControlOutcome.Unknown;
                ActiveButton(shell,"disconnect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("ambiguous outcome returns without retry",core.Commits==2&&!core.RequestedConnect&&ActiveButton(shell,"disconnect")!=null);
                core.Result=ControlOutcome.Accepted;ActiveButton(shell,"disconnect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("disconnect keeps same watch with no stale peer controls",core.Commits==3&&shell.Observing&&ActiveButton(shell,"connect")!=null&&ActiveButton(shell,"ping")==null);
                core.LoseAfterCommit=true;
                ActiveButton(shell,"connect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("acknowledged preference followed by lost watch is unknown",core.Commits==4&&!shell.Observing&&ShowsText(shell,shell.Words.T("watchStopped"))&&ShowsText(shell,shell.Words.T("controlUnknown"))&&!ShowsText(shell,shell.Words.T("controlAccepted")));
                core.LoseAfterCommit=false;core.Next=Snapshot.Empty(CoreState.Stopped);
                ActiveButton(shell,"watchStart").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("lost control watch needs explicit new session",shell.Observing&&core.Commits==4);
                core.Next=Snapshot.Empty(CoreState.NeedsLogin);
                // Existing watch is retained, but there is no login or exit control.
                Pump(3250);Check("login-required state no connection controls",shell.Observing&&ActiveButton(shell,"connect")==null&&ActiveButton(shell,"disconnect")==null);
                var pause=ActiveButton(shell,"watchPause");if(pause!=null)pause.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(100);
                Check("close session distinct from VPN control",!shell.Observing&&core.Commits==4);
            }finally{win.Close();}
        }

        sealed class FakeExitCore:ICoreClient,IExitControl {
            public Snapshot Next=Fixture.Parse(Fixture.ExitData());
            public int Reads,Prepares,Commits,Cancels;
            public bool Clear,Available=true,LoseAfterCommit,DoApply=true,HideAfterCommit;
            public ControlOutcome Result=ControlOutcome.Accepted;
            public Task<Snapshot> Read(CancellationToken token){Reads++;return Task.FromResult(Next);}
            public Task<double?> Ping(string a,CancellationToken token){return Task.FromResult<double?>(null);}
            public Task<string> PrepareExit(bool clear,string peerToken,CancellationToken token){
                Prepares++;Clear=clear;
                return Task.FromResult(Available&&peerToken==new string('2',64)?new string('b',64):null);
            }
            public Task<ControlOutcome> CommitExit(string token,CancellationToken session){
                if(!StandaloneCore.ValidControlToken(token))throw new InvalidOperationException("bad token");
                Commits++;
                if(LoseAfterCommit)Next=Snapshot.Empty(CoreState.WaitingForOfficial);
                else if(DoApply&&Result==ControlOutcome.Accepted){Next=Fixture.Parse(Fixture.ExitData(Clear?"":"nas"));if(HideAfterCommit)Next.ExitVisible=false;}
                return Task.FromResult(Result);
            }
            public Task CancelExit(CancellationToken token){Cancels++;return Task.FromResult(0);}
        }
        static Button OpenFixturePeer(ShellView shell,string name){
            var peer=Buttons(shell).FirstOrDefault(x=>AutomationProperties.GetName(x).StartsWith(name+" ",StringComparison.Ordinal)&&x.IsVisible);
            if(peer!=null){peer.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(80);}
            return peer;
        }
        static void NativeExitControl(){
            var core=new FakeExitCore();bool approve=false;
            var win=new MainWindow(core,new MemoryLinks(),()=>true,null,(clear,name)=>approve&&name=="Home NAS"){
                ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000};
            try{
                win.Show();Pump(100);var shell=(ShellView)win.Content;
                Check("no exit controls or requests before explicit watch",core.Prepares==0&&ActiveButton(shell,"exitSelect")==null);
                ActiveButton(shell,"watchStart").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("selectable visible fixture detail",OpenFixturePeer(shell,"Home NAS")!=null&&ActiveButton(shell,"exitSelect")!=null);
                ActiveButton(shell,"exitSelect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("declined exit dialog invalidates capability",core.Prepares==1&&core.Commits==0&&core.Cancels==1);
                approve=true;core.Next=Fixture.Parse(Fixture.ExitData("","lab-1",true));
                ActiveButton(shell,"exitSelect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("click refresh changed peer epoch denies pre-confirmation",core.Prepares==1&&core.Commits==0&&ShowsText(shell,shell.Words.T("controlTargetChanged")));
                core.Next=Fixture.Parse(Fixture.ExitData());Pump(3250);OpenFixturePeer(shell,"Home NAS");
                ActiveButton(shell,"exitSelect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("explicit select only once with matching readback",core.Commits==1&&!core.Clear&&ActiveButton(shell,"exitClear")!=null&&ShowsText(shell,shell.Words.T("exitAccepted")));
                core.DoApply=false;
                ActiveButton(shell,"exitClear").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("ack without observed clear is unknown",core.Commits==2&&core.Clear&&ActiveButton(shell,"exitClear")!=null&&ShowsText(shell,shell.Words.T("exitUnknown")));
                core.DoApply=true;
                ActiveButton(shell,"exitClear").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("explicit clear distinct and verified",core.Commits==3&&core.Clear&&ActiveButton(shell,"exitSelect")!=null&&ShowsText(shell,shell.Words.T("exitAccepted")));
                core.HideAfterCommit=true;
                ActiveButton(shell,"exitSelect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("policy-hidden exit status cannot confirm successful edit",core.Commits==4&&!core.Clear&&ActiveButton(shell,"exitClear")==null&&ShowsText(shell,shell.Words.T("exitUnknown"))&&!ShowsText(shell,shell.Words.T("exitAccepted")));
                core.HideAfterCommit=false;core.Next=Fixture.Parse(Fixture.ExitData());Pump(3250);OpenFixturePeer(shell,"Home NAS");
                core.LoseAfterCommit=true;
                ActiveButton(shell,"exitSelect").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("lost watch after acknowledged exit preserves warning not success",core.Commits==5&&!shell.Observing&&ShowsText(shell,shell.Words.T("exitUnknown"))&&ShowsText(shell,shell.Words.T("watchStopped"))&&!ShowsText(shell,shell.Words.T("exitAccepted")));
            }finally{win.Close();}
        }

        sealed class FakeLoginCore:ICoreClient,IExistingLoginControl{
            public string Stamp;public string State="NoState";
            public int Reads,Prepares,Commits,Cancels;public bool Fail;
            public Task<Snapshot> Read(CancellationToken token){Reads++;return Task.FromResult(Fixture.Parse(Fixture.LoginData(Stamp,State)));}
            public Task<double?> Ping(string a,CancellationToken token){return Task.FromResult<double?>(null);}
            public Task<string> PrepareExistingLogin(string stamp,CancellationToken token){
                Prepares++;if(stamp!=Stamp)return Task.FromResult<string>(null);
                Stamp=null;return Task.FromResult(new string('c',64));
            }
            public Task<AuthHandoff> CommitExistingLogin(string capability,CancellationToken token){
                Commits++;return Task.FromResult(Fail?null:AuthHandoff.Parse("https://login.tailscale.com/a/fixture-auth-only"));
            }
            public Task CancelExistingLogin(CancellationToken token){Cancels++;return Task.FromResult(0);}
        }
        static void NativeExistingLogin(){
            var core=new FakeLoginCore();int opened=0;bool approve=false;
            var win=new MainWindow(core,new MemoryLinks(),()=>true,null,null,()=>approve,u=>{
                opened++;return Task.FromResult(u.AbsoluteUri=="https://login.tailscale.com/a/fixture-auth-only");
            }){ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000};
            try{
                win.Show();Pump(120);var shell=(ShellView)win.Content;
                Check("no login at startup",ActiveButton(shell,"resumeLogin")==null&&core.Reads==0&&opened==0);
                ActiveButton(shell,"watchStart").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("NoState retains no fabricated sign-in action",ActiveButton(shell,"resumeLogin")==null&&core.Prepares==0);
                core.State="NeedsLogin";Pump(3250);
                Check("NeedsLogin without verified link shows honest fallback",ActiveButton(shell,"resumeLogin")==null&&ShowsText(shell,shell.Words.T("resumeLoginUnavailable")));
                core.Stamp=new string('c',64);Pump(3250);
                Check("existing official sign-in action visible only with verified hint",ActiveButton(shell,"resumeLogin")!=null&&opened==0);
                ActiveButton(shell,"resumeLogin").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("refused sign-in consumes capability and never opens browser",core.Prepares==1&&core.Commits==0&&core.Cancels==1&&opened==0&&ActiveButton(shell,"resumeLogin")==null);
                approve=true;core.Stamp=new string('d',64);Pump(3250);
                core.Stamp=new string('e',64);
                ActiveButton(shell,"resumeLogin").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("changed login stamp at refresh denies old click",core.Prepares==1&&opened==0&&ShowsText(shell,shell.Words.T("controlTargetChanged")));
                core.Fail=true;
                ActiveButton(shell,"resumeLogin").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("failed private link handoff does not open browser or retry",core.Commits==1&&opened==0&&ShowsText(shell,shell.Words.T("resumeLoginFailed")));
                core.Fail=false;core.Stamp=new string('f',64);Pump(3250);
                ActiveButton(shell,"resumeLogin").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("explicit verified browser callback once, not login-success claim",core.Commits==2&&opened==1&&ShowsText(shell,shell.Words.T("resumeLoginOpened"))&&ActiveButton(shell,"resumeLogin")==null);
            }finally{win.Close();}
        }

        static void RefusedConsent(){
            var core=new FakeCore();var win=new MainWindow(core,new MemoryLinks(),()=>false){
                ShowInTaskbar=false,ShowActivated=false,Opacity=0,WindowStartupLocation=WindowStartupLocation.Manual,Left=-32000,Top=-32000
            };
            try{win.Show();Pump(120);var shell=(ShellView)win.Content;var start=Buttons(shell).First(x=>AutomationProperties.GetName(x)==shell.Words.T("watchStart"));start.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Pump(150);
                Check("declining warning leaves all requests stopped",core.Reads==0&&core.Pings==0&&!shell.Observing);}
            finally{win.Close();}
        }
        static void Render(){
            var app=new Application{ShutdownMode=ShutdownMode.OnExplicitShutdown};var m=Fixture.Demo();string path=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"screenshots");Directory.CreateDirectory(path);
            int opened=0,pings=0,added=0;
            var a=new ShellActions {Watch=()=>{},Ping=(s,id)=>{pings++;},Open=(s,id)=>{opened++;},CopyAddress=(s,id)=>{},CopyLink=(s,id)=>{},Remove=(s,id)=>{},Add=(s,id)=>{added++;},Appearance=(l,c)=>{}};
            var v=new ShellView(m,a,false,true);Screenshot(v,Path.Combine(path,"01-overview-dark-zh.png"));
            Check("render never triggers network or browser",opened==0&&pings==0&&added==0);
            v.Navigate("devices",false);Screenshot(v,Path.Combine(path,"02-devices-dark-zh.png"));
            var peer=Buttons(v).FirstOrDefault(x=>AutomationProperties.GetName(x).StartsWith("Home NAS ",StringComparison.Ordinal));
            Check("device directory opens explicit details",peer!=null&&!v.DetailOpen);
            peer.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));v.UpdateLayout();
            var ping=Buttons(v).FirstOrDefault(x=>AutomationProperties.GetName(x)==v.Words.T("ping"));
            Check("actual latency action available",ping!=null&&ping.IsEnabled);ping.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Check("explicit control single callback",pings==1);
            v.Navigate("services",false);Screenshot(v,Path.Combine(path,"03-links-dark-zh.png"));
            var open=Buttons(v).FirstOrDefault(x=>AutomationProperties.GetName(x).StartsWith(v.Words.T("open")));Check("actual browser action available",open!=null&&open.IsEnabled);
            open.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));Check("explicit link callback only",opened==1);
            v.Navigate("about",false);Screenshot(v,Path.Combine(path,"04-settings-dark-zh.png"));
            var en=new ShellView(Fixture.Demo(false),a,true,false);Screenshot(en,Path.Combine(path,"05-overview-light-en.png"),970,650);
            en.Navigate("devices",false);Screenshot(en,Path.Combine(path,"06-devices-light-en.png"),970,650);
            var stopped=new Workspace(new MemoryLinks());stopped.Accept(Snapshot.Empty(CoreState.NeedsLogin),1);
            var off=new ShellView(stopped,a,false,true);Screenshot(off,Path.Combine(path,"07-offline-dark-zh.png"),970,650);
            Check("no enabled real-peer controls while offline",!Buttons(off).Any(x=>AutomationProperties.GetName(x)==off.Words.T("ping")&&x.IsEnabled));
            var back=new Border{Background=new Palette(false).Background,Child=new LinkEditor(false,new Words(true),"Home NAS")};
            Screenshot(back,Path.Combine(path,"08-add-link-dark-zh.png"),470,430);
            var paused=new Workspace(new MemoryLinks());paused.Accept(Snapshot.Empty(CoreState.Paused),1);var initial=new ShellView(paused,a,false,true);initial.Notify(initial.Words.T("watchHint"));Screenshot(initial,Path.Combine(path,"09-paused-dark-zh.png"),970,650);
            var controlActions=new ShellActions {Watch=()=>{},ToggleConnection=()=>{},Ping=(x,y)=>{},Open=(x,y)=>{},CopyAddress=(x,y)=>{},CopyLink=(x,y)=>{},Remove=(x,y)=>{},Add=(x,y)=>{},Appearance=(x,y)=>{}};
            var stoppedControl=new Workspace(new MemoryLinks());stoppedControl.Accept(Snapshot.Empty(CoreState.Stopped),0);
            var connectView=new ShellView(stoppedControl,controlActions,false,true);connectView.Observing=true;connectView.Update();
            Screenshot(connectView,Path.Combine(path,"10-stopped-control-dark-zh.png"),970,650);
            var runningControl=new ShellView(Fixture.Demo(false),controlActions,true,false);
            Screenshot(runningControl,Path.Combine(path,"11-running-control-light-en.png"),1180,780);
            var exitModel=new Workspace(new MemoryLinks());exitModel.Accept(Fixture.Parse(Fixture.ExitData()),1);
            var exitActions=new ShellActions{Watch=()=>{},ChooseExit=(x,y,z)=>{},Ping=(x,y)=>{},Open=(x,y)=>{},CopyAddress=(x,y)=>{},CopyLink=(x,y)=>{},Remove=(x,y)=>{},Add=(x,y)=>{},Appearance=(x,y)=>{}};
            var exitView=new ShellView(exitModel,exitActions,false,true,"devices",false);Screenshot(exitView,Path.Combine(path,"12-exit-device-directory.png"),970,650);
            Buttons(exitView).First(x=>AutomationProperties.GetName(x).StartsWith("Home NAS ",StringComparison.Ordinal)).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            Screenshot(exitView,Path.Combine(path,"13-exit-select-dark-zh.png"),970,650);
            exitModel.Accept(Fixture.Parse(Fixture.ExitData("nas")),2);exitView.Update();Screenshot(exitView,Path.Combine(path,"14-exit-clear-dark-zh.png"),970,650);
            var loginModel=new Workspace(new MemoryLinks());loginModel.Accept(Fixture.Parse(Fixture.LoginData(new string('c',64))),0);
            var loginActions=new ShellActions{Watch=()=>{},ResumeLogin=()=>{},Ping=(x,y)=>{},Open=(x,y)=>{},CopyAddress=(x,y)=>{},CopyLink=(x,y)=>{},Remove=(x,y)=>{},Add=(x,y)=>{},Appearance=(x,y)=>{}};
            var loginView=new ShellView(loginModel,loginActions,false,true,"overview",false);loginView.Observing=true;loginView.Update();
            Screenshot(loginView,Path.Combine(path,"15-existing-login-dark-zh.png"),970,650);
            loginModel.Accept(Fixture.Parse(Fixture.LoginData()),1);loginView.Update();Screenshot(loginView,Path.Combine(path,"16-login-no-link-dark-zh.png"),970,650);
            NativeWindowLifecycle();RefusedConsent();NativeConnectionControl();NativeExitControl();NativeExistingLogin();app.Shutdown();
        }
    }
}
