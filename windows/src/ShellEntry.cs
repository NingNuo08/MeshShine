using System;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;

namespace MeshShine.WindowsClient {
    internal sealed partial class ShellView {
        void BuildLocalEntry(){localEntry=new StackPanel{Margin=new Thickness(0,0,0,12)};page.Children.Add(localEntry);}
        void EntryCard(string title,string description,bool accent=false){
            var panel=new StackPanel();panel.Children.Add(Text(title,16,accent?p.Accent:p.Fore,FontWeights.SemiBold));
            var text=Wrap(description,13,p.Secondary);text.Margin=new Thickness(0,8,0,0);panel.Children.Add(text);
            localEntry.Children.Add(new Border{Background=p.Surface,BorderBrush=accent?p.Accent:p.Line,BorderThickness=new Thickness(1),CornerRadius=new CornerRadius(9),Padding=new Thickness(18,14,18,14),Margin=new Thickness(0,0,0,12),Child=panel});
        }
        void UpdateLocalEntry(Snapshot state,bool hasExistingLogin){
            if(localEntry==null||overviewDeck==null)return;
            bool local=!Observing||!state.Connected;localEntry.Visibility=local?Visibility.Visible:Visibility.Collapsed;overviewDeck.Visibility=local?Visibility.Collapsed:Visibility.Visible;
            if(!local){localEntry.Children.Clear();localEntryKey=null;return;}
            var entry=Entry??new LocalEntryStatus(LocalEntryKind.Checking);
            string key=Hashing.Of(entry.Kind.ToString(),entry.Version,Observing.ToString(),state.State.ToString(),hasExistingLogin.ToString(),EntryChecking.ToString());
            if(key==localEntryKey)return;localEntryKey=key;localEntry.Children.Clear();
            // Never show placeholder device counters on startup: local status and actionable
            // metadata are independent of the explicitly authorized watch.
            var caption=Text(Words.T("entry.local"),12,p.Muted,FontWeights.Medium);caption.Margin=new Thickness(0,2,0,10);localEntry.Children.Add(caption);
            var title=Wrap(Words.T(Observing?"entry.sessionTitle":"entry.title"),29,p.Fore);title.FontWeight=FontWeights.SemiBold;title.Margin=new Thickness(0,0,0,8);localEntry.Children.Add(title);
            var subtitle=Wrap(Words.T("entry.explain"),14,p.Secondary);subtitle.Margin=new Thickness(0,0,0,20);localEntry.Children.Add(subtitle);
            if(Observing){
                string description=state.State==CoreState.NeedsLogin?Words.T(hasExistingLogin?"resumeLoginHint":"resumeLoginUnavailable"):
                    state.State==CoreState.Stopped?Words.T("entry.sessionStopped"):state.State==CoreState.NeedsMachineAuth?Words.T("entry.machineAuth"):Words.T("entry.sessionPending");
                EntryCard(state.State==CoreState.Paused?Words.T("entry.sessionOpening"):Words.State(state.State),description);
            }else{
                EntryCard(Words.T("entry.state."+entry.Kind),Words.T("entry.detail."+entry.Kind),entry.CanObserve&&entry.Kind!=LocalEntryKind.LegacyReference);
                if(entry.Version!=null){var version=Wrap(Words.T("coreVersion")+"  "+entry.Version,12,p.Muted);version.Margin=new Thickness(0,0,0,14);localEntry.Children.Add(version);}
                if(actions.RefreshEntry!=null&&!EntryChecking){
                    var refresh=Btn("refresh",Words.T("entry.recheck"),()=>actions.RefreshEntry(),false,Double.NaN,36);
                    refresh.HorizontalAlignment=HorizontalAlignment.Left;refresh.Margin=new Thickness(0,0,0,16);localEntry.Children.Add(refresh);
                }
            }
            // Research build: no release anchor/installer/start or first-login command is
            // connected. Never infer those capabilities from a service path or watch readiness.
            EntryCard(Words.T("entry.standaloneHeld"),Words.T("entry.standaloneDetail"));
            var info=Wrap(Words.T("entry.privacy"),12,p.Muted);info.Margin=new Thickness(0,2,0,0);localEntry.Children.Add(info);
        }
    }
}
