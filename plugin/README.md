# DSH-go-Android-Skydive

让 **DSH 自己的 Agent** 在手机上显示并使用一个真正的系统鼠标，操作这台手机。优先路线不安装任何额外 APK：借用 DSH Go 的 **Android Shell** 接口启动一个 UHID 虚拟鼠标，Android 自己画原生鼠标箭头。

## 系统鼠标（推荐，不需要 APK）

前提：DSH Go 的 `设置 › 手机操控 › Android Shell` 已开启，且当前 shell（Shizuku / 无线 ADB / Root，以 App 显示的身份为准）能读写 `/dev/uhid`。

1. 在 DSH Go 里打开 `设置 › 手机操控 › Android Shell`。
2. 打开 `设置 › 手机操控 › Skydive 模式`。
3. 让 Agent 用 `skydive_mouse` 工具（或在对话里说“用 Skydive 帮我…”）。第一次移动时，插件会请求执行一条 Android Shell 命令，启动 UHID 鼠标守护进程；系统会弹 Android Shell 确认。
4. 屏幕上会出现 Android 原生鼠标指针，Agent 可以移动它。点击 / 长按 / 拖动 / 滚动仍通过 DSH Go 手机操控执行，所以会保留手机操控的确认和安全规则。

启动命令会把插件包里的 `assets/dsh-uhid-mouse.jar` 复制到 `/sdcard/Download/DSH-Go/`，再在 Android shell 里用 `app_process` 启动守护进程（本地端口 39218）。守护进程只移动/隐藏光标，不注入点击。

## 伴生 App（当前可用）

没有电脑/Android Shell 时，安装本地的 `DSH-Skydive-Mouse-1.1.0.apk`（无需下载），它用悬浮窗画光标。1.2.0 把光标改成 DSH Go Skydive 同款矢量箭头：白色圆角描边、蓝色主体、柔和阴影，点击时有圆环和轻微按下动画；并新增全屏批注层，可画线段、箭头、圆角矩形和圆圈。插件会自动在 UHID 和伴生 App 之间回退：伴生 App 运行中时优先用它。伴生 App 只画光标，真实输入仍走 DSH Go 手机操控。

## 为什么没有蓝牙虚拟鼠标

同一台手机不能把自己注册的蓝牙 HID 鼠标当成外部设备连接。UHID 是内核虚拟 HID，不是蓝牙；Android 会直接把它当成本机鼠标处理。

## 工具与自动收起

插件注册 `skydive_mouse`，动作：`status`、`show`、`hide`、`move`、`click`（左键/右键长按）、`drag`、`scroll`，以及批注动作：

- `draw_line` / `draw_arrow`：从 `x,y` 到 `x2,y2` 画线段或箭头；
- `draw_rect`：从 `x,y` 到 `x2,y2` 画圆角矩形；
- `draw_circle`：以 `x,y` 为圆心、`radius` 为半径画圆；
- `clear_annotations`：清除屏幕批注。

可选 `color`（red/green/yellow/orange/blue/white/black 或 #RRGGBB）和 `width`（1–40）。批注是伴生 App 的全屏透明悬浮层，需要伴生 App 运行；批注和 `move` 使用物理屏幕像素。

### 截图坐标（click/drag/scroll 必读）

DSH Go 的手机操控要求坐标手势基于一张模型实际收到并保留的截图，因此顺序必须是：

1. 先调用 `mcp__phone__screen(image:true)`，拿到屏幕号 `sN`、截图和截图尺寸（通常 1300×854；当前 DSH Go 自身界面不返回截图，请先在桌面或普通 App 上操作）；
2. 调用 `skydive_mouse` 的 `click`/`drag`/`scroll`，同时传 `observation:"sN"`、`image_width`、`image_height` 和**截图坐标**；
3. 每换一屏重新读屏，拿新的 `sN`；旧号会被拒。

插件会把截图坐标换算成物理屏幕坐标来移动可见光标，所以光标和实际点击/滑动位置对齐。`move` 和 `draw_*` 没有截图要求，仍使用物理屏幕像素（如 2800×1840）。

插件监听 DSH Go 的 `turn.completed` 生命周期钩子：模型一轮结束时自动执行 hide，屏幕上的光标会自己消失。伴生 App 的前台服务保持常驻，下一轮 `skydive_mouse` 可以直接再把光标显示出来；批注会留在屏幕上，直到调用 `clear_annotations` 或关闭伴生 App。如果要让服务/通知也完全退出，可以在伴生 App 里点“关闭悬浮鼠标”。

## 安装

插件目录：`~/.dsh/dsh-go/plugins/local-dsh-go-android-skydive`

