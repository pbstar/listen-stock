package cn.pbstar.listenstock;

import android.net.Uri;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.YearMonth;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// WebView 只能传关键词或代码，不接受任意 URL，也不执行行情源返回的脚本。
final class MarketApi {
    private static final Pattern SINA = Pattern.compile("hq_str_(\\w+)=\"([^\"]+)\"");
    private static final Pattern TENCENT = Pattern.compile("v_(\\w+)=\"([^\"]+)\"");
    private static final Pattern SUGGEST = Pattern.compile("suggestvalue=\"([^\"]*)\"");
    private static final Pattern CODE = Pattern.compile("(sh|sz|bj)[0-9]{6}");
    private static final String SEARCH = "https://suggest3.sinajs.cn/suggest/"
            + "type=11,12,13,14,15,21,22,23,24,25,31,32,33,34,35&key=";
    private static final String CALENDAR = "https://www.szse.cn/api/report/exchange/onepersistenthour/monthList?month=";

    static boolean valid(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    private static String get(String url, String charset) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(3500);
        http.setReadTimeout(4500);
        http.setUseCaches(false);
        http.setRequestProperty("User-Agent", "Mozilla/5.0 AppleWebKit/537.36");
        if (url.startsWith(CALENDAR)) http.setRequestProperty("Referer", "https://www.szse.cn/");
        else http.setRequestProperty("Referer", url.contains("sinajs.cn/") || url.contains("finance.sina.com.cn/")
                ? "https://finance.sina.com.cn/" : "https://gu.qq.com/");
        try (BufferedReader input = new BufferedReader(new InputStreamReader(http.getInputStream(), charset))) {
            StringBuilder data = new StringBuilder();
            for (String line; (line = input.readLine()) != null;) data.append(line).append('\n');
            return data.toString();
        } finally {
            http.disconnect();
        }
    }

