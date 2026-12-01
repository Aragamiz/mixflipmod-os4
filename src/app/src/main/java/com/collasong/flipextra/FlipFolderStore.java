package com.collasong.flipextra;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 外屏文件夹共享数据模型与持久化：
 * - 统一读写 SharedPreferences("mixflipmod")（FlipMod App 写入，FlipHome 通过广播 + XposedCompat 实时同步）
 * - 小部件文件夹：固定上限 9 个（5 直达 + 右下角 2×2 微缩 4 个）
 * - 桌面文件夹：支持 1..3 列 × 1..3 行全部尺寸档位 + 拖动换位锚点持久化
 */
public final class FlipFolderStore {

    private static final String TAG = "FlipExtra/FolderStore";

    public static final String PREF_NAME = "mixflipmod";
    public static final String PREF_KEY_WIDGET_FOLDER = "flipextra_widget_folder_v1";
    public static final String PREF_KEY_DESKTOP_FOLDERS = "flipextra_desktop_folders_v1";
    public static final String PREF_KEY_WIDGET_FOLDER_TS = "flipextra_widget_folder_ts";
    public static final String PREF_KEY_DESKTOP_FOLDERS_TS = "flipextra_desktop_folders_ts";
    public static final String PREF_KEY_SIDE_AUTO_FILL = "flipextra_side_auto_fill";

    public static final String ACTION_FOLDERS_CHANGED = "com.collasong.flipextra.ACTION_FOLDERS_CHANGED";
    public static final String ACTION_OUTER_DESKTOP_PKGS = "com.collasong.flipextra.ACTION_OUTER_DESKTOP_PKGS";
    public static final String ACTION_REQUEST_OUTER_PKGS = "com.collasong.flipextra.ACTION_REQUEST_OUTER_PKGS";
    public static final String EXTRA_WIDGET_JSON = "widget_json";
    public static final String EXTRA_DESKTOP_JSON = "desktop_json";
    public static final String EXTRA_WIDGET_TS = "widget_ts";
    public static final String EXTRA_DESKTOP_TS = "desktop_ts";
    public static final String EXTRA_SIDE_AUTO_FILL = "side_auto_fill";
    public static final String EXTRA_OUTER_PKGS = "outer_pkgs";

    public static final String WIDGET_TYPE_FOLDER = "flipextra_folder";
    public static final String DESKTOP_FOLDER_PKG_PREFIX = "com.collasong.flipextra.folder.";

    public static final int MAX_WIDGET_APPS = 9; // 固定 5 直达 + 4 微缩

    private static volatile Set<String> sCachedOuterDesktopPkgs = new LinkedHashSet<>();

    private static final List<String> DEFAULT_WIDGET_CANDIDATES = Arrays.asList(
            "com.tencent.mm",
            "com.eg.android.AlipayGphone",
            "com.netease.cloudmusic",
            "com.autonavi.minimap",
            "tv.danmaku.bili",
            "com.xingin.xhs",
            "com.tencent.mobileqq",
            "com.ss.android.ugc.aweme",
            "com.sankuai.meituan"
    );

    private static volatile String sCachedWidgetJson;
    private static volatile String sCachedDesktopJson;
    private static volatile List<FolderItem> sParsedDesktopFolders;
    private static volatile java.util.Map<String, FolderItem> sDesktopFolderById;
    private static volatile Boolean sCachedSideAutoFill;
    private static volatile boolean sMirrorUnavailableAtLoad = false;
    private static final android.util.LruCache<String, Drawable> sIconCache =
            new android.util.LruCache<>(96);
    private static final android.util.LruCache<String, String> sLabelCache =
            new android.util.LruCache<>(128);

    private FlipFolderStore() {
    }

    public static final class FolderItem {
        public String id;
        public String name;
        public int colSpan = 1;     // 1..3
        public int rowSpan = 1;     // 1..3
        public int sizeRev = 0;     // FlipMod 侧显式改尺寸时递增，避免编辑其他项时冲掉外屏手调尺寸
        public int anchorIndex = -1; // 桌面期望排序位（-1 表示跟随首应用原位）
        public boolean smartSort = true; // 仿内屏官方智能排序（常用/最近使用自动前移）
        public final List<String> packages = new ArrayList<>();
        public final List<String> hiddenFromDesktop = new ArrayList<>(); // 可选：从外屏桌面隐藏的文件夹内已有图标

        public FolderItem(String id, String name, List<String> pkgs) {
            this.id = id;
            this.name = name;
            if (pkgs != null) {
                this.packages.addAll(pkgs);
            }
        }

        public FolderItem(String id, String name, int colSpan, int rowSpan, int anchorIndex, List<String> pkgs) {
            this(id, name, pkgs);
            this.colSpan = clampSpan(colSpan);
            this.rowSpan = clampSpan(rowSpan);
            this.anchorIndex = anchorIndex;
        }

