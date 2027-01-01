using System;
using System.Collections.Generic;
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
using System.Reflection;

namespace MeshShine.WindowsClient {
    internal sealed class Palette {
        public readonly Brush Background, Surface, Line, Fore, Secondary, Muted, Accent, AccentFill, OnAccent, Hover, Zero;
        public Palette(bool light) {
            Background=B(light?"#FFFFFF":"#000000"); Surface=B(light?"#F7F7F7":"#0B0B0B");
            Line=B(light?"#DADADA":"#252525"); Fore=B(light?"#161616":"#F7F7F7"); Secondary=B(light?"#4A4A4A":"#B4B4B4");
            Muted=B(light?"#5B5B5B":"#999999"); Accent=B(light?"#405B00":"#C7FF33"); AccentFill=B("#C7FF33"); OnAccent=B("#090909");
            Hover=B(light?"#EDEDED":"#191919"); Zero=B(light?"#B7B7B7":"#343434");
        }
        internal static Brush B(string hex) { var x=new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex)); x.Freeze(); return x; }
    }
    internal sealed class ShellActions {
        public Action Watch,ToggleConnection;
        public Action<string,string> Ping,Open,CopyLink,Remove,Add,CopyAddress;
        public Action<bool,bool> Appearance;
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
            var cell=width/20;const double row=25;double dpi=VisualTreeHelper.GetDpi(this).PixelsPerDip;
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
        public const string BuildVersion="0.3.0";
        readonly Workspace model;readonly ShellActions actions;
        public readonly Words Words;public readonly bool Light;readonly Palette p;readonly Style buttonStyle;
        readonly FontFamily uiFont=new FontFamily("Segoe UI, Microsoft YaHei UI");
        readonly Dictionary<string,Button> nav=new Dictionary<string,Button>();
        Grid content;StackPanel page,detail,rows;ScrollViewer pageScroll,detailScroll;
        Button watchButton,connectionButton;TextBlock refreshLabel;
        TextBlock heading,stateLabel,onlineNumber,rxNumber,txNumber,versionLabel,notice,matrixCount,exitSummary;
        Ellipse stateDot;TextBox search;SignalMatrix matrix;
        string pageName="overview",rowsKey=null,detailKey=null,query="";
        public string CurrentPage {get{return pageName;}}
        public string BusyPeer;public bool BusyAction;public bool Observing;
        public ShellView(Workspace m,ShellActions a,bool light,bool chinese,string initial="overview") {
            model=m;actions=a;Observing=m.Current.Connected;Light=light;Words=new Words(chinese);p=new Palette(light);
            SetValue(TextElement.FontFamilyProperty,uiFont);SetValue(TextElement.ForegroundProperty,p.Fore);
            Background=p.Background;SnapsToDevicePixels=true;UseLayoutRounding=true;buttonStyle=BuildButtonStyle();Resources[typeof(ScrollBar)]=ScrollStyle();
            ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(172)});ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            MakeSidebar();
            var shell=new Grid{Margin=new Thickness(28,18,28,14)};
            shell.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});shell.RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});shell.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});
            var head=new Grid{Margin=new Thickness(0,1,0,22)};head.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});head.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            var labels=new StackPanel();var kicker=Text(Words.T("workspace"),11,p.Muted,FontWeights.SemiBold);kicker.Margin=new Thickness(0,0,0,5);labels.Children.Add(kicker);heading=Text("",27,p.Fore,FontWeights.SemiBold);labels.Children.Add(heading);head.Children.Add(labels);
            var controls=new StackPanel{Orientation=Orientation.Horizontal,VerticalAlignment=VerticalAlignment.Center};
            stateDot=new Ellipse{Width=7,Height=7,Fill=p.Muted,VerticalAlignment=VerticalAlignment.Center,Margin=new Thickness(0,0,9,0)};controls.Children.Add(stateDot);
            stateLabel=Wrap(Words.T("fresh"),12,p.Secondary);stateLabel.MaxWidth=205;stateLabel.Margin=new Thickness(0,0,13,0);controls.Children.Add(stateLabel);
            connectionButton=Btn(null,Words.T("connect"),()=>{if(actions.ToggleConnection!=null)actions.ToggleConnection();},true,100,34);
            connectionButton.Margin=new Thickness(0,0,10,0);connectionButton.Visibility=Visibility.Collapsed;controls.Children.Add(connectionButton);
            watchButton=Btn(null,Words.T("watchStart"),()=>actions.Watch(),false,127,34);controls.Children.Add(watchButton);Grid.SetColumn(controls,1);head.Children.Add(controls);shell.Children.Add(head);
            content=new Grid();Grid.SetRow(content,1);shell.Children.Add(content);
            var foot=new Grid{Margin=new Thickness(0,12,0,0)};foot.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});foot.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            notice=Wrap("",12,p.Secondary);foot.Children.Add(notice);refreshLabel=Text(Words.T("updated"),11,p.Muted);Grid.SetColumn(refreshLabel,1);foot.Children.Add(refreshLabel);Grid.SetRow(foot,2);shell.Children.Add(foot);Grid.SetColumn(shell,1);Children.Add(shell);
            Navigate(initial,false);
        }
        static Image Logo(){
            var image=new BitmapImage();image.BeginInit();image.CacheOption=BitmapCacheOption.OnLoad;
            using(var s=Assembly.GetExecutingAssembly().GetManifestResourceStream("MeshShine.logo.png")){image.StreamSource=s;image.EndInit();}
            image.Freeze();return new Image{Source=image,Width=35,Height=35,Stretch=Stretch.Uniform,VerticalAlignment=VerticalAlignment.Center};
        }
        void MakeSidebar(){
            var side=new Border{Background=p.Surface,BorderBrush=p.Line,BorderThickness=new Thickness(0,0,1,0),Padding=new Thickness(15,20,15,15)};
            var layout=new Grid();layout.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});layout.RowDefinitions.Add(new RowDefinition{Height=new GridLength(1,GridUnitType.Star)});layout.RowDefinitions.Add(new RowDefinition{Height=GridLength.Auto});
            var brand=new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,0,0,38)};brand.Children.Add(Logo());var brandText=new StackPanel{Margin=new Thickness(9,0,0,0),VerticalAlignment=VerticalAlignment.Center};
            brandText.Children.Add(Text("MeshShine",16,p.Fore,FontWeights.SemiBold));brandText.Children.Add(Text("WINDOWS",10,p.Muted,FontWeights.SemiBold));brand.Children.Add(brandText);layout.Children.Add(brand);
            var menu=new StackPanel();foreach(string name in new[]{"overview","devices","services","about"}){string id=name;var b=Btn(id,Words.T(name),()=>Navigate(id,true),false,Double.NaN,46);b.HorizontalContentAlignment=HorizontalAlignment.Left;b.Margin=new Thickness(0,0,0,5);b.BorderThickness=new Thickness(0);b.Padding=new Thickness(12,0,7,0);nav[id]=b;menu.Children.Add(b);}
            Grid.SetRow(menu,1);layout.Children.Add(menu);var footer=new StackPanel();footer.Children.Add(Text(Words.T("manualControl"),10,p.Muted,FontWeights.SemiBold));footer.Children.Add(Text("v"+BuildVersion,12,p.Secondary));Grid.SetRow(footer,2);layout.Children.Add(footer);side.Child=layout;Children.Add(side);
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
                trigger.Setters.Add(new Setter(UIElement.OpacityProperty,trigger.Property==UIElement.IsEnabledProperty ? .48 : trigger.Property==ButtonBase.IsPressedProperty ? .62 : .83,"Body"));t.Triggers.Add(trigger);}
            var focus=new Trigger{Property=UIElement.IsKeyboardFocusedProperty,Value=true};focus.Setters.Add(new Setter(Border.BorderBrushProperty,p.Accent,"Body"));focus.Setters.Add(new Setter(Border.BorderThicknessProperty,new Thickness(1),"Body"));t.Triggers.Add(focus);style.Setters.Add(new Setter(Control.TemplateProperty,t));return style;
        }
        FrameworkElement Icon(string name,Brush brush,double size=17){
            string path;switch(name){
                case "overview":path="M2,9 L2,2 9,2 9,9 Z M12,2 L19,2 19,9 12,9 Z M2,12 L9,12 9,19 2,19 Z M12,12 L19,12 19,19 12,19 Z";break;
                case "devices":case "Windows":case "macOS":case "Linux":path="M1.5,3 L19,3 19,15 1.5,15 Z M7,18 L13.5,18 M10.25,15 L10.25,18";break;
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
            if(!nav.ContainsKey(destination))destination="overview";pageName=destination;heading.Text=Words.T(destination);
            foreach(var pair in nav){bool selected=pair.Key==destination;pair.Value.Background=selected?p.Hover:p.Surface;pair.Value.Foreground=selected?p.Accent:p.Secondary;
                var panel=(StackPanel)pair.Value.Content;panel.Children.Clear();var icon=Icon(pair.Key,pair.Value.Foreground);icon.Margin=new Thickness(0,0,9,0);panel.Children.Add(icon);panel.Children.Add(Text(Words.T(pair.Key),13,pair.Value.Foreground,selected?FontWeights.SemiBold:FontWeights.Medium));}
            content.Children.Clear();content.ColumnDefinitions.Clear();rows=detail=null;matrix=null;onlineNumber=rxNumber=txNumber=versionLabel=matrixCount=exitSummary=null;search=null;rowsKey=detailKey=null;
            content.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});if(destination!="about")content.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(275)});
            page=new StackPanel{Margin=new Thickness(0,0,destination=="about"?0:25,0)};pageScroll=new ScrollViewer{Content=page,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled};content.Children.Add(pageScroll);
            if(destination!="about"){detail=new StackPanel{Margin=new Thickness(20,0,0,0)};detailScroll=new ScrollViewer{Content=detail,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled};var border=new Border{BorderBrush=p.Line,BorderThickness=new Thickness(1,0,0,0),Child=detailScroll};Grid.SetColumn(border,1);content.Children.Add(border);}
            switch(destination){case "overview":BuildOverview();break;case "devices":BuildDevices();break;case "services":BuildServices();break;default:BuildAbout();break;}
            Update();if(animate&&SystemParameters.ClientAreaAnimation){var a=new DoubleAnimation(.83,1,TimeSpan.FromMilliseconds(145)){EasingFunction=new CubicEase{EasingMode=EasingMode.EaseOut}};content.BeginAnimation(UIElement.OpacityProperty,a,HandoffBehavior.SnapshotAndReplace);}else content.BeginAnimation(UIElement.OpacityProperty,null);
        }
    }
}
