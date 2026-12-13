package com.pbstar.listenstock;

import android.content.Context;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MarketFeed {
    final JSONObject catalog;
    final Map<String, String> indices = new LinkedHashMap<>();
    final Map<String, String> sectors = new LinkedHashMap<>();
    final Set<String> america = new LinkedHashSet<>();
    final Set<String> global = new LinkedHashSet<>();

    MarketFeed(Context context) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open("market.json"), "UTF-8"))) {
            StringBuilder raw = new StringBuilder();
            for (String s; (s = reader.readLine()) != null;) raw.append(s);
            catalog = new JSONObject(raw.toString());
            JSONArray indexList = catalog.getJSONArray("indices");
            for (int i = 0; i < indexList.length(); i++) {
                JSONObject item = indexList.getJSONObject(i);
                indices.put(item.getString("code"), item.getString("name"));
            }
            JSONObject world = catalog.getJSONObject("global");
            addCodes(global, world.getJSONArray("indices"));
            addCodes(global, world.getJSONArray("commodities"));
            JSONArray sectorList = catalog.getJSONArray("sectors");
            for (int i = 0; i < sectorList.length(); i++) {
                JSONObject item = sectorList.getJSONObject(i);
                sectors.put(item.getString("cn"), item.getString("name"));
                JSONArray us = item.getJSONArray("us");
                for (int j = 0; j < us.length(); j++) america.add(us.getString(j));
            }
        } catch (IOException | JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void addCodes(Set<String> target, JSONArray items) throws JSONException {
        for (int i = 0; i < items.length(); i++) target.add(items.getJSONObject(i).getString("code"));
    }

    String alertName(String code, JSONObject quote) throws JSONException {
        String name = indices.getOrDefault(code, sectors.get(code));
        return name != null ? name : quote.getString("name");
    }

    Set<String> chinaCodes(WatchBook book, boolean foreground) {
        Set<String> codes = new LinkedHashSet<>();
        if (foreground || book.enabled("indices")) codes.addAll(indices.keySet());
        if (foreground || book.enabled("sectors")) codes.addAll(sectors.keySet());
        if (foreground || book.enabled("mine")) codes.addAll(book.codes());
        return codes;
    }

    JSONObject fetch(boolean us, Set<String> codes, MarketTime now) throws IOException, JSONException {
        if (us) return weighted(MarketApi.quotes(codes, false, now));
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

    // 仅使用本轮有行情且有市值的成分，按市值平方根加权，降低超大市值公司的影响。
    private JSONObject weighted(JSONObject quotes) throws JSONException {
        JSONArray sectors = catalog.getJSONArray("sectors");
        JSONObject result = new JSONObject();
        for (int i = 0; i < sectors.length(); i++) {
            JSONObject sector = sectors.getJSONObject(i);
            JSONArray symbols = sector.getJSONArray("us");
            double sum = 0, totalWeight = 0;
            for (int j = 0; j < symbols.length(); j++) {
                JSONObject q = quotes.optJSONObject(symbols.getString(j));
                if (q == null) continue;
                double weight = Math.sqrt(q.getDouble("cap"));
                totalWeight += weight;
                sum += q.getDouble("pct") * weight;
            }
            if (totalWeight > 0) {
                result.put(sector.getString("cn"), Math.round(sum * 100 / totalWeight) / 100.0);
            }
        }
        return result;
    }
}
