package org.nx2a.shell;

import android.app.NativeActivity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.view.SurfaceHolder;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.nx2a.common.RomfsMods;

/** The generated activities bind one packaged host to one title's private paths. */
public class GameActivity extends NativeActivity {
    static final String TITLE = "title_id";
    static final String SESSION = "session";
    static final String MIX_AUDIO = "mix_audio";
    static final String DEFAULT_FPS = "default_fps";
    static final String TOUCH_SIZE = "touch_size";
    static final String TOUCH_STICK = "touch_stick";
    static final String VULKAN_DRIVER = "vulkan_driver";
    private static boolean used;
    private File state, data, receipt;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private boolean resumed, surface, audioRequested, nativeLoaded;
    private boolean mixAudio;
    private long activeSince, playedMillis;
    private boolean haveNativeFocus = true;
    private String gameName;
    private GameQuickPanel quickPanel;
    private CheatLibrary cheatLibrary;
    private GameQuickPanel cheatDialog;
    private static final int PICK_CHEATS = 0x4e10;
    private native void setHostAudioFocus(boolean held);
    private native void reloadHostCheats();
    private native void setHostQuickAction(int action);
    native long[] scanHostCheats(int region, int width, long value, boolean filter);

    @Override protected void onCreate(Bundle saved) {
        try {
            RuntimeStore store = new RuntimeStore(this, super.getFilesDir());
            String token = getIntent().getStringExtra(SESSION);
            if (token == null || !token.matches("[0-9a-f]{32}")) throw new IOException("Invalid session");
            receipt = store.session(token);
            RuntimeStore.Game game = store.games.get(getIntent().getStringExtra(TITLE));
            if (used || game == null || !getClass().getSimpleName().equals(game.activity)
                    || !store.ready(game) || !store.canRun(game)) throw new IOException("Cannot start registered host");
            used = true;
            gameName = game.name;
            data = store.data(game);
            state = store.state(game);
            RuntimeStore.mkdir(state);
            File template = new File(data, "settings.txt");
            File settings = new File(state, "settings.txt");
            if (template.isFile() && !settings.exists()) Files.copy(template.toPath(), settings.toPath());
            boolean allowPortrait = settings.isFile() && settings.length() <= 128 * 1024
                && Files.readAllLines(settings.toPath()).contains("touch_portrait=1");
            if (allowPortrait) Os.setenv("NX2A_SHELL_PORTRAIT", "1", true);
            report("creating");
            Os.setenv("NX2A_SHELL_SESSION", token, true);
            Os.setenv("NX2A_SHELL_TITLE", game.title, true);
            String driver = getIntent().getStringExtra(VULKAN_DRIVER);
            if (driver != null) {
                Os.setenv("NX2A_SHELL_VULKAN_DRIVER", driver, true);
                Os.setenv("NX2A_SHELL_NATIVE_DIR", getApplicationInfo().nativeLibraryDir, true);
            }
            if (game.module != null) {
                Os.setenv("NX2A_HOT_HOST", HotModules.library(game).getAbsolutePath(), true);
                Os.setenv("NX2A_HOT_ASSETS", game.module.getAbsolutePath(), true);
            }
            String mapping = PadMapping.environment(store, game);
            if (!mapping.isEmpty()) Os.setenv("NX2A_PAD_MAP", mapping, true);
            Os.setenv("NX2A_PAD_DEADZONE", Integer.toString(PadMapping.deadZone(store, game)), true);
            if (PadMapping.merge(store)) Os.setenv("NX2A_PAD_MERGE", "1", true);
            if (getIntent().getBooleanExtra(DEFAULT_FPS, false)) Os.setenv("NX2A_FPS_DEFAULT", "1", true);
            Os.setenv("NX2A_TOUCH_SIZE", Integer.toString(getIntent().getIntExtra(TOUCH_SIZE, 1)), true);
            Os.setenv("NX2A_TOUCH_STICK", Integer.toString(getIntent().getIntExtra(TOUCH_STICK, 0)), true);
            cheatLibrary = new CheatLibrary(store, game);
            File cheats = cheatLibrary.forLaunch();
            if (!cheatLibrary.build().isEmpty()) Os.setenv("NX2A_ACTIVE_CHEATS", cheats.getAbsolutePath(), true);
            bindAsset("DM_SHARED_FONT_EXT", "nintendo_ext.ttf");
            bindAsset("DM_SHARED_FONT", "standard.ttf");
            bindAsset("DM_AOC_DIR", "aoc");
            bindAsset("DM_SYSDATA", "sysdata");
            bindAsset("DM_FPS_LOCKS", "fpslock.tsv");
            try {
                File overlay = new RomfsMods(state).overlay();
                if (overlay != null) Os.setenv("DM_ROMFS_OVERLAY", overlay.getAbsolutePath(), true);
            } catch (IOException | android.system.ErrnoException unavailable) {
                android.util.Log.w("NX2A", "RomFS mod unavailable", unavailable);
            }
            super.onCreate(null);
            if (allowPortrait) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
            nativeLoaded = true;
            android.util.Log.i("NX2A", "Started native title " + game.title + " in " + android.app.Application.getProcessName()
                + ", committedSave=" + new SaveArchives(store).exists(game) + ", reusedGameData=" + !game.hash.equals(data.getName())
                + ", hotModule=" + (game.module != null));
            mixAudio = getIntent().getBooleanExtra(MIX_AUDIO, false);
            if (mixAudio) return;
            audio = getSystemService(AudioManager.class);
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change -> deliverAudioFocus(change == AudioManager.AUDIOFOCUS_GAIN))
                .build();
        } catch (Exception | LinkageError error) {
            android.util.Log.e("NX2A", "Cannot start registered game host", error);
            report("error");
            Process.killProcess(Process.myPid());
            throw new IllegalStateException("Cannot start native game", error);
        }
    }

    @Override public File getFilesDir() {
        return state == null ? super.getFilesDir() : state;
    }

    @Override public File getExternalFilesDir(String kind) {
        return data != null && kind == null ? data : super.getExternalFilesDir(kind);
    }

    private void bindAsset(String name, String relative) throws android.system.ErrnoException {
        File file = new File(data, relative);
        if (file.exists()) Os.setenv(name, file.getAbsolutePath(), true);
    }

    public void openQuickMenu(int options) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || quickPanel != null) return;
            GameQuickPanel panel = new GameQuickPanel(this, gameName, options, darkGamePanels());
            quickPanel = panel;
            panel.setOnDismissListener(dialog -> {
                quickPanel = null;
                if (!isFinishing() && !isDestroyed()) applyQuickAction(panel.exitAction());
            });
            try {
                panel.show();
            } catch (android.view.WindowManager.BadTokenException unavailable) {
                quickPanel = null;
                applyQuickAction(GameQuickPanel.ADVANCED);
            }
        });
    }

    boolean darkGamePanels() { return getSharedPreferences("shell_options", MODE_PRIVATE).getBoolean("launcher_dark", false); }

    void applyQuickAction(int action) {
        if (action == GameQuickPanel.QUIT) {
            finishAndRemoveTask();
            return;
        }
        try {
            setHostQuickAction(action);
        } catch (UnsatisfiedLinkError unavailable) {
            android.util.Log.w("NX2A", "Game quick controls unavailable in this host", unavailable);
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (quickPanel != null) quickPanel.resize();
    }

    public void openCheatMenu() {
        runOnUiThread(() -> {
            if (isFinishing() || cheatLibrary == null || cheatDialog != null) return;
            try {
                java.util.List<CheatLibrary.Entry> codes = cheatLibrary.current();
                boolean[] enabled = cheatLibrary.selected(codes.size());
                GameQuickPanel panel = new GameQuickPanel(this, R.string.cheats);
                LinearLayout body = panel.column();
                body.addView(panel.note(getString(R.string.cheat_build, cheatLibrary.build())));
                body.addView(panel.action(R.string.cheats_import, false, () -> {
                    panel.dismiss();
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE);
                    try { startActivityForResult(pick, PICK_CHEATS); }
                    catch (android.content.ActivityNotFoundException error) {
                        Toast.makeText(this, R.string.cheats_error, Toast.LENGTH_SHORT).show();
                    }
                }), panel.spaced(0, panel.dp(8)));
                if (!cheatLibrary.build().isEmpty()) body.addView(panel.action(R.string.cheat_scan, false, () -> {
                    panel.dismiss();
                    new CheatScanner(this, cheatLibrary).show();
                }), panel.spaced(0, panel.dp(8)));
                CheckBox master = panel.check(getString(R.string.cheats_enabled), cheatLibrary.compiled().isFile());
                body.addView(master);
                for (int i = 0; i < codes.size(); i++) {
                    CheatLibrary.Entry code = codes.get(i);
                    CheckBox toggle = panel.check(code.playable() ? code.title : getString(R.string.cheats_unsupported, code.title),
                        code.playable() && (enabled[i] || code.master()));
                    toggle.setEnabled(code.playable() && !code.master());
                    int index = i;
                    toggle.setOnCheckedChangeListener((view, checked) -> enabled[index] = checked);
                    body.addView(toggle);
                }
                panel.configureSheet(body, R.string.save_settings, () -> {
                    try {
                        cheatLibrary.apply(codes, enabled, master.isChecked());
                        reloadHostCheats();
                        panel.dismiss();
                    } catch (IOException | LinkageError error) {
                        Toast.makeText(this, R.string.cheats_error, Toast.LENGTH_SHORT).show();
                    }
                }, android.R.string.cancel, panel::dismiss);
                showCheatSheet(panel);
            } catch (IOException error) {
                Toast.makeText(this, R.string.cheats_error, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showCheatSheet(GameQuickPanel panel) {
        cheatDialog = panel;
        panel.setOnDismissListener(window -> {
            if (cheatDialog == panel) cheatDialog = null;
        });
        try { panel.show(); }
        catch (android.view.WindowManager.BadTokenException unavailable) { cheatDialog = null; }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_CHEATS || result != RESULT_OK || data == null || data.getData() == null) return;
        Runnable read = () -> {
            try (android.database.Cursor cursor = getContentResolver().query(data.getData(),
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
                 InputStream input = getContentResolver().openInputStream(data.getData())) {
                if (cursor == null || !cursor.moveToFirst() || input == null) throw new IOException("No code file");
                cheatLibrary.importText(cursor.getString(0), input);
                reloadHostCheats();
                openCheatMenu();
            } catch (IOException | RuntimeException | LinkageError error) {
                Toast.makeText(this, R.string.cheats_error, Toast.LENGTH_SHORT).show();
            }
        };
        try {
            if (cheatLibrary.current().isEmpty()) read.run();
            else {
                GameQuickPanel panel = new GameQuickPanel(this, R.string.cheats_replace);
                panel.configureSheet(panel.note(getString(R.string.cheats_replace_help)), R.string.cheats_replace, () -> {
                    cheatDialog = null;
                    panel.dismiss();
                    read.run();
                }, android.R.string.cancel, panel::dismiss);
                showCheatSheet(panel);
            }
        } catch (IOException error) {
            Toast.makeText(this, R.string.cheats_error, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        updatePlayClock();
        if (surface) report("running");
        maybeRequestFocus();
    }

    @Override protected void onPause() {
        resumed = false;
        updatePlayClock();
        report("paused");
        if (audioRequested && audio != null) audio.abandonAudioFocusRequest(focus);
        audioRequested = false;
        deliverAudioFocus(false);
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) maybeRequestFocus();
    }

    private void maybeRequestFocus() {
        if (mixAudio) {
            if (resumed) deliverAudioFocus(true);
            return;
        }
        if (resumed && audio != null && focus != null && !audioRequested && hasWindowFocus()) {
            audioRequested = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            deliverAudioFocus(audioRequested);
        }
    }

    private void deliverAudioFocus(boolean held) {
        if (!nativeLoaded || !haveNativeFocus) return;
        try {
            setHostAudioFocus(held);
        } catch (UnsatisfiedLinkError error) {
            // Ports built before the shell focus callback use Android's system focus handling.
            haveNativeFocus = false;
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        report("window-ready");
        super.surfaceCreated(holder);
        surface = true;
        updatePlayClock();
        if (resumed) report("running");
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surface = false;
        updatePlayClock();
        report("window-lost");
        super.surfaceDestroyed(holder);
    }

    @Override protected void onDestroy() {
        resumed = false;
        if (cheatDialog != null) cheatDialog.dismiss();
        if (quickPanel != null) {
            quickPanel.setOnDismissListener(null);
            quickPanel.dismiss();
            quickPanel = null;
        }
        updatePlayClock();
        report("destroying");
        super.onDestroy();
    }

    private void updatePlayClock() {
        long now = SystemClock.elapsedRealtime();
        if (resumed && surface) {
            if (activeSince == 0) activeSince = now;
        } else if (activeSince != 0) {
            playedMillis += now - activeSince;
            activeSince = 0;
        }
    }

    private void report(String phase) {
        if (receipt == null) return;
        try {
            RuntimeStore.mkdir(receipt.getParentFile());
            File tmp = new File(receipt.getParentFile(), receipt.getName() + ".tmp");
            long duration = playedMillis + (activeSince == 0 ? 0 : SystemClock.elapsedRealtime() - activeSince);
            String data = phase + "\n" + Process.myPid() + "\n" + System.currentTimeMillis() + "\n" + duration + "\n";
            Files.write(tmp.toPath(), data.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), receipt.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException error) {
            android.util.Log.w("NX2A", "Session state could not be written", error);
        }
    }
}
