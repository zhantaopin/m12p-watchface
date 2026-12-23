package io.github.zhantaopin.watchface;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 全屏时钟（主模式）：打开即表盘；右上角小按钮进入编辑界面。
 * 编辑界面 V3 改为单页 5 组（表盘主题 / 背景 / 数据 / 桌面与权限 / 诊断），
 * 顶部固定实时预览条，预览页与嗅探页整页删除。
 */
public class MainActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences p;
    private boolean clockMode = true;

    private ClockView clockView;
    private FrameLayout rootLayout;
    private HorizontalScrollView pager;
    private LinearLayout drawerList;
    private View dock;
    private Button menuBtn;

    // 设置单页
    private LinearLayout settingsPage, settingsList;
    private LinearLayout subBox, subContent;
    private TextView subTitle, previewTitle, previewSub, bgInfo;
    private PreviewStrip previewStrip;
    private LinearLayout homeBanner;
    private TextView themeValue, starValue, bgValue, srcValue, unitValue, offsetValue,
            notifyValue, alwaysValue, whiteValue, dockValue, parentalValue, fontValue;
    private Row starRow, offsetRow;
    private TextView nsStatus;

    // 按键诊断（排查返回键是否把事件送到应用）
    private LinearLayout probeBox;
    private TextView probeLog, probeLast, probeBackInfo;
    private final StringBuilder probeBuf = new StringBuilder();
    private boolean probeOn;
    private int probeLastCode = -1, probeLastScan = -1;
    private long lastBackDownAt, lastLockAt, lastKeySeenAt;
    private TextView probeA11yInfo;

    /** 无障碍服务回调用：当前前台实例与前台标志 */
    static volatile MainActivity CURRENT;
    static volatile boolean FOREGROUND;

    /** 无障碍服务截到侧键后送回主线程 */
    static void deliverA11yKey() {
        MainActivity a = CURRENT;
        if (a != null) {
            a.ui.post(a::onA11yKey);
        }
    }

    static void refreshA11yUi() {
        MainActivity a = CURRENT;
        if (a != null) {
            a.ui.post(a::updateA11yInfo);
        }
    }

    private void onA11yKey() {
        if (!isInteractive()) {
            return;
        }
        if (getCurrentFocus() instanceof EditText) {
            return;
        }
        triggerBack("无障碍");
    }

    private boolean a11yEnabled() {
        return KeyAccessibilityService.INSTANCE != null
                || p.getBoolean("a11y_ready", false);
    }

    private void updateA11yInfo() {
        if (probeA11yInfo != null) {
            probeA11yInfo.setText("无障碍：" + (a11yEnabled() ? "已开启" : "未开启"));
            probeA11yInfo.setTextColor(a11yEnabled()
                    ? Color.rgb(76, 175, 80) : Color.rgb(255, 183, 77));
        }
    }

    private void openA11ySettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "本机没有无障碍设置页，请用底部「锁屏」", Toast.LENGTH_LONG).show();
        }
    }

    // 表盘主题选择器（缩略图 Bitmap 缓存）
    private LinearLayout styleBox, styleGrid;
    private final Map<String, Bitmap> thumbs = new HashMap<>();

    // 应用选择器（白名单/快捷入口）
    private LinearLayout pickerBox, pickerList;
    private TextView pickerTitle;
    private int pickerMode;
    private final List<String> pickedPkgs = new ArrayList<>();

    // 家长密码键盘（全屏遮罩）
    private LinearLayout pinBox;
    private TextView pinTitle, pinDots, pinError, pinForgot;
    private final StringBuilder pinInput = new StringBuilder();
    private int pinMode = PIN_NONE;
    private int pinLen = 4;
    private String pinFirst;
    private Runnable pinOk, pinAfter;

    private static final int REQ_PICK_IMAGE = 42;
    private static final String SYS_SETTINGS = "sys:settings";
    private static final int MODE_DRAWER = 0;
    private static final int MODE_DOCK = 1;
    private static final int PIN_NONE = 0;
    private static final int PIN_VERIFY = 1;
    private static final int PIN_RECOVERY = 2;
    private static final int PIN_NEW1 = 3;
    private static final int PIN_NEW2 = 4;
    private static final float[] UI_FONT_LEVELS = {1.0f, 1.2f, 1.4f}; // 界面字号三档

    /** 一行设置：容器 + 右侧值 */
    private static final class Row {
        LinearLayout box;
        TextView value;
    }

    /** 每分钟走时 */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // 灭屏时不重绘，避免无谓唤醒
            if (clockView != null && clockMode && isInteractive()) {
                clockView.invalidate();
            }
            ui.postDelayed(this, 60_000 - (System.currentTimeMillis() % 60_000) + 100);
        }
    };

    /** 亮屏瞬间立即重绘，避免灭屏期间定时器暂停导致显示旧时间 */
    private final android.content.BroadcastReceiver screenOn = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, android.content.Intent intent) {
            if (clockView != null) {
                clockView.invalidate();
            }
            updateKeepScreen();
            pollNs();
        }
    };

    /** Nightscout 轮询：仅前台亮屏时每 60 秒一次 */
    private final Runnable nsPoll = new Runnable() {
        @Override
        public void run() {
            pollNs();
            ui.postDelayed(this, 60_000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = getSharedPreferences("wf", MODE_PRIVATE);
        BgData.migrate(p);
        updateKeepScreen();

        BgReceiver.uiRefresh = () -> ui.post(this::refreshAll);

        buildUi();
        refreshAll();
        ui.postDelayed(tick, 60_000 - (System.currentTimeMillis() % 60_000) + 100);
        ui.post(nsPoll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        CURRENT = this;
        FOREGROUND = true;
        registerReceiver(screenOn, new android.content.IntentFilter(Intent.ACTION_SCREEN_ON));
        NotificationHelper.refresh(this);
        ui.removeCallbacks(nsPoll);
        ui.post(nsPoll);
        updateA11yInfo();
    }

    @Override
    protected void onPause() {
        super.onPause();
        FOREGROUND = false;
        if (probeOn) {
            probeLogLine("onPause()（界面被压到后台）");
        }
        ui.removeCallbacks(nsPoll);
        try {
            unregisterReceiver(screenOn);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersive();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (CURRENT == this) {
            CURRENT = null;
            FOREGROUND = false;
        }
        ui.removeCallbacks(tick);
        BgReceiver.uiRefresh = null;
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (probeOn) {
            probeLogLine("onUserLeaveHint()（被 Home/返回键带走）");
        }
        // 侧键被 ROM 拿去回桌面/开进程管理时，应用会被带走；
        // 1.5 秒内刚见过返回键事件就当作一次熄屏请求，避免“有时不灵”。
        long now = System.currentTimeMillis();
        if (!probeOn && clockMode && now - lastKeySeenAt < 1500 && now - lastLockAt > 700) {
            if (LockAdmin.lockNow(this)) {
                lastLockAt = now;
                probeLogLine("兜底锁屏：被系统带走后补一次 lockNow");
            }
        }
    }

    private void applyImmersive() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    // ---------------- UI ----------------

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        // 双屏横向翻页容器：第0屏=表盘，第1屏=应用列表；跟手拖动、松手吸附
        pager = new HorizontalScrollView(this);
        pager.setFillViewport(true);
        pager.setHorizontalScrollBarEnabled(false);
        pager.setBackgroundColor(Color.BLACK);

        clockView = new ClockView(this);
        LinearLayout pages = new LinearLayout(this);
        pages.setOrientation(LinearLayout.HORIZONTAL);
        int pw = getResources().getDisplayMetrics().widthPixels;
        pages.addView(clockView, new LinearLayout.LayoutParams(
                pw, ViewGroup.LayoutParams.MATCH_PARENT));
        pages.addView(buildDrawerPage(), new LinearLayout.LayoutParams(
                pw, ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(pages, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 松手后按滚动位置吸附到最近一屏，翻到应用屏时重建列表
        pager.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                pager.postDelayed(this::snapPager, 120);
            }
            return false;
        });
        rootLayout.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 底部快捷启动行（桌面模式用，编辑界面打开时隐藏）
        dock = buildDock();
        rootLayout.addView(dock, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        // 设置单页，桌面模式默认隐藏——按 Home 直接进表盘
        settingsPage = buildSettingsPage();
        rootLayout.addView(settingsPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);

        // 子页（背景 / 偏移 / 广播原文），默认隐藏
        subBox = buildSubBox();
        subBox.setVisibility(View.GONE);
        rootLayout.addView(subBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 表盘主题选择器，默认隐藏
        styleBox = buildStyleBox();
        styleBox.setVisibility(View.GONE);
        rootLayout.addView(styleBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 应用选择器（白名单/快捷入口），默认隐藏
        pickerBox = buildPicker();
        pickerBox.setVisibility(View.GONE);
        rootLayout.addView(pickerBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 菜单按钮：桌面模式放右下角（右上角已被电量占用），编辑模式回到右上角
        menuBtn = btn(clockMode ? "≡" : "×");
        menuBtn.setTextSize(20);
        menuBtn.setPadding(0, 0, 0, 0);
        menuBtn.setTextColor(Color.rgb(210, 210, 210));
        GradientDrawable menuBg = new GradientDrawable();
        menuBg.setColor(Color.argb(115, 0, 0, 0));
        menuBg.setCornerRadius(dp(12));
        menuBtn.setBackground(menuBg);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(40), dp(40));
        placeMenu(mp);
        menuBtn.setOnClickListener(v -> {
            if (subBox.getVisibility() == View.VISIBLE) {
                closeSub();
                return;
            }
            if (styleBox.getVisibility() == View.VISIBLE) {
                closeStyleBox();
                return;
            }
            if (pickerBox.getVisibility() == View.VISIBLE) {
                closePicker();
                return;
            }
            if (pinBox.getVisibility() == View.VISIBLE) {
                return;
            }
            // 保护范围=全部设置时，进入编辑界面需先验证家长密码
            if (clockMode && ParentalControl.enabled(p)
                    && "all".equals(ParentalControl.scope(p))) {
                requireParentPin(() -> toggleEdit());
                return;
            }
            toggleEdit();
        });
        rootLayout.addView(menuBtn, mp);

        // 家长密码键盘放在最上层
        pinBox = buildPinPad();
        pinBox.setVisibility(View.GONE);
        rootLayout.addView(pinBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 按键诊断覆盖层（排查返回键事件是否到达应用）
        probeBox = buildProbe();
        probeBox.setVisibility(View.GONE);
        rootLayout.addView(probeBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);
    }

    /** 表盘/编辑界面切换 */
    private void toggleEdit() {
        clockMode = !clockMode;
        menuBtn.setText(clockMode ? "≡" : "×");
        FrameLayout.LayoutParams mp = (FrameLayout.LayoutParams) menuBtn.getLayoutParams();
        placeMenu(mp);
        menuBtn.setLayoutParams(mp);
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);
        updateDockVisibility();
        updateKeepScreen();
        applyImmersive();
        refreshAll();
    }

    /** 桌面模式按钮在右下角（避开右上角电量），编辑模式在右上角 */
    private void placeMenu(FrameLayout.LayoutParams mp) {
        if (clockMode) {
            mp.gravity = Gravity.BOTTOM | Gravity.END;
            mp.setMargins(0, 0, dp(4), dp(4));
        } else {
            mp.gravity = Gravity.TOP | Gravity.END;
            mp.setMargins(0, dp(4), dp(4), 0);
        }
    }

    /** 界面字号等全局 UI 参数变化后重建整套界面（保持桌面/编辑状态） */
    private void rebuildUi() {
        rootLayout.removeAllViews();
        buildUi();
        refreshAll();
    }

    // ---------------- 设置单页 ----------------

    private LinearLayout buildSettingsPage() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(6), dp(46), dp(6), 0);

        homeBanner = buildHomeBanner();
        box.addView(homeBanner, wide());

        box.addView(buildPreviewBar(), wide());

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        settingsList = new LinearLayout(this);
        settingsList.setOrientation(LinearLayout.VERTICAL);
        settingsList.setPadding(0, dp(2), 0, dp(10));
        sv.addView(settingsList, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rebuildSettings();
        return box;
    }

    /** 「设为默认桌面」提示条：仅未设为默认桌面时出现 */
    private LinearLayout buildHomeBanner() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(36, 30, 12));
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.rgb(112, 90, 30));
        b.setBackground(bg);

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Color.rgb(240, 190, 60));
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dlp.setMargins(0, 0, dp(10), 0);
        b.addView(dot, dlp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText("设为默认桌面");
        t1.setTextColor(Color.rgb(240, 208, 128));
        t1.setTextSize(16 * uiFont());
        TextView t2 = new TextView(this);
        t2.setText("未设置时按 Home 回不到表盘");
        t2.setTextColor(Color.rgb(170, 154, 108));
        t2.setTextSize(12 * uiFont());
        t2.setPadding(0, dp(2), 0, 0);
        col.addView(t1);
        col.addView(t2);
        b.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        b.setOnClickListener(v -> setAsHome());

        LinearLayout.LayoutParams lp = wide();
        lp.setMargins(0, 0, 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    /** 顶部固定实时预览条：左缩略表盘 + 右主题与数据摘要 */
    private LinearLayout buildPreviewBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(7), dp(10), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(20, 20, 22));
        bg.setCornerRadius(dp(10));
        bar.setBackground(bg);

        previewStrip = new PreviewStrip(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(47), dp(57));
        lp.setMargins(0, 0, dp(10), 0);
        bar.addView(previewStrip, lp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        previewTitle = new TextView(this);
        previewTitle.setTextColor(Color.rgb(235, 235, 237));
        previewTitle.setTextSize(15 * uiFont());
        previewSub = new TextView(this);
        previewSub.setTextColor(Color.rgb(148, 152, 158));
        previewSub.setTextSize(12 * uiFont());
        previewSub.setPadding(0, dp(3), 0, 0);
        col.addView(previewTitle);
        col.addView(previewSub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return bar;
    }

    /** 重建 5 组设置行（条件行按当前主题/数据源显隐） */
    private void rebuildSettings() {
        if (settingsList == null) {
            return;
        }
        settingsList.removeAllViews();

        header("表盘主题");
        themeValue = addRow("主题", this::openStyleBox).value;
        starRow = addRow("星光模式", this::toggleStarMode);
        starValue = starRow.value;

        header("背景");
        bgValue = addRow("背景图", this::openBgSub).value;

        header("数据");
        srcValue = addRow("数据源", this::openSrcSub).value;
        unitValue = addRow("单位", this::toggleUnit).value;
        offsetRow = addRow("偏移", this::openOffsetSub);
        notifyValue = addRow("通知", this::cycleNotify).value;
        alwaysValue = addRow("常亮", this::toggleAlwaysOn).value;

        header("桌面与权限");
        whiteValue = addRow("应用白名单",
                () -> requireParentPin(() -> openPicker(MODE_DRAWER))).value;
        dockValue = addRow("快捷入口",
                () -> requireParentPin(() -> openPicker(MODE_DOCK))).value;
        parentalValue = addRow("家长控制", this::onParentalClick).value;

        header("诊断");
        fontValue = addRow("界面字号", this::cycleFont).value;
        addRow("数据原文", this::openSniffSub).value.setText("查看 ›");
        addRow("按键诊断", this::openProbe).value.setText("查看 ›");

        refreshAll();
    }

    private void header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.rgb(118, 122, 128));
        t.setTextSize(13 * uiFont());
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(12), dp(14), 0, dp(5));
        settingsList.addView(t);
    }

    /** 一行设置：名字在左、值在右，行高 48dp、字号 18sp */
    private Row addRow(String label, Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(48));
        r.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(24, 24, 26));
        bg.setCornerRadius(dp(10));
        r.setBackground(bg);
        LinearLayout.LayoutParams lp = wide();
        lp.setMargins(0, dp(2), 0, dp(2));
        settingsList.addView(r, lp);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(Color.rgb(230, 230, 232));
        name.setTextSize(18 * uiFont());
        r.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(this);
        val.setTextColor(Color.rgb(152, 158, 164));
        val.setTextSize(18 * uiFont());
        val.setGravity(Gravity.END);
        // 数据源这类长值不换行，超出用省略号，避免把左侧名字挤掉
        val.setSingleLine(true);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        val.setMaxWidth(dp(206));
        r.addView(val);

        r.setOnClickListener(v -> {
            if (action != null) {
                action.run();
            }
        });
        Row row = new Row();
        row.box = r;
        row.value = val;
        return row;
    }

    private boolean starTheme() {
        return FaceStyle.current(p).theme == Theme.STARWISH;
    }

    /** 各源最近一次数据的状态文案（AAPS/欧态看广播时间，NS 看连接结果） */
    private String srcStatus(String src) {
        if (BgData.SRC_NS.equals(src)) {
            if (!NsClient.configured(p)) {
                return "未配置";
            }
            String err = p.getString(NsClient.K_ERR, "");
            long errAt = p.getLong(NsClient.K_ERR_AT, 0);
            long okAt = p.getLong(NsClient.K_OK_AT, 0);
            if (!err.isEmpty() && errAt >= okAt) {
                return "失败 · " + clockOf(errAt);
            }
            if (okAt == 0) {
                return "等待连接";
            }
            return "已连 · " + ageShort(p.getLong("ns_time", 0));
        }
        long t = BgData.SRC_OTT.equals(src) ? p.getLong("ott_time", 0) : p.getLong("aaps_time", 0);
        if (t <= 0) {
            return "未收到";
        }
        return "已连 · " + ageShort(t);
    }

    /** 设置行里的短时效：N′前 / Nh前 / Nd前，避免一行装不下 */
    private static String ageShort(long ms) {
        long min = (System.currentTimeMillis() - ms) / 60_000L;
        if (min < 1) {
            return "刚刚";
        }
        if (min < 100) {
            return min + "′前";
        }
        long h = min / 60;
        return h < 24 ? h + "h前" : (h / 24) + "d前";
    }

    private static String clockOf(long ms) {
        return new java.text.SimpleDateFormat("HH:mm", Locale.US).format(new java.util.Date(ms));
    }

    /** 设置页「数据源」行：当前选中源 + 它的状态 */
    private String srcText() {
        return BgData.name(p) + " · " + srcStatus(BgData.src(p));
    }

    /** 只在选中 Nightscout 且已配置地址时轮询 */
    private void pollNs() {
        if (!BgData.SRC_NS.equals(BgData.src(p)) || !NsClient.configured(p) || NsClient.busy()) {
            return;
        }
        NsClient.fetchAsync(this, (ok, msg) -> {
            refreshAll();
            if (nsStatus != null && subBox.getVisibility() == View.VISIBLE) {
                nsStatus.setText(nsStatusText());
            }
        });
    }

    private String nsStatusText() {
        String err = p.getString(NsClient.K_ERR, "");
        long errAt = p.getLong(NsClient.K_ERR_AT, 0);
        long okAt = p.getLong(NsClient.K_OK_AT, 0);
        if (!err.isEmpty() && errAt >= okAt) {
            return "上次失败 " + clockOf(errAt) + "：" + err;
        }
        if (okAt == 0) {
            return "还没连过，点「测试连接」试一下";
        }
        return "上次成功 " + clockOf(okAt) + " · " + srcStatus(BgData.SRC_NS);
    }

    private boolean hasBgImage() {
        String path = p.getString("wf_bg", null);
        return path != null && new File(path).exists();
    }

    private void refreshAll() {
        FaceStyle st = FaceStyle.current(p);

        homeBanner.setVisibility(isDefaultHome() ? View.GONE : View.VISIBLE);

        themeValue.setText(st.name + " ›");
        starRow.box.setVisibility(starTheme() ? View.VISIBLE : View.GONE);
        starValue.setText(p.getBoolean("wf_star_mode", false) ? "开 ›" : "关 ›");
        bgValue.setText(hasBgImage() ? "已设置 ›" : "纯黑 ›");
        srcValue.setText(srcText() + " ›");
        unitValue.setText("mmol".equals(p.getString("unit", "mmol")) ? "mmol/L ›" : "mg/dL ›");
        offsetRow.box.setVisibility(BgData.needsOffset(p) ? View.VISIBLE : View.GONE);
        String offsetText = String.format(Locale.US, "%.2f", p.getFloat("offset", 0f));
        offsetRow.value.setText(offsetText + " ›");
        if (offsetValue != null) {
            offsetValue.setText(offsetText);
        }
        notifyValue.setText(notifyText() + " ›");
        alwaysValue.setText(p.getBoolean("wf_always_on", false) ? "开 ›" : "关 ›");
        whiteValue.setText(whiteText() + " ›");
        dockValue.setText(dockText() + " ›");
        parentalValue.setText(ParentalControl.enabled(p) ? "开 ›" : "关 ›");
        fontValue.setText(fontText() + " ›");

        String title = st.name
                + (starTheme() ? " · 星光模式 " + (p.getBoolean("wf_star_mode", false) ? "开" : "关") : "");
        previewTitle.setText(title);
        previewSub.setText(FaceDrawer.summary(this));
        previewStrip.invalidate();

        updateBgInfo();
        if (clockView != null) {
            clockView.invalidate();
        }
    }

    private String whiteText() {
        Set<String> set = p.getStringSet("wf_drawer_apps", null);
        return set == null || set.isEmpty() ? "全部" : set.size() + " 个";
    }

    private String dockText() {
        String saved = p.getString("wf_dock_list", "");
        return saved.isEmpty() ? "默认" : saved.split("\\|").length + " 个";
    }

    private String fontText() {
        int i = uiFontIdx();
        return i == 0 ? "标准" : i == 1 ? "大" : "特大";
    }

    private void toggleStarMode() {
        if (!starTheme()) {
            return;
        }
        p.edit().putBoolean("wf_star_mode", !p.getBoolean("wf_star_mode", false)).apply();
        refreshAll();
    }

    private void toggleUnit() {
        p.edit().putString("unit",
                "mmol".equals(p.getString("unit", "mmol")) ? "mgdl" : "mmol").apply();
        refreshAll();
    }

    private void cycleNotify() {
        String cur = p.getString("wf_notify", "off");
        String next = "off".equals(cur) ? "silent" : "silent".equals(cur) ? "alert" : "off";
        p.edit().putString("wf_notify", next).apply();
        NotificationHelper.refresh(this);
        refreshAll();
    }

    private void toggleAlwaysOn() {
        p.edit().putBoolean("wf_always_on", !p.getBoolean("wf_always_on", false)).apply();
        updateKeepScreen();
        refreshAll();
    }

    private void cycleFont() {
        p.edit().putInt("wf_ui_font_idx", (uiFontIdx() + 1) % UI_FONT_LEVELS.length).apply();
        rebuildUi();
    }

    /** 跳转系统"主屏幕应用"设置页；无此页面时提示按 Home 键选择 */
    private void setAsHome() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "无主屏幕设置页：请按 Home 键，在弹出选择框中选「控糖表盘」",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean isDefaultHome() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(home, 0);
            return ri != null && ri.activityInfo != null
                    && getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- 子页 ----------------

    private LinearLayout buildSubBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(8), dp(46), dp(8), dp(6));

        subTitle = new TextView(this);
        subTitle.setTextColor(Color.WHITE);
        subTitle.setTextSize(17 * uiFont());
        subTitle.setPadding(dp(4), 0, 0, dp(4));
        box.addView(subTitle);

        ScrollView sv = new ScrollView(this);
        subContent = new LinearLayout(this);
        subContent.setOrientation(LinearLayout.VERTICAL);
        sv.addView(subContent, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button back = btn("返回");
        back.setOnClickListener(v -> closeSub());
        box.addView(back, wide());
        return box;
    }

    private void openSub(String title, View content) {
        subTitle.setText(title);
        subContent.removeAllViews();
        subContent.addView(content, wide());
        subBox.setVisibility(View.VISIBLE);
        settingsPage.setVisibility(View.GONE);
        dock.setVisibility(View.GONE);
    }

    private void closeSub() {
        subBox.setVisibility(View.GONE);
        bgInfo = null;
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);
        updateDockVisibility();
    }

    /** 背景子页：更换图 / 显示模式（铺满·完整）/ 方位键微调 / 恢复纯黑 */
    private void openBgSub() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, dp(6));

        bgInfo = hint("");
        c.addView(bgInfo);

        Button pick = btn("更换背景图");
        pick.setOnClickListener(v -> pickBgImage());
        c.addView(pick, gapWide());

        Button mode = btn(bgModeLabel());
        mode.setOnClickListener(v -> {
            p.edit().putString("wf_bg_mode",
                    "cover".equals(p.getString("wf_bg_mode", "cover")) ? "contain" : "cover").apply();
            mode.setText(bgModeLabel());
            updateBgInfo();
            clockView.invalidate();
        });
        c.addView(mode, gapWide());

        c.addView(title("位置微调（铺满模式生效，步进 5%）"));
        LinearLayout posRow = new LinearLayout(this);
        posRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bLeft = btn("◀");
        bLeft.setOnClickListener(v -> nudgeBg(-0.05f, 0f));
        Button bRight = btn("▶");
        bRight.setOnClickListener(v -> nudgeBg(0.05f, 0f));
        Button bUp = btn("▲");
        bUp.setOnClickListener(v -> nudgeBg(0f, -0.05f));
        Button bDown = btn("▼");
        bDown.setOnClickListener(v -> nudgeBg(0f, 0.05f));
        posRow.addView(bLeft, row());
        posRow.addView(bRight, row());
        posRow.addView(bUp, row());
        posRow.addView(bDown, row());
        c.addView(posRow, gapWide());

        Button resetPos = btn("重置位置");
        resetPos.setOnClickListener(v -> {
            p.edit().putFloat("wf_bg_dx", 0f).putFloat("wf_bg_dy", 0f).apply();
            clockView.invalidate();
        });
        c.addView(resetPos, gapWide());

        Button clear = btn("恢复纯黑背景");
        clear.setOnClickListener(v -> resetBg());
        c.addView(clear, gapWide());

        openSub("背景", c);
        updateBgInfo();
    }

    /** 偏移子页：仅欧态数据源出现 */
    private void openOffsetSub() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, dp(6));
        c.addView(hint("仅欧态数据源生效（步进 0.1，范围 -2.00 ~ +5.00）；"
                + "AAPS 源数值已含固定偏移，保持 0 即与 AAPS 一致"));

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        Button minus = btn("-0.1");
        minus.setOnClickListener(v -> stepOffset(-0.1f));
        offsetValue = btn(String.format(Locale.US, "%.2f", p.getFloat("offset", 0f)));
        offsetValue.setEnabled(false);
        // 中间是只读数值，压暗一档与两侧按钮区分
        GradientDrawable valBg = new GradientDrawable();
        valBg.setColor(Color.rgb(26, 26, 30));
        valBg.setCornerRadius(dp(10));
        offsetValue.setBackground(valBg);
        offsetValue.setTextColor(Color.rgb(198, 198, 204));
        Button plus = btn("+0.1");
        plus.setOnClickListener(v -> stepOffset(0.1f));
        r.addView(minus, row());
        r.addView(offsetValue, row());
        r.addView(plus, row());
        c.addView(r, gapWide());
        openSub("偏移", c);
    }

    /** 数据源三选一：AAPS 广播 / 欧态广播 / Nightscout 网络 */
    private void openSrcSub() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, dp(6));
        c.addView(hint("表盘只显示选中来源；该源没有数据时显示「未收到血糖」，不会偷偷换成别的源"));

        String cur = BgData.src(p);
        c.addView(srcOption(BgData.SRC_AAPS, "AAPS", c));
        c.addView(srcOption(BgData.SRC_OTT, "欧态 OTTAI", c));
        c.addView(srcOption(BgData.SRC_NS, "Nightscout", c));

        Button cfg = btn(BgData.SRC_NS.equals(cur) ? "Nightscout 地址与 Token" : "配置 Nightscout 地址与 Token");
        cfg.setOnClickListener(v -> openNsSub());
        c.addView(cfg, gapWide());
        openSub("数据源", c);
    }

    /** 单个数据源选项：名字 + 状态 + 勾选 */
    private LinearLayout srcOption(String src, String name, LinearLayout parent) {
        boolean sel = src.equals(BgData.src(p));
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(54));
        r.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(sel ? Color.rgb(30, 43, 33) : Color.rgb(38, 38, 42));
        bg.setCornerRadius(dp(10));
        if (sel) {
            bg.setStroke(dp(1), Color.rgb(76, 175, 80));
        }
        r.setBackground(bg);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText(name);
        t1.setTextColor(Color.rgb(232, 232, 234));
        t1.setTextSize(17 * uiFont());
        TextView t2 = new TextView(this);
        String type = BgData.SRC_NS.equals(src) ? "网络" : "广播";
        t2.setText(type + " · " + srcStatus(src)
                + (BgData.SRC_AAPS.equals(src) ? "" : " · 叠加偏移"));
        t2.setTextColor(sel ? Color.rgb(111, 212, 122) : Color.rgb(150, 154, 160));
        t2.setTextSize(12 * uiFont());
        t2.setPadding(0, dp(2), 0, 0);
        col.addView(t1);
        col.addView(t2);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView check = new TextView(this);
        check.setText(sel ? "✓" : "");
        check.setTextColor(Color.rgb(111, 212, 122));
        check.setTextSize(18 * uiFont());
        r.addView(check);

        LinearLayout.LayoutParams lp = wide();
        lp.setMargins(0, dp(2), 0, dp(2));
        r.setLayoutParams(lp);
        r.setOnClickListener(v -> {
            if (BgData.src(p).equals(src)) {
                return;
            }
            p.edit().putString("src", src).apply();
            refreshAll();
            if (BgData.SRC_NS.equals(src)) {
                ui.removeCallbacks(nsPoll);
                ui.post(nsPoll);
            }
            openSrcSub();
        });
        return r;
    }

    /** Nightscout 配置子页：地址、Token、测试连接 */
    private void openNsSub() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, dp(6));
        c.addView(hint("填 Nightscout 站点地址与 Access Token（无需 /api/v1 路径），边输边存即时生效"));

        c.addView(fieldLabel("地址"));
        EditText url = input(p.getString(NsClient.K_URL, ""), "https://xxx.ns.example.com",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.addTextChangedListener(saveWatcher(NsClient.K_URL));
        c.addView(url, wide());

        c.addView(fieldLabel("Token"));
        EditText token = input(p.getString(NsClient.K_TOKEN, ""), "admin-xxxxxxxx",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        token.addTextChangedListener(saveWatcher(NsClient.K_TOKEN));
        c.addView(token, wide());

        Button test = btn("测试连接");
        test.setOnClickListener(v -> {
            p.edit().putString(NsClient.K_URL, url.getText().toString())
                    .putString(NsClient.K_TOKEN, token.getText().toString()).apply();
            if (!NsClient.configured(p)) {
                Toast.makeText(this, "先填地址", Toast.LENGTH_SHORT).show();
                return;
            }
            nsStatus.setText("正在连接…");
            NsClient.fetchAsync(this, (ok, msg) -> {
                nsStatus.setText(ok ? "成功：" + msg : "失败：" + msg);
                refreshAll();
            });
        });
        c.addView(test, gapWide());

        nsStatus = new TextView(this);
        nsStatus.setText(nsStatusText());
        nsStatus.setTextColor(Color.rgb(170, 176, 182));
        nsStatus.setTextSize(12 * uiFont());
        nsStatus.setPadding(dp(4), dp(8), dp(4), dp(6));
        c.addView(nsStatus);
        openSub("Nightscout", c);
    }

    private TextView fieldLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.rgb(150, 154, 160));
        t.setTextSize(12 * uiFont());
        t.setPadding(dp(4), dp(8), 0, dp(3));
        return t;
    }

    private EditText input(String value, String hintText, int inputType) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hintText);
        e.setSingleLine(true);
        e.setTextSize(15 * uiFont());
        e.setInputType(inputType);
        e.setTextColor(Color.rgb(230, 230, 232));
        e.setHintTextColor(Color.rgb(118, 122, 128));
        e.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(26, 26, 30));
        bg.setCornerRadius(dp(10));
        e.setBackground(bg);
        LinearLayout.LayoutParams lp = wide();
        lp.setMargins(0, 0, 0, dp(2));
        e.setLayoutParams(lp);
        return e;
    }

    /** 边输边存，避免手表上没有「保存」按钮的尴尬 */
    private TextWatcher saveWatcher(String key) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                p.edit().putString(key, s == null ? "" : s.toString().trim()).apply();
            }
        };
    }

    /** 数据原文（原「嗅探」整页收进诊断子页） */
    private void openSniffSub() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, 0, 0, dp(6));

        TextView t = new TextView(this);
        String sniff = BgData.raw(p);
        t.setText(sniff.isEmpty()
                ? "选中源还没收到数据\n\n当前来源：" + BgData.name(p)
                + "\nAAPS：确认启用 Tizen 同步插件\n欧态：确认 OTTAI 在发数据\nNightscout：到「数据源 › 地址与 Token」测试连接"
                : sniff);
        t.setTextColor(Color.rgb(214, 214, 216));
        t.setTextSize(12 * uiFont());
        t.setTypeface(Typeface.MONOSPACE);
        t.setPadding(dp(6), dp(8), dp(6), dp(8));
        c.addView(t);
        openSub("数据原文", c);
    }

    private void stepOffset(float d) {
        float v = Math.round((p.getFloat("offset", 0f) + d) * 100f) / 100f;
        if (v < -2f) {
            v = -2f;
        }
        if (v > 5f) {
            v = 5f;
        }
        p.edit().putFloat("offset", v).apply();
        refreshAll();
    }

    // ---------------- 双屏翻页 ----------------

    /** 双屏翻页吸附：按当前滚动位置回弹到表盘屏或应用屏 */
    private void snapPager() {
        int pw = getResources().getDisplayMetrics().widthPixels;
        int page = pager.getScrollX() > pw / 2 ? 1 : 0;
        pager.smoothScrollTo(page * pw, 0);
        if (page == 1) {
            rebuildDrawerPage();
        }
        updateDockVisibility();
    }

    /** 快捷入口只在表盘页显示，避免压住应用九宫格 */
    private void updateDockVisibility() {
        int pw = getResources().getDisplayMetrics().widthPixels;
        boolean clockPage = pager == null || pager.getScrollX() <= pw / 2;
        dock.setVisibility(clockMode && clockPage ? View.VISIBLE : View.GONE);
    }

    /** 背景显示位置微调（铺满模式生效），范围 ±0.4 屏宽/屏高，步进 0.05 */
    private void nudgeBg(float dx, float dy) {
        float x = p.getFloat("wf_bg_dx", 0f) + dx;
        float y = p.getFloat("wf_bg_dy", 0f) + dy;
        if (x < -0.4f) {
            x = -0.4f;
        }
        if (x > 0.4f) {
            x = 0.4f;
        }
        if (y < -0.4f) {
            y = -0.4f;
        }
        if (y > 0.4f) {
            y = 0.4f;
        }
        p.edit().putFloat("wf_bg_dx", x).putFloat("wf_bg_dy", y).apply();
        clockView.invalidate();
    }

    /**
     * 底部快捷启动行：优先用用户配置（wf_dock_list，竖线分隔包名），
     * 未配置时探测默认候选（AAPS 包名随 fork 不同，逐个探测）。
     * 版式对齐设计稿：40dp 高、12dp 圆角、黑色 45% 底衬、15sp 文字。
     */
    private View buildDock() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(4), 0, dp(4), dp(8));

        for (String[] e : dockEntries()) {
            final Intent launch;
            if (SYS_SETTINGS.equals(e[1])) {
                launch = new Intent(android.provider.Settings.ACTION_SETTINGS);
            } else {
                launch = getPackageManager().getLaunchIntentForPackage(e[1]);
            }
            if (launch == null) {
                continue;
            }
            final Intent f = launch;
            TextView t = dockChip(e[0]);
            t.setOnClickListener(v -> {
                // 家长模式下打开系统设置需验证，避免从快捷入口绕过白名单
                if (SYS_SETTINGS.equals(e[1]) && ParentalControl.enabled(p)) {
                    requireParentPin(() -> launchIntent(f));
                } else {
                    launchIntent(f);
                }
            });
            row.addView(t, dockChipParams());
        }

        // 固定「锁屏」入口：侧键被 ROM 拦截时的兜底，始终排在最右
        TextView lock = dockChip("锁屏");
        lock.setOnClickListener(v -> lockScreen());
        row.addView(lock, dockChipParams());

        // 条目多时横向可滑，避免 368 宽挤掉「锁屏」
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        sv.setFillViewport(true);
        sv.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private TextView dockChip(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.rgb(210, 210, 210));
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setMinHeight(dp(40));
        t.setMinimumHeight(dp(40));
        // 半透明底衬，浅色表盘/背景图上也能看清
        GradientDrawable chip = new GradientDrawable();
        chip.setColor(Color.argb(115, 0, 0, 0));
        chip.setCornerRadius(dp(12));
        t.setBackground(chip);
        return t;
    }

    private LinearLayout.LayoutParams dockChipParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private List<String[]> dockEntries() {
        List<String[]> out = new ArrayList<>();
        String saved = p.getString("wf_dock_list", "");
        if (saved.isEmpty()) {
            addDockEntry(out, "AAPS", "info.nightscout.androidaps", "info.nightscout.aaps", "app.aaps");
            addDockEntry(out, "欧态", "com.ottai.tag.watch");
            out.add(new String[]{"设置", SYS_SETTINGS});
            return out;
        }
        for (String e : saved.split("\\|")) {
            if (e.isEmpty()) {
                continue;
            }
            if (SYS_SETTINGS.equals(e)) {
                out.add(new String[]{"设置", SYS_SETTINGS});
            } else {
                String label;
                try {
                    label = getPackageManager().getApplicationInfo(e, 0)
                            .loadLabel(getPackageManager()).toString();
                } catch (Throwable t) {
                    label = e;
                }
                out.add(new String[]{label, e});
            }
        }
        return out;
    }

    private void addDockEntry(List<String[]> out, String label, String... pkgs) {
        for (String pk : pkgs) {
            if (getPackageManager().getLaunchIntentForPackage(pk) != null) {
                out.add(new String[]{label, pk});
                return;
            }
        }
    }

    /** 快捷入口配置变化后重建底部行 */
    private void rebuildDock() {
        rootLayout.removeView(dock);
        dock = buildDock();
        rootLayout.addView(dock, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        updateDockVisibility();
    }

    // ---------------- 应用抽屉 ----------------

    private static class AppInfo {
        final String label, pkg;
        final Drawable icon;

        AppInfo(String l, String pk, Drawable ic) {
            label = l;
            pkg = pk;
            icon = ic;
        }
    }

    /** 可启动应用列表：排除自身，应用白名单过滤，去重后按中文名排序 */
    private List<AppInfo> loadApps(boolean applyWhitelist) {
        List<AppInfo> raw = new ArrayList<>();
        android.content.pm.PackageManager pm = getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> white = p.getStringSet("wf_drawer_apps", null);
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            String pk = ri.activityInfo.packageName;
            if (pk.equals(getPackageName())) {
                continue;
            }
            // 家长模式下白名单为严格模式：未勾选一律不显示
            if (applyWhitelist) {
                if (ParentalControl.enabled(p)) {
                    if (white == null || !white.contains(pk)) {
                        continue;
                    }
                } else if (white != null && !white.isEmpty() && !white.contains(pk)) {
                    continue;
                }
            }
            Drawable icon = null;
            try {
                icon = ri.loadIcon(pm);
            } catch (Throwable ignored) {
            }
            raw.add(new AppInfo(ri.loadLabel(pm).toString(), pk, icon));
        }
        // 去重：同包多入口只留一个；同名不同包也只留一个（优先系统设置）
        List<AppInfo> out = new ArrayList<>();
        for (AppInfo ai : raw) {
            int same = -1;
            for (int i = 0; i < out.size(); i++) {
                AppInfo e = out.get(i);
                if (e.pkg.equals(ai.pkg)
                        || e.label.trim().equalsIgnoreCase(ai.label.trim())) {
                    same = i;
                    break;
                }
            }
            if (same < 0) {
                out.add(ai);
            } else if ("com.android.settings".equals(ai.pkg)
                    && !"com.android.settings".equals(out.get(same).pkg)) {
                out.set(same, ai);
            }
        }
        Collator col = Collator.getInstance(Locale.CHINA);
        Collections.sort(out, (a, b) -> col.compare(a.label, b.label));
        return out;
    }

    /** 第1屏：应用列表（九宫格，白名单过滤，空=全部） */
    private ScrollView buildDrawerPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        drawerList = new LinearLayout(this);
        drawerList.setOrientation(LinearLayout.VERTICAL);
        drawerList.setPadding(dp(4), dp(44), dp(4), dp(52));
        sv.addView(drawerList, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rebuildDrawerPage();
        return sv;
    }

    /** 重建应用网格（白名单/安装变化后调用） */
    private void rebuildDrawerPage() {
        if (drawerList == null) {
            return;
        }
        drawerList.removeAllViews();
        List<AppInfo> apps = loadApps(true);
        boolean strict = ParentalControl.enabled(p);
        TextView head = new TextView(this);
        head.setText(strict ? "家长模式 · 已授权应用" : "全部应用（左右拖动切换屏幕）");
        head.setTextColor(Color.rgb(130, 130, 130));
        head.setTextSize(14 * uiFont());
        head.setGravity(Gravity.CENTER);
        drawerList.addView(head, wide());

        if (apps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(strict
                    ? "未授权任何应用\n请到 设置 → 家长控制 中授权"
                    : "没有可启动的应用");
            empty.setTextColor(Color.rgb(120, 120, 120));
            empty.setTextSize(14 * uiFont());
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(60), 0, 0);
            drawerList.addView(empty, wide());
        }

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        for (AppInfo ai : apps) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(8), dp(4), dp(8));
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(ai.icon);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(52), dp(52));
            ip.setMargins(0, 0, 0, dp(4));
            cell.addView(iv, ip);
            TextView tv = new TextView(this);
            tv.setText(ai.label);
            tv.setTextColor(Color.rgb(205, 205, 205));
            tv.setTextSize(17 * uiFont());
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(2);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(tv, new LinearLayout.LayoutParams(
                    dp(108), LinearLayout.LayoutParams.WRAP_CONTENT));
            cell.setOnClickListener(v -> {
                try {
                    Intent i = getPackageManager().getLaunchIntentForPackage(ai.pkg);
                    if (i != null) {
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    }
                } catch (Throwable ignored) {
                }
            });
            cell.setOnLongClickListener(v -> {
                showAppMenu(ai);
                return true;
            });
            GridLayout.LayoutParams cp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED, 1f),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            cp.width = 0;
            cp.setMargins(dp(2), dp(2), dp(2), dp(4));
            grid.addView(cell, cp);
        }
        drawerList.addView(grid, wide());
    }

    // ---------------- 长按应用菜单 ----------------

    /** 长按图标：固定到快捷入口 / 应用信息 / 卸载 */
    private void showAppMenu(AppInfo ai) {
        if (SYS_SETTINGS.equals(ai.pkg)) {
            return;
        }
        if (ParentalControl.enabled(p)) {
            requireParentPin(() -> showAppMenuNow(ai));
            return;
        }
        showAppMenuNow(ai);
    }

    private void showAppMenuNow(AppInfo ai) {
        new AlertDialog.Builder(this)
                .setTitle(ai.label)
                .setItems(new String[]{"固定到快捷入口", "应用信息", "卸载"},
                        (d, w) -> {
                            if (w == 0) {
                                pinToDock(ai.pkg);
                            } else if (w == 1) {
                                openAppInfo(ai.pkg);
                            } else {
                                openUninstall(ai.pkg);
                            }
                        })
                .show();
    }

    /** 加入底部快捷行（沿用默认项初始化，上限 4 个） */
    private void pinToDock(String pkg) {
        List<String> list = new ArrayList<>();
        String saved = p.getString("wf_dock_list", "");
        if (saved.isEmpty()) {
            for (String[] e : dockEntries()) {
                if (!SYS_SETTINGS.equals(e[1]) && !list.contains(e[1])) {
                    list.add(e[1]);
                }
            }
        } else {
            Collections.addAll(list, saved.split("\\|"));
        }
        if (list.contains(pkg)) {
            Toast.makeText(this, "已在快捷入口", Toast.LENGTH_SHORT).show();
            return;
        }
        if (list.size() >= 4) {
            Toast.makeText(this, "快捷入口最多 4 个", Toast.LENGTH_SHORT).show();
            return;
        }
        list.add(pkg);
        p.edit().putString("wf_dock_list", String.join("|", list)).apply();
        rebuildDock();
        refreshAll();
        Toast.makeText(this, "已固定到快捷入口", Toast.LENGTH_SHORT).show();
    }

    private void openAppInfo(String pkg) {
        try {
            startActivity(new Intent(android.provider.Settings
                    .ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + pkg)));
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开应用信息", Toast.LENGTH_SHORT).show();
        }
    }

    private void openUninstall(String pkg) {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE,
                    Uri.parse("package:" + pkg)));
        } catch (Throwable t) {
            Toast.makeText(this, "无法启动卸载", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 应用选择器 ----------------

    private LinearLayout buildPicker() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(8), dp(46), dp(8), dp(8));
        pickerTitle = new TextView(this);
        pickerTitle.setTextColor(Color.WHITE);
        pickerTitle.setTextSize(16 * uiFont());
        pickerTitle.setPadding(0, 0, 0, dp(6));
        box.addView(pickerTitle);
        ScrollView sv = new ScrollView(this);
        pickerList = new LinearLayout(this);
        pickerList.setOrientation(LinearLayout.VERTICAL);
        sv.addView(pickerList);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button cancel = btn("取消");
        Button save = btn("保存");
        cancel.setOnClickListener(v -> closePicker());
        save.setOnClickListener(v -> savePicker());
        row.addView(cancel, row());
        row.addView(save, row());
        // 固定底栏高度，避免应用数量多时被列表挤压
        box.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        return box;
    }

    private void openPicker(int mode) {
        pickerMode = mode;
        pickedPkgs.clear();
        if (mode == MODE_DRAWER) {
            pickerTitle.setText("选择应用（抽屉白名单）");
            Set<String> cur = p.getStringSet("wf_drawer_apps", null);
            if (cur != null) {
                pickedPkgs.addAll(cur);
            }
        } else {
            pickerTitle.setText("选择快捷入口（最多4个）");
            String saved = p.getString("wf_dock_list", "");
            if (!saved.isEmpty()) {
                Collections.addAll(pickedPkgs, saved.split("\\|"));
            }
        }
        pickerList.removeAllViews();
        if (mode == MODE_DOCK) {
            addPickerRow("系统设置", SYS_SETTINGS);
        }
        for (AppInfo ai : loadApps(false)) {
            addPickerRow(ai.label, ai.pkg);
        }
        pickerList.addView(hint(pickerMode == MODE_DOCK
                ? "勾选顺序即为底部排列顺序"
                : ParentalControl.enabled(p)
                ? "家长模式：只显示勾选的应用，全不勾则抽屉为空"
                : "不勾选任何应用时抽屉显示全部"));
        pickerBox.setVisibility(View.VISIBLE);
        settingsPage.setVisibility(View.GONE);
        subBox.setVisibility(View.GONE);
        rebuildDrawerPage();
        dock.setVisibility(View.GONE);
    }

    private void addPickerRow(String label, final String pkg) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(Color.rgb(210, 210, 210));
        name.setTextSize(15 * uiFont());
        name.setPadding(dp(6), dp(8), dp(4), dp(8));
        CheckBox cb = new CheckBox(this);
        cb.setChecked(pickedPkgs.contains(pkg));
        cb.setOnCheckedChangeListener((CompoundButton b, boolean on) -> {
            if (on) {
                if (pickerMode == MODE_DOCK && pickedPkgs.size() >= 4) {
                    cb.setChecked(false);
                    Toast.makeText(this, "快捷入口最多4个", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!pickedPkgs.contains(pkg)) {
                    pickedPkgs.add(pkg);
                }
            } else {
                pickedPkgs.remove(pkg);
            }
        });
        r.addView(name, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(cb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pickerList.addView(r, wide());
    }

    private void savePicker() {
        if (pickerMode == MODE_DRAWER) {
            p.edit().putStringSet("wf_drawer_apps", new HashSet<>(pickedPkgs)).apply();
            String msg;
            if (ParentalControl.enabled(p)) {
                msg = pickedPkgs.isEmpty()
                        ? "未授权任何应用，抽屉为空" : "已授权 " + pickedPkgs.size() + " 个应用";
            } else {
                msg = pickedPkgs.isEmpty()
                        ? "抽屉将显示全部应用" : "抽屉白名单已保存（" + pickedPkgs.size() + "个）";
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } else {
            p.edit().putString("wf_dock_list", String.join("|", pickedPkgs)).apply();
            Toast.makeText(this, pickedPkgs.isEmpty()
                    ? "快捷入口恢复默认" : "快捷入口已保存（" + pickedPkgs.size() + "个）",
                    Toast.LENGTH_SHORT).show();
            rebuildDock();
        }
        closePicker();
    }

    private void closePicker() {
        pickerBox.setVisibility(View.GONE);
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);
        updateDockVisibility();
        refreshAll();
    }

    // ---------------- 表盘主题 ----------------

    private LinearLayout buildStyleBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(8), dp(46), dp(8), dp(8));
        TextView t = new TextView(this);
        t.setText("选择表盘主题");
        t.setTextColor(Color.WHITE);
        t.setTextSize(17 * uiFont());
        t.setPadding(dp(4), 0, 0, dp(4));
        box.addView(t);
        box.addView(hint("4 套成套设计：版式、配色、装饰一起定；旧版 12 套样式已合并"));

        ScrollView sv = new ScrollView(this);
        styleGrid = new LinearLayout(this);
        styleGrid.setOrientation(LinearLayout.VERTICAL);
        sv.addView(styleGrid);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Button back = btn("返回");
        back.setOnClickListener(v -> closeStyleBox());
        box.addView(back, wide());
        return box;
    }

    private void openStyleBox() {
        rebuildStyleGrid();
        styleBox.setVisibility(View.VISIBLE);
        settingsPage.setVisibility(View.GONE);
        dock.setVisibility(View.GONE);
    }

    private void closeStyleBox() {
        styleBox.setVisibility(View.GONE);
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);
        updateDockVisibility();
    }

    /** 2 × 2 四宫格，缩略图是缓存后的 Bitmap，选中只重绘边框 */
    private void rebuildStyleGrid() {
        styleGrid.removeAllViews();
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        for (FaceStyle st : FaceStyle.ALL) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(4), dp(4), dp(4), dp(10));
            cell.addView(new Thumb(this, st),
                    new LinearLayout.LayoutParams(dp(86), dp(105)));
            TextView name = new TextView(this);
            name.setText(st.name);
            name.setTextSize(13 * uiFont());
            name.setTextColor(st.id.equals(FaceStyle.current(p).id)
                    ? Color.rgb(76, 175, 80) : Color.rgb(160, 160, 166));
            name.setPadding(0, dp(5), 0, 0);
            cell.addView(name);
            cell.setOnClickListener(v -> applyStyle(st));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0;
            lp.height = GridLayout.LayoutParams.WRAP_CONTENT;
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            lp.setMargins(dp(6), dp(4), dp(6), dp(4));
            grid.addView(cell, lp);
        }
        styleGrid.addView(grid, wide());
    }

    private Bitmap thumb(FaceStyle st, int w, int h) {
        String key = st.id + "@" + w + "x" + h;
        Bitmap b = thumbs.get(key);
        if (b == null && w > 0 && h > 0) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            FaceDrawer.drawPreview(new Canvas(b), st);
            thumbs.put(key, b);
        }
        return b;
    }

    private class Thumb extends View {
        private final FaceStyle style;

        Thumb(Activity a, FaceStyle st) {
            super(a);
            this.style = st;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            Bitmap b = thumb(style, w, h);
            if (b == null) {
                return;
            }
            float r = dp(8);
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            canvas.drawBitmap(b, 0, 0, null);
            canvas.restore();

            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(dp(2));
            border.setColor(style.id.equals(FaceStyle.current(p).id)
                    ? Color.rgb(76, 175, 80) : Color.rgb(70, 70, 74));
            canvas.drawRoundRect(new RectF(dp(1), dp(1), w - dp(1), h - dp(1)),
                    r, r, border);
        }
    }

    private void applyStyle(FaceStyle s) {
        p.edit().putString("wf_face_style", s.id).apply();
        closeStyleBox();
        rebuildSettings();
        Toast.makeText(this, "已应用 " + s.name, Toast.LENGTH_SHORT).show();
    }

    /** 顶部实时预览：直接复用表盘渲染器，按 preview 模式绘制 */
    private class PreviewStrip extends View {
        PreviewStrip(Activity a) {
            super(a);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            FaceDrawer.drawPreview(canvas, FaceStyle.current(p),
                    starTheme() && p.getBoolean("wf_star_mode", false));
        }
    }

    // ---------------- 背景图 ----------------

    private void pickBgImage() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(Intent.createChooser(i, "选择背景图"), REQ_PICK_IMAGE);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (req != REQ_PICK_IMAGE || code != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        java.io.File tmp = new java.io.File(getCacheDir(), "bg_src");
        // 部分精简 ROM 的图库返回的是缩略图 URI，先换成原图 URI 再读
        Uri srcUri = resolveOriginalUri(data.getData());
        try (InputStream in = getContentResolver().openInputStream(srcUri);
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制图片失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        // 解码 + 应用 EXIF 方向（旋转/镜像/转置），压缩保存
        try {
            BitmapFactory.Options bo = new BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(), bo);
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inSampleSize = Math.max(1, Math.max(bo.outWidth, bo.outHeight) / 1600);
            android.graphics.Bitmap raw = BitmapFactory.decodeFile(tmp.getAbsolutePath(), b);
            if (raw == null) {
                Toast.makeText(this, "无法解码这张图片", Toast.LENGTH_LONG).show();
                tmp.delete();
                return;
            }
            android.graphics.Matrix m = exifMatrix(tmp);
            if (m != null) {
                raw = android.graphics.Bitmap.createBitmap(
                        raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            }
            FileOutputStream out = openFileOutput("bg.png", MODE_PRIVATE);
            raw.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, out);
            out.close();
        } catch (Throwable t) {
            Toast.makeText(this, "处理图片失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        tmp.delete();
        p.edit().putString("wf_bg", new File(getFilesDir(), "bg.png").getAbsolutePath()).apply();
        FaceDrawer.invalidateBg();
        clockView.invalidate();
        updateBgInfo();
        refreshAll();
        int[] sz = FaceDrawer.bgPixelSize(this);
        Toast.makeText(this, sz == null ? "背景已更换"
                : "背景已更换（" + sz[0] + "×" + sz[1] + "）", Toast.LENGTH_SHORT).show();
    }

    /** EXIF 方向 → 变换矩阵（旋转 + 镜像 + 转置全量处理），无变换返回 null */
    private android.graphics.Matrix exifMatrix(File f) {
        try {
            android.media.ExifInterface ex = new android.media.ExifInterface(f.getAbsolutePath());
            int o = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL);
            android.graphics.Matrix m = new android.graphics.Matrix();
            switch (o) {
                case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    m.setScale(-1, 1);
                    return m;
                case android.media.ExifInterface.ORIENTATION_ROTATE_180:
                    m.setRotate(180);
                    return m;
                case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    m.setRotate(180);
                    m.postScale(-1, 1);
                    return m;
                case android.media.ExifInterface.ORIENTATION_TRANSPOSE:
                    m.setRotate(90);
                    m.postScale(-1, 1);
                    return m;
                case android.media.ExifInterface.ORIENTATION_ROTATE_90:
                    m.setRotate(90);
                    return m;
                case android.media.ExifInterface.ORIENTATION_TRANSVERSE:
                    m.setRotate(-90);
                    m.postScale(-1, 1);
                    return m;
                case android.media.ExifInterface.ORIENTATION_ROTATE_270:
                    m.setRotate(-90);
                    return m;
                default:
                    return null;
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 把图库返回的 URI 还原成原图 URI。
     * 部分精简 ROM 返回 .../images/thumbnails/123（缩略图），直接读会得到裁切/低清图；
     * 这里按媒体 ID 换成 .../images/media/123 再读。
     */
    private Uri resolveOriginalUri(Uri u) {
        try {
            if (u == null || !"content".equals(u.getScheme())) {
                return u;
            }
            String path = u.getPath() == null ? "" : u.getPath();
            String last = u.getLastPathSegment();
            if (last == null || !path.contains("/images/")) {
                return u;
            }
            if (last.contains(":")) {
                last = last.substring(last.lastIndexOf(':') + 1);
            }
            long id = Long.parseLong(last);
            return android.content.ContentUris.withAppendedId(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        } catch (Throwable ignored) {
            return u;
        }
    }

    private void resetBg() {
        new File(getFilesDir(), "bg.png").delete();
        p.edit().remove("wf_bg").apply();
        FaceDrawer.invalidateBg();
        clockView.invalidate();
        refreshAll();
        Toast.makeText(this, "已恢复纯黑背景", Toast.LENGTH_SHORT).show();
    }

    // ---------------- 家长控制 ----------------

    private String parentalLabel() {
        if (!ParentalControl.enabled(p)) {
            return "家长控制：关";
        }
        return "家长控制：开（"
                + ("all".equals(ParentalControl.scope(p)) ? "全部设置" : "仅应用管理") + "）";
    }

    private void onParentalClick() {
        if (!ParentalControl.enabled(p)) {
            startNewPin("设置家长密码（4 位）", () -> {
                p.edit().putString("pc_scope", "apps").apply();
                Toast.makeText(this, "家长控制已开启", Toast.LENGTH_SHORT).show();
                refreshAll();
                rebuildDrawerPage();
            });
            return;
        }
        requireParentPin(this::showParentalMenu);
    }

    private void showParentalMenu() {
        final String scope = ParentalControl.scope(p);
        new AlertDialog.Builder(this)
                .setTitle("家长控制")
                .setItems(new String[]{
                        "保护范围：" + ("all".equals(scope) ? "全部设置" : "仅应用管理") + "（点此切换）",
                        "修改家长密码",
                        "关闭家长控制"}, (d, w) -> {
                    if (w == 0) {
                        p.edit().putString("pc_scope", "all".equals(scope) ? "apps" : "all").apply();
                        Toast.makeText(this, parentalLabel(), Toast.LENGTH_SHORT).show();
                        refreshAll();
                    } else if (w == 1) {
                        startNewPin("设置新密码（4 位）", null);
                    } else {
                        p.edit().putBoolean("pc_on", false).apply();
                        Toast.makeText(this, "家长控制已关闭", Toast.LENGTH_SHORT).show();
                        refreshAll();
                        rebuildDrawerPage();
                    }
                }).show();
    }

    /** 已开启家长控制时先验证 PIN，未开启则直接执行 */
    private void requireParentPin(Runnable onOk) {
        if (!ParentalControl.enabled(p)) {
            onOk.run();
            return;
        }
        openPinPad("请输入家长密码", PIN_VERIFY, 4, true, onOk);
    }

    private void startNewPin(String title, Runnable after) {
        pinAfter = after;
        openPinPad(title, PIN_NEW1, 4, false, null);
    }

    // ---------------- 按键诊断 ----------------

    private LinearLayout buildProbe() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.rgb(8, 8, 10));
        box.setPadding(dp(12), dp(10), dp(12), dp(8));
        box.setClickable(true);

        TextView title = new TextView(this);
        title.setText("按键诊断");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("先按一下本机侧键（在诊断页外按也算，10 分钟内有效），再点「学为返回」。日志里没有 KEYCODE_* 的手表，系统在派发前就截走了，只能用底部「锁屏」。");
        hint.setTextColor(Color.rgb(150, 154, 160));
        hint.setTextSize(11);
        hint.setPadding(0, dp(2), 0, dp(4));
        box.addView(hint);

        probeLast = new TextView(this);
        probeLast.setText("等待按键…");
        probeLast.setTextColor(Color.rgb(76, 175, 80));
        probeLast.setTextSize(15);
        probeLast.setPadding(0, dp(2), 0, dp(2));
        box.addView(probeLast);

        probeBackInfo = new TextView(this);
        probeBackInfo.setTextColor(Color.rgb(170, 176, 182));
        probeBackInfo.setTextSize(12);
        probeBackInfo.setPadding(0, 0, 0, dp(2));
        box.addView(probeBackInfo);

        probeA11yInfo = new TextView(this);
        probeA11yInfo.setTextSize(12);
        probeA11yInfo.setPadding(0, 0, 0, dp(4));
        box.addView(probeA11yInfo);

        ScrollView sv = new ScrollView(this);
        probeLog = new TextView(this);
        probeLog.setTextColor(Color.rgb(210, 214, 218));
        probeLog.setTextSize(11);
        probeLog.setTypeface(Typeface.MONOSPACE);
        sv.addView(probeLog);
        LinearLayout.LayoutParams lp = wide();
        lp.weight = 1;
        box.addView(sv, lp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button a11y = btn("开启无障碍");
        a11y.setTextSize(12);
        a11y.setOnClickListener(v -> {
            if (a11yEnabled()) {
                probeLogLine("无障碍已开启；若侧键仍无反应，说明该键是系统键");
                return;
            }
            probeLogLine("打开系统无障碍设置，把「血糖表盘」打开");
            openA11ySettings();
        });

        Button learn = btn("学为返回");
        learn.setTextSize(12);
        learn.setOnClickListener(v -> learnBackKey());

        Button forget = btn("清除返回");
        forget.setTextSize(12);
        forget.setOnClickListener(v -> clearBackKey());

        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ap.setMargins(0, dp(4), dp(4), 0);
        row.addView(a11y, ap);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMargins(dp(2), dp(4), dp(2), 0);
        row.addView(learn, bp);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp2.setMargins(dp(4), dp(4), 0, 0);
        row.addView(forget, bp2);
        box.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button testLock = btn("测锁屏");
        testLock.setTextSize(12);
        testLock.setOnClickListener(v -> {
            boolean ok = LockAdmin.lockNow(this);
            probeLogLine("测锁屏 → " + (ok ? "lockNow 已执行" : "未授权，拉起授权页"));
            if (!ok) {
                LockAdmin.requestActivation(this);
            }
        });
        Button clear = btn("清空日志");
        clear.setTextSize(12);
        clear.setOnClickListener(v -> {
            probeBuf.setLength(0);
            probeLog.setText("");
            probeLast.setText("等待按键…");
            new File(getFilesDir(), "keylog.txt").delete();
        });
        Button close = btn("关闭");
        close.setTextSize(12);
        close.setOnClickListener(v -> closeProbe());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cp.setMargins(0, dp(2), dp(4), 0);
        row2.addView(testLock, cp);
        LinearLayout.LayoutParams cp0 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cp0.setMargins(dp(2), dp(2), dp(2), 0);
        row2.addView(clear, cp0);
        LinearLayout.LayoutParams cp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cp2.setMargins(dp(4), dp(2), 0, 0);
        row2.addView(close, cp2);
        box.addView(row2);
        return box;
    }

    /** 把诊断页最近按下的键记为返回键（键码 + 扫描码） */
    private void learnBackKey() {
        int code = probeLastCode;
        int scan = probeLastScan;
        if (code <= 0) {
            // 诊断页内没收到键时，退回用“最近一次按键”（10 分钟内有效）：
            // 侧键按下后系统把应用带走、回到诊断页再点也能学
            long at = p.getLong("wf_last_key_at", 0);
            if (System.currentTimeMillis() - at < 600_000) {
                code = p.getInt("wf_last_key_code", -1);
                scan = p.getInt("wf_last_key_scan", -1);
            }
        }
        if (code <= 0) {
            probeLogLine("还没收到按键：先按一下本机侧键再点「学为返回」");
            return;
        }
        p.edit().putInt("wf_back_code", code)
                .putInt("wf_back_scan", scan).apply();
        probeLogLine("已学习返回键：" + KeyEvent.keyCodeToString(code)
                + "(" + code + ") scan=" + scan);
        updateBackInfo();
    }

    private void clearBackKey() {
        p.edit().putInt("wf_back_code", -1).putInt("wf_back_scan", -1).apply();
        probeLogLine("已清除学习，恢复 BACK + PASTE 默认");
        updateBackInfo();
    }

    private String backKeyLabel() {
        int code = p.getInt("wf_back_code", -1);
        int scan = p.getInt("wf_back_scan", -1);
        if (code <= 0) {
            return "系统默认（BACK + PASTE）";
        }
        return "已学习 " + KeyEvent.keyCodeToString(code) + "(" + code + ")"
                + "（匹配只看键码，scan=" + (scan <= 0 ? "任意" : scan) + " 仅记录）";
    }

    private void updateBackInfo() {
        if (probeBackInfo != null) {
            probeBackInfo.setText("当前返回键：" + backKeyLabel());
        }
    }

    private void openProbe() {
        probeOn = true;
        probeBox.setVisibility(View.VISIBLE);
        probeBox.bringToFront();
        probeLogLine("—— 打开诊断 ——");
        probeLogLine("包名 " + getPackageName());
        probeLogLine("默认桌面 " + (isDefaultLauncher() ? "是" : "否"));
        probeLogLine("设备管理员 " + (LockAdmin.active(this) ? "已激活" : "未激活"));
        probeLogLine("当前返回键：" + backKeyLabel());
        probeLogLine("无障碍 " + (a11yEnabled() ? "已开启" : "未开启"));
        probeLogLine("就绪：先按一下侧键，再点「学为返回」");
        updateBackInfo();
        updateA11yInfo();
    }

    private void closeProbe() {
        probeOn = false;
        probeBox.setVisibility(View.GONE);
    }

    private boolean isDefaultLauncher() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        android.content.pm.ResolveInfo ri =
                getPackageManager().resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null
                && getPackageName().equals(ri.activityInfo.packageName);
    }

    /** 诊断日志：屏幕 + logcat + 文件，三处同时留痕 */
    private void probeLogLine(String s) {
        android.util.Log.i("WF_PROBE", s);
        String line = new java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
                .format(new Date()) + "  " + s;
        probeBuf.append(line).append('\n');
        if (probeBuf.length() > 6000) {
            probeBuf.delete(0, probeBuf.length() - 6000);
        }
        if (probeLog != null) {
            probeLog.setText(probeBuf);
        }
        try (java.io.FileOutputStream f =
                     new java.io.FileOutputStream(new File(getFilesDir(), "keylog.txt"), true)) {
            f.write((line + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (probeOn) {
            String act = e.getAction() == KeyEvent.ACTION_DOWN ? "DOWN" : "UP";
            String desc = KeyEvent.keyCodeToString(e.getKeyCode())
                    + " " + act
                    + " scan=" + e.getScanCode()
                    + " repeat=" + e.getRepeatCount();
            probeLogLine(desc);
            probeLast.setText(desc);
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                probeLastCode = e.getKeyCode();
                probeLastScan = e.getScanCode();
            }
        }
        int learned = p.getInt("wf_back_code", -1);
        // 扫描码在真机上不稳定（时 187 时 0），只按键码匹配
        boolean learnedMatch = learned > 0 && e.getKeyCode() == learned;
        boolean isBack = e.getKeyCode() == KeyEvent.KEYCODE_BACK;
        // 华强北侧键实测发 KEYCODE_PASTE(279)，未学习时按默认返回处理；
        // 输入框聚焦时放行，避免影响粘贴
        boolean isPaste = e.getKeyCode() == KeyEvent.KEYCODE_PASTE
                && !(getCurrentFocus() instanceof EditText);

        // 任何键的 DOWN 都留一份“最近按键”，这样即使按下后系统把应用带走，
        // 回到诊断页仍能点「学为返回」
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            p.edit().putInt("wf_last_key_code", e.getKeyCode())
                    .putInt("wf_last_key_scan", e.getScanCode())
                    .putLong("wf_last_key_at", System.currentTimeMillis()).apply();
        }

        if (!(learnedMatch || isBack || isPaste)) {
            return super.dispatchKeyEvent(e);
        }

        long now = System.currentTimeMillis();
        lastKeySeenAt = now;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down && e.getRepeatCount() == 0) {
            lastBackDownAt = now;
            triggerBack(learnedMatch ? "学习键" : isBack ? "BACK" : "PASTE");
        } else if (down) {
            // 长按重复：防抖会挡掉 700ms 内的连发，松手前的重复事件不重复锁
            triggerBack("长按");
        } else if (now - lastBackDownAt > 1200) {
            // 只收到 UP（DOWN 被系统吃掉）：补一次
            triggerBack("仅UP");
        }
        return true;
    }

    /** 统一触发入口：700ms 内只执行一次，避免 DOWN/UP/长按重复调用 lockNow */
    private void triggerBack(String from) {
        long now = System.currentTimeMillis();
        if (now - lastLockAt < 700) {
            if (probeOn) {
                probeLogLine("触发(" + from + ") → 被防抖忽略");
            }
            return;
        }
        lastLockAt = now;
        if (probeOn) {
            probeLogLine("触发(" + from + ") → 执行返回");
        }
        handleBackKey(true);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (probeOn) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_UP) {
                probeLogLine("touch " + (a == MotionEvent.ACTION_DOWN ? "DOWN " : "UP   ")
                        + (int) ev.getX() + "," + (int) ev.getY());
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private LinearLayout buildPinPad() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.setPadding(dp(18), dp(16), dp(18), dp(6));
        box.setClickable(true);

        pinTitle = new TextView(this);
        pinTitle.setTextColor(Color.WHITE);
        pinTitle.setTextSize(17);
        pinTitle.setGravity(Gravity.CENTER);
        box.addView(pinTitle, wide());

        pinDots = new TextView(this);
        pinDots.setTextColor(Color.rgb(76, 175, 80));
        pinDots.setTextSize(22);
        pinDots.setGravity(Gravity.CENTER);
        pinDots.setPadding(0, dp(6), 0, dp(2));
        box.addView(pinDots, wide());

        pinError = new TextView(this);
        pinError.setTextColor(Color.rgb(255, 82, 82));
        pinError.setTextSize(12);
        pinError.setGravity(Gravity.CENTER);
        pinError.setMinHeight(dp(22));
        box.addView(pinError, wide());

        String[][] keys = {
                {"1", "2", "3"},
                {"4", "5", "6"},
                {"7", "8", "9"},
                {"取消", "0", "⌫"}
        };
        for (String[] rowKeys : keys) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String k : rowKeys) {
                Button b = btn(k);
                b.setTextSize("取消".equals(k) ? 14 : 20);
                b.setOnClickListener(v -> onPinKey(k));
                row.addView(b, row());
            }
            box.addView(row, wide());
        }

        pinForgot = new TextView(this);
        pinForgot.setText("忘记密码？");
        pinForgot.setTextColor(Color.rgb(130, 130, 130));
        pinForgot.setTextSize(13);
        pinForgot.setGravity(Gravity.CENTER);
        pinForgot.setPadding(0, dp(8), 0, dp(4));
        pinForgot.setOnClickListener(v -> startRecovery());
        box.addView(pinForgot, wide());

        return box;
    }

    private void openPinPad(String title, int mode, int len, boolean forgot, Runnable ok) {
        if (pinBox == null) {
            return;
        }
        pinMode = mode;
        pinLen = len;
        pinOk = ok;
        pinFirst = null;
        pinInput.setLength(0);
        pinTitle.setText(title);
        pinError.setText("");
        pinForgot.setVisibility(forgot ? View.VISIBLE : View.GONE);
        updatePinDots();
        pinBox.setVisibility(View.VISIBLE);
        settingsPage.setVisibility(View.GONE);
        dock.setVisibility(View.GONE);
        long lock = ParentalControl.lockRemainMs(p);
        if (lock > 0) {
            pinError.setText("尝试过多，请 " + ((lock + 999) / 1000) + " 秒后重试");
        }
    }

    /** 忘记 PIN：改用 8 位固定恢复码，校验通过后重设 PIN */
    private void startRecovery() {
        pinMode = PIN_RECOVERY;
        pinLen = 8;
        pinOk = null;
        pinAfter = null;
        pinFirst = null;
        pinInput.setLength(0);
        pinTitle.setText("输入 8 位恢复码");
        pinError.setText("");
        pinForgot.setVisibility(View.GONE);
        updatePinDots();
    }

    private void onPinKey(String key) {
        if (pinMode == PIN_NONE) {
            return;
        }
        if ("取消".equals(key)) {
            closePinPad();
            return;
        }
        if ("⌫".equals(key)) {
            if (pinInput.length() > 0) {
                pinInput.setLength(pinInput.length() - 1);
                updatePinDots();
            }
            return;
        }
        if (pinInput.length() >= pinLen) {
            return;
        }
        pinInput.append(key);
        updatePinDots();
        if (pinInput.length() == pinLen) {
            final String v = pinInput.toString();
            ui.postDelayed(() -> completePin(v), 120);
        }
    }

    private void completePin(String v) {
        if (pinMode == PIN_NONE || pinInput.length() != pinLen || !v.contentEquals(pinInput)) {
            return;
        }
        long lock = ParentalControl.lockRemainMs(p);
        if (lock > 0) {
            pinError.setText("尝试过多，请 " + ((lock + 999) / 1000) + " 秒后重试");
            clearPinInput();
            return;
        }
        switch (pinMode) {
            case PIN_VERIFY: {
                if (ParentalControl.checkPin(p, v)) {
                    Runnable ok = pinOk;
                    closePinPad();
                    if (ok != null) {
                        ok.run();
                    }
                } else {
                    showPinFail("密码错误");
                }
                break;
            }
            case PIN_RECOVERY: {
                if (ParentalControl.checkRecovery(p, v)) {
                    Toast.makeText(this, "恢复码正确，请设置新密码", Toast.LENGTH_SHORT).show();
                    startNewPin("设置新密码（4 位）", null);
                } else {
                    showPinFail("恢复码错误");
                }
                break;
            }
            case PIN_NEW1: {
                pinFirst = v;
                pinMode = PIN_NEW2;
                pinTitle.setText("再次输入新密码");
                pinError.setText("");
                clearPinInput();
                break;
            }
            case PIN_NEW2: {
                if (v.equals(pinFirst)) {
                    ParentalControl.setPin(p, v);
                    Runnable after = pinAfter;
                    pinFirst = null;
                    closePinPad();
                    Toast.makeText(this, "家长密码已保存", Toast.LENGTH_SHORT).show();
                    refreshAll();
                    if (after != null) {
                        after.run();
                    }
                } else {
                    pinFirst = null;
                    pinMode = PIN_NEW1;
                    pinTitle.setText("设置新密码（4 位）");
                    pinError.setText("两次输入不一致，请重新设置");
                    clearPinInput();
                }
                break;
            }
            default:
                break;
        }
    }

    private void showPinFail(String prefix) {
        long lock = ParentalControl.lockRemainMs(p);
        if (lock > 0) {
            pinError.setText("尝试过多，已锁定 " + ((lock + 999) / 1000) + " 秒");
        } else {
            pinError.setText(prefix + "，还可尝试 " + ParentalControl.remainTries(p) + " 次");
        }
        clearPinInput();
    }

    private void clearPinInput() {
        pinInput.setLength(0);
        updatePinDots();
    }

    private void updatePinDots() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pinLen; i++) {
            sb.append(i < pinInput.length() ? "●" : "○");
            if (i != pinLen - 1) {
                sb.append(' ');
            }
        }
        pinDots.setText(sb.toString());
    }

    private void closePinPad() {
        if (pinBox == null) {
            return;
        }
        pinBox.setVisibility(View.GONE);
        pinMode = PIN_NONE;
        pinInput.setLength(0);
        pinOk = null;
        pinAfter = null;
        pinFirst = null;
        settingsPage.setVisibility(clockMode ? View.GONE : View.VISIBLE);
        updateDockVisibility();
    }

    private void launchIntent(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        handleBackKey(false);
    }

    /**
     * 统一返回逻辑。watchKey=true 表示来自侧键（本机实测发 KEYCODE_PASTE），
     * 诊断页里只记录、不执行，方便截图。
     */
    private void handleBackKey(boolean watchKey) {
        String from = watchKey ? "侧键(PASTE) → 返回" : "onBackPressed";
        if (probeOn) {
            probeLogLine(from + " ← 事件到达应用" + (watchKey ? "（已拦截，系统不会再吞）" : ""));
            probeLast.setText(from + " 已到达");
            return;
        }
        if (pinBox != null && pinBox.getVisibility() == View.VISIBLE) {
            closePinPad();
            return;
        }
        if (subBox != null && subBox.getVisibility() == View.VISIBLE) {
            closeSub();
            return;
        }
        if (styleBox != null && styleBox.getVisibility() == View.VISIBLE) {
            closeStyleBox();
            return;
        }
        if (pickerBox != null && pickerBox.getVisibility() == View.VISIBLE) {
            closePicker();
            return;
        }
        if (!clockMode) {
            toggleEdit();
            return;
        }
        lockScreen();
    }

    /** 表盘页返回键：已授权则熄屏锁屏，未授权先拉一次系统授权页 */
    private void lockScreen() {
        if (LockAdmin.lockNow(this)) {
            return;
        }
        LockAdmin.requestActivation(this);
        Toast.makeText(this, "授权后按返回键即可熄屏，再按一次生效", Toast.LENGTH_LONG).show();
    }

    // ---------------- 表盘 View ----------------

    private class ClockView extends View {

        private final GestureDetector gd;

        ClockView(Activity a) {
            super(a);
            // 必须可点击：否则 DOWN 返回 false 后系统不再派发后续触摸事件，手势失效
            setClickable(true);
            gd = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(MotionEvent e) {
                    return true;
                }

                /** 眼睛图标隐藏/显示血糖；星环轻触临时显示数字 8 秒 */
                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    int hit = FaceDrawer.hit(e.getX(), e.getY());
                    if (hit == FaceDrawer.HIT_EYE) {
                        toggleBgHide();
                        return true;
                    }
                    if (hit == FaceDrawer.HIT_STAR) {
                        FaceDrawer.revealStar();
                        clockView.invalidate();
                        ui.postDelayed(() -> {
                            if (clockView != null) {
                                clockView.invalidate();
                            }
                        }, 8_200L);
                        return true;
                    }
                    return false;
                }
            });
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            FaceDrawer.draw(canvas, getContext());
        }

        /** 表盘左右滑动呼出应用抽屉 */
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (gd.onTouchEvent(e)) {
                return true;
            }
            return super.onTouchEvent(e);
        }
    }

    /** 切换血糖隐私隐藏状态（眼睛图标） */
    private void toggleBgHide() {
        p.edit().putBoolean("wf_bg_hide", !p.getBoolean("wf_bg_hide", false)).apply();
        if (clockView != null) {
            clockView.invalidate();
        }
    }

    // ---------------- 控件工具 ----------------

    private Button btn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(18 * uiFont());
        b.setAllCaps(false);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        // 与设置行同一套深色圆角外观（默认灰底在暗色界面里太跳）
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(40, 40, 44));
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setTextColor(Color.rgb(230, 230, 232));
        b.setStateListAnimator(null);
        return b;
    }

    private TextView title(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.GRAY);
        t.setTextSize(14 * uiFont());
        t.setPadding(dp(4), dp(12), 0, dp(4));
        return t;
    }

    private TextView hint(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.rgb(120, 120, 126));
        t.setTextSize(12 * uiFont());
        t.setPadding(dp(4), dp(6), dp(4), dp(2));
        return t;
    }

    private LinearLayout.LayoutParams row() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams gapWide() {
        LinearLayout.LayoutParams lp = wide();
        lp.setMargins(0, dp(4), 0, dp(4));
        return lp;
    }

    private int uiFontIdx() {
        return p.getInt("wf_ui_font_idx", 0);
    }

    private float uiFont() {
        return UI_FONT_LEVELS[Math.min(uiFontIdx(), UI_FONT_LEVELS.length - 1)];
    }

    private String notifyText() {
        String m = p.getString("wf_notify", "off");
        return "off".equals(m) ? "关" : "silent".equals(m) ? "静默" : "提醒";
    }

    /** 编辑界面或用户开启「表盘常亮」时才持有屏幕常亮，否则交给系统超时熄屏 */
    private void updateKeepScreen() {
        boolean keep = !clockMode || p.getBoolean("wf_always_on", false);
        if (keep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private boolean isInteractive() {
        android.os.PowerManager pm =
                (android.os.PowerManager) getSystemService(android.content.Context.POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    /** 背景显示模式只剩两态：铺满（裁剪）/ 完整显示（留边）；拉伸已删除 */
    private String bgModeLabel() {
        String m = p.getString("wf_bg_mode", "cover");
        return "显示模式：" + ("contain".equals(m) ? "完整显示（留边）" : "铺满全屏（裁剪）");
    }

    /** 背景诊断：实际像素尺寸 + 模式 + 缩放比，判断选进来的图是否被图库缩成缩略图 */
    private void updateBgInfo() {
        if (bgInfo == null) {
            return;
        }
        int[] sz = FaceDrawer.bgPixelSize(this);
        if (sz == null) {
            bgInfo.setText("背景：纯黑（未设置图片）");
            return;
        }
        String m = p.getString("wf_bg_mode", "cover");
        int w = clockView != null ? clockView.getWidth() : 0;
        int h = clockView != null ? clockView.getHeight() : 0;
        if (w <= 0 || h <= 0) {
            w = getResources().getDisplayMetrics().widthPixels;
            h = getResources().getDisplayMetrics().heightPixels;
        }
        float s = "contain".equals(m)
                ? Math.min(w / (float) sz[0], h / (float) sz[1])
                : Math.max(w / (float) sz[0], h / (float) sz[1]);
        bgInfo.setText(String.format(Locale.US, "背景：%d×%d / %s / 缩放 %.2f",
                sz[0], sz[1], "contain".equals(m) ? "完整" : "铺满", s));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
