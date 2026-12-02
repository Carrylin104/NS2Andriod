package org.nx2a.shell;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class LibraryScreen extends LinearLayout {
    static final String PRIMARY = "library.play";
    final Button primary, settings;
    final View add, controllers, shellSettings, about, refresh, options, guide;

    private final ShellActivity activity;
    private final LauncherColors colors;
    private final Typeface regular, semibold, bold;
    private final boolean compact, landscape, wide;
    private final TextView count, title, version, recent, gameStatus, message;
    private final LinearLayout hero, library, covers, empty;
    private final Button emptyAdd, switch2Games;
    private final HorizontalScrollView rail;
    private final View recentDivider;
    private final ScrollView scroll;
    private final ImageView featuredCover;
    private final ConsoleGamepadHints hints;
    private final View dockHome;
    private final Map<String, GameTile> tiles = new LinkedHashMap<>();
    private List<RuntimeStore.Game> shown = List.of();
    private List<Switch2Library.Entry> shownSwitch2 = List.of();
    private String selectedTitle;
    private Bitmap selectedCover;
    private int statusMessage, selectedStatus;

    private static final class GameTile {
        final View view;
        final Bitmap artwork;
        final Runnable select;

        GameTile(View view, Bitmap artwork, Runnable select) {
            this.view = view;
            this.artwork = artwork;
            this.select = select;
        }
    }

    LibraryScreen(ShellActivity activity) {
        super(activity);
        this.activity = activity;
        colors = activity.launcherColors();
        regular = Typeface.createFromAsset(activity.getAssets(), "Manrope.ttf");
        semibold = Typeface.create(regular, 650, false);
        bold = Typeface.create(regular, 750, false);
        Configuration configuration = getResources().getConfiguration();
        compact = configuration.screenHeightDp < 530;
        landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
        wide = landscape && configuration.screenWidthDp >= 600 && configuration.fontScale <= 1.3f;
        setOrientation(VERTICAL);
        setBackgroundColor(colors.background);
        setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int width = activity.getWindowManager().getCurrentWindowMetrics().getBounds().width();
            int gutter = dp(wide ? 20 : 16);
            int safeLeft = safe.left;
            int safeRight = safe.right;
            if (landscape) {
                // Reserve equal space when the camera cutout moves from one side to the other.
                safeLeft = safeRight = Math.max(safeLeft, safeRight);
            }
            int side = Math.max(gutter, (width - safeLeft - safeRight - dp(1200)) / 2);
            int handle = landscape ? Math.min(insets.getInsets(
                WindowInsets.Type.mandatorySystemGestures()).bottom, dp(16)) : 0;
            setPadding(safeLeft + side, safe.top + dp(compact ? 4 : 8),
                safeRight + side, Math.max(safe.bottom, handle) + dp(6));
            return WindowInsets.CONSUMED;
        });

        LinearLayout header = row();
        header.setMinimumHeight(dp(48));
        ImageView mark = new ImageView(activity);
        mark.setImageResource(R.drawable.ns2_mark);
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LayoutParams(dp(27), dp(27)));
        TextView brand = text(R.string.app_name, 17, colors.text, bold);
        brand.setPaddingRelative(dp(8), 0, dp(8), 0);
        brand.setSingleLine(true);
        brand.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(brand, new LayoutParams(0, WRAP_CONTENT, 1));
        if (wide || configuration.screenWidthDp >= 480 && configuration.fontScale <= 1.15f) {
            ConsoleHeaderStatus status = new ConsoleHeaderStatus(activity, compact,
                colors.text, colors.muted, colors.outline);
            LayoutParams statusSize = new LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
            statusSize.setMarginEnd(dp(8));
            header.addView(status, statusSize);
        }
        View browse = iconButton(R.drawable.nx2_search, R.string.catalog_browse);
        browse.setOnClickListener(view -> activity.browseLibrary());
        header.addView(browse, new LayoutParams(dp(48), dp(48)));
        refresh = iconButton(R.drawable.s2_ic_refresh, R.string.console_refresh);
        header.addView(refresh, new LayoutParams(dp(48), dp(48)));
        guide = iconButton(R.drawable.launcher_help, R.string.s2_global_guide);
        header.addView(guide, new LayoutParams(dp(48), dp(48)));
        addView(header, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        View divider = new View(activity);
        divider.setBackgroundColor(colors.outline);
        addView(divider, new LayoutParams(MATCH_PARENT, dp(1)));

        LinearLayout panels = wide ? row() : column();
        panels.setGravity(Gravity.TOP);
        if (wide) {
            scroll = null;
            LayoutParams panelsSize = new LayoutParams(MATCH_PARENT, 0, 1);
            panelsSize.topMargin = dp(14);
            addView(panels, panelsSize);
        } else {
            scroll = new ScrollView(activity);
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);
            LayoutParams scrollSize = new LayoutParams(MATCH_PARENT, 0, 1);
            scrollSize.topMargin = dp(12);
            addView(scroll, scrollSize);
            scroll.addView(panels, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        }

        hero = panel();
        int heroPadding = dp(wide ? 16 : 14);
        hero.setPadding(heroPadding, heroPadding, heroPadding, dp(10));
        LinearLayout summary = row();
        summary.setGravity(Gravity.CENTER_VERTICAL);
        featuredCover = new ImageView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int desired = dp(wide ? 144 : 98);
                int side = Math.min(desired, Math.min(MeasureSpec.getSize(widthSpec),
                    MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED ? desired : MeasureSpec.getSize(heightSpec)));
                setMeasuredDimension(side, side);
            }
        };
        featuredCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        featuredCover.setBackground(shape(colors.selection, 10, colors.outline, 1));
        featuredCover.setClipToOutline(true);
        featuredCover.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        summary.addView(featuredCover, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        LinearLayout metadata = column();
        int titleSize = wide ? (compact ? 21 : 24) : 22;
        title = text(0, titleSize, colors.text, bold);
        title.setIncludeFontPadding(false);
        title.setLetterSpacing(-0.02f);
        title.setAccessibilityHeading(true);
        metadata.addView(title, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        version = text(0, 12, colors.muted, semibold);
        append(metadata, version, 8);
        gameStatus = text(0, 13, colors.muted, regular);
        gameStatus.setMaxLines(2);
        gameStatus.setEllipsize(TextUtils.TruncateAt.END);
        gameStatus.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        append(metadata, gameStatus, 4);
        LayoutParams metadataSize = new LayoutParams(0, WRAP_CONTENT, 1);
        metadataSize.setMarginStart(dp(wide ? 16 : 12));
        summary.addView(metadata, metadataSize);
        hero.addView(summary, new LayoutParams(MATCH_PARENT, wide ? 0 : WRAP_CONTENT, wide ? 1 : 0));

        settings = button(R.string.settings, false);
        options = iconButton(R.drawable.ic_more, R.string.console_options);
        primary = button(R.string.play, true);
        primary.setTag(PRIMARY);
        Drawable play = icon(R.drawable.s2_ic_play, colors.onAccent, 16);
        primary.setCompoundDrawablesRelative(play, null, null, null);
        primary.setCompoundDrawablePadding(dp(7));
        LinearLayout actions = row();
        boolean stackActions = configuration.screenWidthDp < 350 || configuration.fontScale > 1.3f;
        actions.addView(settings, wide ? new LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            : new LayoutParams(0, WRAP_CONTENT, 1));
        if (wide) actions.addView(new View(activity), new LayoutParams(0, 1, 1));
        actions.addView(options, new LayoutParams(dp(48), dp(48)));
        if (!stackActions) actions.addView(primary, wide ? new LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            : new LayoutParams(0, WRAP_CONTENT, 1.15f));
        append(hero, actions, 12);
        if (stackActions) append(hero, primary, 2);
        LayoutParams heroSize = wide ? new LayoutParams(0, MATCH_PARENT, 1.55f)
            : new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        panels.addView(hero, heroSize);

        library = panel();
        library.setPadding(dp(14), dp(12), dp(14), dp(8));
        LinearLayout heading = row();
        TextView libraryTitle = text(R.string.library, 15, colors.text, bold);
        libraryTitle.setAccessibilityHeading(true);
        heading.addView(libraryTitle, new LayoutParams(0, WRAP_CONTENT, 1));
        count = text(0, 12, colors.muted, regular);
        heading.addView(count, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        library.addView(heading, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        switch2Games = button(R.string.switch2_title, false);
        switch2Games.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        switch2Games.setCompoundDrawablesRelative(null, null, icon(R.drawable.settings_forward, colors.muted, 16), null);
        switch2Games.setCompoundDrawablePadding(dp(8));
        switch2Games.setOnClickListener(view -> activity.browseSwitch2Games());
        if (!wide) append(library, switch2Games, 3);

        if (wide) {
            covers = row();
            covers.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            rail = new HorizontalScrollView(activity) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
                        fitLandscapeCovers(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
                    }
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            rail.setHorizontalScrollBarEnabled(false);
            rail.setClipToPadding(false);
            rail.addView(covers, new FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT));
            LayoutParams railSize = new LayoutParams(MATCH_PARENT, 0, 1);
            railSize.topMargin = dp(10);
            library.addView(rail, railSize);
            rail.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) revealSelected(false);
            });
            recentDivider = null;
        } else {
            rail = null;
            covers = column();
            append(library, covers, 10);
            recentDivider = new View(activity);
            recentDivider.setBackgroundColor(colors.outline);
            recentDivider.setVisibility(GONE);
            LayoutParams dividerSize = new LayoutParams(MATCH_PARENT, dp(1));
            dividerSize.topMargin = dp(8);
            library.addView(recentDivider, dividerSize);
        }

        recent = text(0, 12, colors.accent, semibold);
        recent.setMinHeight(dp(48));
        recent.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        recent.setPaddingRelative(dp(6), 0, dp(6), 0);
        recent.setSingleLine(true);
        recent.setEllipsize(TextUtils.TruncateAt.END);
        recent.setBackground(controlBackground(Color.TRANSPARENT, 8, Color.TRANSPARENT, false));
        recent.setVisibility(GONE);
        recent.setFocusable(true);
        recent.setOnClickListener(view -> activity.continueRecentGame());
        append(library, recent, 5);
        if (wide) append(library, switch2Games, 2);
        LayoutParams librarySize = wide ? new LayoutParams(0, MATCH_PARENT, 1)
            : new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        if (wide) librarySize.setMarginStart(dp(12));
        else librarySize.topMargin = dp(12);
        panels.addView(library, librarySize);

        empty = panel();
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(14), dp(12), dp(14), dp(12));
        ImageView placeholder = new ImageView(activity);
        placeholder.setImageResource(R.drawable.s2_ic_folder);
        placeholder.setImageTintList(ColorStateList.valueOf(colors.muted));
        placeholder.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        empty.addView(placeholder, new LayoutParams(dp(40), dp(33)));
        TextView emptyTitle = text(R.string.library, 22, colors.text, bold);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyTitle.setAccessibilityHeading(true);
        append(empty, emptyTitle, 8);
        TextView emptyHint = text(R.string.empty_library, 14, colors.muted, regular);
        emptyHint.setGravity(Gravity.CENTER);
        append(empty, emptyHint, 5);
        boolean preview = PcPairing.isPreview(activity);
        emptyAdd = button(preview ? R.string.first_run_title : R.string.import_short, true);
        LayoutParams emptyAction = new LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        emptyAction.topMargin = dp(12);
        empty.addView(emptyAdd, emptyAction);
        LayoutParams emptySize = wide ? new LayoutParams(0, MATCH_PARENT, 1.55f)
            : new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        panels.addView(empty, 1, emptySize);
        hero.setVisibility(GONE);
        library.setVisibility(GONE);

        message = text(0, 13, colors.muted, semibold);
        message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setMaxLines(2);
        message.setEllipsize(TextUtils.TruncateAt.END);
        append(this, message, 4);

        LinearLayout dock = row();
        dock.setGravity(Gravity.CENTER);
        dock.setPaddingRelative(dp(5), dp(3), dp(5), dp(3));
        dock.setBackground(shape(colors.surface, 13, colors.outline, 1));
        dockHome = dockItem(dock, R.drawable.s2_ic_library, R.string.library, true);
        dockHome.setOnClickListener(view -> {
            if (scroll != null) scroll.smoothScrollTo(0, 0);
            revealSelected(false);
        });
        add = dockItem(dock, R.drawable.s2_ic_folder, R.string.console_files, false);
        emptyAdd.setOnClickListener(view -> {
            if (preview) activity.showGettingStarted();
            else add.performClick();
        });
        controllers = dockItem(dock, R.drawable.s2_ic_gamepad,
            landscape ? R.string.console_controls : R.string.controllers, false);
        shellSettings = dockItem(dock, R.drawable.s2_ic_settings, R.string.console_settings, false);
        about = dockItem(dock, R.drawable.s2_ic_info, R.string.console_about, false);
        LayoutParams dockSize = new LayoutParams(wide ? WRAP_CONTENT : MATCH_PARENT, WRAP_CONTENT);
        dockSize.gravity = Gravity.CENTER_HORIZONTAL;
        dockSize.topMargin = dp(wide ? 10 : 8);
        addView(dock, dockSize);
        if (landscape) {
            hints = new ConsoleGamepadHints(activity, compact, colors.text, colors.muted, colors.outline);
            append(this, hints, compact ? 2 : 8);
        } else hints = null;
        message(0);
    }

    void message(int text) {
        statusMessage = text;
        updateStatus();
    }

    private void updateStatus() {
        int label = statusMessage != 0 ? statusMessage : selectedStatus;
        if (selectedTitle != null && label != 0) {
            boolean failure = label == R.string.failed || label == R.string.s2_driver_apply_failed;
            String description = activity.getString(failure ? R.string.retry_inline : label);
            if (!TextUtils.equals(gameStatus.getText(), description)) gameStatus.setText(description);
            gameStatus.setTooltipText(statusMessage == 0 ? null : description);
            gameStatus.setOnClickListener(failure ? view -> activity.openSelectedDiagnostics() : null);
            gameStatus.setClickable(failure);
            gameStatus.setFocusable(failure);
            gameStatus.setTextColor(failure ? colors.accent : colors.muted);
            gameStatus.setPaintFlags(failure ? gameStatus.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG
                : gameStatus.getPaintFlags() & ~Paint.UNDERLINE_TEXT_FLAG);
        }
        message.setVisibility(selectedTitle == null && statusMessage != 0 ? VISIBLE : GONE);
        if (message.getVisibility() == VISIBLE) {
            String description = activity.getString(statusMessage);
            if (!TextUtils.equals(message.getText(), description)) message.setText(description);
        }
    }

    int message() { return statusMessage; }

    void show(RuntimeStore store, RuntimeStore.Game selected, boolean busy, boolean refreshing) {
        add.setEnabled(store != null && !busy);
        refresh.setEnabled(store != null && !busy && !refreshing);
        shellSettings.setEnabled(store != null && !busy);
        Switch2Library.Entry selectedSwitch2 = activity.selectedSwitch2Game();
        boolean switch2 = selectedSwitch2 != null;
        boolean hasGame = switch2 || selected != null && store != null;
        hero.setVisibility(hasGame ? VISIBLE : GONE);
        library.setVisibility(store == null ? GONE : VISIBLE);
        (wide ? rail : covers).setVisibility(hasGame ? VISIBLE : GONE);
        empty.setVisibility(hasGame ? GONE : VISIBLE);
        emptyAdd.setEnabled(store != null && !busy);
        List<RuntimeStore.Game> ordered = store == null ? List.of() : activity.libraryOrder();
        count.setText(getResources().getQuantityString(R.plurals.library_switch1_games, ordered.size(), ordered.size()));
        List<Switch2Library.Entry> registered = activity.switch2Games();
        int secondGenerationCount = registered.size();
        switch2Games.setText(getResources().getQuantityString(R.plurals.library_switch2_games,
            secondGenerationCount, secondGenerationCount));
        switch2Games.setEnabled(store != null && !busy);
        if (!hasGame) {
            if (hints != null) hints.update(activity.getString(R.string.import_short), false);
            selectedTitle = null;
            selectedStatus = 0;
            updateStatus();
            selectedCover = null;
            featuredCover.setImageDrawable(null);
            recent.setVisibility(GONE);
            if (recentDivider != null) recentDivider.setVisibility(GONE);
            covers.removeAllViews();
            tiles.clear();
            shown = List.of();
            shownSwitch2 = List.of();
            return;
        }

        RuntimeStore.Game latest = activity.recentGame();
        recent.setVisibility(latest == null ? GONE : VISIBLE);
        if (recentDivider != null) recentDivider.setVisibility(recent.getVisibility());
        recent.setEnabled(!busy);
        if (latest != null) {
            CharSequence when = DateUtils.getRelativeTimeSpanString(activity.lastPlayed(latest),
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            recent.setText(activity.getString(R.string.continue_recent, when));
            recent.setContentDescription(activity.getString(R.string.continue_recent_title, latest.name, when));
        }
        String key = switch2 ? selectedSwitch2.key : selected.title;
        boolean changedSelection = !Objects.equals(selectedTitle, key);
        selectedTitle = key;
        title.setText(switch2 ? selectedSwitch2.displayName : selected.name);
        Bitmap artwork = switch2 ? activity.artwork(selectedSwitch2) : activity.artwork(selected);
        if (changedSelection || artwork != selectedCover) {
            selectedCover = artwork;
            setCover(featuredCover, artwork);
        }
        String versionText = switch2 ? packageVersion(selectedSwitch2) : switchVersion(selected);
        version.setText(versionText);
        version.setVisibility(versionText.isEmpty() ? GONE : VISIBLE);
        int blocked = switch2 ? 0 : store.playbackBlock(selected);
        boolean canRun = blocked == 0;
        boolean ready = switch2 || canRun && store.ready(selected);
        if (switch2) selectedStatus = R.string.catalog_platform_switch2;
        else if (!canRun) selectedStatus = blocked;
        else if (!ready) selectedStatus = R.string.missing_short;
        else selectedStatus = selected.port != null ? R.string.ready_installed : R.string.ready_local;
        updateStatus();
        primary.setText(ready ? R.string.play : R.string.import_game);
        if (hints != null) hints.update(primary.getText(), true);
        primary.setEnabled(!busy && canRun);
        settings.setVisibility(switch2 ? GONE : VISIBLE);
        settings.setEnabled(!busy && !switch2);
        options.setEnabled(!busy);

        if (!shown.equals(ordered) || !sameSwitch2Games(registered)
                || ordered.stream().anyMatch(game -> changedArtwork(game.title, activity.artwork(game)))
                || registered.stream().anyMatch(game -> changedArtwork(game.key, activity.artwork(game)))) {
            populate(ordered, registered);
            changedSelection = true;
        }
        for (Map.Entry<String, GameTile> tile : tiles.entrySet()) {
            tile.getValue().view.setSelected(tile.getKey().equals(selectedTitle));
            tile.getValue().view.setEnabled(!busy);
        }
        if (changedSelection) revealSelected(ValueAnimator.areAnimatorsEnabled());
    }

    private boolean changedArtwork(String key, Bitmap art) {
        GameTile tile = tiles.get(key);
        return tile == null || tile.artwork != art;
    }

    private boolean sameSwitch2Games(List<Switch2Library.Entry> entries) {
        if (entries.size() != shownSwitch2.size()) return false;
        for (int i = 0; i < entries.size(); i++) {
            Switch2Library.Entry before = shownSwitch2.get(i), after = entries.get(i);
            if (!before.key.equals(after.key) || !before.name.equals(after.name)) return false;
        }
        return true;
    }

    private String switchVersion(RuntimeStore.Game game) {
        return game.version.isEmpty() ? "" : activity.getString(R.string.version_short, game.version);
    }

    private String packageVersion(Switch2Library.Entry entry) {
        return entry.packageVersion.isEmpty() ? "" : activity.getString(R.string.catalog_package_version, entry.packageVersion);
    }

    private void populate(List<RuntimeStore.Game> games, List<Switch2Library.Entry> registered) {
        covers.removeAllViews();
        tiles.clear();
        shown = List.copyOf(games);
        shownSwitch2 = List.copyOf(registered);
        for (RuntimeStore.Game game : games) {
            addGameTile(game.title, game.name, switchVersion(game), activity.artwork(game),
                () -> activity.selectGame(game), false);
        }
        for (Switch2Library.Entry entry : registered) {
            String platform = activity.getString(R.string.catalog_platform_switch2);
            String versionText = packageVersion(entry);
            String details = versionText.isEmpty() ? platform : platform + " · " + versionText;
            addGameTile(entry.key, entry.displayName, details, activity.artwork(entry),
                () -> activity.selectSwitch2Game(entry), true);
        }
    }

    private void addGameTile(String key, String name, String detailsText, Bitmap cover, Runnable select, boolean switch2) {
        LinearLayout tile = wide ? column() : row();
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setContentDescription(name);
        tile.setPaddingRelative(dp(wide ? 5 : 8), dp(wide ? 5 : 7), dp(wide ? 5 : 10), dp(wide ? 3 : 7));
        tile.setBackground(controlBackground(colors.surface, 10, colors.outline, true));

        ImageView thumb = new ImageView(activity);
        thumb.setBackground(shape(colors.selection, 7, colors.outline, 0));
        thumb.setClipToOutline(true);
        thumb.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setCover(thumb, cover);
        TextView label = text(0, wide ? 12 : 14, colors.text, semibold);
        label.setText(name);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams size;
        if (wide) {
            tile.setGravity(Gravity.CENTER);
            View coverView = switch2 ? switch2CoverTile(thumb) : thumb;
            tile.addView(coverView, new LayoutParams(dp(124), dp(124)));
            label.setMaxLines(2);
            label.setGravity(Gravity.CENTER);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setIncludeFontPadding(false);
            tile.addView(label, new LayoutParams(MATCH_PARENT, label.getLineHeight() * 2 + dp(7)));
            size = new LayoutParams(dp(134), WRAP_CONTENT);
            if (covers.getChildCount() > 0) size.setMarginStart(dp(8));
        } else {
            tile.setMinimumHeight(dp(64));
            if (cover == null) thumb.setPadding(dp(9), dp(9), dp(9), dp(9));
            tile.addView(thumb, new LayoutParams(dp(48), dp(48)));
            LinearLayout details = column();
            details.addView(label, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            if (!detailsText.isEmpty()) {
                TextView rowVersion = text(0, 11, colors.muted, regular);
                rowVersion.setText(detailsText);
                rowVersion.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                append(details, rowVersion, 2);
            }
            LayoutParams detailsSize = new LayoutParams(0, WRAP_CONTENT, 1);
            detailsSize.setMarginStart(dp(11));
            tile.addView(details, detailsSize);
            size = new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            if (covers.getChildCount() > 0) size.topMargin = dp(6);
        }
        if (!detailsText.isEmpty() && (switch2 || !wide)) tile.setStateDescription(detailsText);
        tile.setOnClickListener(view -> select.run());
        tile.setOnLongClickListener(view -> {
            select.run();
            if (options.isEnabled()) options.performClick();
            return true;
        });
        covers.addView(tile, size);
        tiles.put(key, new GameTile(tile, cover, select));
    }

    private View switch2CoverTile(ImageView artwork) {
        FrameLayout frame = new FrameLayout(activity);
        frame.addView(artwork, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        TextView platform = text(R.string.catalog_platform_switch2, 10, colors.text, semibold);
        platform.setPadding(dp(5), 0, dp(5), 0);
        platform.setBackground(shape(colors.surface, 6, colors.outline, 1));
        platform.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.START);
        badge.setMarginStart(dp(3));
        badge.bottomMargin = dp(3);
        frame.addView(platform, badge);
        return frame;
    }

    private void setCover(ImageView image, Bitmap cover) {
        if (cover == null) {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setPadding(dp(16), dp(16), dp(16), dp(16));
            image.setImageTintList(ColorStateList.valueOf(colors.accent));
            image.setImageResource(R.drawable.s2_ic_gamepad);
        } else {
            image.setScaleType(cover.getWidth() * 4 > cover.getHeight() * 5
                ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            image.setPadding(0, 0, 0, 0);
            image.setImageTintList(null);
            image.setImageBitmap(cover);
        }
    }

    private void fitLandscapeCovers(int width, int height) {
        if (width <= 0 || covers.getChildCount() == 0) return;
        LinearLayout first = (LinearLayout) covers.getChildAt(0);
        int horizontalPadding = first.getPaddingLeft() + first.getPaddingRight();
        int reserved = first.getPaddingTop() + first.getPaddingBottom() + first.getChildAt(1).getLayoutParams().height;
        int preferredWidth = covers.getChildCount() > 1 ? (width - dp(8)) / 2 : width;
        int tileWidth = Math.min(width, Math.max(dp(104), Math.min(dp(134), preferredWidth)));
        int coverSize = Math.max(0, Math.min(Math.min(dp(124), tileWidth - horizontalPadding), height - reserved));
        boolean resized = false;
        for (int i = 0; i < covers.getChildCount(); i++) {
            LinearLayout tile = (LinearLayout) covers.getChildAt(i);
            View artwork = tile.getChildAt(0);
            ViewGroup.LayoutParams tileSize = tile.getLayoutParams();
            ViewGroup.LayoutParams artSize = artwork.getLayoutParams();
            if (tileSize.width == tileWidth && artSize.width == coverSize && artSize.height == coverSize) continue;
            tileSize.width = tileWidth;
            artSize.width = coverSize;
            artSize.height = coverSize;
            artwork.forceLayout();
            tile.forceLayout();
            resized = true;
        }
        if (resized) covers.forceLayout();
    }

    private void revealSelected(boolean animate) {
        if (rail == null) return;
        GameTile selected = tiles.get(selectedTitle);
        if (selected == null) return;
        View tile = selected.view;
        rail.post(() -> {
            if (!tile.isAttachedToWindow() || tiles.get(selectedTitle) != selected) return;
            int target = rail.getScrollX();
            if (tile.getLeft() < target) target = tile.getLeft();
            else if (tile.getRight() > target + rail.getWidth()) target = tile.getRight() - rail.getWidth();
            if (animate) rail.smoothScrollTo(target, 0);
            else rail.scrollTo(target, 0);
        });
    }

    boolean consoleLandscape() { return landscape; }

    boolean playFocusedCover() {
        View focus = activity.getCurrentFocus();
        for (Map.Entry<String, GameTile> entry : tiles.entrySet()) {
            GameTile tile = entry.getValue();
            if (focus == null ? !entry.getKey().equals(selectedTitle) : focus != tile.view) continue;
            if (!tile.view.isEnabled()) return false;
            tile.select.run();
            return primary.isEnabled() && primary.performClick();
        }
        return false;
    }

    void moveDockFocus(int direction) {
        View[] tabs = {dockHome, add, controllers, shellSettings, about};
        View focus = activity.getCurrentFocus();
        int current = 0;
        for (int i = 1; i < tabs.length; i++) if (tabs[i] == focus) current = i;
        int next = Math.max(0, Math.min(tabs.length - 1, current + direction));
        tabs[next].requestFocusFromTouch();
    }

    private View dockItem(LinearLayout dock, int iconResource, int label, boolean current) {
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(48));
        item.setPaddingRelative(dp(6), dp(4), dp(6), dp(4));
        item.setSelected(current);
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(activity.getString(label));
        item.setBackground(controlBackground(current ? colors.selection : Color.TRANSPARENT, 8,
            Color.TRANSPARENT, false));

        int tint = current ? colors.accent : colors.muted;
        ImageView emblem = new ImageView(activity);
        emblem.setImageDrawable(icon(iconResource, tint, 17));
        emblem.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(emblem, new LayoutParams(dp(18), dp(18)));
        TextView caption = text(label, 11, tint, current ? bold : semibold);
        caption.setMaxLines(2);
        caption.setIncludeFontPadding(false);
        caption.setGravity(Gravity.CENTER);
        caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        append(item, caption, 3);
        dock.addView(item, new LayoutParams(wide ? dp(80) : 0, WRAP_CONTENT, wide ? 0 : 1));
        return item;
    }

    private ImageButton iconButton(int resource, int label) {
        ImageButton button = new ImageButton(activity);
        button.setImageDrawable(icon(resource, colors.muted, 19));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setContentDescription(activity.getString(label));
        button.setTooltipText(activity.getString(label));
        button.setBackground(controlBackground(Color.TRANSPARENT, 8, Color.TRANSPARENT, false));
        button.setStateListAnimator(null);
        return button;
    }

    private Drawable icon(int resource, int tint, int size) {
        Drawable drawable = activity.getDrawable(resource).mutate();
        drawable.setTint(tint);
        drawable.setBounds(0, 0, dp(size), dp(size));
        return drawable;
    }

    private Button button(int label, boolean main) {
        Button action = new Button(activity);
        action.setText(label);
        action.setAllCaps(false);
        action.setSingleLine(false);
        action.setTextSize(14);
        action.setTypeface(bold);
        action.setMinimumWidth(dp(main ? 98 : 0));
        action.setMinWidth(dp(main ? 98 : 0));
        action.setMinimumHeight(dp(48));
        action.setMinHeight(dp(48));
        action.setIncludeFontPadding(false);
        action.setGravity(Gravity.CENTER);
        int fill = main ? colors.accent : colors.surface;
        int border = main ? colors.accent : colors.outline;
        action.setBackground(new InsetDrawable(controlBackground(fill, 8, border, false), 0, dp(4), 0, dp(4)));
        action.setPaddingRelative(dp(13), dp(7), dp(13), dp(7));
        action.setTextColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
            new int[]{colors.muted, main ? colors.onAccent : colors.text}));
        action.setStateListAnimator(null);
        return action;
    }

    private RippleDrawable controlBackground(int fill, int radius, int border, boolean selectable) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(colors.surface, radius, border, 1));
        states.addState(new int[]{android.R.attr.state_focused},
            shape(fill, radius, fill == colors.accent ? colors.onAccent : colors.accent, 2));
        if (selectable) {
            states.addState(new int[]{android.R.attr.state_selected}, shape(colors.selection, radius, colors.accent, 1));
        }
        states.addState(new int[0], shape(fill, radius, border, 1));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), states,
            shape(Color.WHITE, radius, Color.TRANSPARENT, 0));
    }

    private GradientDrawable shape(int fill, int radius, int border, int width) {
        GradientDrawable plate = new GradientDrawable();
        plate.setColor(fill);
        plate.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT && width > 0) plate.setStroke(dp(width), border);
        return plate;
    }

    private TextView text(int label, int size, int color, Typeface face) {
        TextView view = new TextView(activity);
        if (label != 0) view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(face);
        return view;
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(activity);
        line.setOrientation(HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        return line;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(VERTICAL);
        return column;
    }

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setBackground(shape(colors.surface, 14, colors.outline, 1));
        return panel;
    }

    private void append(LinearLayout parent, View child, int margin) {
        LayoutParams size = new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        size.topMargin = dp(margin);
        parent.addView(child, size);
    }

    private int dp(int value) { return activity.dp(value); }
}

