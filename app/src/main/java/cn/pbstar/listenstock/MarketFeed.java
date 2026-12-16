package cn.pbstar.listenstock;

import android.content.Context;
import android.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MarketFeed {
    enum Market { CHINA, US, GLOBAL }
    final JSONObject catalog;
    final Map<String, String> indices = new LinkedHashMap<>();
    final Map<String, String> sectors = new LinkedHashMap<>();
    private final Set<String> america = new LinkedHashSet<>();
    private final Map<String, Set<String>> constituents = new LinkedHashMap<>();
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
                String code = item.getString("cn");
                sectors.put(code, item.getString("name"));
                JSONArray us = item.getJSONArray("us");
                Set<String> symbols = new LinkedHashSet<>();
                for (int j = 0; j < us.length(); j++) symbols.add(us.getString(j));
                constituents.put(code, symbols);
                america.addAll(symbols);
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

    Set<String> chinaCodes(WatchBook book, String view, boolean includeMonitoring) {
        Set<String> codes = new LinkedHashSet<>();
        boolean home = "mine".equals(view) || "sectors".equals(view) || "global".equals(view);
        if (home || (includeMonitoring && book.monitors("indices"))) codes.addAll(indices.keySet());
        if ("sectors".equals(view) || (includeMonitoring && book.monitors("sectors"))) codes.addAll(sectors.keySet());
        if ("mine".equals(view) || "alarms".equals(view)) codes.addAll(book.codes());
        else if (includeMonitoring) book.addMonitoredStocks(codes);
        if (MarketApi.valid(view)) codes.add(view);
        return codes;
    }

    Set<String> usCodes(String view) {
        return "sectors".equals(view) ? america : constituents.getOrDefault(view, Collections.emptySet());
    }

    String query(String type, String key) {
        try {
            return queryData(type, key);
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w("ListenStock", "页面查询失败", e);
            return null;
        }
    }

    private String queryData(String type, String key) throws IOException, JSONException {
        if ("search".equals(type) && key.length() <= 40) return MarketApi.search(key).toString();
        if ("previous".equals(type)) {
            if (!key.startsWith("hf_") || !global.contains(key)) return null;
            return MarketApi.previousChange(key, new MarketTime().date);
        }
        if (!MarketApi.valid(key)) return null;
        if ("minutes".equals(type)) return MarketApi.minutes(key).toString();
        if ("detail".equals(type)) {
            return MarketApi.quotes(Collections.singleton(key), true, new MarketTime())
                    .getJSONObject(key).toString();
        }
        return null;
    }

    JSONObject fetch(Market market, Set<String> wanted, MarketTime now) {
        try {
            if (market == Market.CHINA) return china(wanted, now);
            if (market == Market.US) return weighted(wanted, now);
            return MarketApi.quotes(wanted, false, now);
        } catch (IOException | JSONException | RuntimeException e) {
            return new JSONObject();
        }
    }

    private JSONObject china(Set<String> codes, MarketTime now) throws IOException, JSONException {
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
    private JSONObject weighted(Set<String> codes, MarketTime now) throws IOException, JSONException {
        JSONObject quotes = MarketApi.quotes(codes, false, now);
        JSONObject result = new JSONObject();
        for (Map.Entry<String, Set<String>> sector : constituents.entrySet()) {
            if (!codes.containsAll(sector.getValue())) continue;
            double sum = 0, totalWeight = 0;
            for (String symbol : sector.getValue()) {
                JSONObject q = quotes.optJSONObject(symbol);
                if (q == null) continue;
                double weight = Math.sqrt(q.getDouble("cap"));
                totalWeight += weight;
                sum += q.getDouble("pct") * weight;
            }
            if (totalWeight > 0) {
                result.put(sector.getKey(), Math.round(sum * 100 / totalWeight) / 100.0);
            }
        }
        return result;
    }
}
