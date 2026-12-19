# MixFlipMod OS4 定制增强版 (`io.github.aragamiz.mixflipmod_os4`)

基于 [zeldati / MixFlipMod](https://modules.lsposed.org/) 进行 HyperOS 4 (OS4) 深度适配与扩展定制（扩展包 `com.collasong.flipextra.*`），专为 **Xiaomi MIX Flip 2** 打造。

> [!IMPORTANT]
> 本模块为独立包名派生版（`io.github.aragamiz.mixflipmod_os4`）。安装前请先卸载原版 `cn.zeldati.mixflipmod`，避免双模块 Hook 同名系统方法造成冲突。

## 核心扩展与修复特性

- **外屏真全屏与手势热区优化**（`OuterFullscreenHook`）：隐藏外屏底部 `32px` 防误触遮罩，消除兼容模式 `21px` 底部留白，并将全屏回桌面手势热区放宽至 `140px`。
- **外屏状态栏双击锁屏**（`StatusLockHook`）：精准识别外屏 `1208×1392` 物理分辨率，双击顶部状态栏息屏。
- **通知滑出菜单 & 控制中心恢复**（`OuterNotificationHook` / `ControlCenterOuterHook` / `OuterMediaFocusGlassHook`）：兼容 OS4 `MiuiConfigs.isTinyScreen` 重载与 `PluginFactory.componentName` 更名，恢复完整控制中心、`3+3` 设备中心与媒体/焦点通知柔光玻璃。
- **外屏小部件轻柔光玻璃 & 7 档通透度调节**（`WidgetGlassHook`）：仅通过原生 `setBackgroundBlendColors` 调整磨砂白玻璃浓度（`5%`~`85%` 7 档实时切换），规避 Adreno Vulkan 着色器编译卡死，并在暗色/未补白 App（如 LSPosed/酷安）下自动保持高对比反白文字。
- **微信输入法 4.0.1+ 双旋转适配**（`WeTypeOuterHook`）：正置 `810px` 避让、倒置（`rot==2`）`1208px` 全宽 + 同步防跳动 + 高度修正。
- **外屏拨号盘对齐 & 网易云/计算器修复**（`DialerOuterHook` / `NetEaseOuterHook` / `CalculatorOuterHook`）：拦截网易云外屏 `ViewRootImpl.scrollToRectOrFocus` 异常负向滚动（根治顶部黑边、双重留白及底部导航栏被顶出屏幕）。
- **合盖外屏唤醒小爱直达陪伴模式**（`OuterXiaoAiStandbyHook`）：合盖态长按电源键等快捷方式唤醒超级小爱时，直接进入 Standby 实时语音陪伴。
- **外屏解除小爱记忆限制（v1.5.6 新增）**（`OuterXiaoAiMemoryHook`）：外屏触发小红书等收藏自动同步、AI 键或三指上滑记忆时，仅在记忆请求窗口内抑制 `Phone_Simple` 简化模式上报，不影响外屏小爱悬浮窗布局。
- **外屏倒置应用卡片动画修正**（`HyperViewScaleFixHook`）：在 `com.android.systemui`（WMShell）侧对 `view_scale_remote_transition` 做坐标预补偿，修复外屏摄像头朝上（`ROTATION_180`）时小红书、B 站等「哪里点开哪里返回」动画偏移，无需额外勾选第三方应用作用域。
- **外屏侧边补色防黑屏闪白**（`OuterShellLetterboxFixHook`）：在 `com.android.systemui`（WMShell）侧拦截外屏 `1208×1392` 下 `MiuiShellLetterboxManagerImpl` 误叠加的纯黑 `ShellLetterboxSurface`，根治半透明子页/弹窗/输入法触发的侧边变黑卡死与小部件闪白屏（全机应用通用，内屏不受影响）。
- **外屏桌面文件夹（v1.5.0 新增）**（`FlipDesktopFolderHook` / `FlipFolderPopup` / `FlipFolderStore`）：
  - 适配外屏 3 列桌面，完整支持 `1×1 / 2×1 / 3×1 / 1×2 / 2×2 / 3×2 / 2×3 / 3×3` 全部尺寸档位；
  - 复刻 HyperOS 内屏长按右下角白色弧形拖杆，拖动即可实时缩放（首次提示，后续无遮挡直接拖拉）；
  - 全自动修补大文件夹行尾与侧边空位（含多行大文件夹侧边自动补位总开关，侧边补位图标支持长按一键「移到下方一行解绑 / 从桌面移除 / 应用信息」）；
  - 支持单文件夹内按需勾选「在桌面去掉文件夹内已有图标」（与桌面单图标共存或隐藏自由切换，保存即自动重载外屏桌面生效）；
  - 展开弹层对底层桌面施加原生 `RenderEffect` 实时高斯虚化并叠配 `BlurColorUtil` 柔光玻璃，严格规避摄像头与小部件区域；
  - 内置仿内屏官方智能排序（高频/最近启动自动前移，可按文件夹单独开关）。
- **外屏文件夹小部件（v1.5.0 新增）**（`FlipCustomWidgetHook`）：
  - 注入官方外屏小部件设置页，固定 `5 直达 + 4 微缩` 柔光玻璃卡片（无多余文字，与系统音乐/日历小部件质感 100% 同步）；
  - 未超出 5 个应用时自动隐藏右下角空白微缩框；点击右下角微缩在原小部件上弹出同款柔光玻璃 `2×2` 纯图标框；支持智能排序与长按换位。
- **FlipMod 首页原生文件夹管理入口（v1.5.0 新增）**（`FlipFolderManagerUI` / `ExtraPrefsUI`）：
  - 在 FlipMod 首页新增「外屏桌面文件夹」「外屏小部件文件夹」两个同级一级菜单（配原生矢量图标与手势返回拦截）；
  - 点开即可查看每个文件夹的实时预览与各项设置；选择应用与去重支持实时搜索、已勾选置顶、自动过滤其他文件夹应用与清晰状态分行提示，排序独立成页。

## 版本更新记录

### v1.5.6 (`22-1.5.6`)
- **新增 / 修复**：新增「外屏解除小爱记忆限制」（`com.miui.voiceassist` → `voiceassist_outer_memory_fix`，默认开启）。解决外屏合盖态在小红书等 App 点击收藏触发「自动同步收藏 / 小爱记忆」时，因超级小爱向云端上报 `Sys.DeviceState.mode = "Phone_Simple"` 而被拦截播报「当前屏幕状态不支持该功能，请切换至竖屏使用」的问题。
- **优化**：仅在 `VoiceService.triggerMemoryWithScreenshot(...)` 触发的短窗口内（覆盖 `favorite_auto_sync` / `ai_physical_key` / `three_gesture_up` / `memory`）且执行 `j0.generateDeviceState(...)` 期间临时抑制 `isFlipDeviceOuterScreen()`，并在 `after` 兜底清除 `Phone_Simple`，完全不影响外屏小爱悬浮窗与普通卡片布局。
- **作用域**：`META-INF/xposed/scope.list` 与 `xposed_scope` 补充声明 `com.miui.voiceassist`（升级后请在 LSPosed 中勾选「超级小爱」并重启小爱进程）。

### v1.5.5 (`21-1.5.5`)
- **修复**：彻底解决 HyperOS 4 下「隐藏外屏状态栏时钟」失效及开关切换不即时生效的问题（适配 `HomeStatusBarViewBinderInjector`、`Clock` / `MiuiClock`、`TinyMiuiClockView` 与 `DisplayMetrics` 外屏判定，并接入配置变更实时监听）。
- **修复**：解决「外屏应用顶栏适配」在 HyperOS 4 上失效的问题（原版误检 `Display(0)` 物理分辨率；改用 `Display 0/1` 亮屏状态与 `DisplayMetrics` 判定后正确清零外屏 `status_bar_height*`）。
- **修复**：过滤未安装应用的作用域请求（`filterScopePackages`），根治未安装微信输入法等可选应用时 LSPosed 弹出「未找到作用域请求中的 xxx」异常通知的问题。
- **修复**：修复外屏控制中心磁贴长按失效（解除 `Style.COMPACT` 拦截并移除 `v -> false` 覆盖）、次级面板（如 WLAN）返回后变成空白毛玻璃以及收起动画跳过硬切的问题。
- **修复**：优化外屏桌面文件夹展开弹层阴影（改由外层容器承载轮廓阴影以贴合磨砂圆角），修复打开文件夹时桌面多任务触发问题；并修复单应用最近任务长按菜单被右侧摄像头安全区裁切及补齐按压微缩/回弹动画。

### v1.5.4 (`20-1.5.4`)
- **关键修复**：修复独立包名派生版（`io.github.aragamiz.mixflipmod_os4`）在 LSPosed 仓库安装后提示「未激活」的问题（补齐 `AndroidManifest.xml` 中 `XposedService` / `androidx-startup` / `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` 包名前缀替换，并同步替换原包 `classes.dex` 中 2 处硬编码包名）。
- **修复**：自动清理桌面文件夹与小部件文件夹中已卸载的应用残留（避免残留默认绿机器人图标且在选应用页删不掉）。
- **优化**：展开桌面文件夹的毛玻璃卡片内边距移至内部网格，并开启上下 `18dp` 柔和渐隐边缘，解决上下滑动时图标在卡片圆角内被平切缺一块的问题。

### v1.5.3 (`19-1.5.3`)
- **新增**：单个桌面文件夹新增「在桌面去掉文件夹内图标」设置，可按需勾选隐藏文件夹内已在桌面存在的重复独立图标（支持全选/清空，保存后立即完整重载外屏桌面生效）。
- **新增**：桌面文件夹管理页顶部新增「多行大文件夹侧边自动补位」总开关；开启时，长按 `2×2 / 1×2 / 1×3 / 2×3` 右侧补位图标不再误触打开，改为弹出快捷菜单支持「移到下方一行（解绑）」「从桌面移除」「应用信息」。
- **修复**：彻底解决拖动小文件夹（如 `1×1`）时因拖拽途中触发全表刷新导致的反复失焦脱手问题（改为松手后一次性同步保存与重算补位）。
- **修复**：解决长按 `2×2` 大文件夹空白间隙或标题调大小时，白色缩放框错位包住右侧补位图标的问题（严格锚定左侧文件夹卡片本体）。
- **修复**：彻底解决重启手机后外屏桌面文件夹布局/尺寸还原的问题（同步 `.commit()` 落盘 + 本地真实时间戳 + Direct Boot 未解锁前防覆盖保护 + `sizeRev` 防编辑其他项冲掉外屏手调尺寸）。
- **修复**：解决隐藏重复图标后拖动桌面普通图标导致 `LauncherModel` 索引偏移的问题，以及 `FlipHome` 冻结漏收广播导致的偶发添加不上文件夹/去重失效问题。
- **优化**：选择应用与去重页面自动排除已在其他桌面文件夹中的应用并展示清晰数量与所属文件夹提示；状态文案与包名分行显示，移除多余的重复勾选 Toast，并精准区分「已从桌面隐藏」与「桌面已有此图标」。

### v1.5.2 (`18-1.5.2`)
- **修复**：解决拖动外屏桌面末尾图标时因虚拟文件夹偏移导致的 `LauncherModel.updateAppIndex` 越界崩溃黑屏重载问题。
- **修复**：解决展开文件夹内跨行拖拽图标时被裁剪消失、偏离手指落点的问题（改用 `translationZ` 抬升层级 + 松手真实坐标精准吸附）。
- **修复**：解决长按移动桌面文件夹时缩放高亮框滞留屏幕不消失的问题（起拖瞬间自动收起缩放框）。
- **修复**：解决打开文件夹状态下 180° 倒置旋转外屏时弹层留在摄像头/小部件侧的问题（接入 `DisplayListener` + `GlobalLayoutListener` 实时重排至安全区）。
- **优化**：添加新桌面文件夹时自动保留所有已有文件夹调整过的位置，新建文件夹默认排至最后一行。

### v1.5.1 (`17-1.5.1`)
- **修复**：解决外屏摄像头朝下时，桌面大文件夹拉至最顶部触发回弹导致的硬件模糊闪屏问题。
- **修复**：解决重启外屏桌面后，文件夹名称/配置被旧版 RemotePrefs 覆盖回退的问题（改为优先同步落盘并读取本地镜像配置）。
- **优化**：统一未展开桌面大文件夹、1×1 小文件夹图标与展开弹层/右侧小部件的温润烟熏磨砂玻璃色调与 24dp 圆角观感，全程 120Hz 零闪屏。

### v1.5.0 (`16-1.5.0`)
- **新增**：外屏桌面文件夹（`1×1 ~ 3×3` 全尺寸、仿内屏右下角白条实时缩放、全自动修补空位、原生 `RenderEffect` 桌面虚化 + 柔光玻璃展开、规避摄像头区、桌面单图标共存、智能排序）。
- **新增**：外屏文件夹小部件（固定 `5+4` 柔光玻璃卡片、原位 `2×2` 无字毛玻璃弹框、无溢出时自动隐藏微缩框、智能排序与拖动换位）。
- **新增**：FlipMod 首页新增「外屏桌面文件夹」「外屏小部件文件夹」一级原生菜单，支持文件夹预览、带搜索且已选置顶的应用选择（含桌面已有图标提示）以及独立排序页。

## 构建说明

1. 复制 `keystore.properties.example` 为 `keystore.properties` 并填入你的签名信息（或设置环境变量 `FLIPCLOCK_KS` / `FLIPCLOCK_KS_PASS` / `FLIPCLOCK_KEY_ALIAS` / `FLIPCLOCK_KEY_PASS`）。
2. 将原版 `MixFlipMod` 基础 APK 路径通过环境变量 `MIXFLIPMOD_BASE_APK` 指定（仅用于本地合并构建，不随源码仓库分发）。
3. 执行构建：
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\build.ps1
   ```
   产物将输出至 `release/<versionCode>-<versionName>/`。

## 致谢

- 感谢原作者 `zeldati` 开源/维护的 **MixFlipMod** 基础框架与核心外屏功能。
