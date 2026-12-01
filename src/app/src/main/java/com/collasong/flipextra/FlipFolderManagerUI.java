package com.collasong.flipextra;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * FlipMod 内置文件夹管理界面（严格对齐 FlipMod 现有 Miuix 浅/深色卡片风格）：
 * - 一级入口已直接注入 FlipMod 首页（与「外屏桌面」「网易云音乐」同级）
 * - 点开后：文件夹 1 预览 -> 文件夹 1 各项设置 -> 文件夹 2 预览 -> 文件夹 2 各项设置 ...
 * - 选择应用：无预览、支持实时搜索、已勾选自动置顶
 * - 应用排序：独立页面，支持上移/下移/置顶
 */
public final class FlipFolderManagerUI {

    private static final int OVERLAY_ID = 0x5F464D47;
    private static volatile boolean sOuterPkgReceiverRegistered = false;
    private static final int[][] ALL_DESKTOP_SIZES = {
            {1, 1}, {2, 1}, {3, 1},
            {1, 2}, {2, 2}, {3, 2},
            {2, 3}, {3, 3}
    };

    private FlipFolderManagerUI() {
    }

    private static final class Palette {
        final boolean dark;
        final int bg;
        final int card;
        final int subCard;
        final int divider;
        final int textPrimary;
        final int textSecondary;
        final int accent;
        final int danger;
        final int chipBg;

        Palette(Context ctx) {
            int uiMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            dark = uiMode == Configuration.UI_MODE_NIGHT_YES;
            bg = dark ? 0xFF000000 : 0xFFF7F7F7;
            card = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
            subCard = dark ? 0xFF28282C : 0xFFF2F3F5;
            divider = dark ? 0x1EFFFFFF : 0x12000000;
            textPrimary = dark ? 0xFFF2F2F7 : 0xFF1A1A1A;
            textSecondary = dark ? 0xFF98989F : 0xFF6E6E73;
            accent = 0xFF3482FF;
            danger = 0xFFE53935;
            chipBg = dark ? 0x293482FF : 0x183482FF;
        }
    }

    public static void openWidgetFolderPage(Activity act) {
        if (act == null || act.isFinishing()) return;
        ensureOuterPkgReceiver(act);
        showPage(act, true);
    }

    public static void openDesktopFoldersPage(Activity act) {
        if (act == null || act.isFinishing()) return;
        ensureOuterPkgReceiver(act);
        showPage(act, false);
    }

    private static void ensureOuterPkgReceiver(Activity act) {
        if (act == null) return;
        if (!sOuterPkgReceiverRegistered) {
            synchronized (FlipFolderManagerUI.class) {
                if (!sOuterPkgReceiverRegistered) {
                    try {
                        Context appCtx = act.getApplicationContext();
                        if (appCtx == null) appCtx = act;
                        android.content.IntentFilter f = new android.content.IntentFilter(
                                FlipFolderStore.ACTION_OUTER_DESKTOP_PKGS);
                        android.content.BroadcastReceiver rx = new android.content.BroadcastReceiver() {
                            @Override
                            public void onReceive(Context context, Intent intent) {
                                if (intent == null) return;
                                ArrayList<String> list = intent.getStringArrayListExtra(
                                        FlipFolderStore.EXTRA_OUTER_PKGS);
                                if (list != null) {
                                    FlipFolderStore.saveOuterDesktopPackagesInFlipMod(context, list);
                                }
                            }
                        };
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            appCtx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
                        } else {
                            appCtx.registerReceiver(rx, f);
                        }
                        sOuterPkgReceiverRegistered = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        FlipFolderStore.requestOuterDesktopPackagesFromFlipHome(act);
    }

    private static void showPage(Activity act, boolean isWidget) {
        ViewGroup content = act.findViewById(android.R.id.content);
        if (content == null) return;
        View old = content.findViewById(OVERLAY_ID);
        if (old != null) {
            content.removeView(old);
        }

        Palette p = new Palette(act);
        FrameLayout root = new FrameLayout(act);
        root.setId(OVERLAY_ID);
        root.setBackgroundColor(p.bg);
        root.setClickable(true);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setElevation(dp(act, 30));

        LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);
        applySystemBarInsets(act, page);

        final Object[] backHandle = new Object[1];
        Runnable closePage = () -> {
            unregisterBackCallback(act, backHandle[0]);
            backHandle[0] = null;
            if (root.getParent() instanceof ViewGroup) {
                ((ViewGroup) root.getParent()).removeView(root);
            }
        };
        backHandle[0] = registerBackCallback(act, closePage);

        root.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                closePage.run();
                return true;
            }
            return false;
        });