    // 严格按当月自然日顺序读取，避免缺行或错月使后续日期的交易标记错位。
    static String tradingDays(YearMonth month) throws IOException, JSONException {
        JSONArray days = new JSONObject(get(CALENDAR + month, "UTF-8")).getJSONArray("data");
        if (days.length() != month.lengthOfMonth()) return null;
        StringBuilder flags = new StringBuilder();
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.getJSONObject(i);
            if (!month.atDay(i + 1).toString().equals(day.getString("jyrq"))) return null;
            String flag = day.getString("jybz");
            if (!"0".equals(flag) && !"1".equals(flag)) return null;
            flags.append(flag);
        }
        return flags.toString();
    }

    static JSONArray search(String key) throws IOException, JSONException {
        JSONArray results = new JSONArray();
        Set<String> found = new LinkedHashSet<>();
        Matcher match = SUGGEST.matcher(get(SEARCH + Uri.encode(key), "GBK"));
        if (!match.find()) throw new IOException("搜索数据异常");
        for (String item : match.group(1).split(";")) {
            String[] f = item.split(",", -1);
            if (f.length < 5 || !valid(f[3]) || !found.add(f[3])) continue;
            results.put(new JSONObject().put("code", f[3]).put("name", f[4].isEmpty() ? f[0] : f[4]));
        }
        return results;
    }

    static JSONArray minutes(String code) throws IOException, JSONException {
        String url = "https://web.ifzq.gtimg.cn/appstock/app/day/query?code=" + code;
        return new JSONObject(get(url, "UTF-8")).getJSONObject("data")
                .getJSONObject(code).getJSONArray("data");
    }

    static JSONObject quotes(Collection<String> codes, boolean tencent, MarketTime now)
            throws IOException, JSONException {
        String prefix = tencent ? "https://qt.gtimg.cn/?q=" : "https://hq.sinajs.cn/list=";
        String raw = get(prefix + String.join(",", codes), "GBK");
        Matcher matcher = (tencent ? TENCENT : SINA).matcher(raw);
        JSONObject result = new JSONObject();
        while (matcher.find()) {
            String code = matcher.group(1);
            if (!codes.contains(code)) continue;
            String[] f = matcher.group(2).split(tencent ? "~" : ",", -1);
            JSONObject row;
            if (tencent) row = full(f);
            else if (code.startsWith("gb_")) row = us(f, now);
            else if (code.startsWith("hf_")) row = global(f, true);
            else if (code.startsWith("int_") || code.startsWith("znb_")) row = global(f, false);
            else row = china(f, code);
            if (row != null) result.put(code, row);
        }
        return result;
    }

    // 全球股指直接提供涨跌幅，外盘商品按现价和昨收折算。
    private static JSONObject global(String[] f, boolean commodity) throws JSONException {
        if (f.length < (commodity ? 14 : 4)) return null;
        double price = number(f[commodity ? 0 : 1]);
        if (price <= 0) return null;
        JSONObject row = new JSONObject().put("price", price);
        if (!commodity) {
            double pct = number(f[3].replace("%", ""), Double.NaN);
            return Double.isFinite(pct) ? row.put("pct", pct) : row;
        }
        double previous = number(f[7]);
        if (previous <= 0 || f[13].trim().isEmpty()) return null;
        return row.put("pct", (price - previous) * 100 / previous);
    }

    static String previousChange(String code, String date) throws IOException, JSONException {
        String url = "https://stock2.finance.sina.com.cn/futures/api/openapi.php"
                + "/GlobalFuturesService.getGlobalFuturesDailyKLine?symbol=" + code.substring(3);
        JSONArray days = new JSONObject(get(url, "UTF-8")).getJSONObject("result").getJSONArray("data");
        double last = 0;
        for (int i = days.length() - 1; i >= 0; i--) {
            JSONObject day = days.getJSONObject(i);
            if (day.getString("date").compareTo(date) >= 0) continue;
            double close = day.optDouble("close");
            if (!Double.isFinite(close) || close <= 0) return null;
            if (last > 0) return JSONObject.numberToString((last - close) * 100 / close);
            last = close;
        }
        return null;
    }

    private static double number(String value) {
        return number(value, 0);
    }

    private static double number(String value, double fallback) {
        try {
            double n = Double.parseDouble(value);
            return Double.isFinite(n) ? n : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static JSONObject us(String[] f, MarketTime now) throws JSONException {
        if (f.length < 23 || f[0].trim().isEmpty() || !QuoteTime.recentUs(f[3], now.cn)) return null;
        boolean ext = !"休市".equals(now.us) && !"盘中".equals(now.us) && number(f[21]) > 0;
        double cap = number(f[12]);
        double change = number(f[ext ? 22 : 2], Double.NaN);
        if (cap <= 0 || number(f[ext ? 21 : 1]) <= 0 || !Double.isFinite(change)) return null;
        return new JSONObject().put("cap", cap).put("pct", change);
    }

    private static JSONObject base(String name, double price, double close, String time)
            throws JSONException {
        boolean traded = price > 0;
        if (!traded) price = close;
        return new JSONObject().put("name", name).put("price", price).put("close", close).put("traded", traded)
                .put("pct", Math.round((price - close) * 10000 / close) / 100.0).put("time", time)
                .put("timestamp", QuoteTime.parse(time, MarketTime.CHINA));
    }

    private static JSONObject full(String[] f) throws JSONException {
        if (f.length < 46 || f[1].isEmpty() || number(f[4]) <= 0) return null;
        String t = f[30].replaceFirst("^(....)(..)(..)(..)(..)(..)$", "$1-$2-$3 $4:$5:$6");
        JSONObject q = base(f[1], number(f[3]), number(f[4]), t)
                .put("open", number(f[5])).put("volume", number(f[6]))
                .put("high", number(f[33])).put("low", number(f[34]))
                .put("amount", number(f[37]) * 10000).put("cap", number(f[45]) * 1e8);
        if (!f[38].isEmpty()) q.put("turnover", number(f[38]));
        if (!f[39].isEmpty()) q.put("pe", number(f[39]));
        return q;
    }

    private static JSONObject china(String[] f, String code) throws JSONException {
        if (f.length < 32 || f[0].isEmpty() || number(f[2]) <= 0 || f[30].isEmpty()) return null;
        JSONObject q = base(f[0], number(f[3]), number(f[2]), f[30] + " " + f[31])
                .put("amount", number(f[9]));
        double bid = number(f[6]), ask = number(f[7]);
        double buy = number(f[10]), sell = number(f[20]);
        if (bid == ask || (buy == 0 && sell == 0)) return q;
        boolean widerLimit = code.startsWith("sz30") || code.startsWith("sh68");
        double limit = code.startsWith("bj") ? 30 : widerLimit ? 20 : 10;
        double pct = q.getDouble("pct");
        boolean limited = !f[0].startsWith("N") && !f[0].startsWith("C");
        boolean up = limited && pct >= limit - 0.1 && sell == 0 && ask == 0;
        boolean down = limited && pct <= -limit + 0.1 && buy == 0 && bid == 0;
        return q.put("side", up ? "涨停" : down ? "跌停" : "")
                .put("locked", up ? buy * bid : down ? sell * ask : 0);
    }
}
