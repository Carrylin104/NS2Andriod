package org.nx2a.library;

import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;

final class PortRecord {
    static final int MAX_DOCUMENT = 128 * 1024;
    static final String PLAY = "org.nx2a.action.PLAY_PORT";

    final JSONObject json;
    final String titleId, packageName, name, version, gameVersion, profile;
    final long build;
    final byte[] certificate, icon;

    PortRecord(JSONObject data) throws JSONException {
        if (data.getInt("schema") != 1) throw new JSONException("Unsupported registration version");
        titleId = match(data, "title_id", "[0-9A-F]{16}");
        packageName = match(data, "package", "[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
        gameVersion = match(data, "game_version", "v[0-9]{1,10}");
        name = match(data, "name", "[^\\p{Cc}]{1,128}");
        version = match(data, "display", "[^\\p{Cc}]{1,64}");
        profile = match(data, "profile_sha256", "[0-9a-f]{64}");
        String fingerprint = match(data, "signer_sha256", "[0-9a-f]{64}");
        certificate = new byte[32];
        for (int i = 0; i < certificate.length; i++) {
            certificate[i] = (byte) Integer.parseInt(fingerprint.substring(i * 2, i * 2 + 2), 16);
        }
        build = data.getLong("version_code");
        if (build < 1 || build > 2100000000L) throw new JSONException("Invalid build version");
        String png = data.optString("icon_png");
        if (png.length() > 96 * 1024) throw new JSONException("Invalid icon size");
        icon = png.isEmpty() ? null : Base64.decode(png, Base64.DEFAULT);
        json = data;
    }

    private static String match(JSONObject data, String key, String pattern) throws JSONException {
        String value = data.getString(key);
        if (value.length() > 255 || !value.matches(pattern)) {
            throw new JSONException("Invalid " + key);
        }
        return value;
    }
}
