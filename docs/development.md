# Wings 开发与技术说明

本文档面向贡献者与维护者，汇总源码结构、构建命令、测试方法以及平台底层的技术约束。面向最终用户的安装与使用说明请见 [README.md](../README.md)。

## 模块与架构

- Android 入口 `:android-app` 负责 Compose 页面、ViewModel 生命周期、VPN 服务和 KernelSU，`:android-bindings` 封装 Rust 原生库和 UniFFI 绑定。
- Android 和桌面端共用的配置列表操作、首页概览采样、连接列表刷新、代理组选择与测速、VPN 会话状态及界面缩放算法位于 [shared/src/commonMain](../shared/src/commonMain/)。两个目标运行同一套[业务回归测试](../shared/src/commonTest/)。
- Android、桌面和 iOS 共用 [wings-core 的内核生命周期 API](../rust/wings-core/src/runtime.rs)。桌面普通代理和 TUN worker 直接调用 Rust API。[wings-android](../rust/wings-android/) 将 Android 宿主、共享内核和控制器链接为每个 ABI 一份 `libwings_core.so`，`just generate-bindings` 从中生成 Kotlin 绑定。[wings-controller](../rust/wings-controller/) 负责节点切换、测速和统计等控制请求。
- 页面、服务和原生传输的状态转换及回归测试入口见 [应用状态与业务边界](state-and-business-boundaries.md)。

## Android 构建

构建 Android APK 需要 JDK 25、Android SDK 和指定版本的 NDK。SDK 与 NDK 版本分别记录在 [Android 构建配置](../android-app/build.gradle.kts) 和 [Gradle 属性](../gradle.properties) 中。

为 Rust 安装 `aarch64-linux-android`、`armv7-linux-androideabi` 和 `x86_64-linux-android` 三个目标，并准备 `cargo-ndk`、`just` 和 Node.js 22.12+（含 npm）。生成绑定还需要 `sh`。

| 命令 | 用途 |
| --- | --- |
| `just generate-bindings` | 每次修改 Rust 后更新 Kotlin 绑定 |
| `./gradlew --configure-on-demand :shared:jvmTest` | 只用 JDK 25 运行共享业务测试，无需安装 Android SDK 或 Rust 工具链 |
| `./gradlew :shared:jvmTest :shared:testAndroidHostTest` | 在开发机上运行共享层的 JVM 和 Android 宿主测试 |
| `./gradlew :controller:jvmTest :controller:testAndroidHostTest` | 分别用桌面和 Android 的 UniFFI 绑定测试控制器适配层。Android 绑定需先运行 `just generate-bindings` 生成 |
| `just phone` | 构建仅含 `arm64-v8a` 的 Debug APK |
| `just build` | 构建三架构 Debug APK（Windows 可用 `.\gradlew.bat :android-app:assembleDebug`） |
| `just module` | 生成三架构模块包 `build/kernelsu/wings-tproxy.zip` |

生成绑定、构建 APK 和打包 KernelSU 模块时，Rust 产物都会写入 Cargo 配置的 target 目录。可在 `.cargo/config.toml` 中设置 `build.target-dir`，或通过环境变量 `CARGO_TARGET_DIR` 临时覆盖。

### Android 包名与 LocalSend 同机传输说明

- 正式包名为 `rs.wings.android`，调试包名为 `rs.wings.android.dev`。
- Android 最低支持 Android 7.0（API 24），分发 `arm64-v8a`、`armeabi-v7a`、`x86_64` 分包以及通用包。
- 在同一台手机上通过 LocalSend 迁移配置时，两端应用均需包含同机传输修复并处于 Wi-Fi 或以太网环境。

### KernelSU TPROXY 技术说明

- 「接管系统 DNS」默认将非回环单播的 TCP/UDP 53 流量交给 Clash DNS。严格私人 DNS 和应用内 DoH 走各自的加密通道。
- 关闭 IPv6 时，TPROXY 会阻断普通应用的对外 IPv6 流量，IPv4 仍由 Clash 处理。停止代理后会移除阻断规则。启用 IPv6 需要系统内核支持 IPv6 TPROXY。
- 模块占用 fwmark 第 28 位（`0x10000000`）。请确保系统和其他模块未占用该位，并为出站 `routing-mark` 避开该位。
- 运行统计与网络诊断可在 KernelSU 管理器的模块 WebUI 中查看。