        public String sizeLabel() {
            return colSpan + "×" + rowSpan;
        }

        public boolean isLarge() {
            return colSpan > 1 || rowSpan > 1;
        }

        /** 大文件夹直达图标数量（留最后一格给右下角微缩） */
        public int directSlotCount() {
            int total = colSpan * rowSpan;
            if (total <= 1) return 0;
            return Math.max(1, total - 1);
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("id", id);
                obj.put("name", name);
                obj.put("colSpan", clampSpan(colSpan));
                obj.put("rowSpan", clampSpan(rowSpan));
                obj.put("sizeRev", sizeRev);
                obj.put("anchorIndex", anchorIndex);
                obj.put("smartSort", smartSort);
                JSONArray arr = new JSONArray();
                for (String p : packages) {
                    if (!TextUtils.isEmpty(p)) {
                        arr.put(p);
                    }
                }
                obj.put("packages", arr);
                JSONArray hiddenArr = new JSONArray();
                for (String hp : hiddenFromDesktop) {
                    if (!TextUtils.isEmpty(hp) && packages.contains(hp)) {
                        hiddenArr.put(hp);
                    }
                }
                obj.put("hiddenFromDesktop", hiddenArr);
            } catch (Throwable ignored) {
            }
            return obj;
        }

        public static FolderItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            String id = obj.optString("id", "");
            String name = obj.optString("name", "文件夹");
            int colSpan = clampSpan(obj.optInt("colSpan", 1));
            int rowSpan = clampSpan(obj.optInt("rowSpan", 1));
            int anchorIndex = obj.optInt("anchorIndex", -1);
            boolean smartSort = obj.optBoolean("smartSort", true);
            List<String> pkgs = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("packages");
            if (arr != null) {
                Set<String> seen = new LinkedHashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    String p = arr.optString(i, "");
                    if (!TextUtils.isEmpty(p) && seen.add(p)) {
                        pkgs.add(p);
                    }
                }
            }
            if (TextUtils.isEmpty(id)) {
                id = "f_" + System.currentTimeMillis();
            }
            FolderItem item = new FolderItem(id, name, colSpan, rowSpan, anchorIndex, pkgs);
            item.sizeRev = obj.optInt("sizeRev", 0);
            item.smartSort = smartSort;
            JSONArray hiddenArr = obj.optJSONArray("hiddenFromDesktop");
            if (hiddenArr != null) {
                Set<String> seenH = new LinkedHashSet<>();
                for (int i = 0; i < hiddenArr.length(); i++) {
                    String hp = hiddenArr.optString(i, "");
                    if (!TextUtils.isEmpty(hp) && pkgs.contains(hp) && seenH.add(hp)) {
                        item.hiddenFromDesktop.add(hp);
                    }
                }
            }
            return item;
        }
    }

    public static int clampSpan(int s) {
        if (s < 1) return 1;
        if (s > 3) return 3;
        return s;
    }

    public static void updateCacheFromBroadcast(Context ctx, Intent intent) {
        if (intent == null) {
            return;
        }
        if (intent.hasExtra(EXTRA_SIDE_AUTO_FILL)) {
            boolean enabled = intent.getBooleanExtra(EXTRA_SIDE_AUTO_FILL, true);
            sCachedSideAutoFill = enabled;
            if (ctx != null) {
                try {
                    ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE)
                            .edit().putBoolean(PREF_KEY_SIDE_AUTO_FILL, enabled).commit();
                } catch (Throwable ignored) {
                }
            }
        }
        String wJson = intent.getStringExtra(EXTRA_WIDGET_JSON);
        String dJson = intent.getStringExtra(EXTRA_DESKTOP_JSON);
        long wTs = intent.getLongExtra(EXTRA_WIDGET_TS, System.currentTimeMillis());
        long dTs = intent.getLongExtra(EXTRA_DESKTOP_TS, System.currentTimeMillis());
        if (wJson != null) {
            sCachedWidgetJson = wJson;
            saveLocalMirror(ctx, PREF_KEY_WIDGET_FOLDER, wJson, wTs);
        }
        if (dJson != null) {
            // 合并已有文件夹在 FlipHome 侧已调整过的 anchorIndex，避免在 FlipMod 添加新文件夹时冲掉旧文件夹位置
            String merged = mergePreservingDesktopPositions(ctx, dJson);
            sCachedDesktopJson = merged;
            invalidateDesktopFolderCache();
            saveLocalMirror(ctx, PREF_KEY_DESKTOP_FOLDERS, merged, dTs);
        }
    }

    public static boolean isSideAutoFillEnabled(Context ctx) {
        Boolean cached = sCachedSideAutoFill;
        if (cached != null) return cached;
        if (ctx != null && isFlipModPkg(ctx.getPackageName())) {
            try {
                SharedPreferences sp = ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE);
                if (sp.contains(PREF_KEY_SIDE_AUTO_FILL)) {
                    boolean v = sp.getBoolean(PREF_KEY_SIDE_AUTO_FILL, true);
                    sCachedSideAutoFill = v;
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        if (ctx != null && isUserUnlockedSafe(ctx)) {
            try {
                SharedPreferences sp = ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE);
                if (sp.contains(PREF_KEY_SIDE_AUTO_FILL)) {
                    boolean v = sp.getBoolean(PREF_KEY_SIDE_AUTO_FILL, true);
                    sCachedSideAutoFill = v;
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        boolean v = XposedCompat.getBool(PREF_KEY_SIDE_AUTO_FILL, true);
        sCachedSideAutoFill = v;
        return v;
    }

    public static void setSideAutoFillEnabled(Context ctx, boolean enabled) {
        sCachedSideAutoFill = enabled;
        if (ctx == null) return;
        try {
            SharedPreferences remoteSp = ExtraPrefsUI.getRemotePrefs();
            if (remoteSp != null) {
                remoteSp.edit().putBoolean(PREF_KEY_SIDE_AUTO_FILL, enabled).apply();
            }
        } catch (Throwable ignored) {
        }
        try {
            ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_KEY_SIDE_AUTO_FILL, enabled).commit();
        } catch (Throwable ignored) {
        }
        try {
            Intent intent = new Intent(ACTION_FOLDERS_CHANGED);
            intent.setPackage("com.miui.fliphome");
            intent.putExtra(EXTRA_SIDE_AUTO_FILL, enabled);
            ctx.sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    public static boolean isUserUnlockedSafe(Context ctx) {
        if (ctx == null) return true;
        try {
            android.os.UserManager um = (android.os.UserManager) ctx.getSystemService(Context.USER_SERVICE);
            return um == null || um.isUserUnlocked();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** 若开机未解锁前（Direct Boot）曾读不到 flipextra_mirror，解锁后立刻清除临时缓存并触发桌面重载 */
    public static boolean consumeNeedsUnlockReload(Context ctx) {
        if (sMirrorUnavailableAtLoad && isUserUnlockedSafe(ctx)) {
            sMirrorUnavailableAtLoad = false;
            sCachedDesktopJson = null;
            sCachedSideAutoFill = null;
            invalidateDesktopFolderCache();
            return true;
        }
        return false;
    }

    public static void invalidateDesktopFolderCache() {
        sParsedDesktopFolders = null;
        sDesktopFolderById = null;
    }

    /** 检查 RemotePreferences 是否有比本地 mirror 更新的桌面文件夹改动（兜底 FlipHome 冻结漏收广播） */
    public static boolean syncDesktopFoldersFromRemoteIfNewer(Context ctx) {
        if (ctx == null || isFlipModPkg(ctx.getPackageName()) || !isUserUnlockedSafe(ctx)) return false;
        try {
            SharedPreferences sp = ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE);
            long mirrorTs = parseLongSafe(sp.getString(PREF_KEY_DESKTOP_FOLDERS_TS, "0"));
            long remoteTs = parseLongSafe(XposedCompat.getString(PREF_KEY_DESKTOP_FOLDERS_TS, "0"));
            if (remoteTs > mirrorTs) {
                String remote = XposedCompat.getString(PREF_KEY_DESKTOP_FOLDERS, null);
                if (!TextUtils.isEmpty(remote)) {
                    String mirror = sp.getString(PREF_KEY_DESKTOP_FOLDERS, null);
                    String merged = mergePreservingDesktopPositionsFromRaw(mirror, remote);
                    sCachedDesktopJson = merged;
                    invalidateDesktopFolderCache();
                    saveLocalMirror(ctx, PREF_KEY_DESKTOP_FOLDERS, merged, remoteTs);
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** O(1) 内存查找，避免 getSpanSize / bindItem 在滚动与拖拽期间反复解析 JSON 导致卡顿 */
    public static FolderItem findDesktopFolderFast(Context ctx, String id) {
        if (TextUtils.isEmpty(id)) return null;
        java.util.Map<String, FolderItem> map = sDesktopFolderById;
        if (map == null) {
            loadDesktopFolders(ctx);
            map = sDesktopFolderById;
        }
        return map != null ? map.get(id) : null;
    }

    private static String mergePreservingDesktopPositions(Context ctx, String incomingJson) {
        try {
            List<FolderItem> existing = loadDesktopFolders(ctx);
            return mergePreservingDesktopPositionsFromList(existing, incomingJson);
        } catch (Throwable ignored) {
            return incomingJson;
        }
    }

    private static String mergePreservingDesktopPositionsFromRaw(String existingJson, String incomingJson) {
        if (TextUtils.isEmpty(existingJson)) return incomingJson;
        try {
            List<FolderItem> existing = new ArrayList<>();
            JSONArray arr = new JSONArray(existingJson);
            for (int i = 0; i < arr.length(); i++) {
                FolderItem f = FolderItem.fromJson(arr.optJSONObject(i));
                if (f != null && !f.packages.isEmpty()) existing.add(f);
            }
            return mergePreservingDesktopPositionsFromList(existing, incomingJson);
        } catch (Throwable ignored) {
            return incomingJson;
        }
    }

    private static String mergePreservingDesktopPositionsFromList(List<FolderItem> existing, String incomingJson) {
        try {
            if (existing == null || existing.isEmpty()) return incomingJson;
            java.util.Map<String, FolderItem> byId = new java.util.HashMap<>();
            for (FolderItem ef : existing) {
                byId.put(ef.id, ef);
            }
            JSONArray inArr = new JSONArray(incomingJson);
            JSONArray outArr = new JSONArray();
            for (int i = 0; i < inArr.length(); i++) {
                FolderItem nf = FolderItem.fromJson(inArr.optJSONObject(i));
                if (nf == null || nf.packages.isEmpty()) continue;
                FolderItem old = byId.get(nf.id);
                if (old != null) {
                    if (old.anchorIndex >= 0 && nf.anchorIndex < 0) {
                        nf.anchorIndex = old.anchorIndex;
                    }
                    // 若 FlipMod 侧未显式修改此文件夹尺寸（sizeRev 未增），保留外屏手调后的 colSpan/rowSpan
                    if (nf.sizeRev <= old.sizeRev) {
                        nf.colSpan = old.colSpan;
                        nf.rowSpan = old.rowSpan;
                        nf.sizeRev = old.sizeRev;
                    }
                }
                outArr.put(nf.toJson());
            }
            return outArr.toString();
        } catch (Throwable ignored) {
            return incomingJson;
        }
    }

    public static boolean isFlipModPkg(String pkg) {
        return "cn.zeldati.mixflipmod".equals(pkg)
                || "io.github.aragamiz.mixflipmod_os4".equals(pkg);
    }

    private static String tsKeyFor(String key) {
        return PREF_KEY_WIDGET_FOLDER.equals(key) ? PREF_KEY_WIDGET_FOLDER_TS : PREF_KEY_DESKTOP_FOLDERS_TS;
    }

    private static long parseLongSafe(String s) {
        if (TextUtils.isEmpty(s)) return 0L;
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static void saveLocalMirror(Context ctx, String key, String json) {
        saveLocalMirror(ctx, key, json, -1L);
    }

    private static void saveLocalMirror(Context ctx, String key, String json, long explicitTs) {
        if (ctx == null || !isUserUnlockedSafe(ctx)) {
            return;
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE);
            String tk = tsKeyFor(key);
            long curTs = parseLongSafe(sp.getString(tk, "0"));
            long remoteTs = parseLongSafe(XposedCompat.getString(tk, "0"));
            // FlipHome 本地拖拽/缩放落盘（explicitTs <= 0）写入真实当前时间戳，防止重启后被旧 RemotePrefs 覆盖还原！
            long now = System.currentTimeMillis();
            long targetTs = explicitTs > 0
                    ? Math.max(explicitTs, curTs)
                    : Math.max(now, Math.max(curTs, remoteTs));
            // 仅在松手/缩放确认时调用（绝不在拖动帧中调用），使用同步 commit() 彻底防止重启丢配置
            sp.edit().putString(key, json).putString(tk, String.valueOf(targetTs)).commit();
        } catch (Throwable ignored) {
        }
    }

    private static String readJson(Context ctx, String key) {
        if (PREF_KEY_WIDGET_FOLDER.equals(key) && sCachedWidgetJson != null) {
            return sCachedWidgetJson;
        }
        if (PREF_KEY_DESKTOP_FOLDERS.equals(key) && sCachedDesktopJson != null) {
            return sCachedDesktopJson;
        }
        if (ctx != null && isFlipModPkg(ctx.getPackageName())) {
            // FlipMod 侧优先读同步 commit 的本地 flipextra_folders，避免 sRemotePrefs 未初始化时读到旧值
            try {
                SharedPreferences sp = ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE);
                String v = sp.getString(key, null);
                if (v != null) return v;
            } catch (Throwable ignored) {
            }
            try {
                SharedPreferences remoteSp = ExtraPrefsUI.getRemotePrefs();
                if (remoteSp != null) {
                    String v = remoteSp.getString(key, null);
                    if (v != null) return v;
                }
            } catch (Throwable ignored) {
            }
            try {
                SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                String v = sp.getString(key, null);
                if (v != null) return v;
            } catch (Throwable ignored) {
            }
        }
        // FlipHome 侧：若处于开机未解锁前（Direct Boot），CE 存储尚不可读，绝不用 RemotePrefs 覆写 mirror 或写死缓存
        String tk = tsKeyFor(key);
        String mirror = null;
        long mirrorTs = 0L;
        boolean mirrorReadable = false;
        if (ctx != null && isUserUnlockedSafe(ctx)) {
            try {
                SharedPreferences sp = ctx.getSharedPreferences("flipextra_mirror", Context.MODE_PRIVATE);
                mirror = sp.getString(key, null);
                mirrorTs = parseLongSafe(sp.getString(tk, "0"));
                mirrorReadable = true;
            } catch (Throwable ignored) {
                mirrorReadable = false;
            }
        }
        if (!mirrorReadable) {
            sMirrorUnavailableAtLoad = true;
            return XposedCompat.getString(key, null);
        }
        String remote = XposedCompat.getString(key, null);
        long remoteTs = parseLongSafe(XposedCompat.getString(tk, "0"));
        if (!TextUtils.isEmpty(remote) && (mirror == null || remoteTs > mirrorTs)) {
            String resolved = PREF_KEY_DESKTOP_FOLDERS.equals(key)
                    ? mergePreservingDesktopPositionsFromRaw(mirror, remote)
                    : remote;
            saveLocalMirror(ctx, key, resolved, remoteTs > 0 ? remoteTs : System.currentTimeMillis());
            return resolved;
        }
        if (mirror != null) {
            return mirror;
        }
        return remote;
    }

    public static boolean isPackageInstalled(Context ctx, String pkg) {
        if (ctx == null || TextUtils.isEmpty(pkg)) return false;
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return true;
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** 自动清理已卸载的应用包名，防止卸载后在文件夹里残留默认绿机器人图标且无法删除 */
    public static boolean pruneUninstalledFromFolder(Context ctx, FolderItem folder) {
        if (ctx == null || folder == null) return false;
        boolean changed = false;
        for (int i = folder.packages.size() - 1; i >= 0; i--) {
            String p = folder.packages.get(i);
            if (!isPackageInstalled(ctx, p)) {
                folder.packages.remove(i);
                changed = true;
            }
        }
        for (int i = folder.hiddenFromDesktop.size() - 1; i >= 0; i--) {
            String p = folder.hiddenFromDesktop.get(i);
            if (!folder.packages.contains(p) || !isPackageInstalled(ctx, p)) {
                folder.hiddenFromDesktop.remove(i);
                changed = true;
            }
        }
        return changed;
    }

    public static FolderItem loadWidgetFolder(Context ctx) {
        String raw = readJson(ctx, PREF_KEY_WIDGET_FOLDER);
        if (!TextUtils.isEmpty(raw)) {
            try {
                FolderItem item = FolderItem.fromJson(new JSONObject(raw));
                if (item != null) {
                    pruneUninstalledFromFolder(ctx, item);
                    if (!item.packages.isEmpty()) {
                        trimToMax(item.packages, MAX_WIDGET_APPS);
                        return item;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "parse widget folder failed", t);
            }
        }
        List<String> defaults = pickDefaultInstalledApps(ctx, MAX_WIDGET_APPS);
        return new FolderItem("widget_default", "常用应用", 2, 3, -1, defaults);
    }

    public static void saveWidgetFolder(Context ctx, FolderItem item) {
        if (ctx == null || item == null) {
            return;
        }
        trimToMax(item.packages, MAX_WIDGET_APPS);
        String json = item.toJson().toString();
        sCachedWidgetJson = json;
        if (isFlipModPkg(ctx.getPackageName())) {
            long ts = System.currentTimeMillis();
            writeFlipModPref(ctx, PREF_KEY_WIDGET_FOLDER, json, ts);
            broadcastChange(ctx, json, null, ts, 0L);
        } else {
            saveLocalMirror(ctx, PREF_KEY_WIDGET_FOLDER, json);
        }
    }

    public static List<FolderItem> loadDesktopFolders(Context ctx) {
        List<FolderItem> cached = sParsedDesktopFolders;
        if (cached != null) {
            return new ArrayList<>(cached);
        }
        List<FolderItem> out = new ArrayList<>();
        java.util.Map<String, FolderItem> byId = new java.util.HashMap<>();
        String raw = readJson(ctx, PREF_KEY_DESKTOP_FOLDERS);
        if (!TextUtils.isEmpty(raw)) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    FolderItem f = FolderItem.fromJson(arr.optJSONObject(i));
                    if (f != null) {
                        pruneUninstalledFromFolder(ctx, f);
                        if (!f.packages.isEmpty()) {
                            out.add(f);
                            byId.put(f.id, f);
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "parse desktop folders failed", t);
            }
        }
        if (!sMirrorUnavailableAtLoad) {
            sParsedDesktopFolders = out;
            sDesktopFolderById = byId;
        }
        return new ArrayList<>(out);
    }

    public static void saveDesktopFolders(Context ctx, List<FolderItem> folders) {
        if (ctx == null) {
            return;
        }
        JSONArray arr = new JSONArray();
        List<FolderItem> cleanList = new ArrayList<>();
        java.util.Map<String, FolderItem> byId = new java.util.HashMap<>();
        if (folders != null) {
            for (FolderItem f : folders) {
                if (f != null && !f.packages.isEmpty()) {
                    arr.put(f.toJson());
                    cleanList.add(f);
                    byId.put(f.id, f);
                }
            }
        }
        String json = arr.toString();
        sCachedDesktopJson = json;
        sParsedDesktopFolders = cleanList;
        sDesktopFolderById = byId;
        if (isFlipModPkg(ctx.getPackageName())) {
            long ts = System.currentTimeMillis();
            writeFlipModPref(ctx, PREF_KEY_DESKTOP_FOLDERS, json, ts);
            broadcastChange(ctx, null, json, 0L, ts);
        } else {
            saveLocalMirror(ctx, PREF_KEY_DESKTOP_FOLDERS, json);
        }
    }

    private static void writeFlipModPref(Context ctx, String key, String json, long ts) {
        String tk = tsKeyFor(key);
        String tsStr = String.valueOf(ts);
        try {
            SharedPreferences remoteSp = ExtraPrefsUI.getRemotePrefs();
            if (remoteSp != null) {
                remoteSp.edit().putString(key, json).putString(tk, tsStr).apply();
            }
        } catch (Throwable t) {
            Log.w(TAG, "write remoteSp failed", t);
        }
        try {
            ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE)
                    .edit().putString(key, json).putString(tk, tsStr).commit();
        } catch (Throwable t) {
            Log.w(TAG, "write local flipextra_folders failed", t);
        }
    }

    public static void updateDesktopFolderInPlace(Context ctx, FolderItem updated) {
        if (ctx == null || updated == null) {
            return;
        }
        List<FolderItem> all = loadDesktopFolders(ctx);
        for (int i = 0; i < all.size(); i++) {
            if (updated.id.equals(all.get(i).id)) {
                all.set(i, updated);
                saveDesktopFolders(ctx, all);
                return;
            }
        }
    }

    public static void broadcastChange(Context ctx, String widgetJson, String desktopJson) {
        long now = System.currentTimeMillis();
        broadcastChange(ctx, widgetJson, desktopJson, widgetJson != null ? now : 0L, desktopJson != null ? now : 0L);
    }

    public static void broadcastChange(Context ctx, String widgetJson, String desktopJson, long widgetTs, long desktopTs) {
        try {
            Intent intent = new Intent(ACTION_FOLDERS_CHANGED);
            intent.setPackage("com.miui.fliphome");
            if (widgetJson != null) {
                intent.putExtra(EXTRA_WIDGET_JSON, widgetJson);
                if (widgetTs > 0) intent.putExtra(EXTRA_WIDGET_TS, widgetTs);
            }
            if (desktopJson != null) {
                intent.putExtra(EXTRA_DESKTOP_JSON, desktopJson);
                if (desktopTs > 0) intent.putExtra(EXTRA_DESKTOP_TS, desktopTs);
            }
            ctx.sendBroadcast(intent);
        } catch (Throwable t) {
            Log.w(TAG, "broadcastChange failed", t);
        }
    }

    public static boolean isVirtualFolderPkg(String pkg) {
        return pkg != null && pkg.startsWith(DESKTOP_FOLDER_PKG_PREFIX);
    }

    public static String folderIdFromPkg(String pkg) {
        if (!isVirtualFolderPkg(pkg)) {
            return null;
        }
        return pkg.substring(DESKTOP_FOLDER_PKG_PREFIX.length());
    }

    public static String pkgFromFolderId(String id) {
        return DESKTOP_FOLDER_PKG_PREFIX + id;
    }

    private static void trimToMax(List<String> list, int max) {
        while (list.size() > max) {
            list.remove(list.size() - 1);
        }
    }

    private static List<String> pickDefaultInstalledApps(Context ctx, int maxCount) {
        List<String> result = new ArrayList<>();
        if (ctx == null) {
            return result;
        }
        PackageManager pm = ctx.getPackageManager();
        for (String pkg : DEFAULT_WIDGET_CANDIDATES) {
            if (result.size() >= maxCount) {
                break;
            }
            try {
                if (pm.getLaunchIntentForPackage(pkg) != null) {
                    result.add(pkg);
                }
            } catch (Throwable ignored) {
            }
        }
        if (result.size() < 4) {
            try {
                Intent query = new Intent(Intent.ACTION_MAIN);
                query.addCategory(Intent.CATEGORY_LAUNCHER);
                List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(query, 0);
                for (android.content.pm.ResolveInfo ri : infos) {
                    if (result.size() >= maxCount) {
                        break;
                    }
                    String pkg = ri.activityInfo != null ? ri.activityInfo.packageName : null;
                    if (pkg != null && !result.contains(pkg) && !"com.miui.fliphome".equals(pkg)) {
                        result.add(pkg);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    public static Drawable loadAppIcon(Context ctx, String pkg) {
        if (ctx == null || TextUtils.isEmpty(pkg)) {
            return null;
        }
        Drawable cached = sIconCache.get(pkg);
        if (cached != null) {
            Drawable.ConstantState cs = cached.getConstantState();
            return cs != null ? cs.newDrawable(ctx.getResources()) : cached;
        }
        try {
            Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
            if (d != null) {
                sIconCache.put(pkg, d);
            }
            return d;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String loadAppLabel(Context ctx, String pkg) {
        if (ctx == null || TextUtils.isEmpty(pkg)) {
            return pkg != null ? pkg : "";
        }
        String cached = sLabelCache.get(pkg);
        if (cached != null) {
            return cached;
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (!TextUtils.isEmpty(cs)) {
                String label = cs.toString();
                sLabelCache.put(pkg, label);
                return label;
            }
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    public static boolean launchApp(Context ctx, String pkg) {
        if (ctx == null || TextUtils.isEmpty(pkg)) {
            return false;
        }
        try {
            Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(intent);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "launchApp failed: " + pkg, t);
            return false;
        }
    }

    /**
     * 仿 HyperOS 内屏官方大文件夹智能排序：
     * 记录启动频次与最近使用时间，按「使用频次降序 → 最近使用时间降序 → 原顺序」自动把高频/常用 App 提到前排直达位。
     */
    public static boolean recordSmartLaunch(Context ctx, FolderItem folder, boolean isWidget, String pkg) {
        if (ctx == null || folder == null || TextUtils.isEmpty(pkg) || !folder.smartSort) {
            return false;
        }
        try {
            SharedPreferences sp = ctx.getSharedPreferences("flipextra_smart_usage", Context.MODE_PRIVATE);
            String countKey = "cnt_" + folder.id + "_" + pkg;
            String tsKey = "ts_" + folder.id + "_" + pkg;
            int cnt = sp.getInt(countKey, 0) + 1;
            long now = System.currentTimeMillis();
            sp.edit().putInt(countKey, cnt).putLong(tsKey, now).apply();

            List<String> origOrder = new ArrayList<>(folder.packages);
            folder.packages.sort((a, b) -> {
                int ca = sp.getInt("cnt_" + folder.id + "_" + a, 0);
                int cb = sp.getInt("cnt_" + folder.id + "_" + b, 0);
                if (ca != cb) return Integer.compare(cb, ca);
                long ta = sp.getLong("ts_" + folder.id + "_" + a, 0L);
                long tb = sp.getLong("ts_" + folder.id + "_" + b, 0L);
                if (ta != tb) return Long.compare(tb, ta);
                return Integer.compare(origOrder.indexOf(a), origOrder.indexOf(b));
            });

            boolean changed = !origOrder.equals(folder.packages);
            if (changed) {
                if (isWidget) {
                    saveWidgetFolder(ctx, folder);
                } else {
                    updateDesktopFolderInPlace(ctx, folder);
                }
            }
            return changed;
        } catch (Throwable t) {
            Log.w(TAG, "recordSmartLaunch failed", t);
            return false;
        }
    }

    /** 由 FlipHome 上报当前外屏桌面已存在的独立单图标包名列表给 FlipMod */
    public static void reportOuterDesktopPackages(Context ctx, Set<String> pkgs) {
        if (ctx == null || pkgs == null) return;
        sCachedOuterDesktopPkgs = new LinkedHashSet<>(pkgs);
        ArrayList<String> list = new ArrayList<>(pkgs);
        for (String targetPkg : new String[]{"io.github.aragamiz.mixflipmod_os4", "cn.zeldati.mixflipmod"}) {
            try {
                Intent intent = new Intent(ACTION_OUTER_DESKTOP_PKGS);
                intent.setPackage(targetPkg);
                intent.putStringArrayListExtra(EXTRA_OUTER_PKGS, list);
                ctx.sendBroadcast(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void saveOuterDesktopPackagesInFlipMod(Context ctx, List<String> pkgs) {
        if (ctx == null || pkgs == null) return;
        sCachedOuterDesktopPkgs = new LinkedHashSet<>(pkgs);
        try {
            ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE)
                    .edit().putStringSet("outer_desktop_pkgs", new LinkedHashSet<>(pkgs)).apply();
        } catch (Throwable ignored) {
        }
    }

    public static Set<String> loadOuterDesktopPackages(Context ctx) {
        if (!sCachedOuterDesktopPkgs.isEmpty()) {
            return new LinkedHashSet<>(sCachedOuterDesktopPkgs);
        }
        Set<String> out = new LinkedHashSet<>();
        if (ctx != null) {
            try {
                Set<String> saved = ctx.getSharedPreferences("flipextra_folders", Context.MODE_PRIVATE)
                        .getStringSet("outer_desktop_pkgs", null);
                if (saved != null) out.addAll(saved);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static void requestOuterDesktopPackagesFromFlipHome(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ACTION_REQUEST_OUTER_PKGS);
            i.setPackage("com.miui.fliphome");
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 渲染仿 HyperOS 1×1 桌面文件夹图标（浅/深壁纸自适应半透明玻璃底板 + 居中微缩图标）
     * @param isLightText true 表示当前桌面文字为白色（深色壁纸），false 表示深色文字（浅色壁纸）
     */
    public static Drawable renderDesktopFolderIcon(Context ctx, FolderItem folder, int sizePx, boolean isLightText) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // 与展开弹层及大文件夹保持一致的温润烟熏磨砂玻璃色调
        bgPaint.setColor(isLightText ? 0x7834363E : 0x9AF0F3F8);
        float radius = sizePx * 0.24f;
        RectF bgRect = new RectF(1f, 1f, sizePx - 1f, sizePx - 1f);
        c.drawRoundRect(bgRect, radius, radius, bgPaint);

        Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1.5f, sizePx * 0.015f));
        strokePaint.setColor(isLightText ? 0x55FFFFFF : 0x44000000);
        c.drawRoundRect(bgRect, radius, radius, strokePaint);

        int count = folder != null ? folder.packages.size() : 0;
        int cols = count <= 4 ? 2 : 3;
        float pad = sizePx * (cols == 2 ? 0.14f : 0.12f);
        float gap = sizePx * (cols == 2 ? 0.08f : 0.055f);
        float cell = (sizePx - pad * 2f - gap * (cols - 1)) / cols;
        int maxIcons = cols * cols;

        for (int i = 0; i < Math.min(maxIcons, count); i++) {
            Drawable d = loadAppIcon(ctx, folder.packages.get(i));
            if (d == null) {
                continue;
            }
            int col = i % cols;
            int row = i / cols;
            float left = pad + col * (cell + gap);
            float top = pad + row * (cell + gap);
            drawRoundedDrawable(c, d, left, top, cell, cell * 0.24f);
        }
        return new BitmapDrawable(ctx.getResources(), bmp);
    }

    /** 渲染小部件选择器用的 2×3 预览图 PNG（固定 5+4 布局） */
    public static String ensureWidgetPreviewPng(Context ctx) {
        if (ctx == null) {
            return "";
        }
        File out = new File(ctx.getCacheDir(), "flipextra_folder_preview.png");
        try {
            int w = 260;
            int h = 380;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xD8FFFFFF);
            c.drawRoundRect(new RectF(0, 0, w, h), 44f, 44f, p);

            FolderItem folder = loadWidgetFolder(ctx);
            int pad = 24;
            int gap = 18;
            int cell = (w - pad * 2 - gap) / 2;
            int topStart = (h - (cell * 3 + gap * 2)) / 2;

            for (int i = 0; i < 5 && i < folder.packages.size(); i++) {
                Drawable d = loadAppIcon(ctx, folder.packages.get(i));
                if (d == null) continue;
                int col = i % 2;
                int row = i / 2;
                drawRoundedDrawable(c, d, pad + col * (cell + gap), topStart + row * (cell + gap), cell, cell * 0.24f);
            }
            // 右下角 2×2 微缩格
            float ml = pad + (cell + gap);
            float mt = topStart + 2 * (cell + gap);
            p.setColor(0x1F000000);
            c.drawRoundRect(new RectF(ml, mt, ml + cell, mt + cell), cell * 0.24f, cell * 0.24f, p);
            float mPad = cell * 0.12f;
            float mGap = cell * 0.08f;
            float mCell = (cell - mPad * 2f - mGap) / 2f;
            for (int i = 0; i < 4 && (5 + i) < folder.packages.size(); i++) {
                Drawable d = loadAppIcon(ctx, folder.packages.get(5 + i));
                if (d == null) continue;
                drawRoundedDrawable(c, d, ml + mPad + (i % 2) * (mCell + mGap),
                        mt + mPad + (i / 2) * (mCell + mGap), mCell, mCell * 0.24f);
            }
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 90, fos);
            }
            bmp.recycle();
            return out.getAbsolutePath();
        } catch (Throwable t) {
            Log.w(TAG, "ensureWidgetPreviewPng failed", t);
            return "";
        }
    }

    public static void drawRoundedDrawable(Canvas c, Drawable d, float left, float top, float size, float radius) {
        c.save();
        Path path = new Path();
        path.addRoundRect(new RectF(left, top, left + size, top + size), radius, radius, Path.Direction.CW);
        c.clipPath(path);
        d.setBounds(Math.round(left), Math.round(top), Math.round(left + size), Math.round(top + size));
        d.draw(c);
        c.restore();
    }
}
