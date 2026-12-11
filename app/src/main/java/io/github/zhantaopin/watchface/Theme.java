package io.github.zhantaopin.watchface;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * 四套主题的版式与装饰。布局与主题绑定（一套主题 = 版式 + 配色 + 装饰 + 字体策略），
 * 每套只实现自己的画法，避免「主题 × 布局」的巨型 switch。
 * 所有坐标均为 368×448 设计坐标，Canvas 已由 FaceDrawer 做过缩放平移。
 */
enum Theme {

    /** A 纵向：时间在上、血糖居中、meta/IOB 跟随 */
    OBSIDIAN {
        @Override
        void draw(Canvas c, Paint p, FaceStyle s, FaceDrawer.Data d, boolean preview) {
            FaceDrawer.statusBar(c, p, s, d);
            FaceDrawer.time(c, p, s, d.time, 184, 160, 116, FaceDrawer.CENTER);
            FaceDrawer.value(c, p, s, d, 184, 302, 84, true);
            FaceDrawer.age(c, p, s, d, 184, 340, 22);
            FaceDrawer.iob(c, p, s, d, 184, 368, 20);
            FaceDrawer.eye(c, p, s, d, preview);
            FaceDrawer.lowGlow(c, p, s, d);
        }
    },

    /** D 星愿：时间在上、星环包住血糖、环下珍珠垂坠 */
    STARWISH {
        private final Path starPath = new Path();
        private final Path earPath = new Path();

        @Override
        void draw(Canvas c, Paint p, FaceStyle s, FaceDrawer.Data d, boolean preview) {
            FaceDrawer.statusBar(c, p, s, d);
            float cx = 184, cy = 290, r = 80;

            // 无血糖时不画星环（避免"星星在转但没有数据"的误导）
            if (d.hasBg) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.2f);
                p.setColor(FaceDrawer.withAlpha(s.star, 72));
                c.drawCircle(cx, cy, r, p);
                p.setStyle(Paint.Style.FILL);

                int lit = FaceDrawer.litStars(d);
                int litColor = d.mmolValue < 3.9 ? s.low : d.mmolValue > 10 ? s.bad : s.good;
                for (int i = 0; i < 24; i++) {
                    double a = Math.toRadians(-90 + i * 15);
                    float x = cx + (float) Math.cos(a) * r;
                    float y = cy + (float) Math.sin(a) * r;
                    boolean on = i < lit;
                    starPath.reset();
                    addStar(starPath, x, y, on ? 5.4f : 3.2f);
                    p.setColor(on ? litColor : FaceDrawer.withAlpha(s.star, 120));
                    c.drawPath(starPath, p);
                }
            }

            // 猫耳：星环顶端两颗小三角
            earPath.reset();
            earPath.moveTo(162, 216);
            earPath.lineTo(168, 190);
            earPath.lineTo(178, 206);
            earPath.close();
            earPath.moveTo(190, 206);
            earPath.lineTo(200, 190);
            earPath.lineTo(206, 216);
            earPath.close();
            p.setColor(FaceDrawer.withAlpha(s.good, 230));
            c.drawPath(earPath, p);

            // 珍珠垂坠：挂在环左下，避开环底的时效文字
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.2f);
            p.setColor(FaceDrawer.withAlpha(s.star, 128));
            c.drawLine(132, 362, 128, 376, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(FaceDrawer.withAlpha(s.star, 180));
            c.drawCircle(128, 379, 2.4f, p);
            c.drawCircle(126, 385, 1.8f, p);

            FaceDrawer.time(c, p, s, d.time, 184, 150, 116, FaceDrawer.CENTER);
            FaceDrawer.value(c, p, s, d, 184, 314, 72, true, 0.32f);
            FaceDrawer.age(c, p, s, d, 184, 346, 18);
            FaceDrawer.iob(c, p, s, d, 184, 392, 16);
            FaceDrawer.eye(c, p, s, d, preview);
            FaceDrawer.lowGlow(c, p, s, d);
        }

        private void addStar(Path path, float x, float y, float r) {
            float k = r * 0.3f;
            path.moveTo(x, y - r);
            path.lineTo(x + k, y - k);
            path.lineTo(x + r, y);
            path.lineTo(x + k, y + k);
            path.lineTo(x, y + r);
            path.lineTo(x - k, y + k);
            path.lineTo(x - r, y);
            path.lineTo(x - k, y - k);
            path.close();
        }
    },

    /** B 双栏：时间左上、箭头在右上、分割线、血糖主区、IOB/COB 底部左右 */
    CREAM {
        @Override
        void draw(Canvas c, Paint p, FaceStyle s, FaceDrawer.Data d, boolean preview) {
            FaceDrawer.statusBar(c, p, s, d);
            FaceDrawer.time(c, p, s, d.time, 24, 112, 72, FaceDrawer.LEFT);
            if (d.hasBg && !d.hidden) {
                FaceDrawer.trendArrow(c, p, 218, 95, 40, d.arrow,
                        FaceDrawer.withAlpha(s.good, d.stale ? 153 : 255));
            }

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f);
            p.setColor(FaceDrawer.withAlpha(s.sub, 110));
            c.drawLine(20, 170, 348, 170, p);
            p.setStyle(Paint.Style.FILL);

            FaceDrawer.value(c, p, s, d, 184, 302, 84, false);
            FaceDrawer.age(c, p, s, d, 184, 344, 22);
            if (d.hasBg && !d.hidden) {
                FaceDrawer.txt(c, p, d.iobText, 96, 376, 22, s.meta, FaceDrawer.REGULAR, FaceDrawer.CENTER);
                FaceDrawer.txt(c, p, d.cobText, 272, 376, 22, s.meta, FaceDrawer.REGULAR, FaceDrawer.CENTER);
            }
            FaceDrawer.eye(c, p, s, d, preview);
            FaceDrawer.lowGlow(c, p, s, d);
        }
    },

    /** C 圆环：时间收进顶部圆环，血糖在环下 */
    NIGHT {
        @Override
        void draw(Canvas c, Paint p, FaceStyle s, FaceDrawer.Data d, boolean preview) {
            FaceDrawer.statusBar(c, p, s, d);
            float cx = 184, cy = 140, r = 92;

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f);
            p.setColor(s.good);
            c.drawCircle(cx, cy, r, p);

            // 除 12 点外的 11 个刻度，12 点留一条稍长的点缀线
            p.setStrokeWidth(2f);
            p.setColor(s.sub);
            for (int i = 1; i < 12; i++) {
                double a = Math.toRadians(i * 30.0);
                float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
                c.drawLine(cx + cos * r, cy + sin * r,
                        cx + cos * (r - 10), cy + sin * (r - 10), p);
            }
            p.setColor(s.good);
            c.drawLine(cx, cy - r, cx, cy - r + 12, p);
            p.setStyle(Paint.Style.FILL);

            FaceDrawer.time(c, p, s, d.time, 184, 160, 58, FaceDrawer.CENTER);
            FaceDrawer.value(c, p, s, d, 184, 302, 84, true);
            FaceDrawer.age(c, p, s, d, 184, 340, 22);
            FaceDrawer.iob(c, p, s, d, 184, 366, 20);
            FaceDrawer.eye(c, p, s, d, preview);
            FaceDrawer.lowGlow(c, p, s, d);
        }
    };

    /** 按主题绘制主区（不含背景图） */
    abstract void draw(Canvas c, Paint p, FaceStyle s, FaceDrawer.Data d, boolean preview);
}
