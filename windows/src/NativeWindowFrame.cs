using System;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Shell;

namespace MeshShine.WindowsClient {
    // Extend the existing WPF client into the caption. The operating system keeps
    // the actual minimize/maximize/restore/close controls and all non-client hit tests.
    // No custom mouse hook, DragMove override, pseudo Snap UI, region, or window bounds math.
    internal static class NativeWindowFrame {
        const int CaptionButtonsBounds=5, CaptionColor=35, CaptionTextColor=36;
        const int OsDefaultColor=unchecked((int)0xffffffff);
        [StructLayout(LayoutKind.Sequential)]
        struct RectPixels {public int Left,Top,Right,Bottom;}
        [DllImport("dwmapi.dll")] static extern int DwmIsCompositionEnabled([MarshalAs(UnmanagedType.Bool)]out bool enabled);
        [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(IntPtr hwnd,int attr,out RectPixels value,int size);
        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd,int attr,ref int value,int size);
        internal static bool CanExtend(bool highContrast,bool composition){return !highContrast&&composition;}
        static bool Composition(){
            try{bool value;return DwmIsCompositionEnabled(out value)==0&&value;}
            catch(DllNotFoundException){return false;}catch(EntryPointNotFoundException){return false;}
        }
        static double BandHeight(Thickness resize){
            return Math.Max(56,Math.Ceiling(SystemParameters.WindowCaptionButtonHeight+resize.Top+4));
        }
        static int ColorRef(Brush brush){
            var solid=brush as SolidColorBrush;if(solid==null)return OsDefaultColor;
            var c=solid.Color;return c.R|(c.G<<8)|(c.B<<16);
        }
        static void CaptionColors(Window w,int color,int text){
            try{
                var h=new WindowInteropHelper(w).Handle;if(h==IntPtr.Zero)return;
                // Win11 supports these colors; older versions leave the system defaults.
                DwmSetWindowAttribute(h,CaptionColor,ref color,sizeof(int));
                DwmSetWindowAttribute(h,CaptionTextColor,ref text,sizeof(int));
            }catch(DllNotFoundException){}catch(EntryPointNotFoundException){}
        }
        internal static void Apply(Window owner,ShellView shell,Palette palette){
            if(!CanExtend(palette.HighContrast,Composition())){
                WindowChrome.SetWindowChrome(owner,null);owner.Background=palette.Background;
                CaptionColors(owner,OsDefaultColor,OsDefaultColor);shell.ApplyCaptionBand(false,0,0);return;
            }
            try{
                var resize=SystemParameters.WindowResizeBorderThickness;
                double band=BandHeight(resize);
                var chrome=WindowChrome.GetWindowChrome(owner);
                if(chrome==null){
                    chrome=new WindowChrome{ResizeBorderThickness=resize,
                        CaptionHeight=Math.Max(0,band-resize.Top),
                        GlassFrameThickness=new Thickness(0,band,0,0),
                        UseAeroCaptionButtons=true,CornerRadius=new CornerRadius(0),
                        NonClientFrameEdges=NonClientFrameEdges.None};
                    WindowChrome.SetWindowChrome(owner,chrome);
                }
                owner.Background=Brushes.Transparent;
                CaptionColors(owner,ColorRef(palette.Background),ColorRef(palette.Fore));
                Refresh(owner,shell);
            }catch(InvalidOperationException){
                // Unsupported template/DWM combinations must never strand a borderless window.
                WindowChrome.SetWindowChrome(owner,null);owner.Background=palette.Background;
                CaptionColors(owner,OsDefaultColor,OsDefaultColor);shell.ApplyCaptionBand(false,0,0);
            }catch(ArgumentException){
                WindowChrome.SetWindowChrome(owner,null);owner.Background=palette.Background;
                CaptionColors(owner,OsDefaultColor,OsDefaultColor);shell.ApplyCaptionBand(false,0,0);
            }
        }
        internal static void Refresh(Window owner,ShellView shell){
            var chrome=WindowChrome.GetWindowChrome(owner);if(chrome==null)return;
            var resize=SystemParameters.WindowResizeBorderThickness;double band=BandHeight(resize);
            if(chrome.ResizeBorderThickness!=resize)chrome.ResizeBorderThickness=resize;
            double caption=Math.Max(0,band-resize.Top);
            if(chrome.CaptionHeight!=caption)chrome.CaptionHeight=caption;
            var glass=new Thickness(0,band,0,0);
            if(chrome.GlassFrameThickness!=glass)chrome.GlassFrameThickness=glass;
            double reserve=Math.Max(168,SystemParameters.WindowCaptionButtonWidth*3+16);
            if(owner.WindowState!=WindowState.Minimized){
                try{
                    var hwnd=new WindowInteropHelper(owner).Handle;
                    var source=PresentationSource.FromVisual(shell);
                    RectPixels pixels;
                    if(hwnd!=IntPtr.Zero&&source!=null&&source.CompositionTarget!=null&&
                        DwmGetWindowAttribute(hwnd,CaptionButtonsBounds,out pixels,Marshal.SizeOf(typeof(RectPixels)))==0&&pixels.Right>pixels.Left){
                        double dip=source.CompositionTarget.TransformFromDevice.Transform(new Vector(pixels.Right-pixels.Left,0)).X;
                        if(dip>0&&dip<owner.ActualWidth/2)reserve=Math.Max(reserve,Math.Ceiling(dip)+16);
                    }
                }catch(DllNotFoundException){}catch(EntryPointNotFoundException){}
            }
            // The reserved strip has no painted or clickable WPF controls. Native DWM
            // buttons receive their normal non-client hit tests including Win11 snap where supported.
            if(!shell.CaptionBandVisible||shell.CaptionBandHeight!=band||shell.CaptionReserve!=reserve)
                shell.ApplyCaptionBand(true,band,reserve);
        }
    }
}
