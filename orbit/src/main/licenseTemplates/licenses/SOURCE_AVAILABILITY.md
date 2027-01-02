# Orbit 对应源码与构建

从 [Releases](https://github.com/amelia4angela/orbit-easytier-android/releases) 选择与 APK 匹配的发布记录。按该页的 Git tag 和完整 commit 获取源码，核对 APK 的 ABI 和摘要。仓库归档地址为 `https://github.com/amelia4angela/orbit-easytier-android/archive/<完整提交号>.zip`。另取同页的原生源码、补丁和构建材料。历史版本如缺材料，请通过[公开 Issues](https://github.com/amelia4angela/orbit-easytier-android/issues)注明版本、ABI 和缺项，请勿公开个人数据或密钥。

## 构建客户端

准备 JDK 21、Android SDK Platform 37 和 Build Tools 36.0.0，设置 ANDROID_HOME。Debug 和 Release 均读取本地签名配置。自行创建密钥库，在用户目录的 `.gradle/gradle.properties` 配置 orbitStoreFile（绝对路径）、orbitStorePassword、orbitKeyAlias 和 orbitKeyPassword，不要提交密钥或密码。

```sh
git clone https://github.com/amelia4angela/orbit-easytier-android.git
cd orbit-easytier-android
git checkout --detach <发布页给出的完整提交号>
git rev-parse HEAD
./gradlew :orbit:assembleDebug
```

将尖括号及其内容替换成实际值。产物在 `orbit/build/outputs/apk/debug/`。默认打包仓库中的 JNI 库。自行签名的包通常不能覆盖签名不同的安装，请先妥善备份配置。

## v{{VERSION}} 源码树的原生组件

Orbit 提交 `4c1781825392e5ed0c1affdb161031e76c480512` 记录四个 ABI 更新至 EasyTier 2.7.2。arm64-v8a、armeabi-v7a、x86_64 可查到 `2.7.2-2d5d1c9e-20261223`。x86 未核实相同版本串。短提交对应 [EasyTier 2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c](https://github.com/EasyTier/EasyTier/tree/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c)（[源码 ZIP](https://github.com/EasyTier/EasyTier/archive/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c.zip)）。

解压后按上游 [JNI README](https://github.com/EasyTier/EasyTier/blob/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c/easytier-contrib/easytier-android-jni/README.md) 准备 Rust、Android NDK、cargo-ndk 和目标工具链。在 `easytier-contrib/easytier-android-jni/` 运行 [build.sh](https://github.com/EasyTier/EasyTier/blob/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c/easytier-contrib/easytier-android-jni/build.sh)。修改核心后，将生成的同名库按架构替换到 `orbit/src/main/jniLibs/<ABI>/libeasytier_android_jni.so`，重新构建并自行签名。可用以下摘要核对仓库输入文件。

```
f554c6a68e0631278229a1c20d4149f89029bafb73cb3c7c6f36b8f04736425e  orbit/src/main/jniLibs/arm64-v8a/libeasytier_android_jni.so
e2fb15cd6a268f3ad40d0cd5771499fceb98fac47fe12b313c51d030eb3477e7  orbit/src/main/jniLibs/armeabi-v7a/libeasytier_android_jni.so
4a5661fa1848c224a10fa690ab975f42d2ae4f72b0c0b2a6639b053cc809cbbc  orbit/src/main/jniLibs/x86/libeasytier_android_jni.so
dfe867e36a76caac75bbd14332eb14a4f9ce03a256f9a78cc21aa82cd63562c9  orbit/src/main/jniLibs/x86_64/libeasytier_android_jni.so
```

Orbit 的 tools/ 仅有自测工具。未取得该批原生库的完整构建记录，实际参数、工具链、补丁和各 ABI 与上游源码的一致性未核实。上游脚本仅供重建参考。发布者须按 releases/README.md 补齐实际对应源码，单独下载含预编译库的 Orbit 归档无法取得全部原生源码。
