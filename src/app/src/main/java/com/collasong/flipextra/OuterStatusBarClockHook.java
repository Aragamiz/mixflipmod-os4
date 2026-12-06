package com.collasong.flipextra;

import android.content.Context;
import android.view.Display;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 适配 HyperOS 4 (OS4) 外屏状态栏时钟隐藏（sysui_status_bar_clock）：
 * 1. Hook HomeStatusBarViewBinderInjector.showClock / access$updateFlipStatusBarVisibility；
 * 2. 直接 Hook MiuiClock（仅限状态栏 clock / pad_clock，不影响锁屏与控制中心大时钟）的
 *    setPolicyVisibility / updateClockVisibility / setVisibility / onAttachedToWindow，
 *    确保外屏开启「隐藏外屏状态栏时钟」后任何管线刷新都无法把外屏状态栏时钟重新显示出来。
 */
public final class OuterStatusBarClockHook {

    private static final String TAG = "FlipExtra/OuterClock";
    private static final String KEY_HIDE_STATUS_BAR_CLOCK = "sysui_status_bar_clock";
    private static final String INJECTOR_CLS =
            "com.android.systemui.statusbar.pipeline.shared.ui.binder.HomeStatusBarViewBinderInjector";
    private static final String MIUI_CLOCK_CLS =
            "com.android.systemui.statusbar.views.MiuiClock";

    private static Method sIsFlipTinyScreenMethod;
    private static Method sHideClockMethod;
    private static Field sClockViewField;
    private static Field sPadClockViewField;
    private static Field sRootViewField;
    private static Field sStatusBarField;
    private static final ThreadLocal<Boolean> sInHideGuard = new ThreadLocal<>();
    private static boolean sLoggedHideOnce = false;

    private OuterStatusBarClockHook() {
    }

    public static void install(ClassLoader cl) {
        if (cl == null) {
            return;
        }
        try {
            Class<?> miuiConfigs = cl.loadClass("com.miui.utils.configs.MiuiConfigs");
            sIsFlipTinyScreenMethod = miuiConfigs.getMethod("isFlipTinyScreen", Context.class);
            sIsFlipTinyScreenMethod.setAccessible(true);
        } catch (Throwable ignored) {
        }

        // 1. Hook HomeStatusBarViewBinderInjector
        try {
            Class<?> injCls = cl.loadClass(INJECTOR_CLS);
            sHideClockMethod = injCls.getDeclaredMethod("hideClock", boolean.class);
            sHideClockMethod.setAccessible(true);
            sClockViewField = findField(injCls, "mClockView");
            sPadClockViewField = findField(injCls, "mPadClockView");
            sRootViewField = findField(injCls, "rootView");
            sStatusBarField = findField(injCls, "mStatusBar");

            XposedCompat.hookAllMethods(injCls, "showClock", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (Boolean.TRUE.equals(sInHideGuard.get())) {
                        return;
                    }
                    if (!isHideEnabled() || !isOuterScreen(param.thisObject)) {
                        return;
                    }
                    forceHideClock(param.thisObject);
                    param.setResult(null);
                }
            });

