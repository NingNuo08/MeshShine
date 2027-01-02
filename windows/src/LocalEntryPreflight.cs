using System;
using System.Diagnostics;
using System.IO;
using System.ServiceProcess;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace MeshShine.WindowsClient {
    // Local metadata only. This is not a VPN/login/session state, never an account proof.
    internal enum LocalEntryKind { Checking, LegacyReference, NoService, OfficialRunning, OfficialStopped, OfficialUnavailable, OwnedRunning, OwnedStopped, OwnedHeld, Conflict, Untrusted, MetadataUnavailable, Incompatible, PolicyRestricted, OtherUser }
    internal enum LocalServiceMode { Unknown, Official, Owned }
    internal enum ServicePresence { Unknown, Missing, Present }
    internal sealed class LocalEntryStatus {
        public readonly LocalEntryKind Kind;public readonly string Version;
        public LocalEntryStatus(LocalEntryKind kind,string version=null){
            Kind=kind;bool official=kind==LocalEntryKind.OfficialRunning||kind==LocalEntryKind.OfficialStopped||kind==LocalEntryKind.OfficialUnavailable;
            bool owned=kind==LocalEntryKind.OwnedRunning||kind==LocalEntryKind.OwnedStopped;
            Version=official&&version!=null&&ServicePreflight.SupportedVersion(version)==version||owned&&version=="1.106.7"?version:null;
        }
        public bool CanObserve {get{return (Kind==LocalEntryKind.OfficialRunning&&Version!=null&&ServicePreflight.SupportedVersion(Version)==Version)||(Kind==LocalEntryKind.OwnedRunning&&Version=="1.106.7")||Kind==LocalEntryKind.LegacyReference;}}
        public LocalServiceMode Mode {get{return Kind==LocalEntryKind.OfficialRunning||Kind==LocalEntryKind.OfficialStopped?LocalServiceMode.Official:Kind==LocalEntryKind.OwnedRunning||Kind==LocalEntryKind.OwnedStopped||Kind==LocalEntryKind.OwnedHeld?LocalServiceMode.Owned:LocalServiceMode.Unknown;}}
        public static LocalEntryStatus AfterFailure(CoreState state){switch(state){case CoreState.Untrusted:return new LocalEntryStatus(LocalEntryKind.Untrusted);case CoreState.Incompatible:return new LocalEntryStatus(LocalEntryKind.Incompatible);case CoreState.PolicyRestricted:return new LocalEntryStatus(LocalEntryKind.PolicyRestricted);case CoreState.OtherUser:return new LocalEntryStatus(LocalEntryKind.OtherUser);default:return new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);}}
        public CoreState Error {get{switch(Kind){case LocalEntryKind.Untrusted:case LocalEntryKind.Conflict:return CoreState.Untrusted;case LocalEntryKind.Incompatible:return CoreState.Incompatible;default:return CoreState.Unavailable;}}}
    }
    internal interface ILocalEntrySource {
        Task<LocalEntryStatus> InspectLocal(CancellationToken token);
        bool BindObservation(LocalEntryStatus expected,CancellationToken watchToken);
    }
    internal static class LocalEntryEvidence {
        // Require affirmative SCM 'missing' plus absent registry key. Access denied,
        // inaccessible metadata, or disagreement must not be represented as a fresh machine.
        public static LocalEntryKind MissingOrUnknown(ServicePresence service,bool? configurationPresent){
            if(service==ServicePresence.Missing&&configurationPresent==false)return LocalEntryKind.NoService;
            if(service==ServicePresence.Missing&&configurationPresent==true)return LocalEntryKind.Conflict;
            return LocalEntryKind.MetadataUnavailable;
        }
        public static LocalServiceMode ConfiguredMode(string raw,string account,string official,string owned){
            if(ServicePreflight.ConfiguredService(raw,account,official))return LocalServiceMode.Official;
            if(!String.IsNullOrEmpty(owned)&&String.Equals(raw,"\""+owned+"\"",StringComparison.OrdinalIgnoreCase)&&ServicePreflight.ConfiguredService(raw,account,owned))return LocalServiceMode.Owned;
            return LocalServiceMode.Unknown;
        }
        // The Go helper emits one fixed canonical line. Reject duplicates, extras, coercions,
        // other schemas, malformed UTF8 (at parent reader), or inconsistent capability/version.
        internal static LocalEntryStatus ParseOwned(string output){
            if(String.IsNullOrEmpty(output)||output.Length>256)return new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);
            var m=Regex.Match(output,@"\A\{""schema"":1,""state"":""(running|stopped|held|untrusted|unavailable)"",""version"":""(1\.106\.7|)"",""canObserve"":(true|false)\}\r?\n?\z",RegexOptions.CultureInvariant);
            if(!m.Success)return new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);
            string state=m.Groups[1].Value,version=m.Groups[2].Value,can=m.Groups[3].Value;
            if(state=="running"&&version=="1.106.7"&&can=="true")return new LocalEntryStatus(LocalEntryKind.OwnedRunning,version);
            if(state=="stopped"&&version=="1.106.7"&&can=="false")return new LocalEntryStatus(LocalEntryKind.OwnedStopped,version);
            if(version!=""||can!="false")return new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);
            if(state=="held")return new LocalEntryStatus(LocalEntryKind.OwnedHeld);
            if(state=="untrusted")return new LocalEntryStatus(LocalEntryKind.Untrusted);
            return new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);
        }
        internal static ProcessStartInfo OwnedPreflightInfo(){
            // Same fixed hash-locked bridge, scrubbed environment, no caller args, no stdio op.
            // The lead's reviewed mode is a one-shot metadata-only process; never LocalAPI.
            return BridgeSession.OwnedPreflightInfo();
        }
        internal static LocalEntryStatus InspectOwned(){
            using(var binary=BridgeBinary.Lock()){
                if(binary==null)return new LocalEntryStatus(LocalEntryKind.Untrusted);
                var outcome=ProcessBoundary.Run(OwnedPreflightInfo(),256,5500,CancellationToken.None).GetAwaiter().GetResult();
                return outcome.Error==CommandError.None?ParseOwned(outcome.Text):new LocalEntryStatus(LocalEntryKind.MetadataUnavailable);
            }
        }
    }
}
