# NS2Andriod

NS2Andriod 是一款 Android 游戏库。用电脑和 USB 导入受支持的 Switch 游戏，再从手机上的游戏卡片启动、调整画质或迁移存档。Switch 2 游戏也可登记在同一游戏库，通过另外安装的 Swap2‑Native 启动。

**[下载 APK · 0.18.0 Preview 2](https://github.com/Carrylin104/NS2Andriod/releases/download/v0.18.0-preview.2/NS2Andriod-Preview.apk)** · Android 12 及以上，ARM64

首次安装建议先检查系统版本、剩余空间和 Vulkan 支持，再按手上的文件选择导入方式。 [快速上手](#快速上手) · [完整使用指南](docs/PREVIEW.md)

## 小米 15 Pro 实机截图

| 游戏库 | 游戏导入 | 画质设置 |
| --- | --- | --- |
| <img src="docs/images/mi15-preview/library.webp" alt="小米 15 Pro 上的游戏库与奥德赛卡片" width="270"> | <img src="docs/images/mi15-preview/import.webp" alt="小米 15 Pro 上的 Switch 游戏导入页" width="270"> | <img src="docs/images/mi15-preview/graphics.webp" alt="小米 15 Pro 上的单游戏画质设置" width="270"> |
| 查看封面和版本，从卡片直接启动。 | 选择本体和更新，或从电脑目录导入。 | 调整画面比例、缩放滤镜、锐化和抗锯齿。 |

<img src="docs/images/mi15-preview/odyssey.webp" alt="奥德赛在小米 15 Pro 上的帽子国实机画面" width="820">

《奥德赛》帽子国跑图，移动片段实测约 **39.8 FPS**。

## 主要功能

| 功能 | 可以怎么用 |
| --- | --- |
| 游戏库 | 查找游戏并按平台筛选。Switch 游戏可收藏、标记游玩进度，游戏也可加入合集。 |
| Switch 导入 | 扫描电脑目录中的本体和配套更新、DLC，查看构建与传输进度。也可以导入已构建的模块和数据包。 |
| 单游戏画质 | 为游戏分别选择画面比例、缩放滤镜、锐化和 FXAA。画质和帧率监测选项取决于运行模块。 |
| 手柄与触控 | 连接蓝牙或 USB 手柄，测试按键、摇杆和十字键，调整映射与摇杆死区。游戏也支持自定义触控布局。 |
| 存档 | 对支持的本地运行游戏导出或导入 `.nx2asave`，也可从备份时间线恢复进度。 |

## 快速上手

下载安装 APK 后，从空游戏库开始。Preview 2 在空库首启显示「首次使用」，从中可检查设备或选择导入方式。以下入口也可从底栏「文件」打开。

| 手上的文件 | 从哪里开始 |
| --- | --- |
| 电脑上的 Switch `.nsp`、`.xci`、`.nsz` 或 `.xcz` | 「文件 → 添加 Switch 游戏包 → 电脑游戏目录」，按下面的步骤配对并导入。 |
| 手机上的 Switch 2 `.nup` | 「文件 → Switch 2 游戏 → 添加到游戏库」。启动时需要另行安装的 Swap2‑Native。 |
| 已构建的 `.nx2amodule` 和 `.nx2agame` | 先配对签名电脑，再到「文件 → 添加 Switch 游戏包 → 导入已构建的安卓包」。也可以先选模块，再选游戏数据包。 |

### 用电脑导入 Switch 游戏

1. 在 Windows、macOS 或 Linux 上安装导入工具。把自有游戏本体和匹配的更新、DLC 放进待扫描目录。 [电脑环境配置](docs/PREVIEW.md#电脑工具)
2. 按指南装好电脑工具，运行 `python -m porter autoport --pair`。把生成的公开证书复制到手机，在「文件 → 添加 Switch 游戏包 → 电脑游戏目录」选择证书，核对完整 SHA‑256 指纹后配对。
3. 用 USB 连接手机并允许调试。在电脑运行以下命令，把示例目录换成自有游戏所在的目录。

   ```sh
   python -m porter autoport --package org.nx2a.shell.preview --library "path/to/switch-games"
   ```

4. 在手机的「电脑游戏目录」选择游戏并开始移植。等导入完成，在游戏卡片上点「开始游戏」。

Preview 1 导入页里的 `Start-AutoPort` 指的是电脑端导入服务，用上面的命令启动它。

[完整使用指南](docs/PREVIEW.md)

## 支持范围

| 项目 | 当前预览版 |
| --- | --- |
| Android 设备 | 启动器要求 ARM64 和 Android 12 或更新版本。可在「设置 → GPU 驱动 → 设备图形体检」查看 Vulkan 和 BC 纹理硬件支持。 |
| Switch | 可扫描 `.nsp`、`.xci`、`.nsz` 和 `.xcz`。需要自有游戏本体，部分游戏需要匹配的更新或额外本地数据。 |
| Switch 2 | 在「文件 → Switch 2 游戏 → 添加到游戏库」登记 `.nup`。启动、画质设置和存档由 Swap2‑Native 管理。 |

Preview 2 在小米 15 Pro 上从空库完成设备体检、电脑配对和《奥德赛》1.3.0 的已构建包导入，并在独立游戏进程里打开初次启动界面。Preview 1 另外验证了 USB 自动导入和存档恢复，截图下方的帧率来自该版在帽子国的短时移动采样。 [实测记录](docs/PREVIEW-TESTING.md)

## 常见问题

**手机看不到电脑目录里的游戏？** 先解锁手机并确认已允许 USB 调试，然后在电脑执行 `python -m porter devices`。设备状态为 `device` 后，再检查证书配对、导入服务和 `--library` 指定的目录，最后在手机点「重新扫描」。

**手机连上 USB，但电脑没有列出设备？** 在手机设置搜索「USB 调试」，用支持数据传输的线直连电脑，并在解锁状态下接受调试请求。如果仍然没有设备，切换 USB 用途为「文件传输」后重插。 [连接排查](docs/PREVIEW.md#常见问题)

**游戏能导入，但启动失败？** 用 `python -m porter profiles` 对照已测游戏版本，并记录启动时出现的提示。导入成功表示游戏文件已入库，启动表现还取决于版本、设备和图形驱动。

**怎样接着玩旧进度？** 在旧版导出 `.nx2asave`。在预览版先导入同一款游戏，再从游戏卡片打开「⋯ → 游戏存档 → 导入存档」，选择备份副本并启动验证。预览版与旧版各自保存游戏库和存档。

**换电脑后为什么需要重新导入？** 手机按证书识别配对电脑。换证书后，用新配对的电脑重新生成并导入模块，游戏存档会保留。向手机传输公开 `.cer` 文件即可，签名私钥留在电脑上。

## 源码构建与反馈

在配置好 Python、JDK 和 Android 工具链后，从源码根目录运行 `python -m porter shell --preview --out dist/preview`，即可构建空游戏库 APK。依赖版本和覆盖安装的签名说明见使用指南。

反馈时请注明启动器版本、手机型号、Android 版本、游戏版本和复现步骤。截图与日志可以帮助排查，分享前请裁掉账号、通知、设备序列号和本地路径。 [问题反馈](https://github.com/Carrylin104/NS2Andriod/issues)

<details>
<summary>上游游戏列表与说明</summary>

## Upstream nx2android

The desktop porter and native host build on [nx2android](https://github.com/shirai91/nx2android) and [nxnative](https://github.com/seedds/nxnative). The game list and device notes below document upstream compatibility. The [preview test record](docs/PREVIEW-TESTING.md) covers this release's own device checks.

<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img alt="nx2android" src="docs/images/logo.svg" height="140">
  </picture>
</h1>

Port your own Nintendo Switch games to Android, natively: the game's own arm64 code runs on the device, with the Switch's system services stood in for by a host and NVN graphics replayed on Vulkan. Pick the game's folder, click **Port**, and get an APK plus the game's data, installed on your device if you like. Bring your own game files and keys; nothing from any game is in this repository.

This is the Android port of [nxnative](https://github.com/seedds/nxnative), which does the same on iPhone and iPad. Supported games: [Games](#games).

## Games

These games play on Android. Click a game for its page: its status, the game update and the nx2android version it was tested with, the frame rate, the devices it was tested on, the options to set and its known quirks. The device's GPU must read BC-compressed textures (Adreno, Xclipse; not Mali or PowerVR).

<!-- games table: made by docs/gen_tables.py from the readme_* rows of each android.tsv; edit those, not this table -->
| | | |
|:---:|:---:|:---:|
| [![13 Sentinels: Aegis Rim](docs/images/13-sentinels.jpg)](nxnative/dm/games/01003FC01670C000/README.md)<br>[13 Sentinels: Aegis Rim](nxnative/dm/games/01003FC01670C000/README.md) | [![13 Sentinels: Aegis Rim (Asia)](docs/images/13-sentinels-asia.jpg)](nxnative/dm/games/01008D7016438000/README.md)<br>[13 Sentinels: Aegis Rim (Asia)](nxnative/dm/games/01008D7016438000/README.md) | [![Advance Wars 1+2: Re-Boot Camp](docs/images/advance-wars-1-2-re-boot-camp.jpg)](nxnative/dm/games/0100300012F2A000/README.md)<br>[Advance Wars 1+2: Re-Boot Camp](nxnative/dm/games/0100300012F2A000/README.md) |
| [![Animal Crossing: New Horizons](docs/images/animal-crossing-new-horizons.jpg)](nxnative/dm/games/01006F8002326000/README.md)<br>[Animal Crossing: New Horizons](nxnative/dm/games/01006F8002326000/README.md) | [![Apollo Justice: Ace Attorney Trilogy](docs/images/apollo-justice-ace-attorney-trilogy.jpg)](nxnative/dm/games/010020D01B890000/README.md)<br>[Apollo Justice: Ace Attorney Trilogy](nxnative/dm/games/010020D01B890000/README.md) | [![Blasphemous 2](docs/images/blasphemous-2.jpg)](nxnative/dm/games/010040801A4C8000/README.md)<br>[Blasphemous 2](nxnative/dm/games/010040801A4C8000/README.md) |
| [![Captain Toad: Treasure Tracker](docs/images/captain-toad-treasure-tracker.jpg)](nxnative/dm/games/01009BF0072D4000/README.md)<br>[Captain Toad: Treasure Tracker](nxnative/dm/games/01009BF0072D4000/README.md) | [![Cardfight!! Vanguard Dear Days 2](docs/images/cardfight-vanguard-dear-days-2.jpg)](nxnative/dm/games/0100B6F01DAF6000/README.md)<br>[Cardfight!! Vanguard Dear Days 2](nxnative/dm/games/0100B6F01DAF6000/README.md) | [![Castlevania: Belmont's Curse](docs/images/castlevania-belmonts-curse.jpg)](nxnative/dm/games/0100BA4026E94000/README.md)<br>[Castlevania: Belmont's Curse](nxnative/dm/games/0100BA4026E94000/README.md) |
| [![Celeste](docs/images/celeste.jpg)](nxnative/dm/games/01002B30028F6000/README.md)<br>[Celeste](nxnative/dm/games/01002B30028F6000/README.md) | [![Dark Souls: Remastered](docs/images/dark-souls-remastered.jpg)](nxnative/dm/games/01004AB00A260000/README.md)<br>[Dark Souls: Remastered](nxnative/dm/games/01004AB00A260000/README.md) | [![Digimon Story: Time Stranger](docs/images/digimon-story-time-stranger.jpg)](nxnative/dm/games/010062E01FE0C000/README.md)<br>[Digimon Story: Time Stranger](nxnative/dm/games/010062E01FE0C000/README.md) |
| [![Disco Elysium - The Final Cut](docs/images/disco-elysium-the-final-cut.jpg)](nxnative/dm/games/01006C5015E84000/README.md)<br>[Disco Elysium - The Final Cut](nxnative/dm/games/01006C5015E84000/README.md) | [![Divinity: Original Sin 2 - Definitive Edition](docs/images/divinity-original-sin-2.jpg)](nxnative/dm/games/010027400CDC6000/README.md)<br>[Divinity: Original Sin 2 - Definitive Edition](nxnative/dm/games/010027400CDC6000/README.md) | [![Donkey Kong Country Returns HD](docs/images/donkey-kong-country-returns-hd.jpg)](nxnative/dm/games/01009D901BC56000/README.md)<br>[Donkey Kong Country Returns HD](nxnative/dm/games/01009D901BC56000/README.md) |
| [![DRAGON QUEST VII Reimagined](docs/images/dragon-quest-vii-reimagined.jpg)](nxnative/dm/games/0100505021440000/README.md)<br>[DRAGON QUEST VII Reimagined](nxnative/dm/games/0100505021440000/README.md) | [![DRAGON QUEST XI S: Echoes of an Elusive Age – Definitive Edition](docs/images/dragon-quest-xi-s.jpg)](nxnative/dm/games/01006C300E9F0000/README.md)<br>[DRAGON QUEST XI S: Echoes of an Elusive Age – Definitive Edition](nxnative/dm/games/01006C300E9F0000/README.md) | [![Final Fantasy Resonance](docs/images/final-fantasy-resonance.jpg)](nxnative/dm/games/0100606026F12000/README.md)<br>[Final Fantasy Resonance](nxnative/dm/games/0100606026F12000/README.md) |
| [![Fire Emblem Engage](docs/images/fire-emblem-engage.jpg)](nxnative/dm/games/0100A6301214E000/README.md)<br>[Fire Emblem Engage](nxnative/dm/games/0100A6301214E000/README.md) | [![Fire Emblem: Three Houses](docs/images/fire-emblem-three-houses.jpg)](nxnative/dm/games/010055D009F78000/README.md)<br>[Fire Emblem: Three Houses](nxnative/dm/games/010055D009F78000/README.md) | [![FM24 Touch](docs/images/fm24-touch.jpg)](nxnative/dm/games/01008B101B87A000/README.md)<br>[FM24 Touch](nxnative/dm/games/01008B101B87A000/README.md) |
| [![Football Manager 26 Touch](docs/images/football-manager-26-touch.jpg)](nxnative/dm/games/0100D4A023450000/README.md)<br>[Football Manager 26 Touch](nxnative/dm/games/0100D4A023450000/README.md) | [![Graveyard Keeper 2](docs/images/graveyard-keeper-2.jpg)](nxnative/dm/games/0100005027A18000/README.md)<br>[Graveyard Keeper 2](nxnative/dm/games/0100005027A18000/README.md) | [![Hades II](docs/images/hades-ii.jpg)](nxnative/dm/games/0100A00019DE0000/README.md)<br>[Hades II](nxnative/dm/games/0100A00019DE0000/README.md) |
| [![Hollow Knight: Silksong](docs/images/hollow-knight-silksong.jpg)](nxnative/dm/games/010013C00E930000/README.md)<br>[Hollow Knight: Silksong](nxnative/dm/games/010013C00E930000/README.md) | [![Kirby and the Forgotten Land](docs/images/kirby-and-the-forgotten-land.jpg)](nxnative/dm/games/01004D300C5AE000/README.md)<br>[Kirby and the Forgotten Land](nxnative/dm/games/01004D300C5AE000/README.md) | [![Kirby's Return to Dream Land Deluxe](docs/images/kirbys-return-to-dream-land-deluxe.jpg)](nxnative/dm/games/01006B601380E000/README.md)<br>[Kirby's Return to Dream Land Deluxe](nxnative/dm/games/01006B601380E000/README.md) |
| [![Layton's Mystery Journey: Katrielle and the Millionaires' Conspiracy DX+](docs/images/layton-mystery-journey-dx.jpg)](nxnative/dm/games/0100FDB00AA80000/README.md)<br>[Layton's Mystery Journey: Katrielle and the Millionaires' Conspiracy DX+](nxnative/dm/games/0100FDB00AA80000/README.md) | [![Lonely Mountains: Downhill](docs/images/lonely-mountains-downhill.png)](nxnative/dm/games/0100A0C00E0DE000/README.md)<br>[Lonely Mountains: Downhill](nxnative/dm/games/0100A0C00E0DE000/README.md) | [![Luigi's Mansion 3](docs/images/luigis-mansion-3.jpg)](nxnative/dm/games/0100DCA0064A6000/README.md)<br>[Luigi's Mansion 3](nxnative/dm/games/0100DCA0064A6000/README.md) |
| [![Mario vs. Donkey Kong](docs/images/mario-vs-donkey-kong.jpg)](nxnative/dm/games/0100B99019412000/README.md)<br>[Mario vs. Donkey Kong](nxnative/dm/games/0100B99019412000/README.md) | [![Mega Man Battle Network Legacy Collection Vol. 1](docs/images/mega-man-battle-network-legacy-collection-vol-1.jpg)](nxnative/dm/games/010038E016264000/README.md)<br>[Mega Man Battle Network Legacy Collection Vol. 1](nxnative/dm/games/010038E016264000/README.md) | [![Mega Man Battle Network Legacy Collection Vol. 2](docs/images/mega-man-battle-network-legacy-collection-vol-2.jpg)](nxnative/dm/games/0100734016266000/README.md)<br>[Mega Man Battle Network Legacy Collection Vol. 2](nxnative/dm/games/0100734016266000/README.md) |
| [![Metroid Dread](docs/images/metroid-dread.jpg)](nxnative/dm/games/010093801237C000/README.md)<br>[Metroid Dread](nxnative/dm/games/010093801237C000/README.md) | [![NEO: The World Ends with You](docs/images/neo-the-world-ends-with-you.jpg)](nxnative/dm/games/010043B013C5C000/README.md)<br>[NEO: The World Ends with You](nxnative/dm/games/010043B013C5C000/README.md) | [![NOBUNAGA'S AMBITION: Shinsei](docs/images/nobunagas-ambition-shinsei.jpg)](nxnative/dm/games/01007AB012872000/README.md)<br>[NOBUNAGA'S AMBITION: Shinsei](nxnative/dm/games/01007AB012872000/README.md) |
| [![OCTOPATH TRAVELER 0](docs/images/octopath-traveler-0.jpg)](nxnative/dm/games/01005270232F2000/README.md)<br>[OCTOPATH TRAVELER 0](nxnative/dm/games/01005270232F2000/README.md) | [![OCTOPATH TRAVELER 0 (Chinese release)](docs/images/octopath-traveler-0-chinese.jpg)](nxnative/dm/games/01001300232F4000/README.md)<br>[OCTOPATH TRAVELER 0 (Chinese release)](nxnative/dm/games/01001300232F4000/README.md) | [![Paper Mario: The Origami King](docs/images/paper-mario-the-origami-king.jpg)](nxnative/dm/games/0100A3900C3E2000/README.md)<br>[Paper Mario: The Origami King](nxnative/dm/games/0100A3900C3E2000/README.md) |
| [![Paper Mario: The Thousand-Year Door](docs/images/paper-mario-the-thousand-year-door.jpg)](nxnative/dm/games/0100ECD018EBE000/README.md)<br>[Paper Mario: The Thousand-Year Door](nxnative/dm/games/0100ECD018EBE000/README.md) | [![Picross S+](docs/images/picross-s-plus.png)](nxnative/dm/games/0100D7B01AE58000/README.md)<br>[Picross S+](nxnative/dm/games/0100D7B01AE58000/README.md) | [![Pokémon Brilliant Diamond](docs/images/pokemon-brilliant-diamond.jpg)](nxnative/dm/games/0100000011D90000/README.md)<br>[Pokémon Brilliant Diamond](nxnative/dm/games/0100000011D90000/README.md) |
| [![Pokémon Legends: Arceus](docs/images/pokemon-legends-arceus.jpg)](nxnative/dm/games/01001F5010DFA000/README.md)<br>[Pokémon Legends: Arceus](nxnative/dm/games/01001F5010DFA000/README.md) | [![Pokémon Legends: Z-A](docs/images/pokemon-legends-z-a.jpg)](nxnative/dm/games/0100F43008C44000/README.md)<br>[Pokémon Legends: Z-A](nxnative/dm/games/0100F43008C44000/README.md) | [![Pokémon Mystery Dungeon Rescue Team DX](docs/images/pokemon-mystery-dungeon-rescue-team-dx.jpg)](nxnative/dm/games/01003D200BAA2000/README.md)<br>[Pokémon Mystery Dungeon Rescue Team DX](nxnative/dm/games/01003D200BAA2000/README.md) |
| [![Pokémon Scarlet](docs/images/pokemon-scarlet.jpg)](nxnative/dm/games/0100A3D008C5C000/README.md)<br>[Pokémon Scarlet](nxnative/dm/games/0100A3D008C5C000/README.md) | [![Pokémon Shield](docs/images/pokemon-shield.jpg)](nxnative/dm/games/01008DB008C2C000/README.md)<br>[Pokémon Shield](nxnative/dm/games/01008DB008C2C000/README.md) | [![Pokémon Sword](docs/images/pokemon-sword.jpg)](nxnative/dm/games/0100ABF008968000/README.md)<br>[Pokémon Sword](nxnative/dm/games/0100ABF008968000/README.md) |
| [![Pokémon Violet](docs/images/pokemon-violet.jpg)](nxnative/dm/games/01008F6008C5E000/README.md)<br>[Pokémon Violet](nxnative/dm/games/01008F6008C5E000/README.md) | [![Rhythm Heaven Groove](docs/images/rhythm-heaven-groove.jpg)](nxnative/dm/games/0100D9F01D474000/README.md)<br>[Rhythm Heaven Groove](nxnative/dm/games/0100D9F01D474000/README.md) | [![ROMANCE OF THE THREE KINGDOMS XIV](docs/images/romance-of-the-three-kingdoms-xiv.jpg)](nxnative/dm/games/0100CD4012DCA000/README.md)<br>[ROMANCE OF THE THREE KINGDOMS XIV](nxnative/dm/games/0100CD4012DCA000/README.md) |
| [![Romancing SaGa 2: Revenge of the Seven](docs/images/romancing-saga-2-revenge-of-the-seven.jpg)](nxnative/dm/games/010045301B86C000/README.md)<br>[Romancing SaGa 2: Revenge of the Seven](nxnative/dm/games/010045301B86C000/README.md) | [![Rune Factory 3 Special](docs/images/rune-factory-3-special.jpg)](nxnative/dm/games/0100E000191B4000/README.md)<br>[Rune Factory 3 Special](nxnative/dm/games/0100E000191B4000/README.md) | [![Rune Factory 5](docs/images/rune-factory-5.jpg)](nxnative/dm/games/01002F7013224000/README.md)<br>[Rune Factory 5](nxnative/dm/games/01002F7013224000/README.md) |
| [![Rune Factory: Guardians of Azuma](docs/images/rune-factory-guardians-of-azuma.jpg)](nxnative/dm/games/01003AF0200B0000/README.md)<br>[Rune Factory: Guardians of Azuma](nxnative/dm/games/01003AF0200B0000/README.md) | [![Silver Pines](docs/images/silver-pines.jpg)](nxnative/dm/games/0100D5B026844000/README.md)<br>[Silver Pines](nxnative/dm/games/0100D5B026844000/README.md) | [![South Park: The Stick of Truth](docs/images/south-park-the-stick-of-truth.jpg)](nxnative/dm/games/010043600B6A6000/README.md)<br>[South Park: The Stick of Truth](nxnative/dm/games/010043600B6A6000/README.md) |
| [![STAR OCEAN First Departure R](docs/images/star-ocean-first-departure-r.jpg)](nxnative/dm/games/0100EBF00E702000/README.md)<br>[STAR OCEAN First Departure R](nxnative/dm/games/0100EBF00E702000/README.md) | [![Super Mario 3D World + Bowser's Fury](docs/images/super-mario-3d-world-bowsers-fury.jpg)](nxnative/dm/games/010028600EBDA000/README.md)<br>[Super Mario 3D World + Bowser's Fury](nxnative/dm/games/010028600EBDA000/README.md) | [![Super Mario Bros. Wonder](docs/images/super-mario-bros-wonder.jpg)](nxnative/dm/games/010015100B514000/README.md)<br>[Super Mario Bros. Wonder](nxnative/dm/games/010015100B514000/README.md) |
| [![Super Mario Odyssey](docs/images/super-mario-odyssey.jpg)](nxnative/dm/games/0100000000010000/README.md)<br>[Super Mario Odyssey](nxnative/dm/games/0100000000010000/README.md) | [![Super Robot Wars 30](docs/images/super-robot-wars-30.jpg)](nxnative/dm/games/0100ECB0129BE000/README.md)<br>[Super Robot Wars 30](nxnative/dm/games/0100ECB0129BE000/README.md) | [![Tales of Berseria Remastered](docs/images/tales-of-berseria.jpg)](nxnative/dm/games/01003FD01F22E000/README.md)<br>[Tales of Berseria Remastered](nxnative/dm/games/01003FD01F22E000/README.md) |
| [![Tales of Eternia Remastered](docs/images/tales-of-eternia-remastered.jpg)](nxnative/dm/games/010006E0230AC000/README.md)<br>[Tales of Eternia Remastered](nxnative/dm/games/010006E0230AC000/README.md) | [![The Binding of Isaac: Afterbirth+](docs/images/binding-of-isaac-afterbirth-plus.jpg)](nxnative/dm/games/010021C000B6A000/README.md)<br>[The Binding of Isaac: Afterbirth+](nxnative/dm/games/010021C000B6A000/README.md) | [![The Great Ace Attorney Chronicles](docs/images/the-great-ace-attorney-chronicles-chinese.jpg)](nxnative/dm/games/0100D7F00FAAA000/README.md)<br>[The Great Ace Attorney Chronicles](nxnative/dm/games/0100D7F00FAAA000/README.md) |
| [![The Legend of Zelda: Breath of the Wild](docs/images/the-legend-of-zelda-breath-of-the-wild.jpg)](nxnative/dm/games/01007EF00011E000/README.md)<br>[The Legend of Zelda: Breath of the Wild](nxnative/dm/games/01007EF00011E000/README.md) | [![The Legend of Zelda: Echoes of Wisdom](docs/images/zelda-echoes-of-wisdom-rp6.png)](nxnative/dm/games/01008CF01BAAC000/README.md)<br>[The Legend of Zelda: Echoes of Wisdom](nxnative/dm/games/01008CF01BAAC000/README.md) | [![The Legend of Zelda: Link's Awakening](docs/images/the-legend-of-zelda-links-awakening.jpg)](nxnative/dm/games/01006BB00C6F0000/README.md)<br>[The Legend of Zelda: Link's Awakening](nxnative/dm/games/01006BB00C6F0000/README.md) |
| [![The Legend of Zelda: Tears of the Kingdom](docs/images/the-legend-of-zelda-tears-of-the-kingdom.jpg)](nxnative/dm/games/0100F2C0115B6000/README.md)<br>[The Legend of Zelda: Tears of the Kingdom](nxnative/dm/games/0100F2C0115B6000/README.md) | [![The World Ends with You -Final Remix-](docs/images/the-world-ends-with-you-final-remix.jpg)](nxnative/dm/games/0100C1500B82E000/README.md)<br>[The World Ends with You -Final Remix-](nxnative/dm/games/0100C1500B82E000/README.md) | [![Tomodachi Life: Living the Dream](docs/images/tomodachi-life-living-the-dream.jpg)](nxnative/dm/games/010051F0207B2000/README.md)<br>[Tomodachi Life: Living the Dream](nxnative/dm/games/010051F0207B2000/README.md) |
| [![Toy Story 3 Complete Edition](docs/images/toy-story-3-complete-edition.jpg)](nxnative/dm/games/01001DC025BC4000/README.md)<br>[Toy Story 3 Complete Edition](nxnative/dm/games/01001DC025BC4000/README.md) | [![Ultra Kaiju Monster Rancher](docs/images/ultra-kaiju-monster-rancher.jpg)](nxnative/dm/games/01008E0019388000/README.md)<br>[Ultra Kaiju Monster Rancher](nxnative/dm/games/01008E0019388000/README.md) | [![UNDER NIGHT IN-BIRTH Exe:Late[cl-r]](docs/images/under-night-in-birth-exe-late-cl-r.jpg)](nxnative/dm/games/010038C00EC34000/README.md)<br>[UNDER NIGHT IN-BIRTH Exe:Late[cl-r]](nxnative/dm/games/010038C00EC34000/README.md) |
| [![UNDER NIGHT IN-BIRTH II Sys:Celes](docs/images/under-night-in-birth-ii-sys-celes.jpg)](nxnative/dm/games/0100BD401D18A000/README.md)<br>[UNDER NIGHT IN-BIRTH II Sys:Celes](nxnative/dm/games/0100BD401D18A000/README.md) | [![Unicorn Overlord](docs/images/unicorn-overlord.jpg)](nxnative/dm/games/010069401ADB8000/README.md)<br>[Unicorn Overlord](nxnative/dm/games/010069401ADB8000/README.md) | [![Unpacking](docs/images/unpacking.jpg)](nxnative/dm/games/0100701015846000/README.md)<br>[Unpacking](nxnative/dm/games/0100701015846000/README.md) |
| [![Untitled Goose Game](docs/images/untitled-goose-game.jpg)](nxnative/dm/games/010082400BCC6000/README.md)<br>[Untitled Goose Game](nxnative/dm/games/010082400BCC6000/README.md) | [![Viractal: Will You Trust Your Party?](docs/images/viractal.jpg)](nxnative/dm/games/0100FD501F95A000/README.md)<br>[Viractal: Will You Trust Your Party?](nxnative/dm/games/0100FD501F95A000/README.md) | [![Xenoblade Chronicles 3](docs/images/xenoblade-chronicles-3.jpg)](nxnative/dm/games/010074F013262000/README.md)<br>[Xenoblade Chronicles 3](nxnative/dm/games/010074F013262000/README.md) |
| [![Xenoblade Chronicles: Definitive Edition](docs/images/xenoblade-chronicles-definitive-edition.jpg)](nxnative/dm/games/0100FF500E34A000/README.md)<br>[Xenoblade Chronicles: Definitive Edition](nxnative/dm/games/0100FF500E34A000/README.md) | [![ŌKAMI HD](docs/images/okami-hd.jpg)](nxnative/dm/games/0100276009872000/README.md)<br>[ŌKAMI HD](nxnative/dm/games/0100276009872000/README.md) |  |
<!-- end of the games table -->

A game's page names the latest nx2android version the game was tested on (`v0.1.3`). Older games are not tested again for each release: if a later version breaks one, a patch release fixes it. A version newer than the [latest release](https://github.com/shirai91/nx2android/releases/latest) is the next release, and the game needs the development checkout until it ships.

A game that is not in this list is not supported yet. The games we look at next, and the ones done: [docs/PORT_CHECKLIST.md](docs/PORT_CHECKLIST.md).

## For players: port a game without programming

1. Download `nx2android-<version>-windows-x64.zip` (Windows), `nx2android-<version>-macos-arm64.zip` (Mac with Apple silicon), `nx2android-<version>-linux-x64.zip` (Linux on a PC) or `nx2android-<version>-linux-arm64.zip` (Linux on ARM) from [Releases](https://github.com/shirai91/nx2android/releases/latest), unzip it and start **nx2android** (on a Mac, see [packaging/INSTALL.md](packaging/INSTALL.md#1-start-the-app) first). On Linux you can take the `nx2android-<version>-linux-x64.AppImage` or `-linux-arm64.AppImage` instead: make it executable and start it.
2. **Setup** tab: click **Download missing tools** (the Android NDK, the .NET SDK and platform-tools, about 1 GB, from Google and Microsoft), then set your **prod.keys**. Every line turns green.
3. **Port** tab: choose the folder with the game's NSP, XCI, NSZ or XCZ files (base game, update, DLC) and click **Port**.
4. Tick **Install on the device when done** with the device plugged in and USB debugging on, or copy the APK and the data folder yourself.

Pokémon Legends: Arceus and Pokémon Legends: Z-A need the device during the port, even without **Install on the device when done**: their shaders are in Oodle-compressed archives, which the port decodes with the game's own decoder on the device. Have platform-tools (adb) from step 2, and plug in the device with USB debugging on before you click **Port**.

A game played by touch: tick **Touch game** on the Port tab (`--touch`). The on-screen gamepad then starts hidden and every touch but one on the menu button goes to the game; the pause menu shows the gamepad again.

Chinese or Korean text drawn as `???`: choose a TrueType font with those characters as **System font** on the Port tab (`--shared-font`, a single `.ttf`, not a `.ttc`). It goes in the data pack; the tool ships none. The font needs Latin letters too, and a static one is safest: Super Mario Odyssey crashed at start with a phone's Hangul-only variable font. `devtools/make_shared_font.py` merges fonts you have into one such font, for example your Android phone's own Roboto and Korean font with `--adb` (`python devtools/make_shared_font.py --adb -o korean.ttf`). It is not in the zip: run it from a clone of this repository, with Python 3.11 or later and `requirements.txt` installed. The tool's own text entry panel shows those characters in its title and the game's initial text, but its keyboard types only ASCII.

A game that reads system data from the console's firmware (`sysdata` in its profile; Mario Kart 8 Deluxe builds its Mii heads from MiiModel, title 0100000000000802) needs your console's own system content files, which the tool cannot ship. Copy them (`.nca`, for example NAND SYSTEM `Contents/registered` in DBI's MTP mode) to a folder on the PC and give it with `--firmware <folder>` (or `porter config firmware <folder>` once). Without it the host's empty stand-in is used.

A game whose profile lists the shared font titles (`0100000000000811` and `0100000000000810`, and `0100000000000814` / `0100000000000813` / `0100000000000812` for simplified Chinese, traditional Chinese and Korean) needs the same `--firmware` folder for its text and button icons; without it the host uses Android's own font and generated icons, and a game that needs a glyph those lack can fail at start. `--shared-font <ttf>` still wins for every shared font but the button icons.

A game slowed by its draw calls in busy scenes: tick **Multithread replay** on the Port tab (`--mt-replay`). The game's Vulkan commands are then recorded on a thread of their own. It stays on until you port the game again without it.

When **Show gamepad** is enabled, using a controller hides the on-screen controls. Touch the screen to bring them back. The draggable menu button stays available even with **Show gamepad** off.

To play without the on-screen menu button, tick **No menu button** on the Port tab (`--no-menu-button`). The button is then not drawn and its corner of the screen goes to the game. Open the pause menu with the Back gesture or key, or with a controller's Home or Menu key. The layout editor shows the button darkened, and a second screen's gamepad keeps it. It stays hidden until you port the game again without the option.

The frame rate counter (**Game → Show FPS**) has two more tabs in the pause menu. **Counter** chooses its rows (FPS, SOC and BAT temperatures, the Vulkan driver in use, and a frame-time graph: one bar per presented frame, green on time, amber a little late, red a dropped frame, a grey line at the target; FPS, SOC and BAT are on by default, as before, and the driver row and the graph are opt-ins); **Style** chooses its corner, text colour, outline or background box, and size. Both show the counter while they are open.

To arrange the on-screen controls, open the pause menu's **Gamepad** tab and choose **Edit layout**: drag a control to move it, pinch or use **− / +** to resize it. **Save** keeps the layout for the next launch and **Cancel** discards your edits. **Snap to grid** (off at first, and remembered) shows a square grid and snaps each control's center to it as you drag.

A controller whose A is the bottom button (Xbox labels, most Android devices' built-in controls) can have its face buttons follow their labels: the **Gamepad** tab's **Face buttons** row switches between **Position** (the Switch's layout, the default) and **Label**. It applies at once, also to the pause menu's own A and B, and each device keeps its own choice.

For Android's Unicode keyboard, port with `--native-keyboard`. It supports composed text, non-Latin scripts and emoji through the system IME, preserves initial text, and applies the guest's UTF-16 length limits. This option requires `javac` and an Android SDK with platform and build-tools (`ANDROID_HOME`). The default APK keeps the existing controller keyboard and does not require Java build tools. Combine `--external-display --native-keyboard` to opt into the native keyboard on an external-screen port; external display alone keeps the controller keyboard. The combined mode still needs runtime qualification over the full-screen phone gamepad.

For the experimental external-screen controller, port from the command line with `--external-display`. The game moves to a connected display and the phone shows the gamepad. In the pause menu's **Game → Audio output**, choose the phone, a connected output, or the system default; the list updates as devices connect or disconnect. Bluetooth call-only routes are omitted; the system may not honor the requested device. This option requires `javac` and an Android SDK with a platform and build-tools (`ANDROID_HOME`). Android 12 or newer uses the saved native layout; Android 10–11 use the fallback controller. Support varies by device and game.

Already have the game on the device for an emulator? The app can read the game's files (its RomFS, most of its size) from that dump's folder instead of a second copy: type the dump's RomFS folder in the app's **RomFS on the device** field (or give it to `--romfs-at`) before you install, which must be the same game version as the port. [packaging/INSTALL.md](packaging/INSTALL.md#the-game-is-already-on-the-device) says how.

A game that crashes with "AllocateAddressRegion … refused (0x1803)" in its log needs more address space: port it again with a larger **Extra address space** on the Port tab (`--alias-headroom` on the command line). [packaging/INSTALL.md](packaging/INSTALL.md#when-something-goes-wrong) says more.

The step-by-step guide is [packaging/INSTALL.md](packaging/INSTALL.md). You need your own game files and `prod.keys`, dumped from your own Switch; the tool never ships or downloads either. NSZ and XCZ files are decompressed during the port (into the build folder's `tmp/`, deleted once extracted).

## Saves

The game's pause menu (Game tab) has **Export save** and **Import save**: an export is a folder in `Android/data/<package>/files/saves/` on the device, the save's files as a console's save tools copy them, so a save from a console imports the same way. The app's **Saves** tab moves them between the device and the PC.

An import replaces the save the game has; the app exports that one first on the device (a folder ending `-before-import`). Uninstalling the app deletes its saves and its exports: copy them to the PC first.

## For developers

Running from the repository, the command line, the repository layout, building the bundle, tests and commit messages: [docs/DEVELOPMENT_GUIDE.md](docs/DEVELOPMENT_GUIDE.md). How it is put together: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Keys and game files

nx2android decrypts your game files with your `prod.keys` while it ports them, as Switch emulators do. This repository and its releases contain no keys, no game files and nothing extracted from them, and the tool never downloads either. Dump both from your own Switch, and don't share them or the APKs and data packs built from them.

Nintendo's takedown notices so far have gone to whoever hosts a project (13 Switch emulator repositories on GitHub in February 2026), not to players. Whether decrypting your own games for your own use is allowed depends on where you live.

## License

MIT, as nxnative (see `nxnative/LICENSE`). Third-party code keeps its own license.

</details>
