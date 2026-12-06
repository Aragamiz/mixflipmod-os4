package com.collasong.flipextra;

import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * P4-2 修复：接管 mixflipmod 在 OS4.0.4.0 下失效的 sysui_control_center（外屏控制中心增强）。
 * <p>
 * 失效根因：OS4.0.4.0 中 SystemUI 的 PluginInstance$PluginFactory 将字段 mComponentName
 * 更名为 componentName，导致原 mixflipmod 反射抛出 NoSuchFieldException 并跳过插件 Hook。
 * <p>
 * 修复方式：监听 PluginFactory.createPluginContext()，兼容读取 componentName / mComponentName，
 * 并在 miui.systemui.plugin 加载时执行完整的外屏控制中心展开与设备卡片适配。
 */
public final class ControlCenterOuterHook {

    private static final String TAG = "FlipExtra/CtrlCenter";
    private static final String PLUGIN_FACTORY_CLS =
            "com.android.systemui.shared.plugins.PluginInstance$PluginFactory";
    private static final String PLUGIN_PKG = "miui.systemui.plugin";
    private static final String CTRL_CENTER_CLS = "miui.systemui.controlcenter.MiuiControlCenter";
    private static final String QS_TILE_PLUGIN_CLS = "miui.systemui.quicksettings.LocalMiuiQSTilePlugin";

    private static volatile boolean sPluginHooked = false;
    private static volatile boolean sIsCompact = false;
    private static final ThreadLocal<Boolean> sInAvailable = new ThreadLocal<>();

    private ControlCenterOuterHook() {
    }

