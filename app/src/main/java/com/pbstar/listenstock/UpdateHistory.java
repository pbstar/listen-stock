package com.pbstar.listenstock;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;

// 与行情数据分开保存，进程重建后仍能按版本延后或跳过提醒。
final class UpdateHistory {
    private final SharedPreferences prefs;

    UpdateHistory(Context context) {
        prefs = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE);
        String origin = BuildConfig.CNB_REPO + ":" + BuildConfig.VERSION_CODE;
        if (!origin.equals(prefs.getString("origin", ""))) {
            prefs.edit().clear().putString("origin", origin).apply();
        }
    }

    UpdateRelease cached() {
        String json = prefs.getString("release", null);
        if (json == null) return null;
        try {
            return new UpdateRelease(new JSONObject(json));
        } catch (JSONException | RuntimeException ignored) {
            prefs.edit().remove("release").remove("checked").apply();
            return null;
        }
    }

    boolean fresh() {
        return !prefs.contains("failed") && recent("checked", TimeUnit.HOURS.toMillis(6));
    }

    boolean due() { return !fresh() && !recent("failed", TimeUnit.MINUTES.toMillis(15)); }

    private boolean recent(String key, long duration) {
        long elapsed = System.currentTimeMillis() - prefs.getLong(key, 0);
        return elapsed >= 0 && elapsed < duration;
    }

    void checked(UpdateRelease release) {
        try {
            prefs.edit().putLong("checked", System.currentTimeMillis()).remove("failed")
                    .putString("release", release.json().toString()).apply();
        } catch (JSONException ignored) {
            prefs.edit().remove("release").remove("checked").apply();
        }
    }

    void failed() {
        prefs.edit().putLong("failed", System.currentTimeMillis()).apply();
    }

    void dismiss(int code, boolean skip) {
        SharedPreferences.Editor edit = prefs.edit();
        if (skip) edit.putInt("skip", code);
        else edit.putInt("later", code).putLong("dismissed", System.currentTimeMillis());
        edit.apply();
    }

    boolean skipped(int code) { return prefs.getInt("skip", 0) == code; }

    boolean mayPrompt(int code) {
        return !skipped(code) && (prefs.getInt("later", 0) != code
                || !recent("dismissed", TimeUnit.DAYS.toMillis(1)));
    }
}
