package com.collasong.flipextra;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 外屏桌面文件夹 Hook（com.miui.fliphome，严格适配外屏横向 3 图标网格）：
 * - 颜色/UI 同步：文件夹图标、大文件夹玻璃底板与标题严格跟随 FlipLauncherAdapter.mIsWhiteMode
 * - 全部尺寸支持：1×1, 2×1, 3×1, 1×2, 2×2, 3×2, 2×3, 3×3（GridLayoutManager SpanSizeLookup 动态跨列 + 行高）
 * - 长按修好 + 仿内屏拉动条杆：拦截单应用菜单，弹出四周高亮框与右下角可拖动缩放条杆，拖动实时切换任意尺寸
 * - 自动换位置：接管 FlipLauncherAdapter.onItemMove，拖拽自动挤开周围图标并持久化 anchorIndex
 * - 规避摄像头区域：展开弹层与缩放框均严格限定在 RecyclerView 安全区域内
 */
public final class FlipDesktopFolderHook {

    private static final String TAG = "FlipExtra/DesktopFolder";

    private static final String CLS_ADAPTER = "com.miui.fliphome.adapter.FlipLauncherAdapter";
    private static final String CLS_VIEW_HOLDER = "com.miui.fliphome.adapter.FlipLauncherAdapter$FlipLauncherViewHolder";
    private static final String CLS_APP_ITEM = "com.miui.fliphome.view.LauncherAppItem";
    private static final String CLS_SHORTCUT_INFO = "com.miui.fliphome.shortcut.ShortcutInfo";
    private static final String CLS_COMPONENT_KEY = "com.miui.fliphome.shortcut.ComponentKey";

    private static final int LARGE_FOLDER_VIEW_ID = 0x5F4C4656;
    private static final int LARGE_FOLDER_BOX_ID = 0x5F4C4642;
    private static final int RESIZE_OVERLAY_ID = 0x5F52535A;
    private static final int SIDE_MENU_OVERLAY_ID = 0x5F534D4E;

    private static WeakReference<Object> sAdapterRef;
    private static WeakReference<View> sActiveResizeBackdropRef;
    private static List<Object> sLastRawShortcutList;
    private static final Map<String, List<Object>> sSideFillerApps = new HashMap<>();
    private static volatile boolean sIsWhiteMode = true;
    private static volatile boolean sReceiverRegistered = false;
    private static volatile boolean sSpanHooked = false;
    private static volatile boolean sDragFoldersDirty = false;

    private FlipDesktopFolderHook() {
    }

    public static void install(ClassLoader cl) {
        if (!XposedCompat.getBool(ExtraPrefsUI.KEY_FLIPHOME_DESKTOP_FOLDERS, true)) {
            XposedCompat.log("FlipExtra/DesktopFolder: disabled by pref");
            return;
        }
        hookAdapter(cl);
        hookLauncherAppItem(cl);
        hookViewHolder(cl);
        hookEagerReceiver(cl);
        XposedCompat.log("FlipExtra/DesktopFolder: armed 3-column outer desktop folder hooks (v1.5.2 base + hide-desktop reload)");
    }

