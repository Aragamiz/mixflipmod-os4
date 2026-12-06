package com.collasong.flipextra;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 适配 HyperOS 4 (OS4) 外屏状态栏时钟隐藏（sysui_status_bar_clock）：
 * 1. Hook HomeStatusBarViewBinderInjector.showClock / access$updateFlipStatusBarVisibility；
 * 2. 直接 Hook Clock / MiuiClock（仅限状态栏 clock / pad_clock，不影响锁屏与控制中心大时钟）的
 *    setPolicyVisibility / updateClockVisibility / setVisibility / onAttachedToWindow；
 * 3. 注册 RemotePreferences 变更监听，开关切换后主线程立即刷新已跟踪时钟视图的可见性。
 */
public final class OuterStatusBarClockHook {

    private static final String TAG = "FlipExtra/OuterClock";
    private static final String KEY_HIDE_STATUS_BAR_CLOCK = "sysui_status_bar_clock";
    private static final String INJECTOR_CLS =
            "com.android.systemui.statusbar.pipeline.shared.ui.binder.HomeStatusBarViewBinderInjector";
    private static final String BASE_CLOCK_CLS =
            "com.android.systemui.statusbar.policy.Clock";
    private static final String MIUI_CLOCK_CLS =
            "com.android.systemui.statusbar.views.MiuiClock";
    private static final String TINY_CLOCK_CLS =
            "com.android.systemui.statusbar.views.TinyMiuiClockView";

    private static Method sIsFlipTinyScreenMethod;
    private static Method sHideClockMethod;
    private static Field sClockViewField;
    private static Field sPadClockViewField;
    private static Field sRootViewField;
    private static Field sStatusBarField;
    private static final ThreadLocal<Boolean> sInHideGuard = new ThreadLocal<>();
    private static final Set<View> sTrackedClockViews =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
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

        Log.i(TAG, "init: hideClock=" + isHideEnabled()
                + ", hideOuterStatusBar=" + XposedCompat.getBool("sysui_hide_outer_status_bar", false));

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

