package com.pbstar.listenstock;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class UpdateRelease {
    final int versionCode, minSdk;
    final long size;
    final String versionName, sha256, apkUrl;
    final JSONArray releaseNotes;
    private final String publishedAt;

    UpdateRelease(JSONObject data) throws JSONException {
        versionCode = positive(data.get("versionCode"));
        minSdk = positive(data.get("minSdk"));
        size = positive(data.get("size"));
        versionName = text(data.get("versionName"));
        publishedAt = text(data.get("publishedAt"));
        sha256 = text(data.get("sha256")).toLowerCase(Locale.ROOT);
        apkUrl = text(data.get("apkUrl"));
        releaseNotes = data.getJSONArray("releaseNotes");
        if (size > 64 * 1024 * 1024 || !sha256.matches("[0-9a-f]{64}") || releaseNotes.length() == 0
                || versionName.length() > 64 || !versionName.matches("[0-9]+(?:\\.[0-9]+)+")) throw invalid();
        for (int i = 0; i < releaseNotes.length(); i++) text(releaseNotes.get(i));
        try {
            LocalDate.parse(publishedAt);
            if (!attachment(URI.create(apkUrl))) throw invalid();
        } catch (DateTimeParseException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static boolean attachment(URI uri) {
        String prefix = "/" + BuildConfig.CNB_REPO + "/-/releases/";
        String path = uri.getRawPath();
        return !BuildConfig.CNB_REPO.isEmpty() && secure(uri) && cnbHost(uri.getHost())
                && uri.getRawQuery() == null && path.startsWith(prefix)
                && path.substring(prefix.length()).matches("[a-zA-Z0-9_./-]+") && !path.contains("..")
                && path.equals(uri.normalize().getRawPath());
    }

    static boolean secure(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getHost().equalsIgnoreCase(uri.getRawAuthority()) && uri.getRawFragment() == null;
    }

    static boolean cnbHost(String host) {
        return "cnb.cool".equalsIgnoreCase(host) || "api.cnb.cool".equalsIgnoreCase(host);
    }

    private static JSONException invalid() { return new JSONException("版本清单格式错误"); }

    // JSONObject 的 getInt/getString 会隐式转换字符串和数字，容易掩盖发布端的格式错误。
    private static int positive(Object value) throws JSONException {
        if (!(value instanceof Integer || value instanceof Long)) throw invalid();
        long number = ((Number) value).longValue();
        if (number <= 0 || number > Integer.MAX_VALUE) throw invalid();
        return (int) number;
    }

    private static String text(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) throw invalid();
        return (String) value;
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("versionCode", versionCode).put("versionName", versionName)
                .put("minSdk", minSdk).put("publishedAt", publishedAt).put("size", size)
                .put("sha256", sha256).put("releaseNotes", releaseNotes).put("apkUrl", apkUrl);
    }

    // 网络响应只接受一层对象和字符串数组，不递归解析任意深度的外部 JSON。
    static UpdateRelease parse(String body) throws IOException, JSONException {
        JSONObject data = new JSONObject();
        try (JsonReader reader = new JsonReader(new StringReader(body))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (data.has(key)) throw invalid();
                data.put(key, readValue(reader));
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
        } catch (IllegalStateException | NumberFormatException e) {
            throw invalid();
        }
        return new UpdateRelease(data);
    }

    private static Object readValue(JsonReader reader) throws IOException, JSONException {
        if (reader.peek() == JsonToken.NUMBER) return Long.valueOf(reader.nextString());
        if (reader.peek() == JsonToken.STRING) return reader.nextString();
        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw invalid();
        JSONArray notes = new JSONArray();
        reader.beginArray();
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.STRING) throw invalid();
            notes.put(reader.nextString());
        }
        reader.endArray();
        return notes;
    }
}
