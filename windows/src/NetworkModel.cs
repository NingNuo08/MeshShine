using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;

namespace MeshShine.WindowsClient {
    // Only whitelisted presentation data leaves the parser. No raw JSON, AuthURL,
    // login information, endpoint addresses or public keys are written to disk.
    internal enum CoreState { Paused, WaitingForOfficial, PolicyRestricted, OtherUser, Unavailable, Untrusted, Incompatible, NoState, NeedsLogin, NeedsMachineAuth, Stopped, Starting, Running }
    internal sealed class Peer {
        public string Id, Name, OS, Address, Path, Epoch, ExitToken;
        public bool? Online;
        public bool IsSelf, Exit, ExitOption;
        public long? Rx, Tx;
    }
    internal sealed class Snapshot {
        public CoreState State;
        public string Scope, Epoch, Version, LoginStamp;
        public bool HealthWarning,ExitVisible;
        public List<Peer> Peers = new List<Peer>();
        public static Snapshot Empty(CoreState s) { return new Snapshot { State = s }; }
        public bool Connected { get { return State == CoreState.Running && !String.IsNullOrEmpty(Scope); } }
    }
    internal static class Hashing {
        // Length-prefix components so different field combinations cannot alias.
        public static string Of(params string[] values) {
            using (var sha = SHA256.Create()) {
                var s = new StringBuilder();
                foreach (var v in values) { var x = v ?? ""; s.Append(x.Length).Append(':').Append(x); }
                return String.Concat(sha.ComputeHash(Encoding.UTF8.GetBytes(s.ToString())).Select(x => x.ToString("x2", CultureInfo.InvariantCulture)));
            }
        }
    }
    internal static class StatusParser {
        public const int MaxStatus = 4 * 1024 * 1024;
        static IDictionary<string, object> Map(object o) { return o as IDictionary<string, object>; }
        static object Get(IDictionary<string, object> d, string key) { object v; return d != null && d.TryGetValue(key, out v) ? v : null; }
        static string Raw(IDictionary<string, object> d, string key) { return Get(d,key) as string; }
        static bool? Flag(IDictionary<string, object> d, string key) { var x = Get(d,key); return x is bool ? (bool?)x : null; }
        static long? Counter(IDictionary<string, object> d, string key) {
            var x = Get(d,key);
            long n;
            if (x is int || x is long) n = Convert.ToInt64(x, CultureInfo.InvariantCulture);
            else return null;
            return n >= 0 ? (long?)n : null;
        }
        public static string Clean(string value, int max) {
            if (String.IsNullOrWhiteSpace(value)) return "";
            var b = new StringBuilder();
            foreach (var c in value) {
                var category = Char.GetUnicodeCategory(c);
                if (Char.IsControl(c) || category == UnicodeCategory.Format || category == UnicodeCategory.LineSeparator || category == UnicodeCategory.ParagraphSeparator) continue;
                if (b.Length == max) break;
                b.Append(c);
            }
            return b.ToString().Trim();
        }
        static string Identity(string s) {
            if (String.IsNullOrWhiteSpace(s) || s.Length > 512 || s.Any(Char.IsControl)) return null;
            return s;
        }
        public static string TailAddress(string s) {
            IPAddress a;
            if (String.IsNullOrEmpty(s) || s.Contains("%") || !IPAddress.TryParse(s, out a)) return null;
            var b = a.GetAddressBytes();
            // Only Tailscale IPv4 CGNAT or officially allocated Tailscale IPv6 ULA.
            if (a.AddressFamily == AddressFamily.InterNetwork && b[0] == 100 && (b[1] & 192) == 64) return a.ToString();
            if (a.AddressFamily == AddressFamily.InterNetworkV6 && b[0]==0xfd && b[1]==0x7a && b[2]==0x11 && b[3]==0x5c && b[4]==0xa1 && b[5]==0xe0) return a.ToString();
            return null;
        }
        static string Address(IDictionary<string, object> d) {
            var ips = Get(d,"TailscaleIPs") as System.Collections.IList;
            if (ips == null) return null;
            string v6 = null;
            foreach (var value in ips) {
                var a = TailAddress(value as string);
                if (a == null) continue;
                if (!a.Contains(":")) return a;
                if (v6 == null) v6 = a;
            }
            return v6;
        }
        static string Platform(string raw) {
            switch ((raw ?? "").ToLowerInvariant()) {
                case "windows": return "Windows";
                case "linux": return "Linux";
                case "android": return "Android";
                case "ios": return "iOS";
                case "macos": case "darwin": return "macOS";
                case "tvos": return "tvOS";
                case "freebsd": return "FreeBSD";
                case "openbsd": return "OpenBSD";
                default: return "—";
            }
        }
        static Peer ParsePeer(IDictionary<string, object> d, bool self, string key) {
            var id = Identity(Raw(d,"ID"));
            if (id == null) return null;
            var n = Clean(Raw(d,"HostName"), 100);
            if (n == "") n = Clean(Raw(d,"DNSName"),100);
            var active = Flag(d,"Active") == true;
            string path = self ? "local" : "unknown";
            if (!self && active) {
                if (!String.IsNullOrEmpty(Raw(d,"CurAddr"))) path = "direct";
                else if (!String.IsNullOrEmpty(Raw(d,"PeerRelay"))) path = "peer-relay";
                else if (!String.IsNullOrEmpty(Raw(d,"Relay"))) path = "derp";
            }
            string exitToken=Raw(d,"ExitToken");
            if(self||!StandaloneCore.ValidControlToken(exitToken)||exitToken!=key)exitToken=null;
            return new Peer { Id = Hashing.Of(id), Epoch = Hashing.Of(key ?? Raw(d,"PublicKey") ?? id),
                Name=n, OS=Platform(Raw(d,"OS")), Address=Address(d), Path=path, Online=self ? (bool?)true:Flag(d,"Online"),
                Rx=self ? null:Counter(d,"RxBytes"), Tx=self ? null:Counter(d,"TxBytes"), IsSelf=self, Exit=Flag(d,"ExitNode")==true, ExitToken=exitToken, ExitOption=exitToken!=null&&Flag(d,"ExitOption")==true };
        }
        public static Snapshot Parse(string json) {
            if (String.IsNullOrEmpty(json) || json.Length > MaxStatus) return Snapshot.Empty(CoreState.Incompatible);
            try {
                var d = Map(new JavaScriptSerializer { MaxJsonLength=MaxStatus, RecursionLimit=40 }.DeserializeObject(json));
                CoreState state;
                if (d == null || !Enum.TryParse<CoreState>(Raw(d,"BackendState"),false,out state) ||
                    Raw(d,"BackendState")!=state.ToString() || !new[] {CoreState.NoState,CoreState.NeedsLogin,CoreState.NeedsMachineAuth,CoreState.Stopped,CoreState.Starting,CoreState.Running}.Contains(state))
                    return Snapshot.Empty(CoreState.Incompatible);
                var r=Snapshot.Empty(state);
                if(state==CoreState.NeedsLogin){
                    string stamp=Raw(d,"LoginStamp");
                    if(StandaloneCore.ValidControlToken(stamp))r.LoginStamp=stamp;
                }
                if (state != CoreState.Running) return r;
                var self=Map(Get(d,"Self"));
                var net=Map(Get(d,"CurrentTailnet"));
                var p=ParsePeer(self,true,null);
                var user=Counter(self,"UserID");
                var id=Identity(Raw(self,"ID"));
                var stable=Identity(Raw(net,"StableID"));
                var name=Identity(Raw(net,"Name"));
                var suffix=Identity(Raw(net,"MagicDNSSuffix"));
                // Old daemons may not provide StableID; require BOTH legacy identifiers.
                if (p==null || user==null || user.Value==0 || id==null || (stable==null && (name==null || suffix==null)))
                    return Snapshot.Empty(CoreState.Incompatible);
                object rawPeers=Get(d,"Peer");
                var peers=Map(rawPeers);
                if (rawPeers != null && peers==null || peers!=null && peers.Count>2000)
                    return Snapshot.Empty(CoreState.Incompatible);
                r.Scope=stable != null ? Hashing.Of("stable",stable,id,user.Value.ToString(CultureInfo.InvariantCulture)) :
                    Hashing.Of("legacy",name,suffix,id,user.Value.ToString(CultureInfo.InvariantCulture));
                r.Epoch=Hashing.Of(r.Scope,p.Epoch);
                r.ExitVisible=Flag(d,"ExitVisible")==true;
                r.Version=Clean(Raw(d,"Version"),100);
                var health=Get(d,"Health") as System.Collections.IList;
                r.HealthWarning=health!=null && health.Count>0;
                r.Peers.Add(p);
                var ids=new HashSet<string> {p.Id};
                if(peers!=null) foreach(var item in peers) {
                    var obj=Map(item.Value);
                    if(obj==null) continue;
                    // Match upstream default visibility. An unexpected ShareeNode type
                    // is also withheld rather than accidentally revealing it.
                    if (Get(obj,"ShareeNode")!=null && Flag(obj,"ShareeNode")!=false) continue;
                    var node=ParsePeer(obj,false,item.Key);
                    if(node==null) continue;
                    if(!ids.Add(node.Id)) return Snapshot.Empty(CoreState.Incompatible);
                    r.Peers.Add(node);
                }
                return r;
            } catch (Exception ex) {
                if(ex is ArgumentException || ex is InvalidOperationException || ex is FormatException || ex is OverflowException)
                    return Snapshot.Empty(CoreState.Incompatible);
                throw;
            }
        }
    }
    internal sealed class Signal {
        public double At;
        public Dictionary<string, double> Values = new Dictionary<string, double>(); // bytes/sec; absent = not comparable
    }
    internal sealed class TrafficModel {
        Snapshot previous;
        double previousAt;
        public readonly List<Signal> Frames = new List<Signal>();
        public double? Rx, Tx;
        public void Clear() { previous=null; Frames.Clear(); Rx=Tx=null; previousAt=0; }
        public void Accept(Snapshot snapshot, double at) {
            if(!snapshot.Connected) { Clear(); return; }
            if(previous!=null && previous.Epoch!=snapshot.Epoch) Clear();
            Rx=Tx=null;
            var frame=new Signal { At=at };
            double elapsed=at-previousAt;
            if(previous!=null && elapsed>=0.2 && elapsed<=15.0) {
                var older=previous.Peers.ToDictionary(p=>p.Id);
                foreach(var p in snapshot.Peers.Where(x=>!x.IsSelf)) {
                    Peer old;
                    if(!older.TryGetValue(p.Id,out old) || old.Epoch!=p.Epoch) continue;
                    double? down=Delta(p.Rx,old.Rx,elapsed), up=Delta(p.Tx,old.Tx,elapsed);
                    if(down.HasValue) Rx=(Rx??0)+down.Value;
                    if(up.HasValue) Tx=(Tx??0)+up.Value;
                    if(down.HasValue && up.HasValue) frame.Values[p.Id]=down.Value+up.Value;
                }
            }
            Frames.Add(frame);
            Frames.RemoveAll(f=>at-f.At>60 || at<f.At);
            if(Frames.Count>64) Frames.RemoveRange(0,Frames.Count-64);
            previous=snapshot; previousAt=at;
        }
        static double? Delta(long? n,long? o,double elapsed) {
            return n.HasValue && o.HasValue && n.Value>=o.Value ? (double?)(n.Value-o.Value)/elapsed : null;
        }
    }
}
