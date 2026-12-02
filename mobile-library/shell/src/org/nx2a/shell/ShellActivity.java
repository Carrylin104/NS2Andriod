package org.nx2a.shell;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.nx2a.common.LaunchOptions;
import org.nx2a.common.DriverPackages;
import org.json.JSONObject;
import org.nx2a.common.RomfsMods;
import org.nx2a.common.SaveTimeline;

public final class ShellActivity extends Activity {
    private static final int PICK = 1;
    private static final int COVER = 2;
    private static final int SAVE_IMPORT = 3;
    private static final int SAVE_EXPORT = 4;
    private static final int CLOUD_FOLDER = 5;
    private static final int CHEAT_IMPORT = 6;
    private static final int GAME_FOLDER = 7;
    private static final int DIAGNOSTIC_EXPORT = 8;
    private static final int ROMFS_MOD_IMPORT = 9;
    private static final int PICK_IMPORT_BASE = 10;
    private static final int PICK_SWITCH2 = 11;
    private static final int PICK_GPU_DRIVER = 12;
    private static final int EXPORT_SETUP = 13, IMPORT_SETUP = 14;
    private static final int PICK_IMPORT_ADDONS = 15, PICK_PREPARED_GAME = 16;
    private static final int PICK_SWITCH2_REGISTER = 17;
    private static final int PICK_SWITCH2_COVER = 18;
    private static final int PICK_PC_CERTIFICATE = 19;
    private static final int MAX_IMPORT_ADDONS = AutoPortJob.MAX_INPUTS - 1;
    private static final String LOCAL_DOCUMENTS = "com.android.externalstorage.documents";
    private static final String COMPATIBILITY_LAUNCH = "org.nx2a.shell.COMPATIBILITY_LAUNCH";
    private static final String DEFAULT_GPU_DRIVER = "default_gpu_driver";
    private static final String OPEN_TITLE = "org.nx2a.shell.PLAY_TITLE";
    private static final String MOBILE_PORTER = "com.nx.arm";
    private static final String MOBILE_PORTER_RELEASES = "https://github.com/zFitness/nx2androidX/releases";
    private static final String DARK_THEME = "launcher_dark";
    private static final String LAUNCHER_THEME = "launcher_theme";
    private static final String LAUNCHER_ORIENTATION = "launcher_orientation";
    private static final String FIRST_RUN_SEEN = "first_run_seen";
    private static final int FOLLOW_SYSTEM = 0;
    private static final int PORTRAIT = 1;
    private static final int LANDSCAPE = 2;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private RuntimeStore store;
    private LibraryScreen screen;
    private Configuration screenConfiguration;
    private LauncherColors launcherColors;
    private LauncherEffects launcherEffects;
    private int restoredSettingsCategory;
    private boolean launcherResumed;
    private LibraryPreferences preferences;
    private LibraryCatalog catalog;
    private InstalledPorts ports;
    private SaveArchives saves;
    private PlayHistory history;
    private LaunchDiagnostics diagnostics;
    private Switch2Library switch2Library;
    private SettingsPage switch2Page;
    private ControllerTools controllers;
    private String diagnosticTitle, diagnosticPackage;
    private final ArrayDeque<SettingsPage> settingsPages = new ArrayDeque<>();
    private TouchLayoutEditor activeTouchEditor;
    private RuntimeStore.Game selected;
    private Switch2Library.Entry selectedSwitch2;
    private String switch2CoverKey;
    private String coverTitle;
    private String driverPickerTitle;
    private SettingsPage driverPage;
    private String pendingTitle, saveTitle, cheatTitle;
    private String modTitle, modPackage;
    private File inbox;
    private File autoPortRoot;
    private SettingsPage importPage;
    private boolean restoreImportPage;
    private Uri importBase;
    private final ArrayList<Uri> importAddons = new ArrayList<>();
    private String importDraftJob;
    private SettingsPage autoPortPage;
    private TextView autoPortStatus, autoPortChoose, autoPortPc, autoPortCancel, autoPortRetry;
    private ProgressBar autoPortProgress;
    private SettingsPage pcPortPage;
    private TextView pcPortStatus;
    private String pcPortRequest;
    private final Map<String, Bitmap> artwork = new HashMap<>();
    private boolean importing;
    private boolean refreshing, discovered;
    private String session;
    private String sessionTitle;
    private String portAttemptTitle;
    private long portAttemptTime;
    private long started;
    private boolean checkingExit;
    private final Runnable checkGame = new Runnable() {
        @Override public void run() {
            if (session == null) return;
            if (gameProcessAlive()) main.postDelayed(this, 200);
            else gameReturned();
        }
    };
    private final Runnable checkAutoPort = new Runnable() {
        @Override public void run() {
            updateAutoPort();
            main.postDelayed(this, 2000);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        int theme = launcherTheme(shellOptions());
        boolean dark = theme == 1 || (theme == 2 && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES);
        setTheme(dark ? R.style.DarkLibraryTheme : R.style.LibraryTheme);
        super.onCreate(saved);
        launcherColors = new LauncherColors(this);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        launcherEffects = new LauncherEffects(this);
        controllers = new ControllerTools(this);
        createScreen();
        try {
            store = new RuntimeStore(this, getFilesDir());
            preferences = new LibraryPreferences(this, store);
            switch2Library = new Switch2Library(this);
            catalog = new LibraryCatalog(this, store);
            ports = new InstalledPorts(this);
            saves = new SaveArchives(store);
            history = new PlayHistory(this, store);
            diagnostics = new LaunchDiagnostics(this);
            File external = getExternalFilesDir(null);
            if (external != null) {
                inbox = new File(external, "transfer");
                autoPortRoot = new File(external, "autoport");
            }
            selected = store.games.get(getPreferences(MODE_PRIVATE).getString("selected", ""));
            if (selected == null || store.hidden(selected) || !catalog.listed(selected)) selected = firstVisibleGame();
            String savedSwitch2 = getPreferences(MODE_PRIVATE).getString("selected_switch2", "");
            selectedSwitch2 = findSwitch2(savedSwitch2);
            worker.execute(store::finishRemovals);
        } catch (IOException | JSONException error) {
            screen.message(R.string.registry_error);
        }
        if (saved != null) {
            restoredSettingsCategory = saved.getInt("launcher_settings_category");
            session = saved.getString(GameActivity.SESSION);
            sessionTitle = saved.getString("session_title");
            portAttemptTitle = saved.getString("port_attempt_title");
            portAttemptTime = saved.getLong("port_attempt_time");
            started = saved.getLong("started");
            coverTitle = saved.getString("cover_title");
            switch2CoverKey = saved.getString("switch2_cover_key");
            driverPickerTitle = saved.getString("driver_picker_title");
            saveTitle = saved.getString("save_title");
            pendingTitle = saved.getString("pending_title");
            cheatTitle = saved.getString("cheat_title");
            modTitle = saved.getString("mod_title");
            modPackage = saved.getString("mod_package");
            diagnosticTitle = saved.getString("diagnostic_title");
            diagnosticPackage = saved.getString("diagnostic_package");
            importBase = saved.getParcelable("import_base");
            ArrayList<Uri> addons = saved.getParcelableArrayList("import_addons");
            if (addons != null) importAddons.addAll(addons);
            importDraftJob = saved.getString("import_draft_job");
            restoreImportPage = saved.getBoolean("import_page");
        }
        acceptShortcut(getIntent());
        render();
        applyLauncherOrientation(shellOptions().getInt(LAUNCHER_ORIENTATION, FOLLOW_SYSTEM));
        if (saved == null && shellOptions().getBoolean(LauncherEffects.OPENING, false) && LauncherEffects.motion(this)) {
            showLauncherOpening();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("launcher_settings_category", restoredSettingsCategory);
        out.putString(GameActivity.SESSION, session);
        out.putString("session_title", sessionTitle);
        out.putString("port_attempt_title", portAttemptTitle);
        out.putLong("port_attempt_time", portAttemptTime);
        out.putLong("started", started);
        out.putString("cover_title", coverTitle);
        out.putString("switch2_cover_key", switch2CoverKey);
        out.putString("driver_picker_title", driverPickerTitle);
        out.putString("save_title", saveTitle);
        out.putString("pending_title", pendingTitle);
        out.putString("cheat_title", cheatTitle);
        out.putString("mod_title", modTitle);
        out.putString("mod_package", modPackage);
        out.putString("diagnostic_title", diagnosticTitle);
        out.putString("diagnostic_package", diagnosticPackage);
        out.putParcelable("import_base", importBase);
        out.putParcelableArrayList("import_addons", importAddons);
        out.putString("import_draft_job", importDraftJob);
        out.putBoolean("import_page", restoreImportPage || (importPage != null && importPage.isShowing()));
        super.onSaveInstanceState(out);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (!screenConfiguration.equals(configuration)) {
            int message = screen.message();
            createScreen();
            screen.message(message);
            render();
        } else screen.requestApplyInsets();
        for (SettingsPage page : settingsPages) page.onConfigurationChanged(configuration);
        restoreLauncherSettings();
    }

    private void createScreen() {
        screenConfiguration = new Configuration(getResources().getConfiguration());
        screen = new LibraryScreen(this);
        screen.add.setOnClickListener(view -> { launcherEffects.play(LauncherEffects.Cue.OPEN); select(); });
        screen.primary.setOnClickListener(view -> { launcherEffects.play(LauncherEffects.Cue.CONFIRM); primary(); });
        screen.settings.setOnClickListener(view -> { launcherEffects.play(LauncherEffects.Cue.OPEN); settings(); });
        screen.options.setOnClickListener(view -> { launcherEffects.play(LauncherEffects.Cue.OPEN); showSelectedGameOptions(); });
        screen.controllers.setOnClickListener(view -> { launcherEffects.play(LauncherEffects.Cue.OPEN); showControllers(); });
        screen.shellSettings.setOnClickListener(view -> shellSettings());
        screen.refresh.setOnClickListener(view -> refreshGames(true));
        screen.about.setOnClickListener(view -> showAbout());
        screen.guide.setOnClickListener(view -> showLauncherGuide());
        setContentView(screen);
        updateSystemBars();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && screen != null) updateSystemBars();
    }

    private void updateSystemBars() {
        android.view.WindowInsetsController bars = getWindow().getInsetsController();
        if (bars == null) return;
        if (screen.consoleLandscape()) {
            bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(android.view.WindowInsets.Type.systemBars());
        } else {
            bars.show(android.view.WindowInsets.Type.navigationBars());
            bars.hide(android.view.WindowInsets.Type.statusBars());
        }
    }

    private void showAbout() {
        shellSettings(R.string.console_about);
    }

    @Override protected void onResume() {
        super.onResume();
        launcherResumed = true;
        controllers.resume();
        render();
        restoreLauncherSettings();
        if (restoreImportPage) {
            restoreImportPage = false;
            if (importPage == null || !importPage.isShowing()) showImportPage();
        }
        if (store != null && session != null) main.postDelayed(checkGame, 400);
        checkInstalledExit();
        importTransfers();
        openShortcut();
        refreshGames(false);
        main.post(checkAutoPort);
        if (PcPairing.isPreview(this) && store != null && store.games.isEmpty()
                && switch2Games().isEmpty() && session == null && pendingTitle == null
                && !importing && settingsPages.isEmpty() && !shellOptions().getBoolean(FIRST_RUN_SEEN, false)) {
            showGettingStarted();
        }
    }

    @Override protected void onPause() {
        launcherResumed = false;
        launcherEffects.pause();
        controllers.pause();
        main.removeCallbacks(checkGame);
        main.removeCallbacks(checkAutoPort);
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptShortcut(intent);
        importTransfers();
        openShortcut();
        refreshGames(false);
    }

    @Override protected void onDestroy() {
        if (activeTouchEditor != null) activeTouchEditor.dismiss();
        dismissSettingsPages();
        main.removeCallbacksAndMessages(null);
        worker.shutdown();
        launcherEffects.release();
        super.onDestroy();
    }

    private void select() {
        SettingsPage page = new SettingsPage(this, R.string.import_short);
        page.section(R.string.game_sources);
        page.action(R.string.autoport_title, true, () -> {
            page.dismiss();
            showImportPage();
        });
        page.action(R.string.import_center, true, () -> showAutoPortPage(R.string.import_center));
        page.action(R.string.local_port_title, true, this::showLocalPortPage);
        page.action(R.string.switch2_title, true, this::showSwitch2Page);
        page.action(R.string.scan_games, true, () -> {
            page.dismiss();
            refreshGames(true);
        });
        page.action(R.string.choose_game_folder, true, () -> {
            page.dismiss();
            chooseGameFolder();
        });
        page.action(R.string.game_import_prepared, true, () -> {
            page.dismiss();
            pickGame(PICK_PREPARED_GAME);
        });
        if (catalog != null && catalog.hasUnlistedGames()) {
            page.action(R.string.s2_options_removed_games, true, catalog::showUnlistedGames);
        }
        showSettingsPage(page);
    }

    private void pickGame(int request) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if (request == PICK_IMPORT_ADDONS || request == PICK_PREPARED_GAME) {
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        boolean registerSwitch2 = request == PICK_SWITCH2_REGISTER;
        if (registerSwitch2 || request == PICK_IMPORT_BASE || request == PICK_IMPORT_ADDONS
                || request == PICK_PREPARED_GAME || request == PICK_PC_CERTIFICATE) {
            // Prefer the system document browser for formats omitted by some OEM media pickers.
            String folder = registerSwitch2 ? "primary:" : "primary:Download";
            if (!registerSwitch2 && request != PICK_PC_CERTIFICATE && importBase != null
                    && LOCAL_DOCUMENTS.equals(importBase.getAuthority())
                    && DocumentsContract.isDocumentUri(this, importBase)) {
                String id = DocumentsContract.getDocumentId(importBase);
                int end = id.lastIndexOf('/');
                folder = end >= 0 ? id.substring(0, end) : id.substring(0, id.indexOf(':') + 1);
            }
            pick.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(LOCAL_DOCUMENTS, folder));
            for (String picker : List.of("com.google.android.documentsui", "com.android.documentsui")) {
                try {
                    startActivityForResult(pick.setPackage(picker), request);
                    return;
                } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                    // The standard picker can have a different package on this device.
                }
            }
            pick.setPackage(null);
        }
        try {
            startActivityForResult(pick, request);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            feedback(R.string.denied);
        }
    }

    private void showImportPage() {
        AutoPortJob job = AutoPortJob.current(autoPortRoot);
        clearCompletedImportDraft(job, job == null ? "" : job.status());
        if (importPage != null) importPage.dismiss();
        SettingsPage page = new SettingsPage(this, R.string.autoport_title);
        importPage = page;
        page.note(PcPairing.isPreview(this) ? R.string.preview_game_import_help : R.string.game_import_help);
        page.section(R.string.game_import_base);
        page.action(importBase == null ? R.string.game_import_choose_base : R.string.game_import_change_base,
            true, () -> pickGame(PICK_IMPORT_BASE));
        if (importBase != null) page.note(AutoPortJob.fileName(getContentResolver(), importBase));
        page.section(R.string.game_import_addons);
        page.action(importAddons.isEmpty() ? R.string.game_import_choose_addons : R.string.game_import_change_addons,
            true, () -> pickGame(PICK_IMPORT_ADDONS));
        if (!importAddons.isEmpty()) {
            page.action(R.string.game_import_clear_addons, true, () -> {
                importAddons.clear();
                importDraftJob = null;
                showImportPage();
            });
            page.note(String.join("\n", importAddons.stream()
                .map(uri -> AutoPortJob.fileName(getContentResolver(), uri)).collect(java.util.stream.Collectors.toList())));
        }
        page.section(R.string.game_import_other_sources);
        page.action(R.string.autoport_pc, true, this::showPcPortPage);
        page.action(R.string.game_import_prepared, true, () -> pickGame(PICK_PREPARED_GAME));
        page.action(R.string.import_center, true, () -> showAutoPortPage(R.string.import_center));
        if (importBase != null) page.footer(R.string.autoport_pc_build, () -> {
            ArrayList<Uri> items = new ArrayList<>();
            items.add(importBase);
            items.addAll(importAddons);
            importGameFiles(items, PICK_IMPORT_BASE);
        });
        showSettingsPage(page);
    }

    private void selectImportFiles(int request, List<Uri> items) {
        if (request == PICK_IMPORT_BASE) {
            Uri base = items.get(0);
            if (items.size() != 1 || AutoPortJob.extension(AutoPortJob.fileName(getContentResolver(), base)).isEmpty()) {
                feedback(R.string.autoport_bad_package);
                return;
            }
            importBase = base;
            importAddons.remove(base);
        } else {
            if (items.size() > MAX_IMPORT_ADDONS || items.contains(importBase) || items.stream()
                    .anyMatch(uri -> AutoPortJob.extension(AutoPortJob.fileName(getContentResolver(), uri)).isEmpty())) {
                feedback(R.string.game_import_bad_addons);
                return;
            }
            importAddons.clear();
            importAddons.addAll(items);
        }
        importDraftJob = null;
        showImportPage();
    }

    private void showLocalPortPage() {
        SettingsPage page = new SettingsPage(this, R.string.local_port_title);
        page.note(R.string.local_port_help);
        Intent installed = getPackageManager().getLaunchIntentForPackage(MOBILE_PORTER);
        if (installed != null) {
            page.footer(R.string.local_port_open, () -> openPorter(installed));
        } else {
            page.note(R.string.local_port_missing);
            page.footer(R.string.local_port_releases,
                () -> openPorter(new Intent(Intent.ACTION_VIEW, Uri.parse(MOBILE_PORTER_RELEASES))));
        }
        showSettingsPage(page);
    }

    private void showSwitch2Page() {
        SettingsPage page = new SettingsPage(this, R.string.switch2_title);
        switch2Page = page;
        page.action(R.string.switch2_register, true, () -> pickGame(PICK_SWITCH2_REGISTER));
        page.note(R.string.switch2_help);
        Intent library = Switch2Launcher.library(getPackageManager());
        boolean canOpenGame = Switch2Launcher.available(getPackageManager());
        if (canOpenGame) {
            page.action(R.string.switch2_choose, true, () -> pickGame(PICK_SWITCH2));
        } else {
            page.note(library == null ? R.string.switch2_missing : R.string.switch2_no_direct);
            page.action(R.string.switch2_source, true, () -> openPorter(Switch2Launcher.source()));
        }
        if (library != null) page.action(R.string.switch2_library, true, () -> openPorter(library));
        List<Switch2Library.Entry> remembered = switch2Library.entries();
        if (!remembered.isEmpty()) {
            page.section(R.string.switch2_saved_collections);
            for (Switch2Library.Entry entry : remembered) {
                page.action(entry.name, true, () -> catalog.showGameCollections(entry, () -> {}));
            }
        }
        showSettingsPage(page);
    }

    private void openPorter(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            feedback(R.string.denied);
        }
    }

    private void showAutoPortPage() {
        showAutoPortPage(R.string.autoport_title);
    }

    private void showAutoPortPage(int heading) {
        AutoPortJob job = AutoPortJob.current(autoPortRoot);
        SettingsPage page = new SettingsPage(this, heading);
        autoPortPage = page;
        page.note(PcPairing.isPreview(this) ? R.string.pc_pair_waiting : R.string.autoport_help);
        page.section(R.string.autoport_progress);
        autoPortStatus = page.note("");
        autoPortProgress = page.progressBar();
        autoPortRetry = page.action(R.string.import_retry, true, () -> {
            AutoPortJob pending = AutoPortJob.current(autoPortRoot);
            if (pending == null || importing) return;
            autoPortRetry.setEnabled(false);
            worker.execute(() -> {
                try { pending.retry(); }
                catch (IOException error) { main.post(() -> feedback(R.string.transfer_failed)); }
                main.post(this::updateAutoPort);
            });
        });
        autoPortChoose = page.action(R.string.autoport_choose, true, () -> {
            page.dismiss();
            showImportPage();
        });
        autoPortPc = page.action(R.string.autoport_pc, true, this::showPcPortPage);
        autoPortCancel = page.action(R.string.autoport_cancel, true, () -> {
            AutoPortJob pending = AutoPortJob.current(autoPortRoot);
            if (pending == null) return;
            worker.execute(() -> {
                try { pending.cancel(); }
                catch (IOException error) { android.util.Log.w("NX2A", "Automatic port cancellation failed", error); }
                main.post(this::updateAutoPort);
            });
        });
        page.action(R.string.import_history, true, this::showImportHistory);
        page.action(R.string.device_graphics_title, true, this::showDeviceGraphics);
        showSettingsPage(page);
        renderAutoPort(job, job == null ? "" : job.status());
    }

    private void renderAutoPort(AutoPortJob job, String state) {
        if (autoPortPage == null || !autoPortPage.isShowing()) return;
        String status = getString(autoPortMessage(state));
        JSONObject progress = job == null ? null : job.progress(state);
        int percent = progress == null ? -1 : progress.optInt("percent", -1);
        String failedStage = importFailureStage(job, state);
        if (!failedStage.isEmpty()) status += "\n" + getString(R.string.import_failed_stage, getString(autoPortMessage(failedStage)));
        if (progress != null && progress.has("stage")) {
            status += "\n" + progress.optString("stage");
            String step = progress.optString("step");
            if (!step.isEmpty()) status += " · " + step;
        }
        autoPortProgress.setVisibility(percent >= 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        if (percent >= 0) {
            autoPortProgress.setProgress(percent);
            status += " · " + java.text.NumberFormat.getPercentInstance().format(percent / 100.0);
        }
        autoPortStatus.setText(job == null ? status : job.name + "\n" + status);
        autoPortChoose.setText(importBase != null && (job == null || job.directory.getName().equals(importDraftJob)
            && job.finished(state) && !state.equals("installed") && !state.equals("older"))
            ? R.string.game_import_edit_selection : R.string.autoport_choose);
        autoPortChoose.setEnabled(job == null || job.finished(state));
        autoPortPc.setEnabled(job == null || job.finished(state));
        autoPortCancel.setVisibility(job != null && job.waiting(state) ? android.view.View.VISIBLE : android.view.View.GONE);
        autoPortRetry.setVisibility(job != null && job.canRetry(state) ? android.view.View.VISIBLE : android.view.View.GONE);
        autoPortRetry.setEnabled(!importing);
    }

    private String importFailureStage(AutoPortJob job, String state) {
        if (job == null || !job.finished(state) || state.equals("installed") || state.equals("older")) return "";
        if (state.equals("import_failed") || state.equals("space") && job.canRetry(state)) return "ready";
        if (state.equals("send_blocked")) return "sending";
        JSONObject progress = job.progress(state);
        return progress == null ? "" : progress.optString("failed_stage");
    }

    private SharedPreferences importHistory() { return getSharedPreferences("import_history", MODE_PRIVATE); }

    private void showImportHistory() {
        SettingsPage historyPage = new SettingsPage(this, R.string.import_history);
        JSONArray rows = ImportHistory.read(importHistory());
        if (rows.length() == 0) historyPage.note(R.string.import_history_empty);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String status = getString(autoPortMessage(row.optString("state")));
            if (!row.optString("stage").isEmpty()) status += "\n" + getString(R.string.import_failed_stage,
                getString(autoPortMessage(row.optString("stage"))));
            historyPage.note(row.optString("name") + "\n" + status + "\n" + android.text.format.DateUtils.formatDateTime(
                this, row.optLong("date"), android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME));
        }
        showSettingsPage(historyPage);
    }

    private int autoPortMessage(String state) {
        switch (state) {
            case "queued": return R.string.autoport_queued;
            case "missing_keys": return R.string.autoport_keys;
            case "receiving": return R.string.autoport_receiving;
            case "inspecting": return R.string.autoport_inspecting;
            case "building": return R.string.autoport_building;
            case "sending": return R.string.autoport_sending;
            case "send_retry": return R.string.autoport_queued;
            case "send_blocked": return R.string.import_send_failed;
            case "ready": return R.string.autoport_importing;
            case "installed": return R.string.autoport_installed;
            case "unsupported": return R.string.autoport_unsupported;
            case "gpu_bc_required": return R.string.gpu_bc_required;
            case "bad_package": return R.string.autoport_bad_package;
            case "selection_mismatch": return R.string.game_import_selection_mismatch;
            case "failed": return R.string.autoport_failed;
            case "import_failed": return R.string.transfer_failed;
            case "older": return R.string.autoport_older;
            case "space": return R.string.autoport_space;
            default: return R.string.autoport_idle;
        }
    }

    private void updateAutoPort() {
        if (isDestroyed()) return;
        updatePcCatalog();
        AutoPortJob job = AutoPortJob.current(autoPortRoot);
        String state = job == null ? "" : job.status();
        clearCompletedImportDraft(job, state);
        if (job != null && job.finished(state)) ImportHistory.record(importHistory(), job, state, importFailureStage(job, state));
        renderAutoPort(job, state);
        if (!"ready".equals(state) || store == null || importing || refreshing || session != null || gameProcessAlive())
            return;
        importing = true;
        screen.message(R.string.autoport_importing);
        render();
        worker.execute(() -> {
            RuntimeStore.Game game = null;
            int message = R.string.autoport_installed;
            String outcome = "installed";
            try {
                game = job.install(store);
            } catch (RuntimeStore.Failure error) {
                message = error.message;
                if (message == R.string.gpu_bc_required) outcome = "gpu_bc_required";
                else if (message == R.string.autoport_older) outcome = "older";
                else if (message == R.string.space) outcome = "space";
                else outcome = "import_failed";
            } catch (IOException | JSONException error) {
                android.util.Log.w("NX2A", "Automatic port import failed", error);
                message = R.string.transfer_failed;
                outcome = "import_failed";
            }
            try { job.complete(outcome); }
            catch (IOException error) { android.util.Log.w("NX2A", "Could not record automatic port result", error); }
            RuntimeStore.Game imported = game;
            int result = message;
            main.post(() -> {
                if (isDestroyed()) return;
                importing = false;
                if (imported != null) {
                    store.games.put(imported.title, imported);
                    artwork.remove(imported.title);
                    catalog.setListed(imported, true);
                    selectGame(imported);
                }
                feedback(result);
                render();
                clearCompletedImportDraft(job, job.status());
                renderAutoPort(job, job.status());
            });
        });
    }

    private void clearCompletedImportDraft(AutoPortJob job, String state) {
        if (job == null || !job.directory.getName().equals(importDraftJob)) return;
        if (!"installed".equals(state) && !"older".equals(state)) return;
        importBase = null;
        importAddons.clear();
        importDraftJob = null;
    }

    private void showPcPortPage() {
        boolean preview = PcPairing.isPreview(this);
        String fingerprint = preview ? PcPairing.currentFingerprint(this) : "";
        SettingsPage page = new SettingsPage(this, R.string.autoport_pc);
        pcPortPage = page;
        pcPortRequest = null;
        if (preview) {
            page.section(R.string.pc_pair);
            page.note(fingerprint.isEmpty() ? getText(R.string.pc_pair_help)
                : getString(R.string.pc_pair_current, fingerprint));
            page.action(fingerprint.isEmpty() ? R.string.pc_pair_choose : R.string.pc_pair_replace, true,
                () -> pickGame(PICK_PC_CERTIFICATE));
            if (!fingerprint.isEmpty()) {
                page.destructive(R.string.pc_pair_forget, () -> confirm(getText(R.string.pc_pair_forget),
                    getText(R.string.pc_pair_forget_help), R.string.pc_pair_forget, () -> changeComputerPairing(null)));
            }
        }
        pcPortStatus = null;
        if (!preview || !fingerprint.isEmpty()) {
            pcPortStatus = page.note(getText(preview ? R.string.pc_pair_waiting : R.string.autoport_pc_waiting));
            page.action(R.string.autoport_pc_refresh, true, () -> {
                page.dismiss();
                showPcPortPage();
            });
        }
        showSettingsPage(page);
        try {
            if (autoPortRoot == null) throw new RuntimeStore.Failure(R.string.autoport_storage);
            RuntimeStore.mkdir(autoPortRoot);
            if (preview) PcPairing.publishStatus(this, autoPortRoot);
            if (pcPortStatus == null) return;
            pcPortRequest = UUID.randomUUID().toString().replace("-", "");
            RuntimeStore.writeAtomically(new File(autoPortRoot, "catalog.request"),
                pcPortRequest.getBytes(StandardCharsets.US_ASCII));
        } catch (IOException error) {
            pcPortRequest = null;
            if (pcPortStatus != null) pcPortStatus.setText(R.string.autoport_storage);
        }
    }

    private void readComputerCertificate(Uri document) {
        worker.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(document)) {
                if (input == null) throw new IOException("Computer certificate unavailable");
                X509Certificate certificate = PcPairing.read(input);
                String fingerprint = PcPairing.fingerprint(certificate);
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    confirm(getText(R.string.pc_pair), getString(R.string.pc_pair_confirm, fingerprint),
                        R.string.pc_pair_accept, () -> changeComputerPairing(certificate));
                });
            } catch (IOException | GeneralSecurityException | SecurityException error) {
                main.post(() -> {
                    if (!isDestroyed() && !isFinishing()) feedback(R.string.pc_pair_invalid);
                });
            }
        });
    }

    private void changeComputerPairing(X509Certificate certificate) {
        AutoPortJob job = AutoPortJob.current(autoPortRoot);
        if (importing || refreshing || session != null || gameProcessAlive()
                || (job != null && !job.finished(job.status()))) {
            feedback(R.string.pc_pair_busy);
            return;
        }
        importing = true;
        worker.execute(() -> {
            Map<String, RuntimeStore.Game> modules;
            try {
                if (certificate == null) PcPairing.forget(this);
                else PcPairing.pair(this, certificate);
                modules = HotModules.installed(store);
            } catch (IOException | GeneralSecurityException error) {
                modules = null;
            }
            Map<String, RuntimeStore.Game> updated = modules;
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                importing = false;
                if (updated == null) {
                    feedback(R.string.pc_pair_write_failed);
                    return;
                }
                store.games.entrySet().removeIf(entry -> entry.getValue().module != null);
                store.games.putAll(updated);
                artwork.clear();
                if (selected != null) {
                    selected = store.find(selected.title);
                    if (selected == null) selected = firstVisibleGame();
                }
                render();
                if (pcPortPage != null) pcPortPage.dismiss();
                showPcPortPage();
                feedback(certificate == null ? R.string.pc_pair_forgotten : R.string.pc_pair_paired);
            });
        });
    }

    private void updatePcCatalog() {
        if (pcPortRequest == null || pcPortPage == null || !pcPortPage.isShowing()) return;
        File report = new File(autoPortRoot, "catalog.json");
        if (!report.isFile()) return;
        try (InputStream input = Files.newInputStream(report.toPath())) {
            JSONObject catalog = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(input, 2 * 1024 * 1024)));
            if (catalog.optInt("version") != 1 || !pcPortRequest.equals(catalog.optString("request"))) return;
            pcPortRequest = null;
            switch (catalog.optString("state")) {
                case "ready":
                    pcPortStatus.setText(R.string.autoport_pc_ready);
                    renderPcCatalog(catalog);
                    break;
                case "not_configured":
                    pcPortStatus.setText(PcPairing.isPreview(this) ? R.string.pc_pair_configure : R.string.autoport_pc_configure);
                    break;
                default:
                    pcPortStatus.setText(R.string.autoport_pc_error);
            }
        } catch (IOException | JSONException error) {
            pcPortRequest = null;
            pcPortStatus.setText(R.string.autoport_pc_error);
        }
    }

    private void renderPcCatalog(JSONObject report) {
        JSONArray games = report.optJSONArray("games");
        if (games == null || games.length() == 0) pcPortStatus.setText(R.string.autoport_pc_empty);
        else {
            pcPortPage.section(R.string.game_sources);
            for (int index = 0; index < games.length(); index++) {
                JSONObject game = games.optJSONObject(index);
                if (game == null) continue;
                pcPortPage.action(game.optString("name") + "\n" + pcGameSupport(game), true,
                    () -> showPcGame(game));
            }
        }
        JSONArray skipped = report.optJSONArray("skipped");
        if (skipped != null && skipped.length() != 0) {
            pcPortPage.section(R.string.autoport_pc_skipped);
            for (int index = 0; index < skipped.length(); index++) {
                JSONObject file = skipped.optJSONObject(index);
                if (file == null) continue;
                int reason = "unsupported_format".equals(file.optString("support"))
                    ? R.string.autoport_pc_format : R.string.autoport_bad_package;
                pcPortPage.note(file.optString("name") + "\n" + getString(reason));
            }
        }
    }

    private String pcGameSupport(JSONObject game) {
        int label;
        switch (game.optString("support")) {
            case "supported": label = R.string.autoport_pc_supported; break;
            case "derived": label = R.string.autoport_pc_derived; break;
            case "wip": label = R.string.autoport_pc_wip; break;
            case "missing_base": label = R.string.autoport_pc_missing_base; break;
            default: label = R.string.autoport_unsupported;
        }
        return getString(label);
    }

    private void showPcGame(JSONObject game) {
        String title = game.optString("id");
        String name = game.optString("name");
        String version = game.optString("version");
        SettingsPage page = new SettingsPage(this, R.string.autoport_pc);
        page.intro(name, version.isEmpty() ? title : title + "  ·  " + version, null);
        page.note(pcGameSupport(game));
        page.note(getString(R.string.autoport_pc_contents, game.optBoolean("base") ? 1 : 0,
            game.optInt("updates"), game.optInt("dlc"), game.optInt("mods")));
        page.note(Formatter.formatFileSize(this, game.optLong("bytes")));
        String status = game.optString("support");
        if ("supported".equals(status) || "derived".equals(status) || "wip".equals(status)) {
            Runnable queueBuild = () -> queuePcGame(page, title, name);
            if (PcPairing.isPreview(this) && game.optBoolean("requires_bc")) {
                TextView state = page.note(getText(R.string.device_graphics_checking));
                worker.execute(() -> {
                    boolean supportsBc = DeviceGraphics.inspect().bc;
                    main.post(() -> {
                        if (!page.isShowing()) return;
                        if (supportsBc) {
                            state.setVisibility(android.view.View.GONE);
                            page.footer(R.string.autoport_pc_build, queueBuild);
                        } else {
                            state.setText(R.string.gpu_bc_required);
                        }
                    });
                });
            } else {
                page.footer(R.string.autoport_pc_build, queueBuild);
            }
        }
        showSettingsPage(page);
    }

    private void queuePcGame(SettingsPage page, String title, String name) {
        page.dismiss();
        if (pcPortPage != null) pcPortPage.dismiss();
        if (autoPortPage != null) autoPortPage.dismiss();
        worker.execute(() -> {
            int result = R.string.autoport_queued;
            try { AutoPortJob.stagePc(autoPortRoot, title, name); }
            catch (RuntimeStore.Failure error) { result = error.message; }
            catch (IOException | JSONException error) { result = R.string.autoport_failed; }
            int message = result;
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                feedback(message);
                showAutoPortPage();
            });
        });
    }

    private void showDeviceGraphics() {
        SettingsPage page = new SettingsPage(this, R.string.device_graphics_title);
        page.note(getString(R.string.device_setup_android, Build.VERSION.RELEASE, Build.VERSION.SDK_INT));
        page.note(getString(R.string.device_setup_abis, String.join(", ", Build.SUPPORTED_ABIS)));
        page.note(getString(R.string.device_setup_space, Formatter.formatFileSize(this, getFilesDir().getUsableSpace())));
        TextView state = page.note(getText(R.string.device_graphics_checking));
        showSettingsPage(page);
        worker.execute(() -> {
            DeviceGraphics graphics = DeviceGraphics.inspect();
            main.post(() -> {
                if (!page.isShowing()) return;
                state.setVisibility(android.view.View.GONE);
                if (!graphics.gpu.isEmpty()) {
                    page.intro(graphics.gpu, getString(R.string.device_graphics_vulkan, graphics.vulkan), null);
                }
                page.note(graphics.status());
            });
        });
    }

    private void chooseGameFolder() {
        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(open, GAME_FOLDER);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            feedback(R.string.denied);
        }
    }

    private void refreshGames(boolean requested) {
        if (store == null || refreshing || importing || session != null || gameProcessAlive()) return;
        String folder = shellOptions().getString("game_folder", "");
        Uri tree = folder.isEmpty() ? null : Uri.parse(folder);
        Map<String, RuntimeStore.Game> availableGames = new java.util.LinkedHashMap<>(store.games);
        refreshing = true;
        if (requested) screen.message(R.string.scanning_games);
        if (tree != null) {
            importing = true;
        }
        render();
        worker.execute(() -> {
            Map<String, RuntimeStore.Game> installed = null;
            GameFolder.Scan scan = null;
            try {
                installed = ports.discover();
            } catch (IOException error) {
                android.util.Log.w("NX2A", "Cannot discover installed games", error);
            }
            if (tree != null) {
                try {
                    scan = GameFolder.scan(getContentResolver(), tree, store, availableGames);
                } catch (IOException | SecurityException | IllegalArgumentException error) {
                    android.util.Log.w("NX2A", "Game folder is unavailable", error);
                }
            }
            Map<String, RuntimeStore.Game> found = installed;
            GameFolder.Scan imported = scan;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                refreshing = false;
                discovered = true;
                if (tree != null) importing = false;
                if (found != null) store.installed = found;
                if (imported != null) {
                    store.games.putAll(imported.imported);
                    imported.imported.keySet().forEach(artwork::remove);
                }
                String current = getPreferences(MODE_PRIVATE).getString("selected", "");
                RuntimeStore.Game next = store.find(current);
                if (next == null || store.hidden(next) || !catalog.listed(next)) next = firstVisibleGame();
                selected = next;
                if (requested && tree != null && imported == null) feedback(R.string.game_folder_unavailable);
                else if (imported != null && imported.rawGames > 0 && requested) feedback(R.string.raw_games_found);
                else if (imported != null && imported.failed > 0 && requested) feedback(R.string.folder_import_errors);
                else if (imported != null && !imported.imported.isEmpty()) feedback(R.string.games_added);
                else if (requested) feedback(found == null ? R.string.game_scan_failed : R.string.game_scan_done);
                render();
                openShortcut();
                checkInstalledExit();
            });
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_PC_CERTIFICATE) {
            if (result == RESULT_OK && data != null && data.getData() != null && store != null && PcPairing.isPreview(this))
                readComputerCertificate(data.getData());
            return;
        }
        if (request == EXPORT_SETUP || request == IMPORT_SETUP) {
            if (result == RESULT_OK && data != null && data.getData() != null && store != null) {
                if (request == EXPORT_SETUP) writeSetupBackup(data.getData());
                else readSetupBackup(data.getData());
            }
            return;
        }
        if (request == PICK_GPU_DRIVER) {
            String title = driverPickerTitle;
            driverPickerTitle = null;
            if (result == RESULT_OK && data != null && data.getData() != null) installDriver(data.getData(), title);
            return;
        }
        if (request == PICK_SWITCH2 || request == PICK_SWITCH2_REGISTER) {
            if (result == RESULT_OK && data != null && data.getData() != null && switch2Library != null) {
                Uri document = data.getData();
                boolean launch = request == PICK_SWITCH2;
                if (launch && !Switch2Launcher.available(getPackageManager())) feedback(R.string.switch2_no_direct);
                else worker.execute(() -> {
                    String name = AutoPortJob.fileName(getContentResolver(), document);
                    main.post(() -> {
                        if (!isDestroyed() && !isFinishing()) finishSwitch2Selection(document, name, launch);
                    });
                });
            }
            return;
        }
        if (request == ROMFS_MOD_IMPORT) {
            String title = modTitle;
            String targetPackage = modPackage;
            modTitle = null;
            modPackage = null;
            if (store != null && title != null && result == RESULT_OK && data != null && data.getData() != null)
                importRomfsMod(title, targetPackage, data.getData());
            return;
        }
        if (request == DIAGNOSTIC_EXPORT) {
            String title = diagnosticTitle;
            String targetPackage = diagnosticPackage;
            diagnosticTitle = null;
            diagnosticPackage = null;
            if (result == RESULT_OK && store != null && title != null && data != null && data.getData() != null) {
                Uri destination = data.getData();
                worker.execute(() -> {
                    int message = R.string.diagnostics_writing;
                    try {
                        RuntimeStore.Game game = targetPackage == null ? store.games.get(title) : ports.discover().get(title);
                        if (game == null || (targetPackage != null && !targetPackage.equals(game.port.component.getPackageName())))
                            throw new IOException("Diagnostic game unavailable");
                        String report = diagnostics.report(game, store, ports);
                        try (OutputStream output = getContentResolver().openOutputStream(destination)) {
                            if (output == null) throw new IOException("Cannot open the diagnostic report");
                            output.write(report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        }
                    } catch (IOException | SecurityException error) {
                        message = R.string.diagnostics_failed;
                    }
                    int outcome = message;
                    runOnUiThread(() -> { if (!isDestroyed()) feedback(outcome); });
                });
            }
            return;
        }
        if (request == GAME_FOLDER) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                try {
                    Uri tree = data.getData();
                    getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    shellOptions().edit().putString("game_folder", tree.toString()).apply();
                    refreshGames(true);
                } catch (SecurityException error) {
                    feedback(R.string.game_folder_unavailable);
                }
            }
            return;
        }
        if (request == CHEAT_IMPORT) {
            RuntimeStore.Game game = store == null ? null : store.games.get(cheatTitle);
            cheatTitle = null;
            if (result == RESULT_OK && game != null && data != null && data.getData() != null) {
                Uri source = data.getData();
                confirmCheatReplace(game, () -> readCheatFile(game, source));
            }
            return;
        }
        if (request == CLOUD_FOLDER) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                try {
                    Uri location = data.getData();
                    getContentResolver().takePersistableUriPermission(location,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    shellOptions().edit().putString("cloud_folder", location.toString()).apply();
                    feedback(R.string.cloud_folder_saved);
                } catch (SecurityException error) { feedback(R.string.cloud_error); }
            }
            return;
        }
        if (request == COVER) {
            RuntimeStore.Game game = store == null ? null : store.games.get(coverTitle);
            coverTitle = null;
            if (result == RESULT_OK && data != null && data.getData() != null && game != null) cropCover(game, data.getData());
            return;
        }
        if (request == PICK_SWITCH2_COVER) {
            Switch2Library.Entry entry = findSwitch2(switch2CoverKey);
            switch2CoverKey = null;
            if (result == RESULT_OK && data != null && data.getData() != null && entry != null) {
                changeSwitch2Cover(entry, data.getData());
            }
            return;
        }
        if (request == SAVE_IMPORT || request == SAVE_EXPORT) {
            RuntimeStore.Game game = store == null ? null : store.games.get(saveTitle);
            saveTitle = null;
            if (result == RESULT_OK && data != null && data.getData() != null && game != null) {
                if (request == SAVE_IMPORT && saves.exists(game)) {
                    confirm(getText(R.string.replace_save), getText(R.string.replace_save_help), R.string.import_save,
                        () -> archiveSave(game, data.getData(), true));
                } else archiveSave(game, data.getData(), request == SAVE_IMPORT);
            }
            return;
        }
        if (request != PICK && request != PICK_IMPORT_BASE && request != PICK_IMPORT_ADDONS && request != PICK_PREPARED_GAME) return;
        if (result != RESULT_OK || data == null || store == null) return;
        LinkedHashSet<Uri> items = new LinkedHashSet<>();
        if (data.getData() != null) items.add(data.getData());
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int index = 0; index < clip.getItemCount(); index++) {
                Uri uri = clip.getItemAt(index).getUri();
                if (uri != null) items.add(uri);
            }
        }
        if (items.isEmpty()) return;
        if (request == PICK_IMPORT_BASE || request == PICK_IMPORT_ADDONS) {
            selectImportFiles(request, new ArrayList<>(items));
        } else {
            importGameFiles(new ArrayList<>(items), request);
        }
    }

    private void importGameFiles(List<Uri> items, int request) {
        if (store == null) return;
        if (importing || session != null || gameProcessAlive()) {
            feedback(R.string.game_import_busy);
            return;
        }
        boolean rawSelection = request == PICK_IMPORT_BASE;
        if (PcPairing.isPreview(this) && PcPairing.currentFingerprint(this).isEmpty()) {
            feedback(R.string.pc_pair_required);
            showPcPortPage();
            return;
        }
        importing = true;
        dismissSettingsPages();
        screen.message(rawSelection ? R.string.autoport_copying : R.string.importing);
        render();
        worker.execute(() -> {
            int message;
            RuntimeStore.Game game = null;
            boolean queued = false;
            AutoPortJob staged = null;
            try {
                Uri first = items.get(0);
                if (rawSelection) {
                    staged = AutoPortJob.stage(autoPortRoot, getContentResolver(), items);
                    message = R.string.autoport_queued;
                    queued = true;
                } else if (request == PICK_PREPARED_GAME) {
                    game = installPreparedGame(items);
                    message = store.ready(game) ? R.string.ready : R.string.module_imported;
                } else {
                    String name = AutoPortJob.fileName(getContentResolver(), first);
                    if (!AutoPortJob.extension(name).isEmpty()) {
                        AutoPortJob.stage(autoPortRoot, getContentResolver(), first, name);
                        message = R.string.autoport_queued;
                        queued = true;
                    } else {
                        try (InputStream input = openImportSource(first)) { game = store.install(input); }
                        message = store.ready(game) ? R.string.ready : R.string.module_imported;
                    }
                }
            } catch (RuntimeStore.Failure error) {
                message = error.message;
            } catch (SecurityException | java.io.FileNotFoundException error) {
                message = R.string.denied;
            } catch (IOException | JSONException error) {
                message = R.string.malformed;
            }
            int text = message;
            RuntimeStore.Game imported = game;
            boolean openStatus = queued;
            AutoPortJob stagedDraft = staged;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                if (imported != null) {
                    store.games.put(imported.title, imported);
                    artwork.remove(imported.title);
                    catalog.setListed(imported, true);
                    selectGame(imported);
                }
                screen.message(text);
                render();
                if (stagedDraft != null && items.get(0).equals(importBase)
                        && items.subList(1, items.size()).equals(importAddons)) {
                    importDraftJob = stagedDraft.directory.getName();
                }
                if (!isFinishing()) {
                    if (openStatus) showAutoPortPage();
                    else if (rawSelection) {
                        showImportPage();
                        feedback(text);
                    }
                }
            });
        });
    }

    private RuntimeStore.Game installPreparedGame(List<Uri> items) throws IOException, JSONException {
        Uri module = null;
        Uri data = null;
        if (items.size() > 2) throw new RuntimeStore.Failure(R.string.game_import_bad_prepared);
        for (Uri uri : items) {
            String name = AutoPortJob.fileName(getContentResolver(), uri).toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".nx2amodule") && module == null) module = uri;
            else if (name.endsWith(".nx2agame") && data == null) data = uri;
            else throw new RuntimeStore.Failure(R.string.game_import_bad_prepared);
        }
        if (items.size() == 1) {
            try (InputStream input = openImportSource(items.get(0))) { return store.install(input); }
        }
        try (InputStream host = openImportSource(module); InputStream pack = openImportSource(data)) {
            return store.installPort(host, pack);
        }
    }

    private InputStream openImportSource(Uri uri) throws IOException {
        InputStream input = getContentResolver().openInputStream(uri);
        if (input == null) throw new java.io.FileNotFoundException();
        return input;
    }

    void selectGame(RuntimeStore.Game game) {
        if ((selected == game && selectedSwitch2 == null) || (game != null && !catalog.listed(game))) return;
        boolean platformChanged = selectedSwitch2 != null;
        selectedSwitch2 = null;
        if (!importing && session == null && (platformChanged || selected == null || game == null || !selected.title.equals(game.title))) {
            screen.message(0);
        }
        selected = game;
        getPreferences(MODE_PRIVATE).edit().remove("selected_switch2")
            .putString("selected", game == null ? null : game.title).apply();
        render();
    }

    private RuntimeStore.Game firstVisibleGame() {
        return store.visibleGames().stream().filter(catalog::listed).findFirst().orElse(null);
    }

    Bitmap artwork(RuntimeStore.Game game) {
        String key = game.port == null ? game.title : game.port.component.getPackageName() + "/" + game.port.versionCode;
        if (!artwork.containsKey(key)) artwork.put(key, game.port == null ? preferences.artwork(game) : ports.artwork(game.port));
        return artwork.get(key);
    }

    private void primary() {
        if (session != null || importing) return;
        Switch2Library.Entry entry = selectedSwitch2Game();
        if (entry != null) {
            openSwitch2Entry(entry);
            return;
        }
        if (selected == null) return;
        if (store.ready(selected) && store.canRun(selected)) {
            play(selected);
            return;
        }
        select();
    }

    private void acceptShortcut(Intent intent) {
        if (store == null || intent == null || !OPEN_TITLE.equals(intent.getAction())) return;
        String title = intent.getStringExtra(GameActivity.TITLE);
        if (title == null || !title.matches("[0-9A-F]{16}")) return;
        intent.setAction(Intent.ACTION_MAIN);
        pendingTitle = title;
        RuntimeStore.Game game = store.find(title);
        if (game == null) return;
        if (store.hidden(game)) {
            screen.message(R.string.missing);
            return;
        }
        selectGame(game);
    }

    private void openShortcut() {
        if (pendingTitle == null || session != null || importing || store == null) return;
        RuntimeStore.Game game = store.find(pendingTitle);
        if (game == null && !discovered) return;
        pendingTitle = null;
        if (game != null && !store.hidden(game) && store.ready(game) && store.canRun(game)) play(game);
        else screen.message(R.string.missing);
    }

    private void pinShortcut(RuntimeStore.Game game) {
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) {
            screen.message(R.string.shortcut_unavailable);
            return;
        }
        Intent open = new Intent(this, ShellActivity.class).setAction(OPEN_TITLE).putExtra(GameActivity.TITLE, game.title);
        Bitmap image = artwork(game);
        Icon icon = image == null ? Icon.createWithResource(this, R.mipmap.ns2_launcher) : Icon.createWithBitmap(image);
        manager.requestPinShortcut(new ShortcutInfo.Builder(this, game.title).setIntent(open)
            .setShortLabel(game.name).setIcon(icon).build(), null);
    }

    private void importTransfers() {
        if (store == null || inbox == null || importing || session != null || gameProcessAlive()) return;
        for (RuntimeStore.Game game : store.games.values()) {
            if (store.hidden(game)) continue;
            File source = new File(inbox, game.title);
            File module = new File(source, "host.nx2amodule");
            File pack = new File(source, "game.nx2agame");
            File save = new File(source, "progress.nx2asave");
            boolean hasModule = module.isFile();
            boolean hasPack = pack.isFile() && (hasModule || !store.ready(game));
            boolean hasSave = save.isFile() && !saves.exists(game);
            if (!hasModule && !hasPack && !hasSave) continue;
            importing = true;
            screen.message(R.string.importing);
            render();
            worker.execute(() -> {
                int message;
                RuntimeStore.Game active = game;
                try {
                    if (hasModule) {
                        try (InputStream archive = Files.newInputStream(module.toPath())) { active = store.install(archive, game); }
                        if (!module.delete()) android.util.Log.w("NX2A", "Transferred framework retained");
                    }
                    if (hasPack) {
                        try (InputStream archive = Files.newInputStream(pack.toPath())) { store.install(archive, active); }
                        if (!pack.delete()) android.util.Log.w("NX2A", "Transferred game archive retained");
                    }
                    if (hasSave) {
                        try (InputStream archive = Files.newInputStream(save.toPath())) { saves.importGame(active, archive); }
                        if (!save.delete()) android.util.Log.w("NX2A", "Transferred save archive retained");
                    }
                    android.util.Log.i("NX2A", "Imported transfer for " + active.title + ", game=" + hasPack
                        + ", save=" + hasSave + ", module=" + hasModule);
                    message = hasSave ? R.string.save_imported : hasModule ? R.string.module_imported : R.string.ready;
                } catch (RuntimeStore.Failure error) {
                    message = error.message;
                } catch (IOException | JSONException error) {
                    android.util.Log.w("NX2A", "Transfer failed", error);
                    message = R.string.transfer_failed;
                }
                int feedback = message;
                RuntimeStore.Game imported = active;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    importing = false;
                    store.games.put(imported.title, imported);
                    artwork.remove(imported.title);
                    selectGame(imported);
                    screen.message(feedback);
                    render();
                    if (feedback == R.string.ready || feedback == R.string.save_imported
                        || feedback == R.string.module_imported) openShortcut();
                    else pendingTitle = null;
                    refreshGames(false);
                });
            });
            break;
        }
    }

    private void pickSave(RuntimeStore.Game game, boolean restore) {
        saveTitle = game.title;
        Intent pick = new Intent(restore ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
            .setType(restore ? "*/*" : "application/zip").addCategory(Intent.CATEGORY_OPENABLE);
        if (!restore) pick.putExtra(Intent.EXTRA_TITLE, game.name + ".nx2asave");
        try {
            startActivityForResult(pick, restore ? SAVE_IMPORT : SAVE_EXPORT);
        } catch (android.content.ActivityNotFoundException error) {
            saveTitle = null;
            screen.message(R.string.denied);
        }
    }

    private void archiveSave(RuntimeStore.Game game, Uri uri, boolean restore) {
        if (importing || session != null || gameProcessAlive()) return;
        importing = true;
        render();
        worker.execute(() -> {
            int message;
            try {
                if (restore) {
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Could not open the save archive");
                        saves.importGame(game, input);
                    }
                } else {
                    try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                        if (output == null) throw new IOException("Could not create the save archive");
                        saves.exportGame(game, output);
                    }
                }
                message = restore ? R.string.save_imported : R.string.save_exported;
            } catch (IOException | JSONException | SecurityException error) {
                message = R.string.save_failed;
            }
            int feedback = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                screen.message(feedback);
                render();
            });
        });
    }

    private void cropCover(RuntimeStore.Game game, Uri uri) {
        importing = true;
        render();
        worker.execute(() -> {
            Bitmap photo;
            try { photo = preferences.coverPhoto(uri); }
            catch (IOException | SecurityException error) { photo = null; }
            Bitmap decoded = photo;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                render();
                if (decoded == null) {
                    screen.message(R.string.cover_error);
                    return;
                }
                CoverCrop crop = new CoverCrop(this, decoded);
                LinearLayout content = new LinearLayout(this);
                content.addView(crop, new LinearLayout.LayoutParams(-1, dp(225)));
                SettingsPage page = new SettingsPage(this, R.string.crop_cover);
                page.item(content);
                page.note(R.string.crop_help);
                page.footer(R.string.done, () -> {
                    Bitmap cropped = crop.result();
                    page.dismiss();
                    changeCover(game, cropped);
                });
                showSettingsPage(page);
            });
        });
    }

    private void changeCover(RuntimeStore.Game game, Bitmap cover) {
        importing = true;
        render();
        worker.execute(() -> {
            int result;
            try {
                preferences.changeCover(game, cover);
                result = R.string.cover_saved;
            } catch (IOException | SecurityException error) {
                result = R.string.cover_error;
            }
            int text = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                artwork.remove(game.title);
                screen.message(text);
                render();
            });
        });
    }

    private void chooseCover(RuntimeStore.Game game) {
        coverTitle = game.title;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE), COVER);
        } catch (android.content.ActivityNotFoundException error) {
            coverTitle = null;
            screen.message(R.string.cover_error);
        }
    }

    private void settings() {
        settings(0);
    }

    private void settings(int initialCategory) {
        Switch2Library.Entry entry = selectedSwitch2Game();
        if (entry != null) {
            if (session == null && !importing) showSwitch2GameOptions(entry);
            return;
        }
        RuntimeStore.Game game = selected;
        if (game == null || session != null || importing) return;
        SettingsPage page = new SettingsPage(this, R.string.settings);
        String version = getString(R.string.version_short, game.version);
        String details = game.dataBytes > 0 ? version + " · " + Formatter.formatFileSize(this, game.dataBytes) : version;
        page.intro(game.name, details + " · " + getString(R.string.s2_game_per_title), artwork(game), true);
        boolean local = game.port == null;
        boolean ready = store.ready(game);
        Bundle installed = null;
        List<String> current = null;
        if (ready) {
            try {
                if (local) current = preferences.options(game);
                else {
                    installed = ports.options(game.port);
                    current = installed.getStringArrayList("options");
                }
            } catch (IOException unavailable) {
                android.util.Log.w("NX2A", "Could not read current per-game options", unavailable);
            }
        }
        appendLaunchOptions(page, game, current, installed, ready);
        if (local) {
            page.action(R.string.touch_layout_editor, true, () -> openGameTouchEditor(game));
        }
        if (local || game.port.graphics) {
            page.action(R.string.pad_mapping, true, () -> PadMapping.show(this, store, game));
        }
        if (!local && !game.port.graphics) page.note(R.string.s2_game_controls_unavailable);

        page.category(R.string.s2_game_audio, R.drawable.s2_ic_volume);
        page.note(R.string.s2_game_audio_phone);

        page.category(R.string.s2_game_preparation, R.drawable.s2_ic_build);
        page.section(R.string.s2_game_pack_state);
        page.note(version);
        if (local) {
            page.note(ready ? R.string.ready_local : R.string.manage_note);
            if (ready && game.vulkan) page.note(R.string.s2_game_shaders_ready);
            page.section(R.string.s2_options_advanced);
            page.action(R.string.import_game, true, () -> { page.dismiss(); pickGame(PICK); });
        } else {
            page.note(current == null ? R.string.s2_game_pack_unconfirmed : R.string.ready_installed);
            if (current != null && game.port.shaders) page.note(R.string.s2_game_shaders_ready);
        }

        page.category(R.string.console_files, R.drawable.s2_ic_folder);
        appendGameFiles(page, game, ready);
        if (current == null) {
            page.footer(ready ? R.string.play : R.string.done, () -> {
                page.dismiss();
                if (ready) play(game);
            });
        }
        if (initialCategory != 0) page.startCategory(initialCategory);
        showSettingsPage(page);
    }

    private void openGameTouchEditor(RuntimeStore.Game game) {
        try {
            TouchLayoutEditor editor = new TouchLayoutEditor(this, store, preferences, game, artwork(game), shellOptions());
            activeTouchEditor = editor;
            editor.setOnDismissListener(() -> {
                if (activeTouchEditor == editor) activeTouchEditor = null;
            });
            editor.show();
        } catch (IOException | JSONException error) {
            android.util.Log.w("NX2A", "Touch layout data is unavailable", error);
            feedback(R.string.options_error);
        }
    }

    private void appendGameFiles(SettingsPage page, RuntimeStore.Game game, boolean ready) {
        boolean local = game.port == null;
        page.action(R.string.s2_options_folders, true, () -> showGameFolders(game));
        page.action(R.string.s2_options_share_log, true, () -> shareGameLog(game));
        if (local ? ready : game.port.romfsMods) {
            page.action(R.string.romfs_mods, true, () -> openRomfsMods(game));
        }
        if (timelineSupported(game)) {
            page.section(R.string.settings_saves);
            page.action(R.string.s2_options_backup_save, true, () -> runSaveTask(
                () -> snapshot(game, false) ? R.string.timeline_created : R.string.timeline_no_save, () -> {}));
            page.action(R.string.timeline, true, () -> openTimeline(game));
        }
        if (local) {
            page.action(R.string.import_save, true, () -> { page.dismiss(); pickSave(game, true); });
            TextView export = page.action(R.string.export_save, saves.exists(game), () -> { page.dismiss(); pickSave(game, false); });
            page.action(R.string.restore_backup, saves.backups(game).length > 0, () ->
                restoreBackup(game, () -> export.setEnabled(saves.exists(game))));
            page.action(R.string.cloud_sync_now, cloudFolder() != null, () ->
                synchronizeSave(game, CloudSaves.Choice.ASK, null, () -> export.setEnabled(saves.exists(game))));
            page.section(R.string.settings_appearance);
            page.action(R.string.choose_cover, true, () -> { page.dismiss(); chooseCover(game); });
            TextView reset = page.action(R.string.reset_cover, preferences.cover(game).isFile(), null);
            reset.setOnClickListener(view -> {
                if (preferences.cover(game).delete()) {
                    artwork.remove(game.title);
                    page.updateArtwork(artwork(game));
                    Toast.makeText(this, R.string.cover_saved, Toast.LENGTH_SHORT).show();
                    reset.setEnabled(false);
                    render();
                }
            });
        }
        page.section(R.string.manage_game);
        page.action(R.string.pin_shortcut, ready, () -> { page.dismiss(); pinShortcut(game); });
        if (local) {
            page.action(R.string.cheats, !new CheatLibrary(store, game).build().isEmpty(), () -> showCheats(game));
            page.destructive(R.string.delete_game, () -> confirm(getString(R.string.delete_game_question, game.name),
                getText(R.string.delete_game_help), R.string.delete_game, () -> {
                    page.dismiss();
                    deleteGame(game);
                }));
        }
        catalog.gameOptions(page, game);
    }

    private void deleteGame(RuntimeStore.Game game) {
        if (session != null || gameProcessAlive()) {
            feedback(R.string.delete_game_running);
            return;
        }
        if (importing || store.hidden(game)) return;
        importing = true;
        feedback(R.string.deleting_game);
        render();
        worker.execute(() -> {
            int message = R.string.game_deleted;
            try { store.removeGameData(game); }
            catch (IOException error) {
                android.util.Log.w("NX2A", "Game deletion could not finish", error);
                message = R.string.delete_game_error;
            }
            int result = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                if (store.hidden(game)) {
                    if (game.title.equals(pendingTitle)) pendingTitle = null;
                    artwork.remove(game.title);
                    if (selected == game) selectGame(firstVisibleGame());
                }
                feedback(result);
                render();
            });
        });
    }

    private void appendLaunchOptions(SettingsPage page, RuntimeStore.Game game, List<String> current,
                                     Bundle installed, boolean ready) {
        page.category(R.string.s2_game_general, R.drawable.s2_ic_settings);
        if (current == null) {
            page.action(R.string.diagnostics, true, () -> openDiagnostics(game));
            page.category(R.string.s2_game_graphics, R.drawable.s2_ic_image);
            page.note(game.port != null ? R.string.installed_options_unavailable
                : ready ? R.string.options_error : R.string.manage_note);
            page.category(R.string.console_controls, R.drawable.s2_ic_gamepad);
            return;
        }
        boolean modern = installed != null && installed.getInt("options_version") >= 2;
        boolean graphics = installed == null ? game.vulkan : installed.getBoolean("graphics");
        boolean limit = installed != null && game.port.adjustFps;
        boolean scalable = installed != null && game.port.renderScale;
        GameOptionsSaver.Writer writer = launchWriter(game, current, installed);
        GameOptionsSaver autosave = new GameOptionsSaver(writer, () -> feedback(R.string.options_error));
        appendLaunchControls(page, game, current, installed, modern, graphics, limit, scalable, writer, autosave);
    }

    private GameOptionsSaver.Writer launchWriter(RuntimeStore.Game game, List<String> current, Bundle installed) {
        boolean modern = installed != null && installed.getInt("options_version") >= 2;
        Bundle legacy = new Bundle();
        if (installed != null && !modern) {
            for (String key : new String[]{"overlay", "rumble", "docked", "fps"}) {
                String fallback = "docked".equals(key) ? "" : "fps".equals(key) ? "0" : "1";
                legacy.putString(key, LibraryPreferences.option(current, key, fallback));
            }
            if (game.port.adjustFps) legacy.putString("fps_target", "30".equals(installed.getString("fps_target")) ? "30" : "60");
            if (game.port.renderScale) {
                String scale = installed.getString("render_scale", "1.0");
                legacy.putString("render_scale", "0.75".equals(scale) || "0.85".equals(scale) ? scale : "1.0");
            }
        }
        return changes -> {
            if (installed == null) {
                Bundle display = new Bundle(changes);
                for (String key : LaunchOptions.EXTRA) if (changes.containsKey(key)) {
                    preferences.saveLaunchOption(game, key, changes.getString(key));
                    display.remove(key);
                }
                if (!display.isEmpty()) preferences.save(game, display);
            } else if (modern) ports.save(game.port, changes);
            else {
                Bundle payload = new Bundle(legacy);
                payload.putAll(changes);
                ports.save(game.port, payload);
                legacy.putAll(changes);
            }
        };
    }

    private void appendLaunchControls(SettingsPage page, RuntimeStore.Game game, List<String> current, Bundle installed,
            boolean modern, boolean graphics, boolean limit, boolean scalable, GameOptionsSaver.Writer writer, GameOptionsSaver autosave) {
        if (installed != null && installed.getBoolean("custom_driver_supported")) {
            page.action(R.string.graphics_vulkan_driver, true, () -> showDriverManager(game));
        } else if (installed != null && installed.getBoolean("vulkan_driver_supported")) {
            String[] drivers = {"system", "packaged"};
            autosave.choice(page.choice(R.string.graphics_vulkan_driver, R.array.graphics_vulkan_drivers,
                GameOptionsSaver.index(drivers, installed.getString("vulkan_driver"), 0)), "vulkan_driver", drivers);
        } else if (installed == null && graphics && game.module == null && localCustomDrivers()) {
            page.action(R.string.graphics_vulkan_driver, true, () -> showDriverManager(game));
        }
        String docked = LibraryPreferences.option(current, "docked", "");
        String[] modes = {"", "1", "0"};
        autosave.choice(page.choice(R.string.settings_game_mode, R.array.settings_game_modes,
            GameOptionsSaver.index(modes, docked, 0)), "docked", modes);
        page.action(R.string.diagnostics, true, () -> openDiagnostics(game));
        if (game.port == null) {
            page.action(R.string.s2_game_restore, true, () -> confirm(game.name, getText(R.string.s2_game_restore_explanation),
                R.string.s2_game_restore, () -> restoreGameGraphics(page, game)));
        }

        boolean graphicsProfiles = graphics || limit || scalable;
        boolean gameLanguage = (modern && graphics) || (installed == null && game.module == null);
        page.category(R.string.s2_game_graphics, R.drawable.s2_ic_image, false);
        page.section(R.string.s2_game_image);
        String[] scales = modern ? LaunchOptions.SCALES : new String[]{"1.0", "0.85", "0.75"};
        if (scalable) {
            int scale = GameOptionsSaver.index(scales, installed.getString("render_scale"), 0);
            autosave.choice(page.choice(R.string.render_resolution, modern ? R.array.s2_game_scales : R.array.render_resolutions,
                scale, true), "render_scale", scales);
        }
        if (graphics) {
            bindGraphicsChoice(page, autosave, current, "aspect", R.string.graphics_aspect, R.array.graphics_aspects,
                new String[]{"0", "1", "2"}, true);
            boolean fsr1 = installed == null ? game.module == null : installed.getBoolean("fsr1");
            bindGraphicsChoice(page, autosave, current, "sr", R.string.graphics_filter,
                fsr1 ? R.array.s2_upscale_modes : R.array.graphics_filters,
                fsr1 ? new String[]{"0", "1", "2"} : new String[]{"0", "1"}, true);
            if (installed != null && installed.getBoolean("temporal_upscale_supported")) {
                String[] algorithms = LaunchOptions.TEMPORAL_UPSCALERS;
                int selected = GameOptionsSaver.index(algorithms, launchOption(game, installed, "temporal_upscale"), 0);
                autosave.choice(page.choice(R.string.s2_temporal_upscale, R.array.s2_temporal_upscale_modes, selected),
                    "temporal_upscale", algorithms);
            }
            bindGraphicsChoice(page, autosave, current, "sharpness", R.string.graphics_sharpen, R.array.graphics_sharpness,
                new String[]{"0", "25", "50", "75", "100"});
            autosave.toggle(page.toggle(R.string.graphics_fxaa, "1".equals(LibraryPreferences.option(current, "fxaa", "0"))), "fxaa");
        }
        if (graphicsProfiles || gameLanguage) {
            page.section(R.string.s2_game_graphics_details);
            appendGraphicLinks(page, game, installed, writer, graphicsProfiles, gameLanguage);
        }
        page.section(R.string.s2_game_frames);
        if (limit) {
            String[] rates = modern ? LaunchOptions.FRAME_RATES : new String[]{"30", "60"};
            int rate = GameOptionsSaver.index(rates, installed.getString("fps_target"), modern ? 0 : 1);
            autosave.choice(page.choice(R.string.frame_rate_limit, modern ? R.array.s2_game_frame_rates : R.array.frame_rate_limits,
                rate), "fps_target", rates);
        }
        if (limit && scalable) page.action(R.string.graphics_presets, true, () -> showGraphicsPresets(page, writer));
        if (fpsMonitorSupported(game, installed)) {
            page.action(R.string.fps_monitor, true, () -> showFpsMonitor(game));
        } else {
            addShowFpsToggle(page, autosave, game, current);
        }
        if (graphics) {
            autosave.toggle(page.toggle(R.string.graphics_framegen, "1".equals(LibraryPreferences.option(current, "framegen", "0"))),
                "framegen");
            page.note(R.string.graphics_framegen_help);
        }
        if (modern && scalable) {
            page.section(R.string.s2_game_scene);
            int dynamic = GameOptionsSaver.index(LaunchOptions.DYNAMIC, launchOption(game, installed, "dynamic_resolution"), 0);
            autosave.choice(page.choice(R.string.s2_game_dynamic, R.array.s2_game_dynamic_modes, dynamic),
                "dynamic_resolution", LaunchOptions.DYNAMIC);
            page.note(R.string.s2_game_dynamic_help);
        }
        if (graphics && (modern || (installed == null && game.module == null))) {
            page.section(R.string.s2_options_advanced);
            int async = GameOptionsSaver.index(LaunchOptions.ASYNC, launchOption(game, installed, "async_replay"), 0);
            autosave.choice(page.choice(R.string.s2_game_async, R.array.s2_game_async_modes, async), "async_replay", LaunchOptions.ASYNC);
            if (installed == null || installed.getBoolean("gpu_tuning")) {
                boolean placed = installed == null || installed.getBoolean("gpu_placed");
                String[] mappings = placed ? LaunchOptions.GPU_PLACED_MODES : LaunchOptions.GPU_MEMORY_MODES;
                int memory = GameOptionsSaver.index(mappings, launchOption(game, installed, "gpu_memory"), 0);
                autosave.choice(page.choice(R.string.s2_game_gpu_memory,
                    placed ? R.array.s2_game_gpu_placed_modes : R.array.s2_game_gpu_memory_modes, memory), "gpu_memory", mappings);
                int timing = GameOptionsSaver.index(LaunchOptions.GPU_TIMINGS, launchOption(game, installed, "gpu_timing"), 0);
                autosave.choice(page.choice(R.string.s2_game_gpu_timing, R.array.s2_game_gpu_timing_modes, timing),
                    "gpu_timing", LaunchOptions.GPU_TIMINGS);
            }
        }
        page.note(R.string.s2_game_auto_saved);
        page.note(R.string.options_restart);

        page.category(R.string.console_controls, R.drawable.s2_ic_gamepad);
        autosave.toggle(page.toggle(R.string.overlay, enabledOption(current, "overlay", "1")), "overlay");
        autosave.toggle(page.toggle(R.string.rumble, enabledOption(current, "rumble", "1")), "rumble");
    }

    private void appendGraphicLinks(SettingsPage page, RuntimeStore.Game game, Bundle installed,
                                    GameOptionsSaver.Writer writer, boolean profiles, boolean language) {
        if (profiles) page.action(R.string.graphics_profiles, true, () -> showGraphicsProfiles(page, game, writer));
        if (language) {
            String selected = launchOption(game, installed, "language");
            CharSequence[] labels = getResources().getTextArray(R.array.s2_game_languages);
            TextView row = page.action(getString(R.string.s2_game_language_value,
                labels[GameOptionsSaver.index(LaunchOptions.LANGUAGES, selected, 0)]), true, null);
            row.setOnClickListener(view -> showLanguageOptions(row, writer));
        }
    }

    private boolean fpsMonitorSupported(RuntimeStore.Game game, Bundle installed) {
        return game.port == null ? game.fpsCounterOptions
            : installed != null && installed.getInt("options_version") >= 2
                && installed.getBoolean("fps_counter_options_supported");
    }

    private boolean fpsMonitorAvailable(RuntimeStore.Game game) {
        if (!store.ready(game)) return false;
        try {
            return fpsMonitorSupported(game, game.port == null ? null : ports.options(game.port));
        } catch (IOException unavailable) {
            return false;
        }
    }

    private void addShowFpsToggle(SettingsPage page, GameOptionsSaver saver, RuntimeStore.Game game, List<String> settings) {
        boolean fpsDefault = game.port == null && shellOptions().getBoolean(GameActivity.DEFAULT_FPS, false);
        saver.toggle(page.toggle(R.string.fps, enabledOption(settings, "fps", fpsDefault ? "1" : "0")), "fps");
    }

    private void showFpsMonitor(RuntimeStore.Game game) {
        try {
            Bundle installed = game.port == null ? null : ports.options(game.port);
            List<String> settings = installed == null ? preferences.options(game) : installed.getStringArrayList("options");
            if (!fpsMonitorSupported(game, installed) || settings == null) {
                feedback(R.string.options_error);
                return;
            }
            SettingsPage page = new SettingsPage(this, R.string.fps_monitor);
            GameOptionsSaver saver = new GameOptionsSaver(launchWriter(game, settings, installed), () -> feedback(R.string.options_error));
            addShowFpsToggle(page, saver, game, settings);
            String value = LibraryPreferences.option(settings, "fps_rows", "7");
            int rows = value.matches("[0-9]|[12][0-9]|3[01]") ? Integer.parseInt(value) : 7;
            GameOptionsSaver.Bitmask mask = saver.bitmask("fps_rows", rows);
            mask.bind(page.toggle(R.string.fps_monitor_number, mask.enabled(1)), 1);
            mask.bind(page.toggle(R.string.fps_monitor_temperatures, mask.enabled(6)), 6);
            mask.bind(page.toggle(R.string.fps_monitor_graph, mask.enabled(16)), 16);

            String[] steps = {"0", "1", "2", "3"};
            bindGraphicsChoice(page, saver, settings, "fps_pos", R.string.fps_monitor_position, R.array.fps_monitor_positions, steps);
            int size = GameOptionsSaver.index(steps, LibraryPreferences.option(settings, "fps_size", "1"), 1);
            saver.choice(page.choice(R.string.fps_monitor_size, R.array.fps_monitor_sizes, size), "fps_size", steps);
            page.note(R.string.fps_monitor_help);
            showSettingsPage(page);
        } catch (IOException error) {
            feedback(R.string.options_error);
        }
    }

    private void bindGraphicsChoice(SettingsPage page, GameOptionsSaver saver, List<String> current,
                                    String key, int label, int items, String[] values) {
        bindGraphicsChoice(page, saver, current, key, label, items, values, false);
    }

    private void bindGraphicsChoice(SettingsPage page, GameOptionsSaver saver, List<String> current,
                                    String key, int label, int items, String[] values, boolean adaptLabel) {
        int selected = GameOptionsSaver.index(values, LibraryPreferences.option(current, key, values[0]), 0);
        saver.choice(page.choice(label, items, selected, adaptLabel), key, values);
    }

    private String launchOption(RuntimeStore.Game game, Bundle installed, String key) {
        if (installed != null) return installed.getString(key, "");
        try { return preferences.launchOption(game, key); }
        catch (IOException error) {
            android.util.Log.w("NX2A", "Could not read a game launch option", error);
            return "";
        }
    }

    private DriverPackages driverPackages() {
        return new DriverPackages(getFilesDir(), android.os.Build.VERSION.SDK_INT);
    }

    private boolean localCustomDrivers() {
        return new File(getApplicationInfo().nativeLibraryDir, "libadrenotools.so").isFile();
    }

    private String driverKey(RuntimeStore.Game game) {
        return game == null ? DEFAULT_GPU_DRIVER : "gpu_driver_" + game.title;
    }

    private String driverPreference(RuntimeStore.Game game) {
        SharedPreferences prefs = shellOptions();
        String choice = prefs.getString(driverKey(game), "");
        if (!choice.isEmpty()) return choice;
        String global = prefs.getString(DEFAULT_GPU_DRIVER, "");
        return global.isEmpty() && prefs.contains(driverKey(game)) ? "system" : global;
    }

    private void showDriverManager(RuntimeStore.Game game) {
        SettingsPage page = new SettingsPage(this, R.string.s2_driver_manager);
        driverPage = page;
        String choice = shellOptions().getString(driverKey(game), "");
        page.section(R.string.s2_driver_selected);
        if (game != null) driverRow(page, game, choice, "", getString(R.string.s2_driver_inherit));
        driverRow(page, game, game == null && choice.isEmpty() ? "system" : choice, "system", getString(R.string.s2_driver_system));
        if (game != null && game.port != null && game.port.packagedDriver) {
            driverRow(page, game, choice, "packaged", getString(R.string.s2_driver_packaged));
        }
        for (DriverPackages.Entry entry : driverPackages().entries()) {
            String details = entry.version.isEmpty() ? entry.name : entry.name + " · " + entry.version;
            driverRow(page, game, choice, entry.id, details);
        }
        page.section(R.string.s2_driver_packages);
        page.action(R.string.s2_driver_import, true, () -> pickDriver(game));
        page.note(R.string.s2_driver_launch_note);
        showSettingsPage(page);
    }

    private void driverRow(SettingsPage page, RuntimeStore.Game game, String current, String value, String label) {
        TextView row = page.action(label, true, () -> {
            if (current.equals(value)) return;
            shellOptions().edit().putString(driverKey(game), value).apply();
            page.dismiss();
            showDriverManager(game);
        });
        boolean chosen = current.equals(value);
        row.setSelected(chosen);
        if (chosen) {
            row.setText(getString(R.string.s2_driver_checked, label));
            row.setContentDescription(label);
        }
    }

    private void pickDriver(RuntimeStore.Game game) {
        driverPickerTitle = game == null ? null : game.title;
        try {
            Intent chooser = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
            startActivityForResult(chooser, PICK_GPU_DRIVER);
        } catch (android.content.ActivityNotFoundException unavailable) {
            driverPickerTitle = null;
            feedback(R.string.s2_driver_invalid);
        }
    }

    private void installDriver(Uri document, String title) {
        RuntimeStore.Game game = title == null || store == null ? null : store.find(title);
        SettingsPage progress = new SettingsPage(this, R.string.s2_driver_import);
        progress.note(R.string.s2_driver_installing);
        progress.progressBar().setIndeterminate(true);
        showSettingsPage(progress);
        worker.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(document)) {
                DriverPackages.Entry entry = driverPackages().install(input, null);
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    progress.dismiss();
                    if (driverPage != null && driverPage.isShowing()) driverPage.dismiss();
                    showDriverManager(game);
                    Toast.makeText(this, getString(R.string.s2_driver_installed, entry.name), Toast.LENGTH_SHORT).show();
                });
            } catch (IOException | SecurityException error) {
                android.util.Log.w("NX2A", "Driver installation failed", error);
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    progress.dismiss();
                    feedback(R.string.s2_driver_invalid);
                });
            }
        });
    }

    private void showLanguageOptions(TextView row, GameOptionsSaver.Writer writer) {
        SettingsPage page = new SettingsPage(this, R.string.s2_game_language);
        CharSequence[] labels = getResources().getTextArray(R.array.s2_game_languages);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            page.action(labels[i], true, () -> {
                Bundle changes = new Bundle();
                changes.putString("language", LaunchOptions.LANGUAGES[index]);
                try {
                    writer.save(changes);
                    row.setText(getString(R.string.s2_game_language_value, labels[index]));
                    page.dismiss();
                } catch (IOException error) { feedback(R.string.options_error); }
            });
        }
        showSettingsPage(page);
    }

    private void restoreGameGraphics(SettingsPage page, RuntimeStore.Game game) {
        try {
            preferences.restoreLaunchGraphics(game);
            page.dismiss();
            feedback(R.string.options_saved);
            settings();
        } catch (IOException error) {
            feedback(R.string.options_error);
        }
    }

    private void showGraphicsPresets(SettingsPage parent, GameOptionsSaver.Writer writer) {
        SettingsPage page = new SettingsPage(this, R.string.graphics_presets);
        int[] labels = {R.string.graphics_power, R.string.graphics_balanced, R.string.graphics_speed};
        String[] rates = {"30", "30", "60"}, scales = {"0.75", "0.85", "0.75"};
        for (int i = 0; i < labels.length; i++) {
            final int preset = i;
            page.action(labels[i], true, () -> {
                Bundle changes = new Bundle();
                changes.putString("fps_target", rates[preset]);
                changes.putString("render_scale", scales[preset]);
                try {
                    writer.save(changes);
                    page.dismiss();
                    parent.dismiss();
                    settings(R.string.s2_game_graphics);
                } catch (IOException error) { feedback(R.string.options_error); }
            });
        }
        page.note(R.string.graphics_preset_help);
        showSettingsPage(page);
    }

    private Bundle graphicsSnapshot(RuntimeStore.Game game, Bundle installed) throws IOException {
        List<String> rows = installed == null ? preferences.options(game) : installed.getStringArrayList("options");
        if (rows == null) throw new IOException("Game settings unavailable");
        Bundle snapshot = GraphicsProfiles.capture(rows, installed, installed == null ? game.vulkan : installed.getBoolean("graphics"),
            installed != null && game.port.renderScale, installed != null && game.port.adjustFps);
        if (installed == null && game.module == null && game.vulkan) {
            for (String key : new String[]{"async_replay", "gpu_memory", "gpu_timing"}) {
                String value = preferences.launchOption(game, key);
                if (GraphicsProfiles.valid(key, value)) snapshot.putString(key, value);
            }
        }
        return snapshot;
    }

    private void showGraphicsProfiles(SettingsPage parent, RuntimeStore.Game game, GameOptionsSaver.Writer writer) {
        SettingsPage page = new SettingsPage(this, R.string.graphics_profiles);
        page.intro(game.name, null, artwork(game));
        page.note(R.string.graphics_profile_help);
        for (int slot = 0; slot < GraphicsProfiles.SLOTS.length; slot++) {
            final String key = "graphics_slot_" + game.title + "_" + slot;
            String name = shellOptions().getString(key + "_name", null);
            page.section(name == null ? getString(GraphicsProfiles.SLOTS[slot]) : name);
            String saved = shellOptions().getString(key, null);
            if (saved != null) {
                try {
                    Bundle values = GraphicsProfiles.decode(saved);
                    List<String> description = new ArrayList<>();
                    String scale = values.getString("render_scale");
                    if (scale != null) description.add(java.text.NumberFormat.getPercentInstance().format(Double.parseDouble(scale)));
                    String rate = values.getString("fps_target");
                    if (rate != null && !"0".equals(rate)) description.add(rate + " FPS");
                    String temporal = values.getString("temporal_upscale");
                    if ("sgsr2".equals(temporal)) description.add("SGSR 2");
                    if ("fsr31".equals(temporal)) description.add("FSR 3.1");
                    if (!description.isEmpty()) page.note(String.join(" · ", description));
                } catch (IOException invalid) { page.note(R.string.options_error); }
                page.action(R.string.graphics_profile_apply, true, () -> {
                    if (importing || session != null) return;
                    try {
                        Bundle installed = game.port == null ? null : ports.options(game.port);
                        Bundle snapshot = graphicsSnapshot(game, installed);
                        Bundle requested = GraphicsProfiles.decode(saved);
                        Bundle supported = GraphicsProfiles.compatible(requested, snapshot, installed);
                        if (supported.isEmpty()) { feedback(R.string.options_error); return; }
                        writer.save(supported);
                        page.dismiss();
                        parent.dismiss();
                        feedback(supported.size() == requested.size() ? R.string.options_saved : R.string.graphics_profile_partial);
                        settings(R.string.s2_game_graphics);
                    } catch (IOException error) { feedback(R.string.options_error); }
                });
                page.action(R.string.graphics_profile_rename, true, () -> renameGraphicsProfile(key, name, () -> {
                    page.dismiss();
                    showGraphicsProfiles(parent, game, writer);
                }));
                page.destructive(R.string.graphics_profile_clear, () -> confirm(getText(R.string.graphics_profile_clear),
                    getText(R.string.graphics_profile_clear_help), R.string.graphics_profile_clear, () -> {
                        shellOptions().edit().remove(key).remove(key + "_name").apply();
                        page.dismiss();
                        showGraphicsProfiles(parent, game, writer);
                    }));
            }
            Runnable capture = () -> {
                if (importing || session != null) return;
                try {
                    Bundle installed = game.port == null ? null : ports.options(game.port);
                    Bundle snapshot = graphicsSnapshot(game, installed);
                    if (snapshot.isEmpty()) { feedback(R.string.options_error); return; }
                    shellOptions().edit().putString(key, GraphicsProfiles.encode(snapshot)).apply();
                    page.dismiss();
                    showGraphicsProfiles(parent, game, writer);
                } catch (IOException error) { feedback(R.string.options_error); }
            };
            page.action(saved == null ? R.string.graphics_profile_save : R.string.graphics_profile_replace, true, () -> {
                if (saved == null) capture.run();
                else confirm(getText(R.string.graphics_profile_replace), getText(R.string.graphics_profile_replace_help),
                    R.string.graphics_profile_replace, capture);
            });
        }
        showSettingsPage(page);
    }

    private void renameGraphicsProfile(String key, String current, Runnable refresh) {
        SettingsPage namePage = new SettingsPage(this, R.string.graphics_profile_rename);
        android.widget.EditText name = new android.widget.EditText(this);
        name.setTextColor(launcherColors.text);
        name.setHintTextColor(launcherColors.muted);
        name.setHint(R.string.graphics_profile_name);
        name.setSingleLine(true);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        if (current != null) name.setText(current);
        namePage.standalone(name);
        namePage.footer(R.string.done, () -> {
            String next = name.getText().toString().trim();
            if (next.matches("(?s).*\\p{Cntrl}.*")) { name.setError(getText(R.string.graphics_profile_name)); return; }
            SharedPreferences.Editor edit = shellOptions().edit();
            if (next.isEmpty()) edit.remove(key + "_name");
            else edit.putString(key + "_name", next);
            edit.apply();
            namePage.dismiss();
            refresh.run();
        });
        showSettingsPage(namePage);
    }

    private boolean enabledOption(List<String> current, String key, String fallback) {
        return !"0".equals(LibraryPreferences.option(current, key, fallback));
    }

    long lastPlayed(RuntimeStore.Game game) {
        return getPreferences(MODE_PRIVATE).getLong("played_" + game.title, 0);
    }

    RuntimeStore.Game recentGame() {
        if (catalog == null) return null;
        return catalog.ordered().stream().filter(game -> lastPlayed(game) > 0 && store.ready(game) && store.canRun(game))
            .max(java.util.Comparator.comparingLong(this::lastPlayed)).orElse(null);
    }

    void continueRecentGame() {
        if (importing || session != null) return;
        RuntimeStore.Game game = recentGame();
        if (game != null) { selectGame(game); play(game); }
    }

    private void showControllers() {
        controllers.show(store != null, () -> PadMapping.show(this, store, null));
    }

    private SharedPreferences shellOptions() { return LauncherEffects.preferences(this); }

    private static int launcherTheme(SharedPreferences options) {
        return options.getInt(LAUNCHER_THEME, options.getBoolean(DARK_THEME, false) ? 1 : 0);
    }

    private void showLauncherOpening() {
        android.widget.FrameLayout window = findViewById(android.R.id.content);
        android.widget.FrameLayout splash = new android.widget.FrameLayout(this);
        splash.setBackgroundColor(launcherColors.background);
        splash.setClickable(true);
        splash.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.ImageView mark = new android.widget.ImageView(this);
        mark.setImageResource(R.drawable.ns2_mark);
        mark.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        splash.addView(mark, new android.widget.FrameLayout.LayoutParams(dp(76), dp(76), android.view.Gravity.CENTER));
        window.addView(splash, new android.widget.FrameLayout.LayoutParams(-1, -1));
        splash.postDelayed(() -> {
            if (!splash.isAttachedToWindow()) return;
            launcherEffects.play(LauncherEffects.Cue.BOOT);
            splash.animate().alpha(0).setStartDelay(340).setDuration(260)
                .withEndAction(() -> window.removeView(splash)).start();
        }, 120);
    }

    private void applyLauncherOrientation(int mode) {
        int request;
        switch (mode) {
            case PORTRAIT: request = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; break;
            case LANDSCAPE: request = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; break;
            default: request = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; break;
        }
        if (getRequestedOrientation() != request) setRequestedOrientation(request);
    }

    private void shellSettings() {
        shellSettings(0);
    }

    private void shellSettings(int initialCategory) {
        if (store == null || importing || session != null) return;
        SharedPreferences saved = shellOptions();
        SettingsPage page = new SettingsPage(this, R.string.shell_settings);
        page.category(R.string.s2_global_interface, R.drawable.s2_ic_display);
        Bitmap[] previews = catalog.ordered().stream().limit(4).map(this::artwork).toArray(Bitmap[]::new);
        page.themePreviews(launcherTheme(saved), previews, next -> {
            saved.edit().putInt(LAUNCHER_THEME, next).apply();
            launcherEffects.play(LauncherEffects.Cue.CONFIRM);
            reopenLauncherSettings(page, R.string.s2_global_interface);
            recreate();
        });
        SettingsPage.Choice orientation = page.choice(R.string.launcher_orientation, R.array.launcher_orientations,
            saved.getInt(LAUNCHER_ORIENTATION, FOLLOW_SYSTEM));
        orientation.onChanged(next -> {
            if (saved.getInt(LAUNCHER_ORIENTATION, FOLLOW_SYSTEM) == next) return;
            saved.edit().putInt(LAUNCHER_ORIENTATION, next).apply();
            applyLauncherOrientation(next);
        });
        bindToggle(page, R.string.s2_global_opening, LauncherEffects.OPENING, false);
        bindToggle(page, R.string.s2_global_motion, LauncherEffects.REDUCED_MOTION, false);
        bindToggle(page, R.string.s2_global_nintendo, LauncherEffects.NINTENDO_BUTTONS, false);
        Switch interfaceSounds = page.toggle(R.string.s2_global_sounds, saved.getBoolean(LauncherEffects.SOUNDS, true));
        page.action(R.string.s2_global_volume, true, () -> page.startCategory(R.string.s2_global_audio));
        if (android.os.Build.VERSION.SDK_INT >= 33) addLauncherLanguage(page);
        page.note(R.string.s2_global_saved_auto);

        page.category(R.string.s2_global_audio, R.drawable.s2_ic_volume);
        addLauncherAudio(page, interfaceSounds);
        page.section(R.string.s2_global_game_audio);
        bindToggle(page, R.string.audio_mix, GameActivity.MIX_AUDIO, false);

        page.category(R.string.console_controls, R.drawable.s2_ic_gamepad);
        page.action(R.string.controllers, true, this::showControllers);
        page.section(R.string.touch_controls);
        SettingsPage.Choice size = page.choice(R.string.touch_size, R.array.touch_sizes,
            saved.getInt(GameActivity.TOUCH_SIZE, 1));
        SettingsPage.Choice stick = page.choice(R.string.touch_stick, R.array.touch_sticks,
            saved.getInt(GameActivity.TOUCH_STICK, 0));
        size.onChanged(value -> saved.edit().putInt(GameActivity.TOUCH_SIZE, value).apply());
        stick.onChanged(value -> saved.edit().putInt(GameActivity.TOUCH_STICK, value).apply());
        for (RuntimeStore.Game game : store.visibleGames()) {
            page.action(game.name, true, () -> openGameSettings(game));
        }

        page.category(R.string.s2_global_performance, R.drawable.s2_ic_gauge);
        bindToggle(page, R.string.fps, GameActivity.DEFAULT_FPS, false);
        page.note(R.string.s2_global_overlay_local);
        page.section(R.string.graphics_effects);
        for (RuntimeStore.Game game : store.visibleGames()) {
            page.action(game.name, true, () -> openGameSettings(game));
        }

        page.category(R.string.s2_global_drivers, R.drawable.s2_ic_chip);
        page.action(R.string.s2_driver_manager, true, () -> showDriverManager(null));
        page.action(R.string.s2_global_readiness, true, this::showLauncherReadiness);
        page.action(R.string.device_graphics_title, true, this::showDeviceGraphics);

        page.category(R.string.s2_global_storage, R.drawable.s2_ic_folder);
        page.action(R.string.import_center, true, () -> showAutoPortPage(R.string.import_center));
        page.action(R.string.setup_backup, true, this::showSetupBackup);
        page.action(R.string.s2_global_storage_usage, true, this::showLauncherStorage);
        page.action(R.string.choose_game_folder, true, this::chooseGameFolder);
        addCloudSettings(page, saved);

        page.category(R.string.console_about, R.drawable.s2_ic_info);
        addLauncherAbout(page);
        if (initialCategory != 0) page.startCategory(initialCategory);
        launcherEffects.play(LauncherEffects.Cue.OPEN);
        showSettingsPage(page);
    }

    private void reopenLauncherSettings(SettingsPage page, int category) {
        restoredSettingsCategory = category;
        page.dismiss();
    }

    private void restoreLauncherSettings() {
        if (!launcherResumed || restoredSettingsCategory == 0) return;
        int mode = shellOptions().getInt(LAUNCHER_ORIENTATION, FOLLOW_SYSTEM);
        int orientation = getResources().getConfiguration().orientation;
        if ((mode == PORTRAIT && orientation != Configuration.ORIENTATION_PORTRAIT)
                || (mode == LANDSCAPE && orientation != Configuration.ORIENTATION_LANDSCAPE)) return;
        int category = restoredSettingsCategory;
        restoredSettingsCategory = 0;
        shellSettings(category);
    }

    private void openGameSettings(RuntimeStore.Game game) {
        selectGame(game);
        if (selected == game) settings();
    }

    private void bindToggle(SettingsPage page, int label, String key, boolean fallback) {
        SharedPreferences options = shellOptions();
        page.toggle(label, options.getBoolean(key, fallback)).setOnCheckedChangeListener((button, checked) -> {
            options.edit().putBoolean(key, checked).apply();
            launcherEffects.play(LauncherEffects.Cue.CONFIRM);
        });
    }

    private void addLauncherLanguage(SettingsPage page) {
        android.app.LocaleManager manager = getSystemService(android.app.LocaleManager.class);
        if (manager == null) return;
        android.os.LocaleList app = manager.getApplicationLocales();
        int current = app.isEmpty() ? 0 : app.get(0).getLanguage().equals("zh") ? 2 : 1;
        SettingsPage.Choice languages = page.choice(R.string.s2_global_language, R.array.s2_global_languages, current);
        languages.onChanged(next -> {
            if (next == current) return;
            String[] tags = {"", "en-US", "zh-CN"};
            reopenLauncherSettings(page, R.string.s2_global_interface);
            manager.setApplicationLocales(next == 0 ? android.os.LocaleList.getEmptyLocaleList()
                : android.os.LocaleList.forLanguageTags(tags[next]));
        });
    }

    private void addLauncherAudio(SettingsPage page, Switch interfaceSounds) {
        SharedPreferences saved = shellOptions();
        Switch audioSounds = page.toggle(R.string.s2_global_sounds, interfaceSounds.isChecked());
        android.widget.SeekBar volume = new android.widget.SeekBar(this);
        volume.setMax(100);
        volume.setProgress(launcherEffects.volume());
        volume.setMinimumHeight(dp(48));
        volume.setContentDescription(getText(R.string.s2_global_volume));
        volume.setStateDescription(getString(R.string.s2_global_volume_percent, volume.getProgress()));
        volume.setThumbTintList(android.content.res.ColorStateList.valueOf(launcherColors.accent));
        volume.setProgressTintList(android.content.res.ColorStateList.valueOf(launcherColors.accent));
        volume.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(launcherColors.outline));
        page.section(R.string.s2_global_volume);
        page.item(volume);
        Switch follow = page.toggle(R.string.s2_global_follow_touch, saved.getBoolean(LauncherEffects.FOLLOW_TOUCH, false));
        TextView state = page.note(launcherEffects.state());
        state.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.action(R.string.s2_global_test_sound, true, () -> state.setText(launcherEffects.test()));
        android.widget.CompoundButton.OnCheckedChangeListener synchronize = (button, checked) -> {
            if (saved.getBoolean(LauncherEffects.SOUNDS, true) != checked) {
                saved.edit().putBoolean(LauncherEffects.SOUNDS, checked).apply();
                launcherEffects.play(LauncherEffects.Cue.CONFIRM);
            }
            interfaceSounds.setChecked(checked);
            audioSounds.setChecked(checked);
            state.setText(launcherEffects.state());
        };
        interfaceSounds.setOnCheckedChangeListener(synchronize);
        audioSounds.setOnCheckedChangeListener(synchronize);
        follow.setOnCheckedChangeListener((button, checked) -> {
            saved.edit().putBoolean(LauncherEffects.FOLLOW_TOUCH, checked).apply();
            state.setText(launcherEffects.state());
        });
        volume.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int value, boolean user) {
                if (!user) return;
                saved.edit().putInt(LauncherEffects.VOLUME, value).apply();
                bar.setStateDescription(getString(R.string.s2_global_volume_percent, value));
                state.setText(launcherEffects.state());
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {
                launcherEffects.play(LauncherEffects.Cue.CONFIRM);
            }
        });
    }

    private void addCloudSettings(SettingsPage page, SharedPreferences saved) {

        page.section(R.string.cloud_saves);
        boolean connected = cloudFolder() != null;
        TextView chooseCloud = page.action(connected ? R.string.change_cloud : R.string.choose_cloud, true, () -> {
            page.dismiss();
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), CLOUD_FOLDER);
            } catch (android.content.ActivityNotFoundException error) { feedback(R.string.cloud_error); }
        });
        TextView clearCloud = page.action(R.string.clear_cloud, connected, null);
        clearCloud.setOnClickListener(view -> {
            saved.edit().remove("cloud_folder").apply();
            clearCloud.setEnabled(false);
            chooseCloud.setText(R.string.choose_cloud);
            Toast.makeText(this, R.string.cloud_disabled, Toast.LENGTH_SHORT).show();
        });

    }

    void showSettingsPage(SettingsPage page) {
        settingsPages.addLast(page);
        page.setOnDismissListener(() -> settingsPages.remove(page));
        page.show();
    }

    void dismissSettingsPages() {
        while (!settingsPages.isEmpty()) settingsPages.removeLast().dismiss();
    }

    private Uri cloudFolder() {
        String stored = shellOptions().getString("cloud_folder", "");
        return stored.isEmpty() ? null : Uri.parse(stored);
    }

    private void showCheats(RuntimeStore.Game game) {
        CheatLibrary library = new CheatLibrary(store, game);
        final List<CheatLibrary.Entry> entries;
        final boolean[] selected;
        try { entries = library.current(); selected = library.selected(entries.size()); }
        catch (IOException error) { feedback(R.string.cheats_error); return; }
        SettingsPage page = new SettingsPage(this, R.string.cheats);
        page.intro(game.name, getString(R.string.cheat_build, library.build()), artwork(game));
        page.section(R.string.cheats_sources);
        page.action(R.string.cheats_import, true, () -> {
            page.dismiss();
            cheatTitle = game.title;
            try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), CHEAT_IMPORT);
            } catch (android.content.ActivityNotFoundException error) { cheatTitle = null; feedback(R.string.cheats_error); }
        });
        page.action(R.string.cheats_fetch, true, () -> {
            page.dismiss();
            fetchCheats(game, library);
        });
        if (entries.isEmpty()) page.note(R.string.cheats_empty);
        page.section(R.string.cheats);
        Switch master = page.toggle(R.string.cheats_enabled, library.compiled().isFile());
        for (int i = 0; i < entries.size(); i++) {
            CheatLibrary.Entry entry = entries.get(i);
            String name = entry.playable() ? entry.title : getString(R.string.cheats_unsupported, entry.title);
            Switch toggle = page.toggle(name, entry.playable() && (entry.master() || selected[i]));
            toggle.setEnabled(entry.playable() && !entry.master());
            int position = i;
            toggle.setOnCheckedChangeListener((button, value) -> selected[position] = value);
        }
        page.footer(R.string.save_settings, () -> {
            try {
                library.apply(entries, selected, master.isChecked());
                page.dismiss();
                feedback(R.string.options_saved);
            } catch (IOException error) {
                feedback(R.string.cheats_error);
            }
        });
        showSettingsPage(page);
    }

    private void confirmCheatReplace(RuntimeStore.Game game, Runnable replace) {
        try {
            if (new CheatLibrary(store, game).current().isEmpty()) { replace.run(); return; }
        } catch (IOException error) { feedback(R.string.cheats_error); return; }
        confirm(getText(R.string.cheats_replace), getText(R.string.cheats_replace_help), R.string.cheats_replace, replace);
    }

    private void confirm(CharSequence title, CharSequence message, int action, Runnable proceed) {
        SettingsPage page = new SettingsPage(this, title);
        page.confirmation(message, action, proceed);
        showSettingsPage(page);
    }

    private void readCheatFile(RuntimeStore.Game game, Uri source) {
        importing = true;
        render();
        worker.execute(() -> {
            boolean success = false;
            try (android.database.Cursor cursor = getContentResolver().query(source,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
                 InputStream input = getContentResolver().openInputStream(source)) {
                if (cursor == null || !cursor.moveToFirst() || input == null) throw new IOException("Cheat file no longer available");
                new CheatLibrary(store, game).importText(cursor.getString(0), input);
                success = true;
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("NX2A", "Cheat file could not be imported", error);
            }
            boolean imported = success;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                render();
                if (imported) showCheats(game);
                else feedback(R.string.cheats_error);
            });
        });
    }

    private void showLauncherReadiness() {
        SettingsPage page = new SettingsPage(this, R.string.s2_global_readiness);
        TextView result = page.note(getText(R.string.device_graphics_checking));
        showSettingsPage(page);
        List<RuntimeStore.Game> games = new ArrayList<>(libraryOrder());
        worker.execute(() -> {
            DeviceGraphics graphics = DeviceGraphics.inspect();
            int ready = 0;
            for (RuntimeStore.Game game : games) if (store.ready(game) && store.canRun(game)) ready++;
            int readyCount = ready;
            main.post(() -> {
                if (!page.isShowing()) return;
                String graphicsState = getString(graphics.status());
                String installed = getString(R.string.s2_global_readiness_count, readyCount, games.size());
                result.setText(installed + "\n" + graphicsState);
            });
        });
    }

    private void showLauncherStorage() {
        SettingsPage page = new SettingsPage(this, R.string.s2_global_storage_usage);
        TextView usage = page.note(getText(R.string.s2_global_storage_checking));
        page.action(R.string.s2_global_storage_refresh, true, () -> updateLauncherStorage(usage));
        page.section(R.string.s2_global_storage_by_game);
        for (RuntimeStore.Game game : libraryOrder()) {
            String label = game.dataBytes > 0 ? game.name + " · " + Formatter.formatFileSize(this, game.dataBytes) : game.name;
            page.action(label, true, () -> openGameSettings(game));
        }
        showSettingsPage(page);
        updateLauncherStorage(usage);
    }

    private void showSetupBackup() {
        SettingsPage page = new SettingsPage(this, R.string.setup_backup);
        page.note(R.string.setup_backup_help);
        page.action(R.string.setup_export, true, () -> pickSetupFile(true));
        page.action(R.string.setup_restore, true, () -> pickSetupFile(false));
        showSettingsPage(page);
    }

    private void pickSetupFile(boolean export) {
        Intent choose = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/json" : "*/*");
        if (export) choose.putExtra(Intent.EXTRA_TITLE, "NS2Andriod-settings.json");
        try { startActivityForResult(choose, export ? EXPORT_SETUP : IMPORT_SETUP); }
        catch (android.content.ActivityNotFoundException error) { feedback(R.string.setup_failed); }
    }

    private void writeSetupBackup(Uri output) {
        List<RuntimeStore.Game> games = store.visibleGames();
        runLibraryTask(() -> {
            try {
                byte[] backup = new SetupBackup(this, store).exportSetup(games);
                try (java.io.OutputStream stream = getContentResolver().openOutputStream(output, "wt")) {
                    if (stream == null) throw new IOException("Backup destination unavailable");
                    stream.write(backup);
                }
            } catch (JSONException error) { throw new IOException(error); }
            return R.string.setup_exported;
        }, () -> {}, R.string.setup_failed);
    }

    private void readSetupBackup(Uri source) {
        JSONObject[] backup = {null};
        runLibraryTask(() -> {
            try (InputStream stream = getContentResolver().openInputStream(source)) {
                if (stream == null) throw new IOException("Backup unavailable");
                backup[0] = SetupBackup.read(stream);
            } catch (JSONException error) { throw new IOException(error); }
            return 0;
        }, () -> { if (backup[0] != null) previewSetupBackup(backup[0]); }, R.string.setup_failed);
    }

    private void previewSetupBackup(JSONObject backup) {
        SettingsPage page = new SettingsPage(this, R.string.setup_preview);
        JSONObject titleOptions = backup.optJSONObject("games");
        page.note(getString(R.string.setup_summary, backup.optJSONObject("launcher").length(), backup.optJSONObject("catalog").length(),
            backup.optJSONObject("controllers").length(), titleOptions.length()));
        for (java.util.Iterator<String> titles = titleOptions.keys(); titles.hasNext();) {
            String title = titles.next();
            RuntimeStore.Game game = store.find(title);
            page.note(game == null ? getString(R.string.setup_not_installed, title) : game.name);
        }
        page.footer(R.string.setup_confirm, () -> confirm(getText(R.string.setup_restore), getText(R.string.setup_confirm_help),
            R.string.setup_confirm, () -> restoreSetupBackup(backup)));
        showSettingsPage(page);
    }

    private void restoreSetupBackup(JSONObject backup) {
        int[] skipped = {-1};
        List<RuntimeStore.Game> available = store.visibleGames();
        runLibraryTask(() -> {
            try { skipped[0] = new SetupBackup(this, store).restore(backup, available); }
            catch (JSONException error) { throw new IOException(error); }
            return 0;
        }, () -> {
            if (skipped[0] < 0) return;
            dismissSettingsPages();
            String result = skipped[0] == 0 ? getString(R.string.setup_restored) : getString(R.string.setup_skipped, skipped[0]);
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
            recreate();
        }, R.string.setup_failed);
    }

    Bundle readPortableGameSettings(RuntimeStore.Game game) throws IOException {
        Bundle result = new Bundle();
        if (!store.ready(game)) return result;
        Bundle installed = game.port == null ? null : ports.options(game.port);
        List<String> rows = installed == null ? preferences.options(game) : installed.getStringArrayList("options");
        if (rows == null) return result;
        result = graphicsSnapshot(game, installed);
        for (String key : new String[]{"docked", "overlay", "fps", "rumble"}) {
            String fallback = key.equals("docked") ? "" : key.equals("fps") ? "0" : "1";
            String value = LibraryPreferences.option(rows, key, fallback);
            if (value.matches(key.equals("docked") ? "[01]?" : "[01]")) result.putString(key, value);
        }
        if (installed == null ? game.module == null : installed.getInt("options_version") >= 2 && installed.getBoolean("graphics")) {
            result.putString("language", launchOption(game, installed, "language"));
        }
        return result;
    }

    boolean restorePortableGameSettings(RuntimeStore.Game game, Bundle saved) throws IOException {
        if (!store.ready(game)) return false;
        Bundle installed = game.port == null ? null : ports.options(game.port);
        Bundle current = readPortableGameSettings(game);
        Bundle apply = GraphicsProfiles.compatible(saved, current, installed);
        List<String> rows = installed == null ? preferences.options(game) : installed.getStringArrayList("options");
        if (rows == null || apply.isEmpty()) return false;
        launchWriter(game, rows, installed).save(apply);
        return apply.size() == saved.size();
    }

    private void updateLauncherStorage(TextView view) {
        view.setText(R.string.s2_global_storage_checking);
        File privateData = getDataDir();
        File externalData = getExternalFilesDir(null);
        worker.execute(() -> {
            String result;
            try {
                long bytes = launcherStorageBytes(privateData);
                if (externalData != null) bytes += launcherStorageBytes(externalData);
                File storage = externalData == null ? privateData : externalData;
                result = getString(R.string.s2_global_storage_total, Formatter.formatFileSize(this, bytes),
                    Formatter.formatFileSize(this, storage.getUsableSpace()));
            } catch (IOException | java.io.UncheckedIOException | SecurityException error) {
                result = getString(R.string.s2_global_storage_unavailable);
            }
            final String text = result;
            main.post(() -> { if (view.isAttachedToWindow()) view.setText(text); });
        });
    }

    private static long launcherStorageBytes(File root) throws IOException {
        try (java.util.stream.Stream<java.nio.file.Path> files = Files.walk(root.toPath())) {
            return files.filter(path -> Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                .mapToLong(path -> path.toFile().length()).sum();
        }
    }

    private void addLauncherAbout(SettingsPage page) {
        String version = "";
        try {
            version = getString(R.string.version_short, getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        page.intro(getString(R.string.app_name), version, null);
        for (RuntimeStore.Game game : libraryOrder()) page.note(game.name + " · " + game.title);
        page.note(R.string.console_about_text);
        if (PcPairing.isPreview(this)) page.action(R.string.first_run_title, true, this::showGettingStarted);
        page.action(R.string.s2_global_guide, true, this::showLauncherGuide);
        page.action(R.string.s2_global_folders, true, this::showLauncherFolders);
        page.action(R.string.activity_log, true, history::show);
        RuntimeStore.Game recent = libraryOrder().stream()
            .max(java.util.Comparator.comparingLong(this::lastPlayed)).orElse(null);
        if (recent != null) {
            page.action(R.string.s2_global_latest_log, true, () -> openDiagnostics(recent));
        }
        page.action(R.string.s2_global_license, true, this::showLauncherLicense);
    }

    private void showLauncherGuide() {
        launcherEffects.play(LauncherEffects.Cue.OPEN);
        LauncherGuide.show(this);
    }

    void showGettingStarted() {
        shellOptions().edit().putBoolean(FIRST_RUN_SEEN, true).apply();
        GettingStarted.show(this, this::showDeviceGraphics, this::showPcPortPage, this::showImportPage,
            this::showSwitch2Page, () -> pickGame(PICK_PREPARED_GAME), this::showLauncherGuide);
    }

    private void showLauncherFolders() {
        SettingsPage page = new SettingsPage(this, R.string.s2_global_folders);
        String folder = shellOptions().getString("game_folder", "");
        page.section(R.string.choose_game_folder);
        page.note(folder.isEmpty() ? getString(R.string.s2_global_folder_unset) : folder);
        page.action(R.string.choose_game_folder, true, this::chooseGameFolder);
        if (inbox != null) {
            page.section(R.string.s2_global_folder_transfer);
            page.note(inbox.getAbsolutePath());
        }
        page.section(R.string.cloud_saves);
        Uri cloud = cloudFolder();
        page.note(cloud == null ? getString(R.string.s2_global_folder_unset) : cloud.toString());
        showSettingsPage(page);
    }

    private void showLauncherLicense() {
        SettingsPage page = new SettingsPage(this, R.string.s2_global_license);
        try (InputStream stream = getAssets().open("Swap2-Native-LICENSE.txt")) {
            TextView text = page.note(RuntimeStore.utf8(RuntimeStore.read(stream, 8192)));
            text.setTextIsSelectable(true);
        } catch (IOException error) {
            page.note(R.string.console_about_text);
        }
        showSettingsPage(page);
    }

    private void fetchCheats(RuntimeStore.Game game, CheatLibrary library) {
        importing = true;
        feedback(R.string.cheats_fetching);
        render();
        worker.execute(() -> {
            String response = null;
            try { response = library.fetch(); }
            catch (IOException error) { android.util.Log.w("NX2A", "Cheat catalogue is unavailable", error); }
            String text = response;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                render();
                if (text == null || text.isEmpty()) {
                    feedback(text == null ? R.string.cheats_error : R.string.cheats_none_online);
                    return;
                }
                try {
                    StringBuilder preview = new StringBuilder();
                    for (CheatLibrary.Entry entry : library.analyze(text)) {
                        if (preview.length() > 2200) { preview.append('…'); break; }
                        preview.append(entry.playable() ? entry.title : getString(R.string.cheats_unsupported, entry.title)).append('\n');
                    }
                    SettingsPage page = new SettingsPage(this, R.string.cheats_preview);
                    page.intro(game.name, getString(R.string.cheat_build, library.build()), artwork(game));
                    page.note(preview.toString().trim());
                    if (!library.current().isEmpty()) page.destructive(R.string.cheats_replace,
                        () -> confirmCheatReplace(game, () -> saveOnlineCheats(page, game, library, text, false)));
                    page.footer(R.string.cheats_merge, () -> saveOnlineCheats(page, game, library, text, true));
                    showSettingsPage(page);
                } catch (IOException error) { feedback(R.string.cheats_error); }
            });
        });
    }

    private void saveOnlineCheats(SettingsPage page, RuntimeStore.Game game, CheatLibrary library, String text, boolean merge) {
        try {
            if (merge) library.merge(text);
            else library.replace(text);
            page.dismiss();
            showCheats(game);
        } catch (IOException error) { feedback(R.string.cheats_error); }
    }

    private void restoreBackup(RuntimeStore.Game game, Runnable restored) {
        File[] backups = saves.backups(game);
        if (backups.length == 0) return;
        SettingsPage page = new SettingsPage(this, R.string.restore_backup);
        page.intro(game.name, null, artwork(game));
        page.section(R.string.backup_dates);
        for (File backup : backups) {
            String date = android.text.format.DateUtils.formatDateTime(this, backup.lastModified(),
                android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME);
            page.action(date, true, () -> confirm(getText(R.string.restore_backup),
                getString(R.string.restore_backup_help, date), R.string.restore_backup, () -> {
                    page.dismiss();
                    restoringBackup(game, backup, restored);
                }));
        }
        showSettingsPage(page);
    }

    private void restoringBackup(RuntimeStore.Game game, File backup, Runnable restored) {
        if (importing || session != null || gameProcessAlive()) return;
        importing = true;
        render();
        worker.execute(() -> {
            int result;
            try { saves.restoreBackup(game, backup); result = R.string.save_imported; }
            catch (IOException error) { result = R.string.save_failed; }
            int message = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                if (message == R.string.save_imported) restored.run();
                feedback(message);
                render();
            });
        });
    }

    private void synchronizeSave(RuntimeStore.Game game, CloudSaves.Choice choice, CloudSaves.Result seen, Runnable after) {
        Uri location = cloudFolder();
        if (location == null || session != null || importing) return;
        importing = true;
        feedback(R.string.cloud_syncing);
        render();
        worker.execute(() -> {
            CloudSaves.Result result;
            try { result = CloudSaves.sync(this, store, game, location, choice, seen); }
            catch (IOException error) {
                android.util.Log.w("NX2A", "Cloud save sync did not complete", error);
                result = null;
            }
            CloudSaves.Result latest = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                render();
                if (latest == null) {
                    feedback(R.string.cloud_error);
                    if (after != null) after.run();
                } else if (!latest.conflict) {
                    feedback(R.string.cloud_synced);
                    if (after != null) after.run();
                } else {
                    SettingsPage page = new SettingsPage(this, R.string.cloud_conflict);
                    page.intro(game.name, null, artwork(game));
                    page.note(getString(R.string.cloud_conflict_dates, cloudDate(latest.phoneDate), cloudDate(latest.cloudDate)));
                    page.action(R.string.cloud_use_phone, true, () -> {
                        page.dismiss();
                        synchronizeSave(game, CloudSaves.Choice.PHONE, latest, after);
                    });
                    if (!latest.cloud.isEmpty()) page.action(R.string.cloud_use_remote, true, () -> {
                        page.dismiss();
                        synchronizeSave(game, CloudSaves.Choice.CLOUD, latest, after);
                    });
                    showSettingsPage(page);
                }
            });
        });
    }

    private String cloudDate(long date) {
        return date <= 0 ? getString(R.string.cloud_no_copy) : android.text.format.DateUtils.formatDateTime(this, date * 1000,
            android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME);
    }

    void feedback(int message) {
        screen.message(message);
        if (settingsPages.stream().anyMatch(SettingsPage::isShowing))
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    LauncherColors launcherColors() { return launcherColors; }

    void playSettingsFocusSound() { launcherEffects.play(LauncherEffects.Cue.FOCUS); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        event = LauncherEffects.labelGamepad(this, event);
        if (screen == null) return super.dispatchKeyEvent(event);
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !screen.consoleLandscape()) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A) {
                return super.dispatchKeyEvent(LauncherEffects.withKeyCode(event, KeyEvent.KEYCODE_DPAD_CENTER));
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
                return true;
            }
        }
        if (store != null && !importing && event.isFromSource(InputDevice.SOURCE_GAMEPAD)
                && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (screen.consoleLandscape()) {
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_BUTTON_A:
                        if (!screen.playFocusedCover()) {
                            android.view.View focus = getCurrentFocus();
                            if (focus != null && focus.isEnabled()) focus.performClick();
                        }
                        return true;
                    case KeyEvent.KEYCODE_BUTTON_B:
                        onBackPressed();
                        return true;
                    case KeyEvent.KEYCODE_BUTTON_X:
                        browseLibrary();
                        return true;
                    case KeyEvent.KEYCODE_BUTTON_Y:
                        settings();
                        return true;
                    case KeyEvent.KEYCODE_BUTTON_L1:
                    case KeyEvent.KEYCODE_BUTTON_R1:
                        screen.moveDockFocus(event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1);
                        return true;
                    default:
                        return super.dispatchKeyEvent(event);
                }
            }
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_BUTTON_X:
                    settings();
                    return true;
                case KeyEvent.KEYCODE_BUTTON_Y:
                    showControllers();
                    return true;
                case KeyEvent.KEYCODE_BUTTON_L1:
                case KeyEvent.KEYCODE_BUTTON_R1:
                    List<RuntimeStore.Game> games = catalog.ordered();
                    int index = games.indexOf(selected);
                    int step = event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1;
                    if (index >= 0 && games.size() > 1) selectGame(games.get(Math.floorMod(index + step, games.size())));
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean gameProcessAlive() {
        ActivityManager manager = getSystemService(ActivityManager.class);
        java.util.List<ActivityManager.RunningAppProcessInfo> processes = manager == null ? null : manager.getRunningAppProcesses();
        if (processes == null) return false;
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if ((getPackageName() + ":game").equals(process.processName)) return true;
        }
        return false;
    }

    private void play(RuntimeStore.Game game) {
        play(game, false);
    }

    private void play(RuntimeStore.Game game, boolean compatibility) {
        if (session != null || importing) return;
        int blocked = store.playbackBlock(game);
        if (blocked != 0) {
            feedback(blocked);
            return;
        }
        if (gameProcessAlive()) {
            feedback(R.string.busy);
            return;
        }
        screen.message(0);
        if (timelineSupported(game) && automaticBackup(game)) {
            screen.message(R.string.launch_backup);
            runLibraryTask(() -> {
                snapshot(game, true);
                return 0;
            }, () -> playReady(game, compatibility), R.string.launch_backup_failed);
        } else playReady(game, compatibility);
    }

    private void playReady(RuntimeStore.Game game, boolean compatibility) {
        if (session != null || importing) return;
        if (game.port != null) {
            prepareInstalledPort(game, compatibility);
            return;
        }
        if (cloudFolder() != null) {
            synchronizeSave(game, CloudSaves.Choice.ASK, null, () -> startGame(game, compatibility));
        } else startGame(game, compatibility);
    }

    private void prepareInstalledPort(RuntimeStore.Game game, boolean compatibility) {
        String driver = game.port.customDriver ? driverPreference(game) : "";
        if (driver.isEmpty() && !game.port.graphics) {
            startInstalledPort(game, compatibility);
            return;
        }
        importing = true;
        if (screen.message() != R.string.launch_backup_failed) screen.message(R.string.launch_preparing);
        render();
        worker.execute(() -> {
            int compatibilityError = compatibility ? checkCompatibilityPort(game) : 0;
            boolean configured = compatibilityError == 0 && (driver.isEmpty() || configurePortDriver(game, driver));
            boolean controllerReady = !configured || !game.port.graphics || configurePortController(game);
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                importing = false;
                render();
                if (compatibilityError != 0) { feedback(compatibilityError); return; }
                if (!configured) {
                    feedback(R.string.s2_driver_apply_failed);
                    return;
                }
                if (!controllerReady) feedback(R.string.options_error);
                startInstalledPort(game, compatibility);
            });
        });
    }

    private int checkCompatibilityPort(RuntimeStore.Game game) {
        try { return ports.call(game.port, "shell.compatibility.v1", null).getBoolean("running") ? R.string.compatibility_close : 0; }
        catch (IOException | RuntimeException error) { return R.string.installed_options_unavailable; }
    }

    private boolean configurePortDriver(RuntimeStore.Game game, String driver) {
        try {
            DriverPackages.Entry entry = driverPackages().get(driver);
            if (entry == null && !"system".equals(driver) && !"packaged".equals(driver)) return false;
            ports.selectDriver(game.port, driver, entry);
            return true;
        } catch (IOException | RuntimeException error) {
            android.util.Log.w("NX2A", "Could not configure the Vulkan driver", error);
            return false;
        }
    }

    private boolean configurePortController(RuntimeStore.Game game) {
        try {
            Bundle controller = new Bundle();
            controller.putString("mapping", PadMapping.environment(store, game));
            controller.putInt("deadzone", PadMapping.deadZone(store, game));
            controller.putBoolean("merge", PadMapping.merge(store));
            ports.call(game.port, "shell.controller.v1", controller);
            return true;
        } catch (IOException | RuntimeException error) {
            android.util.Log.w("NX2A", "Could not apply controller settings", error);
            return false;
        }
    }

    private void startInstalledPort(RuntimeStore.Game game, boolean compatibility) {
        if (session != null || importing) return;
        try {
            long launchTime = System.currentTimeMillis();
            startActivity(game.port.launch().putExtra(COMPATIBILITY_LAUNCH, compatibility));
            portAttemptTitle = game.title;
            portAttemptTime = launchTime;
            if (screen.message() == R.string.launch_preparing || screen.message() == R.string.launch_backup) screen.message(0);
            getPreferences(MODE_PRIVATE).edit().putLong("played_" + game.title, System.currentTimeMillis()).apply();
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            diagnostics.record(game, LaunchDiagnostics.ACTIVITY, -1, 0);
            feedback(R.string.failed);
            refreshGames(false);
        }
    }

    private void checkInstalledExit() {
        if (portAttemptTitle == null || store == null) return;
        RuntimeStore.Game game = store.installed.get(portAttemptTitle);
        long since = portAttemptTime;
        if (game == null || !game.port.graphics) return;
        portAttemptTitle = null;
        main.postDelayed(() -> worker.execute(() -> {
            if (!diagnostics.failedSince(game, ports, since)) return;
            main.post(() -> {
                if (!isDestroyed() && selected != null && game.title.equals(selected.title)
                        && portAttemptTitle == null && session == null && !importing) feedback(R.string.failed);
            });
        }), 650);
    }

    private boolean timelineSupported(RuntimeStore.Game game) { return game.port == null || game.port.graphics; }

    private boolean automaticBackup(RuntimeStore.Game game) {
        return shellOptions().getBoolean("autobackup_" + game.title, true);
    }

    private boolean snapshot(RuntimeStore.Game game, boolean automatic) throws IOException {
        if (game.port == null) return SaveTimeline.snapshot(store.state(game).toPath(), automatic);
        Bundle request = new Bundle();
        request.putBoolean("automatic", automatic);
        return ports.call(game.port, "shell.snapshot.v1", request).getBoolean("created");
    }

    private interface GameDataTask { int run() throws IOException; }

    private void runSaveTask(GameDataTask task, Runnable after) {
        runLibraryTask(task, after, R.string.save_failed);
    }

    private void runLibraryTask(GameDataTask task, Runnable after, int failureMessage) {
        if (importing || session != null || gameProcessAlive()) return;
        importing = true;
        render();
        worker.execute(() -> {
            int message;
            try { message = task.run(); }
            catch (IOException | RuntimeException error) {
                android.util.Log.w("NX2A", "Game data operation failed", error);
                message = failureMessage;
            }
            int result = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                render();
                if (result != 0) feedback(result);
                after.run();
            });
        });
    }

    private Bundle readRomfsMods(RuntimeStore.Game game) throws IOException {
        if (game.port != null) return ports.mods(game.port);
        Bundle result = new Bundle();
        RomfsMods.State mod = new RomfsMods(store.state(game)).info();
        if (mod != null) {
            result.putString("name", mod.name);
            result.putBoolean("enabled", mod.enabled);
            result.putLong("bytes", mod.bytes);
        }
        return result;
    }

    private void openRomfsMods(RuntimeStore.Game game) {
        java.util.concurrent.atomic.AtomicReference<Bundle> current = new java.util.concurrent.atomic.AtomicReference<>();
        runLibraryTask(() -> {
            current.set(readRomfsMods(game));
            return 0;
        }, () -> {
            showRomfsMods(game, current.get());
            if (!discovered) refreshGames(false);
        }, R.string.romfs_mod_error);
    }

    private void showRomfsMods(RuntimeStore.Game game, Bundle current) {
        SettingsPage page = new SettingsPage(this, R.string.romfs_mods);
        String name = current == null ? null : current.getString("name");
        String size = name == null ? null : Formatter.formatFileSize(this, current.getLong("bytes"));
        page.intro(game.name, name == null ? null : getString(R.string.romfs_mod_summary, name, size), artwork(game));
        page.note(current == null ? R.string.romfs_mod_unavailable
            : name == null ? R.string.romfs_mod_empty : R.string.romfs_mod_restart);
        if (name != null) {
            Switch active = page.toggle(R.string.romfs_mod_enabled, current.getBoolean("enabled"));
            active.setOnCheckedChangeListener((button, checked) -> {
                button.setEnabled(false);
                changeRomfsMod(page, game, () -> {
                    if (game.port != null) ports.setModEnabled(game.port, checked);
                    else new RomfsMods(store.state(game)).setEnabled(checked);
                    return R.string.romfs_mod_saved;
                });
            });
        }
        page.action(name == null ? R.string.romfs_mod_import : R.string.romfs_mod_replace, true, () ->
            pickRomfsMod(game, page));
        if (name != null || current == null) page.destructive(R.string.romfs_mod_remove, () ->
            confirm(getText(R.string.romfs_mod_remove), getText(R.string.romfs_mod_remove_question),
                R.string.romfs_mod_remove, () -> changeRomfsMod(page, game, () -> {
                    if (game.port != null) ports.deleteMod(game.port);
                    else new RomfsMods(store.state(game)).delete();
                    return R.string.romfs_mod_removed;
                })));
        page.footer(R.string.done, page::dismiss);
        showSettingsPage(page);
    }

    private void changeRomfsMod(SettingsPage page, RuntimeStore.Game game, GameDataTask task) {
        page.dismiss();
        runLibraryTask(task, () -> openRomfsMods(game), R.string.romfs_mod_error);
    }

    private void pickRomfsMod(RuntimeStore.Game game, SettingsPage page) {
        modTitle = game.title;
        modPackage = game.port == null ? null : game.port.component.getPackageName();
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), ROMFS_MOD_IMPORT);
            page.dismiss();
        } catch (android.content.ActivityNotFoundException error) {
            modTitle = null;
            modPackage = null;
            feedback(R.string.denied);
        }
    }

    private void importRomfsMod(String title, String targetPackage, Uri source) {
        RuntimeStore.Game local = store.games.get(title);
        RuntimeStore.Game installed = store.installed.get(title);
        java.util.concurrent.atomic.AtomicReference<RuntimeStore.Game> target = new java.util.concurrent.atomic.AtomicReference<>();
        runLibraryTask(() -> {
            RuntimeStore.Game game;
            if (targetPackage == null) {
                game = local;
                if (game == null || !store.ready(game) || store.hidden(game))
                    throw new IOException("Game data unavailable");
            } else {
                game = installed == null ? ports.discover().get(title) : installed;
                if (game == null || !game.port.romfsMods || !game.port.component.getPackageName().equals(targetPackage))
                    throw new IOException("Installed game unavailable");
            }
            target.set(game);
            String name = null;
            try (Cursor fields = getContentResolver().query(source, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (fields != null && fields.moveToFirst() && fields.getColumnCount() > 0) name = fields.getString(0);
            } catch (IllegalArgumentException | SecurityException ignored) {
                // The display name is optional for document providers.
            }
            if (game.port != null) {
                try (ParcelFileDescriptor archive = getContentResolver().openFileDescriptor(source, "r")) {
                    if (archive == null) throw new IOException("ZIP unavailable");
                    ports.importMod(game.port, archive, name);
                }
            } else {
                try (InputStream input = getContentResolver().openInputStream(source)) {
                    if (input == null) throw new IOException("ZIP unavailable");
                    new RomfsMods(store.state(game)).importZip(input, name);
                }
            }
            return R.string.romfs_mod_imported;
        }, () -> {
            if (target.get() != null) openRomfsMods(target.get());
            else if (!discovered) refreshGames(false);
        }, R.string.romfs_mod_import_error);
    }

    private void openTimeline(RuntimeStore.Game game) {
        java.util.concurrent.atomic.AtomicReference<List<Bundle>> result = new java.util.concurrent.atomic.AtomicReference<>();
        runSaveTask(() -> {
            if (game.port != null) {
                result.set(ports.call(game.port, "shell.timeline.v1", null).<Bundle>getParcelableArrayList("backups"));
            } else {
                List<Bundle> rows = new ArrayList<>();
                for (SaveTimeline.Entry entry : SaveTimeline.entries(store.state(game).toPath())) {
                    Bundle row = new Bundle();
                    row.putString("id", entry.id);
                    row.putLong("date", entry.date);
                    row.putLong("size", entry.size);
                    rows.add(row);
                }
                result.set(rows);
            }
            return 0;
        }, () -> {
            if (result.get() != null) showTimeline(game, result.get());
        });
    }

    private void showTimeline(RuntimeStore.Game game, List<Bundle> rows) {
        SettingsPage page = new SettingsPage(this, R.string.timeline);
        page.intro(game.name, null, artwork(game));
        page.toggle(R.string.timeline_auto, automaticBackup(game)).setOnCheckedChangeListener((button, checked) ->
            shellOptions().edit().putBoolean("autobackup_" + game.title, checked).apply());
        page.action(R.string.timeline_now, true, () -> runSaveTask(
            () -> snapshot(game, false) ? R.string.timeline_created : R.string.timeline_no_save, () -> {
                page.dismiss();
                openTimeline(game);
            }));
        if (rows.isEmpty()) page.note(R.string.timeline_empty);
        else page.section(R.string.backup_dates);
        for (Bundle row : rows) {
            String date = android.text.format.DateUtils.formatDateTime(this, row.getLong("date"),
                android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME);
            String label = getString(R.string.timeline_entry, date, Formatter.formatFileSize(this, row.getLong("size")));
            page.action(label, true, () -> confirm(getText(R.string.restore_backup),
                getString(R.string.restore_backup_help, label), R.string.restore_backup, () -> runSaveTask(() -> {
                    String id = row.getString("id", "");
                    if (game.port == null) SaveTimeline.restore(store.state(game).toPath(), id);
                    else {
                        Bundle request = new Bundle();
                        request.putString("backup", id);
                        ports.call(game.port, "shell.restore.v1", request);
                    }
                    return R.string.save_imported;
                }, () -> {
                    page.dismiss();
                    openTimeline(game);
                })));
        }
        showSettingsPage(page);
    }

    private void startGame(RuntimeStore.Game game, boolean compatibility) {
        if (importing || session != null) return;
        if (!store.ready(game)) {
            diagnostics.record(game, LaunchDiagnostics.DATA, -1, 0);
            feedback(R.string.failed);
            return;
        }
        if (gameProcessAlive()) {
            screen.message(R.string.busy);
            return;
        }
        session = UUID.randomUUID().toString().replace("-", "");
        sessionTitle = game.title;
        started = System.currentTimeMillis();
        Intent open = new Intent().setClassName(this, GameActivity.class.getPackage().getName() + "." + game.activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        open.putExtra(GameActivity.TITLE, game.title).putExtra(GameActivity.SESSION, session)
            .putExtra(COMPATIBILITY_LAUNCH, compatibility);
        SharedPreferences defaults = shellOptions();
        open.putExtra(GameActivity.DEFAULT_FPS, defaults.getBoolean(GameActivity.DEFAULT_FPS, false))
            .putExtra(GameActivity.MIX_AUDIO, defaults.getBoolean(GameActivity.MIX_AUDIO, false))
            .putExtra(GameActivity.TOUCH_SIZE, defaults.getInt(GameActivity.TOUCH_SIZE, 1))
            .putExtra(GameActivity.TOUCH_STICK, defaults.getInt(GameActivity.TOUCH_STICK, 0));
        if (game.vulkan && game.module == null && localCustomDrivers()) {
            String driver = driverPreference(game);
            DriverPackages.Entry entry = driverPackages().get(driver);
            if (entry != null) open.putExtra(GameActivity.VULKAN_DRIVER, entry.library.getAbsolutePath());
            else if ("system".equals(driver)) open.putExtra(GameActivity.VULKAN_DRIVER, "");
        }
        screen.message(R.string.opening);
        render();
        try {
            startActivity(open);
            getPreferences(MODE_PRIVATE).edit().putLong("played_" + game.title, started).apply();
            main.postDelayed(checkGame, 1500);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            diagnostics.record(game, LaunchDiagnostics.ACTIVITY, -1, 0);
            session = null;
            sessionTitle = null;
            screen.message(R.string.failed);
            render();
        }
    }

    private void gameReturned() {
        if (checkingExit) return;
        checkingExit = true;
        finishSession(8);
    }

    private void finishSession(int attempts) {
        int message = R.string.failed;
        int phase = LaunchDiagnostics.ACTIVITY, reason = -1, status = 0;
        boolean exitKnown = false;
        long played = 0, ended = System.currentTimeMillis();
        File receipt = store.session(session);
        try {
            String[] state = RuntimeStore.utf8(Files.readAllBytes(receipt.toPath())).split("\n");
            if ("error".equals(state[0])) {
                phase = LaunchDiagnostics.HOST;
                exitKnown = true;
            } else if (state.length >= 2) {
                phase = "running".equals(state[0]) ? LaunchDiagnostics.GAME : LaunchDiagnostics.HOST;
                int pid = Integer.parseInt(state[1]);
                ActivityManager manager = getSystemService(ActivityManager.class);
                for (ApplicationExitInfo entry : manager.getHistoricalProcessExitReasons(getPackageName(), pid, 1)) {
                    if (entry.getTimestamp() >= started) {
                        reason = entry.getReason();
                        status = entry.getStatus();
                        ended = entry.getTimestamp();
                        exitKnown = true;
                        if (entry.getReason() == ApplicationExitInfo.REASON_EXIT_SELF && entry.getStatus() == 0) {
                            message = R.string.stopped;
                        }
                    }
                }
            }
            if (state.length >= 4) {
                played = Long.parseLong(state[3]);
                if ("running".equals(state[0])) played += Math.max(0, ended - Long.parseLong(state[2]));
            }
        } catch (IOException | RuntimeException ignored) {
            // A game may die before the first receipt is published.
        }
        if (attempts > 0 && (!exitKnown || gameProcessAlive())) {
            main.postDelayed(() -> {
                if (!isDestroyed() && session != null) finishSession(attempts - 1);
            }, 150);
            return;
        }
        try {
            Files.deleteIfExists(receipt.toPath());
        } catch (IOException ignored) {
            // This token is never used again.
        }
        RuntimeStore.Game returned = store.games.get(sessionTitle);
        if (message == R.string.failed) diagnostics.record(returned, phase, reason, status);
        if (sessionTitle != null && played >= 1000) history.record(sessionTitle, started, played);
        session = null;
        sessionTitle = null;
        checkingExit = false;
        screen.message(message);
        render();
        if (returned != null && cloudFolder() != null) {
            synchronizeSave(returned, CloudSaves.Choice.ASK, null, () -> refreshGames(false));
        } else refreshGames(false);
    }

    private void showSelectedGameOptions() {
        Switch2Library.Entry entry = selectedSwitch2Game();
        if (entry != null) {
            if (session == null && !importing) showSwitch2GameOptions(entry);
            return;
        }
        RuntimeStore.Game game = selected;
        if (game == null || session != null || importing) return;
        SettingsPage page = new SettingsPage(this, R.string.console_options);
        page.intro(game.name, getString(R.string.version_short, game.version), artwork(game));
        page.action(R.string.settings, true, this::settings);
        if (fpsMonitorAvailable(game)) page.action(R.string.fps_monitor, true, () -> showFpsMonitor(game));
        catalog.progressAction(page, game);
        page.action(R.string.catalog_game_collections, true, () -> catalog.showGameCollections(game));
        page.action(R.string.s2_options_folders, true, () -> showGameFolders(game));
        page.action(R.string.s2_options_share_log, true, () -> shareGameLog(game));
        ShortcutManager shortcuts = getSystemService(ShortcutManager.class);
        if (store.ready(game) && shortcuts != null && shortcuts.isRequestPinShortcutSupported()) {
            page.action(R.string.pin_shortcut, true, () -> pinShortcut(game));
        }

        if (timelineSupported(game)) {
            page.section(R.string.settings_saves);
            page.action(R.string.s2_options_backup_save, true, () -> runSaveTask(
                () -> snapshot(game, false) ? R.string.timeline_created : R.string.timeline_no_save, () -> {}));
            page.action(R.string.restore_backup, true, () -> openTimeline(game));
            if (game.port == null) {
                page.action(R.string.import_save, true, () -> { page.dismiss(); pickSave(game, true); });
                page.action(R.string.export_save, saves.exists(game), () -> { page.dismiss(); pickSave(game, false); });
            }
        }

        page.section(R.string.s2_options_advanced);
        if (game.port == null && !store.ready(game)) {
            page.action(R.string.import_game, true, () -> { page.dismiss(); pickGame(PICK); });
        }
        if (game.port == null ? store.ready(game) : game.port.romfsMods) {
            page.action(R.string.romfs_mods, true, () -> openRomfsMods(game));
        }
        page.action(R.string.diagnostics, true, () -> openDiagnostics(game));
        page.section(R.string.s2_options_game_details);
        page.note(getString(R.string.s2_options_title_id, game.title)).setTextIsSelectable(true);
        page.destructive(R.string.s2_options_remove, () -> confirm(getString(R.string.s2_options_remove_title, game.name),
            getText(R.string.s2_options_remove_message), R.string.s2_options_remove, () -> {
                catalog.setListed(game, false);
                page.dismiss();
                if (selected != null && selected.title.equals(game.title)) selectGame(firstVisibleGame());
                else render();
                feedback(R.string.s2_options_removed);
            }));
        showSettingsPage(page);
    }

    private void showGameFolders(RuntimeStore.Game game) {
        SettingsPage page = new SettingsPage(this, R.string.s2_options_folders);
        page.intro(game.name, getString(R.string.version_short, game.version), artwork(game));
        page.section(R.string.s2_options_game_folder);
        File data = game.port == null ? store.data(game) : null;
        if (data != null) {
            File romfs = new File(data, "RomFS");
            page.note((romfs.isDirectory() ? romfs : data).getPath()).setTextIsSelectable(true);
        } else {
            page.note(getString(R.string.s2_options_port_folder, game.port.component.getPackageName()))
                .setTextIsSelectable(true);
        }
        page.section(R.string.s2_options_data_folder);
        if (data != null) {
            page.note(data.getPath()).setTextIsSelectable(true);
            if (!store.ready(game)) {
                page.action(R.string.import_game, true, () -> { page.dismiss(); pickGame(PICK); });
            }
            page.section(R.string.s2_options_save_folder);
            page.note(store.state(game).getPath()).setTextIsSelectable(true);
        } else {
            page.note(R.string.s2_options_port_pack);
            page.section(R.string.s2_options_save_folder);
            page.note(R.string.s2_options_port_saves);
        }
        showSettingsPage(page);
    }

    private void shareGameLog(RuntimeStore.Game game) {
        worker.execute(() -> {
            String log = diagnostics.runtime(game, store, ports);
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (log.isEmpty()) {
                    feedback(R.string.s2_options_no_log);
                    return;
                }
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, game.name)
                    .putExtra(Intent.EXTRA_TEXT, log);
                try { startActivity(Intent.createChooser(send, getText(R.string.s2_options_share_log))); }
                catch (android.content.ActivityNotFoundException unavailable) { feedback(R.string.diagnostics_failed); }
            });
        });
    }

    private void openDiagnostics(RuntimeStore.Game game) {
        String runtime = diagnostics.runtime(game, store, ports);
        SettingsPage page = new SettingsPage(this, R.string.diagnostics);
        page.intro(game.name, getString(R.string.version_short, game.version), artwork(game));
        page.note(diagnostics.details(game));
        if (store.ready(game) && store.canRun(game)) {
            page.action(R.string.retry_launch, true, () -> { dismissSettingsPages(); play(game); });
            if (game.port != null ? game.port.compatibilityLaunch : game.module == null && game.vulkan) {
                page.action(R.string.retry_compatibility, true, () -> { dismissSettingsPages(); play(game, true); });
                page.note(R.string.retry_compatibility_help);
            }
        }
        if (!runtime.isEmpty()) {
            page.section(R.string.diagnostics_runtime);
            page.note(runtime);
        }
        page.action(R.string.diagnostics_share, true, () -> {
            try {
                diagnosticTitle = game.title;
                diagnosticPackage = game.port == null ? null : game.port.component.getPackageName();
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE, "NS2Andriod-" + game.title + ".txt"), DIAGNOSTIC_EXPORT);
            } catch (android.content.ActivityNotFoundException error) {
                diagnosticTitle = null;
                diagnosticPackage = null;
                feedback(R.string.diagnostics_failed);
            }
        });
        showSettingsPage(page);
    }

    void openSelectedDiagnostics() {
        if (selected != null && !importing && session == null) openDiagnostics(selected);
    }

    List<RuntimeStore.Game> libraryOrder() { return catalog.ordered(); }

    Switch2Library switch2Library() { return switch2Library; }

    List<Switch2Library.Entry> switch2Games() {
        return switch2Library == null ? List.of() : switch2Library.entries();
    }

    private Switch2Library.Entry findSwitch2(String key) {
        if (key == null || key.isEmpty()) return null;
        for (Switch2Library.Entry entry : switch2Games()) {
            if (entry.key.equals(key)) return entry;
        }
        return null;
    }

    Switch2Library.Entry selectedSwitch2Game() {
        if (selectedSwitch2 != null || selected != null) return selectedSwitch2;
        List<Switch2Library.Entry> entries = switch2Games();
        return entries.isEmpty() ? null : entries.get(0);
    }

    void selectSwitch2Game(Switch2Library.Entry entry) {
        if (importing || session != null || entry == null) return;
        selectedSwitch2 = entry;
        getPreferences(MODE_PRIVATE).edit().putString("selected_switch2", entry.key).apply();
        screen.message(0);
        render();
    }

    private File switch2Cover(Switch2Library.Entry entry) {
        return new File(new File(getFilesDir(), "switch2-covers"), entry.key + ".webp");
    }

    Bitmap artwork(Switch2Library.Entry entry) {
        if (!artwork.containsKey(entry.key)) {
            File cover = switch2Cover(entry);
            artwork.put(entry.key, cover.isFile() ? android.graphics.BitmapFactory.decodeFile(cover.getPath()) : null);
        }
        return artwork.get(entry.key);
    }

    void showSwitch2GameOptions(Switch2Library.Entry entry) {
        SettingsPage page = new SettingsPage(this, R.string.console_options);
        String details = getString(R.string.catalog_platform_switch2);
        if (!entry.packageVersion.isEmpty()) details += " · " + getString(R.string.catalog_package_version, entry.packageVersion);
        page.intro(entry.displayName, details, artwork(entry));
        page.action(R.string.catalog_game_collections, true, () -> catalog.showGameCollections(entry, this::render));
        page.action(R.string.switch2_choose_cover, true, () -> chooseSwitch2Cover(entry));
        showSettingsPage(page);
    }

    private void chooseSwitch2Cover(Switch2Library.Entry entry) {
        switch2CoverKey = entry.key;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        pick.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(LOCAL_DOCUMENTS, "primary:Switch2/covers"));
        for (String picker : List.of("com.google.android.documentsui", "com.android.documentsui")) {
            try {
                startActivityForResult(pick.setPackage(picker), PICK_SWITCH2_COVER);
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                // The Documents app can have a different package on this device.
            }
        }
        try {
            startActivityForResult(pick.setPackage(null), PICK_SWITCH2_COVER);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            switch2CoverKey = null;
            feedback(R.string.cover_error);
        }
    }

    private void changeSwitch2Cover(Switch2Library.Entry entry, Uri uri) {
        importing = true;
        render();
        worker.execute(() -> {
            int message = R.string.cover_error;
            try {
                LibraryPreferences.writeCover(switch2Cover(entry), preferences.coverPhoto(uri));
                message = R.string.cover_saved;
            } catch (IOException | SecurityException error) {
                android.util.Log.w("NX2A", "Could not load Switch 2 cover", error);
            }
            final int result = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                importing = false;
                artwork.remove(entry.key);
                if (result == R.string.cover_saved) dismissSettingsPages();
                render();
                feedback(result);
            });
        });
    }

    private void finishSwitch2Selection(Uri document, String name, boolean launch) {
        Intent open = launch ? Switch2Launcher.open(document, name) : null;
        if (launch ? open == null : !Switch2Launcher.isLocalNup(document, name)) {
            feedback(R.string.switch2_invalid);
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(document, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            switch2Library.remember(document, name);
        } catch (SecurityException error) {
            android.util.Log.w("NX2A", "Switch 2 permission was not retained", error);
            if (!launch) {
                feedback(R.string.switch2_register_denied);
                return;
            }
        }
        render();
        if (launch) openPorter(open);
        else {
            if (switch2Page != null) switch2Page.dismiss();
            showSwitch2Page();
            feedback(R.string.switch2_registered);
        }
    }

    void openSwitch2Entry(Switch2Library.Entry entry) {
        if (!Switch2Launcher.available(getPackageManager())) { feedback(R.string.switch2_no_direct); return; }
        Intent open = Switch2Launcher.open(entry.uri, entry.name + ".nup");
        if (open == null || !switch2Library.accessible(entry)) { pickGame(PICK_SWITCH2); return; }
        openPorter(open);
    }

    void browseLibrary() {
        if (catalog != null && !importing && session == null) catalog.show();
    }

    void browseSwitch2Games() {
        if (catalog != null && !importing && session == null) catalog.showSwitch2();
    }

    int switch2GameCount() { return catalog == null ? 0 : catalog.switch2Count(); }

    void render() {
        screen.show(store, selected, importing || session != null, refreshing);
    }

    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
