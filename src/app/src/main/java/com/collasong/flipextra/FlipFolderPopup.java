package com.collasong.flipextra;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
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
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 仿 HyperOS 外屏桌面文件夹毛玻璃展开弹层：
 * - 严格规避摄像头与左侧小部件区域（按 RecyclerView 安全区域精确定位）
 * - 颜色与外屏浅/深壁纸（isWhiteMode）实时同步
 * - 支持弹层内长按图标拖动自动换位
 */
public final class FlipFolderPopup {

    private static final String TAG = "FlipExtra/FolderPopup";
    private static final int OVERLAY_TAG_ID = 0x5F464C44;

    private static volatile FrameLayout sActiveBackdrop;
    private static volatile View sActiveCard;
    private static volatile Runnable sActiveDismiss;
    private static volatile boolean sSwallowUntilUp = false;

    public static boolean isInterceptingTouch() {
        return sActiveBackdrop != null || sSwallowUntilUp;
    }

    /**
     * 在 Activity.dispatchTouchEvent 入口拦截全部触摸事件：
     * - 点击/触摸文件夹卡片外部任意区域：立即关闭弹窗，并吞掉本次手势直到抬手，彻底防止底层 FlipHome 滑动或触发多任务；
     * - 触摸文件夹卡片内部：仅转发给弹窗自身视图树，严禁透传给底层桌面。
     */
    public static boolean dispatchActivityTouch(MotionEvent ev) {
        if (ev == null) {
            return false;
        }
        int act = ev.getActionMasked();
        if (sSwallowUntilUp) {
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                sSwallowUntilUp = false;
            }
            return true;
        }
        FrameLayout backdrop = sActiveBackdrop;
        if (backdrop == null) {
            return false;
        }
        if (act == MotionEvent.ACTION_DOWN) {
            View card = sActiveCard;
            boolean insideCard = false;
            if (card != null && card.getWidth() > 0 && card.getHeight() > 0) {
                int[] loc = new int[2];
                card.getLocationOnScreen(loc);
                float rx = ev.getRawX();
                float ry = ev.getRawY();
                insideCard = rx >= loc[0] && rx <= loc[0] + card.getWidth()
                        && ry >= loc[1] && ry <= loc[1] + card.getHeight();
            }
            if (!insideCard) {
                sSwallowUntilUp = true;
                Runnable d = sActiveDismiss;
                if (d != null) {
                    d.run();
                }
                return true;
            }
        }
        try {
            backdrop.dispatchTouchEvent(ev);
        } catch (Throwable ignored) {
        }
        return true;
    }

    private FlipFolderPopup() {
    }

    /**
     * @param anchor        触发视图
     * @param safeBoundsView 桌面安全区容器（例如 RecyclerView），用于严格规避左侧摄像头/小部件区域
     * @param folder        文件夹数据
     * @param isWhiteMode   true=深色壁纸(白字/深毛玻璃)，false=浅色壁纸(黑字/浅毛玻璃)
     * @param onOrderChanged 内部图标拖动换位后的回调
     */
    public static void show(
            View anchor,
            View safeBoundsView,
            FlipFolderStore.FolderItem folder,
            boolean isWhiteMode,
            Runnable onOrderChanged) {
        if (anchor == null || folder == null) {
            return;
        }
        try {
            View rootView = anchor.getRootView();
            if (!(rootView instanceof ViewGroup)) {
                Log.w(TAG, "anchor rootView is not a ViewGroup");
                return;
            }
            ViewGroup host = (ViewGroup) rootView;
            Context ctx = anchor.getContext();

            View existing = host.findViewById(OVERLAY_TAG_ID);
            if (existing != null) {
                host.removeView(existing);
            }

            // 计算安全区（严格规避摄像头与小部件区域）
            int hostW = host.getWidth();
            int hostH = host.getHeight();
            if (hostW <= 0) hostW = ctx.getResources().getDisplayMetrics().widthPixels;
            if (hostH <= 0) hostH = ctx.getResources().getDisplayMetrics().heightPixels;

            Rect safeRect = computeSafeRect(host, safeBoundsView, hostW, hostH, ctx);

            final boolean darkGlass = isWhiteMode;
            final int textColor = darkGlass ? 0xFFFFFFFF : 0xFF1A1C20;
            final int shadowColor = darkGlass ? 0x70000000 : 0x00000000;
            final int cardBgColor = darkGlass ? 0x5AFFFFFF : 0x8CEEF1F6;
            final int strokeColor = darkGlass ? 0x55FFFFFF : 0x30000000;

            // 仿 HyperOS 官方：展开文件夹时对底层桌面 RecyclerView 施加实时 RenderEffect 高斯模糊，彻底消除透字/图标重影
            final View blurTarget = safeBoundsView != null ? safeBoundsView : null;
            if (blurTarget != null && android.os.Build.VERSION.SDK_INT >= 31) {
                try {
                    blurTarget.setRenderEffect(RenderEffect.createBlurEffect(46f, 46f, Shader.TileMode.CLAMP));
                } catch (Throwable ignored) {
                }
            }

            FrameLayout backdrop = new FrameLayout(ctx);
            backdrop.setId(OVERLAY_TAG_ID);
            backdrop.setBackgroundColor(darkGlass ? 0x24000000 : 0x14000000);
            backdrop.setClickable(true);
            backdrop.setFocusable(true);
            backdrop.setElevation(220f);

            final android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            final android.hardware.display.DisplayManager.DisplayListener[] dispListener =
                    new android.hardware.display.DisplayManager.DisplayListener[1];
            final android.view.ViewTreeObserver.OnGlobalLayoutListener[] globalListener =
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener[1];

            final Runnable dismiss = () -> {
                if (sActiveBackdrop == backdrop) {
                    sActiveBackdrop = null;
                    sActiveCard = null;
                    sActiveDismiss = null;
                }
                if (dm != null && dispListener[0] != null) {
                    try {
                        dm.unregisterDisplayListener(dispListener[0]);
                    } catch (Throwable ignored) {
                    }
                    dispListener[0] = null;
                }
                if (globalListener[0] != null) {
                    try {
                        host.getViewTreeObserver().removeOnGlobalLayoutListener(globalListener[0]);
                    } catch (Throwable ignored) {
                    }
                    globalListener[0] = null;
                }
                if (blurTarget != null && android.os.Build.VERSION.SDK_INT >= 31) {
                    try {
                        blurTarget.setRenderEffect(null);
                    } catch (Throwable ignored) {
                    }
                }
                backdrop.animate().alpha(0f).setDuration(140)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            if (backdrop.getParent() instanceof ViewGroup) {
                                ((ViewGroup) backdrop.getParent()).removeView(backdrop);
                            }
                        }).start();
            };
            backdrop.setOnClickListener(v -> dismiss.run());
            backdrop.setOnTouchListener((v, ev) -> {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_UP) {
                    dismiss.run();
                }
                return true;
            });

            int marginH = dp(ctx, 8);
            int marginV = dp(ctx, 14);
            int cardW = Math.max(dp(ctx, 210), safeRect.width() - marginH * 2);
            int maxCardH = Math.max(dp(ctx, 220), safeRect.height() - marginV * 2);

            LinearLayout container = new LinearLayout(ctx);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setGravity(Gravity.CENTER_HORIZONTAL);
            container.setClickable(false);

            // 标题放在毛玻璃卡片上方（与 HyperOS 官方展开文件夹一致）
            TextView titleTv = new TextView(ctx);
            titleTv.setText(TextUtils.isEmpty(folder.name) ? "文件夹" : folder.name);
            titleTv.setTextColor(textColor);
            titleTv.setShadowLayer(4f, 0f, 1.5f, shadowColor);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.bottomMargin = dp(ctx, 10);
            container.addView(titleTv, tlp);

            // 毛玻璃卡片：padding 放在内部 grid 上而非 card 上，让滚动图标顺滑贴合 24dp 圆角边缘并用柔和渐隐，彻底消除上下平切缺口
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(0, 0, 0, 0);
            card.setClickable(true);
            card.setOnTouchListener((v, ev) -> {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                return false;
            });
            card.setClipChildren(true);
            card.setClipToPadding(true);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(ctx, 24));
            bg.setColor(darkGlass ? 0x6630333B : 0xA8F2F4F8);
            bg.setStroke(dp(ctx, 1), strokeColor);
            card.setBackground(bg);
            WidgetGlassHook.applyNativeGlassToCard(card, !darkGlass, dp(ctx, 24));
            // 叠加柔和玻璃底色与描边，确保无论壁纸明暗都有清晰温润的玻璃卡片轮廓
            card.setBackground(bg);
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(ctx, 24));
                }
            });
            card.setClipToOutline(true);

            // 3 列应用网格（图标尺寸、间距与字色阴影对齐外屏桌面原版图标；滚动区域撑满卡片并开启柔和渐隐边缘）
            ScrollView scroll = new ScrollView(ctx);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setVerticalFadingEdgeEnabled(true);
            scroll.setFadingEdgeLength(dp(ctx, 18));
            scroll.setClipChildren(true);
            scroll.setClipToPadding(false);
            LinearLayout grid = new LinearLayout(ctx);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setPadding(dp(ctx, 14), dp(ctx, 16), dp(ctx, 14), dp(ctx, 16));
            grid.setClipChildren(false);
            grid.setClipToPadding(false);
            scroll.addView(grid);

            final java.util.List<View> cellViews = new java.util.ArrayList<>();

            Runnable populateGrid = new Runnable() {
                @Override
                public void run() {
                    grid.removeAllViews();
                    cellViews.clear();
                    List<String> pkgs = folder.packages;
                    int cols = 3;
                    int iconSize = Math.min(dp(ctx, 54), Math.max(dp(ctx, 42), (cardW - dp(ctx, 56)) / 3));
                    int rows = (pkgs.size() + cols - 1) / cols;

                    for (int r = 0; r < rows; r++) {
                        LinearLayout row = new LinearLayout(ctx);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setWeightSum(cols);
                        row.setClipChildren(false);
                        row.setClipToPadding(false);
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        if (r > 0) rlp.topMargin = dp(ctx, 12);
                        row.setLayoutParams(rlp);

                        for (int c = 0; c < cols; c++) {
                            int idx = r * cols + c;
                            LinearLayout cell = new LinearLayout(ctx);
                            cell.setOrientation(LinearLayout.VERTICAL);
                            cell.setGravity(Gravity.CENTER_HORIZONTAL);
                            cell.setPadding(dp(ctx, 3), dp(ctx, 2), dp(ctx, 3), dp(ctx, 2));
                            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

                            if (idx < pkgs.size()) {
                                final String pkg = pkgs.get(idx);
                                ImageView iv = new ImageView(ctx);
                                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                                Drawable icon = FlipFolderStore.loadAppIcon(ctx, pkg);
                                if (icon != null) iv.setImageDrawable(icon);
                                final float rad = iconSize * 0.24f;
                                iv.setOutlineProvider(new ViewOutlineProvider() {
                                    @Override
                                    public void getOutline(View view, Outline outline) {
                                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
                                    }
                                });
                                iv.setClipToOutline(true);
                                cell.addView(iv, new LinearLayout.LayoutParams(iconSize, iconSize));

                                TextView label = new TextView(ctx);
                                label.setText(FlipFolderStore.loadAppLabel(ctx, pkg));
                                label.setTextColor(textColor);
                                label.setShadowLayer(3f, 0f, 1f, shadowColor);
                                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                                label.setSingleLine(true);
                                label.setEllipsize(TextUtils.TruncateAt.END);
                                label.setGravity(Gravity.CENTER);
                                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                llp.topMargin = dp(ctx, 5);
                                cell.addView(label, llp);

                                cell.setOnClickListener(v -> {
                                    dismiss.run();
                                    FlipFolderStore.launchApp(ctx, pkg);
                                    if (FlipFolderStore.recordSmartLaunch(ctx, folder, false, pkg)
                                            && onOrderChanged != null) {
                                        onOrderChanged.run();
                                    }
                                });

                                cellViews.add(cell);

                                // 精准落点跨行拖拽换位（按松手坐标吸附最近目标格，不裁剪不消失）
                                attachGridDragReorder(ctx, cell, idx, cellViews, folder, () -> {
                                    FlipFolderStore.updateDesktopFolderInPlace(ctx, folder);
                                    run();
                                    if (onOrderChanged != null) onOrderChanged.run();
                                });
                            }
                            row.addView(cell, clp);
                        }
                        grid.addView(row);
                    }
                }
            };
            populateGrid.run();

            card.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            container.addView(card, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // 精确定位在安全区内部居中，绝对不侵入左侧摄像头/小部件区域
            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            cardLp.leftMargin = safeRect.left + (safeRect.width() - cardW) / 2;
            int estH = Math.min(maxCardH, dp(ctx, 130) + ((folder.packages.size() + 2) / 3) * dp(ctx, 88));
            cardLp.topMargin = safeRect.top + Math.max(marginV, (safeRect.height() - estH) / 2);

            backdrop.addView(container, cardLp);
            host.addView(backdrop, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            sActiveBackdrop = backdrop;
            sActiveCard = card;
            sActiveDismiss = dismiss;
            sSwallowUntilUp = false;

            // 监听 180° 旋转（DisplayListener + GlobalLayoutListener）：因为 180° 旋转宽高不变且 FlipHome 可能用 padding/translation 移位
            final Runnable reposition = () -> {
                if (backdrop.getParent() == null) return;
                int hw = host.getWidth();
                int hh = host.getHeight();
                if (hw <= 0 || hh <= 0) return;
                Rect sr = computeSafeRect(host, safeBoundsView, hw, hh, ctx);
                int cw = Math.max(dp(ctx, 210), sr.width() - marginH * 2);
                int maxH = Math.max(dp(ctx, 220), sr.height() - marginV * 2);
                int eH = Math.min(maxH, dp(ctx, 130) + ((folder.packages.size() + 2) / 3) * dp(ctx, 88));
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) container.getLayoutParams();
                int newLeft = sr.left + (sr.width() - cw) / 2;
                int newTop = sr.top + Math.max(marginV, (sr.height() - eH) / 2);
                if (lp.width != cw || lp.leftMargin != newLeft || lp.topMargin != newTop) {
                    lp.width = cw;
                    lp.leftMargin = newLeft;
                    lp.topMargin = newTop;
                    container.setLayoutParams(lp);
                }
            };
            globalListener[0] = () -> backdrop.post(reposition);
            host.getViewTreeObserver().addOnGlobalLayoutListener(globalListener[0]);
            if (dm != null) {
                dispListener[0] = new android.hardware.display.DisplayManager.DisplayListener() {
                    @Override public void onDisplayAdded(int displayId) {}
                    @Override public void onDisplayRemoved(int displayId) {}
                    @Override public void onDisplayChanged(int displayId) {
                        backdrop.post(reposition);
                        backdrop.postDelayed(reposition, 100);
                        backdrop.postDelayed(reposition, 260);
                    }
                };
                dm.registerDisplayListener(dispListener[0], new android.os.Handler(android.os.Looper.getMainLooper()));
            }

            backdrop.setAlpha(0f);
            container.setScaleX(0.84f);
            container.setScaleY(0.84f);
            backdrop.animate().alpha(1f).setDuration(150).start();
            container.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(new OvershootInterpolator(1.05f)).start();
        } catch (Throwable t) {
            Log.e(TAG, "show folder overlay failed", t);
        }
    }

    private static Rect computeSafeRect(ViewGroup host, View safeBoundsView, int hostW, int hostH, Context ctx) {
        if (safeBoundsView != null && safeBoundsView.getWidth() > dp(ctx, 180)) {
            int[] hostLoc = new int[2];
            int[] safeLoc = new int[2];
            host.getLocationOnScreen(hostLoc);
            safeBoundsView.getLocationOnScreen(safeLoc);
            int left = Math.max(0, safeLoc[0] - hostLoc[0]);
            int top = Math.max(dp(ctx, 28), safeLoc[1] - hostLoc[1]);
            int right = Math.min(hostW, left + safeBoundsView.getWidth());
            int bottom = Math.min(hostH - dp(ctx, 12), top + safeBoundsView.getHeight());
            if (right - left >= dp(ctx, 180) && bottom - top >= dp(ctx, 200)) {
                return new Rect(left, top, right, bottom);
            }
        }
        // 兜底：若未传入 RecyclerView，在 MIX Flip 2 外屏上默认避开左侧 32% 摄像头+小部件区
        int safeLeft = Math.round(hostW * 0.32f);
        return new Rect(safeLeft, dp(ctx, 36), hostW - dp(ctx, 8), hostH - dp(ctx, 16));
    }

    private static void attachGridDragReorder(
            Context ctx, View cell, int curIdx, List<View> cellViews,
            FlipFolderStore.FolderItem folder, Runnable onChanged) {
        final float[] downXY = new float[2];
        final boolean[] dragging = new boolean[1];

        cell.setOnLongClickListener(v -> {
            dragging[0] = true;
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            // 仅用 translationZ 抬高层级，严禁在 LinearLayout 内调用 bringToFront()（会改变子 View 排布导致图标偏离手指！）
            v.setTranslationZ(dp(ctx, 16));
            if (v.getParent() instanceof View) {
                ((View) v.getParent()).setTranslationZ(dp(ctx, 12));
            }
            v.animate().scaleX(1.10f).scaleY(1.10f).alpha(0.92f).setDuration(100).start();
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
            if (!dragging[0]) return false;
            if (act == MotionEvent.ACTION_MOVE) {
                v.setTranslationX(ev.getRawX() - downXY[0]);
                v.setTranslationY(ev.getRawY() - downXY[1]);
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                dragging[0] = false;
                float dropX = ev.getRawX();
                float dropY = ev.getRawY();
                v.setTranslationZ(0f);
                if (v.getParent() instanceof View) {
                    ((View) v.getParent()).setTranslationZ(0f);
                }
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                v.setScaleX(1f);
                v.setScaleY(1f);
                v.setAlpha(1f);

                // 按松手时的真实屏幕坐标，计算距离最近的格子索引，精准落点不漂移
                int target = curIdx;
                float bestDistSq = Float.MAX_VALUE;
                int[] loc = new int[2];
                for (int i = 0; i < cellViews.size() && i < folder.packages.size(); i++) {
                    View cv = cellViews.get(i);
                    cv.getLocationOnScreen(loc);
                    float cx = loc[0] + cv.getWidth() * 0.5f;
                    float cy = loc[1] + cv.getHeight() * 0.5f;
                    float dx = dropX - cx;
                    float dy = dropY - cy;
                    float distSq = dx * dx + dy * dy;
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        target = i;
                    }
                }
                if (target != curIdx && target >= 0 && target < folder.packages.size()) {
                    String moved = folder.packages.remove(curIdx);
                    folder.packages.add(target, moved);
                    onChanged.run();
                }
                return true;
            }
            return false;
        });
    }

    private static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }
}
