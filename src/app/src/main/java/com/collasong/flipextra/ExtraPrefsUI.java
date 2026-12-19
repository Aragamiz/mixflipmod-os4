package com.collasong.flipextra;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 将扩展模块开关（P1 状态栏双击锁屏、P10 微信输入法避让、P5 外屏拨号盘对齐等）
 * 原生注入到 cn.zeldati.mixflipmod 设置界面（cb 配置表 + Compose UI）。
 */
public final class ExtraPrefsUI {

    private static final String TAG = "FlipExtra/PrefsUI";

    public static final String KEY_STATUS_DOUBLE_TAP = "sysui_outer_double_tap_lock";
    public static final String KEY_WETYPE_OUTER_FIT = "wetype_outer_fit_401";
    public static final String KEY_WETYPE_ROT180_FULL = "wetype_rot180_full";
    public static final String KEY_FLIPHOME_WIDGET_GLASS = "fliphome_widget_glass";
    public static final String KEY_FLIPHOME_WIDGET_GLASS_ALPHA = "fliphome_widget_glass_alpha";
    public static final String KEY_FLIPHOME_WIDGET_COLOR_FILL = "fliphome_widget_color_fill";
    public static final String KEY_DIALER_OUTER_FIT = "dialer_outer_fit";
    public static final String KEY_HIDE_OUTER_ANTIMISTAKE = "hide_outer_antimistake_bar";
    public static final String KEY_NETEASE_OUTER_TOP_FIX = "netease_outer_top_fix";
    public static final String KEY_OUTER_XIAOAI_STANDBY = "outer_xiaoai_standby";
    public static final String KEY_HYPER_VIEW_SCALE_FIX = "sysui_hyper_view_scale_rot180_fix";
    public static final String KEY_OUTER_SHELL_LETTERBOX_FIX = "sysui_outer_shell_letterbox_fix";
    public static final String KEY_FLIPHOME_CUSTOM_WIDGETS = "fliphome_custom_widgets";
    public static final String KEY_FLIPHOME_DESKTOP_FOLDERS = "fliphome_desktop_folders";
    public static final String KEY_XIAOAI_OUTER_MEMORY_FIX = "voiceassist_outer_memory_fix";

    private static final int ID_STATUS_LOCK_TITLE   = 0x7f990001;
    private static final int ID_STATUS_LOCK_SUMMARY = 0x7f990002;
    private static final int ID_WETYPE_TITLE        = 0x7f990003;
    private static final int ID_WETYPE_SUMMARY      = 0x7f990004;
    private static final int ID_DIALER_TITLE        = 0x7f990005;
    private static final int ID_DIALER_SUMMARY      = 0x7f990006;
    private static final int ID_WETYPE_ROT180_TITLE = 0x7f990007;
    private static final int ID_WETYPE_ROT180_SUM   = 0x7f990008;
    private static final int ID_WIDGET_GLASS_TITLE  = 0x7f990009;
    private static final int ID_WIDGET_GLASS_SUM    = 0x7f99000a;
    private static final int ID_HIDE_ANTIMISTAKE_TITLE = 0x7f99000b;
    private static final int ID_HIDE_ANTIMISTAKE_SUM   = 0x7f99000c;
    private static final int ID_NETEASE_TOP_TITLE      = 0x7f99000d;
    private static final int ID_NETEASE_TOP_SUM        = 0x7f99000e;
    private static final int ID_WIDGET_COLOR_FILL_TITLE = 0x7f99000f;
    private static final int ID_WIDGET_COLOR_FILL_SUM   = 0x7f990010;
    private static final int ID_WIDGET_GLASS_ALPHA_TITLE = 0x7f990011;
    private static final int ID_GLASS_ALPHA_5            = 0x7f990012;
    private static final int ID_GLASS_ALPHA_15           = 0x7f990013;
    private static final int ID_GLASS_ALPHA_25           = 0x7f990014;
    private static final int ID_GLASS_ALPHA_35           = 0x7f990015;
    private static final int ID_GLASS_ALPHA_50           = 0x7f990016;
    private static final int ID_GLASS_ALPHA_70           = 0x7f990017;
    private static final int ID_GLASS_ALPHA_85           = 0x7f990018;
    private static final int ID_XIAOAI_STANDBY_TITLE     = 0x7f990019;
    private static final int ID_XIAOAI_STANDBY_SUM       = 0x7f99001a;
    private static final int ID_HYPER_VIEW_SCALE_TITLE   = 0x7f99001b;
    private static final int ID_HYPER_VIEW_SCALE_SUM     = 0x7f99001c;
    private static final int ID_SHELL_LETTERBOX_TITLE    = 0x7f99001d;
    private static final int ID_SHELL_LETTERBOX_SUM      = 0x7f99001e;
    private static final int ID_CUSTOM_WIDGETS_TITLE     = 0x7f99001f;
    private static final int ID_CUSTOM_WIDGETS_SUM       = 0x7f990020;
    private static final int ID_DESKTOP_FOLDERS_TITLE    = 0x7f990021;
    private static final int ID_DESKTOP_FOLDERS_SUM      = 0x7f990022;
    private static final int ID_XIAOAI_MEMORY_TITLE      = 0x7f990023;
    private static final int ID_XIAOAI_MEMORY_SUM        = 0x7f990024;

