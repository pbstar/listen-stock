package com.pbstar.listenstock;

import android.content.Context;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.LinkedHashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MarketFeed {
    final JSONObject catalog;
    final Set<String> china = new LinkedHashSet<>();
    final Set<String> america = new LinkedHashSet<>();

    MarketFeed(Context context) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open("market.json"), "UTF-8"))) {
            StringBuilder raw = new StringBuilder();
            for (String s; (s = reader.readLine()) != null;) raw.append(s);
            catalog = new JSONObject(raw.toString());
            JSONArray indices = catalog.getJSONArray("indices");
            JSONArray sectors = catalog.getJSONArray("sectors");
            for (int i = 0; i < indices.length(); i++) china.add(indices.getJSONObject(i).getString("code"));
            for (int i = 0; i < sectors.length(); i++) {
                JSONObject item = sectors.getJSONObject(i);
                china.add(item.getString("cn"));
                JSONArray us = item.getJSONArray("us");
                for (int j = 0; j < us.length(); j++) america.add(us.getString(j));
            }
        } catch (IOException | JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    JSONObject fetch(boolean us, Set<String> codes, MarketTime now) throws IOException, JSONException {
        if (us) return weighted(MarketApi.quotes(america, false, now));
        JSONObject rows;
        try {
            rows = MarketApi.quotes(codes, now.morningAuction, now);
        } catch (IOException e) {
            if (now.morningAuction) throw e;
            rows = new JSONObject();
        }
        Set<String> missing = new LinkedHashSet<>(codes);
        for (String code : codes) if (rows.has(code)) missing.remove(code);
        if (!missing.isEmpty() && !now.morningAuction) {
            try {
                JSONObject fallback = MarketApi.quotes(missing, true, now);
                for (String code : missing) rows.put(code, fallback.optJSONObject(code));
            } catch (IOException e) {
                if (rows.length() == 0) throw e;
            }
        }
        return rows;
    }

    // 仅使用本轮有行情且有市值的成分，按剩余总市值归一化。
    private JSONObject weighted(JSONObject quotes) throws JSONException {
        JSONArray sectors = catalog.getJSONArray("sectors");
        JSONObject result = new JSONObject();
        for (int i = 0; i < sectors.length(); i++) {
            JSONObject sector = sectors.getJSONObject(i);
            JSONArray symbols = sector.getJSONArray("us");
            double sum = 0, cap = 0;
            for (int j = 0; j < symbols.length(); j++) {
                JSONObject q = quotes.optJSONObject(symbols.getString(j));
                if (q == null) continue;
                cap += q.getDouble("cap");
                sum += q.getDouble("pct") * q.getDouble("cap");
            }
            if (cap > 0) result.put(sector.getString("cn"), Math.round(sum * 100 / cap) / 100.0);
        }
        return result;
    }
}
