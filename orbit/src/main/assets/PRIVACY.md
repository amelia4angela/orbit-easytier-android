# Orbit 隐私政策

更新日期 2027-01-02

Orbit（com.easytier.easytiervpn）是独立的第三方 EasyTier Android 客户端。使用 Orbit 无需注册 Orbit 账号。应用未集成统计或广告 SDK。你选择的组网服务可要求单独认证。

## 1. 出口 IP 与大致位置

主界面会定期自动探测出口 IP，网络变化时会重新检查。探测不要求先连接 VPN。直连时，服务商能看到当前网络的公网 IP。归属地由 IP 推算，无需 GPS 权限，结果并不精确。

- 普通查询依次尝试 https://api.ipify.org、https://myip.ipip.net/json 和 https://api.ip.sb/ip，取得 IP 后停止。IPv6 单独查询 https://api6.ipify.org。
- 查询国家或地区时，应用将待查 IP 放入网址路径，先请求 ipapi.co，再按需请求 ipwho.is，均使用 HTTPS。
- 详情查询先访问 http://ip-api.com/json/，失败后依次尝试 https://ipapi.co/json/ 和 https://ipwho.is/。详情包括 IP、城市、估算经纬度和运营商等。ip-api.com 使用明文 HTTP，网络路径上的第三方可读取或篡改请求和响应。

## 2. 组网与其他联网

- VPN 授权用于创建虚拟网卡。路由决定哪些流量进入隧道，默认路由可覆盖大部分设备流量。EasyTier 核心与节点和网络探测服务通信。对端、中继和出口节点能观察连接地址、时间和流量大小，出口节点还能读取未加密内容。请只使用可信节点。
- 连接配置服务器时，服务器收到连接请求和配置中的认证信息。通过网址导入配置时，应用访问你指定的地址。DNS 解析器可见查询域名。
- 在线壁纸按需从 www.loliapi.com（/acg/pe/、/acg/）和 t.alcy.cc（/mp/、/pc/）下载。直连来源失败后，应用向 api.waifu.pics/sfw/waifu 请求图片地址。下载还会访问返回的图片主机和重定向目标。
- 启动和手动检查更新时，应用访问 api.github.com 的 Releases 接口。下载更新会访问发布文件地址及重定向目标。
- 在「开源软件声明」中点击许可证或项目名称，系统会将网址交给浏览器或关联应用，打开 www.apache.org、www.gnu.org、developer.android.com 或 github.com。仅浏览表格时，组件清单从安装包读取。
- 第三方服务能看到来源 IP、请求时间和发给它的查询内容。服务可在境外运行，数据处理和日志留存遵循各自的政策。

## 3. 存储、日志与删除

- JSON 配置保存在内部 filesDir/configs，应用还尝试写入专属外部目录 Android/data/com.easytier.easytiervpn/files/configs。内部配置缺失时可从外部副本恢复。这些目录无需全文件访问权限。壁纸缓存位于 filesDir/bg，偏好设置和政策缓存保存在应用私有存储。
- 开启应用日志后，AppLogger 将记录写入内存缓冲区和 Android 日志系统（Logcat）。标准档最多显示 100 条、最近 3 天的记录，严格档为 30 条、最近 6 小时。这些限制只针对应用内缓冲区。应用、核心和系统日志中的诊断信息包括连接时间、IP、节点、路由、错误、配置片段或带参数的配置网址。分享前请检查并脱敏。
- 分享配置会在 filesDir/share 生成文件。导出、复制或分享前，请检查接收方并移除网络密码、私钥、令牌和网址中的凭据。持有这些信息的人可借此访问网络。
- 清除数据或卸载时，Android 通常删除应用专属数据。请检查外部存储中的残留副本。卸载不会撤回导出文件、备份或他人收到的副本。请手动删除、联系接收方清理并更换已泄露的密钥。

## 4. 权限与选择

联网和读取网络状态使用 Android 普通权限。前台服务维持 VPN，通知显示连接状态和下载进度。系统按需请求 VPN 授权、通知权限、电池优化豁免和安装更新包的权限。拒绝 VPN 授权将无法建立隧道。关闭通知会限制提醒，保留电池优化会让后台服务受系统限制，拒绝安装权限会阻止应用安装更新。

## 5. 政策更新与联系

启动后及打开政策页时，应用从 raw.githubusercontent.com 获取项目 main 分支的 PRIVACY.md，失败后依次尝试 ghfast.top 和 raw.gitmirror.com。应用缓存正文，启动检查发现正文哈希与已确认版本不同时提示阅读。离线时优先显示缓存，没有缓存时显示随包副本。可在设置的「关于 Orbit」中查看政策和许可声明。

