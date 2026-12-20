package io.github.zhantaopin.watchface;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * Nightscout 拉取：entries 取最新 sgv，devicestatus 取 IOB/COB。
 * 只在小屏手表上做两次轻量 GET，超时 8 秒，失败保留上次成功值。
 */
final class NsClient {

    static final String K_URL = "ns_url";
    static final String K_TOKEN = "ns_token";
    static final String K_ERR = "ns_err";
    static final String K_ERR_AT = "ns_err_at";
    static final String K_OK_AT = "ns_ok_at";

    interface Cb {
        void done(boolean ok, String msg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean busy;

    private NsClient() {
    }

    static boolean configured(SharedPreferences p) {
        return !p.getString(K_URL, "").trim().isEmpty();
    }

    static boolean busy() {
        return busy;
    }

    /** 后台拉一次；cb 在主线程回调，msg 给设置页直接展示 */
    static void fetchAsync(Context ctx, Cb cb) {
        if (busy) {
            return;
        }
        busy = true;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            String msg;
            try {
                msg = fetch(app.getSharedPreferences("wf", Context.MODE_PRIVATE));
                ok = true;
            } catch (Exception e) {
                msg = e.getMessage() == null ? "请求失败" : e.getMessage();
                SharedPreferences p = app.getSharedPreferences("wf", Context.MODE_PRIVATE);
                p.edit().putString(K_ERR, msg).putLong(K_ERR_AT, System.currentTimeMillis()).apply();
            }
            busy = false;
            final boolean okF = ok;
            final String msgF = msg;
            MAIN.post(() -> cb.done(okF, msgF));
        }, "ns-fetch").start();
    }

    /** 同步执行（调用方需在后台线程），返回成功摘要；失败抛异常 */
    private static String fetch(SharedPreferences p) throws Exception {
        String base = norm(p.getString(K_URL, ""));
        String token = p.getString(K_TOKEN, "").trim();
        String entries = get(base + "/api/v1/entries.json?count=2" + auth(token));

        JSONArray arr = new JSONArray(entries);
        double sgv = -1;
        long date = 0;
        String dir = "NONE";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !"sgv".equals(o.optString("type"))) {
                continue;
            }
            long d = o.optLong("date", 0);
            double v = o.optDouble("sgv", -1);
            if (v > 0 && d >= date) {
                date = d;
                sgv = v;
                dir = o.optString("direction", "NONE");
            }
        }
        if (sgv <= 0) {
            throw new IllegalStateException("接口无 sgv 数据");
        }
        long now = System.currentTimeMillis();
        String arrow = arrowValue(dir);

        SharedPreferences.Editor ed = p.edit();
        ed.putFloat("ns_mgdl", (float) sgv);
        ed.putLong("ns_time", date > 0 ? date : now);
        ed.putString("ns_arrow", arrow);
        ed.putString(K_ERR, "");
        ed.putLong(K_OK_AT, now);

        // devicestatus 拿不到 IOB/COB 不影响血糖显示
        String extra = "";
        try {
            String ds = get(base + "/api/v1/devicestatus.json?count=1" + auth(token));
            JSONObject o = new JSONArray(ds).optJSONObject(0);
            JSONObject loop = o == null ? null : o.optJSONObject("openaps");
            double iob = loop == null || loop.optJSONObject("iob") == null
                    ? Double.NaN : loop.optJSONObject("iob").optDouble("iob", Double.NaN);
            double cob = loop == null || loop.optJSONObject("suggested") == null
                    ? Double.NaN : loop.optJSONObject("suggested").optDouble("COB", Double.NaN);
            long dsTime = o == null ? 0 : o.optLong("date", 0);
            if (!Double.isNaN(iob) && dsTime >= p.getLong("iob_time", 0)) {
                ed.putFloat("iob", (float) iob);
                ed.putLong("iob_time", dsTime);
            }
            if (!Double.isNaN(cob) && dsTime >= p.getLong("cob_time", 0)) {
                ed.putFloat("cob", (float) cob);
                ed.putLong("cob_time", dsTime);
            }
            extra = "\nIOB " + (Double.isNaN(iob) ? "?" : fmt1(iob))
                    + " COB " + (Double.isNaN(cob) ? "?" : fmt1(cob));
        } catch (Exception ignored) {
            extra = "\nIOB/COB 未取到";
        }
        String sniff = "Nightscout entries → sgv=" + (int) sgv + " " + arrow
                + "\n" + trim(entries, 200) + extra;
        ed.putString("ns_sniff", sniff);
        ed.apply();

        float offset = p.getFloat("offset", 0f);
        double eff = (sgv + offset * 18.0) / 18.0;
        String mmol = String.format(Locale.US, "%.1f", eff);
        String offTip = offset == 0f ? ""
                : "（原始 " + String.format(Locale.US, "%.1f", sgv / 18.0)
                + " + 偏移 " + String.format(Locale.US, "%.2f", offset) + "）";
        return "已更新 " + mmol + " mmol/L" + offTip + " · " + dir + extra.replace("\n", " · ");
    }

    /** 地址归一：补 https://、去尾部 /、去误粘的接口路径 */
    static String norm(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        int q = s.indexOf('?');
        if (q > 0) {
            s = s.substring(0, q);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String auth(String token) {
        if (token.isEmpty()) {
            return "";
        }
        try {
            return "&token=" + URLEncoder.encode(token, "UTF-8");
        } catch (Exception e) {
            return "&token=" + token;
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "watchface/3.1");
        int code = c.getResponseCode();
        if (code == 401 || code == 403) {
            c.disconnect();
            throw new IllegalStateException("Token 无效 (" + code + ")");
        }
        if (code != 200) {
            c.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line);
            }
        } finally {
            c.disconnect();
        }
        return sb.toString();
    }

    /** Nightscout direction 与 AAPS slopeArrow 同名，个别旧站点给的是中文/缩写时兜底 */
    private static String arrowValue(String dir) {
        if (dir == null || dir.isEmpty()) {
            return "NONE";
        }
        switch (dir) {
            case "Flat":
            case "FortyFiveUp":
            case "SingleUp":
            case "DoubleUp":
            case "TripleUp":
            case "FortyFiveDown":
            case "SingleDown":
            case "DoubleDown":
            case "TripleDown":
                return dir;
            case "NONE":
            case "NOT COMPUTABLE":
            case "RATE OUT OF RANGE":
                return "NONE";
            default:
                return "NONE";
        }
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String trim(String s, int n) {
        if (s == null) {
            return "";
        }
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
