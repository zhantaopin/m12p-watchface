package io.github.zhantaopin.watchface;

import android.content.SharedPreferences;

/**
 * 表盘主题数据：4 套成套设计（配色 + 版式 + 装饰绑定在一起），
 * 不再是 v2.3 的「3 布局 × 4 配色 = 12 套换色」。
 * 选中项 id 存入 prefs "wf_face_style"；v2.3 的旧 id（a_0、c_3 等）统一回退曜石黑。
 */
public final class FaceStyle {

    public final String id;
    public final String name;
    public final Theme theme;
    public final int bg;   // 无背景图时的底色
    public final int fg;   // 时间/主文字
    public final int sub;  // 日期/电量/时效
    public final int meta; // 次要说明
    public final int dim;  // IOB/COB 等最弱信息
    public final int good; // 正常区间
    public final int bad;  // 偏高
    public final int low;  // 偏低（冷色，与偏高明显区分）
    public final int star; // 星愿星点色

    private FaceStyle(String id, String name, Theme theme, int bg, int fg, int sub,
                      int meta, int dim, int good, int bad, int low, int star) {
        this.id = id;
        this.name = name;
        this.theme = theme;
        this.bg = bg;
        this.fg = fg;
        this.sub = sub;
        this.meta = meta;
        this.dim = dim;
        this.good = good;
        this.bad = bad;
        this.low = low;
        this.star = star;
    }

    /** 曜石黑：日常默认，纯黑底最高对比 */
    public static final FaceStyle OBSIDIAN = new FaceStyle("obsidian", "曜石黑", Theme.OBSIDIAN,
            0xFF000000, 0xFFF2F2F2, 0xFF8E8E93, 0xFF8E8E93, 0xFF6E6E73,
            0xFF4CAF50, 0xFFFF6B6B, 0xFF64B5F6, 0xFF4CAF50);

    /** 星愿：薰衣草紫，猫耳 + 星环 + 珍珠垂坠 */
    public static final FaceStyle STARWISH = new FaceStyle("starwish", "星愿", Theme.STARWISH,
            0xFF17142B, 0xFFF1F0FF, 0xFFA9A2D0, 0xFFA9A2D0, 0xFF8C84B8,
            0xFFB9A6FF, 0xFFFF9EC4, 0xFF8FD3FF, 0xFFB9A6FF);

    /** 奶白：白天户外，浅底深字 */
    public static final FaceStyle CREAM = new FaceStyle("cream", "奶白", Theme.CREAM,
            0xFFF4F4F6, 0xFF1C1C1E, 0xFF6B6B70, 0xFF6B6B70, 0xFF8A8A90,
            0xFF2E7D32, 0xFFC62828, 0xFF1565C0, 0xFF2E7D32);

    /** 夜光：夜间低亮，荧光绿环 */
    public static final FaceStyle NIGHT = new FaceStyle("night", "夜光", Theme.NIGHT,
            0xFF000000, 0xFF9BE15D, 0xFF6E9440, 0xFF6E9440, 0xFF55702F,
            0xFF9BE15D, 0xFFFFB74D, 0xFF4FC3F7, 0xFF9BE15D);

    public static final FaceStyle[] ALL = {OBSIDIAN, STARWISH, CREAM, NIGHT};

    public static FaceStyle byId(String id) {
        if (id != null) {
            for (FaceStyle s : ALL) {
                if (s.id.equals(id)) {
                    return s;
                }
            }
        }
        return OBSIDIAN;
    }

    public static FaceStyle current(SharedPreferences p) {
        return byId(p.getString("wf_face_style", OBSIDIAN.id));
    }
}
