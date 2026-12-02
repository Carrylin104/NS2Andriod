package org.nx2a.shell;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Compact controls for the paused game. Every action is backed by the running host. */
final class GameQuickPanel extends Dialog {
    static final int RESUME = 1, LAYOUT = 2, ADVANCED = 3, FPS = 4, PAD = 5, RUMBLE = 6, SR = 7, QUIT = 8;
    private static final int FPS_ON = 1, PAD_ON = 2, RUMBLE_ON = 4, SR_ON = 8;
    private static final int[] TABS = {R.string.quick_picture, R.string.quick_controls, R.string.quick_session};
    private final GameActivity game;
    private final String title;
    private final int ink, paper, muted, line, ripple;
    private int options, tab, exit = RESUME;
    private LinearLayout panel, toolbar, body;
    private ScrollView scroll;
    private View sheetContent;
    private int primaryLabel, secondaryLabel;
    private Runnable primaryAction, secondaryAction;

    GameQuickPanel(GameActivity game, String title, int options, boolean dark) {
        super(game);
        this.game = game;
        this.title = title;
        this.options = options;
        ink = dark ? Color.WHITE : Color.BLACK;
        paper = dark ? Color.BLACK : Color.WHITE;
        muted = dark ? 0xffb7b7b7 : 0xff565656;
        line = dark ? 0xff4e4e4e : 0xffc4c4c4;
        ripple = dark ? 0x32ffffff : 0x32000000;
    }

    int exitAction() { return exit; }

    GameQuickPanel(GameActivity game, int title) {
        this(game, game.getString(title), 0, game.darkGamePanels());
    }

    void configureSheet(View content, int primaryLabel, Runnable primary, int secondaryLabel, Runnable secondary) {
        sheetContent = content;
        this.primaryLabel = primaryLabel;
        this.secondaryLabel = secondaryLabel;
        primaryAction = primary;
        secondaryAction = secondary;
    }

    @Override protected void onCreate(android.os.Bundle saved) {
        super.onCreate(saved);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        panel = column();
        panel.setPadding(dp(22), dp(20), dp(22), dp(18));
        panel.setBackground(shape(paper, line, 24));
        TextView heading = text(title, 25, ink, true);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setAccessibilityHeading(true);
        panel.addView(heading);
        toolbar = new LinearLayout(game);
        if (sheetContent == null) panel.addView(toolbar, spaced(dp(16), dp(10)));
        scroll = new ScrollView(game);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        body = column();
        scroll.addView(body);
        LinearLayout.LayoutParams viewport = new LinearLayout.LayoutParams(-1, 0, 1);
        if (sheetContent != null) {
            viewport.topMargin = dp(14);
            body.addView(sheetContent);
        }
        panel.addView(scroll, viewport);
        View rule = new View(game);
        rule.setBackgroundColor(line);
        panel.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout actions = new LinearLayout(game);
        TextView resume = sheetContent == null ? action(R.string.quick_resume, true, () -> close(RESUME))
            : action(primaryLabel, true, primaryAction);
        actions.addView(resume, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams other = new LinearLayout.LayoutParams(0, dp(48), 1);
        other.setMarginStart(dp(8));
        if (sheetContent == null) actions.addView(action(R.string.quick_quit, false, this::confirmQuit), other);
        else if (secondaryLabel != 0) actions.addView(action(secondaryLabel, false, secondaryAction), other);
        panel.addView(actions, spaced(dp(14), 0));
        FrameLayout container = new FrameLayout(game);
        container.setPadding(dp(8), dp(8), dp(8), dp(8));
        container.addView(panel, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        setContentView(container);
        setCanceledOnTouchOutside(true);
        if (sheetContent == null) showTab(0);
        resume.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        resize();
    }

    void resize() {
        Window w = getWindow();
        if (w == null) return;
        Configuration cfg = game.getResources().getConfiguration();
        boolean landscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.44f);
        w.setGravity(landscape ? Gravity.END | Gravity.CENTER_VERTICAL : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int width = Math.min(cfg.screenWidthDp, landscape ? 394 : 520);
        int maxHeight = landscape ? 500 : 490;
        w.setLayout(dp(width), dp(Math.min(cfg.screenHeightDp, maxHeight)));
    }

    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BUTTON_MODE) {
            cancel();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_A) {
            View selected = getCurrentFocus();
            if (selected != null && selected.isEnabled() && selected.isClickable() && event.getRepeatCount() == 0) selected.performClick();
            return true;
        }
        if (sheetContent == null && (code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1)) {
            if (event.getRepeatCount() == 0) {
                int move = code == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1;
                showTab((tab + move + TABS.length) % TABS.length);
                toolbar.getChildAt(tab).requestFocus();
            }
            return true;
        }
        return super.onKeyDown(code, event);
    }

    private void close(int action) {
        exit = action;
        dismiss();
    }

