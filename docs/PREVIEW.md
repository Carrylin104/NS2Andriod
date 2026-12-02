# NS2Andriod 0.18.0 Preview 使用指南

首次打开时，游戏库为空。预览版可与原启动器并存，两者的游戏库、设置和存档独立。Switch 游戏由 USB 连接的电脑转换并导入，Switch 2 游戏通过另外安装的 Swap2-Native 运行。

当前公开 APK 为 Preview 1。源码中的 Preview 2 候选增加了「首次使用」和游戏所需的 BC 纹理能力检查。两版均可从底栏「文件」打开导入菜单。

[English quick start](#english-quick-start)

## 手机安装与兼容性

1. 在支持 `arm64-v8a`、运行 Android 12 或以上的手机上打开 `NS2Andriod-Preview.apk`。如果系统询问是否允许安装，请对当前打开 APK 的浏览器或文件管理器授权。 [预览版下载](https://github.com/Carrylin104/NS2Andriod/releases)
2. 打开 NS2Andriod Preview。Preview 2 候选版在空库首次启动时可显示「首次使用」，可从该页直接检查设备、配对电脑或选择导入方式。关闭后可从「关于 → 首次使用」再打开。也可以直接从底栏「文件」选择导入方式。
3. 从「设置 → GPU 驱动 → 设备图形体检」检查 GPU、Vulkan 和 BC 纹理压缩支持。Preview 2 候选版也显示系统版本、支持的 Android ABI 和应用可用存储。

用 Vulkan 的 Switch 移植版需要系统驱动提供 Vulkan。如果游戏的配置要求原生 BC 纹理，Preview 2 候选版会在电脑游戏目录中先检查手机，再决定是否可以发起移植。导入已构建模块时也会在解包前检查。带软件解码的其他移植版可能仍能运行，性能取决于游戏和手机。

只使用 Switch 2 游戏库时，可直接按「添加 Switch 2 游戏」操作。通过电脑从 Switch 原包构建时，再配置以下工具。

## 电脑工具

从同一发布条目下载并解压 **Source code (zip)**，或用 Git 检出该发布的标签，再在源码根目录打开终端。安装 Python 3.11 或更新版本、JDK 17 和 Android SDK Command-line Tools。下列示例假设 `sdkmanager` 位于 SDK 内的 `cmdline-tools/latest/bin`，请按实际安装位置调整路径。也可在 Android Studio 的 SDK Manager 安装同样的 SDK 组件。 [Android SDK Command-line Tools](https://developer.android.com/studio#command-line-tools-only)

### Windows PowerShell

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-17'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_NDK_HOME = Join-Path $env:ANDROID_HOME 'ndk\27.2.12479018'
$sdkManager = Join-Path $env:ANDROID_HOME 'cmdline-tools\latest\bin\sdkmanager.bat'
& $sdkManager "--sdk_root=$env:ANDROID_HOME" --licenses
& $sdkManager "--sdk_root=$env:ANDROID_HOME" 'platforms;android-35' 'build-tools;35.0.1' 'ndk;27.2.12479018' 'platform-tools'
py -3 -m venv .venv
$env:Path = "$(Join-Path (Get-Location).Path '.venv\Scripts');$env:Path"
python --version
```

将 `JAVA_HOME` 改为本机 JDK 路径。若 Python 未安装 `py` 启动器，用 `python -m venv .venv`。`python --version` 应显示 3.11 或以上。

### macOS 与 Linux

以下命令使用 Bash 或 Zsh。macOS 常用 `~/Library/Android/sdk`。Linux 示例为 `~/Android/Sdk`，请改为安装 SDK 的实际位置。`JAVA_HOME` 指向 JDK 17 的安装目录，可在 macOS 上用 `/usr/libexec/java_home -v 17` 查询。

```sh
export JAVA_HOME="/path/to/jdk-17"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
sdk_manager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
"$sdk_manager" --sdk_root="$ANDROID_HOME" --licenses
"$sdk_manager" --sdk_root="$ANDROID_HOME" 'platforms;android-35' 'build-tools;35.0.1' 'ndk;27.2.12479018' 'platform-tools'
python3 -m venv .venv
. .venv/bin/activate
python --version
```

如果 Linux 发行版将 `venv` 拆成独立软件包，请安装对应 Python 版本的 `venv` 包。后续命令在同一终端执行，或重新启用环境并设置上述变量。

如果 SDK 目录已经装有多个版本，构建工具会选择目录里最新的 Platform 和 Build Tools。复现 CI 环境时，可用单独的 SDK 目录，只安装上述版本。

### 准备 Switch 导入工具

导入 Switch 原包还需要 .NET 10 **SDK** 和本项目的 Python 依赖。在源码根目录运行以下命令。已安装 .NET 10 SDK 时，可跳过工具下载命令。`prod.keys` 的示例路径应改为你本机保存的文件。游戏转储和密钥由你自己准备，构建在本机完成。

```sh
python -m pip install -r requirements.txt
python -m porter tools --download --only dotnet
python -m porter config keys "path/to/your/prod.keys"
python -m porter doctor
```

在手机设置中搜索「USB 调试」。搜索不到时，先按手机厂商的方式开启「开发者选项」，再开启 USB 调试。用支持数据传输的线连接，解锁手机并确认调试授权。运行 `python -m porter devices`，确认目标设备的状态为 `device`。

## 配对电脑

在源码根目录运行以下命令，终端会显示公开证书文件的保存位置及完整的 SHA-256 指纹。

```sh
python -m porter autoport --pair
```

1. 把生成的 `NS2Andriod-computer.cer` 复制到手机「下载」目录。保留电脑上的签名私钥及其目录，配对只需要传送公开证书。
2. 在游戏库打开「文件 → 添加 Switch 游戏包 → 电脑游戏目录」。点「选择电脑证书」，从手机文件选择器打开刚复制的文件。
3. 对照终端逐字核对 SHA-256 指纹。完全一致后点「信任此电脑」。通过配对的电脑可以导入在启动器内运行原生代码的模块。

配对按电脑证书识别。换电脑可从同一页面点「更换电脑证书」。切换证书后需要为原证书签名的 Switch 游戏重新导入模块，存档会保留。

## 导入 Switch 游戏

### 从电脑上的文件导入

1. 在电脑上将 Switch 游戏本体和同一款游戏的更新、DLC 放在待扫描目录中。接受的格式为 `.nsp`、`.xci`、`.nsz`、`.xcz`。只有更新或 DLC 无法导入。
2. 保持手机 USB 已连接，在源码根目录启动自动导入。把引号里的示例路径换成自己的游戏目录，并让终端保持运行。

   ```sh
   python -m porter autoport --package org.nx2a.shell.preview --library "path/to/your/game-directory"
   ```

3. 回到手机的「文件 → 添加 Switch 游戏包 → 电脑游戏目录」。需要刷新时点「重新扫描」。选择游戏，核对识别的版本、更新和 DLC，再点「开始移植到手机」。
4. 在「导入任务中心」查看构建、传输和验证进度。显示「移植完成，已加入游戏库」后，回游戏库选中它，再点「开始游戏」。

电脑目录里的「有安卓移植配置」表示有对应的构建配置。显示「版本未验证，使用派生配置」的游戏需要实测该版本的启动和游玩情况。可在电脑上用 `python -m porter profiles` 查看配置的状态和已测版本。

### 从手机上的文件导入

在「文件 → 添加 Switch 游戏包」先点「选择游戏本体」，再按需点「选择更新或 DLC（可选）」。点「开始移植到手机」前，确保电脑已配对、USB 已连接，且电脑上的自动导入命令正在运行。文件会暂存到电脑进行转换，构建成功后传回手机。如果只使用手机文件，启动命令可以省略 `--library`。

已有配套的 `.nx2amodule` 和 `.nx2agame` 文件时，可用同页的「导入已构建的安卓包」。模块必须由已配对电脑签名，模块与游戏数据须来自同一次导出。

## 添加 Switch 2 游戏

1. 单独安装 Swap2-Native，并在引擎中按提示开启文件访问。该引擎需要 Android 13 或以上。 [Swap2-Native v0.2.0.2-beta 发布页](https://github.com/mamcjr/Swap2-Native/releases/tag/v0.2.0.2-beta)
2. 将小写 `.nup` 扩展名的游戏文件放到手机内部存储或 SD 卡。打开启动器的「文件 → Switch 2 游戏 → 添加到游戏库」，在系统文件选择器选择该文件。此操作会保留文件的读取权限和库条目，游戏包留在原处。
3. 回游戏库选中 Switch 2 游戏，再点「开始游戏」。如果系统询问是否允许打开 Swap2-Native，允许后由引擎继续准备并运行。如果当前引擎无法直接打开所选文件，可以用同页的「打开 Swap2-Native 游戏库」并在引擎内添加。

Switch 2 的运行数据和存档由 Swap2-Native 管理。版本兼容性和帧率取决于游戏、引擎与手机。

## 迁移和恢复存档

### 把原启动器的本地 Switch 存档导入预览版

1. 先在游戏内存档，完整退出游戏，回原启动器的游戏库。选中游戏并打开「⋯ 选项 → 游戏存档 → 导出存档」。将 `.nx2asave` 保存在手机「下载」等可见目录，另留一份副本。没有已提交存档时，「导出存档」不可用。
2. 在预览版先导入同一款游戏。选中游戏并打开「⋯ 选项 → 游戏存档 → 导入存档」，在文件选择器里选刚才的 `.nx2asave`。选择后会开始导入，原有同类存档会先备份。
3. 看到「存档已导入」后启动游戏，确认读到所需进度。

### 用备份时间线恢复进度

在同一款游戏的「⋯ 选项」点「备份存档」可生成快照。点「恢复存档备份」进入时间线，再按日期选中备份并确认。恢复前会保留当前进度。

如果原游戏是单独安装的移植 APK，其存档由原应用管理，启动器可能只显示时间线。可用该应用的导出功能，也可用以下命令导出。命令会停止并短暂启动该应用，执行存档导出。

```sh
python -m porter saves export "path/to/backups" --package "your.port.package"
```

独立移植工具导出的是原始存档目录。转换为 `.nx2asave` 时，用 ZIP 格式，首项 `save.json` 包含 `schema: 1` 和正确的 `title_id`。将时间戳目录中的内容放进 `save/`，同级的 `.device` 目录如有内容，则放进 `save_device/`。解压后的存档上限为 256 MiB、4096 项。

## 常见问题

| 提示或现象 | 处理方法 |
| --- | --- |
| 拿到 APK 后无法安装 | 检查手机为 ARM64 并运行 Android 12 或以上。查看系统安装提示。用同一来源的签名版本覆盖安装，换签名前先导出存档。 |
| 只充电或列表显示 `no device` | 换支持传输数据的 USB 线和电脑接口，解锁手机并开启 USB 调试。若系统提供 USB 用途选择，可试「文件传输」。Windows 若在设备管理器里显示未识别设备，请按手机厂商说明安装对应的 ADB 驱动。 |
| 显示 `unauthorized` 或 `offline` | `unauthorized` 时在解锁的手机上确认 USB 调试授权。`offline` 时重新插线并等待设备重新出现。每次都用 `python -m porter devices` 核对，状态变为 `device` 后再导入。 |
| Linux 识别 USB 但提示 `no permissions` | 用 `"$ANDROID_HOME/platform-tools/adb" devices -l` 查看 ADB 原始提示。按发行版的 ADB 指南为当前用户配置 USB 设备访问规则，重新插线后再检查状态。 |
| 同时连接多台设备 | 给自动导入命令加 `--device "序列号"`，使用 `python -m porter devices` 本地显示的目标序列号。 |
| 手机一直等待扫描 | 打开「电脑游戏目录」确认已配对，检查 USB 导入终端是否仍在运行，核对命令中的 `--package org.nx2a.shell.preview` 和 `--library` 路径，然后点「重新扫描」。 |
| 电脑端提示缺少 SDK、NDK 或 .NET | 检查终端的 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_NDK_HOME` 和上面的组件版本。用 `python -m porter doctor` 核对 NDK 与 .NET 10 SDK。若工具使用了以前保存的 NDK，可用 `python -m porter config ndk "path/to/ndk/27.2.12479018"` 更新路径。 |
| 缺少本体、没有安卓移植配置 | 确认包含完整游戏本体，更新和 DLC 属于同一游戏。运行 `python -m porter profiles` 查看游戏配置状态和已测版本。 |
| 正在等待电脑配置密钥 | 运行 `python -m porter config keys "path/to/your/prod.keys"` 设置路径，再用 `python -m porter doctor` 检查。 |
| 提示模块损坏或签名不同 | 核对配对指纹与导出电脑一致，重新导入该电脑生成的配套模块和游戏数据。 |
| 构建、传输或导入中断 | 先检查电脑、手机的剩余存储及 USB 连接，在「导入任务中心」使用「复用已有文件重试」。构建失败的细节可在电脑端窗口查看。 |
| 不显示 Vulkan、缺少 BC 或游戏黑屏 | 查看「设备图形体检」，再到对应游戏的「选项 → 启动诊断」看失败阶段。体检反映系统驱动的能力，实际支持因移植版而异。 |
| Switch 2 点开始后没有打开 | 确认已安装支持直接打开游戏的 Swap2-Native，按引擎提示开启文件权限。在引擎的游戏库中打开同一 `.nup`，核对是否能正常读取。 |

## 从源码构建 APK

完成「电脑工具」中对应系统的 SDK 配置后，在源码根目录运行以下命令。构建产物为 `dist/preview/NS2Andriod-Preview.apk`。空启动器构建只需要 Python、JDK、Android SDK 与 NDK。Switch 导入工具的 Python 依赖、.NET SDK、游戏与密钥可按需另行设置。

```sh
python -m porter shell --preview --out dist/preview
```

默认构建使用一次性 APK 签名，适合初次安装测试。如需给自己分发的版本提供覆盖更新，应通过 `--signing-key` 指向源码目录外已存在且妥善保护的 APK 签名 JSON，并在后续版本中沿用同一把密钥。下载的正式发布附件使用稳定的发布签名。

## English quick start

Install the release APK on a device that supports `arm64-v8a` and runs Android 12 or later. The Preview starts with an empty library and uses its own application data. The published APK is Preview 1. In the Preview 2 source candidate, **Getting started** opens import and device checks, and you can reopen it from **About**. Both versions provide the import paths under **Files**.

**Settings → GPU drivers → Device graphics check** reports your GPU, Vulkan and BC texture compression support. The Preview 2 candidate also reports your Android version and available app storage. It blocks games that explicitly require hardware BC if the system Vulkan driver does not report the feature. Other ports may provide software decoding.

Use the [Windows PowerShell](#windows-powershell) or [macOS/Linux](#macos-与-linux) commands above to set up Python 3.11+, JDK 17, Android SDK Platform 35, Build Tools 35.0.1, Android Platform-Tools and NDK r27c. To build an empty APK, run `python -m porter shell --preview --out dist/preview`.

For Switch imports, also install the .NET 10 SDK and Python dependencies. Run these commands in the checkout, skipping the download if you already have the SDK. Set `prod.keys` to the file you prepared locally.

```sh
python -m pip install -r requirements.txt
python -m porter tools --download --only dotnet
python -m porter config keys "path/to/your/prod.keys"
python -m porter doctor
python -m porter autoport --pair
```

1. Copy `NS2Andriod-computer.cer` to the phone. Open **Files → Add Switch package → PC game library** and tap **Select computer certificate**. Compare the entire SHA-256 fingerprint with your terminal before tapping **Trust this computer**.
2. Connect via USB and authorize debugging. Use `python -m porter devices` and verify the phone reports `device`. Run `python -m porter autoport --package org.nx2a.shell.preview --library "path/to/your/game-directory"`. In **PC game library** on the phone, select a supported game, begin the import, and wait for validation before launching it from the library.
3. For a local Switch game, use **Options → Save data → Export save** in the original app to save a `.nx2asave` file. Import the same game into Preview, then use **Options → Save data → Import save** to restore it.
4. For Switch 2, install Swap2-Native separately. Use **Files → Switch 2 games → Add to game library** to register a `.nup`. Swap2-Native runs the game and manages its saves.

## Source and attribution

The base desktop source is [nx2android at `043a781`](https://github.com/shirai91/nx2android/tree/043a781c8b389e8939b9203a9af68ec0a1be7a5d). Preserve its MIT notices and the notices for the bundled third-party components. See [nxnative](../nxnative/LICENSE), [NX2Apple](../mobile-library/shell/NX2Apple-LICENSE.md), [Swap2-Native](../mobile-library/shell/assets/Swap2-Native-LICENSE.txt), [Manrope](../mobile-library/shell/assets/Manrope-OFL.txt), [SGSR 2](../nxnative/dm/android/shaders/gsr2-NOTICE.md) and [FSR 3](../nxnative/dm/android/fsr3/LICENSE.txt).
