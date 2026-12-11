package io.github.zhantaopin.watchface;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 表盘绘制入口。
 * 设计基准 368×448：unit = min(w/368, h/448)，在 368×448 屏上 unit=1、设计值即实际像素，
 * 其他尺寸按比例居中（不再用 shortSide/448，避免被屏幕高度拖小）。
 * 版式固定三段：顶部状态条（日期 / 电量，基线 34）→ 主区 48~392 → 底部 dock 400~440。
 */
public final class FaceDrawer {

    /** 设计基准尺寸 */
    public static final float DW = 368f;
    public static final float DH = 448f;

    /** 命中结果 */
    public static final int HIT_NONE = 0;
    public static final int HIT_EYE = 1;
    public static final int HIT_STAR = 2;

    /** 眼睛图标中心（设计坐标），热区 48×48 */
    public static final float EYE_CX = 330f;
    public static final float EYE_CY = 330f;
    private static final float EYE_HOT = 24f;

    /** 星愿星环命中区：半径外扩 20 */
    private static final float STAR_CX = 184f;
    private static final float STAR_CY = 292f;
    private static final float STAR_R = 80f;

    static final Paint.Align CENTER = Paint.Align.CENTER;
    static final Paint.Align LEFT = Paint.Align.LEFT;
    static final Paint.Align RIGHT = Paint.Align.RIGHT;

    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** 常规字重（Theme 里画 IOB/COB 用） */
    static final Typeface REGULAR = Typeface.DEFAULT;

    /** 复用对象：避免每帧 new Paint/RectF/Path */
    private static final Path sPath = new Path();
    private static final RectF sTmp = new RectF();
    private static final RectF sEyeRect = new RectF();  // 设计坐标
    private static final RectF sStarRect = new RectF();

    private static final SimpleDateFormat TIME_FMT =
            new SimpleDateFormat("HH:mm", Locale.getDefault());
    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("M月d日 E", Locale.CHINA);

    private static Bitmap sBg;
    private static String sBgKey;

    private static int sBattery = -1;
    private static long sBatteryAt;

    /** 星环轻触后临时显示数字的截止时间（星光模式覆盖 8 秒） */
    private static long sRevealUntil;

    private static float sUnit = 1f;
    private static float sOffX;
    private static float sOffY;

    private FaceDrawer() {
    }

    /** 趋势枚举 → 箭头符号，未知返回 ?（通知栏也会用到） */
    public static String arrowText(String name) {
        if (name == null) {
            return "?";
        }
        switch (name) {
            case "TripleUp":
                return "↑↑↑";
            case "DoubleUp":
                return "↑↑";
            case "SingleUp":
                return "↑";
            case "FortyFiveUp":
                return "↗";
            case "Flat":
                return "→";
            case "FortyFiveDown":
                return "↘";
            case "SingleDown":
                return "↓";
            case "DoubleDown":
                return "↓↓";
            case "TripleDown":
                return "↓↓↓";
            default:
                return "?";
        }
    }

    /** 星环轻触：临时显示血糖数字 8 秒（覆盖星光模式） */
    public static void revealStar() {
        sRevealUntil = System.currentTimeMillis() + 8_000L;
    }

    /** 命中判定：先眼睛后星环，坐标为表盘 View 像素 */
    public static int hit(float x, float y) {
        if (sUnit <= 0f) {
            return HIT_NONE;
        }
        float dx = (x - sOffX) / sUnit;
        float dy = (y - sOffY) / sUnit;
        if (sEyeRect.contains(dx, dy)) {
            return HIT_EYE;
        }
        if (sStarRect.contains(dx, dy)) {
            return HIT_STAR;
        }
        return HIT_NONE;
    }

