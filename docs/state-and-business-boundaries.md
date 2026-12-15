# 应用状态与业务边界

## 会话与资源

| 工作流 | 状态所有者 | 转换与兼容约束 |
| --- | --- | --- |
| 会话与 UI 镜像 | `ProxyServiceSession`、`ProxySession`、`DesktopSession`、`VpnSessionState` | 控制器响应且模式所需资源就绪后才进入 Ready。主动停止回到 Stopped，启动失败和意外退出进入 Failed 并停止轮询。Android Binder 沿用状态码 0、1、2，终止消息在原端口位用 -1、-2 区分两种失败。启动中的 KernelSU 会话也可能报告端口。 |
| 观察服务与重启 | `ProxySession.Binding`、`AndroidVpnController.restart` | 第一个观察者绑定，最后一个解绑。仅当前连接可发布快照。重启共享一个进行中的任务，等待旧 Binder 死亡后启动，必要时补送一次未确认的启动请求。配置在重启期间变化会重新读取。 |
| VPN 授权与 TUN | `HomeViewModel`、`TunService` | 等待授权时保存启动或重启意图，停止会作废待处理结果。授权后重新读取配置。原生启动成功时接管 fd，失败由服务关闭；交接期间收到撤权，交接完成后立即清理。 |
| KernelSU 控制 | `NativeTproxy`、`TproxyManager`、`TproxyRules` | `NativeRequest` 从旧版偏好键恢复空闲、已请求、变更中。控制命令由互斥锁串行执行。管理器先等监听器，再安装规则并确认 READY。独立父进程等待内核退出，在同一把锁下按会话 ID 清理规则。规则变更先记逆操作，重试失败保留日志供下次恢复。 |
| 崩溃补报 | `ProxyDiagnostics.pendingReport` | 结合系统退出记录、panic 文件、已报告标记和等待时间选择补报类型。panic 已报告后仍可补报新到达的原生崩溃记录。文件格式与 Crashlytics 字段沿用既有约定。 |

## 配置与更新

| 工作流 | 状态所有者 | 转换与恢复 |
| --- | --- | --- |
| 配置选择与存储 | `ProfileList`、`ProfileListJson`、`ProfileViewModel`、`ProfileStore` | 按 ID 操作配置，兼容仅存路径的旧数据。Android 追加导入，删除活动项后选中首项。桌面端将导入项置顶并激活，删除活动项后不自动切换。共享路径仍有配置引用时保留文件。 |
| 订阅更新 | Rust `download.rs`、`ProfileList.downloaded` | 两端只接受完整的 HTTP 200 响应，拒绝 Content-Range。上限为 8 MiB，桌面 TUN 为 2 MiB。校验通过后，Android 替换配置文件，桌面切换索引，再删除旧文件。按 ID 更新下载信息，保留已有名称和激活状态。 |
| 配置页对话框 | `ProfileDialog` | 来源选择转入文件命名、添加订阅或局域网传输。更新对话框持有配置 ID。表单随目的地保存，成功关闭对应表单，失败可保留输入并重试。 |
| 配置校验与下载 | `Verification`、`ProfileDownload` | 校验从空闲进入检查，再给出结果。下载从空闲或失败进入运行，成功带回配置 ID（新增订阅时为空）。只有当前操作可更新进度，跨页面退出应用时仍检查活动下载数。 |
| LocalSend 权限与 UI | `LanPermission`、`ProfileTransfer.Run`、`TransferPhase` | 授权请求记录接收或发送的配置 ID。打开会话后发现设备，再查找、发送、决定是否接收或等待文件。撤回只作用于匹配的请求。关闭、超时和重新打开各自清理所属会话；新监听器等待旧监听器释放。 |
| LocalSend 接收协议 | Rust `profile_transfer/receive.rs` 的 `ReceivePhase` | 用户接受后，按报价等待配置、订阅 URL 或两者。双文件支持任意到达顺序，收到全部内容才发出 `Received`。停止、拒绝和对端撤回会释放报价。 |
| APK 更新与安装 | `AppUpdateViewModel` 的 `UpdateStatus`、`UpdatePrompt` | 检查、可用、下载、就绪、失败各有独立状态。恢复进程时重新校验缓存。前台自动检查仅在发现更新后弹窗，手动关闭会撤销这一提示。安装权限和安装结果由 Android 管理。 |

## 页面与工具

| 工作流 | 状态所有者 | 可观察行为 |
| --- | --- | --- |
| 首页概览 | `OverviewPanel` | 页面可见且内核就绪时每 3 秒采样。Android 首次等待 1 秒，同一会话切回时显示缓存并立即刷新。桌面端立即首刷，按实际采样时长计算速率，隐藏或请求失败后重置采样。 |
| 代理组与测速 | `ProxyPanel`、`PanelLoad`、`ProxyDelay` | 区分停服、等待首载、首载中、已加载、刷新中和失败。失败时保留快照，取消刷新时恢复原状态。首载可重试一次，回到页面保留快照。选择与刷新串行，同一叶子节点的测速去重，取消后恢复前值。 |
| 连接列表 | `ConnectionsPanel`、`ConnectionRefresh` | 可见、未暂停且内核就绪时每 2 秒读取一次。Android 隐藏时清空，桌面端暂停时保留上次完成的快照。停服后清空，取消期间返回的旧结果不能回写。 |
| 设置、应用选择与菜单 | `SettingsDialog`、`AppFilterMode`、`HomeMenu`、`ProfileCardMenu` | 每处只展示当前菜单或对话框。应用列表的未加载与加载完毕（含空列表）可区分。筛选草稿、开关及手动缩放值可独立编辑。「仅选中的应用」不能保存空列表，启动时若选中的应用已全部卸载则中止 VPN。 |
| KernelSU WebUI | `kernelsu/webui/App.svelte` | 采样区分未挂载、空闲、读取中和有待处理刷新。一次只发一个请求，切页或隐藏使旧响应失效；多次切换合并到最新页面。 |
| 流量测试工具 | `ProbeViewModel`、`ProbeStatus` | 每个探针从待测进入运行、完成。界面的忙碌状态取自所有探针，修改输入只使相关结果失效。 |

Android 由目的地的 `repeatOnLifecycle(RESUMED)` 管理轮询，桌面端由页面的 `LaunchedEffect` 管理。两端通过 `:controller` 模块中的 `ControllerRepository` 访问控制器。该模块负责转换各平台生成的 UniFFI 类型，`:shared` 的业务测试可以独立运行。

## 回归入口

- `OverviewPanelTest`、`ConnectionsPanelTest`、`ProxyPanelTest` 和 `ServicePollingTest` 覆盖页面恢复、停服、刷新失败和取消后的迟到结果。`PageStateTest` 和 `DesktopLayoutTest` 验证平台接入。
- `ProfileListTest` 和 `DesktopProfilesTest` 覆盖导入顺序、激活与删除策略、更新时保留已有配置。
- `SubscriptionUpdateTest` 在 Android 上经本地 HTTP 服务调用原生订阅接口，检查成功替换、失败保留旧文件、同名导入和重试。
- `ProfileTransferTest` 在具有 IPv4 局域网的 Android 设备上检查连续重开 LocalSend 后的会话所有权与监听端口。
- 配置持久化、APK 清单选择、设备 ABI 和崩溃栈解析另有对应的 JVM 测试；VPN 数据面及 KernelSU 规则需要设备验证。
