using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Text;

namespace MeshShine.WindowsClient {
    internal interface IGuiSessionLease : IDisposable { bool Active { get; } }
    internal interface IGuiSessionGate { IGuiSessionLease TryAcquire(); }
    internal static class GuiSessionPolicy {
        // Presence of a GUI is only a conservative prerequisite, NOT proof of
        // an open LocalAPI watch; explicit user consent is still necessary.
        public static bool Allow(int count,bool alive,bool officialPath,bool sameUser,bool sameSession,bool trusted) {
            return count==1&&alive&&officialPath&&sameUser&&sameSession&&trusted;
        }
    }
    internal sealed class OfficialGuiGate : IGuiSessionGate {
        const uint QueryLimitedInformation=0x1000, Synchronize=0x00100000, TokenQuery=0x0008, WaitTimeout=0x102;
        sealed class Lease : IGuiSessionLease {
            IntPtr process;
            FileStream locked;
            public Lease(IntPtr handle,FileStream file){process=handle;locked=file;}
            public bool Active {get{return process!=IntPtr.Zero&&WaitForSingleObject(process,0)==WaitTimeout;}}
            public void Dispose(){if(locked!=null){locked.Dispose();locked=null;}if(process!=IntPtr.Zero){CloseHandle(process);process=IntPtr.Zero;}}
        }
        public IGuiSessionLease TryAcquire() {
            Process[] candidates=null;IntPtr process=IntPtr.Zero,token=IntPtr.Zero;FileStream file=null;
            try {
                // Do not consult official LocalAPI to discover unattended mode:
                // that discovery could itself select/release the Windows profile.
                candidates=Process.GetProcessesByName("tailscale-ipn");
                if(candidates.Length!=1)return null;
                var candidate=candidates[0];
                int currentSession;using(var self=Process.GetCurrentProcess())currentSession=self.SessionId;
                if(candidate.SessionId!=currentSession)return null;
                process=OpenProcess(QueryLimitedInformation|Synchronize,false,candidate.Id);
                if(process==IntPtr.Zero||WaitForSingleObject(process,0)!=WaitTimeout)return null;
                uint confirmedSession;if(!ProcessIdToSessionId((uint)candidate.Id,out confirmedSession)||confirmedSession!=(uint)currentSession)return null;
                var buffer=new StringBuilder(32768);int chars=buffer.Capacity;
                if(!QueryFullProcessImageName(process,0,buffer,ref chars))return null;
                string expected=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"Tailscale","tailscale-ipn.exe");
                if(!String.Equals(Path.GetFullPath(buffer.ToString()),expected,StringComparison.OrdinalIgnoreCase))return null;
                if(!OpenProcessToken(process,TokenQuery,out token))return null;
                bool same;
                using(var actual=new WindowsIdentity(token))using(var own=WindowsIdentity.GetCurrent())
                    same=actual.User!=null&&own.User!=null&&actual.User.Equals(own.User);
                if(!same||!SignedOfficialFile.NoReparse(expected))return null;
                file=new FileStream(expected,FileMode.Open,FileAccess.Read,FileShare.Read);
                bool trusted=SignedOfficialFile.Verify(expected);
                if(!GuiSessionPolicy.Allow(candidates.Length,WaitForSingleObject(process,0)==WaitTimeout,true,same,true,trusted))return null;
                var lease=new Lease(process,file);process=IntPtr.Zero;file=null;return lease;
            }catch(Exception ex){
                if(ex is IOException||ex is UnauthorizedAccessException||ex is InvalidOperationException||ex is System.ComponentModel.Win32Exception||
                    ex is System.Security.SecurityException||ex is System.Security.Cryptography.CryptographicException||ex is ArgumentException)return null;
                throw;
            }finally{
                if(token!=IntPtr.Zero)CloseHandle(token);
                if(process!=IntPtr.Zero)CloseHandle(process);
                if(file!=null)file.Dispose();
                if(candidates!=null)foreach(var p in candidates)p.Dispose();
            }
        }
        [DllImport("kernel32.dll",SetLastError=true)]
        static extern IntPtr OpenProcess(uint access,[MarshalAs(UnmanagedType.Bool)]bool inherit,int pid);
        [DllImport("kernel32.dll",SetLastError=true,CharSet=CharSet.Unicode)]
        [return:MarshalAs(UnmanagedType.Bool)]
        static extern bool QueryFullProcessImageName(IntPtr process,int flags,StringBuilder file,ref int count);
        [DllImport("kernel32.dll",SetLastError=true)]
        [return:MarshalAs(UnmanagedType.Bool)]
        static extern bool ProcessIdToSessionId(uint pid,out uint session);
        [DllImport("advapi32.dll",SetLastError=true)]
        [return:MarshalAs(UnmanagedType.Bool)]
        static extern bool OpenProcessToken(IntPtr process,uint access,out IntPtr token);
        [DllImport("kernel32.dll",SetLastError=true)]
        static extern uint WaitForSingleObject(IntPtr handle,uint milliseconds);
        [DllImport("kernel32.dll",SetLastError=true)]
        [return:MarshalAs(UnmanagedType.Bool)]
        static extern bool CloseHandle(IntPtr handle);
    }
}
