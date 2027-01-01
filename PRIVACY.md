# Orbit 隐私政策

更新日期 2027-01-02

Orbit（com.easytier.easytiervpn）是 EasyTier 的独立第三方 Android 客户端。以下说明适用于 Orbit 客户端。网络服务的运营者会按各自政策处理收到的数据。

## 1. 出口 IP 与大致位置

即使尚未连接 VPN，界面也可能自动、定期探测出口 IP，网络变化时可能重新查询。此时服务商可能看到你的真实公网 IP。查询不需要 GPS 权限，但可以根据 IP 推算国家、地区、城市、经纬度和运营商，结果可能不准确。

- 获取 IPv4 或 IPv6 时可能访问 https://api.ipify.org、https://api6.ipify.org、https://myip.ipip.net/json 和 https://api.ip.sb/ip。
- 归属地和网络详情查询可能访问 https://ipapi.co/json/、https://ipwho.is/，也可能在网址路径中向这两家服务发送待查 IP。
- 详情查询还会尝试 http://ip-api.com/json/ 。该接口使用明文 HTTP，沿途第三方可能读取或篡改请求和响应，包括 IP、推算位置和网络信息。

## 2. 组网和其他联网

- EasyTier 核心会与节点和网络探测服务通信。连接配置服务器时，该服务器可接收连接请求及相关认证信息。所用 DNS 解析器可看到查询域名。
- VPN 授权允许创建虚拟网卡。路由决定哪些流量进入隧道，默认路由可能覆盖大部分设备流量。对端、中继和出口节点可能看到地址、时间、流量大小等信息，出口还可能读取未加密的内容。请只使用可信的网络和节点。
- 更新检查访问 api.github.com 的 Releases 接口，下载更新会连接发布文件地址及重定向服务。启动时可能从 raw.githubusercontent.com 获取本政策，失败时尝试 ghfast.top 和 raw.gitmirror.com 镜像。
- 服务商可能位于境外，能看到来源 IP、请求时间及发送给它的查询内容。其日志留存和删除由服务商管理。

## 3. 配置、日志与删除

- 配置以 JSON 保存在应用内部 filesDir/configs，并尝试写入应用专属外部目录 getExternalFilesDir("configs")，通常为 Android/data/com.easytier.easytiervpn/files/configs。内部文件缺失时可能从外部副本恢复。访问这些目录不需要全文件访问权限。
- 分享时可能在 filesDir/share 生成文件。导出、复制或分享配置前，请检查并移除网络密码、私钥、令牌和含凭据的网址。收到这些信息的人可能获得网络访问权。
- 应用日志、核心日志和 Android 系统日志可能包含 IP、节点、路由、配置片段或带参数的配置 URL。各类日志保留时间不同，分享前请逐项脱敏。
- 清除应用数据或卸载通常会删除应用专属数据。外部存储副本、导出文件、备份或已分享的副本仍可能保留，请检查并手动删除，必要时联系接收方并更换泄露的密钥。

## 4. 权限与选择

网络访问和网络状态属于系统普通权限。前台服务用于维持 VPN，通知用于连接状态和下载进度。系统可要求你授权 VPN、通知、忽略电池优化或安装更新包。拒绝相应授权可能影响组网、提醒、后台连接或安装。导入导出时请核对所选文件和接收应用。

## 5. 政策更新和联系

政策来自项目 main 分支的 PRIVACY.md。应用会缓存文本并用哈希比较已确认的版本，内容变化时可能提示重新确认。离线时可使用缓存或内置副本，可能与线上版本不同。设置中的「关于 Orbit」可查看政策及 GPL-3.0-only 和第三方许可。

维护者和隐私咨询可使用公开 Issues。未公布隐私邮箱或已确认的私密安全渠道。如涉及敏感信息，请仅请求私下联系，切勿公开漏洞细节、IP、配置、密钥或日志。

https://github.com/amelia4angela/orbit-easytier-android/issues

<!-- lang:en -->

# Orbit Privacy Policy

Updated 2027-01-02

Orbit (com.easytier.easytiervpn) is an independent third-party EasyTier client for Android. This policy describes the client. Network operators handle the data they receive under their own policies.

## 1. Public IP and approximate location

The interface may check your public IP automatically and periodically, even before the VPN connects, and repeat checks after network changes. Providers may see your actual public IP. Without GPS permission, an IP lookup can estimate country, region, city, coordinates and ISP. Estimates may be inaccurate.

- IPv4 and IPv6 checks may contact https://api.ipify.org, https://api6.ipify.org, https://myip.ipip.net/json and https://api.ip.sb/ip.
- Location and network lookups may contact https://ipapi.co/json/ and https://ipwho.is/ and may send the queried IP in the URL path to either service.
- Detailed checks also try http://ip-api.com/json/ over unencrypted HTTP. Intermediaries could read or alter requests and responses, including IP, estimated location and network details.

## 2. VPN and other connections

- The EasyTier core communicates with peers and network discovery services. A configuration server you connect to may receive connection requests and authentication data. DNS resolvers can see queried names.
- VPN approval allows a virtual network interface. Routes select traffic for the tunnel. A default route may cover most device traffic. Peers, relays and exit nodes may see addresses, timing and traffic volume. Exits may also read unencrypted content. Use trusted networks and nodes.
- Update checks use the Releases API at api.github.com. Downloads contact release hosts and redirect targets. At startup Orbit may fetch this policy from raw.githubusercontent.com and try ghfast.top and raw.gitmirror.com as fallback mirrors.
- Providers may operate abroad and see your source IP, request time and queries sent to them. They control retention and deletion of their logs.

## 3. Configurations, logs and deletion

- Orbit saves JSON profiles in internal filesDir/configs and attempts a copy in app-specific external storage via getExternalFilesDir("configs"), usually Android/data/com.easytier.easytiervpn/files/configs. Missing internal profiles may be restored from these copies. These directories do not require all-files access.
- Sharing may create files in filesDir/share. Before exporting, copying or sharing, check for and remove network passwords, private keys, tokens and credentials in URLs. Recipients could gain network access.
- App, core and Android system logs may contain IPs, peers, routes, configuration fragments or configuration URLs with query parameters. Retention varies. Redact sensitive fields before sharing logs.
- Clearing data or uninstalling normally removes app-specific data. External copies, exports, backups and shared files may survive. Check and delete them manually, contact recipients if necessary and rotate exposed keys.

## 4. Permissions and choices

Internet and network state access are normal Android permissions. A foreground service keeps the VPN running. Notifications show status and download progress. Android may ask for VPN approval, notification access, battery optimization exemptions or permission to install updates. Declining may affect connectivity, alerts, background operation or installation. Check selected files and recipients when importing or exporting.

## 5. Policy updates and contact

The source is PRIVACY.md on the project's main branch. Orbit caches text and compares its hash with the accepted version. Changes may prompt review. Cached or bundled offline copies may differ from the online version. About Orbit in Settings provides the policy, GPL-3.0-only and third-party license information.

Use public Issues for maintainer and privacy inquiries. No privacy email or verified private security channel is listed. For sensitive matters, request private contact only. Never post vulnerability details, IPs, profiles, keys or logs publicly.

https://github.com/amelia4angela/orbit-easytier-android/issues
