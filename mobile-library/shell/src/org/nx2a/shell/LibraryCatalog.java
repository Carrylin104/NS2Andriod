package org.nx2a.shell;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class LibraryCatalog {
    private static final int ANY_PROGRESS = -1;
    private static final int UNMARKED = 0;
    private static final int SWITCH2_ONLY = 4;
    private final ShellActivity activity;
    private final RuntimeStore store;
    private final SharedPreferences prefs;

    LibraryCatalog(ShellActivity activity, RuntimeStore store) {
        this.activity = activity;
        this.store = store;
        prefs = activity.getSharedPreferences("catalog", 0);
    }

    boolean favorite(RuntimeStore.Game game) { return prefs.getBoolean("favorite_" + game.title, false); }
    boolean pinned(RuntimeStore.Game game) { return prefs.getBoolean("pinned_" + game.title, false); }

    boolean listed(RuntimeStore.Game game) { return !prefs.getBoolean("unlisted_" + game.title, false); }

    private int progress(RuntimeStore.Game game) {
        int value = prefs.getInt("progress_" + game.title, UNMARKED);
        return value >= UNMARKED && value <= 4 ? value : UNMARKED;
    }

    void progressAction(SettingsPage page, RuntimeStore.Game game) {
        TextView row = page.action(progressText(R.string.catalog_progress_value, progress(game)), true, null);
        row.setOnClickListener(view -> pickProgress(R.string.catalog_progress, false, value -> {
            SharedPreferences.Editor editor = prefs.edit();
            String key = "progress_" + game.title;
            if (value == UNMARKED) editor.remove(key);
            else editor.putInt(key, value);
            editor.apply();
            row.setText(progressText(R.string.catalog_progress_value, value));
        }));
    }

    private CharSequence progressText(int format, int value) {
        CharSequence label = value == ANY_PROGRESS ? activity.getText(R.string.catalog_any_progress)
            : activity.getResources().getTextArray(R.array.catalog_progress_states)[value];
        return activity.getString(format, label);
    }

    private void pickProgress(int heading, boolean includeAll, IntConsumer picked) {
        SettingsPage page = new SettingsPage(activity, heading);
        CharSequence[] states = activity.getResources().getTextArray(R.array.catalog_progress_states);
        if (includeAll) page.action(R.string.catalog_any_progress, true, () -> {
            page.dismiss();
            picked.accept(ANY_PROGRESS);
        });
        for (int i = 0; i < states.length; i++) {
            int value = i;
            page.action(states[i], true, () -> {
                page.dismiss();
                picked.accept(value);
            });
        }
        activity.showSettingsPage(page);
    }

    void setListed(RuntimeStore.Game game, boolean listed) {
        SharedPreferences.Editor editor = prefs.edit();
        if (listed) editor.remove("unlisted_" + game.title);
        else editor.putBoolean("unlisted_" + game.title, true);
        editor.apply();
    }

    boolean hasUnlistedGames() { return store.visibleGames().stream().anyMatch(game -> !listed(game)); }

    void showUnlistedGames() {
        SettingsPage page = new SettingsPage(activity, R.string.s2_options_removed_games);
        page.note(R.string.s2_options_restore_list);
        for (RuntimeStore.Game game : store.visibleGames()) {
            if (listed(game)) continue;
            page.action(resultLabel(game), true, () -> {
                setListed(game, true);
                activity.dismissSettingsPages();
                activity.selectGame(game);
            });
        }
        activity.showSettingsPage(page);
    }

    void gameOptions(SettingsPage page, RuntimeStore.Game game) {
        page.section(R.string.collection);
        page.toggle(R.string.catalog_favorite, favorite(game)).setOnCheckedChangeListener((view, value) -> {
            prefs.edit().putBoolean("favorite_" + game.title, value).apply();
            activity.render();
        });
        page.toggle(R.string.catalog_pin, pinned(game)).setOnCheckedChangeListener((view, value) -> {
            prefs.edit().putBoolean("pinned_" + game.title, value).apply();
            activity.render();
        });
    }

    List<RuntimeStore.Game> ordered() {
        List<RuntimeStore.Game> games = store.visibleGames();
        games.removeIf(game -> !listed(game));
        Collator collator = Collator.getInstance();
        Comparator<RuntimeStore.Game> title = (left, right) -> collator.compare(left.name, right.name);
        Comparator<RuntimeStore.Game> byRecent = Comparator.comparingLong(activity::lastPlayed);
        games.sort(Comparator.<RuntimeStore.Game, Boolean>comparing(this::pinned).reversed()
            .thenComparing(prefs.getInt("order", 0) == 0 ? byRecent.reversed() : title)
            .thenComparing(title));
        return games;
    }

    void show() {
        show(null, "", false, 0, ANY_PROGRESS);
    }

    void showSwitch2() {
        show(null, "", false, SWITCH2_ONLY, ANY_PROGRESS);
    }

    int switch2Count() {
        return activity.switch2Library().count();
    }

    private static final class BrowseFilters {
        String collection;
        boolean favorites;
        int platform;
        int progress;

        BrowseFilters(String collection, boolean favorites, int platform, int progress) {
            this.collection = collection;
            this.favorites = favorites;
            this.platform = platform;
            this.progress = progress;
        }

        boolean active() {
            return collection != null || favorites || platform != 0 || progress != ANY_PROGRESS;
        }
    }

    private void show(String collection, String queryText, boolean favoritesOnly, int platform, int savedProgress) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_browse);
        BrowseFilters filters = new BrowseFilters(collection, favoritesOnly, platform, savedProgress);
        LauncherColors colors = activity.launcherColors();
        EditText search = searchField();
        search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LibraryFilterPresets.MAX_QUERY)});
        search.setText(queryText);
        int wrap = LinearLayout.LayoutParams.WRAP_CONTENT;
        LinearLayout toolbar = new LinearLayout(activity);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.addView(search, new LinearLayout.LayoutParams(0, wrap, 1));
        TextView filterButton = page.link(activity.getText(R.string.catalog_browse_filters), true, null);
        filterButton.setCompoundDrawablesRelative(null, null, null, null);
        filterButton.setGravity(Gravity.CENTER);
        filterButton.setMinimumHeight(activity.dp(50));
        StateListDrawable filterBackground = new StateListDrawable();
        filterBackground.addState(new int[]{android.R.attr.state_focused}, searchOutline(colors.selection, colors.accent, 2));
        filterBackground.addState(new int[]{android.R.attr.state_pressed}, searchOutline(colors.selection, colors.accent, 1));
        filterBackground.addState(new int[]{android.R.attr.state_selected}, searchOutline(colors.selection, colors.accent, 1));
        filterBackground.addState(new int[0], searchOutline(colors.surface, colors.outline, 1));
        filterButton.setBackground(filterBackground);
        LinearLayout.LayoutParams filterSize = new LinearLayout.LayoutParams(wrap, wrap);
        filterSize.setMarginStart(activity.dp(8));
        toolbar.addView(filterButton, filterSize);
        page.standalone(toolbar);

        LinearLayout resultHeader = new LinearLayout(activity);
        resultHeader.setGravity(Gravity.CENTER_VERTICAL);
        resultHeader.setMinimumHeight(activity.dp(40));
        resultHeader.setPaddingRelative(activity.dp(4), activity.dp(4), 0, activity.dp(2));
        TextView resultCount = new TextView(activity);
        resultCount.setTextColor(colors.muted);
        resultCount.setTextSize(13);
        resultCount.setAccessibilityHeading(true);
        resultCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        resultHeader.addView(resultCount, new LinearLayout.LayoutParams(0, wrap, 1));
        TextView clearFilters = page.link(activity.getText(R.string.catalog_clear_filters), true, () -> {
            page.dismiss();
            show();
        });
        clearFilters.setCompoundDrawablesRelative(null, null, null, null);
        clearFilters.setTextColor(colors.accent);
        resultHeader.addView(clearFilters, new LinearLayout.LayoutParams(wrap, wrap));
        page.standalone(resultHeader);
        List<RuntimeStore.Game> playable = new ArrayList<>();
        LinearLayout results = new LinearLayout(activity);
        results.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(activity.launcherColors().outline);
        divider.setSize(1, activity.dp(1));
        results.setDividerDrawable(divider);
        results.setDividerPadding(activity.dp(16));
        results.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        page.item(results);
        TextView random = page.action(R.string.catalog_random, false, () -> {
            if (playable.isEmpty()) return;
            RuntimeStore.Game chosen = playable.get(ThreadLocalRandom.current().nextInt(playable.size()));
            activity.dismissSettingsPages();
            activity.selectGame(chosen);
        });
        Runnable update = new Runnable() {
            @Override public void run() {
                String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                String collection = filters.collection;
                int kind = filters.platform;
                JSONArray members = collection == null ? null : collections().optJSONArray(collection);
                results.removeAllViews();
                playable.clear();
                for (RuntimeStore.Game game : ordered()) {
                    boolean ready = store.ready(game);
                    if (kind == SWITCH2_ONLY || kind == 1 && !ready || kind == 2 && ready) continue;
                    if (collection != null && !hasMember(members, game.title)) continue;
                    if (filters.favorites && !favorite(game)) continue;
                    if (filters.progress != ANY_PROGRESS && progress(game) != filters.progress) continue;
                    if (!game.name.toLowerCase(Locale.ROOT).contains(query) && !game.title.toLowerCase(Locale.ROOT).contains(query)) continue;
                    if (ready && store.canRun(game)) playable.add(game);
                    results.addView(resultLink(page, resultLabel(game), () -> {
                        activity.dismissSettingsPages();
                        activity.selectGame(game);
                    }));
                }
                if (kind != 3 && !filters.favorites && filters.progress == ANY_PROGRESS) for (Switch2Library.Entry entry : activity.switch2Library().entries()) {
                    if (kind == 1 && !activity.switch2Library().accessible(entry)
                            || kind == 2 && activity.switch2Library().accessible(entry)) continue;
                    if (collection != null && !hasMember(members, entry.key)) continue;
                    if (!entry.name.toLowerCase(Locale.ROOT).contains(query)) continue;
                    results.addView(switch2Result(page, entry, this::run));
                }
                int matches = results.getChildCount();
                String count = activity.getString(R.string.catalog_results, matches);
                if (!count.contentEquals(resultCount.getText())) resultCount.setText(count);
                if (matches == 0) {
                    TextView empty = new TextView(activity);
                    empty.setTextColor(activity.launcherColors().muted);
                    empty.setText(collection != null && members == null
                        ? R.string.catalog_preset_missing_collection : R.string.catalog_no_results);
                    empty.setPadding(activity.dp(16), activity.dp(18), activity.dp(16), activity.dp(18));
                    results.addView(empty);
                }
                filterButton.setSelected(filters.active());
                filterButton.setTextColor(filters.active() ? colors.accent : colors.text);
                clearFilters.setVisibility(!query.isEmpty() || filters.active() ? View.VISIBLE : View.GONE);
                random.setEnabled(!playable.isEmpty());
            }
        };
        filterButton.setOnClickListener(view -> showBrowseFilters(page, search, filters, update));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(Editable text) {}
        });
        update.run();
        activity.showSettingsPage(page);
    }

    private void showBrowseFilters(SettingsPage browse, EditText search, BrowseFilters filters, Runnable update) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_browse_filters);
        SettingsPage.Choice order = page.choice(R.string.activity_sort, R.array.catalog_order, prefs.getInt("order", 0));
        order.onChanged(index -> {
            prefs.edit().putInt("order", index).apply();
            activity.render();
            update.run();
        });
        page.toggle(R.string.catalog_favorites_only, filters.favorites).setOnCheckedChangeListener((view, checked) -> {
            filters.favorites = checked;
            update.run();
        });
        page.choice(R.string.catalog_filter, R.array.catalog_filters, filters.platform).onChanged(value -> {
            filters.platform = value;
            update.run();
        });
        TextView progress = page.action(progressText(R.string.catalog_progress_filter_value, filters.progress), true, null);
        progress.setOnClickListener(view -> pickProgress(R.string.catalog_progress_filter, true, value -> {
            filters.progress = value;
            progress.setText(progressText(R.string.catalog_progress_filter_value, value));
            update.run();
        }));
        TextView collection = page.action(collectionLabel(filters.collection), true, null);
        collection.setOnClickListener(view -> collectionPicker(name -> {
            filters.collection = name;
            collection.setText(collectionLabel(name));
            update.run();
        }));
        page.action(R.string.catalog_filter_presets, true, () -> {
            page.dismiss();
            showFilterPresets(browse, new LibraryFilterPresets(filters.collection, search.getText().toString(),
                filters.favorites, filters.platform, filters.progress));
        });
        page.footer(R.string.done, page::dismiss);
        activity.showSettingsPage(page);
    }

    private CharSequence collectionLabel(String name) {
        return name == null ? activity.getText(R.string.catalog_collections) : name;
    }

    private JSONObject filterPresets() {
        try { return LibraryFilterPresets.decode(prefs.getString(LibraryFilterPresets.KEY, "{}")); }
        catch (JSONException invalid) { return new JSONObject(); }
    }

    private void storeFilterPresets(JSONObject presets) {
        prefs.edit().putString(LibraryFilterPresets.KEY, presets.toString()).apply();
    }

    private void showFilterPresets(SettingsPage browse, LibraryFilterPresets current) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_filter_presets);
        page.action(R.string.catalog_preset_save_current, true, () -> saveFilterPreset(current, () -> {
            page.dismiss();
            showFilterPresets(browse, current);
        }));
        JSONObject presets = filterPresets();
        if (presets.length() == 0) page.note(R.string.catalog_preset_empty);
        for (Iterator<String> names = presets.keys(); names.hasNext();) {
            String name = names.next();
            LibraryFilterPresets filters;
            try { filters = LibraryFilterPresets.get(presets, name); }
            catch (JSONException invalid) { continue; }
            page.action(name, true, () -> {
                page.dismiss();
                browse.dismiss();
                show(filters.collection, filters.query, filters.favoritesOnly, filters.kind, filters.progress);
            });
        }
        if (presets.length() != 0) page.action(R.string.catalog_preset_manage, true,
            () -> manageFilterPresets(() -> {
                page.dismiss();
                showFilterPresets(browse, current);
            }));
        activity.showSettingsPage(page);
    }

    private void saveFilterPreset(LibraryFilterPresets current, Runnable saved) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_preset_save_current);
        EditText input = searchField();
        input.setHint(R.string.catalog_preset_name);
        input.setCompoundDrawablesRelative(null, null, null, null);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LibraryFilterPresets.MAX_NAME)});
        page.standalone(input);
        page.footer(R.string.catalog_preset_save, () -> {
            String name = input.getText().toString().trim();
            JSONObject presets = filterPresets();
            if (!LibraryFilterPresets.validName(name)) {
                input.setError(activity.getText(R.string.catalog_preset_invalid_name));
                return;
            }
            if (presets.has(name)) {
                SettingsPage confirmation = new SettingsPage(activity, R.string.catalog_preset_replace);
                confirmation.confirmation(activity.getString(R.string.catalog_preset_replace_help, name),
                    R.string.catalog_preset_replace, () -> finishSavingFilterPreset(page, current, name, saved));
                activity.showSettingsPage(confirmation);
                return;
            }
            if (presets.length() >= LibraryFilterPresets.MAX_PRESETS) {
                input.setError(activity.getString(R.string.catalog_preset_limit, LibraryFilterPresets.MAX_PRESETS));
                return;
            }
            finishSavingFilterPreset(page, current, name, saved);
        });
        activity.showSettingsPage(page);
    }

    private void finishSavingFilterPreset(SettingsPage page, LibraryFilterPresets current, String name, Runnable saved) {
        JSONObject presets = filterPresets();
        try { presets.put(name, current.toJson()); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        storeFilterPresets(presets);
        page.dismiss();
        saved.run();
    }

    private void manageFilterPresets(Runnable changed) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_preset_manage);
        JSONObject presets = filterPresets();
        for (Iterator<String> names = presets.keys(); names.hasNext();) {
            String name = names.next();
            page.action(name, true, () -> {
                SettingsPage confirmation = new SettingsPage(activity, R.string.catalog_preset_delete);
                confirmation.confirmation(activity.getString(R.string.catalog_preset_delete_help, name),
                    R.string.catalog_preset_delete, () -> {
                        JSONObject latest = filterPresets();
                        latest.remove(name);
                        storeFilterPresets(latest);
                        page.dismiss();
                        changed.run();
                    });
                activity.showSettingsPage(confirmation);
            });
        }
        activity.showSettingsPage(page);
    }

    private JSONObject collections() {
        try { return new JSONObject(prefs.getString("collections", "{}")); }
        catch (JSONException invalid) { return new JSONObject(); }
    }

    private static boolean hasMember(JSONArray members, String id) {
        if (members == null) return false;
        for (int i = 0; i < members.length(); i++) if (id.equals(members.optString(i))) return true;
        return false;
    }

    private View switch2Result(SettingsPage page, Switch2Library.Entry entry, Runnable changed) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        String details = activity.getString(R.string.catalog_platform_switch2);
        if (!entry.packageVersion.isEmpty()) {
            details += " · " + activity.getString(R.string.catalog_package_version, entry.packageVersion);
        }
        TextView launch = resultLink(page, resultLabel(entry.displayName, details), () -> {
            activity.dismissSettingsPages();
            activity.openSwitch2Entry(entry);
        });
        row.addView(launch, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView collections = page.link(activity.getText(R.string.catalog_game_collections_short), true,
            () -> showGameCollections(entry, changed));
        collections.setContentDescription(activity.getString(R.string.catalog_game_collections_for, entry.displayName));
        collections.setTextSize(13);
        collections.setTextColor(activity.launcherColors().muted);
        collections.setCompoundDrawablesRelative(null, null, null, null);
        collections.setMinimumHeight(activity.dp(48));
        collections.setPaddingRelative(activity.dp(14), activity.dp(3), activity.dp(14), activity.dp(3));
        row.addView(collections, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.END));
        return row;
    }

    void showGameCollections(RuntimeStore.Game game) {
        showGameCollections(game.name, game.title, () -> {});
    }

    void showGameCollections(Switch2Library.Entry entry, Runnable changed) {
        showGameCollections(entry.displayName, entry.key, changed);
    }

    private void showGameCollections(String title, String id, Runnable changed) {
        SettingsPage page = new SettingsPage(activity, R.string.catalog_game_collections);
        page.section(title);
        JSONObject data = collections();
        if (data.length() == 0) page.note(R.string.catalog_no_collections);
        for (Iterator<String> names = data.keys(); names.hasNext();) {
            String name = names.next();
            page.toggle(name, hasMember(data.optJSONArray(name), id)).setOnCheckedChangeListener((button, checked) -> {
                setCollectionMembership(name, id, checked);
                changed.run();
            });
        }
        page.action(R.string.catalog_new_collection, true, () -> createCollection(id, name -> {
            page.dismiss();
            changed.run();
            showGameCollections(title, id, changed);
        }));
        activity.showSettingsPage(page);
    }

    private void setCollectionMembership(String name, String id, boolean included) {
        JSONObject latest = collections();
        JSONArray members = latest.optJSONArray(name);
        if (members == null || hasMember(members, id) == included) return;
        if (included) {
            members.put(id);
        } else {
            for (int i = members.length() - 1; i >= 0; i--) {
                if (id.equals(members.optString(i))) members.remove(i);
            }
        }
        saveCollections(latest);
    }

    private void collectionPicker(Consumer<String> select) {
        SettingsPage picker = new SettingsPage(activity, R.string.catalog_collections);
        picker.action(R.string.catalog_all_games, true, () -> { picker.dismiss(); select.accept(null); });
        JSONObject data = collections();
        for (Iterator<String> names = data.keys(); names.hasNext();) {
            String name = names.next();
            picker.action(name, true, () -> { picker.dismiss(); select.accept(name); });
            picker.action(activity.getString(R.string.catalog_edit_collection, name), true,
                () -> collectionMembers(name, edited -> { picker.dismiss(); select.accept(edited); }));
        }
        picker.action(R.string.catalog_new_collection, true, () -> createCollection(null,
            title -> collectionMembers(title, edited -> { picker.dismiss(); select.accept(edited); })));
        activity.showSettingsPage(picker);
    }

    private void createCollection(String firstMember, Consumer<String> created) {
        SettingsPage create = new SettingsPage(activity, R.string.catalog_new_collection);
        EditText name = collectionNameField("");
        create.standalone(name);
        create.footer(firstMember == null ? R.string.catalog_create_collection : R.string.catalog_create_and_add, () -> {
            String title = name.getText().toString().trim();
            JSONObject latest = collections();
            if (!LibraryFilterPresets.validName(title) || latest.length() >= 50 || latest.has(title)) {
                name.setError(activity.getText(R.string.catalog_collection_invalid));
                return;
            }
            JSONArray members = new JSONArray();
            if (firstMember != null) members.put(firstMember);
            try { latest.put(title, members); }
            catch (JSONException impossible) { throw new IllegalStateException(impossible); }
            saveCollections(latest);
            create.dismiss();
            created.accept(title);
        });
        activity.showSettingsPage(create);
    }

    private EditText collectionNameField(String name) {
        EditText field = searchField();
        field.setHint(R.string.catalog_collection_name);
        field.setCompoundDrawablesRelative(null, null, null, null);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LibraryFilterPresets.MAX_NAME)});
        field.setText(name);
        return field;
    }

    private void collectionMembers(String name, Consumer<String> done) {
        SettingsPage page = new SettingsPage(activity, name);
        JSONArray old = collections().optJSONArray(name);
        EditText input = collectionNameField(name);
        page.section(R.string.catalog_collection_name);
        page.standalone(input);
        page.section(R.string.catalog_collection_members);
        java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>();
        if (old != null) for (int i = 0; i < old.length(); i++) selected.add(old.optString(i));
        for (RuntimeStore.Game game : ordered()) memberToggle(page, game.name, game.title, selected);
        for (Switch2Library.Entry entry : activity.switch2Library().entries()) memberToggle(page, entry.displayName, entry.key, selected);
        page.destructive(R.string.catalog_delete_collection, () -> {
            SettingsPage confirmation = new SettingsPage(activity, R.string.catalog_delete_collection);
            confirmation.confirmation(activity.getText(R.string.catalog_delete_collection_help), R.string.catalog_delete_collection, () -> {
                JSONObject all = collections();
                all.remove(name);
                saveCollections(all);
                activity.dismissSettingsPages();
                show();
            });
            activity.showSettingsPage(confirmation);
        });
        page.footer(R.string.done, () -> {
            String edited = input.getText().toString().trim();
            JSONObject all = collections();
            boolean renamed = !edited.equals(name);
            if (!LibraryFilterPresets.validName(edited) || renamed && all.has(edited)) {
                input.setError(activity.getText(R.string.catalog_collection_rename_invalid));
                return;
            }
            SharedPreferences.Editor editor = prefs.edit();
            try {
                if (renamed) {
                    all.remove(name);
                    JSONObject presets = filterPresets();
                    if (LibraryFilterPresets.renameCollection(presets, name, edited)) {
                        editor.putString(LibraryFilterPresets.KEY, presets.toString());
                    }
                }
                all.put(edited, new JSONArray(selected));
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
            editor.putString("collections", all.toString()).apply();
            page.dismiss();
            done.accept(edited);
        });
        activity.showSettingsPage(page);
    }

    private void memberToggle(SettingsPage page, String name, String id, java.util.Set<String> selected) {
        page.toggle(name, selected.contains(id)).setOnCheckedChangeListener((button, checked) -> {
            if (checked) selected.add(id);
            else selected.remove(id);
        });
    }

    private void saveCollections(JSONObject all) { prefs.edit().putString("collections", all.toString()).apply(); }

    private EditText searchField() {
        LauncherColors colors = activity.launcherColors();
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_DONE);
        search.setTextSize(16);
        search.setTypeface(Typeface.create(Typeface.createFromAsset(activity.getAssets(), "Manrope.ttf"), 550, false));
        search.setTextColor(colors.text);
        search.setHintTextColor(colors.muted);
        search.setHint(R.string.catalog_search);
        Drawable icon = activity.getDrawable(R.drawable.nx2_search).mutate();
        icon.setTint(colors.muted);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
        search.setCompoundDrawablePadding(activity.dp(10));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, searchOutline(colors.surface, colors.accent, 2));
        background.addState(new int[0], searchOutline(colors.surface, colors.outline, 1));
        search.setBackground(background);
        search.setMinimumHeight(activity.dp(50));
        search.setPaddingRelative(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10));
        return search;
    }

    private GradientDrawable searchOutline(int fill, int edge, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(activity.dp(9));
        shape.setStroke(activity.dp(stroke), edge);
        return shape;
    }

    private CharSequence resultLabel(RuntimeStore.Game game) {
        String mark = pinned(game) ? "↑  " : favorite(game) ? "★  " : "";
        StringBuilder details = new StringBuilder();
        if (!game.version.isEmpty()) details.append(activity.getString(R.string.version_short, game.version)).append(" · ");
        details.append(game.title);
        int status = progress(game);
        if (status != UNMARKED) details.append(" · ").append(activity.getResources().getTextArray(R.array.catalog_progress_states)[status]);
        return resultLabel(mark + game.name, details);
    }

    private CharSequence resultLabel(String title, CharSequence details) {
        SpannableStringBuilder label = new SpannableStringBuilder(title).append('\n');
        int start = label.length();
        label.append(details);
        label.setSpan(new RelativeSizeSpan(0.8125f), start, label.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new ForegroundColorSpan(activity.launcherColors().muted), start, label.length(),
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    private TextView resultLink(SettingsPage page, CharSequence label, Runnable open) {
        TextView result = page.link(label, true, open);
        result.setSingleLine(false);
        result.setLineSpacing(activity.dp(4), 1);
        return result;
    }
}