        // Miuix 顶部导航栏
        page.addView(buildTopBar(act, p, isWidget ? "外屏小部件文件夹" : "外屏桌面文件夹", closePage));

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(act, 16), dp(act, 6), dp(act, 16), dp(act, 36));
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.requestFocus();

        if (isWidget) {
            renderWidgetBody(act, p, body);
        } else {
            renderDesktopBody(act, p, body);
        }
    }

    private static View buildTopBar(Activity act, Palette p, String title, Runnable onBack) {
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(act, 12), dp(act, 12), dp(act, 16), dp(act, 12));

        TextView back = new TextView(act);
        back.setText("←");
        back.setTextColor(p.textPrimary);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(act, 8), dp(act, 4), dp(act, 12), dp(act, 4));
        back.setOnClickListener(v -> onBack.run());
        bar.addView(back);

        TextView tv = new TextView(act);
        tv.setText(title);
        tv.setTextColor(p.textPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return bar;
    }

    // ==================== 1. 外屏小部件文件夹（预览 + 各项设置） ====================

    private static void renderWidgetBody(Activity act, Palette p, LinearLayout body) {
        body.removeAllViews();
        FlipFolderStore.FolderItem folder = FlipFolderStore.loadWidgetFolder(act);

        // 预览卡片
        body.addView(buildSectionLabel(act, p, "小部件预览（固定 5 直达 + 4 微缩）"));
        body.addView(buildWidgetPreviewCard(act, p, folder));

        // 各项设置卡片
        body.addView(buildSectionLabel(act, p, "文件夹设置"));
        LinearLayout card = makeCard(act, p);

        card.addView(makeSettingRow(act, p,
                "选择应用",
                "已选 " + folder.packages.size() + " / " + FlipFolderStore.MAX_WIDGET_APPS + " 个（支持搜索，已选置顶）",
                v -> openAppPickerOverlay(act, p, "选择小部件应用（最多 9 个）",
                        folder.packages, FlipFolderStore.MAX_WIDGET_APPS, selected -> {
                            folder.packages.clear();
                            folder.packages.addAll(selected);
                            FlipFolderStore.saveWidgetFolder(act, folder);
                            Toast.makeText(act, "已更新小部件文件夹", Toast.LENGTH_SHORT).show();
                            renderWidgetBody(act, p, body);
                        })));

        card.addView(makeDivider(act, p));
        card.addView(makeSettingRow(act, p,
                "应用排序",
                "前 5 个直达展示，后 4 个折叠进右下角 2×2 微缩",
                v -> openReorderOverlay(act, p, "小部件应用排序", folder.packages, reordered -> {
                    folder.packages.clear();
                    folder.packages.addAll(reordered);
                    FlipFolderStore.saveWidgetFolder(act, folder);
                    Toast.makeText(act, "排序已实时同步", Toast.LENGTH_SHORT).show();
                    renderWidgetBody(act, p, body);
                })));

        card.addView(makeDivider(act, p));
        card.addView(makeSettingRow(act, p,
                "智能排序（仿内屏常用靠前）",
                folder.smartSort ? "已开启：根据使用频次与最近启动自动把常用 App 提至前排" : "已关闭：固定按手动排序顺序显示",
                v -> {
                    folder.smartSort = !folder.smartSort;
                    FlipFolderStore.saveWidgetFolder(act, folder);
                    Toast.makeText(act, folder.smartSort ? "已开启智能排序" : "已关闭智能排序", Toast.LENGTH_SHORT).show();
                    renderWidgetBody(act, p, body);
                }));

        body.addView(card);
    }

    private static View buildWidgetPreviewCard(Activity act, Palette p, FlipFolderStore.FolderItem folder) {
        LinearLayout wrapper = makeCard(act, p);
        wrapper.setGravity(Gravity.CENTER);
        wrapper.setPadding(dp(act, 16), dp(act, 16), dp(act, 16), dp(act, 16));

        // 2×3 比例卡片预览
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(act, 14), dp(act, 14), dp(act, 14), dp(act, 14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(act, 24));
        bg.setColor(p.subCard);
        bg.setStroke(dp(act, 1), p.divider);
        card.setBackground(bg);

        int iconSize = dp(act, 48);
        int gap = dp(act, 10);

        for (int r = 0; r < 3; r++) {
            LinearLayout row = new LinearLayout(act);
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
                View cell;
                if (idx < 5) {
                    String pkg = idx < folder.packages.size() ? folder.packages.get(idx) : null;
                    cell = buildPreviewIcon(act, p, pkg, iconSize);
                } else {
                    List<String> sub = folder.packages.size() > 5
                            ? folder.packages.subList(5, Math.min(9, folder.packages.size()))
                            : Collections.emptyList();
                    cell = buildPreviewMiniCluster(act, p, sub, iconSize);
                }
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(iconSize, iconSize);
                if (c > 0) clp.leftMargin = gap;
                row.addView(cell, clp);
            }
            card.addView(row);
        }
        wrapper.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrapper;
    }

    // ==================== 2. 外屏桌面文件夹（文件夹 1 预览 + 设置，文件夹 2 预览 + 设置...） ====================

    private static void renderDesktopBody(Activity act, Palette p, LinearLayout body) {
        body.removeAllViews();
        List<FlipFolderStore.FolderItem> folders = FlipFolderStore.loadDesktopFolders(act);

        // 全局开关：多行大文件夹（2×2 / 1×2 / 1×3 / 2×3）侧边自动补位
        boolean sideFillOn = FlipFolderStore.isSideAutoFillEnabled(act);
        LinearLayout optCard = makeCard(act, p);
        optCard.addView(makeSettingRow(act, p,
                "多行大文件夹侧边自动补位",
                sideFillOn
                        ? "已开启：2×2 / 1×2 右侧自动填满图标（长按侧边图标可移出解绑或移除）"
                        : "已关闭：绝不绑定旁边图标，所有图标独立自由拖动（2×2 右下角留白）",
                v -> {
                    boolean next = !sideFillOn;
                    FlipFolderStore.setSideAutoFillEnabled(act, next);
                    Toast.makeText(act,
                            next ? "已开启侧边自动补位" : "已关闭侧边自动补位（不绑定旁边图标）",
                            Toast.LENGTH_SHORT).show();
                    renderDesktopBody(act, p, body);
                }));
        body.addView(optCard);

        if (folders.isEmpty()) {
            LinearLayout emptyCard = makeCard(act, p);
            emptyCard.setPadding(dp(act, 20), dp(act, 28), dp(act, 20), dp(act, 28));
            emptyCard.setGravity(Gravity.CENTER);
            TextView tv = new TextView(act);
            tv.setText("还没有外屏桌面文件夹\n点击下方按钮创建一个，支持 1×1 到 3×3 全部尺寸");
            tv.setTextColor(p.textSecondary);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tv.setGravity(Gravity.CENTER);
            emptyCard.addView(tv);
            body.addView(emptyCard);
        } else {
            for (int i = 0; i < folders.size(); i++) {
                final int index = i;
                final FlipFolderStore.FolderItem f = folders.get(i);

                body.addView(buildSectionLabel(act, p, "文件夹 " + (i + 1) + " · " + f.name + "（" + f.sizeLabel() + "）"));
                body.addView(buildDesktopPreviewCard(act, p, f));

                LinearLayout card = makeCard(act, p);
                LinearLayout.LayoutParams cardLp = (LinearLayout.LayoutParams) card.getLayoutParams();
                cardLp.topMargin = dp(act, 10);

                // 名称
                card.addView(makeSettingRow(act, p, "文件夹名称", f.name, v -> {
                    EditText et = new EditText(act);
                    et.setText(f.name);
                    et.setSelection(f.name.length());
                    int pad = dp(act, 16);
                    et.setPadding(pad, pad, pad, pad);
                    new AlertDialog.Builder(act)
                            .setTitle("修改文件夹名称")
                            .setView(et)
                            .setPositiveButton("确定", (d, w) -> {
                                String n = et.getText().toString().trim();
                                if (!TextUtils.isEmpty(n)) {
                                    f.name = n;
                                    FlipFolderStore.saveDesktopFolders(act, folders);
                                    renderDesktopBody(act, p, body);
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }));

                // 尺寸（全部支持）
                card.addView(makeDivider(act, p));
                card.addView(makeSettingRow(act, p, "文件夹尺寸",
                        f.sizeLabel() + "（也可在外屏长按拖动条杆实时缩放）",
                        v -> showSizePickerDialog(act, f, (colSpan, rowSpan) -> {
                            f.colSpan = colSpan;
                            f.rowSpan = rowSpan;
                            f.sizeRev++;
                            FlipFolderStore.saveDesktopFolders(act, folders);
                            Toast.makeText(act, "已设为 " + f.sizeLabel(), Toast.LENGTH_SHORT).show();
                            renderDesktopBody(act, p, body);
                        })));

                // 选择应用（自动排除已在其他桌面文件夹中的应用，并显示准确提示）
                card.addView(makeDivider(act, p));
                java.util.Map<String, String> otherFolderMap = collectOtherDesktopFolderMap(folders, f.id);
                Set<String> otherHiddenPkgs = collectOtherDesktopHiddenPkgs(folders, f.id);
                card.addView(makeSettingRow(act, p, "选择应用",
                        "已选 " + f.packages.size() + " 个（支持搜索，已选置顶）",
                        v -> openAppPickerOverlay(act, p, "选择「" + f.name + "」应用",
                                f.packages, 0, otherFolderMap, otherHiddenPkgs,
                                new LinkedHashSet<>(f.hiddenFromDesktop), true, selected -> {
                                    if (selected.isEmpty()) {
                                        folders.remove(index);
                                    } else {
                                        f.packages.clear();
                                        f.packages.addAll(selected);
                                        f.hiddenFromDesktop.retainAll(selected);
                                    }
                                    FlipFolderStore.saveDesktopFolders(act, folders);
                                    renderDesktopBody(act, p, body);
                                })));

                // 在桌面去掉文件夹内已有图标（可选去掉哪几个，排除已在其他文件夹中的图标并显示提示）
                card.addView(makeDivider(act, p));
                int hiddenCnt = f.hiddenFromDesktop.size();
                card.addView(makeSettingRow(act, p, "在桌面去掉文件夹内图标",
                        hiddenCnt == 0
                                ? "未去掉（当前全部与桌面单图标共存，可按需勾选隐藏）"
                                : "已从外屏桌面隐藏 " + hiddenCnt + " 个文件夹内图标",
                        v -> openHideDesktopIconsOverlay(act, p, f, otherFolderMap, otherHiddenPkgs, updatedHidden -> {
                            f.hiddenFromDesktop.clear();
                            f.hiddenFromDesktop.addAll(updatedHidden);
                            FlipFolderStore.saveDesktopFolders(act, folders);
                            Toast.makeText(act,
                                    updatedHidden.isEmpty() ? "已恢复桌面单图标共存"
                                            : "已从桌面隐藏 " + updatedHidden.size() + " 个图标",
                                    Toast.LENGTH_SHORT).show();
                            renderDesktopBody(act, p, body);
                        })));

                // 应用排序（独立）
                card.addView(makeDivider(act, p));
                card.addView(makeSettingRow(act, p, "应用排序",
                        "单独调整文件夹内应用先后顺序",
                        v -> openReorderOverlay(act, p, "「" + f.name + "」应用排序", f.packages, reordered -> {
                            f.packages.clear();
                            f.packages.addAll(reordered);
                            FlipFolderStore.saveDesktopFolders(act, folders);
                            Toast.makeText(act, "排序已实时同步", Toast.LENGTH_SHORT).show();
                            renderDesktopBody(act, p, body);
                        })));

                // 智能排序开关
                card.addView(makeDivider(act, p));
                card.addView(makeSettingRow(act, p, "智能排序（仿内屏常用靠前）",
                        f.smartSort ? "已开启：高频/最近使用的应用自动前移到直达位" : "已关闭：固定按手动顺序显示",
                        v -> {
                            f.smartSort = !f.smartSort;
                            FlipFolderStore.saveDesktopFolders(act, folders);
                            Toast.makeText(act, f.smartSort ? "已开启智能排序" : "已关闭智能排序", Toast.LENGTH_SHORT).show();
                            renderDesktopBody(act, p, body);
                        }));

                // 解散
                card.addView(makeDivider(act, p));
                card.addView(makeDangerRow(act, p, "解散此文件夹", v -> {
                    folders.remove(index);
                    FlipFolderStore.saveDesktopFolders(act, folders);
                    Toast.makeText(act, "已解散「" + f.name + "」", Toast.LENGTH_SHORT).show();
                    renderDesktopBody(act, p, body);
                }));

                body.addView(card);
            }
        }

        // 新建桌面文件夹按钮
        TextView addBtn = new TextView(act);
        addBtn.setText("+ 新建外屏桌面文件夹");
        addBtn.setTextColor(Color.WHITE);
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        addBtn.setTypeface(Typeface.DEFAULT_BOLD);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(0, dp(act, 14), 0, dp(act, 14));
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setCornerRadius(dp(act, 16));
        btnBg.setColor(p.accent);
        addBtn.setBackground(btnBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(act, 20);
        addBtn.setOnClickListener(v -> {
            String defaultName = "文件夹 " + (folders.size() + 1);
            java.util.Map<String, String> allExistingFolderMap = collectOtherDesktopFolderMap(folders, null);
            Set<String> allExistingHiddenPkgs = collectOtherDesktopHiddenPkgs(folders, null);
            openAppPickerOverlay(act, p, "新建桌面文件夹 · 选择应用",
                    Collections.emptyList(), 0, allExistingFolderMap, allExistingHiddenPkgs,
                    Collections.emptySet(), true, selected -> {
                        if (selected.isEmpty()) return;
                        folders.add(new FlipFolderStore.FolderItem(
                                "f_" + System.currentTimeMillis(), defaultName, 1, 1, -1, selected));
                        FlipFolderStore.saveDesktopFolders(act, folders);
                        Toast.makeText(act, "已创建「" + defaultName + "」", Toast.LENGTH_SHORT).show();
                        renderDesktopBody(act, p, body);
                    });
        });
        body.addView(addBtn, blp);
    }

    private static java.util.Map<String, String> collectOtherDesktopFolderMap(
            List<FlipFolderStore.FolderItem> folders, String excludeFolderId) {
        java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
        if (folders == null) return map;
        for (FlipFolderStore.FolderItem item : folders) {
            if (item == null) continue;
            if (excludeFolderId != null && excludeFolderId.equals(item.id)) continue;
            String fname = TextUtils.isEmpty(item.name) ? "其他文件夹" : item.name;
            for (String pkg : item.packages) {
                if (!TextUtils.isEmpty(pkg) && !map.containsKey(pkg)) {
                    map.put(pkg, fname);
                }
            }
        }
        return map;
    }

    private static Set<String> collectOtherDesktopHiddenPkgs(
            List<FlipFolderStore.FolderItem> folders, String excludeFolderId) {
        Set<String> set = new LinkedHashSet<>();
        if (folders == null) return set;
        for (FlipFolderStore.FolderItem item : folders) {
            if (item == null) continue;
            if (excludeFolderId != null && excludeFolderId.equals(item.id)) continue;
            set.addAll(item.hiddenFromDesktop);
        }
        return set;
    }

    private static View buildDesktopPreviewCard(Activity act, Palette p, FlipFolderStore.FolderItem f) {
        LinearLayout wrapper = makeCard(act, p);
        wrapper.setGravity(Gravity.CENTER);
        wrapper.setPadding(dp(act, 16), dp(act, 16), dp(act, 16), dp(act, 16));

        if (!f.isLarge()) {
            // 1×1 标准小文件夹预览
            ImageView iv = new ImageView(act);
            iv.setImageDrawable(FlipFolderStore.renderDesktopFolderIcon(act, f, dp(act, 68), p.dark));
            wrapper.addView(iv, new LinearLayout.LayoutParams(dp(act, 68), dp(act, 68)));
            TextView lbl = new TextView(act);
            lbl.setText(f.name);
            lbl.setTextColor(p.textPrimary);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(act, 6);
            wrapper.addView(lbl, llp);
            return wrapper;
        }

        // 大文件夹预览（支持 2×1, 3×1, 1×2, 2×2, 3×2, 2×3, 3×3）
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(act, 12), dp(act, 12), dp(act, 12), dp(act, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(act, 22));
        bg.setColor(p.subCard);
        bg.setStroke(dp(act, 1), p.divider);
        box.setBackground(bg);

        int iconSize = dp(act, 44);
        int gap = dp(act, 8);
        int directCount = f.directSlotCount();
        int totalSlots = f.colSpan * f.rowSpan;

        for (int r = 0; r < f.rowSpan; r++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            if (r > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = gap;
                row.setLayoutParams(rlp);
            }
            for (int c = 0; c < f.colSpan; c++) {
                int idx = r * f.colSpan + c;
                View cell;
                if (idx < directCount) {
                    String pkg = idx < f.packages.size() ? f.packages.get(idx) : null;
                    cell = buildPreviewIcon(act, p, pkg, iconSize);
                } else {
                    List<String> sub = f.packages.size() > directCount
                            ? f.packages.subList(directCount, Math.min(directCount + 4, f.packages.size()))
                            : Collections.emptyList();
                    if (f.packages.size() == totalSlots && idx < f.packages.size()) {
                        cell = buildPreviewIcon(act, p, f.packages.get(idx), iconSize);
                    } else {
                        cell = buildPreviewMiniCluster(act, p, sub, iconSize);
                    }
                }
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(iconSize, iconSize);
                if (c > 0) clp.leftMargin = gap;
                row.addView(cell, clp);
            }
            box.addView(row);
        }
        wrapper.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrapper;
    }

    private interface SizePicked {
        void onPicked(int colSpan, int rowSpan);
    }

    private static void showSizePickerDialog(Activity act, FlipFolderStore.FolderItem f, SizePicked cb) {
        String[] labels = new String[ALL_DESKTOP_SIZES.length];
        int checked = 0;
        for (int i = 0; i < ALL_DESKTOP_SIZES.length; i++) {
            int c = ALL_DESKTOP_SIZES[i][0];
            int r = ALL_DESKTOP_SIZES[i][1];
            labels[i] = c + "×" + r + (c == 1 && r == 1 ? "（标准小文件夹）" : "（大文件夹）");
            if (f.colSpan == c && f.rowSpan == r) {
                checked = i;
            }
        }
        new AlertDialog.Builder(act)
                .setTitle("选择桌面文件夹尺寸（3 列网格）")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    cb.onPicked(ALL_DESKTOP_SIZES[which][0], ALL_DESKTOP_SIZES[which][1]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== 3. 选应用子页（无预览、支持搜索、已勾选置顶） ====================

    private interface AppsCallback {
        void onDone(List<String> selected);
    }

    private static final class AppEntry {
        final String pkg;
        final String label;
        final String lowerLabel;
        final String lowerPkg;

        AppEntry(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
            this.lowerLabel = label.toLowerCase(Locale.ROOT);
            this.lowerPkg = pkg.toLowerCase(Locale.ROOT);
        }
    }

    private static void openAppPickerOverlay(
            Activity act, Palette p, String title,
            List<String> initial, int maxLimit, AppsCallback cb) {
        // 小部件文件夹选应用时：仍允许选择桌面文件夹里的应用，但标注其所在桌面文件夹名称，且隐藏已去重的桌面标记
        List<FlipFolderStore.FolderItem> desktopFolders = FlipFolderStore.loadDesktopFolders(act);
        java.util.Map<String, String> allDesktopMap = collectOtherDesktopFolderMap(desktopFolders, null);
        Set<String> allDesktopHidden = collectOtherDesktopHiddenPkgs(desktopFolders, null);
        openAppPickerOverlay(act, p, title, initial, maxLimit, allDesktopMap, allDesktopHidden,
                Collections.emptySet(), false, cb);
    }

    private static void openAppPickerOverlay(
            Activity act, Palette p, String title,
            List<String> initial, int maxLimit,
            java.util.Map<String, String> otherFolderMap,
            Set<String> otherHiddenPkgs,
            Set<String> currentFolderHiddenPkgs,
            boolean excludeOtherFolders,
            AppsCallback cb) {
        ViewGroup content = act.findViewById(android.R.id.content);
        if (content == null) return;

        List<AppEntry> allApps = queryLaunchableApps(act);
        final Set<String> chosen = new LinkedHashSet<>();
        for (String p0 : initial) {
            if (FlipFolderStore.isPackageInstalled(act, p0)) {
                chosen.add(p0);
            }
        }
        // 兜底：若某已安装应用无桌面 Launcher 入口但已在文件夹中，仍将其补入列表允许用户取消勾选
        Set<String> allListedPkgs = new LinkedHashSet<>();
        for (AppEntry e : allApps) {
            allListedPkgs.add(e.pkg);
        }
        for (String cp : chosen) {
            if (!allListedPkgs.contains(cp)) {
                allApps.add(new AppEntry(cp, FlipFolderStore.loadAppLabel(act, cp)));
            }
        }
        final java.util.Map<String, String> otherMap = otherFolderMap != null
                ? otherFolderMap : Collections.emptyMap();
        final Set<String> curHidden = currentFolderHiddenPkgs != null
                ? currentFolderHiddenPkgs : Collections.emptySet();
        // 计算当前外屏桌面上「实际可见」的独立单图标集合（扣除所有文件夹已勾选隐藏的图标）
        final Set<String> visibleOuterDesktopPkgs = new LinkedHashSet<>(FlipFolderStore.loadOuterDesktopPackages(act));
        if (otherHiddenPkgs != null) {
            visibleOuterDesktopPkgs.removeAll(otherHiddenPkgs);
        }
        visibleOuterDesktopPkgs.removeAll(curHidden);

        int excludedCountTmp = 0;
        if (excludeOtherFolders && !otherMap.isEmpty()) {
            for (AppEntry e : allApps) {
                if (!chosen.contains(e.pkg) && otherMap.containsKey(e.pkg)) {
                    excludedCountTmp++;
                }
            }
        }
        final int excludedCount = excludedCountTmp;

        FrameLayout overlay = new FrameLayout(act);
        overlay.setBackgroundColor(p.bg);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setFocusableInTouchMode(true);
        overlay.setElevation(dp(act, 40));

        LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);
        applySystemBarInsets(act, page);

        final Object[] backHandle = new Object[1];
        Runnable dismiss = () -> {
            unregisterBackCallback(act, backHandle[0]);
            backHandle[0] = null;
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
        };
        backHandle[0] = registerBackCallback(act, dismiss);
        overlay.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                dismiss.run();
                return true;
            }
            return false;
        });

        // 顶部栏 + 保存按钮
        LinearLayout topBar = (LinearLayout) buildTopBar(act, p, title, dismiss);
        TextView saveBtn = new TextView(act);
        saveBtn.setText("保存");
        saveBtn.setTextColor(p.accent);
        saveBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        saveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveBtn.setPadding(dp(act, 12), dp(act, 6), dp(act, 4), dp(act, 6));
        saveBtn.setOnClickListener(v -> {
            dismiss.run();
            cb.onDone(new ArrayList<>(chosen));
        });
        topBar.addView(saveBtn);
        page.addView(topBar);

        // 搜索框
        EditText searchEt = new EditText(act);
        searchEt.setHint("搜索应用名称或包名...");
        searchEt.setHintTextColor(p.textSecondary);
        searchEt.setTextColor(p.textPrimary);
        searchEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        searchEt.setSingleLine(true);
        searchEt.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(dp(act, 14));
        searchBg.setColor(p.card);
        searchEt.setBackground(searchBg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(act, 16);
        slp.rightMargin = dp(act, 16);
        slp.bottomMargin = dp(act, 10);
        page.addView(searchEt, slp);

        TextView countHint = new TextView(act);
        countHint.setTextColor(p.textSecondary);
        countHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        countHint.setPadding(dp(act, 20), 0, dp(act, 20), dp(act, 8));
        page.addView(countHint);

        ScrollView scroll = new ScrollView(act);
        LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(act, 16), 0, dp(act, 16), dp(act, 24));
        scroll.addView(listBox);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Runnable updateCountHint = () -> {
            String base = maxLimit > 0
                    ? "已选 " + chosen.size() + " / " + maxLimit + "（已勾选自动置顶）"
                    : "已选 " + chosen.size() + " 个应用（已勾选自动置顶）";
            if (excludedCount > 0) {
                base += "\n已自动过滤其他文件夹中的 " + excludedCount + " 个应用（避免重复归类）";
            }
            countHint.setText(base);
        };

        Runnable rebuildList = new Runnable() {
            @Override
            public void run() {
                String q = searchEt.getText() != null
                        ? searchEt.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
                updateCountHint.run();

                List<AppEntry> checkedApps = new ArrayList<>();
                List<AppEntry> uncheckedApps = new ArrayList<>();
                for (AppEntry e : allApps) {
                    // 排除已在其他桌面文件夹中的应用（当前文件夹已选中的仍保留以便取消勾选）
                    if (excludeOtherFolders && !chosen.contains(e.pkg) && otherMap.containsKey(e.pkg)) {
                        continue;
                    }
                    if (!TextUtils.isEmpty(q) && !e.lowerLabel.contains(q) && !e.lowerPkg.contains(q)) {
                        continue;
                    }
                    if (chosen.contains(e.pkg)) {
                        checkedApps.add(e);
                    } else {
                        uncheckedApps.add(e);
                    }
                }
                List<AppEntry> merged = new ArrayList<>(checkedApps.size() + uncheckedApps.size());
                merged.addAll(checkedApps);
                merged.addAll(uncheckedApps);

                listBox.removeAllViews();
                LinearLayout card = makeCard(act, p);
                for (int i = 0; i < merged.size(); i++) {
                    AppEntry e = merged.get(i);
                    if (i > 0) card.addView(makeDivider(act, p));
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));

                    ImageView iv = new ImageView(act);
                    Drawable icon = FlipFolderStore.loadAppIcon(act, e.pkg);
                    if (icon != null) iv.setImageDrawable(icon);
                    row.addView(iv, new LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)));

                    LinearLayout texts = new LinearLayout(act);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    tlp.leftMargin = dp(act, 12);

                    TextView nameTv = new TextView(act);
                    final boolean onDesktop = visibleOuterDesktopPkgs.contains(e.pkg);
                    final boolean hiddenHere = curHidden.contains(e.pkg);
                    final String inOtherFolderName = otherMap.get(e.pkg);
                    nameTv.setText(e.label);
                    nameTv.setTextColor(p.textPrimary);
                    nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    nameTv.setSingleLine(true);
                    nameTv.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(nameTv);

                    if (hiddenHere) {
                        TextView badgeTv = new TextView(act);
                        badgeTv.setText("已从桌面隐藏（仅在文件夹内显示）");
                        badgeTv.setTextColor(0xFF2E9E5B);
                        badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        badgeTv.setSingleLine(true);
                        texts.addView(badgeTv);
                    } else if (onDesktop) {
                        TextView badgeTv = new TextView(act);
                        badgeTv.setText("桌面已有此图标");
                        badgeTv.setTextColor(p.accent);
                        badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        badgeTv.setSingleLine(true);
                        texts.addView(badgeTv);
                    }
                    if (!TextUtils.isEmpty(inOtherFolderName)) {
                        TextView otherTv = new TextView(act);
                        otherTv.setText("已在「" + inOtherFolderName + "」文件夹中");
                        otherTv.setTextColor(0xFFE68A00);
                        otherTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        otherTv.setSingleLine(true);
                        texts.addView(otherTv);
                    }

                    TextView pkgTv = new TextView(act);
                    pkgTv.setText(e.pkg);
                    pkgTv.setTextColor(p.textSecondary);
                    pkgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    pkgTv.setSingleLine(true);
                    pkgTv.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(pkgTv);
                    row.addView(texts, tlp);

                    CheckBox cbBox = new CheckBox(act);
                    cbBox.setChecked(chosen.contains(e.pkg));
                    cbBox.setClickable(false);
                    cbBox.setFocusable(false);
                    row.addView(cbBox);

                    row.setOnClickListener(v -> {
                        if (chosen.contains(e.pkg)) {
                            chosen.remove(e.pkg);
                            cbBox.setChecked(false);
                        } else {
                            if (maxLimit > 0 && chosen.size() >= maxLimit) {
                                Toast.makeText(act, "最多选择 " + maxLimit + " 个应用", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            chosen.add(e.pkg);
                            cbBox.setChecked(true);
                        }
                        updateCountHint.run();
                    });
                    card.addView(row);
                }
                listBox.addView(card);
            }
        };

        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                rebuildList.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        rebuildList.run();

        overlay.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.requestFocus();
    }

    // ==================== 3.5. 可选从桌面去掉文件夹内已有图标子页 ====================

    private static void openHideDesktopIconsOverlay(
            Activity act, Palette p, FlipFolderStore.FolderItem folder,
            java.util.Map<String, String> otherFolderMap, Set<String> otherHiddenPkgs, AppsCallback cb) {
        ViewGroup content = act.findViewById(android.R.id.content);
        if (content == null || folder == null) return;

        final Set<String> hidden = new LinkedHashSet<>(folder.hiddenFromDesktop);
        final Set<String> rawOuterDesktopPkgs = new LinkedHashSet<>(FlipFolderStore.loadOuterDesktopPackages(act));
        if (otherHiddenPkgs != null) {
            rawOuterDesktopPkgs.removeAll(otherHiddenPkgs);
        }
        final java.util.Map<String, String> otherMap = otherFolderMap != null
                ? otherFolderMap : Collections.emptyMap();
        // 过滤仅属于其他文件夹的重复项，同时统计被排除的数量用于顶部提示
        final List<String> displayPkgs = new ArrayList<>();
        int excludedOtherCntTmp = 0;
        for (String pkg : folder.packages) {
            if (!otherMap.containsKey(pkg) || hidden.contains(pkg)) {
                displayPkgs.add(pkg);
            } else {
                excludedOtherCntTmp++;
            }
        }
        final int excludedOtherCnt = excludedOtherCntTmp;

        FrameLayout overlay = new FrameLayout(act);
        overlay.setBackgroundColor(p.bg);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setFocusableInTouchMode(true);
        overlay.setElevation(dp(act, 40));

        LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);
        applySystemBarInsets(act, page);

        final Object[] backHandle = new Object[1];
        Runnable dismiss = () -> {
            unregisterBackCallback(act, backHandle[0]);
            backHandle[0] = null;
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
        };
        backHandle[0] = registerBackCallback(act, dismiss);
        overlay.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                dismiss.run();
                return true;
            }
            return false;
        });

        LinearLayout topBar = (LinearLayout) buildTopBar(act, p, "从桌面隐藏「" + folder.name + "」图标", dismiss);
        TextView saveBtn = new TextView(act);
        saveBtn.setText("保存");
        saveBtn.setTextColor(p.accent);
        saveBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        saveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveBtn.setPadding(dp(act, 12), dp(act, 6), dp(act, 4), dp(act, 6));
        saveBtn.setOnClickListener(v -> {
            dismiss.run();
            cb.onDone(new ArrayList<>(hidden));
        });
        topBar.addView(saveBtn);
        page.addView(topBar);

        // 顶部快捷操作栏（全选桌面已有 / 全部取消）
        LinearLayout quickBar = new LinearLayout(act);
        quickBar.setOrientation(LinearLayout.HORIZONTAL);
        quickBar.setGravity(Gravity.CENTER_VERTICAL);
        quickBar.setPadding(dp(act, 16), dp(act, 4), dp(act, 16), dp(act, 10));

        TextView hintTv = new TextView(act);
        hintTv.setTextColor(p.textSecondary);
        hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        quickBar.addView(hintTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ScrollView scroll = new ScrollView(act);
        LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(act, 16), 0, dp(act, 16), dp(act, 24));
        scroll.addView(listBox);

        Runnable updateHideHint = () -> {
            String msg = "勾选后从外屏桌面隐藏独立图标（已选 " + hidden.size() + " / " + displayPkgs.size() + "）";
            if (excludedOtherCnt > 0) {
                msg += "\n已自动排除其他文件夹中的 " + excludedOtherCnt + " 个应用";
            }
            hintTv.setText(msg);
        };

        Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                updateHideHint.run();
                listBox.removeAllViews();
                LinearLayout card = makeCard(act, p);
                for (int i = 0; i < displayPkgs.size(); i++) {
                    String pkg = displayPkgs.get(i);
                    if (i > 0) card.addView(makeDivider(act, p));
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));

                    ImageView iv = new ImageView(act);
                    Drawable icon = FlipFolderStore.loadAppIcon(act, pkg);
                    if (icon != null) iv.setImageDrawable(icon);
                    row.addView(iv, new LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)));

                    LinearLayout texts = new LinearLayout(act);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    tlp.leftMargin = dp(act, 12);

                    String label = FlipFolderStore.loadAppLabel(act, pkg);
                    final boolean existsInDesktopDb = rawOuterDesktopPkgs.contains(pkg);
                    final String inOtherFolderName = otherMap.get(pkg);

                    TextView nameTv = new TextView(act);
                    nameTv.setText(label);
                    nameTv.setTextColor(p.textPrimary);
                    nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    nameTv.setSingleLine(true);
                    nameTv.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(nameTv);

                    TextView statusTv = new TextView(act);
                    statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    statusTv.setSingleLine(true);
                    Runnable refreshStatus = () -> {
                        if (hidden.contains(pkg)) {
                            statusTv.setText("已从桌面隐藏（取消勾选可恢复独立图标）");
                            statusTv.setTextColor(0xFF2E9E5B);
                        } else if (existsInDesktopDb) {
                            statusTv.setText("桌面已有此独立图标");
                            statusTv.setTextColor(p.accent);
                        } else {
                            statusTv.setText("当前桌面无独立图标");
                            statusTv.setTextColor(p.textSecondary);
                        }
                    };
                    refreshStatus.run();
                    texts.addView(statusTv);

                    if (!TextUtils.isEmpty(inOtherFolderName)) {
                        TextView otherTv = new TextView(act);
                        otherTv.setText("同时也在「" + inOtherFolderName + "」文件夹中");
                        otherTv.setTextColor(0xFFE68A00);
                        otherTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        otherTv.setSingleLine(true);
                        texts.addView(otherTv);
                    }

                    TextView pkgTv = new TextView(act);
                    pkgTv.setText(pkg);
                    pkgTv.setTextColor(p.textSecondary);
                    pkgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    pkgTv.setSingleLine(true);
                    pkgTv.setEllipsize(TextUtils.TruncateAt.END);
                    texts.addView(pkgTv);
                    row.addView(texts, tlp);

                    CheckBox cbBox = new CheckBox(act);
                    cbBox.setChecked(hidden.contains(pkg));
                    cbBox.setClickable(false);
                    cbBox.setFocusable(false);
                    row.addView(cbBox);

                    row.setOnClickListener(v -> {
                        if (hidden.contains(pkg)) {
                            hidden.remove(pkg);
                            cbBox.setChecked(false);
                        } else {
                            hidden.add(pkg);
                            cbBox.setChecked(true);
                        }
                        refreshStatus.run();
                        updateHideHint.run();
                    });
                    card.addView(row);
                }
                listBox.addView(card);
            }
        };

        quickBar.addView(makeOrderBtn(act, p, "全选", v -> {
            hidden.addAll(displayPkgs);
            rebuild.run();
        }));
        quickBar.addView(makeOrderBtn(act, p, "清空", v -> {
            hidden.clear();
            rebuild.run();
        }));

        page.addView(quickBar);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rebuild.run();

        overlay.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.requestFocus();
    }

    // ==================== 4. 独立应用排序子页 ====================

    private static void openReorderOverlay(
            Activity act, Palette p, String title,
            List<String> initial, AppsCallback cb) {
        ViewGroup content = act.findViewById(android.R.id.content);
        if (content == null) return;

        List<String> working = new ArrayList<>(initial);
        FrameLayout overlay = new FrameLayout(act);
        overlay.setBackgroundColor(p.bg);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setFocusableInTouchMode(true);
        overlay.setElevation(dp(act, 40));

        LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);
        applySystemBarInsets(act, page);

        final Object[] backHandle = new Object[1];
        Runnable dismiss = () -> {
            unregisterBackCallback(act, backHandle[0]);
            backHandle[0] = null;
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
        };
        backHandle[0] = registerBackCallback(act, dismiss);
        overlay.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                dismiss.run();
                return true;
            }
            return false;
        });

        LinearLayout topBar = (LinearLayout) buildTopBar(act, p, title, dismiss);
        TextView saveBtn = new TextView(act);
        saveBtn.setText("保存");
        saveBtn.setTextColor(p.accent);
        saveBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        saveBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveBtn.setPadding(dp(act, 12), dp(act, 6), dp(act, 4), dp(act, 6));
        saveBtn.setOnClickListener(v -> {
            dismiss.run();
            cb.onDone(working);
        });
        topBar.addView(saveBtn);
        page.addView(topBar);

        ScrollView scroll = new ScrollView(act);
        LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(act, 16), dp(act, 8), dp(act, 16), dp(act, 24));
        scroll.addView(listBox);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                listBox.removeAllViews();
                LinearLayout card = makeCard(act, p);
                for (int i = 0; i < working.size(); i++) {
                    final int idx = i;
                    String pkg = working.get(i);
                    if (i > 0) card.addView(makeDivider(act, p));
                    LinearLayout row = new LinearLayout(act);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(act, 14), dp(act, 10), dp(act, 12), dp(act, 10));

                    TextView num = new TextView(act);
                    num.setText(String.valueOf(i + 1));
                    num.setTextColor(p.textSecondary);
                    num.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    num.setGravity(Gravity.CENTER);
                    row.addView(num, new LinearLayout.LayoutParams(dp(act, 24), ViewGroup.LayoutParams.WRAP_CONTENT));

                    ImageView iv = new ImageView(act);
                    Drawable icon = FlipFolderStore.loadAppIcon(act, pkg);
                    if (icon != null) iv.setImageDrawable(icon);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(act, 34), dp(act, 34));
                    ilp.leftMargin = dp(act, 6);
                    row.addView(iv, ilp);

                    TextView tv = new TextView(act);
                    tv.setText(FlipFolderStore.loadAppLabel(act, pkg));
                    tv.setTextColor(p.textPrimary);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    tlp.leftMargin = dp(act, 12);
                    row.addView(tv, tlp);

                    if (idx > 0) {
                        row.addView(makeOrderBtn(act, p, "↑", v -> {
                            Collections.swap(working, idx, idx - 1);
                            run();
                        }));
                    }
                    if (idx < working.size() - 1) {
                        row.addView(makeOrderBtn(act, p, "↓", v -> {
                            Collections.swap(working, idx, idx + 1);
                            run();
                        }));
                    }
                    if (idx > 0) {
                        row.addView(makeOrderBtn(act, p, "顶", v -> {
                            String item = working.remove(idx);
                            working.add(0, item);
                            run();
                        }));
                    }
                    card.addView(row);
                }
                listBox.addView(card);
            }
        };
        rebuild.run();

        overlay.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.requestFocus();
    }

    private static View makeOrderBtn(Activity act, Palette p, String text, View.OnClickListener l) {
        TextView btn = new TextView(act);
        btn.setText(text);
        btn.setTextColor(p.accent);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(act, 10));
        bg.setColor(p.chipBg);
        btn.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(act, 6);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(l);
        return btn;
    }

    // ==================== UI 公共积木 ====================

    private static View buildPreviewIcon(Activity act, Palette p, String pkg, int sizePx) {
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (pkg != null) {
            Drawable d = FlipFolderStore.loadAppIcon(act, pkg);
            if (d != null) {
                iv.setImageDrawable(d);
                return iv;
            }
        }
        GradientDrawable ph = new GradientDrawable();
        ph.setCornerRadius(sizePx * 0.24f);
        ph.setColor(p.divider);
        iv.setBackground(ph);
        return iv;
    }

    private static View buildPreviewMiniCluster(Activity act, Palette p, List<String> pkgs, int sizePx) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = Math.max(3, sizePx / 10);
        int gap = Math.max(2, sizePx / 14);
        int sub = (sizePx - pad * 2 - gap) / 2;
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(sizePx * 0.24f);
        bg.setColor(p.divider);
        box.setBackground(bg);

        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            if (r > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = gap;
                row.setLayoutParams(rlp);
            }
            for (int c = 0; c < 2; c++) {
                int idx = r * 2 + c;
                ImageView iv = new ImageView(act);
                if (idx < pkgs.size()) {
                    Drawable d = FlipFolderStore.loadAppIcon(act, pkgs.get(idx));
                    if (d != null) iv.setImageDrawable(d);
                }
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(sub, sub);
                if (c > 0) ilp.leftMargin = gap;
                row.addView(iv, ilp);
            }
            box.addView(row);
        }
        return box;
    }

    private static TextView buildSectionLabel(Activity act, Palette p, String text) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(act, 14);
        lp.bottomMargin = dp(act, 8);
        lp.leftMargin = dp(act, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static LinearLayout makeCard(Activity act, Palette p) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(act, 18));
        bg.setColor(p.card);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(lp);
        return card;
    }

    private static View makeDivider(Activity act, Palette p) {
        View v = new View(act);
        v.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = dp(act, 16);
        lp.rightMargin = dp(act, 16);
        v.setLayoutParams(lp);
        return v;
    }

    private static View makeSettingRow(Activity act, Palette p, String title, String summary, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 14));
        row.setOnClickListener(l);

        LinearLayout texts = new LinearLayout(act);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(act);
        t1.setText(title);
        t1.setTextColor(p.textPrimary);
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        texts.addView(t1);

        if (!TextUtils.isEmpty(summary)) {
            TextView t2 = new TextView(act);
            t2.setText(summary);
            t2.setTextColor(p.textSecondary);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp2.topMargin = dp(act, 2);
            texts.addView(t2, lp2);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(act);
        arrow.setText("›");
        arrow.setTextColor(p.textSecondary);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        row.addView(arrow);
        return row;
    }

    private static View makeDangerRow(Activity act, Palette p, String title, View.OnClickListener l) {
        TextView tv = new TextView(act);
        tv.setText(title);
        tv.setTextColor(p.danger);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 14));
        tv.setOnClickListener(l);
        return tv;
    }

    private static List<AppEntry> queryLaunchableApps(Context ctx) {
        List<AppEntry> out = new ArrayList<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(q, 0);
            Set<String> seen = new LinkedHashSet<>();
            for (ResolveInfo ri : infos) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (TextUtils.isEmpty(pkg) || !seen.add(pkg)) continue;
                if ("com.miui.fliphome".equals(pkg)) continue;
                CharSequence labelCs = ri.loadLabel(pm);
                String label = !TextUtils.isEmpty(labelCs) ? labelCs.toString() : pkg;
                out.add(new AppEntry(pkg, label));
            }
            Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    /** 兼容 Edge-to-Edge 与外屏小窗：严格避让顶部状态栏与底部导航栏，不再顶到状态栏 */
    private static void applySystemBarInsets(Activity act, View target) {
        int fallbackTop = dp(act, 36);
        try {
            int resId = act.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (resId > 0) {
                fallbackTop = Math.max(fallbackTop, act.getResources().getDimensionPixelSize(resId));
            }
        } catch (Throwable ignored) {
        }
        final int initTop = fallbackTop;
        target.setPadding(0, initTop, 0, dp(act, 16));
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            target.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                int top = Math.max(initTop, sys.top);
                int bottom = Math.max(dp(act, 12), sys.bottom);
                v.setPadding(sys.left, top, sys.right, bottom);
                return insets;
            });
            target.requestApplyInsets();
        }
    }

    /** 注册 Android 13+ OnBackInvokedCallback(PRIORITY_OVERLAY)，彻底解决手势返回直接退出 App */
    private static Object registerBackCallback(Activity act, Runnable onBack) {
        if (act == null || onBack == null || android.os.Build.VERSION.SDK_INT < 33) {
            return null;
        }
        try {
            android.window.OnBackInvokedCallback cb = onBack::run;
            act.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb);
            return cb;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void unregisterBackCallback(Activity act, Object handle) {
        if (act == null || handle == null || android.os.Build.VERSION.SDK_INT < 33) {
            return;
        }
        try {
            if (handle instanceof android.window.OnBackInvokedCallback) {
                act.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (android.window.OnBackInvokedCallback) handle);
            }
        } catch (Throwable ignored) {
        }
    }
}