    public static void install(ClassLoader sysuiCl) {
        try {
            Class<?> factoryCls = sysuiCl.loadClass(PLUGIN_FACTORY_CLS);
            XposedCompat.hookAllMethods(factoryCls, "createPluginContext", new XposedCompat.SimpleCallback() {
                @Override
                public void after(XposedCompat.HookParam param) {
                    if (sPluginHooked || !XposedCompat.getBool("sysui_control_center", false)) {
                        return;
                    }
                    ComponentName cn = readComponentName(param.thisObject);
                    if (cn == null || !PLUGIN_PKG.equals(cn.getPackageName())) {
                        return;
                    }
                    String clsName = cn.getClassName();
                    if (!CTRL_CENTER_CLS.equals(clsName) && !QS_TILE_PLUGIN_CLS.equals(clsName)) {
                        return;
                    }
                    Object res = param.getResult();
                    if (!(res instanceof ContextWrapper)) {
                        return;
                    }
                    ClassLoader pluginCl = ((ContextWrapper) res).getClassLoader();
                    if (pluginCl != null) {
                        hookPlugin(pluginCl);
                    }
                }
            });
            XposedCompat.log(TAG + ": armed PluginFactory.createPluginContext hook");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": install skipped: " + t);
        }
    }

    private static ComponentName readComponentName(Object factory) {
        if (factory == null) {
            return null;
        }
        String[] names = {"componentName", "mComponentName"};
        for (String name : names) {
            try {
                Field f = factory.getClass().getDeclaredField(name);
                f.setAccessible(true);
                Object v = f.get(factory);
                if (v instanceof ComponentName) {
                    return (ComponentName) v;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static synchronized void hookPlugin(ClassLoader cl) {
        if (sPluginHooked) {
            return;
        }
        try {
            Class<?> styleEnum = cl.loadClass(
                    "miui.systemui.controlcenter.panel.main.MainPanelController$Style");
            final Object styleCompact = styleEnum.getField("COMPACT").get(null);
            final Object styleVertical = styleEnum.getField("VERTICAL").get(null);

            Class<?> styleCtrlCls = cl.loadClass(
                    "miui.systemui.controlcenter.panel.main.MainPanelStyleController");
            XposedCompat.hookAllMethods(styleCtrlCls, "set_style", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (param.args != null && param.args.length > 0) {
                        sIsCompact = (param.args[0] == styleCompact);
                    }
                }
            });
            XposedCompat.hookAllMethods(styleCtrlCls, "getStyle", new XposedCompat.SimpleCallback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    if (sIsCompact && Boolean.TRUE.equals(sInAvailable.get())) {
                        param.setResult(styleVertical);
                    }
                }
            });

            String[] controllers = {
                    "miui.systemui.controlcenter.panel.main.qs.EditButtonController",
                    "miui.systemui.controlcenter.panel.main.qs.QSListController",
                    "miui.systemui.controlcenter.panel.main.qs.CompactQSListController",
                    "miui.systemui.controlcenter.panel.main.devicecenter.entry.DeviceCenterEntryController",
                    "miui.systemui.controlcenter.panel.main.devicecontrol.DeviceControlsEntryController"
            };
            XposedCompat.Callback availCb = new XposedCompat.Callback() {
                @Override
                public void before(XposedCompat.HookParam param) {
                    sInAvailable.set(Boolean.TRUE);
                }

                @Override
                public void after(XposedCompat.HookParam param) {
                    sInAvailable.remove();
                }
            };
            for (String ctrlName : controllers) {
                try {
                    Class<?> cls = cl.loadClass(ctrlName);
                    XposedCompat.hookAllMethods(cls, "available", availCb);
                } catch (Throwable ignored) {
                }
            }

            try {
                Class<?> tileCls = cl.loadClass("miui.systemui.controlcenter.qs.tileview.QSTileItemView");
                XposedCompat.hookAllMethods(tileCls, "onFinishInflate$lambda$2", new XposedCompat.Callback() {
                    @Override
                    public void before(XposedCompat.HookParam param) {
                        sInAvailable.set(Boolean.TRUE);
                    }

                    @Override
                    public void after(XposedCompat.HookParam param) {
                        sInAvailable.remove();
                    }
                });
            } catch (Throwable ignored) {
            }

            int resolvedDeviceItemWidthId = 0;
            try {
                Class<?> dimenCls = cl.loadClass("miui.systemui.controlcenter.R$dimen");
                resolvedDeviceItemWidthId = dimenCls.getField("device_center_device_item_width").getInt(null);
                final int deviceItemWidthId = resolvedDeviceItemWidthId;
                XposedCompat.hookAllMethods(Resources.class, "getDimensionPixelSize",
                        new XposedCompat.SimpleCallback() {
                            @Override
                            public void before(XposedCompat.HookParam param) {
                                if (sIsCompact && param.args != null && param.args.length > 0
                                        && param.args[0] instanceof Integer
                                        && ((Integer) param.args[0]) == deviceItemWidthId) {
                                    param.setResult(216);
                                }
                            }
                        });
            } catch (Throwable ignored) {
            }

            final int innerDeviceItemWidthId = resolvedDeviceItemWidthId;
            try {
                Class<?> adapterCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.devicecenter.devices.DeviceCenterCardController$_adapter$1");
                final XposedCompat.SimpleCallback applySlotWidth = new XposedCompat.SimpleCallback() {
                    @Override
                    public void after(XposedCompat.HookParam param) {
                        Object vh = param.getResult();
                        if (vh == null && param.args != null && param.args.length > 0) {
                            vh = param.args[0];
                        }
                        if (vh == null) {
                            return;
                        }
                        // 跳过 EmptyDeviceViewHolder / OtherDeviceViewHolder（全宽项）
                        String vhName = vh.getClass().getSimpleName();
                        if (vhName.contains("Empty") || vhName.contains("Other")) {
                            return;
                        }
                        try {
                            Field f = vh.getClass().getField("itemView");
                            Object iv = f.get(vh);
                            if (iv instanceof View) {
                                View itemView = (View) iv;
                                ViewGroup.LayoutParams lp = itemView.getLayoutParams();
                                if (lp != null && lp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                                    if (sIsCompact) {
                                        try {
                                            lp.getClass().getMethod("setFlexBasisPercent", float.class)
                                                    .invoke(lp, 0.33f);
                                        } catch (Throwable ignored) {
                                        }
                                        lp.width = 216;
                                        itemView.setLayoutParams(lp);
                                    } else {
                                        boolean changed = false;
                                        try {
                                            lp.getClass().getMethod("setFlexBasisPercent", float.class)
                                                    .invoke(lp, -1.0f);
                                            changed = true;
                                        } catch (Throwable ignored) {
                                        }
                                        if (innerDeviceItemWidthId != 0) {
                                            try {
                                                int origW = itemView.getResources()
                                                        .getDimensionPixelSize(innerDeviceItemWidthId);
                                                if (origW > 0 && lp.width != origW) {
                                                    lp.width = origW;
                                                    changed = true;
                                                }
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                        if (changed) {
                                            itemView.setLayoutParams(lp);
                                        }
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                };
                XposedCompat.hookAllMethods(adapterCls, "onCreateViewHolder", applySlotWidth);
                XposedCompat.hookAllMethods(adapterCls, "onBindViewHolder", applySlotWidth);
            } catch (Throwable ignored) {
            }

            try {
                Class<?> modeCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.devicecenter.entry.DeviceCenterEntryViewHolder$Mode");
                final Object modeCollapsed = modeCls.getField("MODE_COLLAPSED").get(null);
                final Object mode1Row = modeCls.getField("MODE_1_ROW").get(null);
                final Object mode2Rows = modeCls.getField("MODE_2_ROWS").get(null);
                Class<?> cardCtrlCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.devicecenter.devices.DeviceCenterCardController");
                XposedCompat.hookAllMethods(cardCtrlCls, "getMode", new XposedCompat.SimpleCallback() {
                    @Override
                    public void before(XposedCompat.HookParam param) {
                        if (!sIsCompact || param.thisObject == null) {
                            return;
                        }
                        try {
                            Field f = param.thisObject.getClass().getDeclaredField("deviceItems");
                            f.setAccessible(true);
                            Object items = f.get(param.thisObject);
                            if (items instanceof List) {
                                int sz = ((List<?>) items).size();
                                if (sz <= 1) {
                                    param.setResult(modeCollapsed);
                                } else if (sz <= 3) {
                                    param.setResult(mode1Row);
                                } else {
                                    param.setResult(mode2Rows);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                XposedCompat.hookAllMethods(cardCtrlCls, "setJustifyContent", new XposedCompat.SimpleCallback() {
                    @Override
                    public void before(XposedCompat.HookParam param) {
                        if (sIsCompact && param.args != null && param.args.length > 0
                                && param.args[0] instanceof Integer && ((Integer) param.args[0]) == 0) {
                            param.args[0] = 5; // JustifyContent.SPACE_EVENLY，消除右侧留白
                        }
                    }
                });
                try {
                    Class<?> flexLmCls = cl.loadClass("com.google.android.flexbox.FlexboxLayoutManager");
                    XposedCompat.hookAllMethods(flexLmCls, "setJustifyContent", new XposedCompat.SimpleCallback() {
                        @Override
                        public void before(XposedCompat.HookParam param) {
                            if (sIsCompact && param.args != null && param.args.length > 0
                                    && param.args[0] instanceof Integer && ((Integer) param.args[0]) == 0) {
                                param.args[0] = 5;
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }

            try {
                Class<?> dcCtrlCls = cl.loadClass("miui.systemui.devicecenter.DeviceCenterController");
                final ThreadLocal<List<?>> sSavedDeviceList = new ThreadLocal<>();
                XposedCompat.hookAllMethods(dcCtrlCls, "handleDeviceListUpdate",
                        new XposedCompat.Callback() {
                            @Override
                            public void before(XposedCompat.HookParam param) {
                                if (!sIsCompact || param.thisObject == null) {
                                    return;
                                }
                                try {
                                    Field f = param.thisObject.getClass().getDeclaredField("deviceList");
                                    f.setAccessible(true);
                                    Object listObj = f.get(param.thisObject);
                                    if (listObj instanceof List) {
                                        List<?> list = (List<?>) listObj;
                                        if (list.size() > 5) {
                                            sSavedDeviceList.set(list);
                                            f.set(param.thisObject, new java.util.ArrayList<>(list.subList(0, 5)));
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                            }

                            @Override
                            public void after(XposedCompat.HookParam param) {
                                List<?> orig = sSavedDeviceList.get();
                                if (orig != null) {
                                    sSavedDeviceList.remove();
                                    try {
                                        Field f = param.thisObject.getClass().getDeclaredField("deviceList");
                                        f.setAccessible(true);
                                        f.set(param.thisObject, orig);
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        });
            } catch (Throwable ignored) {
            }

            try {
                Class<?> animCtrlCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.MainPanelAnimController");
                final Field fMainContainer = animCtrlCls.getDeclaredField("mainPanelContainer");
                final Field fBlurExt = animCtrlCls.getDeclaredField("blurUtilsExt");
                fMainContainer.setAccessible(true);
                fBlurExt.setAccessible(true);
                XposedCompat.hookAllMethods(animCtrlCls, "onShown", new XposedCompat.SimpleCallback() {
                    @Override
                    public void after(XposedCompat.HookParam param) {
                        if (!sIsCompact || param.thisObject == null) {
                            return;
                        }
                        try {
                            Object rootView = param.thisObject.getClass().getMethod("getView")
                                    .invoke(param.thisObject);
                            if (rootView instanceof View) {
                                View rv = (View) rootView;
                                rv.setAlpha(1.0f);
                                rv.setScaleX(1.0f);
                                rv.setScaleY(1.0f);
                            }
                            Object container = fMainContainer.get(param.thisObject);
                            Object blurExt = fBlurExt.get(param.thisObject);
                            if (container instanceof View) {
                                View cv = (View) container;
                                cv.setVisibility(View.VISIBLE);
                                cv.setAlpha(1.0f);
                                if (blurExt != null) {
                                    blurExt.getClass()
                                            .getMethod("applyAlphaScale", View.class, float.class)
                                            .invoke(blurExt, cv, 1.0f);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }

            // 修复外屏 COMPACT 模式下长按 Wi-Fi / 移动网络等卡片瓷贴展开二级面板时动画失效：
            // 外屏下起点是 QSTileItemView（含 QSTileItemIconView），但 DetailPanelTilesDelegate.views
            // 中为 cardStyleTileSpecs 预建的 fakeView 却是内屏大卡片 QSCardItemView，导致 DetailPanelAnimator
            // 无法将其当作 QSTileItemIconView 做圆角/图标缩放过渡（而 bt 因单独创建了 QSTileItemIconView 所以正常）。
            try {
                final Class<?> detailDelegateCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.secondary.detail.DetailPanelTilesDelegate");
                final Class<?> cardItemViewCls = cl.loadClass(
                        "miui.systemui.controlcenter.qs.tileview.QSCardItemView");
                final Class<?> tileIconViewCls = cl.loadClass(
                        "miui.systemui.controlcenter.qs.tileview.QSTileItemIconView");
                final Class<?> secParamsKtCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.secondary.SecondaryParamsKt");
                final Class<?> detailAdapterCls = cl.loadClass(
                        "com.android.systemui.plugins.qs.DetailAdapter");
                final Class<?> qsTileCls = cl.loadClass(
                        "com.android.systemui.plugins.qs.QSTile");

                final Method mGetViews = detailDelegateCls.getDeclaredMethod("getViews");
                final Method mGetTiles = detailDelegateCls.getDeclaredMethod("getTiles");
                final Method mUpdateViewBlur = detailDelegateCls.getDeclaredMethod(
                        "updateViewBlur", qsTileCls, View.class);
                final Method mFrom = secParamsKtCls.getDeclaredMethod("from", detailAdapterCls);
                final Field fSysUiCtx = detailDelegateCls.getDeclaredField("sysUIContext");
                final Constructor<?> cTileIcon = tileIconViewCls.getConstructor(
                        Context.class, Context.class, boolean.class, boolean.class);
                mGetViews.setAccessible(true);
                mGetTiles.setAccessible(true);
                mUpdateViewBlur.setAccessible(true);
                mFrom.setAccessible(true);
                fSysUiCtx.setAccessible(true);

                final Map<String, ViewGroup> compactFakeViews = new HashMap<>();
                final ThreadLocal<Object[]> savedFakeEntry = new ThreadLocal<>();

                XposedCompat.hookAllMethods(detailDelegateCls, "prepareShow", new XposedCompat.Callback() {
                    @Override
                    @SuppressWarnings("unchecked")
                    public void before(XposedCompat.HookParam param) {
                        if (!sIsCompact || param.thisObject == null
                                || param.args == null || param.args.length == 0 || param.args[0] == null) {
                            return;
                        }
                        try {
                            Object paramsObj = param.args[0];
                            Object adapter = paramsObj.getClass().getMethod("getAdapter").invoke(paramsObj);
                            if (adapter == null) {
                                return;
                            }
                            String spec = (String) mFrom.invoke(null, adapter);
                            if (spec == null) {
                                return;
                            }
                            Map<String, ViewGroup> views = (Map<String, ViewGroup>) mGetViews.invoke(param.thisObject);
                            if (views == null) {
                                return;
                            }
                            ViewGroup origView = views.get(spec);
                            if (origView == null || !cardItemViewCls.isInstance(origView)) {
                                return;
                            }

                            ViewGroup compactView = compactFakeViews.get(spec);
                            if (compactView == null) {
                                Context pluginCtx = (Context) param.thisObject.getClass()
                                        .getMethod("getContext").invoke(param.thisObject);
                                Context sysUiCtx = (Context) fSysUiCtx.get(param.thisObject);
                                compactView = (ViewGroup) cTileIcon.newInstance(
                                        pluginCtx, sysUiCtx, true, false);
                                compactFakeViews.put(spec, compactView);
                            }

                            Map<String, Object> tiles = (Map<String, Object>) mGetTiles.invoke(param.thisObject);
                            Object tile = tiles != null ? tiles.get(spec) : null;
                            if (tile != null) {
                                mUpdateViewBlur.invoke(param.thisObject, tile, compactView);
                            }

                            views.put(spec, compactView);
                            savedFakeEntry.set(new Object[]{views, spec, origView});
                            XposedCompat.log(TAG + ": prepareShow swapped fakeView for spec=" + spec
                                    + " orig=" + origView.getClass().getSimpleName());
                        } catch (Throwable t) {
                            XposedCompat.log(TAG + ": compact fakeView swap failed: " + t);
                        }
                    }

                    @Override
                    @SuppressWarnings("unchecked")
                    public void after(XposedCompat.HookParam param) {
                        Object[] saved = savedFakeEntry.get();
                        if (saved != null) {
                            savedFakeEntry.remove();
                            try {
                                Map<String, ViewGroup> views = (Map<String, ViewGroup>) saved[0];
                                String spec = (String) saved[1];
                                ViewGroup origView = (ViewGroup) saved[2];
                                views.put(spec, origView);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            } catch (Throwable t) {
                XposedCompat.log(TAG + ": DetailPanelTilesDelegate hook skipped: " + t);
            }

            // 修复 COMPACT 模式下 QSController.getTile("wifi"/"cell") 未查找 CompactQSCardController 导致
            // DetailPanelAnimator.collapse() 拿到内屏未附着 holder、动画失效的问题
            try {
                final Class<?> compactCardCtrlCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.qs.CompactQSCardController");
                final Class<?> qsCtrlCls = cl.loadClass(
                        "miui.systemui.controlcenter.qs.QSController");
                final Field fQsRecords = compactCardCtrlCls.getDeclaredField("qsRecords");
                fQsRecords.setAccessible(true);
                final Method mGetSpec = cl.loadClass(
                        "miui.systemui.controlcenter.panel.main.qs.QSRecord").getMethod("getSpec");
                final java.util.concurrent.atomic.AtomicReference<Object> compactCtrlRef =
                        new java.util.concurrent.atomic.AtomicReference<>();

                XposedCompat.hookAllMethods(compactCardCtrlCls, "onCreate", new XposedCompat.SimpleCallback() {
                    @Override
                    public void after(XposedCompat.HookParam param) {
                        if (param.thisObject != null) {
                            compactCtrlRef.set(param.thisObject);
                        }
                    }
                });

                XposedCompat.hookAllMethods(qsCtrlCls, "getTile", new XposedCompat.SimpleCallback() {
                    @Override
                    public void before(XposedCompat.HookParam param) {
                        if (!sIsCompact || param.args == null || param.args.length == 0
                                || !(param.args[0] instanceof String)) {
                            return;
                        }
                        String spec = (String) param.args[0];
                        Object compactCtrl = compactCtrlRef.get();
                        if (compactCtrl == null) {
                            return;
                        }
                        try {
                            Object listObj = fQsRecords.get(compactCtrl);
                            if (listObj instanceof List) {
                                for (Object rec : (List<?>) listObj) {
                                    if (rec != null && spec.equals(mGetSpec.invoke(rec))) {
                                        param.setResult(rec);
                                        return;
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable t) {
                XposedCompat.log(TAG + ": CompactQSCardController/QSController.getTile hook skipped: " + t);
            }

            // 临时诊断：观测 DetailPanelAnimator.expand() 的 fromView 与 fakeView 状态
            try {
                final Class<?> dpAnimCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.secondary.detail.DetailPanelAnimator");
                final Field fFromView = dpAnimCls.getDeclaredField("fromView");
                final Field fAnimValue = dpAnimCls.getDeclaredField("animValue");
                final Method mGetFakeView = dpAnimCls.getDeclaredMethod("getFakeView");
                fFromView.setAccessible(true);
                fAnimValue.setAccessible(true);
                mGetFakeView.setAccessible(true);
                XposedCompat.hookAllMethods(dpAnimCls, "expand", new XposedCompat.SimpleCallback() {
                    @Override
                    public void after(XposedCompat.HookParam param) {
                        if (!sIsCompact || param.thisObject == null) {
                            return;
                        }
                        try {
                            Object fv = fFromView.get(param.thisObject);
                            Object fake = mGetFakeView.invoke(param.thisObject);
                            Object av = fAnimValue.get(param.thisObject);
                            XposedCompat.log(TAG + ": expand fromView=" + (fv != null ? fv.getClass().getSimpleName() : "null")
                                    + " fakeView=" + (fake != null ? fake.getClass().getSimpleName() : "null")
                                    + " animValue=" + av);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }

            try {
                Class<?> detailAnimCls = cl.loadClass(
                        "miui.systemui.controlcenter.panel.secondary.detail.DetailPanelAnimator");
                final Field fFromView = detailAnimCls.getDeclaredField("fromView");
                fFromView.setAccessible(true);
                XposedCompat.hookAllMethods(detailAnimCls, "checkAndUpdateFromView",
                        new XposedCompat.SimpleCallback() {
                            @Override
                            public void after(XposedCompat.HookParam param) {
                                if (!sIsCompact || param.thisObject == null) {
                                    return;
                                }
                                Object res = param.getResult();
                                if (Boolean.TRUE.equals(res)) {
                                    return;
                                }
                                try {
                                    Object fv = fFromView.get(param.thisObject);
                                    if (fv != null) {
                                        Object itemFrame = fv.getClass().getMethod("getItemFrame").invoke(fv);
                                        if (itemFrame instanceof View && ((View) itemFrame).isAttachedToWindow()) {
                                            param.setResult(Boolean.TRUE);
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        });
            } catch (Throwable ignored) {
            }

            sPluginHooked = true;
            XposedCompat.log(TAG + ": miui.systemui.plugin control center hooks installed");
        } catch (Throwable t) {
            XposedCompat.log(TAG + ": hookPlugin failed: " + t);
        }
    }
}