## 桌面端构建与技术约束

从源码运行需要 JetBrains Runtime 25 SDK（JBRSDK）、Rust 和宿主平台的 C/C++ 编译工具链。在仓库根目录执行以下命令，Windows 使用 `.\gradlew.bat`：

| 命令 | 用途 |
| --- | --- |
| `./gradlew --configure-on-demand :desktop-app:run` | 启动 Compose 桌面窗口 |
| `./gradlew --configure-on-demand :desktop-app:test` | 使用随应用构建的 clash-rs 运行本地回环测试 |
| `./gradlew --configure-on-demand :desktop-app:createDistributable` | 生成自带 JVM 和代理内核的应用目录 |
| `./gradlew --configure-on-demand :desktop-app:packageDistributionForCurrentOS` | 在目标系统上构建 Windows MSI、macOS DMG 或 Linux DEB |

### 桌面端配置与运行约束

- JVM 和 Native 共用主目录下的 `.wings/desktop/preferences.json`。新版 JVM 首次启动时从 Java Preferences 补入缺少的字段，保留文件中已有的值。两个版本同时运行时，重新打开窗口可加载另一端保存的设置。
- 订阅下载支持自定义 User-Agent 与无需认证的 HTTP / SOCKS5 代理（需包含协议、主机和端口）。订阅下载上限为 8 MiB，TUN 模式配置上限为 2 MiB（UTF-8）。订阅链接和下载的配置以明文保存在用户主目录的 `.wings/desktop` 下。
- **HTTP / SOCKS 模式**：内核按配置文件所在目录解析相对路径。若配置未定义入站、入站提供者或 TUN，默认监听 `127.0.0.1:7890`。关闭窗口会停止此内核。
- **TUN 模式**：接管 IPv4 和 IPv6 流量，需使用内联代理、代理组和规则。服务管理 TUN 设备、入站和控制器，遇到不支持的字段会提示字段名。依赖外部提供者、文件证书或自定义动态库的配置需使用 HTTP / SOCKS 模式。状态为「运行中」时总览显示内核 PID。
- **窗口**：默认无边框窗口；Windows 和 macOS 使用 JBR 原生窗口按钮，Linux 使用应用内窗口按钮。

| 平台 | TUN 服务运行条件 |
| --- | --- |
| Windows | 将 MSI 安装到默认的 `Program Files\Wings`。安装服务时确认 UAC 提示，之后由桌面账号按需启动 `WingsTun`。仅在配置启用 Clash DNS 时为 TUN 接口设置 DNS 并接管 UDP 53。 |
| Linux | 需要 systemd、iproute2、可用的 `/dev/net/tun` 和支持 `pkexec` 的桌面授权代理。服务使用路由表 30421 和规则优先级 30419–30421，启动时检查冲突。保留系统 DNS 设置。 |
| macOS | 安装时按系统提示授权，launchd 管理 `rs.wings.tun`。保留系统 DNS 设置。 |

### 桌面 TUN 回归测试

- Linux：构建应用目录后运行 `sudo python3 desktop-app/src/test/tun/linux.py /绝对路径/wings-desktop-core`；追加打包的 `Wings/bin/Wings` 路径可同时验证两次窗口关闭（需要可用的 X11 显示和 Python 的 `python-xlib`）。
- Windows：在一次性虚拟机中安装 MSI 和服务后，以绑定的普通用户运行 `desktop-app/src/test/tun/windows.ps1`。两个脚本均检查双栈 TCP 回显、节点切换以及停止前后的网络状态。
- Windows x64 的 MSI 升级、配置解析和无窗口 TUN 回归分别使用独立的 QEMU 差分盘。来宾配置、测试命令和验收条件见 [Wings QEMU 测试指南](../.github/docs/qemu/README.md)。

## iOS 控制器构建

在 macOS 上安装 Xcode，运行 `rustup target add aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios`，然后在仓库根目录执行 `just ios-controller`。

生成的 Swift 包 `build/ios/WingsController` 适用于 iOS 15+，包含设备和模拟器静态库。Packet Tunnel 扩展负责网络设置，可通过 `WingsCore` 的 `startClash(profile:workDir:)` 传入准备好的 Clash YAML 和可写工作目录，在返回的实例上调用 `shutdown()` 和 `awaitStopped()`。已有的 `WingsController` 产品继续提供 `ClashController(socketPath:)`，用于连接扩展可访问的 Clash Unix socket。

