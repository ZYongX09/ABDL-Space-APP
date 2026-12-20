# Android 返回与首页标题复核（2026-12-02）

## 对照样本

仅静态读取用户提供的 APKM，未执行、安装或连接第三方服务。APKM SHA-256 `528f5995a448072ab73a8b49c594b889d8a4d5c9244224fce368ab2e2c5b0ba5`；`base.apk` SHA-256 `3e0e2d809875204f29cd8f67f219f431465664a0b6869f8f4a5ed7b5d46c69be`。使用本机 Android SDK `aapt2`、`apksigner`、`dexdump`、`apkanalyzer` 和 `profgen` 检查；反汇编是该版本的构建产物，不是原始源码。基础包扫描覆盖 16 个 DEX，另核对了 `c2pa` 功能分包的 DEX 和 ARM64 配置包。APKM 的两个 ABI 是 `arm64-v8a` 和 `armeabi-v7a`。未把打包器的元数据当作二进制 Manifest 的证据。

| 观察 | 位置与结论 |
| --- | --- |
| 平台返回 | `com.twitter.android` `12.45.1-prod.01` (`312451001`)，min 32 / target 36。基础 Manifest 的 `application` 与 `com.x.android.main.MainActivity` 均 `enableOnBackInvokedCallback=true`。当没有消耗返回的应用回调时，平台可以处理根/跨 Activity 效果；这不是一次实机返回记录。 |
| 同窗口返回 | 基础 `classes.dex`：`androidx.navigationevent.o.f(Z)` 注册或注销平台 callback，`androidx.navigationevent.n` 将平台开始/进度/取消/提交事件交给 AndroidX。主 Activity 使用的组件创建链在 `ai.x.grok.ui.droplet.h.invoke` 中把 `androidx.activity.compose.internal.b` 加到 `OnBackPressedDispatcher`；该桥把四类事件传给 Essenty，按可用 handler 初始化启用状态。`classes4.dex` 的 `com.x.settings.twopane.h/i.invoke` 实际构造 `decompose.extensions.compose.stack.animation.predictiveback.i`，而不只是把依赖打进包。这个转场以边缘/进度驱动 Compose 层，不以软件位图取样作为开始跟手的前提。不能据此推断所有页面都走设置页的转场。 |
| 启动测量 | `androidx.compose.foundation.text.selection.h1.invokeSuspend` 在这一构建的合成分支中先等待 `com.x.performance.d.b(...)`，再调用 `MainActivity.reportFullyDrawn()`。这区分应用业务就绪与框架首帧；静态证据不提供跨机型或前后版本耗时。 |
| ART 配置 | 基础包包含 `assets/dexopt/baseline.prof`/`.profm` 和 `ProfileInstallerInitializer`。`profgen dumpProfile` 在对应 APK 上严格解码得到 `MainActivity.onCreate()` 与 `reportFullyDrawn()` 的 H/S/P 项。对照旧 ABDL 正式测试包 `4ba600a5605769714acd24e30c50d66b1706f369f82afdb8be7d26e7726b48ce` 同样有两份 dexopt 资产，以及自有液态 Compose 路径项，但其配置中未见 `MainActivity`、`HomeTimelineFragment`、`StackBackActivity`。有配置不证明这台手机已安装/使用它或取得某个性能增益。 |

建议先以自己的 Release 测量冷启动首帧和首个可用首页（有合格缓存、无缓存各一类），为可交互状态建立明确的 `reportFullyDrawn()` 条件。再测时间线滚动及返回进度的 FrameTimeline/P95 帧耗时，按命中的业务路径生成自家 Baseline Profile。ABDL 已有首屏后延迟初始化和首页缓存预热；不照搬第三方的 Profile、库或初始化流程，不将本轮导航修复当作启动速度基准。

## 当前工作树：恢复应用内预测性返回（2026-12-17）

- 在旧盘已恢复的独立 Android 工作树中找到了 12 月 3 日版的设置入口、动画和配套测试。当前 QQ 工作树此前只保留了下节记录的旧预览。两份恢复副本逐项一致；恢复了 `StackBackActivity`、`BackStackPreview` 和 `SettingsBackPreview`，合入主 Activity 的设置父子路由，不覆盖当前 QQ 投稿第二步、本地优先返回动作和账号校验。
- Android 14+ 的「设置 → 显示 → 预测性返回动画」默认开启，原 `usePredictiveBackAnimation` 显式选择优先。当前页跟手缩小最多 10%，有轻微左右/垂直位移和渐变圆角；上一页保持原尺寸并加约 25% 黑色遮罩，松手提交后以 160ms 淡出交接。取消还原属性，提交只由 AppKit 弹栈一次。
- 仅同账号且权限仍有效的允许页面可预览；不能取到上一页时不再移动页面露出空底，正常返回仍可用。减少动态效果、受保护窗口、可见 WebView 或独立绘制表面不强行动画。首页回桌面、键盘、弹窗及独立厂商转场仍走各自原有逻辑。
- 本地 API 26 和 35 回归包括真实设置父页像素、开关与整行点击、持久化、手势取消/提交及授权变化。未验证 Android 16 真机或 OEM 窗口硬件回放。以下为早期版本记录，不代表这轮已重新出包。

