# Wings

Wings 是基于 clash-rs 的 Android 和桌面代理客户端。Android 7.0（API 24）及以上版本支持 VPN 分应用代理。安装 KernelSU 模块后，可用 TPROXY 代理设备的 TCP 和 UDP 流量，并保留系统 VPN 槽位。

## Android 下载

按设备架构选择 `arm64-v8a`、`armeabi-v7a` 或 `x86_64` 的 APK，也可以安装包含三种架构的通用包。[下载 APK](https://github.com/rust-proxy/Wings/releases)

Wings 的正式包名为 `rs.wings.android`，调试包名为 `rs.wings.android.dev`。原 Clash Android 用户可以保留旧应用，另外安装 Wings。

在同一台手机上通过 LocalSend 迁移配置，两个应用都需要安装包含同机传输修复的版本，并连接 Wi-Fi 或以太网。在 Wings 的「配置 → 添加配置」中选择「从 LocalSend 接收」，切到 Clash Android，在配置菜单中点「分享」并选择 Wings，再切回 Wings 确认接收。仍在使用未经修复的旧版时，可以通过同一局域网中的第二台设备中转，也可以在 Wings 中导入原 YAML 文件或重新添加订阅。

## 桌面端

从[发布页](https://github.com/rust-proxy/Wings/releases)下载 Windows MSI、macOS DMG 或 Linux DEB 安装包。

Windows 上直接运行新的 MSI 即可覆盖安装同版本或更早的发布包。安装后可从开始菜单或桌面的 Wings 快捷方式启动应用。

横向窗口使用左侧导航，纵向或正方形窗口使用底部导航。停止代理后，可在「配置」页逐个添加本地 Clash YAML，或点击「添加订阅」填写名称和可信的 HTTP(S) 链接。点击配置名称切换配置。卡片显示配置类型和文件大小，点击「校验」可检查文件是否适用于当前代理模式。本地配置可以重命名，移除时保留原文件。

添加或编辑订阅时，可按需填写 User-Agent 和下载代理地址。代理支持无需认证的 HTTP 或 SOCKS5，地址需包含协议、主机和端口。编辑订阅可更改名称和下载选项，原订阅链接保持不变。点击「刷新」后，Wings 使用新的下载选项获取配置，校验通过后才替换旧文件。订阅下载上限为 8 MiB，TUN 模式的配置上限为 2 MiB。订阅链接和下载的配置以明文保存在用户主目录的 `.wings/desktop` 下。

在「设置 → 代理模式」选择 HTTP / SOCKS 或 TUN。回到「总览」，点击电源按钮启动或停止代理。总览显示累计流量、实时上传和下载速率、活跃连接数及内存占用。HTTP / SOCKS 模式下，点击「复制地址」可复制监听地址和端口。

点击活跃连接数或从导航进入「连接」，可查看连接总数、匹配数和累计流量，按主机、IP、协议、入站类型、规则或节点筛选连接。代理链按入口组到出口节点的顺序显示。点击「暂停刷新」可保留当前列表继续筛选，点击「继续刷新」恢复更新。使用旧版 TUN 服务时需先更新服务。

「代理」页显示各组的类型、节点数和当前节点。可按名称搜索节点、测速并按延迟升序排列，Selector 组支持手动切换节点。内容区较宽时，代理组和节点并排显示。单栏时，点选代理组查看节点，点击返回按钮可切换代理组。

- **HTTP / SOCKS** 是默认模式。启动后，将需要代理的应用指向「总览」中的监听地址。内核按配置文件所在目录解析相对路径。如果配置没有定义入站、入站提供者或 TUN，默认监听 `127.0.0.1:7890`。关闭窗口会停止此内核。
- **TUN** 接管 IPv4 和 IPv6 流量。首次启动时，按系统提示授权为当前桌面账号安装后台服务。状态变为「运行中」后，「总览」会显示内核 PID。关闭窗口后，正在传输的连接继续工作。重新打开 Wings 会接回当前会话。停止代理会释放 TUN，移除服务添加的路由及接口 DNS。

| 平台 | TUN 服务运行条件 |
| --- | --- |
| Windows | 将 MSI 安装到默认的 `Program Files\Wings`。安装服务时确认 UAC 提示，之后由桌面账号按需启动 `WingsTun`。 |
| Linux | 需要 systemd、iproute2、可用的 `/dev/net/tun` 和支持 `pkexec` 的桌面授权代理。服务使用路由表 30421 和规则优先级 30419–30421，启动时检查冲突。 |
| macOS | 安装时按系统提示授权，launchd 管理 `rs.wings.tun`。 |

Windows 仅在配置启用 Clash DNS 时为 TUN 接口设置 DNS 并接管 UDP 53。Linux 和 macOS 保留系统 DNS 设置。

TUN 模式读取最多 2 MiB 的 UTF-8 配置。请使用内联代理、代理组和规则。服务管理 TUN 设备、入站和控制器；遇到不支持的字段会提示字段名。依赖外部提供者、文件证书或自定义动态库的配置可以使用 HTTP / SOCKS 模式。

升级应用后，在 TUN 停止时进入「设置」，点击「更新服务」同步后台内核。「卸载服务」会移除该服务及其私有工作目录。

在「设置」中可切换语言（跟随系统、简体中文或 English）和主题（跟随系统、浅色或深色），也可在 75%–150% 之间调整界面缩放。点击百分比恢复至 100%。在「关于 Wings」中查看当前版本。

桌面端默认使用无边框窗口。Windows 和 macOS 使用 JBR 原生窗口按钮，Linux 使用应用内窗口按钮。拖动顶部空白区域可以移动窗口。重新打开 Wings 时会恢复上次关闭时的窗口大小和最大化状态。

从源码运行需要 JetBrains Runtime 25 SDK（JBRSDK）、Rust 和宿主平台的 C/C++ 编译工具链。在仓库根目录执行以下命令。Windows 使用 `.\gradlew.bat`。

| 命令 | 用途 |
| --- | --- |
| `./gradlew --configure-on-demand :desktop-app:run` | 启动 Compose 桌面窗口 |
| `./gradlew --configure-on-demand :desktop-app:test` | 使用随应用构建的 clash-rs 运行本地回环测试 |
| `./gradlew --configure-on-demand :desktop-app:createDistributable` | 生成自带 JVM 和代理内核的应用目录 |
| `./gradlew --configure-on-demand :desktop-app:packageDistributionForCurrentOS` | 在目标系统上构建 Windows MSI、macOS DMG 或 Linux DEB |

桌面 TUN 的流量回归在隔离环境中运行。Linux 在构建应用目录后运行 `sudo python3 desktop-app/src/test/tun/linux.py /绝对路径/wings-desktop-core`；追加打包的 `Wings/bin/Wings` 路径可以同时验证两次窗口关闭，需要可用的 X11 显示和 Python 的 `python-xlib`。Windows 在一次性虚拟机中安装 MSI 和服务后，以绑定的普通用户运行 `desktop-app/src/test/tun/windows.ps1`。两个脚本检查双栈 TCP 回显、节点切换以及停止前后的网络状态。

Windows x64 的 MSI 升级、配置解析和无窗口 TUN 回归分别使用独立的 QEMU 差分盘。来宾配置、测试命令和验收条件见 [Wings QEMU 测试指南](.github/docs/qemu/README.md)。

## Android VPN 快速上手

1. 在「配置」页导入本地文件或订阅链接，然后激活该配置。
2. 回到首页启动代理。首次启动时，按系统提示授予 VPN 连接权限。
3. 如需指定哪些应用走代理，在设置中配置分应用代理。

配置可以随时切换，订阅可以手动更新。订阅下载上限为 8 MiB，下载或校验失败时保留旧配置。也可以通过 LocalSend 在局域网分享配置和订阅链接。

运行后可以切换节点、批量测速，查看流量、内存和活跃连接。连接详情显示命中的规则和代理链。应用支持深色模式、界面缩放，以及稳定版和测试版的应用内更新。

## KernelSU TPROXY

1. 先停止当前代理，然后进入「设置 → 代理模式」选择 KernelSU TPROXY。
2. 点击「安装或更新模块」，在 KernelSU 管理器中确认安装，并在「超级用户」里为 Wings 授予权限。
3. 返回首页启动代理。从最近任务划掉或强行停止 App 后，代理仍会运行。要停止代理并清理规则，请重新打开 App，点击首页的停止按钮。

### DNS、IPv6 与 fwmark 说明

- 「接管系统 DNS」默认将非回环单播的 TCP/UDP 53 流量交给 Clash DNS。严格私人 DNS 和应用内 DoH 走各自的加密通道。
- 关闭 IPv6 时，TPROXY 会阻断普通应用的对外 IPv6 流量，IPv4 仍由 Clash 处理。停止代理后会移除阻断规则。启用 IPv6 需要系统内核支持 IPv6 TPROXY。
- 模块占用 fwmark 第 28 位（`0x10000000`）。请确保系统和其他模块未占用该位，并为出站 `routing-mark` 避开该位。
- 运行统计与网络诊断可在 KernelSU 管理器的模块 WebUI 中查看。

## 截图

<img src="docs/screenshots/overview-running.png" width="230" alt="VPN 运行总览"> <img src="docs/screenshots/proxy-group.png" width="230" alt="代理组节点选择">

[深色模式](docs/screenshots/overview-dark.png) · [宽屏总览](docs/screenshots/overview-wide.png) · [界面缩放](docs/screenshots/ui-scale.png)

## 开发

Android 入口 `:android-app` 负责 Compose 页面、ViewModel 生命周期、VPN 服务和 KernelSU，`:android-bindings` 封装 Rust 原生库和 UniFFI 绑定。Android 和桌面端共用的配置列表操作、首页概览采样、连接列表刷新、代理组选择与测速、VPN 会话状态及界面缩放算法位于 [shared/src/commonMain](shared/src/commonMain/)。两个目标运行同一套[业务回归测试](shared/src/commonTest/)。

Android、桌面和 iOS 共用 [wings-core 的内核生命周期 API](rust/wings-core/src/runtime.rs)。桌面普通代理和 TUN worker 直接调用 Rust API。[wings-android](rust/wings-android/) 将 Android 宿主、共享内核和控制器链接为每个 ABI 一份 `libwings_core.so`，`just generate-bindings` 从中生成 Kotlin 绑定。[wings-controller](rust/wings-controller/) 负责节点切换、测速和统计等控制请求。

在 macOS 上安装 Xcode，运行 `rustup target add aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios`，然后在仓库根目录执行 `just ios-controller`。生成的 Swift 包 `build/ios/WingsController` 适用于 iOS 15+，包含设备和模拟器静态库。Packet Tunnel 扩展负责网络设置，可通过 `WingsCore` 的 `startClash(profile:workDir:)` 传入准备好的 Clash YAML 和可写工作目录，在返回的实例上调用 `shutdown()` 和 `awaitStopped()`。已有的 `WingsController` 产品继续提供 `ClashController(socketPath:)`，用于连接扩展可访问的 Clash Unix socket。

构建 Android APK 需要 JDK 25、Android SDK 和指定版本的 NDK。SDK 与 NDK 版本分别记录在 [Android 构建配置](android-app/build.gradle.kts) 和 [Gradle 属性](gradle.properties) 中。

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

页面、服务和原生传输的状态转换及回归测试入口见 [应用状态与业务边界](docs/state-and-business-boundaries.md)。

### 模拟器流量测试（Android 10+）

`just test-emulator` 在本地构建调试 APK 和 KernelSU 模块，启动一次只读的模拟器，依次测试 VPN / TPROXY、IPv6 开关和 Fake-IP 开关的全部 8 种组合。测试前后会在停止代理的状态下校验 IPv4 和 IPv6 回显。逐组结果保存在 `build/emulator-tests/<运行目录>/results.json`，同目录包含宿主机的 TCP、UDP 回显记录。任一组合失败时命令返回非零状态。

运行需要项目的 Android 构建环境、`just`、`uv` 和一个 API 35 KernelSU 测试 AVD。AVD 需要支持 `adb shell su 0`，并预先向调试包 `rs.wings.android.dev` 授予 root，能通过 `10.0.2.2` 和 `fec0::2` 访问宿主机，并能解析和连接 `example.com:443`。默认使用 `ClashKsu35` 和 `~/.android/ksu-clash-api35/ramdisk-ksu.img`，可用 `CLASH_TEST_AVD`、`CLASH_TEST_RAMDISK` 指定匹配的 AVD 和 ramdisk。命令会在宿主机的两个回环地址上启动端口为 `39007` 的回显服务，并在结束后关闭服务和测试模拟器。

GitHub Actions 在 PR 和主分支构建中将同一次构建的调试 APK 和模块交给独立的 Ubuntu runner。它创建一次性的 API 35 KernelSU AVD，执行 `just test-emulator --prebuilt`。八组测试全部通过后，可在该次运行的 Artifacts 中下载 `emulator-report-<SHA>-<attempt>`，其中包含 `results.json`。在 `main` 上，CI 随后才更新 `latest` 预发布。任一组测试失败时，上一版仍可下载。

要在 runner 上交互排查，用 `gh run rerun <run-id> --job <emulator-job-id> --debug` 重跑模拟器作业。从 `Open Upterm for a debug re-run` 步骤复制 SSH 命令，使用 GitHub 账号已登记公钥对应的私钥连接。普通步骤结束后，Upterm 最多等待 15 分钟供调试者接入。

在已安装 `traffic-test` 调试 APK 和 androidTest APK 的设备上，也可以单独运行探针：

```sh
adb -s <serial> shell am instrument -w -r -e class rs.wings.traffictest.TrafficProbeTest rs.wings.traffictest.test/androidx.test.runner.AndroidJUnitRunner
```

`INSTRUMENTATION_STATUS: probes=` 后是单行 JSON。每个探针返回耗时以及结果值或错误；八组组合各自的通过条件由宿主脚本判定。可用 `-e v4`、`-e v6`、`-e port` 指定回显目标，`-e domain`、`-e range6` 指定 DNS/TLS 域名和预期 IPv6 地址池。

手动测试：

1. 在宿主机运行 `python traffic-test/echo_server.py`，并通过 `.\gradlew.bat :traffic-test:installDebug` 安装「流量测试」。
2. 先关闭代理，以默认目标 `10.0.2.2:39007` 测试 TCP、UDP 和系统 DNS。
3. 将「流量测试」纳入代理范围，启动代理后再次测试。
4. 验证远端节点时，将目标改为该节点可达的回显服务，结合请求编号、来源地址和 Clash 日志确认实际路径。

测试 TPROXY 的 IPv6 阻断时，在宿主机另开终端运行 `python traffic-test/echo_server.py --bind ::1`。在支持宿主别名 `fec0::2` 的模拟器上，先停止代理，用「流量测试」确认该地址的 TCP 和 UDP 均能回显。关闭「启用 IPv6」并启动 TPROXY 后，两项均应失败，IPv4 目标 `10.0.2.2` 的两项仍应通过。停止代理后，IPv6 回显应恢复。

测试 VPN 的 IPv6 Fake-IP 时，在设置中打开「启用 IPv6」和「启用 Fake IP」，并将配置中的 `dns.fake-ip-range6` 与「流量测试」中的预期 IPv6 网段设为同一地址池，例如 `fdfe:dcba:9876::1/64`。探针通过时会显示分配的 IPv6 地址和协商的 TLS 版本。

图标 *wind* 来自 [loading.io](https://loading.io/icon/to8zzb)。
