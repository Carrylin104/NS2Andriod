package org.nx2a.shell;

/** Entry points for setting up an empty game library. */
final class GettingStarted {
    private GettingStarted() {}

    static void show(ShellActivity activity, Runnable checkDevice, Runnable pairComputer,
                     Runnable switchImport, Runnable switch2, Runnable preparedImport, Runnable guide) {
        SettingsPage page = new SettingsPage(activity, R.string.first_run_title);
        page.note(R.string.first_run_intro);
        page.action(R.string.device_graphics_title, true, checkDevice);

        page.section(R.string.first_run_switch);
        page.note(R.string.first_run_switch_help);
        page.action(R.string.pc_pair, true, pairComputer);
        page.action(R.string.autoport_title, true, switchImport);

        page.section(R.string.first_run_other_formats);
        page.note(R.string.first_run_switch2_help);
        page.action(R.string.switch2_title, true, switch2);
        page.note(R.string.first_run_prepared_help);
        page.action(R.string.game_import_prepared, true, preparedImport);

        page.action(R.string.s2_global_guide, true, guide);
        page.footer(R.string.guide_back_library, activity::dismissSettingsPages);
        activity.showSettingsPage(page);
    }
}