    /** 桌面时钟：读真实数据绘制 */
    public static void draw(Canvas c, Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("wf", Context.MODE_PRIVATE);
        FaceStyle style = FaceStyle.current(p);
        int w = c.getWidth(), h = c.getHeight();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        drawBackground(c, ctx, p, style, w, h, paint);
        sUnit = Math.min(w / DW, h / DH);
        sOffX = (w - DW * sUnit) / 2f;
        sOffY = (h - DH * sUnit) / 2f;
        sEyeRect.set(EYE_CX - EYE_HOT, EYE_CY - EYE_HOT, EYE_CX + EYE_HOT, EYE_CY + EYE_HOT);
        sStarRect.set(STAR_CX - STAR_R - 20, STAR_CY - STAR_R - 20,
                STAR_CX + STAR_R + 20, STAR_CY + STAR_R + 20);
        c.save();
        c.translate(sOffX, sOffY);
        c.scale(sUnit, sUnit);
        style.theme.draw(c, paint, style, Data.load(p, battery(ctx)), false);
        c.restore();
    }

    /** 缩略图：固定样例数据、不读背景图，不写入命中区 */
    public static void drawPreview(Canvas c, FaceStyle style) {
        drawPreview(c, style, false);
    }

    /** 预览：starHide 用于让设置页顶部预览条与「星光模式」状态一致 */
    public static void drawPreview(Canvas c, FaceStyle style, boolean starHide) {
        int w = c.getWidth(), h = c.getHeight();
        float u = Math.min(w / DW, h / DH);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(style.bg);
        c.drawRect(0, 0, w, h, paint);
        c.save();
        c.translate((w - DW * u) / 2f, (h - DH * u) / 2f);
        c.scale(u, u);
        Data d = Data.sample();
        d.starHide = starHide;
        style.theme.draw(c, paint, style, d, true);
        c.restore();
    }

    /** 当前数据的一句话摘要（设置页预览条用） */
    public static String summary(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("wf", Context.MODE_PRIVATE);
        Data d = Data.load(p, battery(ctx));
        String bg = d.hasBg
                ? (d.mmol ? String.format(Locale.US, "%.1f", d.shown) + " mmol/L"
                : String.valueOf((int) Math.round(d.shown)) + " mg/dL")
                : "未收到血糖";
        String age = d.hasBg ? " · " + d.ageText : "";
        String bat = d.battery >= 0 ? " · 电量 " + d.battery + "%" : "";
        return bg + age + bat;
    }

    // ---------------- 部件（供 Theme 调用，设计坐标） ----------------

    /** 顶部状态条：左日期、右电量，四套主题共用 */
    static void statusBar(Canvas c, Paint p, FaceStyle s, Data d) {
        txt(c, p, d.date, 22, 34, 20, s.sub, Typeface.DEFAULT, LEFT);
        txt(c, p, d.battery >= 0 ? d.battery + "%" : "?", 346, 34, 20,
                batteryColor(s, d), Typeface.DEFAULT, RIGHT);
    }

    /** 时间：light 字重，大字号收紧字距 */
    static void time(Canvas c, Paint p, FaceStyle s, String text, float x, float y,
                     float size, Paint.Align align) {
        drawText(c, p, text, x, y, size, s.fg, LIGHT, align, -0.02f);
    }

    /** 血糖数字 + 独立趋势箭头，整组水平居中；低血糖/陈旧数据强制显示 */
    static void value(Canvas c, Paint p, FaceStyle s, Data d, float cx, float base,
                      float size, boolean showArrow) {
        value(c, p, s, d, cx, base, size, showArrow, 0.44f);
    }

    /** arrowScale 用于星愿：环内宽度有限，箭头要略小才不贴环 */
    static void value(Canvas c, Paint p, FaceStyle s, Data d, float cx, float base,
                      float size, boolean showArrow, float arrowScale) {
        if (!d.hasBg) {
            txt(c, p, "未收到血糖", cx, base, 28, s.meta, MEDIUM, CENTER);
            return;
        }
        if (d.hidden || (d.starHide && !d.low && !d.stale)) {
            return;
        }
        int color = d.valueColor(s);
        if (d.stale) {
            color = withAlpha(color, 150);
        }
        String v = d.valueText();
        p.setTypeface(MEDIUM);
        p.setTextSize(size);
        p.setTextAlign(LEFT);
        p.setLetterSpacing(-0.01f);
        p.setStyle(Paint.Style.FILL);
        float vw = p.measureText(v);
        float arrowSize = size * arrowScale;
        float gap = size * 0.16f;
        float total = showArrow ? vw + gap + arrowSize * 0.95f : vw;
        float left = cx - total / 2f;
        p.setColor(color);
        c.drawText(v, left, base, p);
        p.setLetterSpacing(0f);
        if (showArrow) {
            trendArrow(c, p, left + vw + gap, base - size * 0.13f, arrowSize, d.arrow, color);
        }
    }

