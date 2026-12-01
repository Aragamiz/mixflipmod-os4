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
- **外屏倒置应用卡片动画修正**（`HyperViewScaleFixHook`）：在 `com.android.systemui`（WMShell）侧对 `view_scale_remote_transition` 做坐标预补偿，修复外屏摄像头朝上（`ROTATION_180`）时小红书、B 站等「哪里点开哪里返回」动画偏移，无需额外勾选第三方应用作用域。
- **外屏侧边补色防黑屏闪白**（`OuterShellLetterboxFixHook`）：在 `com.android.systemui`（WMShell）侧拦截外屏 `1208×1392` 下 `MiuiShellLetterboxManagerImpl` 误叠加的纯黑 `ShellLetterboxSurface`，根治半透明子页/弹窗/输入法触发的侧边变黑卡死与小部件闪白屏（全机应用通用，内屏不受影响）。
- **外屏桌面文件夹（v1.5.0 新增）**（`FlipDesktopFolderHook` / `FlipFolderPopup` / `FlipFolderStore`）：
  - 适配外屏 3 列桌面，完整支持 `1×1 / 2×1 / 3×1 / 1×2 / 2×2 / 3×2 / 2×3 / 3×3` 全部尺寸档位；
  - 复刻 HyperOS 内屏长按右下角白色弧形拖杆，拖动即可实时缩放（首次提示，后续无遮挡直接拖拉）；
  - 全自动修补大文件夹行尾与侧边空位（含 1×1 小文件夹自动补位），支持拖拽自由换位与桌面单图标共存；
  - 展开弹层对底层桌面施加原生 `RenderEffect` 实时高斯虚化并叠配 `BlurColorUtil` 柔光玻璃，严格规避摄像头与小部件区域；
  - 内置仿内屏官方智能排序（高频/最近启动自动前移，可按文件夹单独开关）。
- **外屏文件夹小部件（v1.5.0 新增）**（`FlipCustomWidgetHook`）：
  - 注入官方外屏小部件设置页，固定 `5 直达 + 4 微缩` 柔光玻璃卡片（无多余文字，与系统音乐/日历小部件质感 100% 同步）；
  - 未超出 5 个应用时自动隐藏右下角空白微缩框；点击右下角微缩在原小部件上弹出同款柔光玻璃 `2×2` 纯图标框；支持智能排序与长按换位。
- **FlipMod 首页原生文件夹管理入口（v1.5.0 新增）**（`FlipFolderManagerUI` / `ExtraPrefsUI`）：
  - 在 FlipMod 首页新增「外屏桌面文件夹」「外屏小部件文件夹」两个同级一级菜单（配原生矢量图标与手势返回拦截）；
  - 点开即可查看每个文件夹的实时预览与各项设置；选择应用支持实时搜索、已勾选置顶及 `[桌面已有此图标]` 共存提示，排序独立成页。

## 版本更新记录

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
