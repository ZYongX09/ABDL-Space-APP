# Android 8 兼容与预测性返回

## 行为边界

- Release 仍是 `minSdk 26`、`targetSdk 35`，未调整依赖或版本号。Android 8.0/8.1 的启动进程判断在 `ActivityManager` 缺少当前进程时读取本进程的首个 NUL 结束字段；无法确认仍按未知处理。发帖插入作品只建立一次 ID 排序索引，不再在比较器里调用 API 34 的 `Stream.toList()`。
- Android 8–12L 沿用普通返回。AOSP Android 13 只读取应用级返回开关；本次为了保留未经迁移页面的行为，没有全局开启，所以 Android 13 设备若不支持逐 Activity 开关则继续普通返回。API 33 兼容回调的测试显式模拟了应用级 opt-in，不表示本 APK 在该系统全局启用。
- Android 14+ 在主页面、登录连接、人机验证、相机、小说主页面按 Activity 开启。普通应用内栈页支持受权限约束的一次性低分辨率预览；手势进行时不显示或恢复底层 Fragment、不写草稿、不清认证。取消清除预览并还原位置，完成后交给 AppKit pop 一次。WebView/硬件表面、不可预览的页面及专用转场不强制截图。没有应用内动作的普通根页没有 App 回调，让系统接管返回桌面或跨 Activity。按用户提供的 [官方文档](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture)，Android 14 测试系统预测动画需检查开发者选项，Android 15+ 不依赖该开关。
- 窗口和输入法仍有自己的返回路径。同窗先处理地图、液态菜单或仍显示的 Fragment 操作，再处理栈。返回代码只替换 AppKit 1.4.8 的栈回调，保留系统回调；升级 AppKit 时需复跑单回调及根页测试。照片及相册查看器在各自窗口注册，关闭时注销。

## 验证

使用离线 Release 编译、Robolectric 分 SDK 和本地 APK 静态核验。以下 **43 项定向测试全部通过**，不是全仓通过或真机验收：

| API | 定向用例数 | 覆盖 |
| --- | ---: | --- |
| 26 / 27 | 各 15 | 进程列表回退、作品乱序公开校验、首页/NBW 冷启动、传统返回、PIN、窗口 Insets 及媒体兼容 |
| 33 | 1 | 模拟 opt-in 下的提交及临时操作优先级 |
| 34 | 1 | 左右边缘进度与取消恢复 |
| 35 | 11 | 像素预览、权限/身份变化、取消、一次提交、根页释放回调，以及验证/登录/连接弹层/相机/小说 |

Release 打包、地图配置检查、ZIP CRC 与 16 KiB 对齐通过，二进制 Manifest 仍为 min 26 / target 35，六个 Activity opt-in。反汇编中发帖排序无 `Stream.toList()` 调用；增量 D8 包有一个无引用的 API 合成桩，不是发帖调用。全量 API Lint 未取得报告：离线缓存缺少 `reader-core` 的独立 Lint 依赖（如 AndroidX Activity 1.8.2 AAR）。没有放宽仓库 Lint、提高最低版本或发布。

本地测试交付：`dist/android-o-predictive-back/ABDL-Space-3.3.0-36-android-o-predictive-back.apk`（工作区根目录），171,333,710 字节，SHA-256 `4ba600a5605769714acd24e30c50d66b1706f369f82afdb8be7d26e7726b48ce`。这是完整四 ABI、非 debuggable 的 Release 包，使用与既有正式版一致的证书（SHA-256 `fd2098a3d3493222c247a7ba2787ec48fd8f62d38e9432ed4d6290a057dea475`），V2/V3 签名、ZIP CRC 和 16 KiB 对齐均通过。它由已验证的未签名构建产物（SHA-256 `d01f57d92f398d6c0525ce86ae043215f3982781884309c118d520c5dd3e0e2a`）离线签名所得；未覆盖上一份 NBW 测试包，也未安装或发布。

## 真机验收

在 Android 8.0/8.1 验证冷启动、PIN、首页、媒体/相机权限。Android 14/15+ 开启手势导航，分别左右边缘慢拖后取消、完成；从普通根页回桌面，并核对同窗菜单、草稿确认、输入法和照片窗优先级。系统桌面/跨 Activity 动画、OEM GPU/ART/WebView、旋转时的真实输入序列需要设备，Robolectric 不覆盖这些环境。