    /** 时效：刚刚 / N′前（>15 分钟即为陈旧数据，数字会被强制显示） */
    static void age(Canvas c, Paint p, FaceStyle s, Data d, float x, float y, float size) {
        if (!d.hasBg || d.hidden) {
            return;
        }
        txt(c, p, d.ageText, x, y, size, s.sub, Typeface.DEFAULT, CENTER);
    }

    /** IOB · COB（已去掉 IOB/COB 前缀文字） */
    static void iob(Canvas c, Paint p, FaceStyle s, Data d, float x, float y, float size) {
        if (!d.hasBg || d.hidden) {
            return;
        }
        txt(c, p, d.iobLine(), x, y, size, s.dim, Typeface.DEFAULT, CENTER);
    }

    /** 眼睛图标（隐私开关），热区 48×48 由 draw() 写入 */
    static void eye(Canvas c, Paint p, FaceStyle s, Data d, boolean preview) {
        if (preview) {
            return;
        }
        int color = withAlpha(s.meta, 140);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f);
        p.setColor(color);
        sTmp.set(EYE_CX - 13, EYE_CY - 8, EYE_CX + 13, EYE_CY + 8);
        c.drawOval(sTmp, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(EYE_CX, EYE_CY, 4f, p);
        if (d.hidden) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f);
            c.drawLine(EYE_CX - 14, EYE_CY + 10, EYE_CX + 14, EYE_CY - 10, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    /** < 3.0 时屏幕边缘柔光呼吸：按分钟相位，不做逐帧动画 */
    static void lowGlow(Canvas c, Paint p, FaceStyle s, Data d) {
        if (!d.severe) {
            return;
        }
        float phase = (System.currentTimeMillis() % 60_000L) / 60_000f;
        float wave = 0.5f + 0.5f * (float) Math.sin(phase * 2 * Math.PI);
        int base = (int) (34 + 76 * wave);
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 4; i++) {
            p.setStrokeWidth(13f);
            p.setColor(withAlpha(s.low, Math.max(6, base - i * 8)));
            sTmp.set(5 + i * 5, 5 + i * 5, DW - 5 - i * 5, DH - 5 - i * 5);
            c.drawRoundRect(sTmp, 22, 22, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** 趋势箭头：独立绘制，不拼进数字字符串 */
    static void trendArrow(Canvas c, Paint p, float x, float baseY, float size,
                           String name, int color) {
        float angle;
        int chevrons = 1;
        if ("Flat".equals(name)) {
            angle = 0;
        } else if ("FortyFiveUp".equals(name)) {
            angle = -45;
        } else if ("SingleUp".equals(name)) {
            angle = -90;
        } else if ("FortyFiveDown".equals(name)) {
            angle = 45;
        } else if ("SingleDown".equals(name)) {
            angle = 90;
        } else if ("DoubleUp".equals(name)) {
            angle = -90;
            chevrons = 2;
        } else if ("TripleUp".equals(name)) {
            angle = -90;
            chevrons = 3;
        } else if ("DoubleDown".equals(name)) {
            angle = 90;
            chevrons = 2;
        } else if ("TripleDown".equals(name)) {
            angle = 90;
            chevrons = 3;
        } else {
            txt(c, p, "?", x + size * 0.3f, baseY, size, color, MEDIUM, CENTER);
            return;
        }
        float cy = baseY - size * 0.35f;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, size * 0.1f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);

        float len = size * 0.8f;
        float head = size * 0.3f;
        c.save();
        c.translate(x, cy);
        c.rotate(angle);
        sPath.reset();
        sPath.moveTo(0, 0);
        sPath.lineTo(len - head * 0.2f, 0);
        for (int i = 0; i < chevrons; i++) {
            float bx = len - i * head * 0.85f;
            sPath.moveTo(bx - head, -head);
            sPath.lineTo(bx, 0);
            sPath.lineTo(bx - head, head);
        }
        c.drawPath(sPath, p);
        c.restore();
        p.setStyle(Paint.Style.FILL);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeJoin(Paint.Join.MITER);
    }

    /** 星愿星环点亮颗数：低血糖 0~4、目标 5~16、偏高 17~24 */
    static int litStars(Data d) {
        if (!d.hasBg) {
            return 0;
        }
        double v = d.mmolValue;
        if (v < 3.9) {
            return Math.max(1, Math.min(4, (int) Math.round(v / 3.9 * 4)));
        }
        if (v <= 10) {
            return 5 + (int) Math.round((v - 3.9) / (10 - 3.9) * 11);
        }
        return Math.min(24, 17 + (int) Math.round(Math.min(1.0, (v - 10) / 6.0) * 7));
    }

    // ---------------- 工具 ----------------

    static void txt(Canvas c, Paint p, String s, float x, float y, float size,
                    int color, Typeface tf, Paint.Align align) {
        drawText(c, p, s, x, y, size, color, tf, align, 0f);
    }

    private static void drawText(Canvas c, Paint p, String s, float x, float y, float size,
                                 int color, Typeface tf, Paint.Align align, float spacing) {
        if (s == null || s.isEmpty()) {
            return;
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setTextAlign(align);
        p.setLetterSpacing(spacing);
        c.drawText(s, x, y, p);
        p.setLetterSpacing(0f);
        p.setTextAlign(Paint.Align.LEFT);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    private static int batteryColor(FaceStyle s, Data d) {
        return d.battery >= 0 && d.battery < 20 ? s.bad : s.sub;
    }

    // ---------------- 背景 ----------------

    /** 换背景后调用，强制下次重绘重新解码 */
    public static void invalidateBg() {
        sBg = null;
        sBgKey = null;
    }

    /** 背景图实际像素尺寸（只读文件头，不解码像素），无背景返回 null */
    public static int[] bgPixelSize(Context ctx) {
        String path = ctx.getSharedPreferences("wf", Context.MODE_PRIVATE)
                .getString("wf_bg", null);
        if (path == null) {
            return null;
        }
        File f = new File(path);
        if (!f.exists()) {
            return null;
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) {
            return null;
        }
        return new int[]{o.outWidth, o.outHeight};
    }

    /**
     * 背景按目标尺寸采样解码：此前 inSampleSize=1 全尺寸解码，
     * 一张 1600×1600 的图约占 10MB，且每次换图不回收旧 Bitmap。
     */
    private static Bitmap background(Context ctx, int targetW, int targetH) {
        String path = ctx.getSharedPreferences("wf", Context.MODE_PRIVATE)
                .getString("wf_bg", null);
        if (path == null) {
            return null;
        }
        File f = new File(path);
        if (!f.exists()) {
            return null;
        }
        String key = path + ":" + f.lastModified() + ":" + targetW + "x" + targetH;
        if (sBg != null && key.equals(sBgKey)) {
            return sBg;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int sample = 1;
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            int need = Math.max(1, Math.min(targetW, targetH));
            int side = Math.min(bounds.outWidth, bounds.outHeight);
            while (side / (sample * 2) >= need) {
                sample *= 2;
            }
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap next = BitmapFactory.decodeFile(path, o);
        Bitmap old = sBg;
        sBg = next;
        sBgKey = next != null ? key : null;
        if (old != null && old != next) {
            old.recycle();
        }
        return next;
    }

    private static void drawBackground(Canvas c, Context ctx, SharedPreferences p,
                                       FaceStyle style, int w, int h, Paint paint) {
        Bitmap bg = background(ctx, w, h);
        paint.setStyle(Paint.Style.FILL);
        if (bg != null) {
            // stretch（拉伸变形）已在 V3 删除，历史值一律按 cover 处理
            String mode = p.getString("wf_bg_mode", "cover");
            paint.setColor(Color.BLACK);
            c.drawRect(0, 0, w, h, paint);
            paint.setFilterBitmap(true);
            float bw = bg.getWidth(), bh = bg.getHeight();
            boolean cover = !"contain".equals(mode);
            float s = cover ? Math.max(w / bw, h / bh) : Math.min(w / bw, h / bh);
            float dw = bw * s, dh = bh * s;
            float offX = (w - dw) / 2f;
            float offY = (h - dh) / 2f;
            if (cover) {
                offX += p.getFloat("wf_bg_dx", 0f) * w;
                offY += p.getFloat("wf_bg_dy", 0f) * h;
            }
            c.drawBitmap(bg, null, new RectF(offX, offY, offX + dw, offY + dh), paint);
            paint.setFilterBitmap(false);
        } else {
            paint.setColor(style.bg);
            c.drawRect(0, 0, w, h, paint);
        }
    }

    // ---------------- 电池 ----------------

    /** 电池百分比：缓存 60 秒，避免每帧 registerReceiver(null) */
    private static int battery(Context ctx) {
        long now = System.currentTimeMillis();
        if (sBattery >= 0 && now - sBatteryAt < 60_000L) {
            return sBattery;
        }
        try {
            Intent it = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (it != null) {
                int level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                sBattery = level >= 0 && scale > 0 ? level * 100 / scale : -1;
                sBatteryAt = now;
            }
        } catch (Throwable ignored) {
            // 读不到时保留上一次的值
        }
        return sBattery;
    }

    // ---------------- 数据快照 ----------------

    /** 一次绘制所需的数据快照（真实数据或缩略图样例） */
    static final class Data {
        String time, date, arrow, ageText;
        String iobText, cobText;
        boolean hasBg, hidden, starHide, mmol, low, severe, stale;
        double mmolValue, shown;
        int battery;

        static Data load(SharedPreferences p, int battery) {
            Data d = new Data();
            Date now = new Date();
            d.time = TIME_FMT.format(now);
            d.date = DATE_FMT.format(now);
            d.battery = battery;
            d.hidden = p.getBoolean("wf_bg_hide", false);
            d.starHide = p.getBoolean("wf_star_mode", false)
                    && FaceStyle.current(p).theme == Theme.STARWISH
                    && System.currentTimeMillis() >= sRevealUntil;
            d.hasBg = p.contains("bg_mgdl");
            if (!d.hasBg) {
                return d;
            }
            double mgdl = p.getFloat("bg_mgdl", 0);
            boolean fromAaps = "aaps".equals(p.getString("bg_src", "aaps"));
            float offsetMmol = p.getFloat("offset", 0f);
            // AAPS 源已含偏移；欧态源叠加用户偏移
            double effMgdl = fromAaps ? mgdl : mgdl + offsetMmol * 18.0;
            d.mmolValue = effMgdl / 18.0;
            d.mmol = "mmol".equals(p.getString("unit", "mmol"));
            d.shown = d.mmol ? d.mmolValue : effMgdl;
            d.arrow = p.getString("bg_arrow", "NONE");
            long ageMin = (System.currentTimeMillis() - p.getLong("bg_time", 0)) / 60_000L;
            d.ageText = ageMin < 1 ? "刚刚" : ageMin + "′前";
            d.stale = ageMin > 15;
            d.low = d.mmolValue <= 3.9;
            d.severe = d.mmolValue < 3.0;
            float iob = p.getFloat("iob", -1);
            float cob = p.getFloat("cob", -1);
            // 前缀文字已删除，只留数值与单位
            if (iob >= 0) {
                d.iobText = String.format(Locale.US, "%.1fU", iob);
            }
            if (cob >= 0) {
                d.cobText = String.format(Locale.US, "%.0fg", cob);
            }
            return d;
        }

        static Data sample() {
            Data d = new Data();
            d.time = "10:24";
            d.date = "12月12日 周六";
            d.hasBg = true;
            d.mmol = true;
            d.mmolValue = 6.8;
            d.shown = 6.8;
            d.arrow = "FortyFiveUp";
            d.ageText = "3′前";
            d.iobText = "1.2U";
            d.cobText = "15g";
            d.battery = 78;
            return d;
        }

        String valueText() {
            return mmol ? String.format(Locale.US, "%.1f", shown)
                    : String.valueOf((int) Math.round(shown));
        }

        int valueColor(FaceStyle s) {
            if (mmolValue < 3.9) {
                return s.low;
            }
            return mmolValue > 13.9 ? s.bad : s.good;
        }

        String iobLine() {
            if (iobText != null && cobText != null) {
                return iobText + " · " + cobText;
            }
            return iobText != null ? iobText : cobText;
        }
    }
}
