package com.collasong.flipextra;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.hardware.display.DisplayManager;
import android.util.DisplayMetrics;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 修复原版「外屏应用顶栏适配（outer_app_status_height_<pkg>）」在 HyperOS 4 (bixi) 失效的问题：
 * 原版通过 DisplayManager.getDisplay(0).getMode() 判断 1208x1392，但在 HyperOS 4 上
 * displayId=0 始终为内屏 1224x2912，外屏为 displayId=1 (1208x1392)，导致原判断恒为 false。
 * 本 Hook 改用 Display 0/1 亮屏状态 + DisplayMetrics 双重判定外屏，在隐藏外屏状态栏时将
 * 已勾选应用的 status_bar_height* 资源尺寸清零。
 */
public final class OuterAppTopBarHook {

    private static final String TAG = "FlipExtra/OuterTopBar";
    private static final String KEY_HIDE_OUTER_STATUS_BAR = "sysui_hide_outer_status_bar";
    private static final String KEY_PREFIX = "outer_app_status_height_";

    private static volatile Context sAppContext;
    private static volatile long sOuterCheckAt = 0L;
    private static volatile boolean sOuterActiveCached = false;

    private OuterAppTopBarHook() {
    }

    public static void install(String pkg, ClassLoader cl) {
        if (pkg == null || pkg.isEmpty() || cl == null) {
            return;
        }
        if (!XposedCompat.getBool(KEY_PREFIX + pkg, false)) {
            return;
        }

        try {
            Class<?> atCls = cl.loadClass("android.app.ActivityThread");
            Method curApp = atCls.getMethod("currentApplication");
            Object app = curApp.invoke(null);
            if (app instanceof Context) {
                sAppContext = ((Context) app).getApplicationContext();
            }
        } catch (Throwable ignored) {
        }

        try {
            XposedCompat.hookMethod(Application.class, "attach", new Class<?>[]{Context.class},
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (param.args != null && param.args.length > 0 && param.args[0] instanceof Context) {
                                Context ctx = (Context) param.args[0];
                                Context appCtx = ctx.getApplicationContext();
                                sAppContext = (appCtx != null) ? appCtx : ctx;
                            }
                        }
                    });
        } catch (Throwable ignored) {
        }

        final Set<Integer> statusBarIds = ConcurrentHashMap.newKeySet();
        String[] names = {
                "status_bar_height",
                "status_bar_height_portrait",
                "status_bar_height_landscape",
                "status_bar_height_default"
        };
        Resources sysRes = Resources.getSystem();
        for (String name : names) {
            int id = sysRes.getIdentifier(name, "dimen", "android");
            if (id != 0) {
                statusBarIds.add(id);
            }
        }
        if (statusBarIds.isEmpty()) {
            return;
        }

        final ThreadLocal<Boolean> reentering = new ThreadLocal<>();
        final Set<Integer> loggedIds = ConcurrentHashMap.newKeySet();
        String[] methods = {"getDimension", "getDimensionPixelSize", "getDimensionPixelOffset"};

        for (final String methodName : methods) {
            try {
                XposedCompat.hookMethod(Resources.class, methodName, new Class<?>[]{int.class},
                        new XposedCompat.SimpleCallback() {
                            @Override
                            public void before(XposedCompat.HookParam param) {
                                if (param.args == null || param.args.length == 0
                                        || !(param.args[0] instanceof Integer)) {
                                    return;
                                }
                                int id = (Integer) param.args[0];
                                if (!statusBarIds.contains(id)) {
                                    return;
                                }
                                if (Boolean.TRUE.equals(reentering.get())) {
                                    return;
                                }
                                try {
                                    reentering.set(Boolean.TRUE);
                                    if (!shouldZeroTopBar(pkg, (Resources) param.thisObject)) {
                                        return;
                                    }
                                    if (loggedIds.add(id)) {
                                        XposedCompat.log(TAG + ": status_bar_height -> 0 for " + pkg + " (id=0x"
                                                + Integer.toHexString(id) + ")");
                                    }
                                    param.setResult("getDimension".equals(methodName) ? 0.0f : 0);
                                } finally {
                                    reentering.remove();
                                }
                            }
                        });
            } catch (Throwable t) {
                XposedCompat.log(TAG + ": hook Resources." + methodName + " failed: " + t);
            }
        }
        XposedCompat.log(TAG + ": installed for " + pkg);
    }

    private static boolean shouldZeroTopBar(String pkg, Resources res) {
        if (!XposedCompat.getBool(KEY_HIDE_OUTER_STATUS_BAR, false)) {
            return false;
        }
        if (!XposedCompat.getBool(KEY_PREFIX + pkg, false)) {
            return false;
        }
        if (res != null) {
            DisplayMetrics dm = res.getDisplayMetrics();
            if (dm != null) {
                int maxSide = Math.max(dm.widthPixels, dm.heightPixels);
                // 内屏 1224x2912 绝不修改
                if (maxSide >= 2400) {
                    return false;
                }
            }
        }
        return isOuterScreenActive();
    }

    private static boolean isOuterScreenActive() {
        long now = System.currentTimeMillis();
        if (now - sOuterCheckAt <= 200L) {
            return sOuterActiveCached;
        }
        boolean active = false;
        Context ctx = sAppContext;
        if (ctx != null) {
            try {
                DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    Display d0 = dm.getDisplay(Display.DEFAULT_DISPLAY);
                    Display d1 = dm.getDisplay(1);
                    if (d0 != null && d1 != null) {
                        active = (d0.getState() != Display.STATE_ON && d1.getState() == Display.STATE_ON);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        sOuterActiveCached = active;
        sOuterCheckAt = now;
        return active;
    }
}
