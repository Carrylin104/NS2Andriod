package org.nx2a.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class LibraryActivity extends Activity {
    private static final int PICK_RECORD = 1;
    private static final int MAX_GAMES = 64;
    private static final int BACKGROUND = 0xff13212b;
    private static final int PANEL = 0xff203540;
    private static final int TEXT = 0xfff0f6f4;
    private static final int MUTED = 0xffbdcfce;
    private static final int MINT = 0xff85d7c2;

    private final List<PortRecord> games = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences store;
    private LinearLayout rows;
    private int generation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = getSharedPreferences("registrations", MODE_PRIVATE);
        try {
            JSONArray saved = new JSONArray(store.getString("games", "[]"));
            for (int i = 0; i < saved.length(); i++) games.add(new PortRecord(saved.getJSONObject(i)));
        } catch (JSONException | IllegalArgumentException error) {
            toast(R.string.bad_store);
        }

        LinearLayout page = column();
        page.setBackgroundColor(BACKGROUND);
        page.setPadding(dp(22), dp(18), dp(22), dp(12));
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = android.os.Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout())
                : android.graphics.Insets.of(insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                view.setPadding(dp(22) + bars.left, dp(18) + bars.top,
                    dp(22) + bars.right, dp(12) + bars.bottom);
            }
            return insets;
        });
        TextView heading = text(getString(R.string.library_title), 32, TEXT);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        page.addView(heading);
        Button importButton = button(R.string.import_game, true);
        LinearLayout.LayoutParams importLayout = new LinearLayout.LayoutParams(-2, -2);
        importLayout.setMargins(0, dp(12), 0, dp(14));
        page.addView(importButton, importLayout);
        importButton.setOnClickListener(view -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            try {
                startActivityForResult(pick, PICK_RECORD);
            } catch (ActivityNotFoundException error) {
                toast(R.string.bad_import);
            }
        });
        ScrollView scroll = new ScrollView(this);
        rows = column();
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);
    }

    @Override public void onResume() {
        super.onResume();
        render();
    }

    @Override public void onPause() {
        generation++;
        super.onPause();
    }

    @Override public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RECORD || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri file = data.getData();
        worker.execute(() -> {
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IOException("Missing registration file");
                ByteArrayOutputStream contents = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (contents.size() + count > PortRecord.MAX_DOCUMENT) throw new IOException("Registration too large");
                    contents.write(buffer, 0, count);
                }
                PortRecord record = new PortRecord(
                    new JSONObject(new String(contents.toByteArray(), StandardCharsets.UTF_8)));
                runOnUiThread(() -> {
                    if (!isDestroyed()) register(record);
                });
            } catch (IOException | JSONException | IllegalArgumentException | SecurityException error) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) toast(R.string.bad_import);
                });
            }
        });
    }

    private void register(PortRecord record) {
        List<PortRecord> next = new ArrayList<>(games);
        for (int i = 0; i < next.size(); i++) {
            PortRecord prior = next.get(i);
            if (!prior.packageName.equals(record.packageName)) continue;
            if (!prior.titleId.equals(record.titleId)) {
                toast(R.string.wrong_title);
                return;
            }
            next.set(i, record);
            save(next);
            return;
        }
        next.add(record);
        save(next);
    }

    private void save(List<PortRecord> next) {
        JSONArray array = new JSONArray();
        for (PortRecord record : next) array.put(record.json);
        if (next.size() > MAX_GAMES || !store.edit().putString("games", array.toString()).commit()) {
            toast(R.string.bad_store);
            return;
        }
        games.clear();
        games.addAll(next);
        render();
    }

    private void render() {
        int snapshot = ++generation;
        rows.removeAllViews();
        if (games.isEmpty()) rows.addView(text(getString(R.string.empty), 16, MUTED));
        for (PortRecord record : games) {
            LinearLayout card = column();
            card.setPadding(dp(14), dp(12), dp(14), dp(8));
            GradientDrawable background = new GradientDrawable();
            background.setColor(PANEL);
            background.setCornerRadius(dp(12));
            card.setBackground(background);
            LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(-1, -2);
            cardLayout.bottomMargin = dp(12);
            rows.addView(card, cardLayout);

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(titleRow);
            ImageView icon = new ImageView(this);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageResource(android.R.drawable.ic_menu_gallery);
            useImportedIcon(record, icon);
            LinearLayout.LayoutParams iconLayout = new LinearLayout.LayoutParams(dp(52), dp(52));
            iconLayout.setMarginEnd(dp(12));
            titleRow.addView(icon, iconLayout);
            LinearLayout title = column();
            titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            TextView name = text(record.name, 20, TEXT);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.addView(name);
            title.addView(text(getString(R.string.metadata, record.version, record.build), 13, MUTED));
            TextView status = text(getString(R.string.checking), 14, MUTED);
            status.setPadding(0, dp(10), 0, 0);
            card.addView(status);
            LinearLayout actions = new LinearLayout(this);
            actions.setGravity(Gravity.END);
            card.addView(actions);
            Button remove = button(R.string.remove, false);
            Button launch = button(R.string.play, true);
            launch.setEnabled(false);
            actions.addView(remove);
            actions.addView(launch);
            remove.setOnClickListener(view -> new AlertDialog.Builder(this)
                .setTitle(getString(R.string.remove_title, record.name))
                .setMessage(R.string.remove_body).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.remove, (dialog, which) -> {
                    List<PortRecord> next = new ArrayList<>(games);
                    next.remove(record);
                    save(next);
                }).show());
            launch.setOnClickListener(view -> check(record, snapshot, status, launch, true));
            check(record, snapshot, status, launch, false);
        }
    }

    private void check(PortRecord record, int snapshot, TextView status, Button launch, boolean play) {
        launch.setEnabled(false);
        worker.execute(() -> {
            int state = inspect(record);
            runOnUiThread(() -> {
                if (snapshot != generation || isDestroyed()) return;
                status.setText(state);
                launch.setEnabled(state == R.string.ready);
                if (play && state == R.string.ready) {
                    try {
                        startActivity(playIntent(record).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (ActivityNotFoundException | SecurityException error) {
                        status.setText(R.string.launch_failed);
                    }
                }
            });
        });
    }

    private Intent playIntent(PortRecord record) {
        return new Intent(PortRecord.PLAY).setPackage(record.packageName)
            .addCategory(Intent.CATEGORY_DEFAULT);
    }

    private int inspect(PortRecord record) {
        PackageManager pm = getPackageManager();
        try {
            PackageInfo app = pm.getPackageInfo(record.packageName, 0);
            if (!pm.hasSigningCertificate(record.packageName, record.certificate, PackageManager.CERT_INPUT_SHA256)) {
                return R.string.signer_mismatch;
            }
            if (app.getLongVersionCode() != record.build || !record.version.equals(app.versionName)) {
                return R.string.version_mismatch;
            }
            ResolveInfo activity = pm.resolveActivity(playIntent(record), PackageManager.MATCH_DEFAULT_ONLY);
            if (activity == null || !activity.activityInfo.exported) return R.string.launch_failed;
            Bundle expected = new Bundle();
            expected.putString("title_id", record.titleId);
            expected.putString("version", record.gameVersion);
            expected.putString("profile_h", record.profile);
            Uri endpoint = Uri.parse("content://" + record.packageName + ".nx2a.status");
            Bundle result = getContentResolver().call(endpoint, "status.v1", null, expected);
            if (result == null) return R.string.status_unavailable;
            switch (result.getString("status", "")) {
                case "ready": return R.string.ready;
                case "missing": return R.string.missing_data;
                case "incompatible": return R.string.wrong_data;
                default: return R.string.status_unavailable;
            }
        } catch (PackageManager.NameNotFoundException error) {
            return R.string.not_installed;
        } catch (RuntimeException error) {
            return R.string.status_unavailable;
        }
    }

    private void useImportedIcon(PortRecord record, ImageView target) {
        if (record.icon == null) return;
        BitmapFactory.Options limits = new BitmapFactory.Options();
        limits.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(record.icon, 0, record.icon.length, limits);
        if (limits.outWidth <= 0 || limits.outHeight <= 0 || limits.outWidth > 512 || limits.outHeight > 512) return;
        Bitmap image = BitmapFactory.decodeByteArray(record.icon, 0, record.icon.length);
        if (image != null) target.setImageBitmap(image);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String value, int size, int color) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private Button button(int label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        if (primary) {
            button.setBackgroundTintList(ColorStateList.valueOf(MINT));
            button.setTextColor(BACKGROUND);
        }
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(int message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