        // 2. 直接在 Clock / MiuiClock / TinyMiuiClockView 层兜底拦截
        try {
            final Class<?> baseClockCls = loadClassOrNull(cl, BASE_CLOCK_CLS);
            final Class<?> miuiClockCls = loadClassOrNull(cl, MIUI_CLOCK_CLS);
            final Class<?> tinyClockCls = loadClassOrNull(cl, TINY_CLOCK_CLS);

            if (miuiClockCls != null) {
                hookClockClassMethods(miuiClockCls);
            }
            if (baseClockCls != null && (miuiClockCls == null || !baseClockCls.isAssignableFrom(miuiClockCls))) {
                hookClockClassMethods(baseClockCls);
            }
            if (tinyClockCls != null
                    && (miuiClockCls == null || !miuiClockCls.isAssignableFrom(tinyClockCls))
                    && (baseClockCls == null || !baseClockCls.isAssignableFrom(tinyClockCls))) {
                hookClockClassMethods(tinyClockCls);
            }

            XposedCompat.hookMethod(View.class, "setVisibility", new Class<?>[]{int.class},
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (!isTargetClockInstance(param.thisObject, baseClockCls, miuiClockCls, tinyClockCls)) {
                                return;
                            }
                            View v = (View) param.thisObject;
                            if (!isStatusBarClockView(v)) {
                                return;
                            }
                            trackClockView(v);
                            if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer)) {
                                return;
                            }
                            int vis = (Integer) param.args[0];
                            if (vis == View.VISIBLE && isHideEnabled() && isOuterScreenView(v)) {
                                param.args[0] = View.GONE;
                                logHideOnce(v);
                            }
                        }
                    });

            XposedCompat.hookMethod(View.class, "onAttachedToWindow", new Class<?>[0],
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void after(XposedCompat.HookParam param) {
                            if (!isTargetClockInstance(param.thisObject, baseClockCls, miuiClockCls, tinyClockCls)) {
                                return;
                            }
                            View v = (View) param.thisObject;
                            if (!isStatusBarClockView(v)) {
                                return;
                            }
                            trackClockView(v);
                            if (isHideEnabled() && isOuterScreenView(v)) {
                                v.setVisibility(View.GONE);
                                logHideOnce(v);
                            }
                        }
                    });

            XposedCompat.log(TAG + ": hooked Clock/MiuiClock visibility methods");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook Clock/MiuiClock failed: " + t);
        }

        // 3. 监听开关实时变化，立即刷新所有已跟踪的状态栏时钟视图
        try {
            SharedPreferences sp = XposedCompat.getRemotePrefs();
            if (sp != null) {
                sp.registerOnSharedPreferenceChangeListener((prefs, key) -> {
                    if (KEY_HIDE_STATUS_BAR_CLOCK.equals(key)) {
                        sMainHandler.post(OuterStatusBarClockHook::refreshAllTrackedClockViews);
                    }
                });
            }
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": register pref listener failed: " + t);
        }
    }

    private static void refreshAllTrackedClockViews() {
        boolean hide = isHideEnabled();
        Log.i(TAG, "pref changed: hideClock=" + hide + ", tracked=" + sTrackedClockViews.size());
        synchronized (sTrackedClockViews) {
            for (View v : sTrackedClockViews) {
                if (v == null || !isOuterScreenView(v)) {
                    continue;
                }
                v.setVisibility(hide ? View.GONE : View.VISIBLE);
            }
        }
    }

    private static void trackClockView(View v) {
        if (v == null) {
            return;
        }
        synchronized (sTrackedClockViews) {
            sTrackedClockViews.add(v);
        }
    }

    private static Class<?> loadClassOrNull(ClassLoader cl, String name) {
        try {
            return cl.loadClass(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isTargetClockInstance(Object obj, Class<?> baseCls, Class<?> miuiCls, Class<?> tinyCls) {
        if (!(obj instanceof View)) {
            return false;
        }
        return (baseCls != null && baseCls.isInstance(obj))
                || (miuiCls != null && miuiCls.isInstance(obj))
                || (tinyCls != null && tinyCls.isInstance(obj));
    }

    private static void hookClockClassMethods(Class<?> cls) {
        XposedCompat.hookAllMethods(cls, "setPolicyVisibility", new XposedCompat.SimpleCallback() {
            @Override
            public void before(XposedCompat.HookParam param) {
                if (!(param.thisObject instanceof View)) {
                    return;
                }
                View v = (View) param.thisObject;
                if (!isStatusBarClockView(v)) {
                    return;
                }
                trackClockView(v);
                if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer
                        && isHideEnabled() && isOuterScreenView(v)) {
                    param.args[0] = View.GONE;
                    logHideOnce(v);
                }
            }
        });
        XposedCompat.hookAllMethods(cls, "updateClockVisibility", new XposedCompat.SimpleCallback() {
            @Override
            public void after(XposedCompat.HookParam param) {
                if (!(param.thisObject instanceof View)) {
                    return;
                }
                View v = (View) param.thisObject;
                if (!isStatusBarClockView(v)) {
                    return;
                }
                trackClockView(v);
                if (isHideEnabled() && isOuterScreenView(v)) {
                    v.setVisibility(View.GONE);
                    logHideOnce(v);
                }
            }
        });
    }

    private static void logHideOnce(View v) {
        if (!sLoggedHideOnce) {
            sLoggedHideOnce = true;
            Log.i(TAG, "hid outer status bar clock: " + (v != null ? v.getClass().getSimpleName() : "null"));
            XposedCompat.log(TAG + ": hid outer status bar clock");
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
                        trackClockView((View) v);
                        ((View) v).setVisibility(View.GONE);
                    }
                }
            }
            logHideOnce(null);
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
            return "clock".equals(name) || "pad_clock".equals(name)
                    || "status_bar_clock".equals(name) || "tiny_clock".equals(name) || "flip_clock".equals(name);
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
        try {
            DisplayMetrics dm = view.getResources().getDisplayMetrics();
            if (dm != null) {
                int mw = Math.min(dm.widthPixels, dm.heightPixels);
                int mh = Math.max(dm.widthPixels, dm.heightPixels);
                if (mw == 1208 && mh == 1392) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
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
        return display != null && display.getDisplayId() != Display.DEFAULT_DISPLAY;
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
        for (Class<?> c = injector.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (View.class.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(injector);
                        if (v instanceof View) {
                            return (View) v;
                        }
                    } catch (Throwable ignored) {
                    }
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
