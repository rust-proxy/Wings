# Wings 桌面端 QEMU 测试

在 [tests/qemu](../../../tests/qemu/) 目录执行以下命令。[pyproject.toml](../../../tests/qemu/pyproject.toml) 和 `uv.lock` 固定依赖。默认只运行宿主端的工件选择和报告校验测试。

```sh
uv run --locked pytest
uv run --locked qemu-test list
uv run --locked pytest guest --collect-only --target windows-x64
```

## Windows x64 来宾

准备启用 QEMU Guest Agent（QGA）的干净 Windows x64 基线，按 [qemu-test 配置指南](https://github.com/rust-proxy/qemu-test/blob/main/README.zh_CN.md) 登记为 `windows-overlay`。配置文件默认位于 `~/.config/qemu-test/guests.toml`，可用环境变量 `QEMU_TEST_CONFIG` 或参数 `--config` 指定。QEMU 来宾无需外部网卡。TUN 用例把 SOCKS 回显服务绑定到来宾的 `127.0.0.1`，IPv4 和 IPv6 测试流量仍通过 Wintun 转发。

仅在维护者明确要求时运行来宾测试。用当前代码构建 `new.msi`，升级测试另需同一 `ProductVersion`、不同 `ProductCode` 的 `old.msi`。

```sh
uv run --locked pytest guest -s --target windows-x64 --previous old.msi --current new.msi --junitxml=runs/windows.xml
```

默认 profile 为 `windows-x64`，可用 `--profile` 指定其他 Windows x64 基线。`--timeout` 控制创建目录、校验文件和执行脚本时每条来宾命令的超时，默认 1200 秒。来宾启动等待由 `qemu-test` 单独管理。追加以下筛选参数可以单独运行用例。

| 参数 | 验证内容 |
| --- | --- |
| `-k upgrade` | 安装旧包后覆盖安装新包。确认旧注册项消失、新注册项和启动器存在，公共桌面和开始菜单快捷方式指向新启动器。仅此用例需要 `--previous`。 |
| `-k manual` | 安装新包，确认控制库存在，使用随包内核解析普通代理配置并拒绝无效订阅。实际 HTTP 回环转发由仓库根目录的 `./gradlew --configure-on-demand :desktop-app:test` 验证。 |
| `-k tun` | 在 QGA 服务账号下安装后台服务，无窗口验证 UDP 和 TCP DNS 查询、IPv4 和 IPv6 TCP 回显、活跃连接查询、会话与 PID、节点切换、停止后的路由和 DNS 恢复，最后卸载服务。 |

普通用户的窗口退出和重开需单独验证。在隔离的 Windows 桌面安装 MSI 并为测试用户安装 TUN 服务，关闭所有 Wings 窗口，然后以该用户运行 [windows.ps1](../../../desktop-app/src/test/tun/windows.ps1)，不传 `-Headless`。

## 结果检查

每个用例使用独立差分盘。控制台的 `Windows guest logs` 给出 profile 的 `share/runs` 下本次运行目录。检查两份报告。

- `result.json` 中的 `sha256` 记录安装包和脚本摘要，宿主逐一核对上传结果。成功时 `passed` 为 `true`、`exitcode` 为 `0`，`out` 包含单独一行 `wings-<用例名>: ok`。失败时查看 `step`、`error` 和可用的 `err`。
- `session.json` 的 `shutdown` 应为 `stopped`。来宾脚本通过后仍需确认关机。

原有升级入口 `uv run --locked python msi_upgrade.py old.msi new.msi` 继续支持 `--guest` 和 `--config`，与 pytest 共用升级检查。
