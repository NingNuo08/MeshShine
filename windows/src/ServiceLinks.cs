using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;
using System.Threading.Tasks;
using Windows.System;
using Windows.Foundation;

namespace MeshShine.WindowsClient {
    internal sealed class ServiceLink {
        public string Id {get;set;}
        public string Peer {get;set;}
        public string Name {get;set;}
        public string Url {get;set;}
    }
    internal static class LinkRules {
        public static Uri Parse(string input) {
            if(String.IsNullOrEmpty(input) || input.Length>2048 || input.Any(c=>Char.IsWhiteSpace(c)||Char.IsControl(c)||Char.GetUnicodeCategory(c)==UnicodeCategory.Format) ||
                input.Contains("\\") || !(input.StartsWith("http://",StringComparison.OrdinalIgnoreCase)||input.StartsWith("https://",StringComparison.OrdinalIgnoreCase))) return null;
            int slash=input.IndexOf("://",StringComparison.Ordinal)+3;
            var auth=input.Substring(slash).Split('/','?','#')[0];
            if(auth.Length==0 || auth.Contains("@") || auth.Contains("%") || input.Contains("?") || input.Contains("#")) return null;
            Uri uri;
            if(!Uri.TryCreate(input,UriKind.Absolute,out uri) || !uri.IsWellFormedOriginalString() ||
                !(uri.Scheme=="http"||uri.Scheme=="https") || !String.IsNullOrEmpty(uri.UserInfo) || String.IsNullOrEmpty(uri.Host) ||
                !(uri.HostNameType==UriHostNameType.Dns||uri.HostNameType==UriHostNameType.IPv4||uri.HostNameType==UriHostNameType.IPv6) ||
                uri.Port<1 || uri.Port>65535 || !String.IsNullOrEmpty(uri.Query) || !String.IsNullOrEmpty(uri.Fragment)) return null;
            try { var host=uri.IdnHost; if(String.IsNullOrEmpty(host)||host.Length>255) return null; } catch(UriFormatException) { return null; }
            return uri;
        }
        public static string Host(Uri uri) {
            string host=uri.IdnHost;
            if(uri.HostNameType==UriHostNameType.IPv6) host="["+System.Net.IPAddress.Parse(uri.DnsSafeHost.Trim('[',']')).ToString()+"]";
            return host+(uri.IsDefaultPort?"":":"+uri.Port.ToString(CultureInfo.InvariantCulture));
        }
        public static bool Identifier(string value) { return value!=null && Regex.IsMatch(value,@"\A[0-9a-f]{64}\z"); }
        public static bool Valid(ServiceLink x) {
            Guid id;
            return x!=null && Guid.TryParseExact(x.Id,"N",out id) && Identifier(x.Peer) && x.Name!=null &&
                x.Name.Length>0 && x.Name.Length<=70 && StatusParser.Clean(x.Name,70)==x.Name && Parse(x.Url)!=null;
        }
    }
    internal interface ILinkStore {
        List<ServiceLink> Load(string scope);
        void Save(string scope,List<ServiceLink> items);
    }
    internal sealed class PrivateLinkStore : ILinkStore {
        readonly string directory;
        const int Limit=1024*1024;
        const int MaxLinks=120;
        public PrivateLinkStore() : this(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"MeshShine","Windows","links")) {}
        internal PrivateLinkStore(string directory) { this.directory=directory; }
        string FileFor(string scope,bool create) {
            if(!LinkRules.Identifier(scope)) throw new InvalidDataException("scope");
            string ancestor=Path.GetFullPath(directory);
            while(!Directory.Exists(ancestor)) {
                ancestor=Path.GetDirectoryName(ancestor);
                if(ancestor==null) throw new IOException("directory");
            }
            if(!SignedOfficialFile.NoReparse(ancestor)) throw new IOException("directory");
            if(create) Directory.CreateDirectory(directory);
            if(Directory.Exists(directory)&&!SignedOfficialFile.NoReparse(directory)) throw new IOException("directory");
            string p=Path.Combine(directory,scope+".dat");
            if(File.Exists(p)&&!SignedOfficialFile.NoReparse(p)) throw new IOException("file");
            return p;
        }
        static JavaScriptSerializer Serializer() { return new JavaScriptSerializer { MaxJsonLength=Limit,RecursionLimit=8 }; }
        static byte[] Entropy(string scope) { return Encoding.UTF8.GetBytes("MeshShine.Windows.links.v1:"+scope); }
        static void Validate(List<ServiceLink> items) {
            if(items==null || items.Count>MaxLinks || items.Any(x=>!LinkRules.Valid(x)) || items.Select(x=>x.Id).Distinct().Count()!=items.Count)
                throw new InvalidDataException("links");
        }
        public List<ServiceLink> Load(string scope) {
            var p=FileFor(scope,false);
            if(!File.Exists(p)) return new List<ServiceLink>();
            byte[] bytes;
            using(var f=new FileStream(p,FileMode.Open,FileAccess.Read,FileShare.Read)) {
                if(f.Length<1 || f.Length>Limit) throw new InvalidDataException("size");
                bytes=new byte[(int)f.Length];
                int off=0,n;
                while(off<bytes.Length && (n=f.Read(bytes,off,bytes.Length-off))>0) off+=n;
                if(off!=bytes.Length || f.ReadByte()!=-1) throw new IOException("size");
            }
            var plain=ProtectedData.Unprotect(bytes,Entropy(scope),DataProtectionScope.CurrentUser);
            if(plain.Length>Limit) throw new InvalidDataException("size");
            try {
                var value=Serializer().Deserialize<List<ServiceLink>>(new UTF8Encoding(false,true).GetString(plain));
                Validate(value); return value;
            } finally { Array.Clear(plain,0,plain.Length); }
        }
        public void Save(string scope,List<ServiceLink> items) {
            Validate(items); var p=FileFor(scope,true);
            var b=Encoding.UTF8.GetBytes(Serializer().Serialize(items));
            if(b.Length>Limit/2) throw new InvalidDataException("size");
            byte[] encrypted;
            try { encrypted=ProtectedData.Protect(b,Entropy(scope),DataProtectionScope.CurrentUser); }
            finally { Array.Clear(b,0,b.Length); }
            if(encrypted.Length>Limit) throw new InvalidDataException("size");
            var temp=p+"."+Guid.NewGuid().ToString("N")+".tmp";
            try {
                using(var f=new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None)) { f.Write(encrypted,0,encrypted.Length); f.Flush(true); }
                if(File.Exists(p)) File.Replace(temp,p,null);
                else File.Move(temp,p);
            } finally { if(File.Exists(temp)) File.Delete(temp); }
        }
    }
    internal sealed class Workspace {
        // Identity is an in-memory scope hash. No previously connected network
        // state remains visible when permissions/state/identity change.
        readonly ILinkStore store;
        public Snapshot Current=Snapshot.Empty(CoreState.Unavailable);
        public readonly TrafficModel Traffic=new TrafficModel();
        public List<ServiceLink> Links=new List<ServiceLink>();
        public string Selected;
        public bool StoreAvailable;
        public readonly Dictionary<string,double?> Latencies=new Dictionary<string,double?>();
        readonly Dictionary<string,double> LatencyTimes=new Dictionary<string,double>();
        public Workspace(ILinkStore store) {this.store=store;}
        public bool Accept(Snapshot next,double time) {
            bool changed=Current.Scope!=next.Scope || Current.Connected!=next.Connected || Current.Epoch!=next.Epoch;
            if(changed) {
                Selected=null; Traffic.Clear(); Links.Clear(); Latencies.Clear(); LatencyTimes.Clear(); StoreAvailable=false;
                if(next.Connected) {
                    try { Links=store.Load(next.Scope); StoreAvailable=true; }
                    catch(Exception ex) { if(!StorageFailure(ex)) throw; }
                }
            }
            if(!next.Connected) { Selected=null; StoreAvailable=false; Links.Clear(); Latencies.Clear(); LatencyTimes.Clear(); }
            foreach(var id in Latencies.Keys.ToList()) {
                var old=Current.Peers.FirstOrDefault(p=>p.Id==id);
                var now=next.Peers.FirstOrDefault(p=>p.Id==id);
                if(old==null || now==null || old.Epoch!=now.Epoch || old.Address!=now.Address || now.Online!=true || !LatencyTimes.ContainsKey(id) || time-LatencyTimes[id]>300 || time<LatencyTimes[id]) {
                    Latencies.Remove(id); LatencyTimes.Remove(id);
                }
            }
            Current=next;
            Traffic.Accept(next,time);
            if(Selected!=null && !Current.Peers.Any(x=>x.Id==Selected)) Selected=null;
            return changed;
        }
        static bool StorageFailure(Exception e) {
            return e is IOException || e is UnauthorizedAccessException || e is CryptographicException ||
                e is InvalidOperationException || e is ArgumentException || e is System.Security.SecurityException;
        }
        public void RecordLatency(string id,double? value,double at) { Latencies[id]=value; LatencyTimes[id]=at; }
        public Peer SelectedPeer { get { return Current.Peers.FirstOrDefault(p=>p.Id==Selected); } }
        public bool Add(string scope,string peer,string title,string url) {
            var u=LinkRules.Parse(url);
            if(!Current.Connected || Current.Scope!=scope || !StoreAvailable || !Current.Peers.Any(x=>x.Id==peer) || u==null || Links.Count>=120) return false;
            var item=new ServiceLink { Id=Guid.NewGuid().ToString("N"), Peer=peer, Name=StatusParser.Clean(title,70), Url=u.AbsoluteUri };
            if(!LinkRules.Valid(item) || Links.Any(x=>x.Peer==peer && x.Url==item.Url)) return false;
            var proposed=Links.ToList(); proposed.Add(item);
            return Save(proposed);
        }
        public bool Remove(string scope,string linkId) {
            if(!Current.Connected || Current.Scope!=scope || !StoreAvailable) return false;
            var proposed=Links.Where(x=>x.Id!=linkId).ToList();
            return proposed.Count!=Links.Count && Save(proposed);
        }
        bool Save(List<ServiceLink> proposed) {
            try { store.Save(Current.Scope,proposed); Links=proposed; return true; }
            catch(Exception ex) { if(!StorageFailure(ex)) throw; StoreAvailable=false; return false; }
        }
        public ServiceLink VisibleLink(string scope,string id) {
            if(!Current.Connected || Current.Scope!=scope) return null;
            return Links.FirstOrDefault(x=>x.Id==id && Current.Peers.Any(p=>p.Id==x.Peer) && LinkRules.Valid(x));
        }
    }
    internal static class BrowserLinks {
        // Only invoked from a user click after a fresh status confirms the
        // same profile and visible peer. No network request during validation.
        public static async Task<bool> Open(Uri uri) {
            if(uri==null || LinkRules.Parse(uri.AbsoluteUri)==null) return false;
            try {
                var options=new LauncherOptions { IgnoreAppUriHandlers=true };
                var op=Launcher.LaunchUriAsync(uri,options);
                for(int i=0;i<100 && op.Status==AsyncStatus.Started;i++) await Task.Delay(100);
                if(op.Status==AsyncStatus.Completed) return op.GetResults();
                if(op.Status==AsyncStatus.Started) op.Cancel();
                return false;
            } catch(Exception ex) {
                if(ex is System.Runtime.InteropServices.COMException || ex is UnauthorizedAccessException || ex is InvalidOperationException || ex is ArgumentException || ex is NotSupportedException) return false;
                throw;
            }
        }
    }
}