隐私咨询请使用公开 Issues。涉及敏感信息时，请只请求私下联系，切勿公开漏洞细节、IP、配置、密钥或日志。

https://github.com/amelia4angela/orbit-easytier-android/issues

<!-- lang:en -->

# Orbit Privacy Policy

Updated 2027-01-02

Orbit (com.easytier.easytiervpn) is an independent third-party EasyTier client for Android. You do not need an Orbit account. The app includes no analytics or advertising SDKs. Your chosen network service can require separate authentication.

## 1. Public IP and approximate location

The main screen automatically checks your public IP periodically and rechecks after network changes, even before the VPN connects. On a direct connection, providers see your network’s public IP. IP-based location estimates are approximate and require no GPS permission.

- Standard checks try https://api.ipify.org, https://myip.ipip.net/json and https://api.ip.sb/ip in order until one returns an IP. IPv6 checks use https://api6.ipify.org separately.
- Country or region lookups include the queried IP in the URL path, first at ipapi.co and then at ipwho.is if needed. Both use HTTPS.
- Detailed checks try http://ip-api.com/json/ first, then https://ipapi.co/json/ and https://ipwho.is/ on failure. Results include IP, city, estimated coordinates and ISP. The ip-api.com request uses unencrypted HTTP. Intermediaries can read or alter requests and responses.

## 2. VPN and other connections

- VPN approval lets Orbit create a virtual network interface. Routes select traffic for the tunnel. A default route can cover most device traffic. EasyTier communicates with peers and network discovery services. Peers, relays and exits can observe addresses, timing and traffic volume. Exits can also read unencrypted content. Use trusted nodes only.
- Configuration servers receive connection requests and authentication details from your settings. Importing a profile by URL contacts the address you specify. DNS resolvers see queried domains.
- Online wallpapers download on demand from www.loliapi.com (/acg/pe/, /acg/) and t.alcy.cc (/mp/, /pc/). If direct sources fail, Orbit requests an image URL from api.waifu.pics/sfw/waifu. Downloads also contact returned image hosts and redirect targets.
- Startup and manual update checks use the Releases API at api.github.com. Downloads contact release hosts and redirect targets.
- Tapping a license or project name in Open Source Software Notice sends the URL to your browser or associated app to open www.apache.org, www.gnu.org, developer.android.com or github.com. Viewing the table alone reads the bundled inventory.
- Third parties see your source IP, request time and queries sent to them. Services can operate abroad. Each provider controls its data handling and log retention.

## 3. Storage, logs and deletion

- Orbit saves JSON profiles in internal filesDir/configs and attempts a copy in app-specific external storage at Android/data/com.easytier.easytiervpn/files/configs. External copies can restore missing internal profiles. These directories require no all-files access. Orbit caches wallpapers in filesDir/bg and stores preferences and policy text in private app storage.
- When enabled, AppLogger writes to an in-memory buffer and Android’s Logcat. Standard mode shows up to 100 entries from the last 3 days. Strict mode shows up to 30 from the last 6 hours. These limits apply only to the app buffer. App, core and system diagnostics include connection times, IPs, peers, routes, errors, profile fragments or configuration URLs with parameters. Review and redact logs before sharing.
- Sharing a profile creates a file in filesDir/share. Before exporting, copying or sharing, check the recipient and remove network passwords, private keys, tokens and credentials in URLs. Anyone holding these details could gain network access.
- Android normally removes app-specific data when you clear data or uninstall. Check external storage for remaining copies. Uninstalling does not recall exports, backups or copies held by others. Delete them manually, ask recipients to remove copies and rotate exposed keys.

## 4. Permissions and choices

Internet and network state access use normal Android permissions. A foreground service maintains the VPN. Notifications show connection status and download progress. Android requests VPN approval, notification permission, battery optimization exemptions and permission to install updates as needed. Without VPN approval the tunnel cannot start. Disabling notifications limits alerts. Battery optimization restricts background operation. Denying installation permission blocks in-app installation of updates.

## 5. Policy updates and contact

After startup and when you open this page, Orbit fetches PRIVACY.md from the project’s main branch at raw.githubusercontent.com, trying ghfast.top and raw.gitmirror.com in order on failure. Orbit caches the text. The startup check prompts you to review it when its hash differs from the accepted version. Offline, Orbit shows the cache first and the bundled copy if no cache exists. About Orbit in Settings provides this policy and license notices.

Use public Issues for privacy inquiries. For sensitive matters, request private contact only. Never post vulnerability details, IPs, profiles, keys or logs publicly.

https://github.com/amelia4angela/orbit-easytier-android/issues
