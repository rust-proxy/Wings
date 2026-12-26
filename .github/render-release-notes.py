"""Prepend a categorized platform download table to GitHub Release notes."""

from pathlib import Path
import sys


def format_size(size_bytes: int) -> str:
    if size_bytes >= 1024 * 1024:
        return f"{size_bytes / (1024 * 1024):.1f} MiB"
    return f"{max(1, size_bytes // 1024)} KiB"


def link(repo: str, tag: str, path: Path) -> str:
    url = f"https://github.com/{repo}/releases/download/{tag}/{path.name}"
    return f"[{path.name}]({url})"


def single(directory: Path, pattern: str) -> Path:
    matches = sorted(directory.glob(pattern))
    if len(matches) != 1 or not matches[0].is_file():
        raise ValueError(f"Expected one asset matching {pattern}, found {[m.name for m in matches]}")
    return matches[0]


def render(output_dir: Path, changelog: Path, destination: Path, repo: str, tag: str) -> None:
    android_rows = [
        ("Android 通用（全架构）", single(output_dir, "wings-android-*-all.apk")),
        ("Android ARM64（推荐）", single(output_dir, "wings-android-*-arm64-v8a.apk")),
        ("Android ARMv7（32 位）", single(output_dir, "wings-android-*-armeabi-v7a.apk")),
        ("Android x86_64", single(output_dir, "wings-android-*-x86_64.apk")),
        ("KernelSU TPROXY 模块", single(output_dir, "wings-tproxy.zip")),
    ]
    desktop_rows = [
        ("Windows x64 安装包", single(output_dir, "wings-desktop-windows-x64.msi")),
        ("macOS Apple Silicon 安装包", single(output_dir, "wings-desktop-macos-arm64.dmg")),
        ("Linux x64 DEB 包", single(output_dir, "wings-desktop-linux-x64.deb")),
    ]
    native_rows = [
        ("Windows x64（实验性免 JVM）", single(output_dir, "wings-native-windows-x64.zip")),
        ("macOS Apple Silicon（实验性免 JVM）", single(output_dir, "wings-native-macos-arm64.tar.gz")),
        ("Linux x64（实验性免 JVM）", single(output_dir, "wings-native-linux-x64.tar.gz")),
    ]

    lines = [
        "## 下载",
        "",
        "### Android",
        "| 平台 / 说明 | 文件 | 大小 |",
        "| --- | --- | ---: |",
        *(f"| {label} | {link(repo, tag, path)} | {format_size(path.stat().st_size)} |" for label, path in android_rows),
        "",
        "### 桌面端（正式版）",
        "| 平台 / 说明 | 文件 | 大小 |",
        "| --- | --- | ---: |",
        *(f"| {label} | {link(repo, tag, path)} | {format_size(path.stat().st_size)} |" for label, path in desktop_rows),
        "",
        "### 桌面端（实验性 Kotlin/Native）",
        "| 平台 / 说明 | 文件 | 大小 |",
        "| --- | --- | ---: |",
        *(f"| {label} | {link(repo, tag, path)} | {format_size(path.stat().st_size)} |" for label, path in native_rows),
    ]

    notes = changelog.read_text(encoding="utf-8").strip() if changelog.is_file() else ""
    if notes:
        lines.extend(["", "---", "", notes])
    destination.write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    out_dir, changelog_path, dest_path, repository, release_tag = sys.argv[1:]
    render(Path(out_dir), Path(changelog_path), Path(dest_path), repository, release_tag)
