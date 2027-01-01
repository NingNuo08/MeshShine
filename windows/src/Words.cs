using System;
using System.Collections.Generic;
using System.Globalization;

namespace MeshShine.WindowsClient {
    // Centralized source terms for the two completed locales. Other languages
    // are deliberately not advertised until all strings and layouts are verified.
    internal sealed class Words {
        public readonly bool Chinese;
        public Words(bool chinese) { Chinese=chinese; }
        public string T(string key) {
            string[] row;
            return Text.TryGetValue(key,out row)?row[Chinese?0:1]:key;
        }
        public string State(CoreState state) { return T("state."+state); }
        public string Path(string path) {return T("path."+path);}
        public string Online(bool? online) {return T(online==true?"online":online==false?"offline":"unknown");}
        static readonly Dictionary<string,string[]> Text=new Dictionary<string,string[]> {
            {"overview",new[]{"网络看板","Overview"}},
            {"devices",new[]{"设备","Devices"}},
            {"services",new[]{"服务入口","Service links"}},
            {"about",new[]{"设置与关于","Settings"}},
            {"workspace",new[]{"个人网络","YOUR NETWORK"}},
            {"readOnly",new[]{"只读伴侣","READ-ONLY COMPANION"}},
            {"updated",new[]{"本地状态 · 约 3 秒刷新","Local state · ~3s refresh"}},
            {"onlineDevices",new[]{"在线设备","ONLINE DEVICES"}},
            {"download",new[]{"当前下行","RECEIVING"}},
            {"upload",new[]{"当前上行","SENDING"}},
            {"matrix",new[]{"节点活动","Peer activity"}},
            {"matrixDetail",new[]{"最近 60 秒 · 本机收发增量","Last 60 seconds · local byte deltas"}},
            {"legend",new[]{"活动","Activity"}},
            {"idle",new[]{"无增量","Measured idle"}},
            {"missing",new[]{"空白：无可比样本","Blank: no comparable sample"}},
            {"past",new[]{"60 秒前","60s ago"}},
            {"now",new[]{"现在","Now"}},
            {"recent",new[]{"设备概览","Devices at a glance"}},
            {"allDevices",new[]{"全部设备","All devices"}},
            {"search",new[]{"按设备名、地址或系统搜索","Search by name, IP or OS"}},
            {"device",new[]{"设备","Device"}},
            {"address",new[]{"地址","Address"}},
            {"status",new[]{"状态","Status"}},
            {"route",new[]{"路径","Path"}},
            {"online",new[]{"在线","Online"}},
            {"offline",new[]{"离线","Offline"}},
            {"unknown",new[]{"未知","Unknown"}},
            {"local",new[]{"本机","This PC"}},
            {"health",new[]{"官方服务报告健康问题，请在 Tailscale 中查看。","Tailscale reports a health issue. Check the official client."}},
            {"exit",new[]{"当前出口","Exit node"}},
            {"noExit",new[]{"未选择或未知","None or unknown"}},
            {"detail",new[]{"节点详情","Node details"}},
            {"select",new[]{"选择一台设备","Select a device"}},
            {"selectHint",new[]{"查看真实路径、测量延迟和服务地址。","See its observed path, latency and service links."}},
            {"latency",new[]{"近 5 分钟 · 测得延迟","LATENCY · 5 MIN"}},
            {"ping",new[]{"测延迟","Test latency"}},
            {"pingBusy",new[]{"测量中…","Measuring…"}},
            {"noPing",new[]{"不可测量","Unavailable"}},
            {"unknownPath",new[]{"路径只代表本机最近的已知活动，不是全网拓扑。","The path reflects recent local observations, not the entire network."}},
            {"copy",new[]{"复制","Copy"}},
            {"open",new[]{"打开网站","Open site"}},
            {"remove",new[]{"移除","Remove"}},
            {"add",new[]{"添加入口","Add link"}},
            {"linksExplain",new[]{"为设备保存自己填写的 HTTP(S) 地址。只有点击时才交给默认浏览器；不会扫描、验证或预加载服务。","Save HTTP(S) addresses that you enter yourself. Open them in your default browser only on click; no scan, validation request or prefetch."}},
            {"noLinks",new[]{"尚未添加服务入口。","No service links yet."}},
            {"linkUnavailable",new[]{"入口已不可用，请刷新后重试。","This link is no longer available. Refresh and retry."}},
            {"linkStore",new[]{"无法读取或写入本地入口。原有文件未被覆盖。","Cannot read or write your links. Existing files were not overwritten."}},
            {"linkName",new[]{"名称","Label"}},
            {"linkUrl",new[]{"HTTP(S) 地址","HTTP(S) address"}},
            {"linkExample",new[]{"如 https://nas.example:5001/。不要输入密码、查询参数或临时登录链接。","E.g. https://nas.example:5001/. Do not enter passwords, query parameters or temporary sign-in links."}},
            {"save",new[]{"保存","Save"}},
            {"cancel",new[]{"取消","Cancel"}},
            {"invalidLink",new[]{"请输入有效名称以及无凭据、查询或片段的 HTTP(S) 地址。","Enter a label and HTTP(S) address without credentials, query or fragment."}},
            {"addFailed",new[]{"无法保存入口：状态已变化、重复、数量达到上限或存储不可用。","Cannot save: the profile changed, the link is duplicate, the limit was reached, or storage is unavailable."}},
            {"copied",new[]{"已复制","Copied"}},
            {"copyFailed",new[]{"剪贴板暂不可用","Clipboard unavailable"}},
            {"browserFailed",new[]{"无法打开默认浏览器。可复制地址。","Cannot open the default browser. You can copy the address."}},
            {"refresh",new[]{"刷新","Refresh"}},
            {"fresh",new[]{"等待状态…","Waiting for state…"}},
            {"noPeers",new[]{"暂无可见设备","No visible devices"}},
            {"noMatches",new[]{"没有匹配的设备","No matching devices"}},
            {"listingLimit",new[]{"仅显示前 150 台匹配设备；可搜索其他设备。","Showing the first 150 matching devices; search to find others."}},
            {"core",new[]{"官方核心","Official core"}},
            {"coreDesc",new[]{"独立 Windows 伴侣，通过已安装且签名有效的 Tailscale CLI 读取状态。不会接管官方登录、VPN、驱动、路由或管理策略。","Independent Windows companion using the signed, installed Tailscale CLI. It does not take over login, VPN, drivers, routing or management policies."}},
            {"coreVersion",new[]{"服务版本","Daemon version"}},
            {"display",new[]{"显示","Display"}},
            {"light",new[]{"浅色","Light"}},
            {"dark",new[]{"深色","Dark"}},
            {"language",new[]{"语言","Language"}},
            {"systemLanguage",new[]{"默认跟随系统；当前支持简体中文及英语。","Defaults to system language; Simplified Chinese and English are supported."}},
            {"privacy",new[]{"隐私与安全","Privacy & safety"}},
            {"privacyDesc",new[]{"原始状态、登录地址、公钥及私有端点不保存。流量历史仅内存留存60秒；用户填写的入口通过 Windows DPAPI 加密并按当前网络和账号隔离。","Raw status, login URLs, public keys and private endpoints are not saved. Traffic history stays in memory for 60 seconds; user-entered links are DPAPI-encrypted and isolated per profile."}},
            {"version",new[]{"Windows 预览版 0.1.0","Windows preview 0.1.0"}},
            {"state.Unavailable",new[]{"无法读取官方服务","Official service unavailable"}},
            {"state.Untrusted",new[]{"无法验证官方程序签名","Official CLI signature not trusted"}},
            {"state.Incompatible",new[]{"状态格式不兼容","Unsupported status format"}},
            {"state.NoState",new[]{"尚未配置","Not configured"}},
            {"state.NeedsLogin",new[]{"请在官方客户端登录","Sign in through Tailscale"}},
            {"state.NeedsMachineAuth",new[]{"等待设备授权","Device authorization needed"}},
            {"state.Stopped",new[]{"Tailscale 未连接","Tailscale is stopped"}},
            {"state.Starting",new[]{"Tailscale 正在启动","Tailscale is starting"}},
            {"state.Running",new[]{"已连接","Connected"}},
            {"path.local",new[]{"本机","Local"}},
            {"path.direct",new[]{"直连","Direct"}},
            {"path.derp",new[]{"DERP 中继","DERP relay"}},
            {"path.peer-relay",new[]{"对等中继","Peer relay"}},
            {"path.unknown",new[]{"未知","Unknown"}}
        };
    }
}
