package com.collasong.flipextra;

import android.content.Context;
import android.graphics.Insets;
import android.util.DisplayMetrics;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.PopupWindow;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 修复外屏最近任务（Recents）单应用或左侧卡片长按菜单两项问题：
 * 1. 右侧摄像头安全区边界（x=810）裁切「锁定/解锁」「应用信息」按钮 -> 钳位到安全区以内；
 * 2. 补齐原厂长按卡片微缩按压动画与退出/点击空白处时的弹性回弹动画。
 */
public final class OuterRecentsMenuFixHook {

    private static final String TAG = "FlipExtra/RecentsMenu";
    private static volatile boolean sLoggedOnce = false;
    private static final Map<PopupWindow, TargetState> sActiveTargets =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final class TargetState {
        final WeakReference<View> viewRef;
        final float origScaleX;
        final float origScaleY;

        TargetState(View v) {
            this.viewRef = new WeakReference<>(v);
            this.origScaleX = v.getScaleX();
            this.origScaleY = v.getScaleY();
        }
    }

    private OuterRecentsMenuFixHook() {
    }

    public static void install(ClassLoader cl) {
        if (cl == null) {
            return;
        }
        try {
            XposedCompat.hookMethod(PopupWindow.class, "showAtLocation",
                    new Class<?>[]{View.class, int.class, int.class, int.class},
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (!(param.thisObject instanceof PopupWindow)
                                    || param.args == null || param.args.length < 1
                                    || !(param.args[0] instanceof View)) {
                                return;
                            }
                            PopupWindow pw = (PopupWindow) param.thisObject;
                            if (pw.getWidth() != -1 || pw.getHeight() != -1) {
                                return;
                            }
                            View content = pw.getContentView();
                            if (!(content instanceof FrameLayout)) {
                                return;
                            }
                            FrameLayout fl = (FrameLayout) content;
                            if (!isRecentsActionMenu(fl)) {
                                return;
                            }
                            View anchor = (View) param.args[0];
                            clampToSafeRight(anchor, fl);
                            animateMenuOpen(pw, anchor, fl);
                        }
                    });

            XposedCompat.hookMethod(PopupWindow.class, "dismiss", new Class<?>[0],
                    new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (!(param.thisObject instanceof PopupWindow)) {
                                return;
                            }
                            PopupWindow pw = (PopupWindow) param.thisObject;
                            TargetState state = sActiveTargets.remove(pw);
                            if (state != null) {
                                animateCardRestore(state);
                            }
                        }
                    });

            XposedCompat.log(TAG + ": hooked PopupWindow.showAtLocation & dismiss");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": install failed: " + t);
        }
    }

    private static void animateMenuOpen(PopupWindow pw, View anchor, FrameLayout fl) {
        try {
            View targetCard = findFocusedTaskView(anchor.getRootView());
            if (targetCard != null) {
                TargetState state = new TargetState(targetCard);
                sActiveTargets.put(pw, state);
                targetCard.animate().cancel();
                targetCard.animate()
                        .scaleX(state.origScaleX * 0.92f)
                        .scaleY(state.origScaleY * 0.92f)
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .start();
            }
            for (int i = 0; i < fl.getChildCount(); i++) {
                View child = fl.getChildAt(i);
                child.setAlpha(0f);
                child.setScaleX(0.75f);
                child.setScaleY(0.75f);
                child.animate().cancel();
                child.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(190L)
                        .setInterpolator(new OvershootInterpolator(1.25f))
                        .start();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void animateCardRestore(TargetState state) {
        try {
            View card = state.viewRef.get();
            if (card == null) {
                return;
            }
            card.animate().cancel();
            if (card.isAttachedToWindow()) {
                card.animate()
                        .scaleX(state.origScaleX)
                        .scaleY(state.origScaleY)
                        .setDuration(230L)
                        .setInterpolator(new OvershootInterpolator(1.35f))
                        .start();
            } else {
                card.setScaleX(state.origScaleX);
                card.setScaleY(state.origScaleY);
            }
        } catch (Throwable ignored) {
        }
    }

    private static View findFocusedTaskView(View root) {
        if (!(root instanceof ViewGroup)) {
            return null;
        }
        ViewGroup vg = (ViewGroup) root;
        if (vg.getClass().getName().endsWith(".TaskView")
                && vg.getVisibility() == View.VISIBLE
                && vg.getTranslationZ() >= 9.5f) {
            return vg;
        }
        for (int i = 0; i < vg.getChildCount(); i++) {
            View found = findFocusedTaskView(vg.getChildAt(i));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static boolean isRecentsActionMenu(FrameLayout fl) {
        int count = fl.getChildCount();
        if (count != 2) {
            return false;
        }
        boolean hasLock = false;
        boolean hasInfo = false;
        for (int i = 0; i < count; i++) {
            View child = fl.getChildAt(i);
            if (!(child instanceof ImageView)) {
                return false;
            }
            CharSequence desc = child.getContentDescription();
            if (desc == null) {
                return false;
            }
            String s = desc.toString();
            if ("锁定".equals(s) || "解锁".equals(s)) {
                hasLock = true;
            } else if ("应用信息".equals(s)) {
                hasInfo = true;
            }
        }
        return hasLock && hasInfo;
    }

    private static void clampToSafeRight(View anchor, FrameLayout fl) {
        Context ctx = fl.getContext();
        if (ctx == null) {
            return;
        }
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        if (dm == null) {
            return;
        }
        int screenW = dm.widthPixels;
        int safeRight = screenW;

        try {
            WindowInsets wi = anchor.getRootWindowInsets();
            if (wi != null) {
                DisplayCutout cutout = wi.getDisplayCutout();
                if (cutout != null && cutout.getSafeInsetRight() > 0) {
                    safeRight = Math.min(safeRight, screenW - cutout.getSafeInsetRight());
                }
                Insets sys = wi.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
                if (sys != null && sys.right > 0) {
                    safeRight = Math.min(safeRight, screenW - sys.right);
                }
            }
        } catch (Throwable ignored) {
        }

        // MIX Flip 2 外屏默认 0° 方向右侧双摄区域占 810..1208，若未取到 cutout 则兜底 810
        if (safeRight == screenW && screenW == 1208 && dm.heightPixels == 1392) {
            safeRight = 810;
        }

        int padPx = Math.round(8.0f * dm.density);
        boolean adjusted = false;
        for (int i = 0; i < fl.getChildCount(); i++) {
            View child = fl.getChildAt(i);
            if (!(child.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
                continue;
            }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) child.getLayoutParams();
            int btnW = lp.width > 0 ? lp.width : Math.round(56.0f * dm.density);
            int maxLeft = Math.max(padPx, safeRight - btnW - padPx);
            if (lp.leftMargin > maxLeft) {
                lp.leftMargin = maxLeft;
                child.setLayoutParams(lp);
                adjusted = true;
            }
        }
        if (adjusted && !sLoggedOnce) {
            sLoggedOnce = true;
            XposedCompat.log(TAG + ": clamped recents long-press menu to safeRight=" + safeRight);
        }
    }
}
