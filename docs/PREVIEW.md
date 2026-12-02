# NS2Andriod 0.18.0 Preview 使用指南

首次打开时，游戏库为空。预览版可与原启动器并存，两者的游戏库、设置和存档独立。Switch 游戏由 USB 连接的电脑转换并导入，Switch 2 游戏通过另外安装的 Swap2-Native 运行。

[English quick start](#english-quick-start)

## 安装与准备

1. 从发布页下载 `NS2Andriod-Preview.apk`，在 ARM64、Android 12 或以上的手机上打开安装。按系统提示授权当前安装来源。 [0.18.0 Preview 1 下载](https://github.com/Carrylin104/NS2Andriod/releases/tag/v0.18.0-preview.1)
2. 从电脑导入 Switch 游戏需要本项目的源码、Python 3.11 或以上、JDK 17、Android SDK Platform 35、Build Tools 35.0.1、Android NDK r27c（`27.2.12479018`）、Android Platform-Tools 和 .NET 10 SDK。将 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_NDK_HOME` 指向对应的安装目录。
3. 在源码根目录运行以下命令。把示例路径换成自己电脑上 `prod.keys` 的路径。游戏转储与密钥由你自己准备，所有转换在本机进行。

   ```sh
   python -m pip install -r requirements.txt
   python -m porter config keys "path/to/your/prod.keys"
   python -m porter doctor
   ```

4. 小米 15 Pro 可在「设置」中搜索「USB 调试」。开启后，用支持传输数据的 USB 线连接电脑，解锁手机并在提示中允许这台电脑调试。运行 `python -m porter devices`，确认设备状态为 `device`。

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
| 电脑没有检测到手机，或显示 `unauthorized` | 解锁手机，确认 USB 调试和数据连接。接受调试提示后，再运行 `python -m porter devices`。同时连接多台设备时，可给自动导入命令加 `--device "序列号"`。 |
| 手机一直等待扫描 | 打开「电脑游戏目录」确认已配对，检查 USB 导入终端是否仍在运行，核对命令中的 `--package org.nx2a.shell.preview` 和 `--library` 路径，然后点「重新扫描」。 |
| 缺少本体、没有安卓移植配置 | 确认包含完整游戏本体，更新和 DLC 属于同一游戏。运行 `python -m porter profiles` 查看游戏配置状态和已测版本。 |
| 正在等待电脑配置密钥 | 运行 `python -m porter config keys "path/to/your/prod.keys"` 设置路径，再用 `python -m porter doctor` 检查。 |
| 提示模块损坏或签名不同 | 核对配对指纹与导出电脑一致，重新导入该电脑生成的配套模块和游戏数据。 |
| 构建、传输或导入中断 | 先检查电脑、手机的剩余存储及 USB 连接，在「导入任务中心」使用「复用已有文件重试」。构建失败的细节可在电脑端窗口查看。 |

## 从源码构建 APK

完成前面的电脑开发工具配置后，在源码根目录运行以下命令。构建产物为 `dist/preview/NS2Andriod-Preview.apk`。生成空启动器 APK 无需提供游戏文件和游戏密钥。

```sh
python -m porter shell --preview --out dist/preview
```

默认构建使用一次性 APK 签名，适合初次安装测试。如需给自己分发的版本提供覆盖更新，应通过 `--signing-key` 指向源码目录外已存在且妥善保护的 APK 签名 JSON，并在后续版本中沿用同一把密钥。下载的正式发布附件使用稳定的发布签名。

## English quick start

The Preview is a separate app with an empty library. It ships without game packages, saves, or private keys. Install the release APK on an ARM64 device running Android 12 or later. To build the APK yourself, install Python 3.11+, JDK 17, Android SDK Platform 35, Build Tools 35.0.1 and NDK r27c. Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME` and run `python -m porter shell --preview --out dist/preview`.

For Switch import, also install Android platform-tools and the .NET 10 SDK. With your own game dumps and locally supplied keys, run these commands in the checkout:

```sh
python -m pip install -r requirements.txt
python -m porter config keys "path/to/your/prod.keys"
python -m porter doctor
python -m porter autoport --pair
```

1. Copy `NS2Andriod-computer.cer` to the phone. Open **Files → Add Switch package → PC game library** and tap **Select computer certificate**. Compare the entire SHA-256 fingerprint with your terminal before tapping **Trust this computer**.
2. Connect via USB and authorize debugging. Run `python -m porter autoport --package org.nx2a.shell.preview --library "path/to/your/game-directory"`. In the computer directory on the phone, select a supported game, begin the import, and wait for validation before launching it from the library.
3. For a local Switch game, use **Options → Save data → Export save** in the original app to save a `.nx2asave` file. Import the same game into Preview, then use **Options → Save data → Import save** to restore it.
4. For Switch 2, install Swap2-Native separately. Use **Files → Switch 2 games → Add to game library** to register a `.nup`. Swap2-Native runs the game and manages its saves.

## Source and attribution

The base desktop source is [nx2android at `043a781`](https://github.com/shirai91/nx2android/tree/043a781c8b389e8939b9203a9af68ec0a1be7a5d). Preserve its MIT notices and the notices for the bundled third-party components. See [nxnative](../nxnative/LICENSE), [NX2Apple](../mobile-library/shell/NX2Apple-LICENSE.md), [Swap2-Native](../mobile-library/shell/assets/Swap2-Native-LICENSE.txt), [Manrope](../mobile-library/shell/assets/Manrope-OFL.txt), [SGSR 2](../nxnative/dm/android/shaders/gsr2-NOTICE.md) and [FSR 3](../nxnative/dm/android/fsr3/LICENSE.txt).