    private static final Map<Integer, String> STRINGS = new HashMap<>();
    private static final String[] DEFAULT_TRUE_KEYS = {
            KEY_STATUS_DOUBLE_TAP,
            KEY_WETYPE_OUTER_FIT,
            KEY_WETYPE_ROT180_FULL,
            KEY_FLIPHOME_WIDGET_GLASS,
            KEY_FLIPHOME_WIDGET_COLOR_FILL,
            KEY_DIALER_OUTER_FIT,
            KEY_HIDE_OUTER_ANTIMISTAKE,
            KEY_NETEASE_OUTER_TOP_FIX,
            KEY_OUTER_XIAOAI_STANDBY,
            KEY_HYPER_VIEW_SCALE_FIX,
            KEY_OUTER_SHELL_LETTERBOX_FIX,
            KEY_FLIPHOME_CUSTOM_WIDGETS,
            KEY_FLIPHOME_DESKTOP_FOLDERS,
            KEY_XIAOAI_OUTER_MEMORY_FIX
    };

    public static final String VIRTUAL_PKG_DESKTOP_FOLDER = "外屏桌面文件夹";
    public static final String VIRTUAL_PKG_WIDGET_FOLDER  = "外屏小部件文件夹";

    private static volatile boolean sInjected = false;
    private static volatile boolean sDefaultsChecked = false;
    private static volatile WeakReference<Activity> sMainActRef;
    private static volatile Context sAppContext;
    private static volatile SharedPreferences sRemotePrefs;
    private static volatile Object sDesktopFolderVector;
    private static volatile Object sWidgetFolderVector;

    public static SharedPreferences getRemotePrefs() {
        return sRemotePrefs;
    }

    static {
        STRINGS.put(ID_STATUS_LOCK_TITLE, "外屏状态栏双击锁屏");
        STRINGS.put(ID_STATUS_LOCK_SUMMARY, "双击外屏顶部状态栏息屏（由扩展模块接管）");
        STRINGS.put(ID_WETYPE_TITLE, "微信输入法 4.0.1+ 外屏避让");
        STRINGS.put(ID_WETYPE_SUMMARY, "兼容外屏比例模式，自动收拢至 810px 安全区避让镜头");
        STRINGS.put(ID_WETYPE_ROT180_TITLE, "微信输入法倒置（摄像头朝上）全宽");
        STRINGS.put(ID_WETYPE_ROT180_SUM, "外屏倒置持握时放开 1208px 底部全宽输入体验");
        STRINGS.put(ID_WIDGET_GLASS_TITLE, "外屏小部件常态柔光玻璃");
        STRINGS.put(ID_WIDGET_GLASS_SUM, "桌面及打开应用侧边常驻小部件保持透明柔光玻璃质感");
        STRINGS.put(ID_DIALER_TITLE, "外屏拨号盘布局对齐内屏");
        STRINGS.put(ID_DIALER_SUMMARY, "居中铺满 12 键网格并自动避让顶部通话标题栏");
        STRINGS.put(ID_HIDE_ANTIMISTAKE_TITLE, "外屏真全屏（隐藏底部灰白防误触条）");
        STRINGS.put(ID_HIDE_ANTIMISTAKE_SUM, "隐藏外屏底部 32px 系统防误触遮罩，消除应用与输入法底部留边（更新后需重启）");
        STRINGS.put(ID_NETEASE_TOP_TITLE, "网易云外屏界面下移修正");
        STRINGS.put(ID_NETEASE_TOP_SUM, "阻止外屏焦点触发窗口异常向下滚动，消除顶部黑边、双重留白及底部导航栏被顶出屏幕");
        STRINGS.put(ID_WIDGET_COLOR_FILL_TITLE, "未补色应用侧边智能补色");
        STRINGS.put(ID_WIDGET_COLOR_FILL_SUM, "针对 LSPosed 等透明导航栏应用未补白边的情况，自动抬高小部件浅色磨砂托底保证文字清晰");
        STRINGS.put(ID_WIDGET_GLASS_ALPHA_TITLE, "玻璃通透度调节");
        STRINGS.put(ID_GLASS_ALPHA_5, "5% 极清透明");
        STRINGS.put(ID_GLASS_ALPHA_15, "15% 轻透玻璃（推荐）");
        STRINGS.put(ID_GLASS_ALPHA_25, "25% 柔和微磨砂");
        STRINGS.put(ID_GLASS_ALPHA_35, "35% 清晰磨砂白");
        STRINGS.put(ID_GLASS_ALPHA_50, "50% 浓雾磨砂");
        STRINGS.put(ID_GLASS_ALPHA_70, "70% 高对比浅白");
        STRINGS.put(ID_GLASS_ALPHA_85, "85% 近似纯白");
        STRINGS.put(ID_XIAOAI_STANDBY_TITLE, "合盖外屏唤醒小爱直达陪伴模式");
        STRINGS.put(ID_XIAOAI_STANDBY_SUM, "合盖态长按电源键等快捷方式唤醒超级小爱时，直接进入 Standby 实时语音陪伴（更新后需重启）");
        STRINGS.put(ID_HYPER_VIEW_SCALE_TITLE, "外屏倒置应用卡片动画修正");
        STRINGS.put(ID_HYPER_VIEW_SCALE_SUM, "修复摄像头朝上时小红书、B 站等「哪里点开哪里返回」动画错位偏移（无需额外勾选第三方应用）");
        STRINGS.put(ID_SHELL_LETTERBOX_TITLE, "外屏侧边补色防黑屏闪白");
        STRINGS.put(ID_SHELL_LETTERBOX_SUM, "阻止 WMShell 在外屏误叠加纯黑 ShellLetterbox 盖住原厂补色，修复激活输入法/弹窗时小部件闪白屏与侧边变黑");
        STRINGS.put(ID_CUSTOM_WIDGETS_TITLE, "外屏自定义小部件（文件夹等）");
        STRINGS.put(ID_CUSTOM_WIDGETS_SUM, "在外屏小部件设置中新增仿内屏大文件夹卡片（与系统音乐/日历小部件同款柔光玻璃质感）");
        STRINGS.put(ID_DESKTOP_FOLDERS_TITLE, "外屏桌面文件夹（3 列布局）");
        STRINGS.put(ID_DESKTOP_FOLDERS_SUM, "在外屏横向 3 图标桌面中支持文件夹折叠与仿内屏 3 列毛玻璃展开弹层");
        STRINGS.put(ID_XIAOAI_MEMORY_TITLE, "外屏解除小爱记忆限制");
        STRINGS.put(ID_XIAOAI_MEMORY_SUM, "外屏触发小红书等收藏自动同步/AI键/三指上滑记忆时，不再上报 Phone_Simple 简化模式（需勾选超级小爱作用域并重启小爱）");
        STRINGS.put(0x7f090067, "MixFlipMod 派生版：外屏布局、输入法与音乐适配\n由collasong修改定制os4相关内容");
    }

