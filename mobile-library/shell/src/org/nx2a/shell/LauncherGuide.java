package org.nx2a.shell;

import android.widget.TextView;

final class LauncherGuide {
    private LauncherGuide() {}

    static void show(ShellActivity activity) {
        SettingsPage page = new SettingsPage(activity, R.string.s2_global_guide);

        page.category(R.string.guide_quick_start, R.drawable.s2_ic_play);
        section(activity, page, R.string.guide_pick_import, R.string.guide_import_summary,
            R.string.guide_switch2_summary);
        section(activity, page, R.string.guide_start_game, R.string.guide_start_steps);
        section(activity, page, R.string.guide_appearance, R.string.guide_appearance_steps);

        page.category(R.string.guide_switch, R.drawable.s2_ic_folder);
        paragraph(activity, page, R.string.guide_raw_intro);
        step(activity, page, 1, R.string.console_files, R.string.guide_step_files, GuidePhoto.LIBRARY_FILES);
        step(activity, page, 2, R.string.autoport_title, R.string.guide_step_switch_menu, GuidePhoto.SWITCH_MENU);
        step(activity, page, 3, R.string.game_import_choose_base, R.string.guide_step_switch_base, GuidePhoto.SWITCH_BASE);
        step(activity, page, 4, R.string.guide_pick_nsp, R.string.guide_step_pick_base, GuidePhoto.SWITCH_PICK_BASE);
        step(activity, page, 5, R.string.game_import_choose_addons, R.string.guide_step_update, GuidePhoto.SWITCH_UPDATE);
        step(activity, page, 6, R.string.guide_pick_optional, R.string.guide_step_pick_update, GuidePhoto.SWITCH_PICK_UPDATE);
        step(activity, page, 7, R.string.autoport_pc_build, R.string.guide_step_switch_build, GuidePhoto.SWITCH_BUILD);
        step(activity, page, 8, R.string.import_center, R.string.guide_step_progress, GuidePhoto.SWITCH_PROGRESS_ENTRY);

        page.category(R.string.guide_prepared_title, R.drawable.s2_ic_build);
        paragraph(activity, page, R.string.guide_prepared_intro);
        step(activity, page, 1, R.string.console_files, R.string.guide_step_files, GuidePhoto.LIBRARY_FILES);
        step(activity, page, 2, R.string.game_import_prepared, R.string.guide_step_prepared_menu, GuidePhoto.PREPARED_MENU);
        step(activity, page, 3, R.string.guide_hold_module, R.string.guide_step_hold_module, GuidePhoto.PREPARED_HOLD);
        step(activity, page, 4, R.string.guide_pick_data, R.string.guide_step_pick_data, GuidePhoto.PREPARED_ADD_DATA);
        step(activity, page, 5, R.string.guide_confirm_file, R.string.guide_step_confirm_prepared, GuidePhoto.PREPARED_OPEN);
        paragraph(activity, page, R.string.guide_prepared_folder);

        page.category(R.string.guide_switch2, R.drawable.s2_ic_library);
        section(activity, page, R.string.guide_engine, R.string.guide_engine_steps);
        step(activity, page, 1, R.string.console_files, R.string.guide_step_files, GuidePhoto.LIBRARY_FILES);
        step(activity, page, 2, R.string.switch2_title, R.string.guide_step_switch2_menu, GuidePhoto.SWITCH2_MENU);
        step(activity, page, 3, R.string.switch2_register, R.string.guide_step_register, GuidePhoto.SWITCH2_REGISTER);
        step(activity, page, 4, R.string.guide_pick_nup, R.string.guide_step_pick_nup, GuidePhoto.SWITCH2_PICK);
        step(activity, page, 5, R.string.guide_back_library, R.string.guide_step_back_library, GuidePhoto.SWITCH2_BACK);
        step(activity, page, 6, R.string.guide_select_card, R.string.guide_step_select_card, GuidePhoto.SWITCH2_CARD);
        step(activity, page, 7, R.string.play, R.string.guide_nup_permissions, GuidePhoto.SWITCH2_PLAY);
        section(activity, page, R.string.switch2_choose_cover, R.string.guide_nup_cover);

        page.category(R.string.guide_graphics, R.drawable.s2_ic_display);
        paragraph(activity, page, R.string.guide_quality_intro);
        step(activity, page, 1, R.string.settings, R.string.guide_quality_settings, GuidePhoto.QUALITY_SETTINGS);
        step(activity, page, 2, R.string.s2_game_graphics, R.string.guide_quality_tab, GuidePhoto.QUALITY_TAB);
        step(activity, page, 3, R.string.render_resolution, R.string.guide_quality_scale, GuidePhoto.QUALITY_SCALE);
        step(activity, page, 4, R.string.graphics_aspect, R.string.guide_quality_aspect, GuidePhoto.QUALITY_ASPECT);
        step(activity, page, 5, R.string.graphics_filter, R.string.guide_quality_filter, GuidePhoto.QUALITY_FILTER);
        step(activity, page, 6, R.string.graphics_fxaa, R.string.guide_quality_aa, GuidePhoto.QUALITY_AA);
        step(activity, page, 7, R.string.fps_monitor, R.string.guide_quality_monitor, GuidePhoto.QUALITY_MONITOR);
        step(activity, page, 8, R.string.fps_monitor_number, R.string.guide_quality_fps, GuidePhoto.QUALITY_FPS);
        paragraph(activity, page, R.string.guide_quality_readings);

        page.category(R.string.guide_input, R.drawable.s2_ic_gamepad);
        step(activity, page, 1, R.string.controllers, R.string.guide_pad_open_detail, GuidePhoto.PAD_ENTRY);
        step(activity, page, 2, R.string.controller_pair, R.string.guide_pad_pair_detail, GuidePhoto.PAD_PAIR);
        step(activity, page, 3, R.string.button_test, R.string.guide_pad_test_detail, GuidePhoto.PAD_TEST);
        step(activity, page, 4, R.string.pad_mapping, R.string.guide_pad_mapping_detail, GuidePhoto.PAD_MAPPING);
        step(activity, page, 5, R.string.pad_profiles, R.string.guide_pad_profile_detail, GuidePhoto.PAD_PROFILE);
        step(activity, page, 6, R.string.guide_pad_choose_button, R.string.guide_pad_button_detail, GuidePhoto.PAD_BUTTON);
        step(activity, page, 7, R.string.guide_pad_choose_output, R.string.guide_pad_output_detail, GuidePhoto.PAD_OUTPUT);
        step(activity, page, 8, R.string.save_settings, R.string.guide_pad_save_detail, GuidePhoto.PAD_SAVE);
        section(activity, page, R.string.touch_layout_editor, R.string.guide_touch_steps);

        page.category(R.string.guide_saves, R.drawable.s2_ic_folder);
        step(activity, page, 1, R.string.console_options, R.string.guide_step_save_options, GuidePhoto.SAVE_OPTIONS);
        step(activity, page, 2, R.string.s2_options_backup_save, R.string.guide_save_backup, GuidePhoto.SAVE_BACKUP);
        step(activity, page, 3, R.string.restore_backup, R.string.guide_step_save_timeline, GuidePhoto.SAVE_TIMELINE);
        step(activity, page, 4, R.string.guide_select_backup, R.string.guide_step_select_backup, GuidePhoto.SAVE_ENTRY);
        step(activity, page, 5, R.string.guide_confirm_backup, R.string.guide_step_confirm_backup, GuidePhoto.SAVE_CONFIRM);
        step(activity, page, 6, R.string.timeline_auto, R.string.guide_step_save_auto, GuidePhoto.SAVE_AUTO);
        section(activity, page, R.string.export_save, R.string.guide_save_move,
            R.string.guide_switch2_saves);

        page.category(R.string.guide_problems, R.drawable.launcher_help);
        section(activity, page, R.string.guide_game_missing, R.string.guide_game_missing_steps);
        section(activity, page, R.string.diagnostics, R.string.guide_diagnostics_steps);
        section(activity, page, R.string.guide_game_cleanup, R.string.guide_game_cleanup_steps);

        activity.showSettingsPage(page);
    }

    private static void section(ShellActivity activity, SettingsPage page, int heading, int... paragraphs) {
        page.section(heading);
        for (int paragraph : paragraphs) paragraph(activity, page, paragraph);
    }

    private static void step(ShellActivity activity, SettingsPage page, int number, int title, int detail, GuidePhoto photo) {
        String heading = activity.getString(R.string.guide_step_number, number, activity.getText(title));
        page.section(heading);
        paragraph(activity, page, detail);
        int drawable = photo.drawable(activity);
        if (drawable != 0) {
            page.illustration(new GuideIllustration(activity, drawable, heading, photo.targets));
        }
    }

    private static void paragraph(ShellActivity activity, SettingsPage page, int paragraph) {
        TextView text = page.note(activity.getText(paragraph));
        text.setTextSize(15);
        text.setTextColor(activity.launcherColors().text);
        text.setLineSpacing(activity.dp(4), 1.12f);
    }
}
