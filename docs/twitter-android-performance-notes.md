# Twitter Android：哪些性能做法适合 ABDL

对照的是用户提供的 `com.twitter.android 12.45.1-prod.01 (312451001)`，以及当前完整签名的 `top.abdl_space.app 3.3.0 (36)`。只离线检查 DEX、Manifest、ART Profile 和 ABDL 源码。未运行 Twitter 或 ABDL、采集线上数据或更改 App；下列指标是验收建议，不是实测速率。

| 实物 | SHA-256 |
| --- | --- |
| Twitter APKM | `528f5995a448072ab73a8b49c594b889d8a4d5c9244224fce368ab2e2c5b0ba5` |
| APKM 内的 `base.apk` | `3e0e2d809875204f29cd8f67f219f431465664a0b6869f8f4a5ed7b5d46c69be` |
| ABDL `android-toolbar-back-preview` 完整 Release | `b97cb5637e910015e5b80b1301bd942cacc015d6ab847c92f6c3f61aaaa3b8b8` |

## 1. 首页：分开测“壳出来了”“缓存首帖可见”“网络更新可见”

- **Twitter 证据**：`com.x.android.XApplication.onCreate` 开始冷启动跟踪；`com.x.performance.d.<init>` 在 `home-timeline-ttft` 下建立 `app-init`、`home-activity-init`、`home-timeline-cache-load`、`home-timeline-cache-render`、`home-timeline-api-load`、`home-timeline-api-render` 等分段。其 `k()` 在首帖渲染标记处用单调时钟取时，通过一次性闸门写入 `database_to_render_ms`，随后结束 trace。另有协程在 `com.x.performance.d.b(...)` 的就绪信号后调用 `MainActivity.reportFullyDrawn()`。这些是实际指令，不是对 APK 大小或依赖名的推断。
- **ABDL 对照**：`MainActivity.java:287–302` 和 `HomeFragment.java:426–430` 判断首个布局是否可揭示，不保证已有帖子。`HomeTimelineFragment.java:397–416,426–443` 已把可用快照与在线请求并行处理；回调中的 “rendered” 不是屏幕已经提交一帧的证据。`MastodonApp.java:82–94` 已经延后推送和小说任务，`StartupWarmup.java:17–22` 已有解锁后预热。
- **建议**：不新增阻塞、不为等网续留启动画面。为同一个启动编号记录 TTID、首个允许展示的内容帧（或可操作的空态/错误态）、网络数据提交成帧；分开统计有/无缓存、锁定/正常进入。`reportFullyDrawn()` 用真实可用状态作为一次性信号，不上报帖子、账号或请求内容。

## 2. 滚动：按滑动会话统计，再定位长列表开销

- **Twitter 证据**：`com.x.urt.ui.t0` 有 `FOR_YOU`、`FOLLOWING` 的滚动采集路径；配置 `home_timeline_scroll_framerate_enabled` 有采样门和本地回退 `false`，无法从包判断线上启用率。开始即时、停止去抖 500 ms；退出采集后移除帧回调。`com.x.perftown.h.a(I,J)` 保存至多 30 个 `Choreographer` 时间戳，每 10 次估算窗口 FPS；`com.x.perftown.c.a(I,J)` 的对应分支按刷新周期估算连续漏至少 4 帧的事件。这不是 SurfaceFlinger 的实际丢帧计数。
- **ABDL 对照**：`HomeTimelineFragment.java:1037–1067` 的每个 `onScrolled()` 都遍历全部 `displayItems` 找 `GapStatusDisplayItem`，再遍历可见子项；即使没有缺口也要先扫全表。`BackdropCaptureFrameLayout.java:101–118,284` 已将捕获请求按帧合并，但捕获时还需额外绘制子树。
- **首个独立实验**：保留“上次可见的缺口”与“本次可见的缺口”，只遍历已挂载 Holder，更新进入和离开项；刷新/回收/视图销毁时清理，不改变缺口的进入方向、上下加载或滚动锚点。对比相同视口下 100 和 1000 条数据的单次滚动回调 CPU，以及玻璃开/关时帧时长 P95 和严重慢帧/分钟。先看 trace 再决定是否降低玻璃采样频率。

## 3. ART：复用生成流程，不复用别人的 Profile

Android SDK `profgen dumpProfile` 用各自 APK 解码。Twitter Profile 有 `HSP` 的 `MainActivity.onCreate` 与 `reportFullyDrawn`；本次重新检查的是最新 ABDL APK，不是上一版：其中有液态导航的类型规则，但没有 `MainActivity`、`HomeTimelineFragment`、`StartupWarmup` 的精确类或方法规则。类型被列入不等于该类型的所有方法都被预编译；这也不代表设备不会自行 JIT/AOT。

推荐在独立测试流程用自己的“冷启动 → 首页首帖 → 滑动 → 打开详情/返回”生成 Baseline Profile，打入完整 Release；同机固定数据和 ART 编译模式，比较有/无该 Profile 的冷启动 P50/P95、首轮滑动和首次进入详情。不要复制 Twitter 的规则，也不要把 Profile 字节数当作速度。

## 4. 后台：区分可推迟的缓存刷新和必须完成的写入

