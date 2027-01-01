using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Security;
using System.Text;
using System.Windows;
using System.Windows.Interop;
using Draw=System.Drawing;
using Forms=System.Windows.Forms;

namespace MeshShine.WindowsClient {
    internal sealed class DeskBounds {
        public readonly int X,Y,Width,Height;
        public readonly bool Maximized;
        public DeskBounds(int x,int y,int width,int height,bool maximized){
            X=x;Y=y;Width=width;Height=height;Maximized=maximized;
        }
        public bool Valid {get{return X>=-100000&&X<=100000&&Y>=-100000&&Y<=100000&&
            Width>=200&&Width<=16000&&Height>=150&&Height<=16000;}}
        public DeskBounds WithState(bool max){return new DeskBounds(X,Y,Width,Height,max);}
        public string Encode(){return string.Format(CultureInfo.InvariantCulture,"MSW1 {0} {1} {2} {3} {4}",X,Y,Width,Height,Maximized?1:0);}
        public static DeskBounds Decode(string value){
            if(value==null||value.Length>100)return null;
            var a=value.Split(' ');
            int x,y,w,h,m;
            if(a.Length!=6||a[0]!="MSW1"||
                !Int32.TryParse(a[1],NumberStyles.AllowLeadingSign,CultureInfo.InvariantCulture,out x)||
                !Int32.TryParse(a[2],NumberStyles.AllowLeadingSign,CultureInfo.InvariantCulture,out y)||
                !Int32.TryParse(a[3],NumberStyles.None,CultureInfo.InvariantCulture,out w)||
                !Int32.TryParse(a[4],NumberStyles.None,CultureInfo.InvariantCulture,out h)||
                !Int32.TryParse(a[5],NumberStyles.None,CultureInfo.InvariantCulture,out m)||(m!=0&&m!=1))return null;
            var b=new DeskBounds(x,y,w,h,m!=0);return b.Valid?b:null;
        }
        // Prefer the monitor with the largest overlap; if unplugged/off-screen use the primary.
        // All coordinates here are physical pixels, not WPF DIPs, so mixed monitor DPI is safe.
        public DeskBounds Fit(IEnumerable<Draw.Rectangle> areas,Draw.Rectangle primary){
            if(!Valid)return null;
            var old=new Draw.Rectangle(X,Y,Width,Height);
            Draw.Rectangle best=primary;long area=0;
            foreach(var work in areas){
                if(work.Width<200||work.Height<150)continue;
                var overlap=Draw.Rectangle.Intersect(work,old);
                long a=(long)overlap.Width*overlap.Height;
                if(a>area){best=work;area=a;}
            }
            if(best.Width<200||best.Height<150)return null;
            int w=Math.Min(Width,best.Width),h=Math.Min(Height,best.Height);
            int x=area==0?best.Left+(best.Width-w)/2:Math.Max(best.Left,Math.Min(X,best.Right-w));
            int y=area==0?best.Top+(best.Height-h)/2:Math.Max(best.Top,Math.Min(Y,best.Bottom-h));
            var result=new DeskBounds(x,y,w,h,Maximized);return result.Valid?result:null;
        }
    }
    internal interface IPlacementStore {
        DeskBounds Read();
        void Write(DeskBounds b);
    }
    internal sealed class PlacementStore:IPlacementStore{
        readonly string directory;
        public PlacementStore():this(DefaultDirectory()){}
        static string DefaultDirectory(){var local=Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);return !String.IsNullOrWhiteSpace(local)&&Path.IsPathRooted(local)?Path.Combine(local,"MeshShine","Windows"):null;}
        internal PlacementStore(string directory){this.directory=directory;}
        static bool Expected(Exception e){return e is IOException||e is UnauthorizedAccessException||e is SecurityException||
            e is ArgumentException||e is NotSupportedException;}
        string Target(bool create){
            if(String.IsNullOrWhiteSpace(directory)||!Path.IsPathRooted(directory))throw new IOException();var d=Path.GetFullPath(directory);var ancestor=d;
            while(!Directory.Exists(ancestor)){ancestor=Path.GetDirectoryName(ancestor);if(ancestor==null)throw new IOException();}
            if(!SignedOfficialFile.NoReparse(ancestor))throw new IOException();
            if(create)Directory.CreateDirectory(d);
            if(Directory.Exists(d)&&!SignedOfficialFile.NoReparse(d))throw new IOException();
            string file=Path.Combine(d,"window-placement.v1");
            if(File.Exists(file)&&!SignedOfficialFile.NoReparse(file))throw new IOException();
            return file;
        }
        public DeskBounds Read(){
            try{
                var file=Target(false);if(!File.Exists(file))return null;
                byte[] b;
                using(var f=new FileStream(file,FileMode.Open,FileAccess.Read,FileShare.Read)){
                    if(f.Length<1||f.Length>100)return null;
                    b=new byte[(int)f.Length];int offset=0,n;
                    while(offset<b.Length&&(n=f.Read(b,offset,b.Length-offset))>0)offset+=n;
                    if(offset!=b.Length||f.ReadByte()!=-1)return null;
                }
                if(b.Any(x=>x>127))return null;
                return DeskBounds.Decode(Encoding.ASCII.GetString(b));
            }catch(Exception e){if(!Expected(e))throw;return null;}
        }
        public void Write(DeskBounds b){
            if(b==null||!b.Valid)return;
            string temp=null;
            try{
                var file=Target(true);temp=file+"."+Guid.NewGuid().ToString("N")+".tmp";
                using(var f=new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None)){
                    var bytes=Encoding.ASCII.GetBytes(b.Encode());f.Write(bytes,0,bytes.Length);f.Flush(true);
                }
                if(File.Exists(file))File.Replace(temp,file,null);else File.Move(temp,file);
                temp=null;
            }catch(Exception e){if(!Expected(e))throw;}
            finally{if(temp!=null)try{File.Delete(temp);}catch(Exception e){if(!Expected(e))throw;}}
        }
    }
    internal sealed class WindowMemory {
        readonly Window owner;
        readonly IPlacementStore store;
        DeskBounds normal;
        bool loaded,maximized;
        [StructLayout(LayoutKind.Sequential)]struct PixelRect{public int Left,Top,Right,Bottom;}
        [DllImport("user32.dll")]static extern bool GetWindowRect(IntPtr hwnd,out PixelRect rect);
        [DllImport("user32.dll",SetLastError=true)]static extern bool SetWindowPos(IntPtr hwnd,IntPtr after,int x,int y,int width,int height,uint flags);
        public WindowMemory(Window owner,IPlacementStore store){
            this.owner=owner;this.store=store;
            owner.SourceInitialized+=(s,e)=>Restore();
            owner.Loaded+=(s,e)=>{loaded=true;Capture();};
            owner.LocationChanged+=(s,e)=>Capture();
            owner.SizeChanged+=(s,e)=>Capture();
            owner.StateChanged+=(s,e)=>Capture();
        }
        void Restore(){
            var saved=store.Read();if(saved==null)return;
            var primary=Forms.Screen.PrimaryScreen;if(primary==null)return;
            var fitted=saved.Fit(Forms.Screen.AllScreens.Select(x=>x.WorkingArea),primary.WorkingArea);
            if(fitted==null)return;
            var hwnd=new WindowInteropHelper(owner).Handle;
            if(hwnd==IntPtr.Zero)return;
            if(SetWindowPos(hwnd,IntPtr.Zero,fitted.X,fitted.Y,fitted.Width,fitted.Height,0x0014)){
                normal=fitted;maximized=fitted.Maximized;
                if(maximized){
                    if(owner.ShowActivated)owner.WindowState=WindowState.Maximized;
                    else { RoutedEventHandler onLoad=null; onLoad=(s,e)=>{owner.Loaded-=onLoad;owner.WindowState=WindowState.Maximized;};owner.Loaded+=onLoad; }
                }
            }
        }
        void Capture(){
            if(!loaded||!owner.IsVisible)return;
            if(owner.WindowState==WindowState.Minimized)return;
            maximized=owner.WindowState==WindowState.Maximized;
            if(maximized)return;
            var hwnd=new WindowInteropHelper(owner).Handle;PixelRect r;
            if(hwnd==IntPtr.Zero||!GetWindowRect(hwnd,out r))return;
            var b=new DeskBounds(r.Left,r.Top,r.Right-r.Left,r.Bottom-r.Top,false);
            if(b.Valid)normal=b;
        }
        public void Save(){
            Capture();
            if(normal!=null)store.Write(normal.WithState(maximized));
        }
    }
}
