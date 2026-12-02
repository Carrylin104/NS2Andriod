package org.nx2a.shell;

import java.util.Locale;

/** Normalized click targets measured on the guide screenshots. */
enum GuidePhoto {
    LIBRARY_FILES(0.2263f, 0.4158f, 0.3985f, 0.9656f),
    SWITCH_MENU(0.0394f, 0.5449f, 0.9606f, 0.7631f),
    SWITCH_BASE(0.0394f, 0.6404f, 0.9606f, 0.8128f),
    SWITCH_PICK_BASE(0.1847f, 0.7556f, 0.4489f, 0.8073f),
    SWITCH_UPDATE(0.0394f, 0.7572f, 0.9606f, 0.8736f),
    SWITCH_PICK_UPDATE(0.6555f, 0.7556f, 0.9197f, 0.8073f),
    SWITCH_BUILD(0.0365f, 0.4416f, 0.9635f, 0.9402f),
    SWITCH_PROGRESS_ENTRY(0.0394f, 0.6354f, 0.9606f, 0.8102f),
    PREPARED_MENU(0.0394f, 0.2981f, 0.9606f, 0.6346f),
    PREPARED_HOLD(0.6555f, 0.7738f, 0.9197f, 0.8217f),
    PREPARED_ADD_DATA(0.1847f, 0.7738f, 0.4489f, 0.8217f),
    PREPARED_OPEN(0.7584f, 0.0885f, 0.8869f, 0.5052f),
    SWITCH2_MENU(0.0394f, 0.2981f, 0.9606f, 0.6346f),
    SWITCH2_REGISTER(0.0394f, 0.4801f, 0.9606f, 0.7293f),
    SWITCH2_PICK(0.1847f, 0.7839f, 0.4489f, 0.8296f),
    SWITCH2_BACK(0.0255f, 0.1546f, 0.1423f, 0.5411f),
    SWITCH2_CARD(0.0642f, 0.2743f, 0.9358f, 0.6637f),
    SWITCH2_PLAY(0.1956f, 0.3590f, 0.9358f, 0.6520f),
    QUALITY_SETTINGS(0.0628f, 0.4351f, 0.4015f, 0.7228f),
    QUALITY_TAB(0.0569f, 0.4239f, 0.9431f, 0.7299f),
    QUALITY_SCALE(0.0818f, 0.4667f, 0.2022f, 0.7882f, 0.2248f, 0.4667f, 0.3453f, 0.7882f, 0.3679f, 0.4667f, 0.4883f, 0.7882f, 0.5109f, 0.4667f, 0.6314f, 0.7882f, 0.6540f, 0.4667f, 0.7745f, 0.7882f, 0.7971f, 0.4667f, 0.9182f, 0.7882f),
    QUALITY_ASPECT(0.0818f, 0.4667f, 0.3416f, 0.7882f, 0.3701f, 0.4667f, 0.6299f, 0.7882f, 0.6584f, 0.4667f, 0.9182f, 0.7882f),
    QUALITY_FILTER(0.0818f, 0.4319f, 0.3416f, 0.8040f, 0.3701f, 0.4319f, 0.6299f, 0.8040f, 0.6584f, 0.4319f, 0.9182f, 0.8040f),
    QUALITY_AA(0.0380f, 0.4182f, 0.9620f, 0.7336f),
    QUALITY_MONITOR(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    QUALITY_FPS(0.0380f, 0.3100f, 0.9620f, 0.5437f, 0.0380f, 0.5687f, 0.9620f, 0.8025f),
    PAD_ENTRY(0.4117f, 0.4069f, 0.5869f, 0.9724f),
    PAD_PAIR(0.0350f, 0.5561f, 0.9650f, 0.9574f),
    PAD_TEST(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    PAD_MAPPING(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    PAD_PROFILE(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    PAD_BUTTON(0.0380f, 0.4133f, 0.9620f, 0.7367f),
    PAD_OUTPUT(0.2905f, 0.6062f, 0.4854f, 0.8625f),
    PAD_SAVE(0.0350f, 0.5561f, 0.9650f, 0.9574f),
    SAVE_OPTIONS(0.4131f, 0.4351f, 0.5328f, 0.7228f),
    SAVE_BACKUP(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    SAVE_TIMELINE(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    SAVE_ENTRY(0.0380f, 0.4239f, 0.9620f, 0.7299f),
    SAVE_CONFIRM(0.5168f, 0.5561f, 0.9650f, 0.9574f),
    SAVE_AUTO(0.0380f, 0.4182f, 0.9620f, 0.7336f);

    final float[] targets;

    GuidePhoto(float... targets) {
        this.targets = targets;
    }

    int drawable(ShellActivity activity) {
        return activity.getResources().getIdentifier(
            "guide_" + name().toLowerCase(Locale.ROOT), "drawable", activity.getPackageName());
    }
}