## 旧版交付范围（2026-12-02）

- 液态收起胶囊按实际宿主宽度、文字的实际 Miuix 样式、字号缩放和每个固定元素取整后的像素测宽。普通标题固定开销 80 dp，“查看新帖子”固定开销 56 dp。只在总宽确实不够时截断；两按钮仍独立各 48 dp、间隔 8 dp，经典界面不改。
- Android 14+ 普通 AppKit 栈返回不再等上一页绘制成功才移动。一次手势最多尝试一次上一页绘制；有许可、无独立表面时使用真实硬件窗口的显示列表绘制路径。不可安全绘制时只显示主题底色。没有隐藏 Fragment 的 `show()`、额外焦点/生命周期、网络预取、持久快照或跨账号复用。已准许的预览遇权限、账号或 NBW 政策变化时作废；取消恢复属性，提交仍由 AppKit 弹栈一次。
- 保留原 `minSdk 26` / `targetSdk 35`、页面级 opt-in、首页系统返回、独立弹窗/IME 和专用厂商转场。根页面与普通同栈不是同一条返回路径。登录、相机等已有仅提交的动作，以及红米/HyperOS 上若启用了厂商 SharedView 的帖子独立详情，不作为普通栈预览的通过证据。

## 验证与制品

- 本地 Release 定向回归：工具栏模型、原生文字排版、菜单交互和经典 Logo 契约共 23 项（含 API 26/28 的夹具）；返回分发、正反边缘、绘制失败、撤权/失焦、根页解绑及旧系统兼容共 14 项（API 26/27/33/34/35）。API 33 测试模拟平台启用；这两组不是全仓测试。原生排版在低于 Shader 门槛的宿主夹具运行，未验证设备上的玻璃特效；系统回桌面和 GPU 硬件显示列表回放也未实机验收。
- 正式签名完整测试包（工作区根目录）：`dist/android-toolbar-back-preview/ABDL-Space-3.3.0-36-android-toolbar-back-preview.apk`，171,337,806 字节，SHA-256 `b97cb5637e910015e5b80b1301bd942cacc015d6ab847c92f6c3f61aaaa3b8b8`。包名 `top.abdl_space.app`，版本 `3.3.0 (36)`，四 ABI 全部保留，29 个 `.so` 与上一份完整 Release 数目和路径一致。既有正式证书 SHA-256 `fd2098a3d3493222c247a7ba2787ec48fd8f62d38e9432ed4d6290a057dea475`、V2/V3 签名、ZIP CRC、16 KiB 对齐和地图配置检查均通过。未覆盖旧包，未安装或发布。

真机验收时从启动器进入首页，首个普通时间线、弹层和键盘关闭时测试回桌面。另从“更多 → 设置”或点普通帖作者头像进入同窗口页，左右边缘慢拖停住观察、再取消和再提交；帖子正文的厂商详情单独核对。宿主 Robolectric 的回调和像素断言不替代 Android 16 上的系统窗口动画或 GPU 实际回放。

## 发帖页 NBW 选择器补充（只读诊断）

`ComposeFragment.updateNBWForumButton()` 将实时 `canWrite()` 同时用于操作权限和胶囊显隐；`NBWClassificationController.updateSnapshot()` 在不可写或代际变化时销毁已展开面板。真实续租失败、到期或能力短暂失败可使胶囊从可见变 `GONE`、面板关闭；恢复可写时胶囊重新出现，原展开状态不会自动回来。单独 `/nbw/options` 失败保留旧目录为 `STALE`，正常不会撤销仍有效的写权限。代码解释了现场描述的一条路径，没有采集那次故障的手机请求/手势，也没有给发帖页改动行为。

和首页是同一种“临时不可用被当成界面不该存在”的错误，不是同一个端点或可直接复用的权限。合适的后续修法是对同一账号及路由代际短时保留已经确认过的编辑器入口/面板和当前选项，明确提示并禁用新的同步选择/远端操作，恢复后用新目录复核；明确只读/关闭、撤权、切号或超时立即清除。本站发帖不要等待 NBW；向本站提交的分类意图不构成 NBW 写授权，仍由服务端按现有规则重验。该项不在上面的 APK 改动中。
