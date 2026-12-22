package io.github.zhantaopin.watchface;

import android.app.Activity;
import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * 返回键熄屏所需的设备管理员（仅 force-lock 策略）。
 * 普通应用在 Android 8.1 上只能用 lockNow() 锁屏，不能直接调 PowerManager。
 */
public class LockAdmin extends DeviceAdminReceiver {

    private static ComponentName cn(Context c) {
        return new ComponentName(c, LockAdmin.class);
    }

    static boolean active(Context c) {
        DevicePolicyManager dpm =
                (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isAdminActive(cn(c));
    }

    /** 已激活则立即熄屏；未激活返回 false，由调用方拉起授权页 */
    static boolean lockNow(Context c) {
        if (!active(c)) {
            return false;
        }
        DevicePolicyManager dpm =
                (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        try {
            dpm.lockNow();
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    /** 首次按下返回键时拉起系统授权页；极少数 ROM 没有该页面则提示走电源键 */
    static void requestActivation(Activity a) {
        Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
        i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, cn(a));
        i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "允许后，在表盘按返回键即可直接熄屏锁屏");
        try {
            a.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(a, "系统不支持设备管理员，请用电源键锁屏", Toast.LENGTH_LONG).show();
        }
    }
}
