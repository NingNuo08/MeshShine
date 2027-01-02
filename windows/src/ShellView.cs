using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Windows.Threading;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Shell;
using System.Reflection;

namespace MeshShine.WindowsClient {
    // Visual tokens shared conceptually with Android: real black, neutral layers, lime
    // accent and a 4/8 DIP spacing grid. Windows uses its own native frame and density.
    internal sealed class Palette {
        public readonly Brush Background, Chrome, Surface, Card, Line, Fore, Secondary, Muted, Accent, AccentFill, OnAccent, Hover, Zero;
        public readonly bool HighContrast;
        public Palette(bool light):this(light,SystemParameters.HighContrast){}
        internal Palette(bool light,bool highContrast) {
            HighContrast=highContrast;
            if(highContrast){
                Background=SystemColors.WindowBrush;Chrome=SystemColors.ControlBrush;
                Surface=SystemColors.WindowBrush;Card=SystemColors.ControlBrush;Line=SystemColors.WindowTextBrush;
                Fore=SystemColors.WindowTextBrush;Secondary=SystemColors.WindowTextBrush;Muted=SystemColors.WindowTextBrush;
                Accent=SystemColors.WindowTextBrush;AccentFill=SystemColors.HighlightBrush;OnAccent=SystemColors.HighlightTextBrush;
                Hover=SystemColors.ControlBrush;Zero=SystemColors.GrayTextBrush;return;
            }
            Background=B(light?"#FFFFFF":"#000000");Chrome=B(light?"#F3F3F3":"#101010");
            Surface=B(light?"#F7F7F7":"#101010");Card=B(light?"#F0F0F0":"#1B1B1B");
            Line=B(light?"#DADADA":"#252525");Fore=B(light?"#171717":"#F3F3F3");
            Secondary=B(light?"#505050":"#A7A7A7");Muted=B(light?"#5B5B5B":"#929292");
            Accent=B(light?"#475D00":"#C7FF33");AccentFill=B("#C7FF33");OnAccent=B("#090909");
            Hover=B(light?"#EDEDED":"#252525");Zero=B(light?"#B7B7B7":"#343434");
        }
        internal static Brush B(string hex){var x=new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));x.Freeze();return x;}
    }
    internal static class VisualGrid {
        public const double Unit=4, Gap=8, Rail=64, Edge=24, WideDetailMin=980, DetailWidth=304;
        public static int DeviceColumns(double width) {return width>=620?3:width>=400?2:1;}
        public static bool SideDetail(double width) {return width>=WideDetailMin;}
    }
    internal sealed class ShellActions {
        public Action Watch,ToggleConnection,ResumeLogin,RefreshEntry;
        public Action<string,string> Ping,Open,CopyLink,Remove,Add,CopyAddress;
        public Action<bool,bool> Appearance;
        public Action<string,string,bool> ChooseExit;
    }
    internal sealed class SignalMatrix : FrameworkElement {
        readonly Palette p; readonly Words w;
        Snapshot current; TrafficModel history;
        public SignalMatrix(Palette p,Words w) {this.p=p;this.w=w;Height=155;ClipToBounds=true;SnapsToDevicePixels=true;}
        public void Accept(Workspace model) {
            current=model.Current;history=model.Traffic;
            AutomationProperties.SetName(this,w.T("matrix")+" · "+w.T("matrixDetail")+" · "+w.T("missing"));InvalidateVisual();
        }
        protected override void OnRender(DrawingContext d) {
            base.OnRender(d);if(current==null||history==null)return;
            var peers=current.Peers.Where(x=>!x.IsSelf).OrderBy(x=>x.Name,StringComparer.CurrentCultureIgnoreCase).ThenBy(x=>x.Id).Take(6).ToArray();
            var left=Math.Min(128,Math.Max(76,ActualWidth*.23));var width=Math.Max(1,ActualWidth-left);
            var cell=width/20;double row=Math.Max(20,Math.Min(32,(ActualHeight-8)/Math.Max(6,peers.Length)));double dpi=VisualTreeHelper.GetDpi(this).PixelsPerDip;
            if(peers.Length==0){Draw(d,w.T("noPeers"),0,42,ActualWidth,p.Muted,13,dpi);return;}
            var latest=history.Frames.LastOrDefault();
            for(int i=0;i<peers.Length;i++){
                var peer=peers[i];double y=4+row*i;
                Draw(d,String.IsNullOrEmpty(peer.Name)?"—":peer.Name,0,y+2,left-10,p.Secondary,12,dpi);
                d.DrawLine(new Pen(p.Line,.5),new Point(left,y+row-1),new Point(ActualWidth,y+row-1));
                if(latest==null)continue;
                var buckets=new Dictionary<int,double>();
                foreach(var f in history.Frames){
                    double v;if(!f.Values.TryGetValue(peer.Id,out v))continue;
                    double age=latest.At-f.At;if(age<0||age>=60)continue;int idx=19-(int)(age/3);
                    double old;if(!buckets.TryGetValue(idx,out old)||v>old)buckets[idx]=v;
                }
                foreach(var b in buckets){
                    double side=Math.Min(12,Math.Max(2,cell*.55));double x=left+cell*b.Key+(cell-side)/2;
                    double h=b.Value>0?Math.Min(17,side+Math.Log10(1+b.Value)*1.25):side*.55;
                    d.DrawRoundedRectangle(b.Value>0?p.Accent:p.Zero,null,new Rect(x,y+(row-h)/2,side,h),1,1);
                }
            }
        }
        static void Draw(DrawingContext d,string value,double x,double y,double width,Brush color,double size,double dpi){
            var text=new FormattedText(value,CultureInfo.CurrentUICulture,FlowDirection.LeftToRight,new Typeface(new FontFamily("Segoe UI, Microsoft YaHei UI"),FontStyles.Normal,FontWeights.Normal,FontStretches.Normal),size,color,dpi);
            text.MaxTextWidth=Math.Max(1,width);text.MaxLineCount=1;text.Trimming=TextTrimming.CharacterEllipsis;d.DrawText(text,new Point(x,y));
        }
    }
    internal sealed partial class ShellView : Grid {
        public const string BuildVersion="0.4.0-local";
        readonly Workspace model;readonly ShellActions actions;
        public readonly Words Words;public readonly bool Light;readonly Palette p;readonly Style buttonStyle;
        readonly FontFamily uiFont=new FontFamily("Segoe UI, Microsoft YaHei UI");
        readonly Dictionary<string,Button> nav=new Dictionary<string,Button>();
        readonly Dictionary<string,Button> deviceButtons=new Dictionary<string,Button>();
        Grid content;StackPanel page,detail;Panel rows;ScrollViewer pageScroll,detailScroll;
        Border detailBorder,chromeBand,captionPreviewFill;Grid chromeBandGrid;RowDefinition chromeRow;Button detailClose;
        bool detailRequested,captionExtended;string detailScope,detailPeerId;Window frameOwner;
        double returnPageOffset;string returnPageName;
        ScrollViewer retainedPageScroll;
        Button watchButton,connectionButton,loginButton;TextBlock refreshLabel;
        TextBlock heading,stateLabel,onlineNumber,rxNumber,txNumber,versionLabel,notice,matrixCount,exitSummary,loginExplanation;
        Ellipse stateDot;TextBox search;SignalMatrix matrix;TopologyCanvas topology;
        Grid overviewDeck;StackPanel localEntry;string localEntryKey;
        public LocalEntryStatus Entry=new LocalEntryStatus(LocalEntryKind.LegacyReference);public bool EntryChecking;
        string pageName="overview",rowsKey=null,detailKey=null,query="";
        public string CurrentPage {get{return pageName;}}
        public string BusyPeer;public bool BusyAction;public bool Observing;
        public ShellView(Workspace m,ShellActions a,bool light,bool chinese,string initial="overview",bool? highContrastOverride=null) {
            model=m;actions=a;Observing=m.Current.Connected;Light=light;Words=new Words(chinese);p=new Palette(light,highContrastOverride??SystemParameters.HighContrast);
            SetValue(TextElement.FontFamilyProperty,uiFont);SetValue(TextElement.ForegroundProperty,p.Fore);
            Background=Brushes.Transparent;SnapsToDevicePixels=true;UseLayoutRounding=true;buttonStyle=BuildButtonStyle();
            if(!p.HighContrast)Resources[typeof(ScrollBar)]=ScrollStyle();
            // The real OS caption buttons occupy an unpainted strip in the top band.
            chromeRow=new RowDefinition{Height=new GridLength(56)};RowDefinitions.Add(chromeRow);
            RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});
            ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(VisualGrid.Rail)});ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var backdrop=new Border{Background=p.Background};Grid.SetRow(backdrop,1);Grid.SetColumnSpan(backdrop,2);Children.Add(backdrop);
            MakeChromeBand();MakeSidebar();
            var shell=new Grid{Margin=new Thickness(VisualGrid.Edge,16,VisualGrid.Edge,12)};
            // Page identity and controls already live in the unified native title row.
            shell.RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});
            shell.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});
            content=new Grid();content.SizeChanged+=(s,e)=>DockDetail();shell.Children.Add(content);
            var foot=new Grid{Margin=new Thickness(0,12,0,0)};foot.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});foot.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            notice=Wrap("",12,p.Secondary);foot.Children.Add(notice);refreshLabel=Text(Words.T("updated"),11,p.Muted);
            refreshLabel.VerticalAlignment=VerticalAlignment.Bottom;refreshLabel.Margin=new Thickness(10,0,0,0);
            Grid.SetColumn(refreshLabel,1);foot.Children.Add(refreshLabel);Grid.SetRow(foot,1);shell.Children.Add(foot);
            Grid.SetColumn(shell,1);Grid.SetRow(shell,1);Children.Add(shell);
            Navigate(initial,false);
            Loaded+=WhenLoaded;
            Unloaded+=WhenUnloaded;
        }
        void WhenLoaded(object sender,RoutedEventArgs e){
            frameOwner=Window.GetWindow(this);
            if(frameOwner!=null){
                captionPreviewFill.Visibility=Visibility.Collapsed;
                NativeWindowFrame.Apply(frameOwner,this,p);
                frameOwner.SizeChanged+=FrameSizeChanged;
                frameOwner.StateChanged+=FrameStateChanged;
                SystemParameters.StaticPropertyChanged+=SystemMetricChanged;
            }
        }
        void WhenUnloaded(object sender,RoutedEventArgs e){
            if(frameOwner!=null){
                frameOwner.SizeChanged-=FrameSizeChanged;frameOwner.StateChanged-=FrameStateChanged;
                SystemParameters.StaticPropertyChanged-=SystemMetricChanged;frameOwner=null;
            }
        }
        void FrameSizeChanged(object sender,SizeChangedEventArgs e){if(frameOwner!=null)NativeWindowFrame.Refresh(frameOwner,this);}
        void FrameStateChanged(object sender,EventArgs e){if(frameOwner!=null)NativeWindowFrame.Refresh(frameOwner,this);}
        void SystemMetricChanged(object sender,PropertyChangedEventArgs e){
            string name=e.PropertyName;
            if(name!="HighContrast"&&name!="WindowCaptionButtonWidth"&&name!="WindowCaptionButtonHeight"&&
                name!="WindowResizeBorderThickness"&&name!="WindowNonClientFrameThickness"&&name!="IsGlassEnabled")return;
            Dispatcher.BeginInvoke(new Action(()=>{
                if(!IsLoaded||frameOwner==null)return;
                if(p.HighContrast!=SystemParameters.HighContrast){actions.Appearance(Light,Words.Chinese);return;}
                NativeWindowFrame.Apply(frameOwner,this,p);
            }),DispatcherPriority.Background);
        }
        void MakeChromeBand(){
            chromeBandGrid=new Grid{Background=Brushes.Transparent};
            chromeBandGrid.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            chromeBandGrid.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(168)});
            // One app header, painted in the same canvas as the content. The empty
            // native caption reserve is never occupied by app buttons.
            var fill=new Border{Background=p.Background,BorderBrush=p.Line,BorderThickness=new Thickness(0,0,0,1)};
            var inside=new Grid();
            inside.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(VisualGrid.Rail)});
            inside.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            inside.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            inside.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(18)});
            var mark=Logo();mark.Width=28;mark.Height=28;mark.HorizontalAlignment=HorizontalAlignment.Center;
            mark.ToolTip="MeshShine Windows";inside.Children.Add(mark);

            var identity=new Grid{Margin=new Thickness(VisualGrid.Edge,0,12,0),VerticalAlignment=VerticalAlignment.Center};
            identity.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            identity.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            identity.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var brand=Text("MeshShine",14,p.Secondary,FontWeights.Medium);brand.TextTrimming=TextTrimming.None;
            identity.Children.Add(brand);
            var separator=new Border{Width=1,Height=20,Background=p.Line,Margin=new Thickness(14,0,14,0)};
            separator.VerticalAlignment=VerticalAlignment.Center;Grid.SetColumn(separator,1);identity.Children.Add(separator);
            heading=Text("",23,p.Fore,FontWeights.SemiBold);Grid.SetColumn(heading,2);identity.Children.Add(heading);
            Grid.SetColumn(identity,1);inside.Children.Add(identity);

            var controls=new StackPanel{Orientation=Orientation.Horizontal,VerticalAlignment=VerticalAlignment.Center};
            stateDot=new Ellipse{Width=7,Height=7,Fill=p.Muted,VerticalAlignment=VerticalAlignment.Center,Margin=new Thickness(0,0,8,0)};
            controls.Children.Add(stateDot);
            stateLabel=Wrap(Words.T("fresh"),12,p.Secondary);stateLabel.MaxWidth=136;stateLabel.MaxHeight=42;
            stateLabel.Margin=new Thickness(0,0,12,0);controls.Children.Add(stateLabel);
            // Width is content-driven; never truncate a safety-sensitive action label.
            connectionButton=Btn(null,Words.T("connect"),()=>{if(actions.ToggleConnection!=null)actions.ToggleConnection();},true,Double.NaN,34);
            connectionButton.MinWidth=110;connectionButton.Margin=new Thickness(0,0,8,0);
            connectionButton.Visibility=Visibility.Collapsed;controls.Children.Add(connectionButton);
            loginButton=Btn(null,Words.T("resumeLogin"),()=>{if(actions.ResumeLogin!=null)actions.ResumeLogin();},true,Double.NaN,34);
            loginButton.MinWidth=118;loginButton.Margin=new Thickness(0,0,8,0);
            loginButton.Visibility=Visibility.Collapsed;controls.Children.Add(loginButton);
            watchButton=Btn(null,Words.T("watchStart"),()=>actions.Watch(),false,Double.NaN,34);
            watchButton.MinWidth=106;controls.Children.Add(watchButton);
            // Only interactive controls opt into client hit testing in the caption.
            // The brand, title and reserved gaps remain legitimate native drag space.
            WindowChrome.SetIsHitTestVisibleInChrome(connectionButton,true);
            WindowChrome.SetIsHitTestVisibleInChrome(loginButton,true);
            WindowChrome.SetIsHitTestVisibleInChrome(watchButton,true);
            Grid.SetColumn(controls,2);inside.Children.Add(controls);
            fill.Child=inside;chromeBandGrid.Children.Add(fill);

            // Detached Layoutlib-like WPF fixture has no DWM caption. Paint the empty
            // reserved strip neutrally only in that fixture; live DWM retains buttons.
            captionPreviewFill=new Border{Background=p.Background,BorderBrush=p.Line,BorderThickness=new Thickness(0,0,0,1),IsHitTestVisible=false};
            Grid.SetColumn(captionPreviewFill,1);chromeBandGrid.Children.Add(captionPreviewFill);
            chromeBand=new Border{Child=chromeBandGrid,Background=Brushes.Transparent};
            Grid.SetColumnSpan(chromeBand,2);Children.Add(chromeBand);
            ApplyCaptionBand(!p.HighContrast,56,168);
        }
        internal void ApplyCaptionBand(bool extend,double height,double reserve){
            // Native/HC fallback still shows the app header beneath the real OS title.
            // Only extension into the non-client region is disabled.
            captionExtended=extend;
            chromeBand.Visibility=Visibility.Visible;
            chromeRow.Height=new GridLength(extend?height:56);
            chromeBandGrid.ColumnDefinitions[1].Width=new GridLength(extend?reserve:0);
        }
        internal bool CaptionBandVisible {get{return captionExtended;}}
        internal double CaptionBandHeight {get{return captionExtended?chromeRow.Height.Value:0;}}
        internal double CaptionReserve {get{return chromeBandGrid.ColumnDefinitions[1].Width.Value;}}
        static Image Logo(){
            var image=new BitmapImage();image.BeginInit();image.CacheOption=BitmapCacheOption.OnLoad;
            using(var s=Assembly.GetExecutingAssembly().GetManifestResourceStream("MeshShine.logo.png")){image.StreamSource=s;image.EndInit();}
            image.Freeze();return new Image{Source=image,Width=35,Height=35,Stretch=Stretch.Uniform,VerticalAlignment=VerticalAlignment.Center};
        }
        void MakeSidebar(){
            var side=new Border{Background=p.Chrome,BorderBrush=p.Line,BorderThickness=new Thickness(0,0,1,0),Padding=new Thickness(8,16,7,12)};
            var layout=new Grid();layout.RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});layout.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});
            var menu=new StackPanel();foreach(string name in new[]{"overview","devices","topology","services","about"}){
                string id=name;var b=Btn(null,Words.T(name),()=>Navigate(id,true),false,48,48);
                b.Content=Icon(id,p.Secondary,22);b.Padding=new Thickness(0);b.Margin=new Thickness(0,0,0,8);
                b.BorderThickness=new Thickness(0);b.ToolTip=Words.T(id);
                AutomationProperties.SetHelpText(b,Words.T(id));nav[id]=b;menu.Children.Add(b);
            }
            layout.Children.Add(menu);
            side.Child=layout;Grid.SetRow(side,1);Children.Add(side);
        }
        Style ScrollStyle() {
            // Native WPF Track keeps wheel, keyboard, drag and paging behavior.
            // Only its presentation changes; no glossy white default bars.
            string thumb=Light?"#B8B8B8":"#454545",hover=Light?"#757575":"#777777";
            string xaml="<Style xmlns='http://schemas.microsoft.com/winfx/2006/xaml/presentation' xmlns:x='http://schemas.microsoft.com/winfx/2006/xaml' TargetType='{x:Type ScrollBar}'>"
                +"<Setter Property='Width' Value='9'/><Setter Property='Background' Value='Transparent'/>"
                +"<Setter Property='Template'><Setter.Value><ControlTemplate TargetType='{x:Type ScrollBar}'>"
                +"<Grid Background='Transparent'><Track x:Name='PART_Track' Orientation='Vertical' IsDirectionReversed='True' Minimum='{TemplateBinding Minimum}' Maximum='{TemplateBinding Maximum}' Value='{Binding Value, RelativeSource={RelativeSource TemplatedParent}, Mode=TwoWay}' ViewportSize='{TemplateBinding ViewportSize}'>"
                +"<Track.DecreaseRepeatButton><RepeatButton Command='ScrollBar.PageUpCommand' Focusable='False' Opacity='0'/></Track.DecreaseRepeatButton>"
                +"<Track.Thumb><Thumb MinHeight='22'><Thumb.Template><ControlTemplate TargetType='{x:Type Thumb}'><Border x:Name='Handle' Margin='2,0' CornerRadius='2' Background='"+thumb+"'/><ControlTemplate.Triggers><Trigger Property='IsMouseOver' Value='True'><Setter TargetName='Handle' Property='Background' Value='"+hover+"'/></Trigger></ControlTemplate.Triggers></ControlTemplate></Thumb.Template></Thumb></Track.Thumb>"
                +"<Track.IncreaseRepeatButton><RepeatButton Command='ScrollBar.PageDownCommand' Focusable='False' Opacity='0'/></Track.IncreaseRepeatButton></Track></Grid></ControlTemplate></Setter.Value></Setter></Style>";
            return (Style)System.Windows.Markup.XamlReader.Parse(xaml);
        }

        Style BuildButtonStyle(){
            var style=new Style(typeof(Button));
            style.Setters.Add(new Setter(Control.FontFamilyProperty,uiFont));style.Setters.Add(new Setter(Control.FontSizeProperty,13.0));style.Setters.Add(new Setter(Control.FontWeightProperty,FontWeights.Medium));
            style.Setters.Add(new Setter(Control.PaddingProperty,new Thickness(11,4,11,4)));style.Setters.Add(new Setter(Control.BorderThicknessProperty,new Thickness(1)));style.Setters.Add(new Setter(Control.CursorProperty,Cursors.Hand));
            style.Setters.Add(new Setter(Control.HorizontalContentAlignmentProperty,HorizontalAlignment.Center));style.Setters.Add(new Setter(Control.VerticalContentAlignmentProperty,VerticalAlignment.Center));
            var t=new ControlTemplate(typeof(Button));var border=new FrameworkElementFactory(typeof(Border),"Body");
            border.SetValue(Border.CornerRadiusProperty,new CornerRadius(6));border.SetValue(Border.BackgroundProperty,new TemplateBindingExtension(Control.BackgroundProperty));border.SetValue(Border.BorderBrushProperty,new TemplateBindingExtension(Control.BorderBrushProperty));border.SetValue(Border.BorderThicknessProperty,new TemplateBindingExtension(Control.BorderThicknessProperty));
            var presenter=new FrameworkElementFactory(typeof(ContentPresenter));presenter.SetValue(ContentPresenter.HorizontalAlignmentProperty,new TemplateBindingExtension(Control.HorizontalContentAlignmentProperty));presenter.SetValue(ContentPresenter.VerticalAlignmentProperty,new TemplateBindingExtension(Control.VerticalContentAlignmentProperty));presenter.SetValue(ContentPresenter.MarginProperty,new TemplateBindingExtension(Control.PaddingProperty));presenter.SetValue(ContentPresenter.RecognizesAccessKeyProperty,true);
            border.AppendChild(presenter);t.VisualTree=border;
            foreach(var trigger in new[]{new Trigger{Property=UIElement.IsMouseOverProperty,Value=true},new Trigger{Property=ButtonBase.IsPressedProperty,Value=true},new Trigger{Property=UIElement.IsEnabledProperty,Value=false}}){
                trigger.Setters.Add(new Setter(UIElement.OpacityProperty,p.HighContrast?1.0:trigger.Property==UIElement.IsEnabledProperty ? .48 : trigger.Property==ButtonBase.IsPressedProperty ? .62 : .83,"Body"));t.Triggers.Add(trigger);}
            var focus=new Trigger{Property=UIElement.IsKeyboardFocusedProperty,Value=true};focus.Setters.Add(new Setter(Border.BorderBrushProperty,p.Accent,"Body"));focus.Setters.Add(new Setter(Border.BorderThicknessProperty,new Thickness(p.HighContrast?2:1),"Body"));t.Triggers.Add(focus);style.Setters.Add(new Setter(Control.TemplateProperty,t));return style;
        }
        FrameworkElement Icon(string name,Brush brush,double size=17){
            string path;switch(name){
                case "overview":path="M2,9 L2,2 9,2 9,9 Z M12,2 L19,2 19,9 12,9 Z M2,12 L9,12 9,19 2,19 Z M12,12 L19,12 19,19 12,19 Z";break;
                case "devices":case "Windows":case "macOS":case "Linux":path="M1.5,3 L19,3 19,15 1.5,15 Z M7,18 L13.5,18 M10.25,15 L10.25,18";break;
                case "topology":path="M10,5 L10,8 M7.5,10 L4.5,8 M12.5,10 L15.5,8 M10,13 L10,16 M7.5,10.5 A2.5,2.5 0 1 0 12.5,10.5 A2.5,2.5 0 1 0 7.5,10.5 M7.5,2.5 A2.5,2.5 0 1 0 12.5,2.5 A2.5,2.5 0 1 0 7.5,2.5 M0.5,7 A2.5,2.5 0 1 0 5.5,7 A2.5,2.5 0 1 0 0.5,7 M14.5,7 A2.5,2.5 0 1 0 19.5,7 A2.5,2.5 0 1 0 14.5,7 M7.5,18.5 A2.5,2.5 0 1 0 12.5,18.5 A2.5,2.5 0 1 0 7.5,18.5";break;
                case "services":path="M9,4 L12,1.5 17,1.5 19,3.5 19,8.5 15,12 M11,16 L8,19 3,19 1,17 1,12 5,8 M7,13 L13,7";break;
                case "about":path="M3,2 L18,2 18,19 3,19 Z M6,6 L15,6 M6,10 L15,10 M6,14 L12,14";break;
                case "refresh":path="M17,6 A8,8 0 1 0 18,12 M17,1 L17,7 11,7";break;
                case "search":path="M12,12 A6,6 0 1 0 3,4 A6,6 0 1 0 12,12 M12,12 L19,19";break;
                case "copy":path="M6,6 L19,6 19,19 6,19 Z M3,14 L1,14 1,1 14,1 14,3";break;
                case "Android":case "iOS":path="M6,1 L15,1 15,19 6,19 Z M9,16 L12,16";break;
                default:path="M10,1 L19,6 19,14 10,19 1,14 1,6 Z M1,6 L10,11 19,6 M10,11 L10,19";break;
            }
            return new Path{Data=Geometry.Parse(path),Stroke=brush,StrokeThickness=1.5,StrokeStartLineCap=PenLineCap.Round,StrokeEndLineCap=PenLineCap.Round,StrokeLineJoin=PenLineJoin.Round,Stretch=Stretch.Uniform,Width=size,Height=size};
        }
        TextBlock Text(string value,double size,Brush color,FontWeight? weight=null){return new TextBlock{Text=value,FontFamily=uiFont,FontSize=size,Foreground=color,FontWeight=weight??FontWeights.Normal,TextTrimming=TextTrimming.CharacterEllipsis,VerticalAlignment=VerticalAlignment.Center};}
        TextBlock Wrap(string value,double size,Brush color){var x=Text(value,size,color);x.TextWrapping=TextWrapping.Wrap;x.TextTrimming=TextTrimming.None;return x;}
        Button Btn(string icon,string label,Action click,bool primary=false,double width=Double.NaN,double height=36){
            var b=new Button{Style=buttonStyle,Width=width,MinHeight=height,Foreground=primary?p.OnAccent:p.Fore,Background=primary?p.AccentFill:p.Surface,BorderBrush=primary?p.AccentFill:p.Line};
            if(icon==null)b.Content=label;else{var panel=new StackPanel{Orientation=Orientation.Horizontal,VerticalAlignment=VerticalAlignment.Center};var i=Icon(icon,b.Foreground);i.Margin=new Thickness(0,0,8,0);panel.Children.Add(i);panel.Children.Add(Text(label,13,b.Foreground,FontWeights.Medium));b.Content=panel;}
            AutomationProperties.SetName(b,label);b.Click+=(s,e)=>click();return b;
        }
        Border Rule(Thickness? margin=null){return new Border{Height=1,Background=p.Line,Margin=margin??new Thickness(0,14,0,14)};}
        TextBlock Section(string title,Thickness? margin=null){var v=Text(title,17,p.Fore,FontWeights.SemiBold);v.Margin=margin??new Thickness(0,0,0,12);return v;}
        public void Notify(string message){notice.Text=message??"";}
        public void ClearNotice(string text){if(notice.Text==text)notice.Text="";}
        public void ResetSearch(){query="";if(search!=null)search.Text="";rowsKey=detailKey=null;}
        public void Navigate(string destination,bool animate){
            if(!nav.ContainsKey(destination))destination="overview";
            if(destination!=pageName||detailRequested){detailRequested=false;detailScope=null;detailPeerId=null;ClearReturnPage();}
            pageName=destination;heading.Text=Words.T(destination);heading.ToolTip=heading.Text;
            foreach(var pair in nav){
                bool selected=pair.Key==destination;pair.Value.Background=selected?(p.HighContrast?p.AccentFill:p.Hover):p.Chrome;
                pair.Value.Foreground=selected?(p.HighContrast?p.OnAccent:p.Accent):p.Secondary;
                pair.Value.Content=Icon(pair.Key,pair.Value.Foreground,22);
            }
            if(topology!=null)topology.StopPulse();topology=null;
            content.Children.Clear();content.ColumnDefinitions.Clear();content.RowDefinitions.Clear();deviceButtons.Clear();detailClose=null;
            rows=null;detail=null;detailBorder=null;detailScroll=null;matrix=null;overviewDeck=null;localEntry=null;localEntryKey=null;onlineNumber=rxNumber=txNumber=versionLabel=matrixCount=exitSummary=loginExplanation=null;search=null;rowsKey=detailKey=null;
            content.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            content.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(0)});
            content.RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});
            content.RowDefinitions.Add(new RowDefinition{Height=new GridLength(0)});
            page=new StackPanel();pageScroll=new ScrollViewer{Content=page,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled};
            content.Children.Add(pageScroll);
            if(destination!="about"){
                detail=new StackPanel();detailScroll=new ScrollViewer{Content=detail,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled};
                detailBorder=new Border{Background=p.Surface,BorderBrush=p.Line,CornerRadius=new CornerRadius(12),Child=detailScroll,Visibility=Visibility.Collapsed};
                content.Children.Add(detailBorder);
            }
            switch(destination){case "overview":BuildOverview();break;case "devices":BuildDevices();break;case "topology":BuildTopology();break;case "services":BuildServices();break;default:BuildAbout();break;}
            Update();DockDetail();if(animate&&!p.HighContrast&&SystemParameters.ClientAreaAnimation){var a=new DoubleAnimation(.83,1,TimeSpan.FromMilliseconds(145)){EasingFunction=new CubicEase{EasingMode=EasingMode.EaseOut}};content.BeginAnimation(UIElement.OpacityProperty,a,HandoffBehavior.SnapshotAndReplace);}else content.BeginAnimation(UIElement.OpacityProperty,null);
        }

        internal bool DetailOpen {get{return detailBorder!=null&&detailBorder.Visibility==Visibility.Visible;}}
        internal bool DetailAtSide {get{return DetailOpen&&Grid.GetColumn(detailBorder)==1;}}
        internal bool DetailReplacesPage {get{return DetailOpen&&!DetailAtSide&&pageScroll!=null&&pageScroll.Visibility==Visibility.Collapsed;}}
        void ClearReturnPage(){retainedPageScroll=null;returnPageName=null;returnPageOffset=0;}
        void RestorePageScroll(){
            if(retainedPageScroll==pageScroll&&returnPageName==pageName){
                double offset=returnPageOffset;var restore=pageScroll;ClearReturnPage();
                restore.ScrollToVerticalOffset(offset);
                Dispatcher.BeginInvoke(new Action(()=>{if(restore==pageScroll&&restore.Visibility==Visibility.Visible)restore.ScrollToVerticalOffset(offset);}),DispatcherPriority.Loaded);
            }else ClearReturnPage();
        }
        void OpenDetail(string id){
            model.Selected=id;detailRequested=true;detailScope=model.Current.Scope;detailPeerId=id;
            rowsKey=detailKey=null;DockDetail();UpdateRows();UpdateDetail();if(topology!=null)topology.Accept(model,model.Selected);
            if(detailClose!=null&&detailClose.IsVisible)detailClose.Focus();
        }
        void CloseDetail(){
            detailRequested=false;detailScope=null;detailPeerId=null;rowsKey=null;DockDetail();UpdateRows();UpdateDetail();if(topology!=null)topology.Accept(model,null);
            Button target;
            if(model.Selected==null||!deviceButtons.TryGetValue(model.Selected,out target))
                nav.TryGetValue(pageName,out target);
            if(target!=null){
                target.Focus();
                var restoreTarget=target;
                Dispatcher.BeginInvoke(new Action(()=>{if(!DetailOpen&&restoreTarget.IsVisible)restoreTarget.Focus();}),DispatcherPriority.Input);
            }
        }
        protected override void OnPreviewKeyDown(KeyEventArgs e){
            base.OnPreviewKeyDown(e);
            if(!e.Handled&&e.Key==Key.Escape&&DetailOpen){CloseDetail();e.Handled=true;}
        }
        void DockDetail(){
            if(content==null||content.ColumnDefinitions.Count<2||content.RowDefinitions.Count<2||page==null)return;
            bool lostFocus=false;
            if(detailRequested&&(detailScope!=model.Current.Scope||detailPeerId!=model.Selected||model.SelectedPeer==null||!model.Current.Connected)){
                lostFocus=detailBorder!=null&&detailBorder.IsKeyboardFocusWithin;
                detailRequested=false;detailScope=null;detailPeerId=null;ClearReturnPage();
            }
            bool present=detailBorder!=null&&detailRequested&&model.SelectedPeer!=null&&model.Current.Connected;
            bool side=present&&VisualGrid.SideDetail(content.ActualWidth);
            content.ColumnDefinitions[1].Width=new GridLength(side?VisualGrid.DetailWidth:0);
            content.RowDefinitions[1].Height=new GridLength(0);
            bool replace=present&&!side;
            if(replace){
                if(pageScroll.Visibility!=Visibility.Collapsed){
                    retainedPageScroll=pageScroll;returnPageName=pageName;returnPageOffset=pageScroll.VerticalOffset;
                }
                pageScroll.Visibility=Visibility.Collapsed;
            }else if(pageScroll.Visibility==Visibility.Collapsed){
                pageScroll.Visibility=Visibility.Visible;RestorePageScroll();
            }
            page.Margin=side?new Thickness(0,0,12,0):new Thickness(0);
            if(!present){
                if(detailBorder!=null)detailBorder.Visibility=Visibility.Collapsed;
                Button target;if(lostFocus&&nav.TryGetValue(pageName,out target))target.Focus();
                return;
            }
            detailBorder.Visibility=Visibility.Visible;Grid.SetColumn(detailBorder,side?1:0);Grid.SetRow(detailBorder,0);
            detailBorder.Margin=side?new Thickness(8,0,0,0):new Thickness(0);
            detailBorder.BorderThickness=side?new Thickness(1):new Thickness(0);
            detailBorder.Background=side?p.Surface:p.Background;
            detail.Margin=side?new Thickness(16,16,16,8):new Thickness(4,4,12,8);
        }
    }
}