    private ExtraPrefsUI() {
    }

    public static void onMainActivityCreate(Activity act) {
        if (act == null) {
            return;
        }
        sMainActRef = new WeakReference<>(act);
        try {
            sAppContext = act.getApplicationContext();
        } catch (Throwable ignored) {
        }
        try {
            wrapActivityResources(act);
        } catch (Throwable t) {
            Log.w(TAG, "wrapActivityResources failed", t);
        }
        try {
            injectIntoCb(act.getClassLoader());
        } catch (Throwable t) {
            Log.w(TAG, "injectIntoCb failed", t);
        }
    }

    /** 由 DexPatcher 注入到 c0.i(Object)：让两个虚拟一级菜单通过已安装应用检查 */
    public static Boolean checkVirtualMenu(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            if ("bb".equals(obj.getClass().getName())) {
                Field f = obj.getClass().getDeclaredField("a");
                f.setAccessible(true);
                Object pkg = f.get(obj);
                if (VIRTUAL_PKG_DESKTOP_FOLDER.equals(pkg) || VIRTUAL_PKG_WIDGET_FOLDER.equals(pkg)) {
                    return Boolean.TRUE;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 由 DexPatcher 注入到 r7.a()：直接拦截虚拟一级菜单点击，不切换 FlipMod 内部路由，返回键永不误退 */
    public static Object tryHandleVirtualMenuClick(Object r7Obj) {
        if (r7Obj == null) {
            return null;
        }
        try {
            Field dField = r7Obj.getClass().getField("d");
            if (dField.getInt(r7Obj) != 13) {
                return null;
            }
            Field eField = r7Obj.getClass().getField("e");
            Object qmObj = eField.get(r7Obj);
            if (qmObj == null) {
                return null;
            }
            Field bbField = qmObj.getClass().getField("a");
            Object bbObj = bbField.get(qmObj);
            if (bbObj == null) {
                return null;
            }
            Field pkgField = bbObj.getClass().getDeclaredField("a");
            pkgField.setAccessible(true);
            Object pkg = pkgField.get(bbObj);
            final boolean isDesktop = VIRTUAL_PKG_DESKTOP_FOLDER.equals(pkg);
            final boolean isWidget = VIRTUAL_PKG_WIDGET_FOLDER.equals(pkg);
            if (!isDesktop && !isWidget) {
                return null;
            }
            Activity act = sMainActRef != null ? sMainActRef.get() : null;
            if (act != null && !act.isFinishing()) {
                act.runOnUiThread(() -> {
                    if (isWidget) {
                        FlipFolderManagerUI.openWidgetFolderPage(act);
                    } else {
                        FlipFolderManagerUI.openDesktopFoldersPage(act);
                    }
                });
            }
            Class<?> gs1Cls = r7Obj.getClass().getClassLoader().loadClass("gs1");
            return gs1Cls.getField("a").get(null);
        } catch (Throwable t) {
            Log.w(TAG, "tryHandleVirtualMenuClick failed", t);
            return null;
        }
    }

    /** 由 DexPatcher 注入到 mc0.e()：为两个虚拟一级菜单绘制原生 Miuix 矢量图标与副标题 */
    public static boolean tryRenderVirtualMenuRow(String str, Object n40Obj, Object u50Obj, int i2) {
        final boolean isDesktop = VIRTUAL_PKG_DESKTOP_FOLDER.equals(str);
        final boolean isWidget = VIRTUAL_PKG_WIDGET_FOLDER.equals(str);
        if (!isDesktop && !isWidget) {
            return false;
        }
        try {
            ClassLoader cl = u50Obj.getClass().getClassLoader();
            Object vectorIcon = isDesktop ? getOrCreateDesktopFolderVector(cl) : getOrCreateWidgetFolderVector(cl);
            if (vectorIcon == null) {
                return false;
            }
            String subtitle = isDesktop
                    ? "自定义外屏 3 列桌面文件夹（1×1 ~ 3×3 全尺寸）"
                    : "自定义外屏 5+4 柔光玻璃文件夹小部件";
            Class<?> mc0Cls = cl.loadClass("mc0");
            Class<?> w80Cls = cl.loadClass("w80");
            Class<?> n40Cls = cl.loadClass("n40");
            Class<?> u50Cls = cl.loadClass("u50");
            java.lang.reflect.Method fMethod = mc0Cls.getMethod(
                    "f", String.class, String.class, w80Cls, n40Cls, u50Cls, int.class);
            fMethod.invoke(null, str, subtitle, vectorIcon, n40Obj, u50Obj, 0);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "tryRenderVirtualMenuRow failed", t);
            return false;
        }
    }

    private static Object getOrCreateDesktopFolderVector(ClassLoader cl) {
        if (sDesktopFolderVector != null) return sDesktopFolderVector;
        try {
            // Material Filled Folder 24x24: M10,4 H4 C2.9,4 2,4.9 2,6 V18 C2,19.1 2.9,20 4,20 H20 C21.1,20 22,19.1 22,18 V8 C22,6.9 21.1,6 20,6 H12 L10,4 Z
            Object ju1 = newJu1(cl);
            callJu1(ju1, "r", 10f, 4f);
            callJu1(ju1, "p", 4f, 4f);
            callJu1(ju1, "p", 2f, 6f);
            callJu1(ju1, "p", 2f, 18f);
            callJu1(ju1, "p", 4f, 20f);
            callJu1(ju1, "p", 20f, 20f);
            callJu1(ju1, "p", 22f, 18f);
            callJu1(ju1, "p", 22f, 8f);
            callJu1(ju1, "p", 20f, 6f);
            callJu1(ju1, "p", 12f, 6f);
            callJu1(ju1, "h");
            sDesktopFolderVector = buildVectorFromJu1(cl, "Filled.DesktopFolder", ju1);
        } catch (Throwable t) {
            Log.w(TAG, "build desktop folder vector failed", t);
        }
        return sDesktopFolderVector;
    }

    private static Object getOrCreateWidgetFolderVector(ClassLoader cl) {
        if (sWidgetFolderVector != null) return sWidgetFolderVector;
        try {
            // 2x2 Rounded Grid Widget Icon 24x24
            Object ju1 = newJu1(cl);
            // top-left
            addRectPath(ju1, 3f, 3f, 11f, 11f);
            // top-right
            addRectPath(ju1, 13f, 3f, 21f, 11f);
            // bottom-left
            addRectPath(ju1, 3f, 13f, 11f, 21f);
            // bottom-right (2x2 mini dots)
            addRectPath(ju1, 13f, 13f, 16.5f, 16.5f);
            addRectPath(ju1, 17.5f, 13f, 21f, 16.5f);
            addRectPath(ju1, 13f, 17.5f, 16.5f, 21f);
            addRectPath(ju1, 17.5f, 17.5f, 21f, 21f);
            sWidgetFolderVector = buildVectorFromJu1(cl, "Filled.WidgetFolder", ju1);
        } catch (Throwable t) {
            Log.w(TAG, "build widget folder vector failed", t);
        }
        return sWidgetFolderVector;
    }

    private static void addRectPath(Object ju1, float l, float t, float r, float b) throws Exception {
        callJu1(ju1, "r", l, t);
        callJu1(ju1, "p", r, t);
        callJu1(ju1, "p", r, b);
        callJu1(ju1, "p", l, b);
        callJu1(ju1, "h");
    }

    private static Object newJu1(ClassLoader cl) throws Exception {
        Class<?> ju1Cls = cl.loadClass("ju1");
        Constructor<?> c = ju1Cls.getConstructor(int.class);
        return c.newInstance(19);
    }

    private static void callJu1(Object ju1, String name, float... args) throws Exception {
        if (args.length == 0) {
            ju1.getClass().getMethod(name).invoke(ju1);
        } else if (args.length == 2) {
            ju1.getClass().getMethod(name, float.class, float.class).invoke(ju1, args[0], args[1]);
        }
    }

    private static Object buildVectorFromJu1(ClassLoader cl, String name, Object ju1) throws Exception {
        Class<?> v80Cls = cl.loadClass("v80");
        Class<?> mg1Cls = cl.loadClass("mg1");
        Class<?> hiCls = cl.loadClass("hi");
        long colorVal = hiCls.getField("b").getLong(null);
        Object mg1 = mg1Cls.getConstructor(long.class).newInstance(colorVal);
        Constructor<?> v80Ctor = v80Cls.getConstructor(
                String.class, float.class, float.class, float.class, float.class,
                long.class, int.class, boolean.class, int.class);
        Object v80 = v80Ctor.newInstance(name, 24f, 24f, 24f, 24f, 0L, 0, false, 96);
        Object pathNodes = ju1.getClass().getField("e").get(ju1);
        for (java.lang.reflect.Method m : v80Cls.getMethods()) {
            if ("a".equals(m.getName()) && m.getParameterTypes().length == 14) {
                m.invoke(v80, pathNodes, 0, "", mg1, 1.0f, null, 1.0f, 1.0f, 0, 2, 1.0f, 0.0f, 1.0f, 0.0f);
                break;
            }
        }
        return v80Cls.getMethod("d").invoke(v80);
    }

    /**
     * 过滤掉未安装的应用包名，防止 vg1.j 向 LSPosed 请求不存在的作用域而弹出异常通知。
     */
    public static List<String> filterScopePackages(List<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) {
            return pkgs;
        }
        Context ctx = sAppContext;
        if (ctx == null && sMainActRef != null) {
            ctx = sMainActRef.get();
        }
        if (ctx == null) {
            return pkgs;
        }
        PackageManager pm = ctx.getPackageManager();
        if (pm == null) {
            return pkgs;
        }
        List<String> out = new ArrayList<>(pkgs.size());
        for (String pkg : pkgs) {
            if (pkg == null || pkg.isEmpty()) {
                continue;
            }
            if ("system".equals(pkg) || "android".equals(pkg)) {
                out.add(pkg);
                continue;
            }
            try {
                pm.getPackageInfo(pkg, 0);
                out.add(pkg);
            } catch (PackageManager.NameNotFoundException ignored) {
                Log.i(TAG, "skip uninstalled scope request: " + pkg);
            } catch (Throwable t) {
                out.add(pkg);
            }
        }
        return out;
    }

    public static void ensureDefaults(SharedPreferences sp) {
        if (sp != null) {
            sRemotePrefs = sp;
        }
        if (sDefaultsChecked || sp == null) {
            return;
        }
        sDefaultsChecked = true;
        try {
            SharedPreferences.Editor ed = null;
            if (sp.contains("restore_sogou_once_v1")) {
                ed = sp.edit();
                ed.remove("restore_sogou_once_v1");
                ed.putBoolean(KEY_WETYPE_OUTER_FIT, true);
            }
            if (sp.getBoolean("widget_import", false)) {
                ed = sp.edit();
                ed.putBoolean("widget_import", false);
            }
            for (String key : DEFAULT_TRUE_KEYS) {
                if (!sp.contains(key)) {
                    if (ed == null) {
                        ed = sp.edit();
                    }
                    ed.putBoolean(key, true);
                }
            }
            if (!sp.contains(KEY_FLIPHOME_WIDGET_GLASS_ALPHA)) {
                if (ed == null) {
                    ed = sp.edit();
                }
                ed.putInt(KEY_FLIPHOME_WIDGET_GLASS_ALPHA, 15);
            }
            if (ed != null) {
                ed.apply();
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureDefaults failed", t);
        }
    }

    private static void wrapActivityResources(Activity act) {
        Resources orig = act.getResources();
        if (orig instanceof ExtraResources) {
            return;
        }
        Resources wrapped = new ExtraResources(orig);
        setFieldInHierarchy(act, ContextWrapper.class, "mResources", wrapped);
        setFieldInHierarchy(act, android.view.ContextThemeWrapper.class, "mResources", wrapped);
        Context base = act.getBaseContext();
        if (base != null) {
            setFieldInHierarchy(base, base.getClass(), "mResources", wrapped);
        }
    }

    private static void setFieldInHierarchy(Object target, Class<?> startCls, String fieldName, Object val) {
        Class<?> c = startCls;
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(target, val);
                return;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static synchronized void injectIntoCb(ClassLoader cl) throws Exception {
        if (sInjected) {
            return;
        }
        Class<?> cbCls = cl.loadClass("cb");
        Class<?> bbCls = cl.loadClass("bb");
        Class<?> k21Cls = cl.loadClass("k21");
        Class<?> qmCls = cl.loadClass("qm");
        Class<?> pmCls = cl.loadClass("pm");

        Constructor<?> k21Ctor = k21Cls.getDeclaredConstructor(
                String.class, int.class, Integer.class, List.class, int.class);
        k21Ctor.setAccessible(true);

        Field bbPkgField = bbCls.getDeclaredField("a");
        Field bbPrefsField = bbCls.getDeclaredField("b");
        bbPkgField.setAccessible(true);
        bbPrefsField.setAccessible(true);

        Constructor<?> qmCtor = qmCls.getDeclaredConstructor(bbCls);
        qmCtor.setAccessible(true);

        // 0. android (系统框架) 分组追加：外屏真全屏 + 合盖外屏唤醒小爱直达陪伴模式
        Object androidBb = cbCls.getDeclaredField("b").get(null);
        appendSwitch(androidBb, bbPrefsField,
                k21Ctor.newInstance(KEY_HIDE_OUTER_ANTIMISTAKE, ID_HIDE_ANTIMISTAKE_TITLE,
                        Integer.valueOf(ID_HIDE_ANTIMISTAKE_SUM), null, 24));
        appendSwitch(androidBb, bbPrefsField,
                k21Ctor.newInstance(KEY_OUTER_XIAOAI_STANDBY, ID_XIAOAI_STANDBY_TITLE,
                        Integer.valueOf(ID_XIAOAI_STANDBY_SUM), null, 24));

        // 1. com.android.systemui 分组追加：外屏状态栏双击锁屏 + 外屏倒置应用卡片动画修正 + 外屏侧边补色防黑屏闪白
        Object sysuiBb = cbCls.getDeclaredField("c").get(null);
        appendSwitch(sysuiBb, bbPrefsField,
                k21Ctor.newInstance(KEY_STATUS_DOUBLE_TAP, ID_STATUS_LOCK_TITLE,
                        Integer.valueOf(ID_STATUS_LOCK_SUMMARY), null, 24));
        appendSwitch(sysuiBb, bbPrefsField,
                k21Ctor.newInstance(KEY_HYPER_VIEW_SCALE_FIX, ID_HYPER_VIEW_SCALE_TITLE,
                        Integer.valueOf(ID_HYPER_VIEW_SCALE_SUM), null, 24));
        appendSwitch(sysuiBb, bbPrefsField,
                k21Ctor.newInstance(KEY_OUTER_SHELL_LETTERBOX_FIX, ID_SHELL_LETTERBOX_TITLE,
                        Integer.valueOf(ID_SHELL_LETTERBOX_SUM), null, 24));

        // 2. com.tencent.wetype 分组：移除原版旧款外屏缩放开关（wechat_ime_fit，不兼容 4.0.1+），追加 4.0.1+ 外屏避让 + 倒置全宽
        Object wetypeBb = cbCls.getDeclaredField("g").get(null);
        removeSwitchesByKey(wetypeBb, bbPrefsField, "wechat_ime_fit");
        appendSwitch(wetypeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_WETYPE_OUTER_FIT, ID_WETYPE_TITLE,
                        Integer.valueOf(ID_WETYPE_SUMMARY), null, 24));
        appendSwitch(wetypeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_WETYPE_ROT180_FULL, ID_WETYPE_ROT180_TITLE,
                        Integer.valueOf(ID_WETYPE_ROT180_SUM), null, 24));

        // 3. com.miui.fliphome 分组：移除三合一对齐与第三方小部件导入，追加外屏小部件常态柔光玻璃 + 通透度选择 + 侧边智能补色
        Object fliphomeBb = cbCls.getDeclaredField("d").get(null);
        removeSwitchesByKey(fliphomeBb, bbPrefsField, "trio_text_alignment", "widget_import");
        appendSwitch(fliphomeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_FLIPHOME_WIDGET_GLASS, ID_WIDGET_GLASS_TITLE,
                        Integer.valueOf(ID_WIDGET_GLASS_SUM), null, 24));
        Object alphaSelect = buildGlassAlphaSelect(cl);
        if (alphaSelect != null) {
            appendSwitch(fliphomeBb, bbPrefsField, alphaSelect);
        }
        appendSwitch(fliphomeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_FLIPHOME_WIDGET_COLOR_FILL, ID_WIDGET_COLOR_FILL_TITLE,
                        Integer.valueOf(ID_WIDGET_COLOR_FILL_SUM), null, 24));
        appendSwitch(fliphomeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_FLIPHOME_CUSTOM_WIDGETS, ID_CUSTOM_WIDGETS_TITLE,
                        Integer.valueOf(ID_CUSTOM_WIDGETS_SUM), null, 24));
        appendSwitch(fliphomeBb, bbPrefsField,
                k21Ctor.newInstance(KEY_FLIPHOME_DESKTOP_FOLDERS, ID_DESKTOP_FOLDERS_TITLE,
                        Integer.valueOf(ID_DESKTOP_FOLDERS_SUM), null, 24));

        // 3.5. com.netease.cloudmusic 分组追加：网易云倒置顶部留白修正
        Object neteaseBb = cbCls.getDeclaredField("h").get(null);
        appendSwitch(neteaseBb, bbPrefsField,
                k21Ctor.newInstance(KEY_NETEASE_OUTER_TOP_FIX, ID_NETEASE_TOP_TITLE,
                        Integer.valueOf(ID_NETEASE_TOP_SUM), null, 24));

        // 4. 新增 com.android.contacts 分组：外屏拨号盘布局对齐内屏
        Object contactsBb = allocateInstance(bbCls);
        bbPkgField.set(contactsBb, "com.android.contacts");
        List<Object> contactsList = new ArrayList<>();
        contactsList.add(k21Ctor.newInstance(KEY_DIALER_OUTER_FIT, ID_DIALER_TITLE,
                Integer.valueOf(ID_DIALER_SUMMARY), null, 24));
        bbPrefsField.set(contactsBb, contactsList);

        // 4.1 新增 com.miui.voiceassist 分组：外屏解除小爱记忆限制
        Object voiceassistBb = allocateInstance(bbCls);
        bbPkgField.set(voiceassistBb, "com.miui.voiceassist");
        List<Object> voiceassistList = new ArrayList<>();
        voiceassistList.add(k21Ctor.newInstance(KEY_XIAOAI_OUTER_MEMORY_FIX, ID_XIAOAI_MEMORY_TITLE,
                Integer.valueOf(ID_XIAOAI_MEMORY_SUM), null, 24));
        bbPrefsField.set(voiceassistBb, voiceassistList);

        Field cbIField = cbCls.getDeclaredField("i");
        cbIField.setAccessible(true);
        List<Object> iList = new ArrayList<>((List<Object>) cbIField.get(null));
        Object paBb = cbCls.getDeclaredField("e").get(null);
        Field qmBbField = null;
        for (Field f : qmCls.getDeclaredFields()) {
            if (f.getType() == bbCls) {
                f.setAccessible(true);
                qmBbField = f;
                break;
            }
        }
        List<Object> removedGalleryBbs = new ArrayList<>();
        for (int idx = iList.size() - 1; idx >= 0; idx--) {
            Object item = iList.get(idx);
            if (pmCls.isInstance(item)) {
                for (Field f : pmCls.getDeclaredFields()) {
                    if (List.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Object listObj = f.get(item);
                        if (listObj instanceof List) {
                            List<Object> sub = new ArrayList<>((List<Object>) listObj);
                            for (int j = sub.size() - 1; j >= 0; j--) {
                                Object bObj = sub.get(j);
                                if (bObj != null && bbCls.isInstance(bObj)
                                        && "com.miui.gallery".equals(bbPkgField.get(bObj))) {
                                    removedGalleryBbs.add(bObj);
                                    sub.remove(j);
                                }
                            }
                            f.set(item, sub);
                        }
                    }
                }
            } else if (qmBbField != null && qmCls.isInstance(item)
                    && qmBbField.get(item) == paBb) {
                iList.remove(idx);
            }
        }
        try {
            Field cbAField = cbCls.getDeclaredField("a");
            cbAField.setAccessible(true);
            List<String> aOrig = (List<String>) cbAField.get(null);
            if (aOrig != null && aOrig.contains("com.miui.gallery")) {
                List<String> aCopy = new ArrayList<>(aOrig);
                aCopy.remove("com.miui.gallery");
                cbAField.set(null, aCopy);
            }
        } catch (Throwable ignored) {
        }
        // 4.5. 新增两个与外屏桌面/网易云同级的一级菜单：外屏桌面文件夹 & 外屏小部件文件夹
        Object desktopFolderBb = allocateInstance(bbCls);
        bbPkgField.set(desktopFolderBb, VIRTUAL_PKG_DESKTOP_FOLDER);
        bbPrefsField.set(desktopFolderBb, new ArrayList<>());

        Object widgetFolderBb = allocateInstance(bbCls);
        bbPkgField.set(widgetFolderBb, VIRTUAL_PKG_WIDGET_FOLDER);
        bbPrefsField.set(widgetFolderBb, new ArrayList<>());

        // 插入到 com.miui.fliphome 后面，位置顺手且与外屏桌面同级
        int fliphomeIdx = -1;
        for (int idx = 0; idx < iList.size(); idx++) {
            Object item = iList.get(idx);
            if (qmBbField != null && qmCls.isInstance(item) && qmBbField.get(item) == fliphomeBb) {
                fliphomeIdx = idx;
                break;
            }
        }
        Object desktopQm = qmCtor.newInstance(desktopFolderBb);
        Object widgetQm = qmCtor.newInstance(widgetFolderBb);
        if (fliphomeIdx >= 0) {
            iList.add(fliphomeIdx + 1, desktopQm);
            iList.add(fliphomeIdx + 2, widgetQm);
        } else {
            iList.add(desktopQm);
            iList.add(widgetQm);
        }

        iList.add(qmCtor.newInstance(contactsBb));
        iList.add(qmCtor.newInstance(voiceassistBb));
        cbIField.set(null, iList);

        Field cbJField = cbCls.getDeclaredField("j");
        cbJField.setAccessible(true);
        List<Object> jList = (List<Object>) cbJField.get(null);
        jList.remove(paBb);
        jList.removeAll(removedGalleryBbs);
        jList.add(desktopFolderBb);
        jList.add(widgetFolderBb);
        jList.add(contactsBb);
        jList.add(voiceassistBb);

        sInjected = true;
        Log.i(TAG, "injected extra switches & removed gallery/personalassistant");
    }

    private static Object allocateInstance(Class<?> cls) throws Exception {
        try {
            Constructor<?> c = cls.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (NoSuchMethodException ignored) {
        }
        Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeCls.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        return unsafeCls.getMethod("allocateInstance", Class.class).invoke(unsafe, cls);
    }

    @SuppressWarnings("unchecked")
    private static void removeSwitchesByKey(Object bbObj, Field bbPrefsField, String... keysToRemove) throws Exception {
        List<Object> orig = (List<Object>) bbPrefsField.get(bbObj);
        if (orig == null) {
            return;
        }
        List<Object> copy = new ArrayList<>();
        for (Object item : orig) {
            if (item == null) {
                continue;
            }
            String key = null;
            try {
                Field aField = item.getClass().getField("a");
                Object val = aField.get(item);
                if (val instanceof String) {
                    key = (String) val;
                }
            } catch (Throwable ignored) {
            }
            boolean remove = false;
            if (key != null) {
                for (String k : keysToRemove) {
                    if (k.equals(key)) {
                        remove = true;
                        break;
                    }
                }
            }
            if (!remove) {
                copy.add(item);
            }
        }
        bbPrefsField.set(bbObj, copy);
    }

    @SuppressWarnings("unchecked")
    private static void appendSwitch(Object bbObj, Field bbPrefsField, Object k21Obj) throws Exception {
        String newKey = extractSwitchKey(k21Obj);
        if (newKey != null) {
            removeSwitchesByKey(bbObj, bbPrefsField, newKey);
        }
        List<Object> orig = (List<Object>) bbPrefsField.get(bbObj);
        List<Object> copy = orig != null ? new ArrayList<>(orig) : new ArrayList<>();
        copy.add(k21Obj);
        bbPrefsField.set(bbObj, copy);
    }

    private static Object buildGlassAlphaSelect(ClassLoader cl) {
        try {
            Class<?> j21Cls = cl.loadClass("j21");
            Class<?> h21Cls = cl.loadClass("h21");
            Class<?> sv0Cls = cl.loadClass("sv0");
            Class<?> uv0Cls = cl.loadClass("uv0");
            Constructor<?> sv0Ctor = sv0Cls.getDeclaredConstructor(int.class);
            Constructor<?> j21Ctor = j21Cls.getDeclaredConstructor(
                    String.class, int.class, uv0Cls, List.class, int.class);
            sv0Ctor.setAccessible(true);
            j21Ctor.setAccessible(true);
            Field h21Val = h21Cls.getDeclaredField("a");
            Field h21Label = h21Cls.getDeclaredField("b");
            h21Val.setAccessible(true);
            h21Label.setAccessible(true);

            int[] values = {5, 15, 25, 35, 50, 70, 85};
            int[] labels = {
                    ID_GLASS_ALPHA_5, ID_GLASS_ALPHA_15, ID_GLASS_ALPHA_25,
                    ID_GLASS_ALPHA_35, ID_GLASS_ALPHA_50, ID_GLASS_ALPHA_70, ID_GLASS_ALPHA_85
            };
            List<Object> opts = new ArrayList<>(values.length);
            for (int i = 0; i < values.length; i++) {
                Object opt = allocateInstance(h21Cls);
                h21Val.set(opt, sv0Ctor.newInstance(values[i]));
                h21Label.setInt(opt, labels[i]);
                opts.add(opt);
            }
            return j21Ctor.newInstance(
                    KEY_FLIPHOME_WIDGET_GLASS_ALPHA,
                    ID_WIDGET_GLASS_ALPHA_TITLE,
                    sv0Ctor.newInstance(15),
                    opts,
                    36);
        } catch (Throwable t) {
            Log.w(TAG, "buildGlassAlphaSelect failed", t);
            return null;
        }
    }

    private static String extractSwitchKey(Object item) {
        if (item == null) {
            return null;
        }
        try {
            Object val = item.getClass().getField("a").get(item);
            return val instanceof String ? (String) val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static final class ExtraResources extends Resources {
        private final Resources mBase;

        ExtraResources(Resources base) {
            super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
            mBase = base;
        }

        @Override
        public String getString(int id) throws NotFoundException {
            String custom = STRINGS.get(id);
            if (custom != null) {
                return custom;
            }
            return mBase.getString(id);
        }

        @Override
        public String getString(int id, Object... formatArgs) throws NotFoundException {
            String custom = STRINGS.get(id);
            if (custom != null) {
                return String.format(custom, formatArgs);
            }
            return mBase.getString(id, formatArgs);
        }

        @Override
        public CharSequence getText(int id) throws NotFoundException {
            String custom = STRINGS.get(id);
            if (custom != null) {
                return custom;
            }
            return mBase.getText(id);
        }

        @Override
        public CharSequence getText(int id, CharSequence def) {
            String custom = STRINGS.get(id);
            if (custom != null) {
                return custom;
            }
            return mBase.getText(id, def);
        }
    }
}
