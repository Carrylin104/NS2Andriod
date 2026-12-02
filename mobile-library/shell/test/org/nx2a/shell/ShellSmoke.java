package org.nx2a.shell;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ShellSmoke extends Instrumentation {
    private Activity activeLibrary;
    private boolean touchEditor;
    private boolean autoPort;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        touchEditor = "1".equals(arguments.getString("touch_editor"));
        autoPort = "1".equals(arguments.getString("auto_port"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            if (autoPort) {
                probeAutoPort(context);
                result.putString("stream", "\nPASS USB failure reporting, new signed title import and hot launch\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            RuntimeStore store = new RuntimeStore(context, context.getFilesDir());
            if (store.games.size() != 2) throw new AssertionError("Expected two generated profiles");
            Map<String, RuntimeStore.Game> catalog = new LinkedHashMap<>(store.games);
            Uri folder = Uri.parse("content://org.nx2a.shell.test.scan/tree/games");
            GameFolder.Scan initial = GameFolder.scan(context.getContentResolver(), folder, store, catalog);
            if (initial.imported.size() != 2 || initial.rawGames != 1 || initial.failed != 0)
                throw new AssertionError("Folder scan did not import both games and detect the raw file");
            GameFolder.Scan repeated = GameFolder.scan(context.getContentResolver(), folder, store, catalog);
            if (!repeated.imported.isEmpty() || repeated.failed != 0) throw new AssertionError("Repeated auto-import");
            for (RuntimeStore.Game game : store.games.values()) {
                if (!store.ready(game)) throw new AssertionError("Import failed: " + game.title);
            }
            RuntimeStore.Game[] games = store.games.values().toArray(new RuntimeStore.Game[0]);
            store.removeGameData(games[1]);
            try (InputStream archive = context.getAssets().open("test/" + games[1].title + "-v0.nx2agame")) {
                if (store.installAutomatic(archive, catalog) != null || !store.hidden(games[1]))
                    throw new AssertionError("Auto-import restored a removed game");
            }
            try (InputStream archive = context.getAssets().open("test/" + games[1].title + "-v0.nx2agame")) {
                store.install(archive);
            }
            openLibrary(context);
            if (touchEditor) {
                String evidence = new TouchEditorSmoke(this, context, store, games[0]).run();
                result.putString("stream", "\n" + evidence + "\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            exercise(context, games[0], R.string.stopped);
            exercise(context, games[1], R.string.failed);
            exercise(context, games[0], R.string.stopped);
            List<String> a = Files.readAllLines(new java.io.File(store.state(games[0]), "save/probe.txt").toPath());
            List<String> b = Files.readAllLines(new java.io.File(store.state(games[1]), "save/probe.txt").toPath());
            if (a.size() != 2 || b.size() != 1 || !a.get(0).startsWith("slot=1 ")
                    || !a.get(1).startsWith("slot=1 ") || !b.get(0).startsWith("slot=2 ")) {
                throw new AssertionError("Per-title saves did not survive orderly exit and crash");
            }
            int pa = pid(a.get(0)), pb = pid(b.get(0)), pc = pid(a.get(1));
            if (pa == pb || pb == pc || pa == pc || pa == Process.myPid() || pb == Process.myPid()) {
                throw new AssertionError("Expected a fresh game process for each launch");
            }
            result.putString("stream", "\nPASS auto-import, duplicate and deletion handling, normal exit, deliberate crash, relaunch, isolated saves and PIDs "
                + pa + "/" + pb + "/" + pc + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL " + android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void probeAutoPort(Context context) throws Exception {
        java.io.File root = new java.io.File(context.getExternalFilesDir(null), "autoport");
        java.io.File input = new java.io.File(context.getCacheDir(), "Invalid-probe.nsp");
        Files.write(input.toPath(), new byte[]{1, 2, 3, 4});
        AutoPortJob.stage(root, context.getContentResolver(), Uri.fromFile(input), input.getName());
        AutoPortJob bad = AutoPortJob.current(root);
        if (bad == null || !"queued".equals(bad.status())) throw new AssertionError("Package was not queued");
        waitForPortState(bad, "bad_package");
        AutoPortJob.stage(root, context.getContentResolver(), Uri.fromFile(input), "Signed-probe.nsp");
        AutoPortJob valid = AutoPortJob.current(root);
        openLibrary(context);
        waitForPortState(valid, "installed");
        RuntimeStore store = new RuntimeStore(context, context.getFilesDir());
        RuntimeStore.Game game = store.games.get("F100000000000003");
        if (game == null || game.module == null || !store.ready(game) || !store.canRun(game))
            throw new AssertionError("Signed game did not enter the playable library");
        exercise(context, game, R.string.stopped);
        List<String> saves = Files.readAllLines(new java.io.File(store.state(game), "save/probe.txt").toPath());
        if (saves.size() != 1 || !saves.get(0).startsWith("slot=3 "))
            throw new AssertionError("The newly imported game did not run in the game process");
    }

    private static void waitForPortState(AutoPortJob job, String state) {
        long deadline = SystemClock.elapsedRealtime() + 45_000;
        while (!state.equals(job.status()) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        if (!state.equals(job.status())) throw new AssertionError("Expected " + state + ", received " + job.status());
    }

    @Override public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        if (activity instanceof ShellActivity) activeLibrary = activity;
    }

    @Override public void callActivityOnPause(Activity activity) {
        if (activeLibrary == activity) activeLibrary = null;
        super.callActivityOnPause(activity);
    }

    private void openLibrary(Context context) throws java.io.IOException {
        ActivityMonitor monitor = addMonitor(ShellActivity.class.getName(), null, false);
        String component = new ComponentName(context, ShellActivity.class).flattenToShortString();
        UiAutomation automation = getUiAutomation(UiAutomation.FLAG_DONT_USE_ACCESSIBILITY);
        try (ParcelFileDescriptor command = automation.executeShellCommand("am start -n " + component)) {
            if (waitForMonitorWithTimeout(monitor, 5000) == null) {
                throw new AssertionError("Android did not open the test library within 5 seconds");
            }
        }
    }

    private static int pid(String row) { return Integer.parseInt(row.substring(row.indexOf("pid=") + 4)); }

    private void exercise(Context context, RuntimeStore.Game game, int expected) {
        AtomicBoolean clicked = new AtomicBoolean();
        for (int i = 0; i < 20 && !clicked.get(); i++) {
            runOnMainSync(() -> {
                Activity library = activeLibrary;
                if (library == null || !library.hasWindowFocus()) return;
                View tile = library.getWindow().getDecorView().findViewWithTag(game.title);
                if (tile == null || !tile.isEnabled()) return;
                tile.performClick();
                Button play = library.getWindow().getDecorView().findViewWithTag(LibraryScreen.PRIMARY);
                if (play != null && play.isEnabled() && library.getText(R.string.play).equals(play.getText())) {
                    play.performClick();
                    clicked.set(true);
                }
            });
            if (!clicked.get()) SystemClock.sleep(200);
        }
        if (!clicked.get()) throw new AssertionError("Game never became launchable: " + game.title);
        AtomicBoolean returned = new AtomicBoolean();
        String text = context.getString(expected);
        for (int i = 0; i < 45 && !returned.get(); i++) {
            SystemClock.sleep(200);
            runOnMainSync(() -> {
                Activity library = activeLibrary;
                returned.set(library != null && library.hasWindowFocus()
                    && hasText(library.getWindow().getDecorView(), text));
            });
        }
        if (!returned.get()) throw new AssertionError("Library did not display " + text);
        SystemClock.sleep(400);
    }

    private boolean hasText(View view, String expected) {
        if (view instanceof TextView && expected.contentEquals(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) if (hasText(group.getChildAt(i), expected)) return true;
        }
        return false;
    }
}
