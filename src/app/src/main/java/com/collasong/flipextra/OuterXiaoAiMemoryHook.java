package com.collasong.flipextra;

import java.lang.reflect.Method;

/**
 * 解除超级小爱记忆/收藏自动同步在外屏合盖态的云端限制（运行在 com.miui.voiceassist 进程）：
 * <p>
 * 根因：外屏（如小红书）点收藏触发 favorite_auto_sync（或 AI 键/三指上滑触发记忆）时，
 * com.xiaomi.voiceassist.engine.context.j0.generateDeviceState() 调用
 * d91.i.isFlipDeviceOuterScreen() 返回 true，并将 Sys.DeviceState.mode 设为 "Phone_Simple" 上报云端。
 * 云端据此直接返回「当前屏幕状态不支持该功能，请切换至竖屏使用」。
 * <p>
 * 策略：
 * 1) 不全局修改 isFlipDeviceOuterScreen()，避免破坏外屏悬浮窗/卡片布局；
 * 2) 仅在 VoiceService.triggerMemoryWithScreenshot() 触发记忆请求后的短窗口内，
 *    且处于 j0.generateDeviceState() 执行期间，临时将 d91.i.isFlipDeviceOuterScreen() 返回 false，
 *    同时在 after 兜底清除 "Phone_Simple" mode，使云端按正常竖屏处理收藏/记忆请求。
 */
public final class OuterXiaoAiMemoryHook {

    private static final String TAG = "FlipExtra/XiaoAiMemory";
    private static final long MEMORY_BYPASS_WINDOW_MS = 8_000L;
    private static final String MODE_PHONE_SIMPLE = "Phone_Simple";

    private static volatile long sMemoryBypassUntilMs = 0L;
    private static volatile String sLastMemoryOrigin = "";
    private static final ThreadLocal<Boolean> sInBypassDeviceState = new ThreadLocal<>();

    private OuterXiaoAiMemoryHook() {
    }

    public static void install(ClassLoader cl) {
        if (cl == null) {
            return;
        }
        int installed = 0;

        // 1. 监听记忆/收藏自动同步唯一入口 VoiceService.triggerMemoryWithScreenshot(...)
        try {
            Class<?> vsCls = cl.loadClass("com.xiaomi.voiceassistant.VoiceService");
            XposedCompat.hookAllMethods(vsCls, "triggerMemoryWithScreenshot", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (!XposedCompat.getBool(ExtraPrefsUI.KEY_XIAOAI_OUTER_MEMORY_FIX, true)) {
                        return;
                    }
                    String origin = (param.args != null && param.args.length >= 2 && param.args[1] instanceof String)
                            ? (String) param.args[1] : "";
                    if (isMemoryOrigin(origin)) {
                        sLastMemoryOrigin = origin;
                        sMemoryBypassUntilMs = System.currentTimeMillis() + MEMORY_BYPASS_WINDOW_MS;
                        XposedCompat.log(TAG + ": armed bypass window for origin=" + origin);
                    }
                }
            });
            installed++;
            XposedCompat.log(TAG + ": hooked VoiceService.triggerMemoryWithScreenshot");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook VoiceService.triggerMemoryWithScreenshot failed: " + t);
        }

        // 2. 包裹 j0.generateDeviceState(...)，仅在记忆窗口内临时抑制外屏判定
        try {
            Class<?> j0Cls = cl.loadClass("com.xiaomi.voiceassist.engine.context.j0");
            XposedCompat.hookAllMethods(j0Cls, "generateDeviceState", new XposedCompat.Callback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (!XposedCompat.getBool(ExtraPrefsUI.KEY_XIAOAI_OUTER_MEMORY_FIX, true)) {
                        return;
                    }
                    if (System.currentTimeMillis() < sMemoryBypassUntilMs) {
                        sInBypassDeviceState.set(Boolean.TRUE);
                        XposedCompat.log(TAG + ": bypassing Phone_Simple in generateDeviceState (origin="
                                + sLastMemoryOrigin + ")");
                    }
                }

                @Override
                public void after(XposedCompat.HookParam param) {
                    boolean wasBypassing = Boolean.TRUE.equals(sInBypassDeviceState.get());
                    sInBypassDeviceState.remove();
                    if (!wasBypassing) {
                        return;
                    }
                    // 兜底：若未来版本内联了 isFlipDeviceOuterScreen，直接检查并清除 mode="Phone_Simple"
                    clearPhoneSimpleIfPresent(param.getResult());
                }
            });
            installed++;
            XposedCompat.log(TAG + ": hooked j0.generateDeviceState");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook j0.generateDeviceState failed: " + t);
        }

        // 3. 仅在 generateDeviceState 记忆窗口内让 d91.i.isFlipDeviceOuterScreen 返回 false
        try {
            Class<?> devHelperCls = cl.loadClass("d91.i");
            XposedCompat.hookAllMethods(devHelperCls, "isFlipDeviceOuterScreen", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (Boolean.TRUE.equals(sInBypassDeviceState.get())) {
                        param.setResult(Boolean.FALSE);
                        XposedCompat.log(TAG + ": suppressed isFlipDeviceOuterScreen() -> false for memory request");
                    }
                }
            });
            installed++;
            XposedCompat.log(TAG + ": hooked d91.i.isFlipDeviceOuterScreen");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook d91.i.isFlipDeviceOuterScreen failed: " + t);
        }

        XposedCompat.log(TAG + ": install done (hooks=" + installed + ")");
    }

    private static boolean isMemoryOrigin(String origin) {
        if (origin == null || origin.isEmpty()) {
            return true;
        }
        return origin.contains("favorite_auto_sync")
                || origin.contains("ai_physical_key")
                || origin.contains("three_gesture_up")
                || origin.contains("memory");
    }

    private static void clearPhoneSimpleIfPresent(Object ctxResult) {
        if (ctxResult == null) {
            return;
        }
        try {
            Method getPayload = ctxResult.getClass().getMethod("getPayload");
            Object payload = getPayload.invoke(ctxResult);
            if (payload == null) {
                return;
            }
            Method getMode = payload.getClass().getMethod("getMode");
            Object modeOpt = getMode.invoke(payload);
            if (modeOpt == null) {
                return;
            }
            Method isPresent = modeOpt.getClass().getMethod("isPresent");
            if (!Boolean.TRUE.equals(isPresent.invoke(modeOpt))) {
                return;
            }
            Method get = modeOpt.getClass().getMethod("get");
            Object modeVal = get.invoke(modeOpt);
            if (MODE_PHONE_SIMPLE.equals(modeVal)) {
                Method setMode = payload.getClass().getMethod("setMode", String.class);
                setMode.invoke(payload, new Object[]{null});
                XposedCompat.log(TAG + ": fallback cleared DeviceState.mode Phone_Simple -> null");
            }
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": clearPhoneSimpleIfPresent skipped: " + t);
        }
    }
}