```sh
dsh plugin --profile web add ~/.dsh/dsh-go/plugins/local-dsh-go-android-skydive
```

修改 `lib/index.js` 后需要在 DSH Go 的引擎页重启本机引擎。要求 DSH Go 2.2.0+。


## 手机桥租约

插件直连手机操控桥时使用 Agent 回合的 `sessionId`/`runId`，并在 `dsh-go/phone-caller` 里声明 `runLifecycle: 1`。模型回合结束时，插件会发送精确的 `dsh-go/phone-run-end` 释放 MAIN 屏幕租约；否则 DSH Go 2.3.x 的直连 relay 可能长期占用屏幕（见 DSH Go issue #846），导致内置手机操控一直报“屏幕或应用资源正被另一个对话使用”。


## 伴生 App 后台存活

伴生 App 1.3.0 及以后使用前台服务，并增加：从最近任务划掉后保持/重启、开机和覆盖更新后自动拉起、忽略电池优化的系统入口，以及 `dshskydive://start` 隐形深链。插件在发现端口 39217 没有服务时会先用深链拉起伴生 App，再回退到 UHID/Android Shell。

华为/鸿蒙如果仍杀后台，请在系统设置里把本 App 的应用启动管理改为手动管理，并允许自启动、关联启动、后台活动；再在 App 内点“后台保活”允许忽略电池优化。单纯在最近任务里划掉或系统清理后，App 需要这些系统许可才能稳定存活。


## 批注层触屏安全

全屏透明批注层不再在服务启动时创建，只在画批注时出现；收到 `clear_annotations` 或 30 秒没有新批注时立即移除。插件在回合结束也会发送 `clear_annotations`。这样即使画过线，也不会让全屏批注层长期挡住触摸屏。


## 使用说明面板

插件在 App 的「全部功能」和设置 › 手机操控里提供「Skydive 使用说明」面板，包含截图坐标流程、换屏重读、scroll 目标限制、伴生 App 后台说明。状态控制台也会指向该说明。

### scroll 目标提示

scroll 需要在真正可滚动的列表页验证（B站主界面、设置列表等）；桌面壁纸/伙伴小屋桌面页、DSH Go 自身界面、悬浮小窗可能不响应滚动，这不能作为注入失败的证据。


## 多鼠标（按 Agent）

每个 Agent（包括子 Agent）可拥有最多 5 个鼠标，通过 `skydive_mouse` 管理：

- `new_mouse`：创建鼠标，可传 `color`（`#RRGGBB`，如 `#000000`）和自定义 `mouse_id`；不传颜色会自动分配不同颜色。第一个 Agent 的鼠标会认领伴生 App 的默认光标。
- `list_mice`：查看本 Agent 的 mouse_id、颜色、可见性和位置。
- `remove_mouse`：按 `mouse_id` 移除。
- `show`/`hide`/`move`/`click`/`drag`/`scroll` 都可带 `mouse_id`；不传时使用本 Agent 的默认鼠标；`show`/`hide` 不传 id 时作用于本 Agent 的全部鼠标。

鼠标颜色由伴生 App 的光标主体显示。多鼠标和颜色依赖 DSH Skydive Mouse 伴生 App（1.6.0+）；UHID 系统鼠标只提供单鼠标兜底。不同子 Agent 可使用不同颜色；子 Agent 的 turn 结束只会隐藏它自己的鼠标。


## 三种输入模式

- **鼠标模式**：`move` 移动、`click` 点击/长按、`drag` 拖动、`scroll` 滚动；行为和之前一致。
- **手柄模式**：`skydive_mouse` 的 `joystick` 动作传入 `joystick_x`、`joystick_y`，它是半径 100 的虚拟圆圈内一点（-100..100）。离圆心越远速度越快，`atan2(y, x)` 决定方向（0°向右，90°向下）；伴生 App 持续移动光标。`joystick_stop` 停止，`duration_ms` 可限时（0/省略 = 持续，最长 30 秒安全上限），移动不点击。
- **触屏模式**：`touch_tap` / `touch_long` 直接在截图坐标点按或长按，不移动可见光标；仍要求 `observation`、`image_width`、`image_height` 和截图坐标。触屏操作会自动停止本 Agent 的手柄移动。

触屏模式需要先由 mcp__phone__screen(image:true) 取得 observation、image_width、image_height；鼠标模式的 click/drag/scroll 也仍使用截图坐标。手柄移动使用相对圆圈向量，不需要截图坐标。鼠标模式和手柄模式需要伴生 App 才能显示彩色光标，手柄循环由伴生 App 1.7.0+ 提供；触屏模式可直接走手机操控。
