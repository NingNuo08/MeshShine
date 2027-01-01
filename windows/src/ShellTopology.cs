using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;

namespace MeshShine.WindowsClient {
    // A local observation, never a claimed network-wide adjacency. An unavailable/offline node
    // may still be shown as a device, but cannot produce an edge or activity marker.
    internal static class TopologyEvidence {
        public static string Link(Peer peer) {
            if(peer==null||peer.IsSelf||peer.Online!=true)return null;
            switch(peer.Path){case "direct":case "peer-relay":case "derp":return peer.Path;default:return null;}
        }
        public static List<Peer> Remotes(Snapshot current) {
            if(current==null||!current.Connected||current.Peers.Count(x=>x.IsSelf)!=1)return new List<Peer>();
            return current.Peers.Where(x=>!x.IsSelf&&!String.IsNullOrEmpty(x.Id))
                .GroupBy(x=>x.Id).Where(x=>x.Count()==1).Select(x=>x.First())
                .OrderBy(x=>x.Name,StringComparer.CurrentCultureIgnoreCase).ThenBy(x=>x.Id,StringComparer.Ordinal).ToList();
        }
        public static HashSet<string> Activity(Snapshot previous,Snapshot current,Signal sample) {
            var result=new HashSet<string>(StringComparer.Ordinal);
            if(previous==null||current==null||sample==null||!previous.Connected||!current.Connected||
                previous.Scope!=current.Scope||previous.Epoch!=current.Epoch)return result;
            var before=Remotes(previous).ToDictionary(x=>x.Id);
            foreach(var peer in Remotes(current)) {
                Peer old;double value;string link=Link(peer);
                if(link!=null&&before.TryGetValue(peer.Id,out old)&&old.Epoch==peer.Epoch&&Link(old)==link&&
                    sample.Values.TryGetValue(peer.Id,out value)&&value>0&&!Double.IsNaN(value)&&!Double.IsInfinity(value))result.Add(peer.Id);
            }
            return result;
        }
        // Equal-angular slot selection on a 3x3 perimeter. Fixed sizes and gutters preserve
        // full-size keyboard targets rather than shrinking the whole app to fit a small window.
        public static List<Point> Slots(int count) {
            var ring=new[]{new Point(1,0),new Point(2,0),new Point(2,1),new Point(2,2),new Point(1,2),new Point(0,2),new Point(0,1),new Point(0,0)};
            if(count==1)return new List<Point>{ring[2]};
            if(count==2)return new List<Point>{ring[6],ring[2]};
            if(count==3)return new List<Point>{ring[0],ring[2],ring[6]};
            if(count==4)return new List<Point>{ring[0],ring[2],ring[4],ring[6]};
            return Enumerable.Range(0,Math.Min(8,count)).Select(i=>ring[(i*8)/Math.Min(8,count)]).ToList();
        }
    }
    internal sealed class TopologyEdge {
        public string Id,Kind;public Point A,B;
    }
    internal sealed class TopologyDiagram : FrameworkElement {
        readonly Palette p;
        public List<TopologyEdge> Edges=new List<TopologyEdge>();
        public HashSet<string> Active=new HashSet<string>();public double Phase;
        public TopologyDiagram(Palette p){this.p=p;IsHitTestVisible=false;ClipToBounds=true;}
        internal Pen PenFor(string kind){
            var pen=new Pen(kind=="direct"?p.Accent:p.Secondary,kind=="direct"?1.45:1.35);
            pen.StartLineCap=pen.EndLineCap=PenLineCap.Round;
            if(kind=="peer-relay")pen.DashStyle=new DashStyle(new[]{4.0,3.0},0);
            if(kind=="derp")pen.DashStyle=new DashStyle(new[]{1.0,3.0},0);
            return pen;
        }
        protected override void OnRender(DrawingContext d){
            base.OnRender(d);
            if(!p.HighContrast){d.PushOpacity(.52);for(double y=12;y<ActualHeight;y+=20)for(double x=12;x<ActualWidth;x+=20)d.DrawEllipse(p.Zero,null,new Point(x,y),.85,.85);d.Pop();}
            foreach(var edge in Edges){
                d.DrawLine(PenFor(edge.Kind),edge.A,edge.B);
                // Positive comparable byte delta is aggregate, not direction or a packet trace.
                // A single short midpoint pulse only acknowledges that observation.
                if(Active.Contains(edge.Id)&&Phase<1){
                    var mid=new Point((edge.A.X+edge.B.X)/2,(edge.A.Y+edge.B.Y)/2);
                    double alpha=Math.Max(0,Math.Sin(Math.PI*Math.Min(1,Phase)));
                    d.PushOpacity(alpha);d.DrawEllipse(p.Accent,null,mid,3.2+Phase*3.3,3.2+Phase*3.3);d.Pop();
                }
            }
        }
    }
    internal sealed class TopologyCanvas : StackPanel {
        const int PerPage=8;
        readonly Palette p;readonly Words w;readonly Style style;
        readonly Func<string,Brush,double,FrameworkElement> icon;
        readonly Action<string> open;
        readonly Dictionary<string,Button> sharedButtons;
        readonly Grid plot;readonly Canvas cards;readonly TopologyDiagram diagram;
        readonly TextBlock count,empty;readonly Button prev,next;
        readonly Dictionary<string,Button> tiles=new Dictionary<string,Button>();
        readonly Stopwatch clock=new Stopwatch();readonly DispatcherTimer pulse;
        Snapshot current,previous;Signal lastFrame;string lastKey,scope,selected;
        List<Peer> remotes=new List<Peer>();List<Peer> visible=new List<Peer>();Peer self;int page;
        public TopologyCanvas(Palette p,Words w,Style style,Func<string,Brush,double,FrameworkElement> icon,
            Action<string> open,Dictionary<string,Button> sharedButtons){
            this.p=p;this.w=w;this.style=style;this.icon=icon;this.open=open;this.sharedButtons=sharedButtons;
            Children.Add(Label(w.T("topology.title"),22,p.Fore,FontWeights.SemiBold));
            var subtitle=Label(w.T("topology.explain"),13,p.Secondary);subtitle.TextWrapping=TextWrapping.Wrap;subtitle.Margin=new Thickness(0,5,0,16);Children.Add(subtitle);
            var legend=new WrapPanel{Margin=new Thickness(0,0,0,12)};
            foreach(string kind in new[]{"direct","peer-relay","derp"}){
                var item=new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,0,18,6),VerticalAlignment=VerticalAlignment.Center};
                var dash=new System.Windows.Shapes.Line{X1=0,Y1=6,X2=24,Y2=6,Stroke=kind=="direct"?p.Accent:p.Secondary,StrokeThickness=1.5,Width=26,Height=12,Margin=new Thickness(0,0,6,0)};
                if(kind=="peer-relay")dash.StrokeDashArray=new DoubleCollection{4,3};if(kind=="derp")dash.StrokeDashArray=new DoubleCollection{1,3};
                item.Children.Add(dash);item.Children.Add(Label(w.Path(kind),12,p.Secondary));legend.Children.Add(item);
            }
            var blank=Label(w.T("topology.noEdge"),12,p.Muted);blank.Margin=new Thickness(0,0,0,6);legend.Children.Add(blank);Children.Add(legend);
            plot=new Grid{Height=408,ClipToBounds=true,Background=p.Chrome};diagram=new TopologyDiagram(p);plot.Children.Add(diagram);
            cards=new Canvas{ClipToBounds=true};plot.Children.Add(cards);
            empty=Label(w.T("topology.empty"),15,p.Secondary);empty.TextWrapping=TextWrapping.Wrap;empty.HorizontalAlignment=HorizontalAlignment.Center;empty.VerticalAlignment=VerticalAlignment.Center;empty.Margin=new Thickness(24);empty.TextAlignment=TextAlignment.Center;empty.IsHitTestVisible=false;plot.Children.Add(empty);
            Children.Add(new Border{BorderBrush=p.Line,BorderThickness=new Thickness(1),Background=p.Chrome,CornerRadius=new CornerRadius(12),Child=plot});
            plot.SizeChanged+=(s,e)=>LayoutCards();
            var bar=new Grid{Margin=new Thickness(0,14,0,0)};bar.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});bar.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            count=Label("",12,p.Secondary);bar.Children.Add(count);
            var buttons=new StackPanel{Orientation=Orientation.Horizontal};prev=Small(w.T("topology.previous"),()=>ChangePage(-1));next=Small(w.T("topology.next"),()=>ChangePage(1));prev.Margin=new Thickness(0,0,8,0);buttons.Children.Add(prev);buttons.Children.Add(next);Grid.SetColumn(buttons,1);bar.Children.Add(buttons);Children.Add(bar);
            pulse=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(32)};pulse.Tick+=(s,e)=>{
                diagram.Phase=clock.Elapsed.TotalMilliseconds/620.0;
                if(diagram.Phase>=1)StopPulse();else diagram.InvalidateVisual();
            };Unloaded+=(s,e)=>StopPulse();
        }
        TextBlock Label(string value,double font,Brush color,FontWeight? weight=null){return new TextBlock{Text=value,FontSize=font,Foreground=color,FontWeight=weight??FontWeights.Normal,TextTrimming=TextTrimming.CharacterEllipsis,VerticalAlignment=VerticalAlignment.Center};}
        Button Small(string text,Action action){var b=new Button{Style=style,Content=text,MinHeight=32,MinWidth=86,Background=p.Surface,Foreground=p.Fore,BorderBrush=p.Line,Padding=new Thickness(10,4,10,4)};AutomationProperties.SetName(b,text);b.Click+=(s,e)=>action();return b;}
        public void StopPulse(){pulse.Stop();clock.Stop();diagram.Active.Clear();diagram.Phase=1;diagram.InvalidateVisual();}
        internal int EdgeCount{get{return diagram.Edges.Count;}}
        internal bool PulseRunning{get{return pulse.IsEnabled;}}
        public void SetViewport(double height){if(height>0&&!Double.IsNaN(height)&&!Double.IsInfinity(height))plot.Height=Math.Max(306,Math.Min(520,height-148));}
        internal int PagePeerCount{get{return visible.Count;}}
        internal int TotalPeers{get{return remotes.Count;}}
        internal bool CanAdvance{get{return next.Visibility==Visibility.Visible&&next.IsEnabled;}}
        internal IEnumerable<string> EdgeKinds{get{return diagram.Edges.Select(x=>x.Kind);}}
        public void Accept(Workspace model,string selection){
            var s=model.Current;var frame=model.Traffic.Frames.LastOrDefault();
            bool sameScope=s.Connected&&scope==s.Scope&&current!=null&&current.Epoch==s.Epoch;
            if(!sameScope){page=0;previous=null;lastFrame=frame;StopPulse();}
            else if(!Object.ReferenceEquals(frame,lastFrame)){
                var observed=TopologyEvidence.Activity(previous,s,frame);StopPulse();lastFrame=frame;
                if(observed.Count>0&&IsLoaded&&!p.HighContrast&&SystemParameters.ClientAreaAnimation){diagram.Active=observed;diagram.Phase=0;clock.Restart();pulse.Start();}
            }
            current=s;previous=s;scope=s.Connected?s.Scope:null;selected=selection;
            remotes=TopologyEvidence.Remotes(s);self=s.Connected&&s.Peers.Count(x=>x.IsSelf)==1?s.Peers.FirstOrDefault(x=>x.IsSelf&&!String.IsNullOrEmpty(x.Id)):null;
            if(self==null)remotes.Clear();page=Math.Max(0,Math.Min(page,PageCount-1));
            var key=Hashing.Of(scope,s.Epoch,page.ToString(CultureInfo.InvariantCulture),remotes.Count.ToString(CultureInfo.InvariantCulture),selected,self==null?"":TileKey(self),String.Join("|",remotes.Skip(page*PerPage).Take(PerPage).Select(TileKey)));
            if(key!=lastKey){lastKey=key;Rebuild();}
            else LayoutCards();
        }
        static string TileKey(Peer n){return Hashing.Of(n.Id,n.Epoch,n.Name,n.OS,n.Path,n.Online.ToString());}
        int PageCount{get{return Math.Max(1,(remotes.Count+PerPage-1)/PerPage);}}
        void ChangePage(int by){int to=Math.Max(0,Math.Min(page+by,PageCount-1));if(to==page)return;page=to;lastKey=null;StopPulse();Rebuild();}
        void Rebuild(){
            var focused=tiles.FirstOrDefault(x=>x.Value.IsKeyboardFocusWithin).Key;
            foreach(var n in tiles.Keys)sharedButtons.Remove(n);tiles.Clear();cards.Children.Clear();visible=remotes.Skip(page*PerPage).Take(PerPage).ToList();
            if(self!=null){AddTile(self);foreach(var n in visible)AddTile(n);}
            empty.Visibility=self==null?Visibility.Visible:Visibility.Collapsed;
            count.Text=self==null?w.T("topology.empty"):String.Format(CultureInfo.CurrentCulture,w.T("topology.count"),remotes.Count,remotes.Count==0?0:page*PerPage+1,Math.Min(remotes.Count,(page+1)*PerPage));
            prev.Visibility=next.Visibility=PageCount>1?Visibility.Visible:Visibility.Collapsed;prev.IsEnabled=page>0;next.IsEnabled=page+1<PageCount;
            LayoutCards();Button restore;if(focused!=null&&tiles.TryGetValue(focused,out restore))restore.Focus();
        }
        void AddTile(Peer n){
            var id=n.Id;var title=String.IsNullOrEmpty(n.Name)?"\u2014":n.Name;var kind=TopologyEvidence.Link(n);
            string status=n.IsSelf?w.T("local"):kind!=null?w.Path(kind):n.Online==true?w.T("online")+" \u00b7 "+w.Path("unknown"):w.Online(n.Online);
            var block=new Grid();block.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(34)});block.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var glyph=icon(n.OS,n.IsSelf||kind=="direct"?p.Accent:p.Secondary,22);glyph.HorizontalAlignment=HorizontalAlignment.Left;glyph.VerticalAlignment=VerticalAlignment.Center;block.Children.Add(glyph);
            var labels=new StackPanel{VerticalAlignment=VerticalAlignment.Center};labels.Children.Add(Label(title,14,p.Fore,FontWeights.SemiBold));var sub=Label(status,11,kind=="direct"||n.IsSelf?p.Accent:p.Secondary);sub.Margin=new Thickness(0,4,0,0);labels.Children.Add(sub);Grid.SetColumn(labels,1);block.Children.Add(labels);
            var b=new Button{Style=style,Content=block,Padding=new Thickness(12,8,8,8),HorizontalContentAlignment=HorizontalAlignment.Stretch,VerticalContentAlignment=VerticalAlignment.Center,
                Background=n.IsSelf||selected==id?p.Card:p.Surface,BorderBrush=n.IsSelf||selected==id?p.Accent:p.Line,BorderThickness=new Thickness(1),Height=n.IsSelf?82:68,Foreground=p.Fore};
            b.ToolTip=title+" \u00b7 "+status;AutomationProperties.SetName(b,title+" \u00b7 "+status);AutomationProperties.SetHelpText(b,w.T("topology.detail"));
            b.Click+=(o,e)=>{if(current!=null&&current.Connected&&current.Peers.Any(x=>x.Id==id))open(id);};
            tiles[id]=b;sharedButtons[id]=b;cards.Children.Add(b);
        }
        void LayoutCards(){
            var width=plot.ActualWidth;var height=plot.ActualHeight;if(width<=1||height<=1)return;
            var edges=new List<TopologyEdge>();if(self==null||!tiles.ContainsKey(self.Id)){diagram.Edges=edges;diagram.InvalidateVisual();return;}
            double cardWidth=Math.Max(1,Math.Min(208,(width-64)/3));
            double margin=16;double left=margin+cardWidth/2,right=width-left;
            Point center=new Point(width/2,height/2);Place(tiles[self.Id],center,Math.Min(cardWidth+14,width/3));
            var slots=TopologyEvidence.Slots(visible.Count);
            for(int i=0;i<visible.Count;i++){
                var n=visible[i];var slot=slots[i];var pos=new Point(slot.X==0?left:slot.X==2?right:width/2,slot.Y==0?52:slot.Y==2?height-52:height/2);
                Place(tiles[n.Id],pos,cardWidth);var kind=TopologyEvidence.Link(n);
                if(kind!=null)edges.Add(new TopologyEdge{Id=n.Id,Kind=kind,A=center,B=pos});
            }
            diagram.Edges=edges;diagram.InvalidateVisual();
        }
        static void Place(Button b,Point c,double width){b.Width=width;Canvas.SetLeft(b,c.X-width/2);Canvas.SetTop(b,c.Y-b.Height/2);}
    }
}
