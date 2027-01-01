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
    internal sealed class OfficialCore : ICoreClient {
        static readonly SemaphoreSlim Gate=new SemaphoreSlim(1,1);
        readonly IGuiSessionGate sessionGate;
        public OfficialCore():this(new OfficialGuiGate()){}
        internal OfficialCore(IGuiSessionGate gate){sessionGate=gate;}
        async Task<CommandResult> Execute(Command cmd,string address,CancellationToken token) {
            var path=SignedOfficialFile.PathName;
            try {
                await Gate.WaitAsync(token).ConfigureAwait(false);
                try {
                    // All signature work runs off the WPF dispatcher.
                    return await Task.Run(async ()=>{
                        token.ThrowIfCancellationRequested();
                        using(var session=sessionGate.TryAcquire()) {
                        if(session==null||!session.Active)return CommandResult.Fail(CommandError.SessionNotReady);
                        if(!File.Exists(path))return CommandResult.Fail(CommandError.Missing);
                        if(!SignedOfficialFile.NoReparse(path)) return CommandResult.Fail(CommandError.Untrusted);
                        using(var locked=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read)) {
                            if(!SignedOfficialFile.Verify(path)) return CommandResult.Fail(CommandError.Untrusted);
                            token.ThrowIfCancellationRequested();
                            string args;
                            switch(cmd) {
                                case Command.Status: args="status --json"; break;
                                case Command.Ping:
                                    var ip=StatusParser.TailAddress(address);
                                    if(ip==null) return CommandResult.Fail(CommandError.Unavailable);
                                    args="ping --c=1 --timeout=3s --until-direct=false "+ip;
                                    break;
                                default: return CommandResult.Fail(CommandError.Unavailable);
                            }
                            var start=new ProcessStartInfo { FileName=path, Arguments=args, WorkingDirectory=Path.GetDirectoryName(path),
                                UseShellExecute=false, CreateNoWindow=true, RedirectStandardInput=true,
                                RedirectStandardOutput=true, RedirectStandardError=true };
                            // Ignore alternate LocalAPI socket and Tailscale env overrides.
                            foreach(var k in start.EnvironmentVariables.Keys.Cast<string>().ToArray())
                                if(k.StartsWith("TS_",StringComparison.OrdinalIgnoreCase) || k.StartsWith("TAILSCALE_",StringComparison.OrdinalIgnoreCase))
                                    start.EnvironmentVariables.Remove(k);
                            return await ProcessBoundary.Run(start,cmd==Command.Status?StatusParser.MaxStatus:16384,cmd==Command.Status?5000:7000,token,()=>session.Active).ConfigureAwait(false);
                        }
                        }
                    },token).ConfigureAwait(false);
                } finally { Gate.Release(); }
            } catch(OperationCanceledException) { return CommandResult.Fail(CommandError.Cancelled); }
            catch(Exception ex) {
                if(ex is IOException || ex is UnauthorizedAccessException || ex is System.ComponentModel.Win32Exception || ex is System.Security.Cryptography.CryptographicException || ex is System.Security.SecurityException)
                    return CommandResult.Fail(CommandError.Untrusted);
                throw;
            }
        }
        public async Task<Snapshot> Read(CancellationToken token) {
            var r=await Execute(Command.Status,null,token).ConfigureAwait(false);
            if(r.Error==CommandError.SessionNotReady)return Snapshot.Empty(CoreState.WaitingForOfficial);
            if(r.Error==CommandError.Untrusted) return Snapshot.Empty(CoreState.Untrusted);
            if(r.Error!=CommandError.None) return Snapshot.Empty(CoreState.Unavailable);
            return StatusParser.Parse(r.Text);
        }
        public async Task<double?> Ping(string address,CancellationToken token) {
            var r=await Execute(Command.Ping,address,token).ConfigureAwait(false);
            return r.Error==CommandError.None ? ParsePing(r.Text,address):null;
        }
        internal static double? ParsePing(string text,string expected) {
            if(String.IsNullOrEmpty(text) || text.Length>16384) return null;
            foreach(var line in text.Split('\n')) {
                var m=Regex.Match(line.TrimEnd('\r'),@"^pong from .{1,512} \((?<ip>[0-9a-fA-F:.]+)\) via .{1,256} in (?<n>[0-9]{1,10}(?:\.[0-9]{1,9})?)(?<u>ns|µs|us|ms|s)$",RegexOptions.CultureInvariant);
                double v;
                if(m.Success && StatusParser.TailAddress(m.Groups["ip"].Value)==StatusParser.TailAddress(expected) &&
                    Double.TryParse(m.Groups["n"].Value,NumberStyles.AllowDecimalPoint,CultureInfo.InvariantCulture,out v)) {
                    switch(m.Groups["u"].Value) { case "s": v*=1000; break; case "µs": case "us": v/=1000; break; case "ns": v/=1000000; break; }
                    if(v>=0 && v<=7000) return v;
                }
            }
            return null;
        }
    }
}
