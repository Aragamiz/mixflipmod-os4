package com.collasong.flipextra;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 外屏自定义小部件框架（com.miui.fliphome）：
 * - 小部件文件夹（flipextra_folder）：
 *   1. 纯图标 2×3 布局（固定上限 5 直达 + 右下角 2×2 微缩 4 个），无多余文字
 *   2. 背景完全透出宿主 FlipMaMlHostView 的原厂/WidgetGlassHook 柔光玻璃，样式 100% 同步
 *   3. 点击右下角 2×2 微缩：直接在原小部件上弹出同款柔光玻璃 2×2 纯图标方框（无文字、正方形不压扁）
 *   4. 支持长按拖动自动换位（仿内屏官方文件夹换位逻辑）
 */
public final class FlipCustomWidgetHook {

    private static final String TAG = "FlipExtra/CustomWidget";

    private static final String CLS_DEFAULT_CONFIG = "com.miui.fliphome.widget.model.FlipWatchDefaultConfig";
    private static final String CLS_MAML_COMPAT = "com.miui.fliphome.widget.ui.maml.FlipMaMlWidgetCompat";
    private static final String CLS_MAML_HOST = "com.miui.fliphome.widget.ui.maml.FlipMaMlHostView";
    private static final String CLS_WIDGET_INFO = "com.miui.fliphome.widget.FlipWidgetInfo";
    private static final String CLS_WIDGET_BG_HELPER = "com.miui.fliphome.widget.WidgetBgHelper";

    private static final int OVERLAY_2X2_ID = 0x5F327832;

    private static final List<WeakReference<FolderWidgetController>> sActiveWidgets = new ArrayList<>();
    private static volatile boolean sReceiverRegistered = false;
    private static volatile boolean sLastDarkText = false;

    private FlipCustomWidgetHook() {
    }

    public static void install(ClassLoader cl) {
        if (!XposedCompat.getBool(ExtraPrefsUI.KEY_FLIPHOME_CUSTOM_WIDGETS, true)) {
            XposedCompat.log("FlipExtra/CustomWidget: disabled by pref");
            return;
        }
        hookDefaultConfig(cl);
        hookMamlCompat(cl);
        hookWidgetBgHelper(cl);
        XposedCompat.log("FlipExtra/CustomWidget: armed custom outer-screen widget framework (5+4 Folder Widget ready)");
    }

