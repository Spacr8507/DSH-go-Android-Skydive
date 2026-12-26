# DSH-go-Android-Skydive

给 **DSH Go** 用的本机鼠标插件：让 DSH 的 Agent 在手机上显示一个可见的系统鼠标，并用 `skydive_mouse` 工具完成移动、点击、拖动、滚动和屏幕批注。

这个仓库是一个 monorepo，把插件、可选的伴生 App 和可选的 UHID 守护进程放在一起：

| 目录 | 内容 | 是否必需 |
| --- | --- | --- |
| `plugin/` | DSH Go 原生插件，注册 `skydive_mouse`、设置项、控制台和使用说明面板，内置 `assets/dsh-uhid-mouse.jar` | 必需 |
| `companion/` | 伴生 App「DSH Skydive Mouse」源码，负责悬浮光标和批注层 | 可选 |
| `uhid/` | UHID 系统鼠标守护进程源码；编译后的 jar 已包含在插件里 | 可选 |

**只装插件也能用。** Android Shell 可用（Shizuku、无线 ADB 或 Root，且能读写 `/dev/uhid`）时，插件直接启动 UHID 系统鼠标，不需要安装伴生 App。没有 Android Shell 时，再安装伴生 App；批注功能需要伴生 App 运行。

## 组件关系

- **HID 只负责显示光标**：UHID 守护进程通过 `/dev/uhid` 创建内核虚拟鼠标；伴生 App 用悬浮窗画光标和批注。两者都不注入点击或滑动。
- **真实输入仍走 DSH Go 手机操控**：`click`、`drag`、`scroll` 等动作仍由 DSH Go 的手机操控通道执行，确认、权限和安全规则保持不变。
- **插件自动选择光标来源**：优先复用已经运行的 UHID 或伴生 App；两者都没有时，会先尝试用 `dshskydive://start` 拉起伴生 App，再用 Android Shell 启动 UHID。没有安装伴生 App 且 Android Shell 可用时，走 UHID 路径。
- **批注需要伴生 App**：`draw_line`、`draw_arrow`、`draw_rect`、`draw_circle`、`clear_annotations` 操作的是伴生 App 的全屏批注层。

## 下载文件

当前版本的两个发布文件都放在仓库的 `release/` 文件夹里，GitHub Release 页也附带同样两个文件：

| 文件 | 用途 |
| --- | --- |
| `release/DSH-go-Android-Skydive-0.7.2.tgz` | DSH Go 插件 |
| `release/DSH-Skydive-Mouse-1.5.0.apk` | 伴生 App（可选；批注或没有 Android Shell 时需要） |

下载整个仓库 ZIP 会一并得到 `release/` 下的两个文件；单独下载其中一个文件不会自动带上另一个。只装插件也能用 UHID 光标（需要 Android Shell），但批注要用到伴生 App。

## 版本与环境

| 项目 | 版本/要求 |
| --- | --- |
| 插件 | 0.7.2 |
| 伴生 App | 1.5.0（Android 8.0+ / API 26+，targetSdk 34） |
| UHID 守护进程 | 随插件 0.7.2 内置 `assets/dsh-uhid-mouse.jar` |
| DSH Go（测试版本） | 2.3.3；插件的 `dshGo.minApp` 为 2.2.0 |
| DSH 引擎（测试版本） | 0.3.0-rc.2；插件 `engines.dsh` 覆盖该版本 |

UHID 路径依赖 DSH Go 的 Android Shell 权限；如果 Shizuku、无线 ADB 或 Root shell 无法读写 `/dev/uhid`，请使用伴生 App。

## 安装

### 1. 安装插件

从 Releases 下载 `DSH-go-Android-Skydive-0.7.2.tgz`，然后在 DSH Go 中：

1. 打开 **设置 › 插件 › 已安装**。
2. 点 Android 本机引擎的 **从本地导入**，选择这个 `.tgz`。
3. 核对包名 `local-dsh-go-android-skydive` 和版本 `0.7.2`，确认安装。
4. 引擎提示需要重启时，点 **重启引擎**。

DSH Go 的 **从本地导入** 入口只接受带 `dsh.bundle` 的 `npm pack` tgz，不能用 ZIP 或目录替代；主机上的 `dsh plugin add` 才可以直接指向 `plugin/` 目录。已经安装同名插件时，导入会被拒绝，需要先在插件页卸载旧版本。

进阶的主机安装方式：在运行 DSH 引擎的主机上执行

```sh
dsh plugin --profile web add /绝对路径/plugin
```

修改 `plugin/lib/index.js` 后需要重启本机引擎。

### 2. 打开 Android Shell（只用 UHID 路径时）

在 DSH Go 中进入 **设置 › 手机操控**：

1. 打开 **Android Shell**，选择可用的 Shizuku / 无线 ADB / Root 身份。
2. 确认 shell 能读写 `/dev/uhid`。
3. 打开 **Skydive 模式**。

第一次使用 `skydive_mouse` 时，DSH Go 会弹出 Android Shell 确认，属于正常流程。

### 3. 安装伴生 App（可选）

只装插件、不装伴生 App 时，UHID 可完成光标移动；要使用批注或没有 Android Shell，则需要伴生 App。