            XposedCompat.hookAllMethods(injCls, "access$updateFlipStatusBarVisibility",
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void after(XposedCompat.HookParam param) {
                            Object target = (param.args != null && param.args.length > 0)
                                    ? param.args[0] : param.thisObject;
                            if (target == null || !isHideEnabled() || !isOuterScreen(target)) {
                                return;
                            }
                            forceHideClock(target);
                        }
                    });

            XposedCompat.log(TAG + ": hooked " + INJECTOR_CLS);
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook " + INJECTOR_CLS + " failed: " + t);
        }

        // 2. 直接在 MiuiClock 层兜底拦截（防止 Kotlin Flow / ViewBinder 直接把时钟设回 VISIBLE）
        try {
            final Class<?> clockCls = cl.loadClass(MIUI_CLOCK_CLS);
            XposedCompat.hookAllMethods(clockCls, "setPolicyVisibility", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (!(param.thisObject instanceof View)) {
                        return;
                    }
                    View v = (View) param.thisObject;
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer
                            && isHideEnabled() && isStatusBarClockView(v) && isOuterScreenView(v)) {
                        param.args[0] = View.GONE;
                    }
                }
            });
            XposedCompat.hookAllMethods(clockCls, "updateClockVisibility", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (!(param.thisObject instanceof View)) {
                        return;
                    }
                    View v = (View) param.thisObject;
                    if (isHideEnabled() && isStatusBarClockView(v) && isOuterScreenView(v)) {
                        v.setVisibility(View.GONE);
                    }
                }
            });
            XposedCompat.hookAllMethods(clockCls, "onAttachedToWindow", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (!(param.thisObject instanceof View)) {
                        return;
                    }
                    View v = (View) param.thisObject;
                    if (isHideEnabled() && isStatusBarClockView(v) && isOuterScreenView(v)) {
                        v.setVisibility(View.GONE);
                    }
                }
            });
            XposedCompat.hookMethod(View.class, "setVisibility", new Class<?>[]{int.class},
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (!clockCls.isInstance(param.thisObject)) {
                                return;
                            }
                            if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                                return;
                            }
                            int vis = (Integer) param.args[0];
                            if (vis == View.VISIBLE) {
                                View v = (View) param.thisObject;
                                if (isHideEnabled() && isStatusBarClockView(v) && isOuterScreenView(v)) {
                                    param.args[0] = View.GONE;
                                }
                            }
                        }
                    });
            XposedCompat.log(TAG + ": hooked " + MIUI_CLOCK_CLS + " visibility methods");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook " + MIUI_CLOCK_CLS + " failed: " + t);
        }
    }

    private static void forceHideClock(Object injector) {
        if (injector == null) {
            return;
        }
        sInHideGuard.set(Boolean.TRUE);
        try {
            if (sHideClockMethod != null) {
                sHideClockMethod.invoke(injector, Boolean.FALSE);
            }
            for (Field f : new Field[]{sClockViewField, sPadClockViewField}) {
                if (f != null) {
                    Object v = f.get(injector);
                    if (v instanceof View) {
                        ((View) v).setVisibility(View.GONE);
                    }
                }
            }
            if (!sLoggedHideOnce) {
                sLoggedHideOnce = true;
                XposedCompat.log(TAG + ": hid outer status bar clock");
            }
        } catch (Throwable ignored) {
        } finally {
            sInHideGuard.remove();
        }
    }

    private static boolean isHideEnabled() {
        return XposedCompat.getBool(KEY_HIDE_STATUS_BAR_CLOCK, false);
    }

    private static boolean isStatusBarClockView(View v) {
        if (v == null) {
            return false;
        }
        int id = v.getId();
        if (id == View.NO_ID) {
            return false;
        }
        try {
            String name = v.getResources().getResourceEntryName(id);
            return "clock".equals(name) || "pad_clock".equals(name) || "status_bar_clock".equals(name);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isOuterScreen(Object injector) {
        return isOuterScreenView(getInjectorView(injector));
    }

    private static boolean isOuterScreenView(View view) {
        if (view == null) {
            return false;
        }
        if (sIsFlipTinyScreenMethod != null) {
            try {
                Object res = sIsFlipTinyScreenMethod.invoke(null, view.getContext());
                if (res instanceof Boolean) {
                    return (Boolean) res;
                }
            } catch (Throwable ignored) {
            }
        }
        Display display = view.getDisplay();
        if (display == null) {
            return false;
        }
        if (display.getDisplayId() != Display.DEFAULT_DISPLAY) {
            return true;
        }
        try {
            Display.Mode m = display.getMode();
            if (m != null) {
                int mw = Math.min(m.getPhysicalWidth(), m.getPhysicalHeight());
                int mh = Math.max(m.getPhysicalWidth(), m.getPhysicalHeight());
                if (mw == 1208 && mh == 1392) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static View getInjectorView(Object injector) {
        if (injector == null) {
            return null;
        }
        for (Field f : new Field[]{sClockViewField, sRootViewField, sStatusBarField}) {
            if (f != null) {
                try {
                    Object v = f.get(injector);
                    if (v instanceof View) {
                        return (View) v;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static Field findField(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
