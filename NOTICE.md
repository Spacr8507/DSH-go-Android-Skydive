# NOTICE

DSH-go-Android-Skydive 是一个社区项目，不是 DSH Go 的官方发行版。整个仓库（插件、伴生 App、UHID 守护进程及文档）按 **AGPL-3.0** 发布；许可证全文见 [LICENSE](LICENSE)。

共同作者：Spacr8507、DeepSeek。

## 参考的 DSH Go 源码

本项目在实现 Skydive 指针视觉、批注视觉和手机控制集成时，参考了 **DSH Go** 项目（AGPL-3.0）：

- 仓库：https://github.com/ccch1mneyyy/dsh-Go
- 许可证：https://github.com/ccch1mneyyy/dsh-Go/blob/main/LICENSE

具体参考文件位于 DSH Go 的 `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/`：

- [`SkydivePointerView.kt`](https://github.com/ccch1mneyyy/dsh-Go/blob/main/app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/SkydivePointerView.kt) — 原生 Skydive 指针矢量的几何形状和视觉风格；
- [`SkydiveScreenFeedback.kt`](https://github.com/ccch1mneyyy/dsh-Go/blob/main/app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/SkydiveScreenFeedback.kt) — 屏幕反馈/点击效果的参照；
- [`SkydiveInk.kt`](https://github.com/ccch1mneyyy/dsh-Go/blob/main/app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/SkydiveInk.kt) — 批注的笔触、颜色和线条视觉参照；
- [`SkydiveAnnotationCanvas.kt`](https://github.com/ccch1mneyyy/dsh-Go/blob/main/app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/SkydiveAnnotationCanvas.kt) — 批注画布的视觉参照；
- [`SkydiveStrokePreview.kt`](https://github.com/ccch1mneyyy/dsh-Go/blob/main/app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/skydive/SkydiveStrokePreview.kt) — 笔触预览的视觉参照。

本仓库中的伴生 App `CursorView`、`AnnotationView` 参考了上述指针和批注视觉；插件的工具入口、设置面板、手机会话集成和 UHID/伴生 App 选择逻辑也按 DSH Go 的插件和手机操控接口编写。DSH Go 的 APK、源码和资源**没有**包含在本仓库中。

DSH Go 的版权归其作者和贡献者所有，具体版权和许可信息以其仓库为准。本项目按 AGPL-3.0 发布，是对 DSH Go 参考实现的合规再分发。

## 伴生 App

`companion/` 是独立的 Android 应用 **DSH Skydive Mouse** 1.7.0 的源码，用于在 DSH Go 的 Skydive 模式中显示：

- 可见的悬浮光标（与 DSH Go Skydive 指针风格一致的矢量光标）；
- 点击波纹和按压反馈；
- 全屏透明批注层，可绘制线段、箭头、圆角矩形和圆圈。

伴生 App 只负责显示和批注，不注入点击/滑动。真实输入仍由 DSH Go 的手机操控通道执行。它需要系统悬浮窗、前台服务、通知、忽略电池优化和自启动权限；这些权限由用户在安装后自行授予。

## UHID 守护进程

`uhid/` 是独立的 UHID 用户态守护进程源码，编译产物为插件包内的 `assets/dsh-uhid-mouse.jar`。它通过 DSH Go 的 Android Shell 在 `app_process` 中运行，使用 `/dev/uhid` 创建一个内核虚拟鼠标，只负责移动、显示和隐藏系统光标；不注入点击、长按或滑动。

使用 UHID 需要 Android Shell（Shizuku、无线 ADB 或 Root）能读写 `/dev/uhid`。设备不支持时，可改用伴生 App 的悬浮窗光标。

## 发布产物

GitHub Releases 中的：

- `DSH-go-Android-Skydive-0.9.0.tgz` — 插件 0.9.0 的 npm pack 包，内含 `plugin/` 中的插件源码和 `assets/dsh-uhid-mouse.jar`；
- `DSH-Skydive-Mouse-1.7.0.apk` — 伴生 App 1.7.0 的安装包。

Release 不包含签名密钥（keystore）、构建目录、旧版本或 DSH Go 自身的 APK/源码。签名密钥不随仓库或 Release 发布。

## 第三方材料

除 DSH Go 的参考源码外，本项目未打包第三方库。Android 框架类和 DSH Go 的插件/手机操控接口按各自项目提供的公开接口使用。