1. 从 Releases 下载 `DSH-Skydive-Mouse-1.5.0.apk` 并安装。
2. 打开 **DSH Skydive Mouse**，在应用内开启悬浮鼠标和后台保活。
3. 允许 **显示在其他应用上层（悬浮窗）**、**通知**、**忽略电池优化**。
4. 华为/鸿蒙或其他定制系统还需要在系统设置中允许 **自启动、关联启动、后台活动**，否则系统可能杀掉前台服务。
5. 回到 DSH Go，在 **设置 › 手机操控** 打开 **Skydive 模式**。

伴生 App 1.5.0 使用前台服务，并支持开机/更新后重新拉起、忽略电池优化入口和 `dshskydive://start` 深链。被系统杀掉时，插件会尝试通过深链拉起它。

## 已验证的使用流程

以下顺序已在 DSH Go 2.3.3 + DSH 0.3.0-rc.2 上验证（伴生 App 1.5.0 路径）：

1. 先调用 `mcp__phone__screen(image:true)`，拿到屏幕号 `observation`、`image_width`、`image_height` 和模型实际收到的截图。
2. 再调用 `skydive_mouse` 的 `click`、`drag` 或 `scroll`，同时传入 `observation`、`image_width`、`image_height` 和**截图坐标**。
3. 每换一屏，重新调用 `mcp__phone__screen(image:true)`，用新的屏幕号；旧 `observation` 会被拒绝。
4. DSH Go 自身界面不返回截图，也不能被操作；请先在桌面或普通 App 上取截图和操作。

### 坐标规则

| 动作 | 坐标 |
| --- | --- |
| `click`、`drag`、`scroll` | 截图坐标（通常是 1300×854），同时带 `observation`、`image_width`、`image_height` |
| `move` | 物理屏幕像素（例如 2800×1840） |
| `draw_line`、`draw_arrow`、`draw_rect`、`draw_circle` | 物理屏幕像素 |

插件会把截图坐标换算为物理屏幕坐标来移动可见光标，因此光标和 DSH Go 实际执行点击/滑动的位置对齐。`move` 和批注没有截图要求，仍使用物理屏幕像素。

### `scroll` 的测试范围

`scroll` 要在真正可滚动的列表页测试，例如 B 站主界面或系统设置列表。桌面壁纸、伙伴小屋桌面页、DSH Go 自身界面和悬浮小窗可能不响应滚动；这些位置没有画面变化不能作为注入失败的证据。

## 工具动作

`skydive_mouse` 提供：

- `status`：查看可用光标和连接状态；
- `show` / `hide`：显示或隐藏可见光标；
- `move`：移动光标；
- `click`（左键/右键长按）、`drag`、`scroll`；
- `draw_line` / `draw_arrow` / `draw_rect` / `draw_circle`：批注；
- `clear_annotations`：清除批注。

批注可选 `color`（`red`、`green`、`yellow`、`orange`、`blue`、`white`、`black` 或 `#RRGGBB`）和 `width`（1–40）。

插件监听 DSH Go 的回合结束钩子：模型一轮结束时自动隐藏光标；批注会在 `clear_annotations`、回合结束或 30 秒没有新批注后移除。伴生 App 的批注层只在需要时创建，不会长期挡住触摸屏。

## 已知限制

- 只装插件不装伴生 App 时，可用 UHID 光标，但**没有批注**；批注必须由伴生 App 提供。
- UHID 路径依赖 Android Shell 对 `/dev/uhid` 的访问；Shizuku/ADB/Root 不可用或设备限制访问时，请改用伴生 App。
- 同机不能把本机注册的蓝牙 HID 当外接鼠标使用；本项目的 UHID 是内核虚拟 HID，不是蓝牙。
- 鼠标和批注只是可见反馈，真实输入仍由 DSH Go 手机操控执行，会保留其确认和安全限制。
- `scroll` 在桌面、悬浮小窗和 DSH Go 自身界面上可能无效，请用真实列表页验证。
- `click/drag/scroll` 使用截图坐标，`move`/批注使用物理屏幕像素，混用会导致位置偏移。
- 伴生 App 是前台服务，部分系统仍会杀后台；需要自启动、关联启动、后台活动和忽略电池优化权限。
- 本项目不绕过 DSH Go 的确认、权限和安全模式；用户关闭 Skydive 模式后，插件不再主动接管手机。
- 本仓库不包含 DSH Go 的 APK 或源码；运行前请先安装支持插件机制的 DSH Go。

## 文档

- `BUILDING.md`：插件打包、伴生 App 和 UHID 守护进程的构建方式。
- `NOTICE.md`：DSH Go 参考源码、许可证和致谢。
- `LICENSE`：GNU Affero General Public License v3.0（AGPL-3.0）完整文本。
- `plugin/README.md`：随 0.7.2 插件包分发的原说明；**仓库根目录 README 是版本和安装信息的主文档**。

## 许可证与致谢

本项目整体按 **AGPL-3.0** 发布。它参考了 DSH Go（AGPL-3.0）的 Skydive 指针矢量、批注视觉及相关源码；具体仓库链接、参考文件和伴生 App/UHID 说明见 [NOTICE.md](NOTICE.md)。

这是一个社区项目，不是 DSH Go 官方发行版。DSH Go 本身及其源码归其作者所有，仓库地址：[ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)。
