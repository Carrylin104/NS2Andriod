# NS2Andriod 0.18 Preview

The APK opens with an empty library. It contains no game packages, game saves or private keys. The Switch importer runs on your USB-connected computer. The Switch 2 library entry opens the separately installed Swap2-Native app.

## Build from source

Install Python 3.11 or newer, JDK 17, Android SDK Platform 35, Build Tools 35.0.1 and Android NDK r27c (`27.2.12479018`). Set `JAVA_HOME`, `ANDROID_HOME` and `ANDROID_NDK_HOME` to the corresponding directories. Run the following from the repository root.

```sh
python -m porter shell --preview --out dist/preview
```

The default build generates a disposable APK signer. For updates to your own distribution, build each release with `--signing-key` pointing to the same protected APK signing JSON outside the checkout. The disposable build is suitable for a clean install. A released APK uses a stable release certificate.

## Import a Switch game from your computer

Install Android platform-tools and the desktop dependencies. Switch game conversion also needs the .NET 10 SDK. Use `porter doctor` to check that the tools and your locally supplied game inputs are available.

```sh
python -m pip install -r requirements.txt
python -m porter doctor
python -m porter autoport --pair
```

1. Copy `NS2Andriod-computer.cer` to your phone. In NS2Andriod, open **Add Game → Add Switch game package → Computer game directory** and select the certificate. Compare the full SHA-256 fingerprint on both screens before tapping **Trust this computer**. The file is a public certificate. The signing key stays on your computer.
2. Connect the phone by USB, authorize USB debugging and start the importer with your local game directory.

   ```sh
   python -m porter autoport --package org.nx2a.shell.preview --library "path/to/your/game-directory"
   ```

3. Select a supported game from the computer directory, then start the import. Wait for preparation and transfer to finish. Return to the library and tap **Play**. Use your own game dumps and, where required, your own locally configured keys. The importer can also be paired to a new computer from the same screen.

## 小米手机快速开始

1. 安装 `NS2Andriod-Preview.apk`。安装后游戏库为空，预览版和原启动器的数据各自独立。
2. 在电脑生成配对证书，把 `.cer` 文件复制到手机的下载目录。打开「添加游戏 → 添加 Switch 游戏包 → 电脑游戏目录」，选择证书，核对完整指纹并点「信任此电脑」。
3. 用 USB 连接手机并允许调试。运行上面的 `autoport --package org.nx2a.shell.preview --library` 命令。在手机选中游戏并开始移植，完成后回游戏库点「开始游戏」。Switch 2 入口需另外安装 Swap2‑Native。

## Source and attribution

The base desktop source is [nx2android at `043a781`](https://github.com/shirai91/nx2android/tree/043a781c8b389e8939b9203a9af68ec0a1be7a5d). Preserve its MIT notices and the notices for the bundled third-party components. See [nxnative](../nxnative/LICENSE), [NX2Apple](../mobile-library/shell/NX2Apple-LICENSE.md), [Swap2-Native](../mobile-library/shell/assets/Swap2-Native-LICENSE.txt), [Manrope](../mobile-library/shell/assets/Manrope-OFL.txt), [SGSR 2](../nxnative/dm/android/shaders/gsr2-NOTICE.md) and [FSR 3](../nxnative/dm/android/fsr3/LICENSE.txt).
