package org.nx2a.shell;

import android.app.Dialog;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

final class SettingsPage {
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final int[] CHECKED = {android.R.attr.state_checked};
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] DEFAULT = {};

    private final ShellActivity activity;
    private final LauncherColors colors;
    private final Dialog dialog;
    private final FrameLayout root;
    private final LinearLayout column;
    private final LinearLayout body;
    private final LinearLayout paneColumn;
    private final LinearLayout pane;
    private final ScrollView paneScroll;
    private final Typeface bodyFont;
    private final Typeface controlFont;
    private final Typeface headingFont;
    private final boolean light;
    private final CharSequence heading;
    private final List<Category> categories = new ArrayList<>();
    private final List<TextView> categoryButtons = new ArrayList<>();
    private final List<Runnable> responsiveLayouts = new ArrayList<>();
    private boolean landscape, wide, compact;
    private LinearLayout content;
    private LinearLayout categoryPanel;
    private LinearLayout categoryRail;
    private ScrollView categoryScroll;
    private LinearLayout header;
    private TextView headerContext;
    private TextView headerTitle;
    private TextView paneHeading;
    private ImageView headerMark;
    private int requestedCategory;
    private int activeCategory = -1;
    private LinearLayout group;
    private LinearLayout footer;
    private Button footerButton;
    private ImageView cover;
    private boolean rawGamepadInput;
    private Predicate<MotionEvent> motionListener;

    SettingsPage(ShellActivity activity, int heading) {
        this(activity, activity.getText(heading));
    }

    SettingsPage(ShellActivity activity, CharSequence heading) {
        this.activity = activity;
        this.heading = heading;
        colors = activity.launcherColors();
        light = colors.background == activity.getColor(R.color.launcher_light_background);
        setLayoutMode(activity.getResources().getConfiguration());
        Typeface family = Typeface.SANS_SERIF;
        bodyFont = Typeface.create(family, 450, false);
        controlFont = Typeface.create(family, 600, false);
        headingFont = Typeface.create(family, 700, false);

        dialog = new Dialog(activity, light ? R.style.LibraryTheme : R.style.DarkLibraryTheme) {
            @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
                if (motionListener != null && motionListener.test(event)) return true;
                return super.dispatchGenericMotionEvent(event);
            }
            @Override public void onBackPressed() { SettingsPage.this.back(); }

            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (!rawGamepadInput && event.isFromSource(InputDevice.SOURCE_GAMEPAD)) {
                    KeyEvent button = LauncherEffects.labelGamepad(activity, event);
                    if (button.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A) {
                        super.dispatchKeyEvent(LauncherEffects.withKeyCode(button, KeyEvent.KEYCODE_DPAD_CENTER));
                        return true;
                    }
                    if (button.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B) {
                        if (button.getAction() == KeyEvent.ACTION_UP && !button.isCanceled()) SettingsPage.this.back();
                        return true;
                    }
                }
                return super.dispatchKeyEvent(event);
            }

            @Override public void onWindowFocusChanged(boolean focused) {
                super.onWindowFocusChanged(focused);
                if (focused) updateBars();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);

        root = new FrameLayout(activity);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            applyInsets(insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()));
            return insets;
        });
        column = new LinearLayout(activity) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(View.MeasureSpec.getSize(widthSpec), dp(wide && !categories.isEmpty() ? 1200 : 616));
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        heightSpec);
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL));
        addHeader();

        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.TOP);
        body.setBaselineAligned(false);
        column.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1));
        paneColumn = newColumn();
        body.addView(paneColumn, new LinearLayout.LayoutParams(0, MATCH, 1));
        paneScroll = new ScrollView(activity);
        paneScroll.setFillViewport(true);
        paneScroll.setVerticalScrollBarEnabled(false);
        paneColumn.addView(paneScroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        pane = newColumn();
        pane.setPadding(dp(compact ? 16 : 20), dp(compact ? 12 : 16), dp(compact ? 16 : 20), dp(compact ? 14 : 24));
        paneScroll.addView(pane, new ScrollView.LayoutParams(MATCH, WRAP));
        content = pane;
        root.setBackgroundColor(colors.background);
        dialog.setContentView(root);

        Window window = dialog.getWindow();
        window.setDecorFitsSystemWindows(false);
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setNavigationBarContrastEnforced(false);
        window.setStatusBarContrastEnforced(false);
        window.setWindowAnimations(0);
        window.setLayout(MATCH, MATCH);
    }

    void show() {
        if (!categories.isEmpty() && categoryPanel == null) buildCategories();
        dialog.show();
        dialog.getWindow().setLayout(MATCH, MATCH);
        updateBars();
    }

    private void updateBars() {
        WindowInsetsController controller = dialog.getWindow().getInsetsController();
        if (controller != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(light ? mask : 0, mask);
            if (landscape) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            } else controller.show(WindowInsets.Type.systemBars());
        }
    }

    private void setLayoutMode(Configuration configuration) {
        landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
        wide = configuration.screenWidthDp >= 600;
        compact = wide && configuration.screenHeightDp < 560;
    }

    private void applyInsets(Insets safe) {
        int side = wide && !categories.isEmpty() ? dp(20) : 0;
        int vertical = wide && !categories.isEmpty() ? dp(compact ? 6 : 12) : 0;
        int left = landscape ? Math.max(safe.left, safe.right) : safe.left;
        int right = landscape ? left : safe.right;
        root.setPadding(left + side, safe.top + vertical, right + side, safe.bottom + vertical);
        if (categoryScroll != null) {
            int width = activity.getWindowManager().getCurrentWindowMetrics().getBounds().width();
            int available = width - left - right - 2 * side;
            int railSize = wide ? railWidth(Math.min(dp(1200), available)) : MATCH;
            android.view.ViewGroup.LayoutParams params = categoryScroll.getLayoutParams();
            if (params.width != railSize) {
                params.width = railSize;
                categoryScroll.setLayoutParams(params);
            }
        }
    }

    void onConfigurationChanged(Configuration configuration) {
        setLayoutMode(configuration);
        int scrollY = paneScroll.getScrollY();
        layoutHeader();
        layoutPane();
        if (categoryPanel != null) {
            layoutCategories();
            if (wide && activeCategory < 0) selectCategory(0);
            else updateCategoryPresentation();
        }
        for (Runnable layout : responsiveLayouts) layout.run();
        root.requestApplyInsets();
        if (root.hasWindowFocus()) updateBars();
        if (scrollY > 0) paneScroll.post(() -> paneScroll.scrollTo(0, scrollY));
    }

    void dismiss() {
        dialog.dismiss();
    }

    boolean isShowing() {
        return dialog.isShowing();
    }

    boolean compactGameControls() {
        android.content.res.Configuration configuration = activity.getResources().getConfiguration();
        return compact && configuration.screenWidthDp >= 720 && configuration.fontScale <= 1.2f;
    }

    void setOnDismissListener(Runnable action) {
        dialog.setOnDismissListener(ignored -> action.run());
    }

    void setOnKeyListener(DialogInterface.OnKeyListener listener) {
        rawGamepadInput = listener != null;
        dialog.setOnKeyListener(listener);
    }

    void setOnGenericMotionListener(Predicate<MotionEvent> listener) {
        motionListener = listener;
    }

    void category(int label, int icon) {
        category(label, icon, true);
    }

    void category(int label, int icon, boolean showPaneHeading) {
        content = newColumn();
        group = null;
        categories.add(new Category(label, icon == 0 ? R.drawable.s2_ic_settings : icon, content, showPaneHeading));
    }

    void startCategory(int label) {
        requestedCategory = label;
        if (categoryPanel == null) return;
        for (int i = 0; i < categories.size(); i++) {
            if (categories.get(i).label == label) {
                if (activeCategory != i) selectCategory(i);
                return;
            }
        }
    }

    private void buildCategories() {
        categoryPanel = newColumn();
        paneHeading = text(compact ? 20 : 24, colors.text, headingFont);
        paneHeading.setLetterSpacing(-0.015f);
        paneHeading.setAccessibilityHeading(true);
        categoryPanel.addView(paneHeading, new LinearLayout.LayoutParams(MATCH, WRAP));
        pane.addView(categoryPanel, new LinearLayout.LayoutParams(MATCH, WRAP));
        categoryScroll = new ScrollView(activity);
        categoryScroll.setVerticalScrollBarEnabled(false);
        categoryRail = newColumn();
        categoryRail.setBackground(shape(colors.surface, 10, colors.outline));
        categoryScroll.addView(categoryRail, new ScrollView.LayoutParams(MATCH, WRAP));
        body.addView(categoryScroll, 0, new LinearLayout.LayoutParams(MATCH, MATCH));

        int initial = wide ? 0 : -1;
        for (int i = 0; i < categories.size(); i++) {
            Category category = categories.get(i);
            if (requestedCategory == category.label) initial = i;
            final int index = i;
            Button row = button(category.label);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMaxLines(2);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setOnClickListener(view -> {
                if (activeCategory == index) return;
                activity.playSettingsFocusSound();
                selectCategory(index);
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(MATCH, WRAP);
            if (i > 0) size.topMargin = dp(2);
            categoryRail.addView(row, size);
            categoryButtons.add(row);
        }
        layoutPane();
        layoutCategories();
        selectCategory(initial);
    }

    private void layoutPane() {
        boolean hasRail = wide && categoryPanel != null;
        int side = dp(compact ? 16 : 20);
        if (hasRail) pane.setPadding(0, 0, dp(2), dp(12));
        else pane.setPadding(side, dp(compact ? 12 : 16), side, dp(compact ? 14 : 24));
        LinearLayout.LayoutParams paneSize = (LinearLayout.LayoutParams) paneColumn.getLayoutParams();
        paneSize.setMarginStart(hasRail ? dp(compact ? 18 : 24) : 0);
        paneColumn.setLayoutParams(paneSize);
        LinearLayout.LayoutParams bodySize = (LinearLayout.LayoutParams) body.getLayoutParams();
        bodySize.topMargin = hasRail ? dp(compact ? 10 : 16) : 0;
        body.setLayoutParams(bodySize);
        headerMark.setVisibility(hasRail ? View.VISIBLE : View.GONE);
        placeFooter();
    }

    private void layoutCategories() {
        int inset = dp(compact ? 6 : 8);
        categoryRail.setPadding(inset, inset, inset, inset);
        categoryScroll.setPadding(wide ? 0 : dp(20), wide ? 0 : dp(14),
            wide ? 0 : dp(20), wide ? 0 : dp(20));
        for (TextView row : categoryButtons) {
            row.setMinimumHeight(dp(compact ? 48 : 52));
            row.setTextSize(compact ? 14 : 15);
            row.setPaddingRelative(dp(compact ? 12 : 16), dp(4), dp(10), dp(4));
            row.setCompoundDrawablePadding(dp(compact ? 10 : 12));
        }
        WindowInsets insets = root.getRootWindowInsets();
        applyInsets(insets == null ? Insets.NONE :
            insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()));
    }

    private int railWidth(int safeWidth) {
        float scale = activity.getResources().getConfiguration().fontScale;
        int max = compact ? scale > 1.15f ? 212 : 184 : 248;
        return Math.max(dp(compact ? 156 : 184), Math.min(dp(max), Math.round(safeWidth * 0.22f)));
    }

    private void selectCategory(int index) {
        if (activeCategory >= 0) categoryPanel.removeView(categories.get(activeCategory).rows);
        activeCategory = index;
        if (index >= 0) {
            categoryPanel.addView(categories.get(index).rows, new LinearLayout.LayoutParams(MATCH, WRAP));
            paneScroll.scrollTo(0, 0);
        }
        updateCategoryPresentation();
    }

    private void updateCategoryPresentation() {
        Category selected = activeCategory < 0 ? null : categories.get(activeCategory);
        paneColumn.setVisibility(selected == null ? View.GONE : View.VISIBLE);
        categoryScroll.setVisibility(wide || selected == null ? View.VISIBLE : View.GONE);
        boolean categoryDetail = !wide && selected != null;
        headerContext.setVisibility(categoryDetail ? View.VISIBLE : View.GONE);
        headerTitle.setText(categoryDetail ? activity.getText(selected.label) : heading);
        boolean showHeading = wide && selected != null && (selected.showPaneHeading || !compactGameControls());
        paneHeading.setVisibility(showHeading ? View.VISIBLE : View.GONE);
        if (showHeading) paneHeading.setText(selected.label);
        paneHeading.setTextSize(compact ? 20 : 24);
        paneHeading.setPadding(0, 0, 0, dp(compact ? 8 : 12));
        for (int i = 0; i < categories.size(); i++) styleCategory(i, i == activeCategory);
        if (wide && activeCategory >= 0) {
            View row = categoryButtons.get(activeCategory);
            row.post(() -> {
                int bottom = row.getBottom();
                if (bottom > categoryScroll.getScrollY() + categoryScroll.getHeight()) {
                    categoryScroll.smoothScrollTo(0, bottom - categoryScroll.getHeight() + dp(6));
                }
            });
        }
    }

    private void styleCategory(int index, boolean selected) {
        TextView row = categoryButtons.get(index);
        int foreground = selected ? colors.accent : colors.text;
        row.setSelected(selected);
        row.setTextColor(foreground);
        row.setTypeface(controlFont);
        StateListDrawable fill = new StateListDrawable();
        int background = selected ? colors.selection : Color.TRANSPARENT;
        fill.addState(FOCUSED, shape(colors.selection, 7, colors.accent));
        fill.addState(DEFAULT, shape(background, 7, Color.TRANSPARENT));
        row.setBackground(pressable(fill, 7, foreground));
        Drawable icon = activity.getDrawable(categories.get(index).icon).mutate();
        int size = dp(compact ? 18 : 20);
        icon.setBounds(0, 0, size, size);
        icon.setTint(selected ? colors.accent : colors.muted);
        row.setCompoundDrawablesRelative(icon, null, null, null);
    }

    private void back() {
        if (!wide && activeCategory >= 0) selectCategory(-1);
        else dismiss();
    }

    void footer(int label, Runnable onClick) {
        resetFooter();
        Button button = button(label);
        button.setTextColor(colors.onAccent);
        button.setGravity(Gravity.CENTER);
        button.setBackground(pressable(shape(colors.accent, 8, Color.TRANSPARENT), 8,
                colors.onAccent));
        button.setOnClickListener(view -> onClick.run());
        footer.addView(button);
        footerButton = button;
        placeFooter();
    }

    void confirmation(CharSequence message, int confirmLabel, Runnable proceed) {
        if (message != null && message.length() != 0) {
            TextView detail = text(16, colors.text, bodyFont);
            detail.setText(message);
            detail.setLineSpacing(dp(4), 1);
            detail.setPadding(dp(18), dp(16), dp(18), dp(18));
            item(detail);
        }

        resetFooter();
        LinearLayout actions = new LinearLayout(activity);
        boolean stack = activity.getResources().getConfiguration().fontScale > 1.3f;
        actions.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        actions.setPadding(dp(20), dp(12), dp(20), dp(12));
        addConfirmationButton(actions, android.R.string.cancel, colors.text, colors.outline, stack, this::dismiss);
        addConfirmationButton(actions, confirmLabel, colors.destructive, colors.destructive, stack, () -> {
            dismiss();
            proceed.run();
        });
        footer.addView(actions, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void addConfirmationButton(LinearLayout actions, int label, int tint, int outline, boolean stack,
                                       Runnable onClick) {
        Button action = button(label);
        action.setTextColor(tint);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(10), dp(10), dp(10), dp(10));
        action.setBackground(pressable(shape(colors.surface, 8, outline), 8, tint));
        action.setOnClickListener(view -> onClick.run());
        LinearLayout.LayoutParams params = stack ? new LinearLayout.LayoutParams(MATCH, WRAP)
                : new LinearLayout.LayoutParams(0, MATCH, 1);
        if (actions.getChildCount() != 0) {
            if (stack) params.topMargin = dp(8);
            else params.setMarginStart(dp(8));
        }
        actions.addView(action, params);
    }

    private void resetFooter() {
        if (footer != null) ((LinearLayout) footer.getParent()).removeView(footer);
        footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.VERTICAL);
        footerButton = null;
        addDivider(footer);
        placeFooter();
    }

    private void placeFooter() {
        if (footer == null) return;
        LinearLayout host = wide && categoryPanel != null ? paneColumn : column;
        if (footer.getParent() != host) {
            if (footer.getParent() instanceof LinearLayout) ((LinearLayout) footer.getParent()).removeView(footer);
            host.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        if (footerButton != null) {
            int vertical = dp(compact ? 8 : 12);
            footerButton.setPadding(dp(16), vertical, dp(16), vertical);
            footerButton.setMinimumWidth(dp(wide ? 144 : 0));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(wide ? WRAP : MATCH, WRAP, Gravity.END);
            params.setMarginStart(dp(wide ? 0 : 20));
            params.setMarginEnd(dp(wide ? 2 : 20));
            params.topMargin = vertical;
            params.bottomMargin = vertical;
            footerButton.setLayoutParams(params);
        }
    }

    void intro(String title, String description, Bitmap artwork) {
        intro(title, description, artwork, false);
    }

    void intro(String title, String description, Bitmap artwork, boolean adaptIdentity) {
        group = null;
        LinearLayout summary = new LinearLayout(activity);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setBackground(shape(colors.surface, 12, colors.outline));
        cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(shape(colors.surface, 8, Color.TRANSPARENT));
        cover.setClipToOutline(true);
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ImageView summaryCover = cover;
        summary.addView(summaryCover, new LinearLayout.LayoutParams(WRAP, WRAP));
        updateArtwork(artwork);
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(18, colors.text, headingFont);
        name.setText(title);
        labels.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView details = description == null || description.isEmpty() ? null : text(13, colors.muted, bodyFont);
        if (details != null) {
            details.setText(description);
            labels.addView(details, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        summary.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
        content.addView(summary, new LinearLayout.LayoutParams(MATCH, WRAP));
        responsiveLayout(() -> {
            boolean compactIdentity = adaptIdentity && compactGameControls();
            int padding = dp(compactIdentity ? 6 : compact ? 8 : 16);
            summary.setPadding(dp(compactIdentity ? 12 : 16), padding, dp(16), padding);
            int coverSize = dp(compactIdentity ? 34 : compact ? 44 : 58);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(coverSize, coverSize);
            size.setMarginEnd(dp(compactIdentity ? 10 : 14));
            summaryCover.setLayoutParams(size);
            name.setTextSize(compactIdentity ? 15 : compact ? 16 : 18);
            if (details != null) {
                details.setTextSize(compactIdentity ? 12 : 13);
                LinearLayout.LayoutParams detailSize = new LinearLayout.LayoutParams(MATCH, WRAP);
                detailSize.topMargin = dp(compactIdentity ? 1 : 4);
                details.setLayoutParams(detailSize);
            }
            LinearLayout.LayoutParams summarySize = new LinearLayout.LayoutParams(MATCH, WRAP);
            summarySize.bottomMargin = dp(compact ? 8 : wide ? 10 : 12);
            summary.setLayoutParams(summarySize);
        });
    }

    void updateArtwork(Bitmap artwork) {
        if (cover == null) return;
        cover.setImageBitmap(artwork);
        cover.setVisibility(artwork == null ? View.GONE : View.VISIBLE);
    }

    void section(int label) {
        section(activity.getText(label));
    }

    void section(CharSequence label) {
        TextView heading = text(compact ? 13 : 14, colors.text, headingFont);
        heading.setText(label);
        heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.setMargins(dp(4), spaceAfterPrevious(compact ? 12 : 20), dp(4), dp(compact ? 6 : 8));
        content.addView(heading, params);
        group = null;
    }

    Switch toggle(int label, boolean value) {
        return toggle(activity.getText(label), value);
    }

    Switch toggle(CharSequence label, boolean value) {
        Switch control = new Switch(activity);
        control.setText(label);
        control.setTextSize(compact ? 14 : 15);
        control.setTextColor(new ColorStateList(new int[][] {DISABLED, DEFAULT},
                new int[] {colors.muted, colors.text}));
        control.setTypeface(controlFont);
        control.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        control.setMinimumHeight(dp(compact ? 48 : 54));
        control.setPaddingRelative(dp(14), dp(compact ? 7 : 9), dp(14), dp(compact ? 7 : 9));
        control.setSwitchPadding(dp(12));
        control.setShowText(false);
        control.setSplitTrack(false);
        control.setThumbDrawable(activity.getDrawable(R.drawable.settings_switch_thumb));
        control.setThumbTintList(new ColorStateList(new int[][] {DISABLED, DEFAULT},
                new int[] {colors.muted, colors.onAccent}));
        control.setTrackTintList(null);
        GradientDrawable onTrack = sizedShape(colors.accent, 16, 64, 32);
        GradientDrawable offTrack = sizedShape(colors.muted, 16, 64, 32);
        // Keep track padding at zero so Switch hit-tests the circle where it draws it.
        control.setTrackDrawable(checkedDrawable(onTrack, offTrack));
        control.setSwitchMinWidth(dp(64));
        control.setChecked(value);
        control.setBackground(rowBackground());
        item(control);
        return control;
    }

    void themePreviews(int selected, Bitmap[] covers, IntConsumer change) {
        LinearLayout panel = newColumn();
        panel.setPadding(dp(14), dp(10), dp(14), dp(compact ? 10 : 14));
        TextView title = text(compact ? 14 : 15, colors.text, controlFont);
        title.setText(R.string.launcher_theme);
        panel.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        LinearLayout row = new LinearLayout(activity);
        LinearLayout.LayoutParams rowSize = new LinearLayout.LayoutParams(MATCH, WRAP);
        rowSize.topMargin = dp(compact ? 6 : 12);
        panel.addView(row, rowSize);
        CharSequence[] names = activity.getResources().getTextArray(R.array.s2_global_themes);
        for (int mode = 0; mode < names.length; mode++) {
            final int choice = mode;
            LinearLayout column = newColumn();
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            ThemePreview preview = new ThemePreview(activity, mode, compact);
            preview.setSelected(mode == selected);
            preview.setContentDescription(names[mode]);
            preview.setOnClickListener(view -> { if (choice != selected) change.accept(choice); });
            for (int i = 0; i < covers.length; i++) preview.cover(i, covers[i]);
            column.addView(preview, new LinearLayout.LayoutParams(MATCH, WRAP));
            TextView label = text(compact ? 13 : 14, mode == selected ? colors.accent : colors.text, controlFont);
            label.setText(names[mode]);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setOnClickListener(view -> preview.performClick());
            label.setFocusable(false);
            column.addView(label, new LinearLayout.LayoutParams(MATCH, WRAP));
            LinearLayout.LayoutParams tileSize = new LinearLayout.LayoutParams(0, WRAP, 1);
            if (mode > 0) tileSize.setMarginStart(dp(compact ? 8 : 10));
            row.addView(column, tileSize);
            responsiveLayout(() -> preview.setCompact(compact));
        }
        item(panel);
    }

    Choice choice(int label, int labelsArray, int index) {
        return choice(label, labelsArray, index, false);
    }

    Choice choice(int label, int labelsArray, int index, boolean adaptLabel) {
        LinearLayout field = new LinearLayout(activity);
        TextView name = text(compact ? 14 : 15, colors.text, controlFont);
        name.setText(label);
        name.setId(View.generateViewId());
        field.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));

        CharSequence[] labels = activity.getResources().getTextArray(labelsArray);
        RadioGroup options = new RadioGroup(activity);
        options.setAccessibilityHeading(false);
        options.setId(View.generateViewId());
        name.setLabelFor(options.getId());
        int[] ids = new int[labels.length];
        for (int i = 0; i < labels.length; i++) {
            RadioButton option = new RadioButton(activity);
            ids[i] = View.generateViewId();
            option.setId(ids[i]);
            option.setButtonDrawable((Drawable) null);
            option.setMinWidth(0);
            option.setMinimumHeight(dp(48));
            option.setGravity(Gravity.CENTER);
            option.setText(labels[i]);
            option.setAllCaps(false);
            option.setTextColor(new ColorStateList(new int[][] {CHECKED, DEFAULT},
                    new int[] {colors.accent, colors.muted}));
            option.setTypeface(controlFont);
            option.setBackground(choiceBackground());
            options.addView(option, new RadioGroup.LayoutParams(MATCH, WRAP));
        }
        if (ids.length > 0) options.check(ids[Math.max(0, Math.min(index, ids.length - 1))]);
        field.addView(options, new LinearLayout.LayoutParams(MATCH, WRAP));
        item(field);
        responsiveLayout(() -> layoutChoice(field, name, options, adaptLabel));
        return new Choice(options, ids);
    }

    private void layoutChoice(LinearLayout field, TextView name, RadioGroup options, boolean adaptLabel) {
        boolean inlineLabel = adaptLabel && compactGameControls();
        field.setOrientation(inlineLabel ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        field.setGravity(inlineLabel ? Gravity.CENTER_VERTICAL : Gravity.START | Gravity.TOP);
        field.setPadding(dp(inlineLabel ? 12 : 16), dp(inlineLabel ? 6 : compact ? 8 : 12),
            dp(inlineLabel ? 12 : 16), dp(inlineLabel ? 6 : compact ? 9 : 14));
        name.setTextSize(compact ? 14 : 15);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(inlineLabel ? dp(112) : MATCH, WRAP);
        if (inlineLabel) nameParams.setMarginEnd(dp(12));
        name.setLayoutParams(nameParams);
        LinearLayout.LayoutParams optionParams = inlineLabel ? new LinearLayout.LayoutParams(0, WRAP, 1)
            : new LinearLayout.LayoutParams(MATCH, WRAP);
        if (!inlineLabel) optionParams.topMargin = dp(compact ? 5 : 8);
        options.setLayoutParams(optionParams);
        boolean stack = activity.getResources().getConfiguration().fontScale > 1.2f;
        boolean dense = !stack && options.getChildCount() >= 5;
        options.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (int i = 0; i < options.getChildCount(); i++) {
            RadioButton option = (RadioButton) options.getChildAt(i);
            option.setTextSize(compact ? 13 : 14);
            int side = dp(dense ? 3 : 6);
            option.setPadding(side, dp(7), side, dp(7));
            RadioGroup.LayoutParams params = stack
                ? new RadioGroup.LayoutParams(MATCH, WRAP)
                : new RadioGroup.LayoutParams(0, MATCH, 1);
            if (i > 0) {
                if (stack) params.topMargin = dp(6);
                else params.setMarginStart(dp(dense ? 4 : 6));
            }
            option.setLayoutParams(params);
        }
    }

    private void responsiveLayout(Runnable layout) {
        layout.run();
        responsiveLayouts.add(layout);
    }

    TextView action(int label, boolean enabled, Runnable action) {
        return action(activity.getText(label), enabled, action);
    }

    TextView action(CharSequence label, boolean enabled, Runnable action) {
        TextView row = link(label, enabled, action);
        item(row);
        return row;
    }

    TextView link(CharSequence label, boolean enabled, Runnable action) {
        Button row = actionRow(label, colors.text);
        Drawable arrow = activity.getDrawable(R.drawable.settings_forward).mutate();
        arrow.setTintList(new ColorStateList(new int[][] {DISABLED, DEFAULT},
                new int[] {colors.outline, colors.muted}));
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null);
        row.setCompoundDrawablePadding(dp(12));
        row.setEnabled(enabled);
        if (action != null) row.setOnClickListener(view -> action.run());
        return row;
    }

    void note(int label) {
        note(activity.getText(label));
    }

    TextView note(CharSequence label) {
        // Notes are read between groups or at the foot of the page.
        group = null;
        TextView note = text(13, colors.muted, bodyFont);
        note.setText(label);
        note.setLineSpacing(dp(2), 1);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.setMargins(dp(4), followsSection() ? 0 : spaceAfterPrevious(compact ? 8 : 12), dp(4), 0);
        content.addView(note, params);
        return note;
    }

    void illustration(GuideIllustration view) {
        group = null;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.setMargins(dp(4), dp(8), dp(4), dp(8));
        content.addView(view, params);
    }

    android.widget.ProgressBar progressBar() {
        group = null;
        android.widget.ProgressBar bar = new android.widget.ProgressBar(activity, null,
            android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(colors.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(colors.outline));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(12));
        params.setMargins(dp(4), followsSection() ? 0 : spaceAfterPrevious(6), dp(4), 0);
        content.addView(bar, params);
        return bar;
    }

    TextView destructive(int label, Runnable action) {
        Button row = actionRow(activity.getText(label), colors.destructive);
        item(row);
        if (action != null) row.setOnClickListener(view -> action.run());
        return row;
    }

    private void addHeader() {
        header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageButton back = new ImageButton(activity);
        back.setImageResource(R.drawable.settings_back);
        back.setImageTintList(ColorStateList.valueOf(colors.text));
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setBackground(pressable(shape(colors.surface, 8, colors.outline), 8, colors.text));
        back.setContentDescription(activity.getText(R.string.settings_back));
        back.setOnClickListener(view -> back());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        backParams.setMarginEnd(dp(12));
        header.addView(back, backParams);

        LinearLayout headerLabels = newColumn();
        headerContext = text(11, colors.muted, controlFont);
        headerContext.setText(heading);
        headerContext.setMaxLines(1);
        headerContext.setEllipsize(TextUtils.TruncateAt.END);
        headerContext.setVisibility(View.GONE);
        headerLabels.addView(headerContext, new LinearLayout.LayoutParams(MATCH, WRAP));
        headerTitle = text(compact ? 18 : 22, colors.text, headingFont);
        headerTitle.setText(heading);
        headerTitle.setLetterSpacing(-0.015f);
        headerTitle.setAccessibilityHeading(true);
        headerLabels.addView(headerTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        header.addView(headerLabels, new LinearLayout.LayoutParams(0, WRAP, 1));
        headerMark = new ImageView(activity);
        headerMark.setImageResource(R.drawable.ns2_mark);
        headerMark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        headerMark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerMark.setVisibility(View.GONE);
        header.addView(headerMark, new LinearLayout.LayoutParams(dp(27), dp(27)));
        column.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));
        addDivider(column);
        layoutHeader();
    }

    private void layoutHeader() {
        header.setMinimumHeight(dp(compact ? 48 : 64));
        header.setPaddingRelative(dp(compact ? 0 : 16), dp(compact ? 0 : 8), dp(compact ? 4 : 20), dp(compact ? 0 : 8));
        headerTitle.setTextSize(compact ? 18 : 22);
    }

    private void startGroup() {
        group = new LinearLayout(activity);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(shape(colors.surface, 10, colors.outline));
        group.setClipToOutline(true);
        int stroke = dp(1);
        group.setPadding(stroke, stroke, stroke, stroke);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = followsSection() ? 0 : spaceAfterPrevious(compact ? 6 : 10);
        content.addView(group, params);
    }

    private View previousItem() {
        int count = content.getChildCount();
        return count == 0 ? null : content.getChildAt(count - 1);
    }

    private boolean followsSection() {
        View previous = previousItem();
        return previous != null && previous.isAccessibilityHeading();
    }

    private int spaceAfterPrevious(int gap) {
        View previous = previousItem();
        if (previous == null) return 0;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) previous.getLayoutParams();
        return Math.max(0, dp(gap) - params.bottomMargin);
    }

    void standalone(View view) {
        group = null;
        content.addView(view, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    void item(View row) {
        if (group == null) startGroup();
        if (group.getChildCount() > 0) {
            View divider = new View(activity);
            divider.setBackgroundColor(colors.outline);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(1));
            params.setMarginStart(dp(14));
            params.setMarginEnd(dp(14));
            group.addView(divider, params);
        }
        group.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void addDivider(LinearLayout parent) {
        View divider = new View(activity);
        divider.setBackgroundColor(colors.outline);
        parent.addView(divider, new LinearLayout.LayoutParams(MATCH, dp(1)));
    }

    private TextView text(int size, int color, Typeface typeface) {
        TextView text = new TextView(activity);
        text.setTextSize(size);
        text.setTypeface(typeface);
        text.setTextColor(color);
        return text;
    }

    private Button button(int label) {
        return button(activity.getText(label));
    }

    private Button button(CharSequence label) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(compact ? 14 : 15);
        button.setLetterSpacing(0);
        button.setTypeface(controlFont);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setMinimumHeight(dp(compact ? 48 : 52));
        button.setStateListAnimator(null);
        return button;
    }

    private Button actionRow(CharSequence label, int color) {
        Button row = button(label);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setPaddingRelative(dp(14), dp(compact ? 8 : 11), dp(14), dp(compact ? 8 : 11));
        row.setTextColor(new ColorStateList(new int[][] {DISABLED, DEFAULT},
                new int[] {colors.muted, color}));
        row.setBackground(rowBackground());
        return row;
    }

    private RippleDrawable rowBackground() {
        StateListDrawable fill = new StateListDrawable();
        fill.addState(FOCUSED, shape(colors.selection, 0, colors.accent));
        fill.addState(DEFAULT, shape(Color.TRANSPARENT, 0, Color.TRANSPARENT));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), fill,
                shape(Color.WHITE, 0, Color.TRANSPARENT));
    }

    private RippleDrawable choiceBackground() {
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[] {android.R.attr.state_checked, android.R.attr.state_focused},
                shape(colors.selection, 7, colors.text));
        fill.addState(FOCUSED, shape(colors.surface, 7, colors.accent));
        fill.addState(CHECKED, shape(colors.selection, 7, colors.accent));
        fill.addState(DEFAULT, shape(colors.surface, 7, colors.outline));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), fill,
                shape(Color.WHITE, 7, Color.TRANSPARENT));
    }

    private RippleDrawable pressable(Drawable fill, int radius, int feedbackColor) {
        ColorStateList feedback = new ColorStateList(new int[][] {FOCUSED, DEFAULT},
                new int[] {(feedbackColor & 0x00ffffff) | 0x44000000,
                        (feedbackColor & 0x00ffffff) | 0x28000000});
        return new RippleDrawable(feedback, fill, shape(Color.WHITE, radius, Color.TRANSPARENT));
    }

    private StateListDrawable checkedDrawable(Drawable checked, Drawable unchecked) {
        StateListDrawable drawable = new StateListDrawable();
        drawable.addState(DISABLED, sizedShape(colors.outline, 16, 64, 32));
        drawable.addState(CHECKED, checked);
        drawable.addState(DEFAULT, unchecked);
        return drawable;
    }

    private GradientDrawable sizedShape(int color, int radius, int width, int height) {
        GradientDrawable drawable = shape(color, radius, Color.TRANSPARENT);
        drawable.setSize(dp(width), dp(height));
        return drawable;
    }

    private GradientDrawable shape(int color, int radius, int outline) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (outline != Color.TRANSPARENT) drawable.setStroke(dp(1), outline);
        return drawable;
    }

    private int dp(int value) {
        return activity.dp(value);
    }

    private LinearLayout newColumn() {
        LinearLayout result = new LinearLayout(activity);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private static final class Category {
        final int label, icon;
        final LinearLayout rows;
        final boolean showPaneHeading;

        Category(int label, int icon, LinearLayout rows, boolean showPaneHeading) {
            this.label = label;
            this.icon = icon;
            this.rows = rows;
            this.showPaneHeading = showPaneHeading;
        }
    }

    static final class Choice {
        private final RadioGroup options;
        private final int[] ids;

        Choice(RadioGroup options, int[] ids) {
            this.options = options;
            this.ids = ids;
        }

        int selected() {
            int checked = options.getCheckedRadioButtonId();
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] == checked) return i;
            }
            return 0;
        }

        void onChanged(IntConsumer listener) {
            options.setOnCheckedChangeListener((group, id) -> listener.accept(selected()));
        }

        void select(int index) {
            options.check(ids[index]);
        }
    }
}
