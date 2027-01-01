using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.RegularExpressions;
using System.Globalization;
using System.Threading;
using System.Threading.Tasks;
using System.Linq;

namespace MeshShine.WindowsClient {
    internal enum Command { Status, Ping }
    internal enum CommandError { None, SessionNotReady, Missing, Untrusted, Timeout, OutputLimit, Unavailable, Cancelled }
    internal sealed class CommandResult {
        public CommandError Error;
        public string Text;
        public static CommandResult Fail(CommandError error) { return new CommandResult { Error=error }; }
    }
    internal interface ICoreClient {
        Task<Snapshot> Read(CancellationToken token);
        Task<double?> Ping(string address, CancellationToken token);
    }
    // Narrow optional stage-2 surface. Never opens a new background session or
    // changes a profile, exit, login, driver, service or system policy.
    internal enum ControlOutcome { Denied, Accepted, Unknown }
    internal interface IConnectionControl {
        Task<string> PrepareConnection(bool connect,CancellationToken token);
        Task<ControlOutcome> CommitConnection(string confirmedToken,CancellationToken token);
        Task CancelConnection(CancellationToken token);
    }
    internal interface IExitControl {
        Task<string> PrepareExit(bool clear,string peerToken,CancellationToken token);
        Task<ControlOutcome> CommitExit(string confirmedToken,CancellationToken token);
        Task CancelExit(CancellationToken token);
    }
    internal sealed class AuthHandoff {
        public readonly Uri Uri;
        AuthHandoff(Uri uri){Uri=uri;}
        public override string ToString(){return "[redacted official sign-in link]";}
        public static AuthHandoff Parse(string raw){
            // Revalidate the child's exact canonical host and path; no query,
            // credentials, port, escaped or arbitrary external scheme.
            if(raw==null||raw.Length>2048||!System.Text.RegularExpressions.Regex.IsMatch(raw,
                @"\Ahttps://(?:login\.tailscale\.com|controlplane\.tailscale\.com)/a/[A-Za-z0-9_-]{1,196}\z",
                System.Text.RegularExpressions.RegexOptions.CultureInvariant))return null;
            Uri u;return System.Uri.TryCreate(raw,UriKind.Absolute,out u)&&u.AbsoluteUri==raw?new AuthHandoff(u):null;
        }
    }
    internal interface IExistingLoginControl {
        Task<string> PrepareExistingLogin(string stamp,CancellationToken token);
        Task<AuthHandoff> CommitExistingLogin(string capability,CancellationToken token);
        Task CancelExistingLogin(CancellationToken token);
    }
    internal static class SignedOfficialFile {
        // No PATH lookup, registry values, user-selected executable, shell or
        // elevation. Read-lock prevents replacement while signature is checked
        // and while the child process is running.
        public static string PathName {
            get {
                return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"Tailscale","tailscale.exe");
            }
        }
        public static bool NoReparse(string path) {
            var x=Path.GetFullPath(path);
            while(!String.IsNullOrEmpty(x)) {
                if((File.GetAttributes(x)&FileAttributes.ReparsePoint)!=0) return false;
                var parent=Path.GetDirectoryName(x);
                if(parent==x) break;
                x=parent;
            }
            return true;
        }
        public static bool Verify(string path) {
            var info=new WINTRUST_FILE_INFO { cbStruct=(uint)Marshal.SizeOf(typeof(WINTRUST_FILE_INFO)), pcwszFilePath=path };
            IntPtr fp=Marshal.AllocHGlobal(Marshal.SizeOf(info));
            try {
                Marshal.StructureToPtr(info,fp,false);
                var data=new WINTRUST_DATA { cbStruct=(uint)Marshal.SizeOf(typeof(WINTRUST_DATA)),
                    dwUIChoice=2, dwRevocationChecks=0, dwUnionChoice=1, pFile=fp,
                    dwStateAction=1, dwProvFlags=0x1000 /* cache-only URL retrieval */, dwUIContext=0 };
                var action=new Guid("00AAC56B-CD44-11d0-8CC2-00C04FC295EE");
                int result=WinVerifyTrust(new IntPtr(-1),ref action,ref data);
                data.dwStateAction=2;
                WinVerifyTrust(new IntPtr(-1),ref action,ref data);
                if(result!=0) return false;
                using(var cert=new X509Certificate2(X509Certificate.CreateFromSignedFile(path)))
                    return String.Equals(cert.GetNameInfo(X509NameType.SimpleName,false),"Tailscale Inc.",StringComparison.Ordinal);
            } finally {
                Marshal.DestroyStructure(fp,typeof(WINTRUST_FILE_INFO));
                Marshal.FreeHGlobal(fp);
            }
        }
        [StructLayout(LayoutKind.Sequential,CharSet=CharSet.Unicode)]
        struct WINTRUST_FILE_INFO {
            public uint cbStruct;
            [MarshalAs(UnmanagedType.LPWStr)] public string pcwszFilePath;
            public IntPtr hFile, pgKnownSubject;
        }
        [StructLayout(LayoutKind.Sequential,CharSet=CharSet.Unicode)]
        struct WINTRUST_DATA {
            public uint cbStruct;
            public IntPtr pPolicyCallbackData,pSIPClientData;
            public uint dwUIChoice,dwRevocationChecks,dwUnionChoice;
            public IntPtr pFile;
            public uint dwStateAction;
            public IntPtr hWVTStateData,pwszURLReference;
            public uint dwProvFlags,dwUIContext;
            public IntPtr pSignatureSettings;
        }
        [DllImport("wintrust.dll",CharSet=CharSet.Unicode,ExactSpelling=true)]
        static extern int WinVerifyTrust(IntPtr hwnd, ref Guid action, ref WINTRUST_DATA data);
    }
    internal static class ProcessBoundary {
        internal static async Task<byte[]> Bounded(Stream input,int max,CancellationToken token) {
            var buffer=new byte[8192];
            using(var result=new MemoryStream()) {
                while(true) {
                    token.ThrowIfCancellationRequested();
                    var n=await input.ReadAsync(buffer,0,buffer.Length,token).ConfigureAwait(false);
                    if(n==0) return result.ToArray();
                    if(result.Length+n>max) throw new OutputLimitException();
                    result.Write(buffer,0,n);
                }
            }
        }
        internal sealed class OutputLimitException : IOException {}
        static void Observe(Task task) { if(task!=null) task.ContinueWith(t=>{var ignored=t.Exception;},TaskContinuationOptions.OnlyOnFaulted); }
        static void Terminate(Process p) {
            try { if(!p.HasExited) { p.Kill(); p.WaitForExit(1500); } } catch(InvalidOperationException) {} catch(System.ComponentModel.Win32Exception) {}
        }
        // Internal helper only; production callers construct fixed ProcessStartInfo.
        // The tests use a local fixture child and never send a probe to a real peer.
        internal static async Task<CommandResult> Run(ProcessStartInfo info,int stdoutLimit,int timeoutMs,CancellationToken token,Func<bool> sessionActive=null) {
            using(var p=new Process { StartInfo=info }) {
                Task<byte[]> output=null, err=null;
                try {
                    token.ThrowIfCancellationRequested();
                    var clock=Stopwatch.StartNew();
                    if(sessionActive!=null&&!sessionActive())return CommandResult.Fail(CommandError.SessionNotReady);
                    if(!p.Start()) return CommandResult.Fail(CommandError.Unavailable);
                    p.StandardInput.Close();
                    output=Bounded(p.StandardOutput.BaseStream,stdoutLimit,token);
                    err=Bounded(p.StandardError.BaseStream,64*1024,token);
                    while(!p.HasExited || !output.IsCompleted || !err.IsCompleted) {
                        if(token.IsCancellationRequested) return CommandResult.Fail(CommandError.Cancelled);
                        if(sessionActive!=null&&!sessionActive())return CommandResult.Fail(CommandError.SessionNotReady);
                        if(output.IsFaulted || err.IsFaulted) return CommandResult.Fail(CommandError.OutputLimit);
                        if(clock.ElapsedMilliseconds>=timeoutMs) return CommandResult.Fail(CommandError.Timeout);
                        await Task.Delay(40,token).ConfigureAwait(false);
                    }
                    if(output.IsFaulted || err.IsFaulted) return CommandResult.Fail(CommandError.OutputLimit);
                    if(sessionActive!=null&&!sessionActive())return CommandResult.Fail(CommandError.SessionNotReady);
                    if(p.ExitCode!=0) return CommandResult.Fail(CommandError.Unavailable);
                    // Never expose stderr or log raw stdout.
                    return new CommandResult { Text=new UTF8Encoding(false,true).GetString(await output.ConfigureAwait(false)) };
                } catch(OperationCanceledException) { return CommandResult.Fail(CommandError.Cancelled); }
                catch(Exception ex) {
                    if(ex is IOException || ex is UnauthorizedAccessException || ex is InvalidOperationException || ex is System.ComponentModel.Win32Exception || ex is DecoderFallbackException)
                        return CommandResult.Fail(CommandError.Unavailable);
                    throw;
                } finally {
                    Terminate(p);
                    // Drop faulted reader tasks without unobserved exception/logging.
                    Observe(output);
                    Observe(err);
                }
            }
        }
    }
}