    private static void ensureReceiver(Context ctx) {
        if (sReceiverRegistered || ctx == null) {
            return;
        }
        synchronized (FlipCustomWidgetHook.class) {
            if (sReceiverRegistered) {
                return;
            }
            try {
                Context appCtx = ctx.getApplicationContext();
                if (appCtx == null) appCtx = ctx;
                IntentFilter filter = new IntentFilter(FlipFolderStore.ACTION_FOLDERS_CHANGED);
                BroadcastReceiver rx = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        FlipFolderStore.updateCacheFromBroadcast(context, intent);
                        new Handler(Looper.getMainLooper()).post(FlipCustomWidgetHook::refreshAllActiveWidgets);
                    }
                };
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED);
                } else {
                    appCtx.registerReceiver(rx, filter);
                }
                sReceiverRegistered = true;
                Log.i(TAG, "registered ACTION_FOLDERS_CHANGED live receiver");
            } catch (Throwable t) {
                Log.w(TAG, "registerReceiver failed", t);
            }
        }
    }

    public static void refreshAllActiveWidgets() {
        synchronized (sActiveWidgets) {
            Iterator<WeakReference<FolderWidgetController>> it = sActiveWidgets.iterator();
            while (it.hasNext()) {
                FolderWidgetController c = it.next().get();
                if (c == null) {
                    it.remove();
                } else {
                    c.refresh();
                }
            }
        }
    }

    private static void applyTextColorToAll(boolean darkText) {
        sLastDarkText = darkText;
        synchronized (sActiveWidgets) {
            Iterator<WeakReference<FolderWidgetController>> it = sActiveWidgets.iterator();
            while (it.hasNext()) {
                FolderWidgetController c = it.next().get();
                if (c == null) {
                    it.remove();
                } else {
                    c.applyThemeColor(darkText);
                }
            }
        }
    }

    private static void hookWidgetBgHelper(ClassLoader cl) {
        try {
            Class<?> helperCls = cl.loadClass(CLS_WIDGET_BG_HELPER);
            XposedCompat.hookAllMethods(helperCls, "refreshMamlParams", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args != null && param.args.length >= 3 && param.args[2] instanceof Integer) {
                        int mamlTextColor = (Integer) param.args[2];
                        boolean darkText = (mamlTextColor == 1);
                        if (darkText != sLastDarkText) {
                            applyTextColorToAll(darkText);
                        }
                    }
                }
            });
            XposedCompat.log("FlipExtra/CustomWidget: hooked WidgetBgHelper.refreshMamlParams for glass theme sync");
        } catch (Throwable t) {
            Log.w(TAG, "hook WidgetBgHelper failed", t);
        }
    }

    private static Context getAppContext() {
        try {
            Class<?> atCls = Class.forName("android.app.ActivityThread");
            Object app = atCls.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                return (Context) app;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void hookDefaultConfig(ClassLoader cl) {
        try {
            Class<?> cfgCls = cl.loadClass(CLS_DEFAULT_CONFIG);

            XposedCompat.hookAllMethods(cfgCls, "loadAllWidget", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    Object res = param.getResult();
                    if (!(res instanceof List)) {
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) res;
                    Context ctx = (param.args.length > 0 && param.args[0] instanceof Context)
                            ? (Context) param.args[0] : getAppContext();
                    if (ctx == null) {
                        return;
                    }
                    ensureReceiver(ctx);
                    for (Object info : list) {
                        Object t = XposedCompat.getField(info, "mTypeTag");
                        Object fn = XposedCompat.getField(info, "mFileName");
                        if (FlipFolderStore.WIDGET_TYPE_FOLDER.equals(t)
                                || FlipFolderStore.WIDGET_TYPE_FOLDER.equals(fn)) {
                            return;
                        }
                    }
                    Object folderInfo = createFolderWidgetInfo(cl, ctx);
                    if (folderInfo != null) {
                        setField(folderInfo, "mShowInSetPage", list.size());
                        list.add(folderInfo);
                        XposedCompat.log("FlipExtra/CustomWidget: injected flipextra_folder into loadAllWidget (total=" + list.size() + ")");
                    }
                }
            });

            XposedCompat.hookAllMethods(cfgCls, "getIndexOfSortedTypes", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args.length > 0 && FlipFolderStore.WIDGET_TYPE_FOLDER.equals(param.args[0])) {
                        param.setResult(100);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "hookDefaultConfig failed", t);
        }
    }

    private static void hookMamlCompat(ClassLoader cl) {
        try {
            Class<?> compatCls = cl.loadClass(CLS_MAML_COMPAT);

            XposedCompat.hookAllMethods(compatCls, "createWidgetInfo", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (param.args == null || param.args.length == 0) {
                        return;
                    }
                    String target = null;
                    Context ctx = null;
                    if (param.args.length == 1 && param.args[0] instanceof String) {
                        target = (String) param.args[0];
                        ctx = getAppContext();
                    } else if (param.args.length >= 2 && param.args[0] instanceof Context && param.args[1] instanceof String) {
                        ctx = (Context) param.args[0];
                        target = (String) param.args[1];
                    }
                    if (target != null && (FlipFolderStore.WIDGET_TYPE_FOLDER.equals(target)
                            || target.endsWith(FlipFolderStore.WIDGET_TYPE_FOLDER))) {
                        if (ctx == null) ctx = getAppContext();
                        if (ctx != null) {
                            Object info = createFolderWidgetInfo(cl, ctx);
                            if (info != null) {
                                param.setResult(info);
                            }
                        }
                    }
                }
            });

            XposedCompat.hookAllMethods(compatCls, "createMamlHostView", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (param.args == null || param.args.length < 2) {
                        return;
                    }
                    Context ctx = param.args[0] instanceof Context ? (Context) param.args[0] : getAppContext();
                    Object info = param.args[1];
                    if (ctx == null || info == null) {
                        return;
                    }
                    Object type = XposedCompat.getField(info, "mTypeTag");
                    Object fn = XposedCompat.getField(info, "mFileName");
                    if (!FlipFolderStore.WIDGET_TYPE_FOLDER.equals(type)
                            && !FlipFolderStore.WIDGET_TYPE_FOLDER.equals(fn)) {
                        return;
                    }
                    ensureReceiver(ctx);
                    View host = createFolderHostView(cl, ctx);
                    if (host != null) {
                        param.setResult(host);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "hookMamlCompat failed", t);
        }
    }

    private static Object createFolderWidgetInfo(ClassLoader cl, Context ctx) {
        try {
            Class<?> infoCls = cl.loadClass(CLS_WIDGET_INFO);
            Constructor<?> ctor = infoCls.getDeclaredConstructor(String.class);
            ctor.setAccessible(true);
            Object info = ctor.newInstance(FlipFolderStore.WIDGET_TYPE_FOLDER);
            String preview = FlipFolderStore.ensureWidgetPreviewPng(ctx);
            setField(info, "mTypeTag", FlipFolderStore.WIDGET_TYPE_FOLDER);
            setField(info, "mTitle", "常用文件夹");
            setField(info, "mCategory", "日常");
            setField(info, "mAppPackageName", "com.miui.fliphome");
            setField(info, "mResPath", "");
            setField(info, "mLightPreviewPath", preview);
            setField(info, "mDarkPreviewPath", preview);
            setField(info, "mZHCNLightPreviewPath", preview);
            setField(info, "mZHCNDarkPreviewPath", preview);
            setField(info, "mENUSLightPreviewPath", preview);
            setField(info, "mENUSDarkPreviewPath", preview);
            setField(info, "mShowInSetPage", 1);
            setField(info, "mVersionCode", 1);
            return info;
        } catch (Throwable t) {
            XposedCompat.log("FlipExtra/CustomWidget: createFolderWidgetInfo failed: " + t);
            return null;
        }
    }

    private static void setField(Object target, String name, Object val) {
        try {
            Field f = target.getClass().getField(name);
            f.setAccessible(true);
            f.set(target, val);
        } catch (Throwable ignored) {
            try {
                Field f = target.getClass().getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, val);
            } catch (Throwable ignored2) {
            }
        }
    }

    private static View createFolderHostView(ClassLoader cl, Context ctx) {
        try {
            Class<?> hostCls = cl.loadClass(CLS_MAML_HOST);
            Constructor<?> ctor = hostCls.getDeclaredConstructor(Context.class, String.class);
            ctor.setAccessible(true);
            ViewGroup host = (ViewGroup) ctor.newInstance(ctx, (String) null);

            FolderWidgetController controller = new FolderWidgetController(ctx, host);
            controller.refresh();
            synchronized (sActiveWidgets) {
                sActiveWidgets.add(new WeakReference<>(controller));
            }
            XposedCompat.log("FlipExtra/CustomWidget: created 5+4 native Folder Widget inside FlipMaMlHostView");
            return host;
        } catch (Throwable t) {
            XposedCompat.log("FlipExtra/CustomWidget: createFolderHostView failed: " + t);
            return null;
        }
    }

    /**
     * 2×3 外屏小部件文件夹控制器：
     * - 透明底板，完全复用宿主 FlipMaMlHostView 的原厂/WidgetGlassHook 柔光玻璃
     * - 5 个直达大图标 + 右下角 2×2 微缩 4 个（固定上限 5+4，不显示任何文字）
     * - 点击右下角微缩：直接在原小部件上弹出同款柔光玻璃 2×2 纯图标方框
     * - 支持长按拖动自动换位（仿内屏官方文件夹）
     */
    private static final class FolderWidgetController {
        private final Context mCtx;
        private final ViewGroup mHost;
        private final FrameLayout mRoot;
        private final LinearLayout mGridContainer;
        private FlipFolderStore.FolderItem mFolder;
        private boolean mDarkText = sLastDarkText;
        private int mLastW = 0;
        private int mLastH = 0;

        FolderWidgetController(Context ctx, ViewGroup host) {
            mCtx = ctx;
            mHost = host;

            mRoot = new FrameLayout(ctx);
            mRoot.setBackgroundColor(Color.TRANSPARENT);

            mGridContainer = new LinearLayout(ctx);
            mGridContainer.setOrientation(LinearLayout.VERTICAL);
            mGridContainer.setGravity(Gravity.CENTER);
            mGridContainer.setBackgroundColor(Color.TRANSPARENT);

            mRoot.addView(mGridContainer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            mHost.addView(mRoot, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            mRoot.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int w = r - l;
                int h = b - t;
                if (w > 0 && h > 0 && (w != mLastW || h != mLastH)) {
                    mLastW = w;
                    mLastH = h;
                    mRoot.post(this::rebuildGrid);
                }
            });
        }

        void refresh() {
            mFolder = FlipFolderStore.loadWidgetFolder(mCtx);
            dismiss2x2Overlay();
            rebuildGrid();
        }

        void applyThemeColor(boolean darkText) {
            if (mDarkText == darkText) {
                return;
            }
            mDarkText = darkText;
            rebuildGrid();
        }

        private void rebuildGrid() {
            if (mFolder == null) {
                mFolder = FlipFolderStore.loadWidgetFolder(mCtx);
            }
            mGridContainer.removeAllViews();

            int hostW = mLastW > 0 ? mLastW : dp(156);
            int hostH = mLastH > 0 ? mLastH : dp(236);
            int padH = Math.max(dp(10), Math.round(hostW * 0.085f));
            int padV = Math.max(dp(10), Math.round(hostH * 0.065f));
            int gap = Math.max(dp(6), Math.round(hostW * 0.055f));

            int maxIconW = (hostW - padH * 2 - gap) / 2;
            int maxIconH = (hostH - padV * 2 - gap * 2) / 3;
            int iconSize = Math.max(dp(36), Math.min(maxIconW, maxIconH));

            mGridContainer.setPadding(padH, padV, padH, padV);

            List<String> pkgs = mFolder.packages;
            int count = Math.min(pkgs.size(), FlipFolderStore.MAX_WIDGET_APPS);

            for (int r = 0; r < 3; r++) {
                LinearLayout row = new LinearLayout(mCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (r > 0) rlp.topMargin = gap;
                row.setLayoutParams(rlp);

                for (int c = 0; c < 2; c++) {
                    int idx = r * 2 + c;
                    View cell;
                    if (idx < 5) {
                        String pkg = idx < count ? pkgs.get(idx) : null;
                        cell = buildDirectIconCell(pkg, idx, iconSize);
                    } else if (count > 5) {
                        // 仅当有第 6~9 个应用时才显示右下角 2×2 小文件夹框
                        List<String> sub = pkgs.subList(5, count);
                        cell = buildMiniClusterCell(sub, iconSize);
                    } else {
                        cell = new View(mCtx);
                    }
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(iconSize, iconSize);
                    if (c > 0) clp.leftMargin = gap;
                    row.addView(cell, clp);
                }
                mGridContainer.addView(row);
            }
        }

        private View buildDirectIconCell(String pkg, int slotIndex, int sizePx) {
            FrameLayout cell = new FrameLayout(mCtx);
            if (pkg == null) {
                return cell;
            }
            ImageView iv = createRoundedIconView(pkg, sizePx);
            cell.addView(iv, new FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER));
            cell.setOnClickListener(v -> {
                FlipFolderStore.launchApp(mCtx, pkg);
                if (FlipFolderStore.recordSmartLaunch(mCtx, mFolder, true, pkg)) {
                    mRoot.post(this::rebuildGrid);
                }
            });
            // 长按自动换位：拖动可手动微调顺序
            attachSwapDragListener(cell, slotIndex, false);
            return cell;
        }

        private View buildMiniClusterCell(List<String> subPkgs, int sizePx) {
            LinearLayout box = new LinearLayout(mCtx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);

            int pad = Math.max(dp(4), Math.round(sizePx * 0.11f));
            int gap = Math.max(dp(2), Math.round(sizePx * 0.07f));
            int subSize = Math.max(dp(12), (sizePx - pad * 2 - gap) / 2);
            box.setPadding(pad, pad, pad, pad);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(sizePx * 0.24f);
            bg.setColor(mDarkText ? 0x1A000000 : 0x2AFFFFFF);
            box.setBackground(bg);

            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(mCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (r > 0) rlp.topMargin = gap;
                row.setLayoutParams(rlp);

                for (int c = 0; c < 2; c++) {
                    int idx = r * 2 + c;
                    View slot;
                    if (idx < subPkgs.size()) {
                        slot = createRoundedIconView(subPkgs.get(idx), subSize);
                    } else {
                        slot = new View(mCtx);
                    }
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(subSize, subSize);
                    if (c > 0) slp.leftMargin = gap;
                    row.addView(slot, slp);
                }
                box.addView(row);
            }

            box.setOnClickListener(v -> show2x2GlassOverlay());
            return box;
        }

        /**
         * 点击右下角 2×2 微缩后：直接在原小部件上弹出一个同款柔光玻璃 2×2 方框（无任何文字）
         */
        private void show2x2GlassOverlay() {
            dismiss2x2Overlay();
            if (mFolder == null) return;
            List<String> pkgs = mFolder.packages;
            int count = Math.min(pkgs.size(), FlipFolderStore.MAX_WIDGET_APPS);
            if (count <= 5) {
                return;
            }
            List<String> subPkgs = new ArrayList<>(pkgs.subList(5, count));

            FrameLayout scrim = new FrameLayout(mCtx);
            scrim.setId(OVERLAY_2X2_ID);
            scrim.setClickable(true);
            scrim.setBackgroundColor(Color.TRANSPARENT);
            scrim.setOnClickListener(v -> dismiss2x2Overlay());

            int hostW = mLastW > 0 ? mLastW : mRoot.getWidth();
            int hostH = mLastH > 0 ? mLastH : mRoot.getHeight();
            int boxSize = Math.max(dp(120), Math.min(hostW - dp(8), hostH - dp(24)));
            int pad = Math.max(dp(10), Math.round(boxSize * 0.10f));
            int gap = Math.max(dp(8), Math.round(boxSize * 0.08f));
            int iconSize = Math.max(dp(36), (boxSize - pad * 2 - gap) / 2);

            LinearLayout card = new LinearLayout(mCtx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setPadding(pad, pad, pad, pad);
            card.setClickable(true);

            // 与系统小部件柔光玻璃完全一致的原生 HyperOS 实时毛玻璃 2×2 方框
            if (!WidgetGlassHook.applyNativeGlassToCard(card, mDarkText, boxSize * 0.18f)) {
                int glassAlphaPct = XposedCompat.getInt(ExtraPrefsUI.KEY_FLIPHOME_WIDGET_GLASS_ALPHA, 15);
                int baseAlpha = Math.max(0xB8, Math.min(0xEC, 0xB8 + glassAlphaPct));
                int fillColor = mDarkText
                        ? Color.argb(baseAlpha, 246, 248, 252)
                        : Color.argb(baseAlpha, 34, 36, 42);
                int strokeColor = mDarkText ? 0x33000000 : 0x40FFFFFF;
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(boxSize * 0.18f);
                bg.setColor(fillColor);
                bg.setStroke(dp(1), strokeColor);
                card.setBackground(bg);
            }
            card.setElevation(dp(8));

            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(mCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (r > 0) rlp.topMargin = gap;
                row.setLayoutParams(rlp);

                for (int c = 0; c < 2; c++) {
                    int subIdx = r * 2 + c;
                    FrameLayout cell = new FrameLayout(mCtx);
                    if (subIdx < subPkgs.size()) {
                        String pkg = subPkgs.get(subIdx);
                        ImageView iv = createRoundedIconView(pkg, iconSize);
                        cell.addView(iv, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
                        cell.setOnClickListener(v -> {
                            dismiss2x2Overlay();
                            FlipFolderStore.launchApp(mCtx, pkg);
                            if (FlipFolderStore.recordSmartLaunch(mCtx, mFolder, true, pkg)) {
                                mRoot.post(this::rebuildGrid);
                            }
                        });
                        attachSwapDragListener(cell, 5 + subIdx, true);
                    }
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(iconSize, iconSize);
                    if (c > 0) clp.leftMargin = gap;
                    row.addView(cell, clp);
                }
                card.addView(row);
            }

            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(boxSize, boxSize, Gravity.CENTER);
            scrim.addView(card, cardLp);
            mRoot.addView(scrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            scrim.setAlpha(0f);
            card.setScaleX(0.72f);
            card.setScaleY(0.72f);
            scrim.animate().alpha(1f).setDuration(150).start();
            card.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(new OvershootInterpolator(1.05f)).start();
        }

        private void dismiss2x2Overlay() {
            View old = mRoot.findViewById(OVERLAY_2X2_ID);
            if (old == null) return;
            old.animate().alpha(0f).setDuration(120).setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> mRoot.removeView(old)).start();
        }

        /**
         * 仿内屏官方文件夹换位逻辑：长按某图标并向目标方向拖动即可自动换位（支持 2×3 直达区与 2×2 弹出区）
         */
        private void attachSwapDragListener(View cell, int pkgIndex, boolean is2x2Popup) {
            final float[] downXY = new float[2];
            final boolean[] dragging = new boolean[1];

            cell.setOnLongClickListener(v -> {
                dragging[0] = true;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(100).start();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;
            });

            cell.setOnTouchListener((v, ev) -> {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    downXY[0] = ev.getRawX();
                    downXY[1] = ev.getRawY();
                    dragging[0] = false;
                    return false;
                }
                if (!dragging[0]) {
                    return false;
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    v.setTranslationX(ev.getRawX() - downXY[0]);
                    v.setTranslationY(ev.getRawY() - downXY[1]);
                    return true;
                }
                if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    dragging[0] = false;
                    float dx = ev.getRawX() - downXY[0];
                    float dy = ev.getRawY() - downXY[1];
                    v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(120).start();

                    int threshold = dp(24);
                    if (Math.abs(dx) > threshold || Math.abs(dy) > threshold) {
                        int dCol = Math.abs(dx) >= Math.abs(dy) ? (dx > 0 ? 1 : -1) : 0;
                        int dRow = Math.abs(dy) > Math.abs(dx) ? (dy > 0 ? 1 : -1) : 0;
                        int targetIndex = computeTargetIndex(pkgIndex, dCol, dRow, is2x2Popup);
                        if (mFolder != null && targetIndex >= 0
                                && targetIndex < mFolder.packages.size()
                                && targetIndex != pkgIndex) {
                            String moved = mFolder.packages.remove(pkgIndex);
                            mFolder.packages.add(targetIndex, moved);
                            FlipFolderStore.saveWidgetFolder(mCtx, mFolder);
                            rebuildGrid();
                            if (is2x2Popup) {
                                show2x2GlassOverlay();
                            }
                        }
                    }
                    return true;
                }
                return false;
            });
        }

        private int computeTargetIndex(int curIdx, int dCol, int dRow, boolean is2x2Popup) {
            if (is2x2Popup) {
                int local = curIdx - 5;
                int r = Math.max(0, Math.min(1, (local / 2) + dRow));
                int c = Math.max(0, Math.min(1, (local % 2) + dCol));
                return 5 + r * 2 + c;
            } else {
                int r = Math.max(0, Math.min(2, (curIdx / 2) + dRow));
                int c = Math.max(0, Math.min(1, (curIdx % 2) + dCol));
                int candidate = r * 2 + c;
                if (candidate >= 5) candidate = 4;
                return candidate;
            }
        }

        private ImageView createRoundedIconView(String pkg, int sizePx) {
            ImageView iv = new ImageView(mCtx);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Drawable icon = FlipFolderStore.loadAppIcon(mCtx, pkg);
            if (icon != null) {
                iv.setImageDrawable(icon);
            }
            final float radius = sizePx * 0.24f;
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            iv.setClipToOutline(true);
            return iv;
        }

        private int dp(float dp) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, dp, mCtx.getResources().getDisplayMetrics()));
        }
    }
}