Twitter 的 `com.x.offline.hub.refresh.OfflineContentRefreshWorker.doWork` 在构造刷新依赖前核对当前账号；若不是当前账号就返回，实际刷新还区分 `user_initiated`。其失败分支只有在 WorkManager 的 `runAttemptCount < 3` 时才返回 `Retry`，否则返回 `Failure`。这是一个**可丢弃的离线刷新任务**的行为，不是所有网络请求的策略。

ABDL `MastodonApp.java:87–93` 启动后会为所有已登录账号排小说同步；`NovelSyncWorker.kt:45–50` 已用 `CONNECTED` 和账号级 `enqueueUniqueWork(...KEEP...)`，`NovelSyncEngine.kt:104–145` 同一轮既拉书目/变更，又会推送本地待同步条目。候选收益来自把**无待写入的非当前账号**的常规拉取延后或合并，而不是跳过整个 Worker、停止用户明确发起的下载或丢弃本地写入。验证多账号冷启动后前 30 秒的任务数、请求和字节数、切回账号的鲜度，以及待写入任务继续完成。

## 5. 视频：复用粒度取决于列表里是否真的播放

Twitter 的帖子媒体组件连接 `com.x.media.playback.playerviewpool.d`。`a()` 没有空闲视图时才创建；`d(view)` 清播放器绑定、从父容器移除，在队列未满时归还，空闲视图队列上限为 3。播放器是另一个池：`exoplayerpool.f0.a/e` 先借空闲实例，达上限时不继续创建；配置 `xlite_video_playback_exo_player_pool_max_instance_count` 的包内默认值为 3（运行时可覆盖）。最后一个使用方归还、池停用和宿主销毁各有回收路径。视频轮播另有按位置和网络质量选择预载窗口的代码；视图个数、播放器个数和预载影片数不是同一个数。

ABDL 的时间线网格已经复用 `MediaAttachmentViewController`，见 `MediaGridStatusDisplayItem.java:135–153`；常规视频/GIFV 是打开 `PhotoViewer` 后才按视频页 attach/detach 准备和释放 `MediaPlayer`（`PhotoViewer.java:1996–2022,2209–2239`）。**不要为了对齐 Twitter 给只展示封面的 feed 增加播放器池。** 先量只滚动视频封面时的播放器创建数、进入查看器到首帧的 P95、关闭并释放后的存活数；如查看器切片确有开销，再单独评估有限的复用，并保留省流、账号和受保护媒体策略。

## 6. 图片：分别控制网络图片规格和本地解码目标

`com.x.media.imageloader.i.a` 读取图片请求的宽高，`com.x.media.imageloader.k.a(Integer,Integer)` 按长边选规格，并根据用户在当前网络下的质量偏好调整，`com.x.media.imageloader.e.a` 将所选规格写进支持该协议的 `pbs.twimg.com/media/` URL。按这个版本的分支复算，1080×720 的请求在高质量时取 `medium`（1200 档），关闭高质量时取 `small`（680 档）。这不是下载后的单纯缩放，也不代表每条帖子都按屏幕上格子的尺寸发请求：帖子媒体 UI 的一个分支就传固定的 2048×2048。未验证运行期网络响应体或全部 UI 路径。

ABDL `MediaGridStatusDisplayItem.java:47–56` 对每个格子创建 `500×500 dp` 的解码目标，`MediaGridLayout.java:39,70–77` 的整行宽上限是 400 dp，等宽双列的单格约 200 dp。`MediaGridImageUrl.java:8–12` 已为图片优先选预览、视频/GIFV 选封面；`ContentMediaImageDownloader.java:34–60` 已有账号隔离、单独的小图内存预算和私有磁盘缓存。建议用实际列宽、跨度、纵横比和屏幕密度选接近的几个像素档，以免每差一个像素都生成新缓存键。先降低解码/内存浪费；只有服务端明确提供并授权了不同尺寸的资源时，才按网络和用户偏好选较小 URL，不向第三方 URL 自行拼参数。保留查看器清晰度、敏感媒体策略、账号隔离，以及 NBW 保留行 cache-only。验证冷缓存响应字节、解码像素/实际显示像素、峰值内存和缓存命中率，历史行 miss 不应产生新的外站请求。

## 分发方面不直接照搬

Twitter 的 `c2pa` 是 Manifest 声明的 `dist:on-demand` 功能。`com.x.aidetector.dynamicdelivery.m.f` 以 `c2pa` 请求模块，处理安装成功、不可用/取消等情况；ARM64 配置分包中两份专用 `.so` 合计 18,518,928 字节（解压大小），不在基础 APK 或普通 ARM64 配置 APK 中。可借鉴“可选重功能晚初始化、失败不拖垮主流程”；ABDL 的地图已在 `BaiduMapProvider.java:37–45` 创建地图时才初始化。这里不建议改为拆包交付或裁掉 ABI。Twitter 多个 DEX 带 R8 full/release 标记，亦不说明 ABDL 可以直接打开混淆：本工程 `mastodon/build.gradle:141–147` 关闭全应用收缩，并有 AppKit 反射、Parceler、JNI 等兼容契约。以上均不是当前首要优化。
