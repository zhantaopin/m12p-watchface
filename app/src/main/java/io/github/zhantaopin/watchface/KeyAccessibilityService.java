package io.github.zhantaopin.watchface;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍截键：ROM 在窗口派发前把侧键（KEYCODE_PASTE）吃掉时，
 * 无障碍服务仍能通过 filter key events 拿到，再交给 MainActivity 执行熄屏。
 * 只在表盘应用前台时消费事件，不影响其它应用的按键。
 */
public class KeyAccessibilityService extends AccessibilityService {

    static volatile KeyAccessibilityService INSTANCE;

    private SharedPreferences p;

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        INSTANCE = this;
        p = getSharedPreferences("wf", MODE_PRIVATE);
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
                setServiceInfo(info);
            }
        } catch (Throwable ignored) {
        }
        p.edit().putBoolean("a11y_ready", true).apply();
        MainActivity.refreshA11yUi();
    }

    @Override
    public boolean onKeyEvent(KeyEvent e) {
        if (p == null) {
            p = getSharedPreferences("wf", MODE_PRIVATE);
        }
        // 只在表盘应用前台时接管，避免耽误其它应用的按键
        if (!MainActivity.FOREGROUND) {
            return false;
        }
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            p.edit().putInt("wf_last_key_code", code)
                    .putInt("wf_last_key_scan", e.getScanCode())
                    .putLong("wf_last_key_at", System.currentTimeMillis()).apply();
        }
        int learned = p.getInt("wf_back_code", -1);
        boolean match = (learned > 0 && code == learned)
                || code == KeyEvent.KEYCODE_PASTE
                || code == KeyEvent.KEYCODE_BACK;
        if (!match) {
            return false;
        }
        // 只在首次按下时触发一次；UP/长按重复都要吞掉，
        // 否则 UP 会落到 ROM，被厂商服务当成 PASTE 处理把应用带到后台
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            MainActivity.deliverA11yKey();
        }
        return true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 本服务只过滤按键，不读取窗口内容
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        INSTANCE = null;
        getSharedPreferences("wf", MODE_PRIVATE).edit().putBoolean("a11y_ready", false).apply();
        MainActivity.refreshA11yUi();
        super.onDestroy();
    }
}