    /** 进程启动即刻注册广播接收器，避免未点亮外屏前在 FlipMod 添加/修改文件夹时漏收广播 */
    private static void hookEagerReceiver(ClassLoader cl) {
        try {
            Class<?> atCls = Class.forName("android.app.ActivityThread");
            Object app = atCls.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                ensureReceiver((Context) app);
            }
        } catch (Throwable ignored) {
        }
        try {
            XposedCompat.hookAllMethods(android.app.Application.class, "onCreate", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.thisObject instanceof Context) {
                        ensureReceiver((Context) param.thisObject);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        try {
            XposedCompat.hookMethod(android.app.Activity.class, "dispatchTouchEvent",
                    new Class<?>[]{MotionEvent.class}, new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (FlipFolderPopup.isInterceptingTouch()
                                    && param.args != null && param.args.length > 0
                                    && param.args[0] instanceof MotionEvent) {
                                if (FlipFolderPopup.dispatchActivityTouch((MotionEvent) param.args[0])) {
                                    param.setResult(Boolean.TRUE);
                                }
                            }
                        }
                    });
            XposedCompat.log(TAG + ": hooked Activity.dispatchTouchEvent for folder popup touch isolation");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hook Activity.dispatchTouchEvent failed: " + t);
        }
    }

    private static void ensureReceiver(Context ctx) {
        if (sReceiverRegistered || ctx == null) {
            return;
        }
        synchronized (FlipDesktopFolderHook.class) {
            if (sReceiverRegistered) return;
            try {
                Context appCtx = ctx.getApplicationContext();
                if (appCtx == null) appCtx = ctx;
                IntentFilter filter = new IntentFilter(FlipFolderStore.ACTION_FOLDERS_CHANGED);
                filter.addAction(FlipFolderStore.ACTION_REQUEST_OUTER_PKGS);
                filter.addAction(Intent.ACTION_USER_UNLOCKED);
                BroadcastReceiver rx = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        if (intent == null) return;
                        String act = intent.getAction();
                        if (Intent.ACTION_USER_UNLOCKED.equals(act)) {
                            if (FlipFolderStore.consumeNeedsUnlockReload(context)) {
                                new Handler(Looper.getMainLooper()).post(FlipDesktopFolderHook::reloadDesktopApps);
                            }
                            return;
                        }
                        if (FlipFolderStore.ACTION_REQUEST_OUTER_PKGS.equals(act)) {
                            reportCurrentStandaloneApps(context);
                            return;
                        }
                        FlipFolderStore.updateCacheFromBroadcast(context, intent);
                        new Handler(Looper.getMainLooper()).post(FlipDesktopFolderHook::reloadDesktopApps);
                    }
                };
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED);
                } else {
                    appCtx.registerReceiver(rx, filter);
                }
                sReceiverRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "registerReceiver failed", t);
            }
        }
    }

    private static void hookAdapter(ClassLoader cl) {
        try {
            Class<?> adapterCls = cl.loadClass(CLS_ADAPTER);

            // 1. onShowAppList：折叠已归入文件夹的应用，在目标锚点插入虚拟文件夹项，并安装 SpanSizeLookup
            XposedCompat.hookAllMethods(adapterCls, "onShowAppList", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    sAdapterRef = new WeakReference<>(param.thisObject);
                    Context ctx = getAdapterContext(param.thisObject);
                    ensureReceiver(ctx);
                    installSpanSizeLookupIfNeeded(param.thisObject, cl);
                    sIsWhiteMode = XposedCompat.getBoolField(param.thisObject, "mIsWhiteMode", true);
                    if (param.args.length == 0 || !(param.args[0] instanceof List)) {
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) param.args[0];
                    sLastRawShortcutList = new ArrayList<>(raw);
                    if (ctx == null) return;
                    FlipFolderStore.syncDesktopFoldersFromRemoteIfNewer(ctx);
                    List<FlipFolderStore.FolderItem> folders = FlipFolderStore.loadDesktopFolders(ctx);
                    if (folders.isEmpty()) return;
                    param.args[0] = foldShortcuts(cl, ctx, raw, folders);
                }
            });

            // 1b. onActivityResume：每次回到外屏检查 Direct Boot 解锁重载 & RemotePrefs 时间戳更新
            XposedCompat.hookAllMethods(adapterCls, "onActivityResume", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    Context ctx = getAdapterContext(param.thisObject);
                    if (ctx != null && (FlipFolderStore.consumeNeedsUnlockReload(ctx)
                            || FlipFolderStore.syncDesktopFoldersFromRemoteIfNewer(ctx))) {
                        new Handler(Looper.getMainLooper()).post(FlipDesktopFolderHook::reloadDesktopApps);
                    }
                }
            });

            // 2. onAppTitleColorChange：同步明暗模式并重绘文件夹图标与大文件夹玻璃底板
            XposedCompat.hookAllMethods(adapterCls, "onAppTitleColorChange", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args.length > 0 && param.args[0] instanceof Boolean) {
                        sIsWhiteMode = (Boolean) param.args[0];
                    }
                }
            });

            // 3. onItemMove：统一安全处理所有拖拽换位（① 立刻关闭缩放框防止滞留；② 映射真实应用索引防止拖末尾崩溃；③ 持久化文件夹位置）
            XposedCompat.hookAllMethods(adapterCls, "onItemMove", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    dismissResizeOverlay();
                    if (param.args.length < 2) return;
                    try {
                        Object adapter = param.thisObject;
                        @SuppressWarnings("unchecked")
                        List<Object> items = (List<Object>) XposedCompat.getField(adapter, "mAppItems");
                        if (items == null) return;
                        Object fromObj = XposedCompat.callMethod(param.args[0], "getAbsoluteAdapterPosition");
                        Object toObj = XposedCompat.callMethod(param.args[1], "getAbsoluteAdapterPosition");
                        if (!(fromObj instanceof Integer) || !(toObj instanceof Integer)) return;
                        int from = (Integer) fromObj;
                        int to = (Integer) toObj;
                        int headerOffset = XposedCompat.getIntField(adapter, "headerOffset", 1);
                        if (from < headerOffset || to < headerOffset
                                || from >= items.size() - 1 || to >= items.size() - 1
                                || from == to) {
                            return;
                        }
                        Object srcInfo = items.get(from);
                        String srcPkg = (String) XposedCompat.callMethod(srcInfo, "getPackageName");
                        boolean srcIsFolder = FlipFolderStore.isVirtualFolderPkg(srcPkg);

                        items.remove(from);
                        items.add(to, srcInfo);
                        XposedCompat.callMethod(adapter, "notifyItemMoved", from, to);

                        if (!srcIsFolder) {
                            syncMoveToRawAndPresenter(adapter, items, headerOffset, to, srcInfo, srcPkg);
                        }

                        // 拖拽中绝不触发 notifyDataSetChanged()，避免 220ms 后强刷打断 ItemTouchHelper 导致拖动失焦！
                        // 等松手（onItemClear / clearView）后再一次性保存 anchorIndex 并重算补位
                        sDragFoldersDirty = true;
                        param.setResult(null);
                    } catch (Throwable t) {
                        Log.w(TAG, "onItemMove folder hook failed", t);
                    }
                }
            });

            // 4. onItemSelect / onItemClear：开始拖拽收起缩放框；松手后一次性保存文件夹位置并重算跨列补位（彻底解决拖动失焦）
            XposedCompat.hookAllMethods(adapterCls, "onItemSelect", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    dismissResizeOverlay();
                }
            });

            XposedCompat.hookAllMethods(adapterCls, "onItemClear", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    finishDragAndRefresh(param.thisObject);
                }
            });

            // 兜底：FlipLauncherItemTouchCallback.clearView 在 isComputingLayout 时会跳过 onItemClear，此处补兜底
            try {
                Class<?> cbCls = cl.loadClass("com.miui.fliphome.adapter.FlipLauncherItemTouchCallback");
                XposedCompat.hookAllMethods(cbCls, "clearView", new XposedCompat.SimpleCallback() {
                    @Override
                    public void after(XposedCompat.HookParam param) {
                        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
                        if (adapter != null && sDragFoldersDirty) {
                            new Handler(Looper.getMainLooper()).post(() -> finishDragAndRefresh(adapter));
                        }
                    }
                });
            } catch (Throwable ignored) {
            }

            // 5. onDeleteAppItem：同步从 sLastRawShortcutList 移除并触发布局重算，删除图标后自动补齐空位
            XposedCompat.hookAllMethods(adapterCls, "onDeleteAppItem", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args.length >= 2 && param.args[1] != null && sLastRawShortcutList != null) {
                        String delPkg = (String) XposedCompat.callMethod(param.args[1], "getPackageName");
                        if (!TextUtils.isEmpty(delPkg)) {
                            for (int i = sLastRawShortcutList.size() - 1; i >= 0; i--) {
                                String p = (String) XposedCompat.callMethod(sLastRawShortcutList.get(i), "getPackageName");
                                if (delPkg.equals(p)) {
                                    sLastRawShortcutList.remove(i);
                                    break;
                                }
                            }
                        }
                    }
                    Object rvObj = XposedCompat.getField(param.thisObject, "mRecycleview");
                    if (rvObj instanceof View) {
                        ((View) rvObj).postDelayed(FlipDesktopFolderHook::invalidateSpanCacheAndRefresh, 180);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "hookAdapter failed", t);
        }
    }

    private static void finishDragAndRefresh(Object adapter) {
        if (!sDragFoldersDirty || adapter == null) return;
        sDragFoldersDirty = false;
        try {
            @SuppressWarnings("unchecked")
            List<Object> items = (List<Object>) XposedCompat.getField(adapter, "mAppItems");
            Context ctx = getAdapterContext(adapter);
            if (items == null || ctx == null) return;
            int headerOffset = XposedCompat.getIntField(adapter, "headerOffset", 1);
            List<FlipFolderStore.FolderItem> folders = FlipFolderStore.loadDesktopFolders(ctx);
            boolean dirty = false;
            for (int i = headerOffset; i < items.size() - 1; i++) {
                String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
                if (FlipFolderStore.isVirtualFolderPkg(p)) {
                    String fid = FlipFolderStore.folderIdFromPkg(p);
                    for (FlipFolderStore.FolderItem f : folders) {
                        if (f.id.equals(fid) && f.anchorIndex != (i - headerOffset)) {
                            f.anchorIndex = i - headerOffset;
                            dirty = true;
                        }
                    }
                }
            }
            if (dirty) {
                FlipFolderStore.saveDesktopFolders(ctx, folders);
                Object rvObj = XposedCompat.getField(adapter, "mRecycleview");
                if (rvObj instanceof View) {
                    ((View) rvObj).post(FlipDesktopFolderHook::invalidateSpanCacheAndRefresh);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "finishDragAndRefresh failed", t);
        }
    }

    private static void syncMoveToRawAndPresenter(
            Object adapter, List<Object> items, int headerOffset, int to, Object srcInfo, String srcPkg) {
        if (TextUtils.isEmpty(srcPkg) || sLastRawShortcutList == null || sLastRawShortcutList.isEmpty()) {
            return;
        }
        int rawFrom = indexOfPkgInList(sLastRawShortcutList, srcPkg);
        if (rawFrom < 0) return;
        Object removed = sLastRawShortcutList.remove(rawFrom);

        String prevVisibleRealPkg = null;
        for (int i = to - 1; i >= headerOffset; i--) {
            String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
            if (!TextUtils.isEmpty(p) && !FlipFolderStore.isVirtualFolderPkg(p)) {
                prevVisibleRealPkg = p;
                break;
            }
        }
        int rawTo;
        if (prevVisibleRealPkg != null) {
            int prevIdx = indexOfPkgInList(sLastRawShortcutList, prevVisibleRealPkg);
            rawTo = prevIdx >= 0 ? (prevIdx + 1) : sLastRawShortcutList.size();
        } else {
            String nextVisibleRealPkg = null;
            for (int i = to + 1; i < items.size() - 1; i++) {
                String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
                if (!TextUtils.isEmpty(p) && !FlipFolderStore.isVirtualFolderPkg(p)) {
                    nextVisibleRealPkg = p;
                    break;
                }
            }
            if (nextVisibleRealPkg != null) {
                int nextIdx = indexOfPkgInList(sLastRawShortcutList, nextVisibleRealPkg);
                rawTo = nextIdx >= 0 ? nextIdx : 0;
            } else {
                rawTo = 0;
            }
        }
        rawTo = Math.max(0, Math.min(sLastRawShortcutList.size(), rawTo));
        sLastRawShortcutList.add(rawTo, removed);

        if (rawFrom != rawTo) {
            Object presenter = XposedCompat.getField(adapter, "mAppPresenter");
            if (presenter != null) {
                XposedCompat.callMethod(presenter, "updateAppIndex", rawFrom, rawTo, srcInfo);
            }
        }
    }

    private static int indexOfPkgInList(List<Object> list, String pkg) {
        if (list == null || TextUtils.isEmpty(pkg)) return -1;
        for (int i = 0; i < list.size(); i++) {
            String p = (String) XposedCompat.callMethod(list.get(i), "getPackageName");
            if (pkg.equals(p)) return i;
        }
        return -1;
    }

    private static void dismissResizeOverlay() {
        View v = sActiveResizeBackdropRef != null ? sActiveResizeBackdropRef.get() : null;
        if (v != null) {
            sActiveResizeBackdropRef = null;
            v.post(() -> {
                if (v.getParent() instanceof ViewGroup) {
                    ((ViewGroup) v.getParent()).removeView(v);
                }
            });
        }
    }

    /** 为 3 列 GridLayoutManager 安装动态 SpanSizeLookup，使大文件夹自动跨 2 列或 3 列 */
    private static void installSpanSizeLookupIfNeeded(Object adapter, ClassLoader cl) {
        if (sSpanHooked) return;
        try {
            Object rv = XposedCompat.getField(adapter, "mRecycleview");
            if (rv == null) return;
            Object lm = XposedCompat.callMethod(rv, "getLayoutManager");
            if (lm == null) return;
            Object origLookup = XposedCompat.callMethod(lm, "getSpanSizeLookup");
            if (origLookup == null) return;

            XposedCompat.hookAllMethods(origLookup.getClass(), "getSpanSize", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args.length == 0 || !(param.args[0] instanceof Integer)) return;
                    int pos = (Integer) param.args[0];
                    Object curAdapter = sAdapterRef != null ? sAdapterRef.get() : null;
                    if (curAdapter == null) return;
                    try {
                        @SuppressWarnings("unchecked")
                        List<Object> items = (List<Object>) XposedCompat.getField(curAdapter, "mAppItems");
                        if (items == null || pos <= 0 || pos >= items.size() - 1) return;
                        Object info = items.get(pos);
                        String pkg = (String) XposedCompat.callMethod(info, "getPackageName");
                        if (!FlipFolderStore.isVirtualFolderPkg(pkg)) return;
                        Context ctx = getAdapterContext(curAdapter);
                        FlipFolderStore.FolderItem folder = findFolderByPkg(ctx, pkg);
                        if (folder != null) {
                            // 若开启自动修补空位且该文件夹带有侧边补位应用（如 2×2 / 1×3 / 1×2 / 2×3），占满 3 列渲染组合行，彻底消除空洞
                            List<Object> sideApps = sSideFillerApps.get(folder.id);
                            if (sideApps != null && !sideApps.isEmpty()) {
                                param.setResult(3);
                            } else {
                                param.setResult(FlipFolderStore.clampSpan(folder.colSpan));
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            sSpanHooked = true;
            XposedCompat.log("FlipExtra/DesktopFolder: hooked GridLayoutManager SpanSizeLookup for multi-column desktop folders");
        } catch (Throwable t) {
            Log.w(TAG, "installSpanSizeLookup failed", t);
        }
    }

    private static void hookLauncherAppItem(ClassLoader cl) {
        try {
            Class<?> itemCls = cl.loadClass(CLS_APP_ITEM);
            XposedCompat.hookAllMethods(itemCls, "bindItem", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (param.args.length == 0 || param.args[0] == null) return;
                    ViewGroup appItemView = (ViewGroup) param.thisObject;
                    Context ctx = appItemView.getContext();
                    String pkg = (String) XposedCompat.callMethod(param.args[0], "getPackageName");
                    if (!FlipFolderStore.isVirtualFolderPkg(pkg)) {
                        cleanupLargeFolderView(appItemView);
                        return;
                    }
                    FlipFolderStore.FolderItem folder = findFolderByPkg(ctx, pkg);
                    if (folder == null) {
                        cleanupLargeFolderView(appItemView);
                        return;
                    }

                    XposedCompat.callMethod(appItemView, "onAppTitleColorChange", sIsWhiteMode);

                    Object iconObj = XposedCompat.callMethod(appItemView, "getAppIcon");
                    ImageView iconView = iconObj instanceof ImageView ? (ImageView) iconObj : null;

                    if (!folder.isLarge()) {
                        cleanupLargeFolderView(appItemView);
                        if (iconView != null) {
                            iconView.setVisibility(View.VISIBLE);
                            int iconPx = iconView.getWidth() > 0 ? iconView.getWidth() : dp(ctx, 56);
                            iconView.setImageDrawable(
                                    FlipFolderStore.renderDesktopFolderIcon(ctx, folder, iconPx, sIsWhiteMode));
                        }
                    } else {
                        renderLargeFolderInsideItem(appItemView, iconView, folder);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "hookLauncherAppItem failed", t);
        }
    }

    private static void cleanupLargeFolderView(ViewGroup appItemView) {
        View large = appItemView.findViewById(LARGE_FOLDER_VIEW_ID);
        if (large != null) {
            appItemView.removeView(large);
        }
        Object iconObj = XposedCompat.callMethod(appItemView, "getAppIcon");
        if (iconObj instanceof ImageView && ((ImageView) iconObj).getVisibility() != View.VISIBLE) {
            ((ImageView) iconObj).setVisibility(View.VISIBLE);
        }
        Object titleObj = XposedCompat.getField(appItemView, "mAppTitle");
        if (titleObj instanceof View) {
            View titleV = (View) titleObj;
            titleV.setVisibility(View.VISIBLE);
            if (iconObj instanceof View && titleV.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                RelativeLayout.LayoutParams tlp = (RelativeLayout.LayoutParams) titleV.getLayoutParams();
                tlp.addRule(RelativeLayout.BELOW, ((View) iconObj).getId());
                titleV.setLayoutParams(tlp);
            }
        }
        ViewGroup.LayoutParams lp = appItemView.getLayoutParams();
        if (lp != null && lp.height > 0) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            appItemView.setLayoutParams(lp);
        }
    }

    private static void renderLargeFolderInsideItem(
            ViewGroup appItemView, ImageView origIconView, FlipFolderStore.FolderItem folder) {
        Context ctx = appItemView.getContext();
        if (origIconView != null) {
            origIconView.setVisibility(View.GONE);
        }
        View old = appItemView.findViewById(LARGE_FOLDER_VIEW_ID);
        if (old != null) {
            appItemView.removeView(old);
        }

        int cellH = dp(ctx, 84);
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter != null) {
            int h = XposedCompat.getIntField(adapter, "mLauncherAppHeight", 0);
            int sp = XposedCompat.getIntField(adapter, "mLauncherRowSpace", 0);
            if (h > 0) cellH = h + sp;
        }
        int targetCardH = Math.max(dp(ctx, 76), cellH * folder.rowSpan - dp(ctx, 26));
        ViewGroup.LayoutParams itemLp = appItemView.getLayoutParams();
        if (itemLp != null) {
            itemLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            itemLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            appItemView.setLayoutParams(itemLp);
        }

        LinearLayout box = new LinearLayout(ctx);
        box.setId(LARGE_FOLDER_VIEW_ID);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = dp(ctx, 10);
        box.setPadding(pad, pad, pad, pad);

        // 滚动列表内的大文件夹不启用 SurfaceFlinger 硬件模糊（彻底零闪屏），
        // 色调严格对齐展开弹层与右侧柔光玻璃小部件的温润烟熏磨砂质感
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                sIsWhiteMode
                        ? new int[]{0x7A383A42, 0x6A2E3038}
                        : new int[]{0xA4F4F6FA, 0x8EE8ECF4});
        bg.setCornerRadius(dp(ctx, 24));
        bg.setStroke(dp(ctx, 1), sIsWhiteMode ? 0x52FFFFFF : 0x30000000);
        box.setBackground(bg);

        int directCount = folder.directSlotCount();
        int totalSlots = folder.colSpan * folder.rowSpan;
        boolean needMini = folder.packages.size() > totalSlots;
        int gap = dp(ctx, 8);
        int iconSize = Math.max(dp(ctx, 36), Math.min(dp(ctx, 52),
                (targetCardH - pad * 2 - gap * (folder.rowSpan - 1)) / folder.rowSpan));

        View rv = getAdapterRecyclerView();

        for (int r = 0; r < folder.rowSpan; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = gap;
            row.setLayoutParams(rlp);

            for (int c = 0; c < folder.colSpan; c++) {
                int idx = r * folder.colSpan + c;
                FrameLayout cell = new FrameLayout(ctx);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, iconSize, 1f);
                if (c > 0) clp.leftMargin = gap;

                if (needMini && idx == totalSlots - 1) {
                    // 仅当存在超出格子的应用时，才显示右下角 2×2 小文件夹框
                    List<String> sub = folder.packages.subList(
                            directCount, Math.min(directCount + 4, folder.packages.size()));
                    View mini = buildLargeFolderMiniCell(ctx, sub, iconSize);
                    mini.setOnClickListener(v -> FlipFolderPopup.show(
                            appItemView, rv, folder, sIsWhiteMode, FlipDesktopFolderHook::refreshAdapter));
                    mini.setOnLongClickListener(v -> {
                        showResizeOverlay(box, rv, folder);
                        return true;
                    });
                    cell.addView(mini, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
                } else if (idx < folder.packages.size()) {
                    final String p = folder.packages.get(idx);
                    ImageView iv = createRoundedIcon(ctx, p, iconSize);
                    cell.addView(iv, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
                    cell.setOnClickListener(v -> {
                        FlipFolderStore.launchApp(ctx, p);
                        if (FlipFolderStore.recordSmartLaunch(ctx, folder, false, p)) {
                            refreshAdapter();
                        }
                    });
                    cell.setOnLongClickListener(v -> {
                        showResizeOverlay(box, rv, folder);
                        return true;
                    });
                }
                row.addView(cell, clp);
            }
            box.addView(row);
        }

        // 若开启「自动修补文件夹空位」且该文件夹为 1×2 / 1×3 / 2×2 / 2×3，把右侧空位直接用真实桌面应用填满
        List<Object> sideApps = sSideFillerApps.get(folder.id);
        Object titleObj = XposedCompat.getField(appItemView, "mAppTitle");
        if (sideApps != null && !sideApps.isEmpty() && folder.colSpan < 3) {
            if (titleObj instanceof View) {
                ((View) titleObj).setVisibility(View.GONE);
            }
            LinearLayout composite = new LinearLayout(ctx);
            composite.setId(LARGE_FOLDER_VIEW_ID);
            composite.setOrientation(LinearLayout.HORIZONTAL);
            composite.setGravity(Gravity.TOP);
            composite.setWeightSum(3f);

            // 左侧：文件夹本体 + 文件夹标题
            LinearLayout leftCol = new LinearLayout(ctx);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setId(LARGE_FOLDER_BOX_ID);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, targetCardH);
            blp.leftMargin = dp(ctx, 4);
            blp.rightMargin = dp(ctx, 4);
            leftCol.addView(box, blp);

            TextView fTitle = new TextView(ctx);
            fTitle.setText(TextUtils.isEmpty(folder.name) ? "文件夹" : folder.name);
            fTitle.setTextColor(sIsWhiteMode ? 0xFFFFFFFF : 0xFF1A1C20);
            if (sIsWhiteMode) fTitle.setShadowLayer(3f, 0f, 1f, 0x70000000);
            fTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            fTitle.setSingleLine(true);
            fTitle.setEllipsize(TextUtils.TruncateAt.END);
            fTitle.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams ftlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ftlp.topMargin = dp(ctx, 4);
            leftCol.addView(fTitle, ftlp);
            composite.addView(leftCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, folder.colSpan));

            // 右侧：自动补齐 (3 - colSpan) 列 × rowSpan 行的周边桌面应用
            int sideCols = 3 - folder.colSpan;
            LinearLayout rightCol = new LinearLayout(ctx);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.TOP);
            int sideIconPx = dp(ctx, 52);

            for (int r = 0; r < folder.rowSpan; r++) {
                LinearLayout sRow = new LinearLayout(ctx);
                sRow.setOrientation(LinearLayout.HORIZONTAL);
                sRow.setWeightSum(sideCols);
                LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, cellH);
                sRow.setLayoutParams(srlp);

                for (int c = 0; c < sideCols; c++) {
                    int sIdx = r * sideCols + c;
                    LinearLayout sCell = new LinearLayout(ctx);
                    sCell.setOrientation(LinearLayout.VERTICAL);
                    sCell.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
                    sCell.setPadding(dp(ctx, 2), dp(ctx, 4), dp(ctx, 2), 0);

                    if (sIdx < sideApps.size()) {
                        Object sc = sideApps.get(sIdx);
                        String sPkg = (String) XposedCompat.callMethod(sc, "getPackageName");
                        Object sTitleObj = XposedCompat.callMethod(sc, "getTitle");
                        String sLabel = sTitleObj != null ? sTitleObj.toString()
                                : FlipFolderStore.loadAppLabel(ctx, sPkg);
                        Object sIconObj = XposedCompat.callMethod(sc, "getIconDrawable");
                        Drawable sIcon = sIconObj instanceof Drawable ? (Drawable) sIconObj
                                : FlipFolderStore.loadAppIcon(ctx, sPkg);

                        ImageView iv = new ImageView(ctx);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        if (sIcon != null) iv.setImageDrawable(sIcon);
                        final float rad = sideIconPx * 0.24f;
                        iv.setOutlineProvider(new ViewOutlineProvider() {
                            @Override
                            public void getOutline(View view, Outline outline) {
                                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
                            }
                        });
                        iv.setClipToOutline(true);
                        sCell.addView(iv, new LinearLayout.LayoutParams(sideIconPx, sideIconPx));

                        TextView tv = new TextView(ctx);
                        tv.setText(sLabel);
                        tv.setTextColor(sIsWhiteMode ? 0xFFFFFFFF : 0xFF1A1C20);
                        if (sIsWhiteMode) tv.setShadowLayer(3f, 0f, 1f, 0x70000000);
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                        tv.setSingleLine(true);
                        tv.setEllipsize(TextUtils.TruncateAt.END);
                        tv.setGravity(Gravity.CENTER);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        tlp.topMargin = dp(ctx, 4);
                        sCell.addView(tv, tlp);

                        if (!TextUtils.isEmpty(sPkg)) {
                            if (FlipFolderStore.isVirtualFolderPkg(sPkg)) {
                                FlipFolderStore.FolderItem sideFolder = findFolderByPkg(ctx, sPkg);
                                if (sideFolder != null) {
                                    sCell.setOnClickListener(v -> FlipFolderPopup.show(
                                            sCell, rv, sideFolder, sIsWhiteMode, FlipDesktopFolderHook::refreshAdapter));
                                    sCell.setOnLongClickListener(v -> {
                                        showResizeOverlay(sCell, rv, sideFolder);
                                        return true;
                                    });
                                }
                            } else {
                                sCell.setOnClickListener(v -> FlipFolderStore.launchApp(ctx, sPkg));
                                sCell.setOnLongClickListener(v -> {
                                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                    showSideAppActionMenu(v, sc, sPkg, sLabel, folder);
                                    return true;
                                });
                            }
                        }
                    }
                    sRow.addView(sCell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                }
                rightCol.addView(sRow);
            }
            composite.addView(rightCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, sideCols));

            RelativeLayout.LayoutParams compLp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            compLp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            appItemView.addView(composite, 0, compLp);
        } else {
            // 无侧边补位（如 3×1 / 3×2 / 3×3 / 2×1 或关闭自动补位）：标准大文件夹布局
            if (titleObj instanceof View) {
                ((View) titleObj).setVisibility(View.VISIBLE);
            }
            RelativeLayout.LayoutParams boxLp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, targetCardH);
            boxLp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            boxLp.addRule(RelativeLayout.CENTER_HORIZONTAL);
            boxLp.leftMargin = dp(ctx, 4);
            boxLp.rightMargin = dp(ctx, 4);
            appItemView.addView(box, 0, boxLp);

            if (titleObj instanceof View) {
                View titleV = (View) titleObj;
                if (titleV.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                    RelativeLayout.LayoutParams tlp = (RelativeLayout.LayoutParams) titleV.getLayoutParams();
                    tlp.addRule(RelativeLayout.BELOW, LARGE_FOLDER_VIEW_ID);
                    titleV.setLayoutParams(tlp);
                }
            }
        }
    }

    private static View buildLargeFolderMiniCell(Context ctx, List<String> subPkgs, int sizePx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = Math.max(dp(ctx, 3), sizePx / 10);
        int gap = Math.max(dp(ctx, 2), sizePx / 14);
        int subSize = Math.max(dp(ctx, 10), (sizePx - pad * 2 - gap) / 2);
        box.setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(sizePx * 0.24f);
        bg.setColor(sIsWhiteMode ? 0x26FFFFFF : 0x1A000000);
        box.setBackground(bg);

        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            if (r > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = gap;
                row.setLayoutParams(rlp);
            }
            for (int c = 0; c < 2; c++) {
                int idx = r * 2 + c;
                View slot = idx < subPkgs.size()
                        ? createRoundedIcon(ctx, subPkgs.get(idx), subSize)
                        : new View(ctx);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(subSize, subSize);
                if (c > 0) slp.leftMargin = gap;
                row.addView(slot, slp);
            }
            box.addView(row);
        }
        return box;
    }

    private static void hookViewHolder(ClassLoader cl) {
        try {
            Class<?> vhCls = cl.loadClass(CLS_VIEW_HOLDER);

            XposedCompat.hookAllMethods(vhCls, "onClick", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    Object info = XposedCompat.getField(param.thisObject, "mShortcutInfo");
                    if (info == null) return;
                    String pkg = (String) XposedCompat.callMethod(info, "getPackageName");
                    if (!FlipFolderStore.isVirtualFolderPkg(pkg)) return;

                    View v = param.args.length > 0 && param.args[0] instanceof View ? (View) param.args[0] : null;
                    if (v == null) return;
                    FlipFolderStore.FolderItem folder = findFolderByPkg(v.getContext(), pkg);
                    if (folder != null) {
                        FlipFolderPopup.show(v, getAdapterRecyclerView(), folder,
                                sIsWhiteMode, FlipDesktopFolderHook::refreshAdapter);
                    }
                    param.setResult(null);
                }
            });

            XposedCompat.hookAllMethods(vhCls, "onLongClick", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    Object info = XposedCompat.getField(param.thisObject, "mShortcutInfo");
                    if (info == null) return;
                    String pkg = (String) XposedCompat.callMethod(info, "getPackageName");
                    if (!FlipFolderStore.isVirtualFolderPkg(pkg)) return;

                    View v = param.args.length > 0 && param.args[0] instanceof View ? (View) param.args[0] : null;
                    if (v != null) {
                        FlipFolderStore.FolderItem folder = findFolderByPkg(v.getContext(), pkg);
                        if (folder != null) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            // 组合行（如 2×2 + 右侧补位图标）时严格锚定左侧文件夹卡片本体，避免缩放框包住旁边图标
                            View target = v.findViewById(LARGE_FOLDER_BOX_ID);
                            if (target == null) target = v.findViewById(LARGE_FOLDER_VIEW_ID);
                            if (target == null) target = v;
                            showResizeOverlay(target, getAdapterRecyclerView(), folder);
                        }
                    }
                    param.setResult(true);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "hookViewHolder failed", t);
        }
    }

    /**
     * 仿 HyperOS 内屏长按文件夹「拉动条杆」实时调整大小（全部支持 1..3 列 × 1..3 行，严格规避摄像头区域）
     */
    private static void showResizeOverlay(View folderView, View rv, FlipFolderStore.FolderItem folder) {
        if (folderView == null || folder == null) return;
        View rootView = folderView.getRootView();
        if (!(rootView instanceof ViewGroup)) return;
        ViewGroup host = (ViewGroup) rootView;
        Context ctx = folderView.getContext();

        View old = host.findViewById(RESIZE_OVERLAY_ID);
        if (old != null) host.removeView(old);

        int[] hostLoc = new int[2];
        int[] itemLoc = new int[2];
        host.getLocationInWindow(hostLoc);
        folderView.getLocationInWindow(itemLoc);

        int safeLeft = dp(ctx, 8);
        int safeRight = host.getWidth() - dp(ctx, 8);
        int safeTop = dp(ctx, 32);
        int safeBottom = host.getHeight() - dp(ctx, 12);
        if (rv != null && rv.getWidth() > dp(ctx, 180)) {
            int[] rvLoc = new int[2];
            rv.getLocationInWindow(rvLoc);
            safeLeft = Math.max(0, rvLoc[0] - hostLoc[0]);
            safeRight = Math.min(host.getWidth(), safeLeft + rv.getWidth());
            safeTop = Math.max(dp(ctx, 24), rvLoc[1] - hostLoc[1]);
            safeBottom = Math.min(host.getHeight() - dp(ctx, 8), safeTop + rv.getHeight());
        }

        final int unitW = Math.max(dp(ctx, 72), (safeRight - safeLeft) / 3);
        int cellH = dp(ctx, 88);
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter != null) {
            int h = XposedCompat.getIntField(adapter, "mLauncherAppHeight", 0);
            int sp = XposedCompat.getIntField(adapter, "mLauncherRowSpace", 0);
            if (h > 0) cellH = h + sp;
        }
        final int unitH = cellH;
        final int fSafeLeft = safeLeft;
        final int fSafeRight = safeRight;
        final int fSafeTop = safeTop;
        final int fSafeBottom = safeBottom;

        final int[] curSpan = {folder.colSpan, folder.rowSpan};

        FrameLayout backdrop = new FrameLayout(ctx);
        backdrop.setId(RESIZE_OVERLAY_ID);
        backdrop.setBackgroundColor(0x22000000);
        backdrop.setClickable(true);
        backdrop.setElevation(240f);

        // 仿 HyperOS 内屏官方长按文件夹缩放框：细微半透明白边 + 右下角优雅白色弧形拖杆，无突兀蓝框
        FrameLayout frame = new FrameLayout(ctx);
        GradientDrawable frameBg = new GradientDrawable();
        frameBg.setCornerRadius(dp(ctx, 24));
        frameBg.setColor(0x14FFFFFF);
        frameBg.setStroke(dp(ctx, 1.5f), 0x88FFFFFF);
        frame.setBackground(frameBg);

        // 仅首次显示精简引导提示；后续长按无文字遮挡，仅在拖动过程中显示轻量尺寸角标（如 2×2）
        android.content.SharedPreferences hintSp = ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE);
        boolean firstTime = !hintSp.getBoolean("resize_hint_shown_v1", false);
        if (firstTime) {
            hintSp.edit().putBoolean("resize_hint_shown_v1", true).apply();
        }

        TextView sizeBadge = new TextView(ctx);
        sizeBadge.setText(firstTime ? "拖动右下角白条调整大小" : "");
        sizeBadge.setVisibility(firstTime ? View.VISIBLE : View.GONE);
        sizeBadge.setTextColor(Color.WHITE);
        sizeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sizeBadge.setTypeface(Typeface.DEFAULT_BOLD);
        sizeBadge.setGravity(Gravity.CENTER);
        sizeBadge.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(ctx, 12));
        badgeBg.setColor(0xB822242A);
        sizeBadge.setBackground(badgeBg);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        blp.topMargin = dp(ctx, 6);
        frame.addView(sizeBadge, blp);

        // 仿 HyperOS 官方右下角弧形小白条（Canvas 圆头弧线，扩大触控热区便于手指拖拉）
        View handleBar = new View(ctx) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.RectF arcRect = new android.graphics.RectF();
            {
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setColor(Color.WHITE);
                p.setStrokeWidth(dp(ctx, 4.5f));
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                p.setShadowLayer(dp(ctx, 3f), 0f, dp(ctx, 1f), 0x66000000);
                setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            }
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                float pad = dp(ctx, 7f);
                float r = Math.min(getWidth(), getHeight()) - pad * 2f;
                // 在右下角画出一段贴合圆角的弧形小白条
                arcRect.set(getWidth() - pad - r * 1.45f, getHeight() - pad - r * 1.45f,
                        getWidth() - pad, getHeight() - pad);
                canvas.drawArc(arcRect, 12f, 66f, false, p);
            }
        };
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44),
                Gravity.BOTTOM | Gravity.END);
        frame.addView(handleBar, hlp);

        // 严格贴合文件夹当前窗口位置（getLocationInWindow），不再往上偏移一行
        int initW = folderView.getWidth() > dp(ctx, 40) ? folderView.getWidth() : unitW * curSpan[0];
        int initH = folderView.getHeight() > dp(ctx, 40) ? folderView.getHeight() : unitH * curSpan[1];
        int initLeft = itemLoc[0] - hostLoc[0];
        int initTop = itemLoc[1] - hostLoc[1];
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                initW, initH, Gravity.TOP | Gravity.START);
        flp.leftMargin = initLeft;
        flp.topMargin = initTop;
        backdrop.addView(frame, flp);

        // 拖动拉动条杆实时计算 1..3 × 1..3（严格防 ACTION_CANCEL 重入崩溃，并用 post 异步移除 + 失效 SpanCache 立即生效）
        final float[] startXY = new float[2];
        final int[] startSpan = {curSpan[0], curSpan[1]};
        final boolean[] finished = {false};

        final Runnable commitAndClose = () -> {
            if (finished[0]) return;
            finished[0] = true;
            if (curSpan[0] != folder.colSpan || curSpan[1] != folder.rowSpan) {
                folder.colSpan = curSpan[0];
                folder.rowSpan = curSpan[1];
                FlipFolderStore.updateDesktopFolderInPlace(ctx, folder);
                invalidateSpanCacheAndRefresh();
            }
            host.post(() -> {
                if (backdrop.getParent() instanceof ViewGroup) {
                    ((ViewGroup) backdrop.getParent()).removeView(backdrop);
                }
            });
        };

        handleBar.setOnTouchListener((v, ev) -> {
            if (finished[0]) return false;
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                startXY[0] = ev.getRawX();
                startXY[1] = ev.getRawY();
                startSpan[0] = curSpan[0];
                startSpan[1] = curSpan[1];
                return true;
            }
            if (act == MotionEvent.ACTION_MOVE) {
                float dx = ev.getRawX() - startXY[0];
                float dy = ev.getRawY() - startXY[1];
                int newCols = FlipFolderStore.clampSpan(startSpan[0] + Math.round(dx / (unitW * 0.68f)));
                int newRows = FlipFolderStore.clampSpan(startSpan[1] + Math.round(dy / (unitH * 0.68f)));
                if (newCols != curSpan[0] || newRows != curSpan[1]) {
                    curSpan[0] = newCols;
                    curSpan[1] = newRows;
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    sizeBadge.setVisibility(View.VISIBLE);
                    sizeBadge.setText(newCols + " × " + newRows);
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) frame.getLayoutParams();
                    lp.width = Math.min(fSafeRight - fSafeLeft, unitW * newCols);
                    lp.height = Math.min(fSafeBottom - fSafeTop, unitH * newRows);
                    lp.leftMargin = Math.max(fSafeLeft, Math.min(fSafeRight - lp.width, lp.leftMargin));
                    lp.topMargin = Math.max(fSafeTop, Math.min(fSafeBottom - lp.height, lp.topMargin));
                    frame.setLayoutParams(lp);
                }
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                commitAndClose.run();
                return true;
            }
            return false;
        });

        // 点空白处保存并退出缩放态
        backdrop.setOnClickListener(v -> commitAndClose.run());

        host.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sActiveResizeBackdropRef = new WeakReference<>(backdrop);
    }

    /**
     * 长按多行大文件夹侧边补位图标时的快捷菜单（避免误触打开，可直接移出侧边、从桌面移除或查看应用信息）
     */
    private static void showSideAppActionMenu(
            View anchor, Object shortcutInfo, String pkg, String label, FlipFolderStore.FolderItem folder) {
        if (anchor == null || TextUtils.isEmpty(pkg)) return;
        View rootView = anchor.getRootView();
        if (!(rootView instanceof ViewGroup)) return;
        ViewGroup host = (ViewGroup) rootView;
        Context ctx = anchor.getContext();

        View old = host.findViewById(SIDE_MENU_OVERLAY_ID);
        if (old != null) host.removeView(old);

        FrameLayout backdrop = new FrameLayout(ctx);
        backdrop.setId(SIDE_MENU_OVERLAY_ID);
        backdrop.setBackgroundColor(0x28000000);
        backdrop.setClickable(true);
        backdrop.setElevation(250f);

        Runnable closeMenu = () -> host.post(() -> {
            if (backdrop.getParent() instanceof ViewGroup) {
                ((ViewGroup) backdrop.getParent()).removeView(backdrop);
            }
        });
        backdrop.setOnClickListener(v -> closeMenu.run());

        LinearLayout menu = new LinearLayout(ctx);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 18));
        bg.setColor(sIsWhiteMode ? 0xF226282E : 0xF5FFFFFF);
        bg.setStroke(dp(ctx, 1), sIsWhiteMode ? 0x26FFFFFF : 0x1A000000);
        menu.setBackground(bg);
        menu.setElevation(dp(ctx, 8));

        int primaryTxt = sIsWhiteMode ? 0xFFF2F2F7 : 0xFF1A1A1A;
        int dangerTxt = 0xFFFF5252;
        int divColor = sIsWhiteMode ? 0x1FFFFFFF : 0x14000000;

        // 1. 移到文件夹下方一行（就在眼前立刻解绑成独立可拖图标，不再扔到最底部）
        menu.addView(buildSideMenuItem(ctx, "移到下方一行（解绑）", primaryTxt, v -> {
            closeMenu.run();
            ejectSideAppFromFolder(ctx, shortcutInfo, pkg, folder);
        }));
        menu.addView(buildSideMenuDivider(ctx, divColor));

        // 2. 移除（与原生外屏桌面「移除」一致）
        menu.addView(buildSideMenuItem(ctx, "从桌面移除", dangerTxt, v -> {
            closeMenu.run();
            removeSideAppFromDesktop(shortcutInfo, pkg);
        }));
        menu.addView(buildSideMenuDivider(ctx, divColor));

        // 3. 应用信息
        menu.addView(buildSideMenuItem(ctx, "应用信息", primaryTxt, v -> {
            closeMenu.run();
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + pkg));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            } catch (Throwable ignored) {
            }
        }));

        int[] hostLoc = new int[2];
        int[] anchorLoc = new int[2];
        host.getLocationInWindow(hostLoc);
        anchor.getLocationInWindow(anchorLoc);

        int menuW = dp(ctx, 172);
        int estH = dp(ctx, 144);
        int left = (anchorLoc[0] - hostLoc[0]) + anchor.getWidth() / 2 - menuW / 2;
        int top = (anchorLoc[1] - hostLoc[1]) - estH - dp(ctx, 6);
        if (top < dp(ctx, 32)) {
            top = (anchorLoc[1] - hostLoc[1]) + anchor.getHeight() + dp(ctx, 6);
        }
        int safeRight = host.getWidth() - dp(ctx, 8);
        View rv = getAdapterRecyclerView();
        if (rv != null && rv.getWidth() > dp(ctx, 160)) {
            int[] rvLoc = new int[2];
            rv.getLocationInWindow(rvLoc);
            safeRight = Math.min(safeRight, rvLoc[0] - hostLoc[0] + rv.getWidth() - dp(ctx, 4));
        }
        left = Math.max(dp(ctx, 8), Math.min(safeRight - menuW, left));
        top = Math.max(dp(ctx, 28), Math.min(host.getHeight() - estH - dp(ctx, 12), top));

        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                menuW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        mlp.leftMargin = left;
        mlp.topMargin = top;
        backdrop.addView(menu, mlp);

        host.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static TextView buildSideMenuItem(Context ctx, String text, int color, View.OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        tv.setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11));
        tv.setOnClickListener(l);
        return tv;
    }

    private static View buildSideMenuDivider(Context ctx, int color) {
        View d = new View(ctx);
        d.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = dp(ctx, 10);
        lp.rightMargin = dp(ctx, 10);
        d.setLayoutParams(lp);
        return d;
    }

    /**
     * 将被吸到多行文件夹侧边的应用精准移到该文件夹正下方一行第 1 格（立刻解绑为独立可拖图标，无需翻到底部）
     */
    private static void ejectSideAppFromFolder(
            Context ctx, Object sc, String pkg, FlipFolderStore.FolderItem folder) {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null || sLastRawShortcutList == null || sc == null || folder == null) return;
        int rawFrom = indexOfPkgInList(sLastRawShortcutList, pkg);
        if (rawFrom < 0) return;

        @SuppressWarnings("unchecked")
        List<Object> items = (List<Object>) XposedCompat.getField(adapter, "mAppItems");
        int headerOffset = XposedCompat.getIntField(adapter, "headerOffset", 1);
        String folderPkg = FlipFolderStore.pkgFromFolderId(folder.id);

        // 找到当前文件夹在 mAppItems 中的位置，以及紧跟在文件夹下方一行的第 1 个独立真实应用
        int folderPos = -1;
        String nextRealBelowPkg = null;
        String prevRealAbovePkg = null;
        if (items != null) {
            for (int i = headerOffset; i < items.size() - 1; i++) {
                String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
                if (folderPkg.equals(p)) {
                    folderPos = i;
                    break;
                }
            }
            if (folderPos >= 0) {
                for (int i = folderPos + 1; i < items.size() - 1; i++) {
                    String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
                    if (!TextUtils.isEmpty(p) && !FlipFolderStore.isVirtualFolderPkg(p)) {
                        nextRealBelowPkg = p;
                        break;
                    }
                }
                for (int i = folderPos - 1; i >= headerOffset; i--) {
                    String p = (String) XposedCompat.callMethod(items.get(i), "getPackageName");
                    if (!TextUtils.isEmpty(p) && !FlipFolderStore.isVirtualFolderPkg(p)) {
                        prevRealAbovePkg = p;
                        break;
                    }
                }
            }
        }

        Object obj = sLastRawShortcutList.remove(rawFrom);
        int rawTo;
        if (nextRealBelowPkg != null) {
            // 放到「下方第 1 个应用」之后：该应用补入侧边空出的 1 格，被解绑图标正好落到文件夹下方一行第 1 格！
            int nextIdx = indexOfPkgInList(sLastRawShortcutList, nextRealBelowPkg);
            rawTo = nextIdx >= 0 ? (nextIdx + 1) : sLastRawShortcutList.size();
        } else if (prevRealAbovePkg != null) {
            // 若文件夹已在最末尾无下方应用，则移到文件夹上方相邻位置
            int prevIdx = indexOfPkgInList(sLastRawShortcutList, prevRealAbovePkg);
            rawTo = prevIdx >= 0 ? prevIdx : 0;
        } else {
            rawTo = 0;
        }
        rawTo = Math.max(0, Math.min(sLastRawShortcutList.size(), rawTo));
        sLastRawShortcutList.add(rawTo, obj);

        Object presenter = XposedCompat.getField(adapter, "mAppPresenter");
        if (presenter != null && rawFrom != rawTo) {
            XposedCompat.callMethod(presenter, "updateAppIndex", rawFrom, rawTo, sc);
        }
        invalidateSpanCacheAndRefresh();
    }

    /** 直接调用原生 mAppPresenter.removeApp 从外屏桌面移除侧边图标 */
    private static void removeSideAppFromDesktop(Object sc, String pkg) {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null || sc == null) return;
        Object presenter = XposedCompat.getField(adapter, "mAppPresenter");
        if (presenter != null) {
            XposedCompat.callMethod(presenter, "removeApp", sc);
        }
        if (sLastRawShortcutList != null && !TextUtils.isEmpty(pkg)) {
            for (int i = sLastRawShortcutList.size() - 1; i >= 0; i--) {
                String p = (String) XposedCompat.callMethod(sLastRawShortcutList.get(i), "getPackageName");
                if (pkg.equals(p)) {
                    sLastRawShortcutList.remove(i);
                    break;
                }
            }
        }
        invalidateSpanCacheAndRefresh();
    }

    private static List<Object> foldShortcuts(
            ClassLoader cl, Context ctx, List<Object> raw, List<FlipFolderStore.FolderItem> folders) {
        // 先上报完整外屏原始单图标列表给 FlipMod 编辑页（用于「桌面已有此图标」与「去重」勾选）
        Set<String> standalonePkgs = new HashSet<>();
        for (Object sc : raw) {
            String pkg = (String) XposedCompat.callMethod(sc, "getPackageName");
            if (!TextUtils.isEmpty(pkg) && !FlipFolderStore.isVirtualFolderPkg(pkg)) {
                standalonePkgs.add(pkg);
            }
        }
        FlipFolderStore.reportOuterDesktopPackages(ctx, standalonePkgs);

        // 收集各文件夹勾选了「从桌面去掉」的重复图标包名，其余默认与桌面单图标共存
        Set<String> hiddenFromDesktop = new HashSet<>();
        for (FlipFolderStore.FolderItem f : folders) {
            if (f != null && f.hiddenFromDesktop != null) {
                hiddenFromDesktop.addAll(f.hiddenFromDesktop);
            }
        }
        List<Object> baseList = new ArrayList<>(raw.size());
        for (Object sc : raw) {
            String pkg = (String) XposedCompat.callMethod(sc, "getPackageName");
            if (!TextUtils.isEmpty(pkg) && hiddenFromDesktop.contains(pkg)) {
                continue;
            }
            baseList.add(sc);
        }

        sSideFillerApps.clear();

        // 已调整过位置的文件夹保持各自 anchorIndex 不变；新建文件夹（anchorIndex < 0）放到最后一行末尾
        List<FlipFolderStore.FolderItem> orderedFolders = new ArrayList<>(folders);
        Collections.sort(orderedFolders, (a, b) -> {
            int pa = a.anchorIndex >= 0 ? a.anchorIndex : Integer.MAX_VALUE;
            int pb = b.anchorIndex >= 0 ? b.anchorIndex : Integer.MAX_VALUE;
            return Integer.compare(pa, pb);
        });

        int inserted = 0;
        for (FlipFolderStore.FolderItem f : orderedFolders) {
            Object virtual = createVirtualFolderShortcut(cl, ctx, f);
            if (virtual == null) continue;
            int idx = f.anchorIndex >= 0 ? f.anchorIndex : baseList.size();
            if (idx < 0) idx = 0;
            if (idx > baseList.size()) idx = baseList.size();

            // 全自动补位：横向行尾始终自动对齐；多行侧边补位遵循「侧边自动补位」开关
            if (f.isLarge()) {
                boolean sideFillOn = FlipFolderStore.isSideAutoFillEnabled(ctx);
                boolean needsSideFill = sideFillOn && (f.colSpan < 3 && f.rowSpan > 1);
                int effectiveColSpan = needsSideFill ? 3 : f.colSpan;

                int colCursor = 0;
                for (int i = 0; i < idx; i++) {
                    String p = (String) XposedCompat.callMethod(baseList.get(i), "getPackageName");
                    int sp = 1;
                    if (FlipFolderStore.isVirtualFolderPkg(p)) {
                        String fid = FlipFolderStore.folderIdFromPkg(p);
                        for (FlipFolderStore.FolderItem ef : orderedFolders) {
                            if (ef.id.equals(fid)) {
                                sp = (sSideFillerApps.containsKey(ef.id) ? 3 : ef.colSpan);
                                break;
                            }
                        }
                    }
                    if (colCursor + sp > 3) colCursor = 0;
                    colCursor = (colCursor + sp) % 3;
                }
                if (colCursor != 0 && colCursor + effectiveColSpan > 3) {
                    int needAhead = 3 - colCursor;
                    idx = Math.min(baseList.size(), idx + needAhead);
                }

                // 对于 1×2 / 1×3 / 2×2 / 2×3：从后方抽取 (3 - colSpan) * rowSpan 个单格项（含 1×1 小文件夹）填满右侧空位
                if (needsSideFill) {
                    int needSide = (3 - f.colSpan) * f.rowSpan;
                    List<Object> pulled = new ArrayList<>(needSide);
                    int scan = idx;
                    while (pulled.size() < needSide && scan < baseList.size()) {
                        Object cand = baseList.get(scan);
                        String cp = (String) XposedCompat.callMethod(cand, "getPackageName");
                        boolean isLargeFolder = false;
                        if (FlipFolderStore.isVirtualFolderPkg(cp)) {
                            FlipFolderStore.FolderItem cf = findFolderByPkg(ctx, cp);
                            isLargeFolder = (cf != null && cf.isLarge());
                        }
                        if (!isLargeFolder) {
                            pulled.add(baseList.remove(scan));
                        } else {
                            scan++;
                        }
                    }
                    if (!pulled.isEmpty()) {
                        sSideFillerApps.put(f.id, pulled);
                    }
                }
            }

            if (idx > baseList.size()) idx = baseList.size();
            baseList.add(idx, virtual);
            inserted++;
        }
        XposedCompat.log("FlipExtra/DesktopFolder: inserted " + inserted + "/" + folders.size()
                + " desktop folders (alwaysAutoFill, sideFilled=" + sSideFillerApps.size()
                + ", total=" + baseList.size() + ")");
        return baseList;
    }

    private static void reportCurrentStandaloneApps(Context ctx) {
        if (ctx == null || sLastRawShortcutList == null) return;
        Set<String> pkgs = new HashSet<>();
        for (Object sc : sLastRawShortcutList) {
            String pkg = (String) XposedCompat.callMethod(sc, "getPackageName");
            if (!TextUtils.isEmpty(pkg) && !FlipFolderStore.isVirtualFolderPkg(pkg)) {
                pkgs.add(pkg);
            }
        }
        FlipFolderStore.reportOuterDesktopPackages(ctx, pkgs);
    }

    /** 文件夹/去重图标配置变更时完整重载外屏桌面（清 Span 缓存 + 清 ViewPool + 拉取 LauncherModel 最新列表重绑） */
    private static void reloadDesktopApps() {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null) return;
        try {
            invalidateSpanCacheOnly(adapter);
            Object rv = XposedCompat.getField(adapter, "mRecycleview");
            if (rv != null) {
                Object pool = XposedCompat.callMethod(rv, "getRecycledViewPool");
                if (pool != null) {
                    XposedCompat.callMethod(pool, "clear");
                }
            }
            List<Object> freshList = null;
            Object presenter = XposedCompat.getField(adapter, "mAppPresenter");
            if (presenter != null) {
                Object model = XposedCompat.getField(presenter, "mLauncherModel");
                if (model != null) {
                    Object liveData = XposedCompat.callMethod(model, "getShowingAppListLiveData");
                    Object val = liveData != null ? XposedCompat.callMethod(liveData, "getValue") : null;
                    if (val instanceof List && !((List<?>) val).isEmpty()) {
                        freshList = new ArrayList<>((List<?>) val);
                    }
                }
            }
            if (freshList == null && sLastRawShortcutList != null) {
                freshList = new ArrayList<>(sLastRawShortcutList);
            }
            if (freshList != null) {
                XposedCompat.callMethod(adapter, "onShowAppList", freshList);
            }
            if (rv instanceof View) {
                ((View) rv).requestLayout();
            }
        } catch (Throwable t) {
            XposedCompat.log("FlipExtra/DesktopFolder: reloadDesktopApps failed, fallback refresh: " + t);
            invalidateSpanCacheAndRefresh();
        }
    }

    private static void invalidateSpanCacheOnly(Object adapter) {
        if (adapter == null) return;
        try {
            Object rv = XposedCompat.getField(adapter, "mRecycleview");
            if (rv != null) {
                Object lm = XposedCompat.callMethod(rv, "getLayoutManager");
                if (lm != null) {
                    Object lookup = XposedCompat.callMethod(lm, "getSpanSizeLookup");
                    if (lookup != null) {
                        XposedCompat.callMethod(lookup, "invalidateSpanIndexCache");
                        XposedCompat.callMethod(lookup, "invalidateSpanGroupIndexCache");
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void invalidateSpanCacheAndRefresh() {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null) return;
        try {
            invalidateSpanCacheOnly(adapter);
            refreshAdapter();
            Object rv = XposedCompat.getField(adapter, "mRecycleview");
            if (rv instanceof View) {
                ((View) rv).requestLayout();
            }
        } catch (Throwable t) {
            XposedCompat.log("FlipExtra/DesktopFolder: invalidateSpanCacheAndRefresh failed: " + t);
        }
    }

    private static Object createVirtualFolderShortcut(ClassLoader cl, Context ctx, FlipFolderStore.FolderItem folder) {
        try {
            Class<?> scCls = cl.loadClass(CLS_SHORTCUT_INFO);
            Class<?> stCls = cl.loadClass("com.miui.fliphome.shortcut.ShortcutType");
            Class<?> ckCls = cl.loadClass(CLS_COMPONENT_KEY);

            String vPkg = FlipFolderStore.pkgFromFolderId(folder.id);
            String title = TextUtils.isEmpty(folder.name) ? "文件夹" : folder.name;
            ComponentName cn = new ComponentName(vPkg, "FolderActivity");
            Intent intent = new Intent(Intent.ACTION_MAIN).setComponent(cn);
            android.os.UserHandle user = android.os.Process.myUserHandle();

            Object shortcutType = null;
            Object[] enumConsts = stCls.getEnumConstants();
            if (enumConsts != null) {
                for (Object ec : enumConsts) {
                    String n = ec.toString();
                    if ("APP".equalsIgnoreCase(n) || "NORMAL".equalsIgnoreCase(n)) {
                        shortcutType = ec;
                        break;
                    }
                }
                if (shortcutType == null && enumConsts.length > 0) {
                    shortcutType = enumConsts[0];
                }
            }

            Object sc = null;
            // 1. 优先使用真实 9 参主构造：ShortcutInfo(ComponentName, Long, Integer, String, String, long, Intent, ShortcutType, long)
            try {
                Constructor<?> c9 = scCls.getDeclaredConstructor(
                        ComponentName.class, Long.class, Integer.class, String.class, String.class,
                        long.class, Intent.class, stCls, long.class);
                c9.setAccessible(true);
                sc = c9.newInstance(cn, Long.valueOf(-1000L - Math.abs(folder.id.hashCode())),
                        Integer.valueOf(0), title, vPkg, 0L, intent, shortcutType, 0L);
            } catch (Throwable ignored) {
            }
            // 2. 兜底使用 2 参构造：ShortcutInfo(ComponentName, UserHandle)
            if (sc == null) {
                Constructor<?> c2 = scCls.getDeclaredConstructor(ComponentName.class, android.os.UserHandle.class);
                c2.setAccessible(true);
                sc = c2.newInstance(cn, user);
                invokeOrSet(sc, "setTitle", "title", title);
                invokeOrSet(sc, "setPackageName", "packageName", vPkg);
            }

            Object ck = null;
            try {
                Constructor<?> ckCtor = ckCls.getDeclaredConstructor(ComponentName.class, android.os.UserHandle.class);
                ckCtor.setAccessible(true);
                ck = ckCtor.newInstance(cn, user);
            } catch (Throwable ignored) {
                for (Constructor<?> c : ckCls.getDeclaredConstructors()) {
                    if (c.getParameterTypes().length == 1 && c.getParameterTypes()[0] == ComponentName.class) {
                        c.setAccessible(true);
                        ck = c.newInstance(cn);
                        break;
                    }
                }
            }
            if (ck != null) {
                invokeOrSet(sc, "setComponentKey", "componentKey", ck);
            }
            Drawable folderIcon = FlipFolderStore.renderDesktopFolderIcon(ctx, folder, dp(ctx, 64), sIsWhiteMode);
            invokeOrSet(sc, "setIconDrawable", "iconDrawable", folderIcon);
            return sc;
        } catch (Throwable t) {
            XposedCompat.log("FlipExtra/DesktopFolder: createVirtualFolderShortcut failed: " + t);
            return null;
        }
    }

    private static void invokeOrSet(Object target, String setterName, String fieldName, Object val) {
        try {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(setterName) && m.getParameterTypes().length == 1) {
                    m.invoke(target, val);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Field f = target.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            f.set(target, val);
        } catch (Throwable ignored) {
        }
    }

    private static void refreshAdapter() {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null || sLastRawShortcutList == null) return;
        XposedCompat.callMethod(adapter, "onShowAppList", new ArrayList<>(sLastRawShortcutList));
    }

    private static FlipFolderStore.FolderItem findFolderByPkg(Context ctx, String pkg) {
        String id = FlipFolderStore.folderIdFromPkg(pkg);
        if (id == null || ctx == null) return null;
        return FlipFolderStore.findDesktopFolderFast(ctx, id);
    }

    private static Context getAdapterContext(Object adapter) {
        Object rv = XposedCompat.getField(adapter, "mRecycleview");
        return rv instanceof View ? ((View) rv).getContext() : null;
    }

    private static View getAdapterRecyclerView() {
        Object adapter = sAdapterRef != null ? sAdapterRef.get() : null;
        if (adapter == null) return null;
        Object rv = XposedCompat.getField(adapter, "mRecycleview");
        return rv instanceof View ? (View) rv : null;
    }

    private static ImageView createRoundedIcon(Context ctx, String pkg, int sizePx) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Drawable icon = FlipFolderStore.loadAppIcon(ctx, pkg);
        if (icon != null) iv.setImageDrawable(icon);
        final float rad = sizePx * 0.24f;
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
            }
        });
        iv.setClipToOutline(true);
        return iv;
    }

    private static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }
}
