# APK 发布说明模板

在每个 APK 的下载页填写下列信息，提供同等便利、无需额外付费的对应源码下载。发布前逐个验证链接，保留与二进制同步的源码访问。请勿把未核实的构建记录写成已验证。

- Orbit 版本、tag、完整 Git commit、该提交的源码归档链接、修改摘要与日期
- 各 APK 的 ABI、SHA-256 和所含 JNI 库的 SHA-256
- 每个 ABI 对应的 EasyTier 版本、完整 commit、源码归档、实际补丁及子模块、依赖锁、工具链、构建参数和控制脚本
- [构建、替换原生库及自行签名说明](../SOURCE_AVAILABILITY.md)（发布时链接本次提交的版本，附适用的安装信息）
- Orbit GPL-3.0-only，第三方组件各依其许可。附 LICENSE、NOTICE、第三方清单、无担保声明及 APK 内 assets/licenses/ 路径

发布前对照 releaseRuntimeClasspath、原生依赖和最终 APK 刷新清单，核对根目录材料、glass/NOTICE 与 assets 内副本一致。
