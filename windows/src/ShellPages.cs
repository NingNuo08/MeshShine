using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Media;
using System.Windows.Shapes;

namespace MeshShine.WindowsClient {
    internal sealed partial class ShellView {
        void BuildOverview(){
            var metrics=new Grid{Margin=new Thickness(0,0,0,8)};for(int i=0;i<3;i++)metrics.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var one=Metric(Words.T("onlineDevices"),out onlineNumber,true);var two=Metric(Words.T("download"),out rxNumber,false);var three=Metric(Words.T("upload"),out txNumber,false);
            metrics.Children.Add(one);Grid.SetColumn(two,1);metrics.Children.Add(two);Grid.SetColumn(three,2);metrics.Children.Add(three);page.Children.Add(metrics);
            page.Children.Add(Rule(new Thickness(0,12,0,22)));var matrixHead=new Grid();matrixHead.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});matrixHead.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});matrixHead.Children.Add(Section(Words.T("matrix")));exitSummary=Text("",11,p.Muted);exitSummary.HorizontalAlignment=HorizontalAlignment.Right;exitSummary.Margin=new Thickness(0,0,0,12);Grid.SetColumn(exitSummary,1);matrixHead.Children.Add(exitSummary);page.Children.Add(matrixHead);
            matrixCount=Wrap(Words.T("matrixDetail"),12,p.Muted);matrixCount.Margin=new Thickness(0,0,0,12);page.Children.Add(matrixCount);matrix=new SignalMatrix(p,Words);page.Children.Add(matrix);
            var axis=new Grid{Margin=new Thickness(0,0,0,9)};axis.Children.Add(Text(Words.T("past"),11,p.Muted));var now=Text(Words.T("now"),11,p.Muted);now.HorizontalAlignment=HorizontalAlignment.Right;axis.Children.Add(now);page.Children.Add(axis);
            var key=new WrapPanel();key.Children.Add(Legend(p.Accent,Words.T("legend")));key.Children.Add(Legend(p.Zero,Words.T("idle")));key.Children.Add(Wrap(Words.T("missing"),11,p.Muted));page.Children.Add(key);
            page.Children.Add(Rule(new Thickness(0,19,0,17)));
            var summary=new Grid();summary.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});summary.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            summary.Children.Add(Section(Words.T("recent"),new Thickness(0)));var more=Btn(null,Words.T("allDevices")+"  →",()=>Navigate("devices",true),false,Double.NaN,32);Grid.SetColumn(more,1);summary.Children.Add(more);page.Children.Add(summary);
            rows=new StackPanel{Margin=new Thickness(0,8,0,0)};page.Children.Add(rows);
        }
        StackPanel Metric(string label,out TextBlock value,bool lime){
            var panel=new StackPanel{Margin=new Thickness(0,0,10,0)};panel.Children.Add(Wrap(label,11,p.Secondary));
            value=Text("—",37,lime?p.Accent:p.Fore,FontWeights.SemiBold);value.Margin=new Thickness(0,6,0,0);
            // At minimum desktop width all three metrics retain complete values.
            var box=new Viewbox{Stretch=Stretch.Uniform,StretchDirection=StretchDirection.DownOnly,HorizontalAlignment=HorizontalAlignment.Left,Height=50,Child=value};panel.Children.Add(box);return panel;
        }
        FrameworkElement Legend(Brush color,string label){
            var s=new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,0,17,4)};s.Children.Add(new Rectangle{Width=7,Height=7,Fill=color,VerticalAlignment=VerticalAlignment.Center,Margin=new Thickness(0,0,6,0)});s.Children.Add(Text(label,11,p.Muted));return s;
        }
        void BuildDevices(){
            var searchField=new Grid{Margin=new Thickness(0,0,0,20)};
            search=new TextBox{Text=query,Background=p.Surface,Foreground=p.Fore,BorderBrush=p.Line,BorderThickness=new Thickness(1),CaretBrush=p.Accent,FontFamily=uiFont,FontSize=13,MinHeight=40,Padding=new Thickness(36,9,10,8),MaxLength=150};
            AutomationProperties.SetName(search,Words.T("search"));searchField.Children.Add(search);
            var searchIcon=Icon("search",p.Muted,15);searchIcon.Margin=new Thickness(12,0,0,0);searchIcon.IsHitTestVisible=false;searchIcon.HorizontalAlignment=HorizontalAlignment.Left;searchIcon.VerticalAlignment=VerticalAlignment.Center;searchField.Children.Add(searchIcon);
            var placeholder=Text(Words.T("search"),13,p.Muted);placeholder.Margin=new Thickness(37,0,12,0);placeholder.IsHitTestVisible=false;placeholder.Visibility=query.Length==0?Visibility.Visible:Visibility.Collapsed;searchField.Children.Add(placeholder);
            search.TextChanged+=(s,e)=>{query=search.Text;placeholder.Visibility=query.Length==0?Visibility.Visible:Visibility.Collapsed;rowsKey=null;UpdateRows();};page.Children.Add(searchField);
            page.Children.Add(DeviceHeader());rows=new StackPanel();page.Children.Add(rows);
        }
        Grid TableColumns(){
            var g=new Grid();g.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1.6,GridUnitType.Star)});g.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1.25,GridUnitType.Star)});g.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(70)});g.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(77)});return g;
        }
        FrameworkElement DeviceHeader(){
            var g=TableColumns();g.Margin=new Thickness(12,0,9,8);int i=0;foreach(var key in new[]{"device","address","status","route"}){var t=Text(Words.T(key),11,p.Muted,FontWeights.Medium);Grid.SetColumn(t,i++);g.Children.Add(t);}return g;
        }
        Button DeviceRow(Peer node){
            var g=TableColumns();var info=new Grid();info.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(30)});info.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var ico=Icon(node.OS,p.Secondary,18);ico.HorizontalAlignment=HorizontalAlignment.Left;ico.VerticalAlignment=VerticalAlignment.Center;info.Children.Add(ico);
            var name=new StackPanel{VerticalAlignment=VerticalAlignment.Center,Margin=new Thickness(0,0,7,0)};
            var title=Text(String.IsNullOrEmpty(node.Name)?"—":node.Name,14,p.Fore,FontWeights.SemiBold);title.ToolTip=node.Name;name.Children.Add(title);name.Children.Add(Text(node.IsSelf?Words.T("local"):node.OS,11,p.Muted));Grid.SetColumn(name,1);info.Children.Add(name);g.Children.Add(info);
            var address=Text(node.Address??"—",12,p.Secondary);address.ToolTip=node.Address;address.Margin=new Thickness(0,0,9,0);Grid.SetColumn(address,1);g.Children.Add(address);
            var state=Text(Words.Online(node.Online),12,node.Online==true?p.Accent:p.Muted,FontWeights.Medium);Grid.SetColumn(state,2);g.Children.Add(state);
            var path=Text(Words.Path(node.Path),12,p.Secondary);path.ToolTip=Words.Path(node.Path);Grid.SetColumn(path,3);g.Children.Add(path);
            var id=node.Id;var b=new Button{Style=buttonStyle,Content=g,HorizontalContentAlignment=HorizontalAlignment.Stretch,VerticalContentAlignment=VerticalAlignment.Center,Background=model.Selected==id?p.Hover:p.Background,Foreground=p.Fore,BorderBrush=p.Line,BorderThickness=new Thickness(0),Padding=new Thickness(12,9,9,9),MinHeight=pageName=="overview"?51:58};
            AutomationProperties.SetName(b,node.Name+" "+Words.Online(node.Online)+" "+Words.Path(node.Path));b.Click+=(s,e)=>{model.Selected=id;rowsKey=detailKey=null;UpdateRows();UpdateDetail();};return b;
        }
        void BuildServices(){page.Children.Add(Wrap(Words.T("linksExplain"),14,p.Secondary));page.Children.Add(Rule(new Thickness(0,20,0,18)));rows=new StackPanel();page.Children.Add(rows);}
        void BuildAbout(){
            var block=new StackPanel{MaxWidth=740,HorizontalAlignment=HorizontalAlignment.Left};
            var logo=new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,0,0,14)};logo.Children.Add(Logo());var a=Text("MeshShine",25,p.Fore,FontWeights.SemiBold);a.Margin=new Thickness(12,0,0,0);logo.Children.Add(a);block.Children.Add(logo);block.Children.Add(Text(Words.T("version"),13,p.Muted));
            block.Children.Add(Rule(new Thickness(0,23,0,23)));block.Children.Add(Section(Words.T("core")));block.Children.Add(Wrap(Words.T("coreDesc"),14,p.Secondary));versionLabel=Wrap("",13,p.Fore);versionLabel.Margin=new Thickness(0,10,0,0);block.Children.Add(versionLabel);
            block.Children.Add(Rule(new Thickness(0,23,0,23)));block.Children.Add(Section(Words.T("display")));
            var theme=new StackPanel{Orientation=Orientation.Horizontal};theme.Children.Add(Btn(null,Words.T("dark"),()=>actions.Appearance(false,Words.Chinese),!Light,92));var light=Btn(null,Words.T("light"),()=>actions.Appearance(true,Words.Chinese),Light,92);light.Margin=new Thickness(9,0,0,0);theme.Children.Add(light);block.Children.Add(theme);
            block.Children.Add(Section(Words.T("language"),new Thickness(0,24,0,10)));block.Children.Add(Wrap(Words.T("systemLanguage"),12,p.Muted));
            var lang=new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,9,0,0)};lang.Children.Add(Btn(null,"简体中文",()=>actions.Appearance(Light,true),Words.Chinese,100));var en=Btn(null,"English",()=>actions.Appearance(Light,false),!Words.Chinese,100);en.Margin=new Thickness(9,0,0,0);lang.Children.Add(en);block.Children.Add(lang);
            block.Children.Add(Rule(new Thickness(0,23,0,23)));block.Children.Add(Section(Words.T("privacy")));block.Children.Add(Wrap(Words.T("privacyDesc"),14,p.Secondary));page.Children.Add(block);
        }
        static string Rate(double? v){
            if(!v.HasValue)return "—";double n=v.Value;string[] units={"B/s","KiB/s","MiB/s","GiB/s","TiB/s"};int i=0;while(n>=1024&&i<units.Length-1){n/=1024;i++;}
            return n.ToString(n>=100||i==0?"0":"0.0",CultureInfo.CurrentCulture)+" "+units[i];
        }
        void MetricValue(TextBlock t,string value){
            if(t==null)return;t.Inlines.Clear();int pos=value.IndexOf(' ');if(pos<0){t.Inlines.Add(new Run(value));return;}
            t.Inlines.Add(new Run(value.Substring(0,pos)));t.Inlines.Add(new Run(" "+value.Substring(pos+1)){FontSize=13,Foreground=p.Muted,FontWeight=FontWeights.Normal,BaselineAlignment=BaselineAlignment.Baseline});
        }
        public void Update(){
            if(model.Current.Connected&&model.SelectedPeer==null){var chosen=model.Current.Peers.FirstOrDefault(x=>!x.IsSelf&&x.Online==true)??model.Current.Peers.FirstOrDefault();if(chosen!=null)model.Selected=chosen.Id;}
            var s=model.Current;watchButton.Content=Words.T(Observing?"watchPause":"watchStart");AutomationProperties.SetName(watchButton,(string)watchButton.Content);watchButton.ToolTip=Words.T(Observing?"watchPause":"watchHint");refreshLabel.Text=Words.T(Observing?"updated":"watchIdle");stateDot.Fill=s.Connected?p.Accent:p.Muted;stateLabel.Text=Words.State(s.State);stateLabel.Visibility=pageName=="overview"||!s.Connected?Visibility.Visible:Visibility.Collapsed;stateDot.ToolTip=Words.State(s.State);AutomationProperties.SetName(stateDot,Words.State(s.State));
            bool showControl=actions.ToggleConnection!=null&&Observing&&(s.State==CoreState.Stopped||s.Connected);
            connectionButton.Visibility=showControl?Visibility.Visible:Visibility.Collapsed;
            connectionButton.IsEnabled=showControl&&!BusyAction;
            connectionButton.Content=Words.T(s.State==CoreState.Stopped?"connect":"disconnect");
            AutomationProperties.SetName(connectionButton,(string)connectionButton.Content);
            if(onlineNumber!=null){
                int online=s.Peers.Count(x=>x.Online==true),total=s.Peers.Count;onlineNumber.Inlines.Clear();
                onlineNumber.Inlines.Add(new Run(s.Connected?online.ToString("D2",CultureInfo.InvariantCulture):"—"));
                if(s.Connected)onlineNumber.Inlines.Add(new Run(" / "+total.ToString("D2",CultureInfo.InvariantCulture)){FontSize=18,Foreground=p.Muted,FontWeight=FontWeights.Normal});
                MetricValue(rxNumber,Rate(model.Traffic.Rx));MetricValue(txNumber,Rate(model.Traffic.Tx));
            }
            if(matrix!=null){var exit=model.Current.Peers.FirstOrDefault(x=>x.Exit);exitSummary.Text=Words.T("exit")+" · "+(exit==null?"—":exit.Name);exitSummary.ToolTip=exitSummary.Text;matrix.Accept(model);int total=s.Peers.Count(x=>!x.IsSelf);matrixCount.Text=Words.T("matrixDetail")+(total>6?" · 6 / "+total.ToString(CultureInfo.InvariantCulture):"");}
            if(pageName=="about"&&versionLabel!=null)versionLabel.Text=Words.T("coreVersion")+"  "+(String.IsNullOrEmpty(s.Version)?"—":s.Version);
            UpdateRows();UpdateDetail();
        }
        List<Peer> VisiblePeers(){
            var list=model.Current.Peers.OrderByDescending(x=>x.IsSelf).ThenByDescending(x=>x.Online==true).ThenBy(x=>x.Name,StringComparer.CurrentCultureIgnoreCase).ToList();
            if(pageName=="overview")return list.Take(3).ToList();
            if(query.Length>0)list=list.Where(x=>((x.Name??"")+" "+(x.Address??"")+" "+x.OS).IndexOf(query,StringComparison.CurrentCultureIgnoreCase)>=0).ToList();return list;
        }
        void UpdateRows(){
            if(rows==null)return;double scroll=pageScroll.VerticalOffset;
            if(pageName=="services"){
                var visible=model.Links.Where(x=>model.Current.Peers.Any(z=>z.Id==x.Peer)).ToList();
                var k=Hashing.Of(model.Current.Scope,model.Selected,String.Join("|",visible.Select(x=>x.Id+"|"+x.Name+"|"+x.Url+"|"+model.Current.Peers.First(z=>z.Id==x.Peer).Name)),BusyAction.ToString());
                if(k==rowsKey)return;rowsKey=k;rows.Children.Clear();if(visible.Count==0)rows.Children.Add(Wrap(Words.T("noLinks"),14,p.Muted));
                foreach(var link in visible)rows.Children.Add(LinkRow(link,true));pageScroll.ScrollToVerticalOffset(scroll);return;
            }
            var peers=VisiblePeers();string key=Hashing.Of(model.Current.Scope,model.Selected,String.Join("|",peers.Select(x=>x.Id+"|"+x.Name+"|"+x.OS+"|"+x.Address+"|"+x.Online+"|"+x.Path)));
            if(rowsKey==key)return;rowsKey=key;rows.Children.Clear();if(peers.Count==0)rows.Children.Add(Wrap(Words.T(query.Length>0?"noMatches":"noPeers"),14,p.Muted));
            foreach(var peer in peers.Take(150)){rows.Children.Add(DeviceRow(peer));rows.Children.Add(Rule(new Thickness(0)));}if(peers.Count>150)rows.Children.Add(Wrap(Words.T("listingLimit"),12,p.Muted));pageScroll.ScrollToVerticalOffset(scroll);
        }
        FrameworkElement LinkRow(ServiceLink link,bool central){
            var scope=model.Current.Scope;var id=link.Id;var x=new StackPanel{Margin=new Thickness(0,0,0,12)};
            var labels=new StackPanel{Margin=new Thickness(0,0,central?12:0,0)};
            var label=Wrap(link.Name,14,p.Fore);label.FontWeight=FontWeights.SemiBold;labels.Children.Add(label);
            var target=Wrap(LinkRules.Host(LinkRules.Parse(link.Url)),12,p.Muted);target.Margin=new Thickness(0,3,0,8);target.ToolTip=link.Url;labels.Children.Add(target);
            if(central){var peer=model.Current.Peers.FirstOrDefault(z=>z.Id==link.Peer);if(peer!=null)labels.Children.Add(Wrap(peer.Name,12,p.Secondary));}
            var bar=new WrapPanel();var open=Btn(null,Words.T("open")+" ↗",()=>actions.Open(scope,id),true,Double.NaN,32);var copy=Btn(null,Words.T("copy"),()=>actions.CopyLink(scope,id),false,Double.NaN,32);var rem=Btn(null,Words.T("remove"),()=>actions.Remove(scope,id),false,Double.NaN,32);
            foreach(var b in new[]{open,copy,rem}){b.Margin=new Thickness(0,0,6,6);b.IsEnabled=!BusyAction;bar.Children.Add(b);}
            rem.IsEnabled=rem.IsEnabled&&model.StoreAvailable;
            if(central){
                var grid=new Grid{Margin=new Thickness(0,7,0,6)};grid.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});grid.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
                grid.Children.Add(labels);bar.VerticalAlignment=VerticalAlignment.Center;Grid.SetColumn(bar,1);grid.Children.Add(bar);x.Children.Add(grid);
            }else{x.Children.Add(labels);x.Children.Add(bar);}
            x.Children.Add(Rule(new Thickness(0,4,0,4)));return x;
        }

        void UpdateDetail(){
            if(detail==null)return;var n=model.SelectedPeer;var scope=model.Current.Scope;
            var links=n==null?new List<ServiceLink>():model.Links.Where(x=>x.Peer==n.Id).ToList();
            double? ping=null;bool tested=n!=null&&model.Latencies.TryGetValue(n.Id,out ping);var exit=model.Current.Peers.FirstOrDefault(x=>x.Exit);
            string key=Hashing.Of(scope,n==null?"":n.Id+"|"+n.Name+"|"+n.Address+"|"+n.OS+"|"+n.Path+"|"+n.Online,tested.ToString(),ping.ToString(),BusyPeer,BusyAction.ToString(),exit==null?"":exit.Name,model.StoreAvailable.ToString(),String.Join("|",links.Select(l=>l.Id+"|"+l.Name+"|"+l.Url)));
            if(key==detailKey)return;detailKey=key;
            double scroll=detailScroll.VerticalOffset;detail.Children.Clear();
            detail.Children.Add(Section(Words.T("detail"),new Thickness(0,0,0,15)));
            if(n==null){detail.Children.Add(Wrap(Words.T("select"),17,p.Fore));detail.Children.Add(Wrap(Words.T("selectHint"),13,p.Muted));return;}
            var identity=new Grid();identity.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(37)});identity.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});
            var icon=Icon(n.OS,p.Secondary,26);icon.HorizontalAlignment=HorizontalAlignment.Left;icon.VerticalAlignment=VerticalAlignment.Center;identity.Children.Add(icon);
            var labels=new StackPanel();var name=Wrap(String.IsNullOrEmpty(n.Name)?"—":n.Name,22,p.Fore);name.FontWeight=FontWeights.SemiBold;labels.Children.Add(name);
            var sub=Wrap(n.OS+" · "+(n.IsSelf?Words.T("local"):Words.Online(n.Online))+(n.Exit?" · "+Words.T("exit"):""),12,n.Online==true?p.Accent:p.Secondary);sub.Margin=new Thickness(0,3,0,0);labels.Children.Add(sub);Grid.SetColumn(labels,1);identity.Children.Add(labels);detail.Children.Add(identity);
            detail.Children.Add(Rule(new Thickness(0,17,0,15)));
            detail.Children.Add(Text(Words.T("address"),11,p.Muted));
            var addrRow=new Grid{Margin=new Thickness(0,4,0,0)};addrRow.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});addrRow.ColumnDefinitions.Add(new ColumnDefinition{Width=GridLength.Auto});
            var address=Wrap(n.Address??"—",14,p.Fore);address.Margin=new Thickness(0,0,6,0);addrRow.Children.Add(address);
            var copy=Btn("copy",Words.T("copy"),()=>actions.CopyAddress(scope,n.Id),false,Double.NaN,30);copy.IsEnabled=n.Address!=null&&!BusyAction;Grid.SetColumn(copy,1);addrRow.Children.Add(copy);detail.Children.Add(addrRow);
            detail.Children.Add(Rule(new Thickness(0,15,0,15)));
            var info=new Grid();info.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1,GridUnitType.Star)});info.ColumnDefinitions.Add(new ColumnDefinition{Width=new GridLength(1.3,GridUnitType.Star)});
            var left=new StackPanel{Margin=new Thickness(0,0,10,0)};left.Children.Add(Text(Words.T("route"),11,p.Muted));var route=Wrap(Words.Path(n.Path),20,p.Fore);route.FontWeight=FontWeights.SemiBold;route.Margin=new Thickness(0,4,0,0);route.ToolTip=Words.T("unknownPath");AutomationProperties.SetHelpText(route,Words.T("unknownPath"));left.Children.Add(route);info.Children.Add(left);
            var right=new StackPanel();right.Children.Add(Text(Words.T("latency"),11,p.Muted));var rtt=Wrap(tested?(ping.HasValue?ping.Value.ToString("0.0",CultureInfo.CurrentCulture)+" ms":Words.T("noPing")):"—",ping.HasValue?24:18,p.Fore);rtt.FontWeight=FontWeights.SemiBold;rtt.Margin=new Thickness(0,4,0,0);right.Children.Add(rtt);Grid.SetColumn(right,1);info.Children.Add(right);detail.Children.Add(info);
            var measure=Btn(null,BusyPeer==n.Id?Words.T("pingBusy"):Words.T("ping"),()=>actions.Ping(scope,n.Id),false,Double.NaN,34);measure.IsEnabled=!BusyAction&&BusyPeer==null&&!n.IsSelf&&n.Online==true&&n.Address!=null;measure.Margin=new Thickness(0,12,0,0);measure.HorizontalAlignment=HorizontalAlignment.Stretch;detail.Children.Add(measure);
            detail.Children.Add(Rule(new Thickness(0,18,0,15)));detail.Children.Add(Section(Words.T("services")));
            var add=Btn(null,"+ "+Words.T("add"),()=>actions.Add(scope,n.Id),links.Count==0,Double.NaN,36);add.IsEnabled=model.StoreAvailable&&!BusyAction;add.HorizontalAlignment=HorizontalAlignment.Stretch;add.Margin=new Thickness(0,0,0,16);detail.Children.Add(add);
            if(links.Count==0)detail.Children.Add(Wrap(Words.T("noLinks"),12,p.Muted));foreach(var link in links)detail.Children.Add(LinkRow(link,false));detailScroll.ScrollToVerticalOffset(scroll);

        }
    }
}
