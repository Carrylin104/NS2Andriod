package org.nx2a.shell;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ImportHistory {
    private ImportHistory() {}

    static JSONArray read(SharedPreferences prefs) {
        try { return new JSONArray(prefs.getString("finished", "[]")); }
        catch (JSONException invalid) { return new JSONArray(); }
    }

    static void record(SharedPreferences prefs, AutoPortJob job, String state, String stage) {
        JSONArray previous = read(prefs);
        String id = job.directory.getName();
        JSONObject latest = previous.optJSONObject(0);
        if (latest != null && id.equals(latest.optString("id")) && state.equals(latest.optString("state"))) return;
        JSONArray next = new JSONArray();
        try {
            next.put(new JSONObject().put("id", id).put("name", job.name).put("state", state)
                .put("stage", stage).put("date", System.currentTimeMillis()));
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        for (int i = 0; i < previous.length() && next.length() < 20; i++) {
            JSONObject row = previous.optJSONObject(i);
            if (row != null && !id.equals(row.optString("id"))) next.put(row);
        }
        prefs.edit().putString("finished", next.toString()).apply();
    }
}
