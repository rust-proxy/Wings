# 在 QEMU 中测试 Windows x64 MSI 升级

## 前置条件

- 准备启用了 QEMU Guest Agent（QGA）的 Windows x64 基线，用 `windows-overlay` 类型登记来宾。安装和引擎配置见 [qemu-test 中文文档](https://github.com/rust-proxy/qemu-test/blob/main/README.zh_CN.md)
- 默认由 `qemu-test` 读取环境变量 `QEMU_TEST_CONFIG` 或 `~/.config/qemu-test/guests.toml`
- 准备同一 `ProductVersion`、不同 `ProductCode` 的旧和新 Wings MSI

从 Wings 根目录运行以下命令，确认列表中有 `windows-x64 windows-overlay`。

```bash
uv run --no-project --python 3.12 --with-requirements tests/qemu/requirements.txt qemu-test list
```

## 运行测试

在 Wings 根目录运行，参数按先旧后新顺序传入 `old.msi new.msi`：

```bash
uv run --no-project --python 3.12 --with-requirements tests/qemu/requirements.txt python tests/qemu/msi_upgrade.py old.msi new.msi
```

如需选择其他 Windows x64 来宾，用 `--guest` 指定 profile 名称，用 `--config` 指定配置文件路径。

## 依赖与源码查阅

`uv` 会按 [requirements.txt](../../../tests/qemu/requirements.txt) 安装固定提交。如需查阅 `qemu-test` 源码，可在 Wings 根目录执行以下命令，然后将 `git -C ./qemu-test rev-parse HEAD` 与依赖清单中的 SHA 对照。仓库已忽略此目录。

```bash
git clone https://github.com/rust-proxy/qemu-test.git ./qemu-test
```

## 职责与流程

- `qemu-test` 负责管理 Windows x64 基线与私有差分盘、QGA 传输以及关机清理
- [MSI 测试入口](../../../tests/qemu/msi_upgrade.py)使用 `open_guest` 上传两个 MSI 和 `desktop/src/test/windows/msi-upgrade.ps1`
- [来宾端 PowerShell 脚本](../../../desktop/src/test/windows/msi-upgrade.ps1)验证旧注册项消失、新注册项存在、`Wings.exe` 存在，以及公共桌面和开始菜单快捷方式指向该 exe

新增产品回归放在 Wings，通用设施由 `qemu-test` 维护。

## 结果检查

来宾就绪后，控制台的 `Windows guest logs` 行会给出本次运行目录。打开该目录（位于 profile 的 `share/runs` 下），检查以下两份报告。

- `result.json` 的 `exitcode` 为 `0`，`out` 包含替换和快捷方式成功信息
- `session.json` 的 `shutdown` 为 `stopped`