    private void showTab(int position) {
        tab = position;
        toolbar.removeAllViews();
        body.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int next = i;
            TextView item = action(game.getString(TABS[i]), i == tab, () -> {
                showTab(next);
                toolbar.getChildAt(next).requestFocus();
            });
            item.setSelected(i == tab);
            LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(0, dp(44), 1);
            if (i > 0) area.setMarginStart(dp(6));
            toolbar.addView(item, area);
        }
        switch (tab) {
            case 0:
                addToggle(R.string.fps, FPS_ON, FPS);
                addToggle(R.string.quick_super_resolution, SR_ON, SR);
                break;
            case 1:
                addToggle(R.string.overlay, PAD_ON, PAD);
                addToggle(R.string.rumble, RUMBLE_ON, RUMBLE);
                addRow(R.string.touch_layout_editor, null, () -> close(LAYOUT));
                break;
            default:
                addRow(R.string.cheats, null, game::openCheatMenu);
                addRow(R.string.quick_advanced, null, () -> close(ADVANCED));
                break;
        }
        scroll.scrollTo(0, 0);
    }

    private void confirmQuit() {
        toolbar.removeAllViews();
        body.removeAllViews();
        TextView warning = text(game.getString(R.string.quick_quit_notice), 16, ink, false);
        warning.setPadding(0, dp(8), 0, dp(12));
        body.addView(warning);
        addRow(android.R.string.cancel, null, () -> showTab(tab));
        addRow(R.string.quick_quit_confirm, null, () -> close(QUIT));
        body.getChildAt(1).requestFocus();
    }

    private void addToggle(int label, int bit, int action) {
        TextView value = text(toggleWord(bit), 14, muted, true);
        addRow(label, value, () -> {
            game.applyQuickAction(action);
            options ^= bit;
            value.setText(toggleWord(bit));
        });
    }

    private String toggleWord(int bit) {
        return game.getString((options & bit) != 0 ? R.string.quick_on : R.string.quick_off);
    }

    private void addRow(int caption, TextView value, Runnable invoke) {
        LinearLayout row = new LinearLayout(game);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setMinimumHeight(dp(48));
        row.setFocusable(true);
        TextView label = text(game.getString(caption), 15, ink, true);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) {
            value.setPadding(dp(10), 0, 0, 0);
            row.addView(value, new LinearLayout.LayoutParams(-2, -2));
        }
        row.setBackground(actionBackground(paper, Color.TRANSPARENT, 12));
        row.setOnClickListener(view -> invoke.run());
        body.addView(row, spaced(0, dp(3)));
    }

    TextView action(int label, boolean primary, Runnable invoke) {
        return action(game.getString(label), primary, invoke);
    }

    TextView action(String label, boolean primary, Runnable invoke) {
        TextView text = text(label, 14, primary ? paper : ink, true);
        text.setGravity(Gravity.CENTER);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setPadding(dp(6), 0, dp(6), 0);
        text.setMinimumHeight(dp(46));
        selectAction(text, primary);
        text.setFocusable(true);
        text.setOnClickListener(view -> invoke.run());
        text.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName("android.widget.Button");
            }
        });
        return text;
    }

    void selectAction(TextView button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? paper : ink);
        button.setBackground(actionBackground(selected ? ink : paper, selected ? Color.TRANSPARENT : line, 12));
    }

    android.widget.CheckBox check(String label, boolean selected) {
        android.widget.CheckBox item = new android.widget.CheckBox(game);
        item.setText(label);
        item.setTextColor(ink);
        item.setButtonTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{muted, ink}));
        item.setMinimumHeight(dp(48));
        item.setChecked(selected);
        return item;
    }

    EditText field(int hint) {
        EditText field = new EditText(game);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        field.setHint(hint);
        field.setBackground(actionBackground(paper, line, 12));
        field.setPadding(dp(12), dp(9), dp(12), dp(9));
        return field;
    }

    private android.graphics.drawable.Drawable actionBackground(int fill, int border, int radius) {
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(fill, fill == ink ? muted : ink, radius));
        states.addState(new int[]{}, shape(fill, border, radius));
        return new RippleDrawable(ColorStateList.valueOf(ripple), states, shape(Color.WHITE, Color.TRANSPARENT, radius));
    }

    private GradientDrawable shape(int fill, int border, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) shape.setStroke(dp(1), border);
        return shape;
    }

    LinearLayout column() {
        LinearLayout result = new LinearLayout(game);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    TextView note(String label) {
        TextView message = text(label, 14, muted, false);
        message.setPadding(0, dp(4), 0, dp(10));
        return message;
    }

    private TextView text(String label, int size, int color, boolean bold) {
        TextView text = new TextView(game);
        text.setText(label);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return text;
    }

    LinearLayout.LayoutParams spaced(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    int dp(int value) { return Math.round(value * game.getResources().getDisplayMetrics().density); }
}
