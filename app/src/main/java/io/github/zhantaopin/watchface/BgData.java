package io.github.zhantaopin.watchface;

import android.content.SharedPreferences;

/**
 * 数据源三选一（AAPS 广播 / 欧态广播 / Nightscout 网络）与读取。
 * 各源分开存键，表盘只读当前选中源，避免两种广播互相覆盖。
 */
final class BgData {

    static final String SRC_AAPS = "aaps";
    static final String SRC_OTT = "ottai";
    static final String SRC_NS = "ns";

    private BgData() {
    }

    static String src(SharedPreferences p) {
        String s = p.getString("src", SRC_AAPS);
        return SRC_OTT.equals(s) || SRC_NS.equals(s) ? s : SRC_AAPS;
    }

    static String name(SharedPreferences p) {
        String s = src(p);
        if (SRC_OTT.equals(s)) {
            return "欧态";
        }
        return SRC_NS.equals(s) ? "Nightscout" : "AAPS";
    }

    /** 当前源最近一次数据的时间戳；0 表示从未收到 */
    static long time(SharedPreferences p) {
        String s = src(p);
        if (SRC_OTT.equals(s)) {
            return p.getLong("ott_time", 0);
        }
        return SRC_NS.equals(s) ? p.getLong("ns_time", 0) : p.getLong("aaps_time", 0);
    }

    static boolean has(SharedPreferences p) {
        return time(p) > 0;
    }

    static float mgdl(SharedPreferences p) {
        String s = src(p);
        if (SRC_OTT.equals(s)) {
            return p.getFloat("ott_mgdl", 0f);
        }
        return SRC_NS.equals(s) ? p.getFloat("ns_mgdl", 0f) : p.getFloat("aaps_mgdl", 0f);
    }

    static String arrow(SharedPreferences p) {
        String s = src(p);
        if (SRC_OTT.equals(s)) {
            return p.getString("ott_arrow", "NONE");
        }
        return SRC_NS.equals(s) ? p.getString("ns_arrow", "NONE")
                : p.getString("aaps_arrow", "NONE");
    }

    /** 欧态与 Nightscout 是传感器原始值，需叠加用户偏移；AAPS 广播值已含偏移 */
    static boolean needsOffset(SharedPreferences p) {
        return !SRC_AAPS.equals(src(p));
    }

    static double effMgdl(SharedPreferences p) {
        double mgdl = mgdl(p);
        return needsOffset(p) ? mgdl + p.getFloat("offset", 0f) * 18.0 : mgdl;
    }

    /** IOB/COB 与血糖源无关：AAPS 广播与 NS devicestatus 谁新用谁 */
    static float iob(SharedPreferences p) {
        return p.getFloat("iob", -1f);
    }

    static float cob(SharedPreferences p) {
        return p.getFloat("cob", -1f);
    }

    /** 诊断页原文：选中 NS 时看 NS 响应，否则看最近一次广播 */
    static String raw(SharedPreferences p) {
        String s = SRC_NS.equals(src(p)) ? p.getString("ns_sniff", "")
                : p.getString("sniff", "");
        return s == null ? "" : s;
    }

    /** 旧版单一 bg_* 键迁移到分源键，并把选择固定成升级前的来源 */
    static void migrate(SharedPreferences p) {
        if (p.getBoolean("src_migrated", false)) {
            return;
        }
        SharedPreferences.Editor ed = p.edit();
        if (p.contains("bg_mgdl")) {
            boolean ott = "ottai".equals(p.getString("bg_src", "aaps"));
            String k = ott ? "ott_" : "aaps_";
            ed.putFloat(k + "mgdl", p.getFloat("bg_mgdl", 0f));
            ed.putLong(k + "time", p.getLong("bg_time", 0));
            ed.putString(k + "arrow", p.getString("bg_arrow", "NONE"));
            ed.putString("src", ott ? SRC_OTT : SRC_AAPS);
            ed.remove("bg_mgdl").remove("bg_time").remove("bg_arrow")
                    .remove("bg_delta").remove("bg_has_delta").remove("bg_src");
        }
        ed.putBoolean("src_migrated", true).apply();
    }
}