## Android 模拟器流量测试（Android 10+）

`just test-emulator` 在本地构建调试 APK 和 KernelSU 模块，启动一次只读的模拟器，依次测试 VPN / TPROXY、IPv6 开关和 Fake-IP 开关的全部 8 种组合。测试前后会在停止代理的状态下校验 IPv4 和 IPv6 回显。逐组结果保存在 `build/emulator-tests/<运行目录>/results.json`，同目录包含宿主机的 TCP、UDP 回显记录。任一组合失败时命令返回非零状态。

运行需要项目的 Android 构建环境、`just`、`uv` 和一个 API 35 KernelSU 测试 AVD。AVD 需要支持 `adb shell su 0`，并预先向调试包 `rs.wings.android.dev` 授予 root，能通过 `10.0.2.2` 和 `fec0::2` 访问宿主机，并能解析和连接 `example.com:443`。默认使用 `ClashKsu35` 和 `~/.android/ksu-clash-api35/ramdisk-ksu.img`，可用 `CLASH_TEST_AVD`、`CLASH_TEST_RAMDISK` 指定匹配的 AVD 和 ramdisk。命令会在宿主机的两个回环地址上启动端口为 `39007` 的回显服务，并在结束后关闭服务和测试模拟器。

GitHub Actions 在 PR 和主分支构建中将同一次构建的调试 APK 和模块交给独立的 Ubuntu runner。它创建一次性的 API 35 KernelSU AVD，执行 `just test-emulator --prebuilt`。八组测试全部通过后，可在该次运行的 Artifacts 中下载 `emulator-report-<SHA>-<attempt>`，其中包含 `results.json`。推送到 `main` 会触发构建和测试，保留现有的 `latest` 预发布。要更新 `latest`，在 GitHub Actions 的 `CI Build` 中选择 `main` 并手动运行。Android 构建、桌面打包和模拟器测试全部通过后，工作流才会发布测试版。

要在 runner 上交互排查，用 `gh run rerun <run-id> --job <emulator-job-id> --debug` 重跑模拟器作业。从 `Open Upterm for a debug re-run` 步骤复制 SSH 命令，使用 GitHub 账号已登记公钥对应的私钥连接。普通步骤结束后，Upterm 最多等待 15 分钟供调试者接入。

### 独立探针与手动测试

在已安装 `traffic-test` 调试 APK 和 androidTest APK 的设备上，也可以单独运行探针：

```sh
adb -s <serial> shell am instrument -w -r -e class rs.wings.traffictest.TrafficProbeTest rs.wings.traffictest.test/androidx.test.runner.AndroidJUnitRunner
```

`INSTRUMENTATION_STATUS: probes=` 后是单行 JSON。每个探针返回耗时以及结果值或错误；八组组合各自的通过条件由宿主脚本判定。可用 `-e v4`、`-e v6`、`-e port` 指定回显目标，`-e domain`、`-e range6` 指定 DNS/TLS 域名和预期 IPv6 地址池。

手动测试步骤：

1. 在宿主机运行 `python traffic-test/echo_server.py`，并通过 `.\gradlew.bat :traffic-test:installDebug` 安装「流量测试」。
2. 先关闭代理，以默认目标 `10.0.2.2:39007` 测试 TCP、UDP 和系统 DNS。
3. 将「流量测试」纳入代理范围，启动代理后再次测试。
4. 验证远端节点时，将目标改为该节点可达的回显服务，结合请求编号、来源地址和 Clash 日志确认实际路径。

- **测试 TPROXY 的 IPv6 阻断**：在宿主机另开终端运行 `python traffic-test/echo_server.py --bind ::1`。在支持宿主别名 `fec0::2` 的模拟器上，先停止代理，用「流量测试」确认该地址的 TCP 和 UDP 均能回显。关闭「启用 IPv6」并启动 TPROXY 后，两项均应失败，IPv4 目标 `10.0.2.2` 的两项仍应通过。停止代理后，IPv6 回显应恢复。
- **测试 VPN 的 IPv6 Fake-IP**：在设置中打开「启用 IPv6」和「启用 Fake IP」，并将配置中的 `dns.fake-ip-range6` 与「流量测试」中的预期 IPv6 网段设为同一地址池，例如 `fdfe:dcba:9876::1/64`。探针通过时会显示分配的 IPv6 地址和协商的 TLS 版本。
