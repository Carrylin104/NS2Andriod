# Snapdragon Game Super Resolution 2

The three compute passes are from [Qualcomm Snapdragon GSR](https://github.com/SnapdragonGameStudios/snapdragon-gsr)
at commit `d926f074`, with the [Banana Native](https://github.com/moceure/BananaNative) and
Swap2-Native adaptations. The Android port feeds the game's tone-mapped scene into the
conversion pass and writes opaque scene color for subsequent HUD composition.

Copyright (c) 2023–2024, Qualcomm Innovation Center, Inc. All rights reserved.
The shaders are licensed under BSD-3-Clause. The Banana Native and Swap2-Native
adaptations are MIT-licensed.
