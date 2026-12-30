# DSH-go-Android-Skydive

给 **DSH Go** 用的本机操控插件：让 Agent 在手机上使用**鼠标、手柄、触屏**三种输入模式，并在需要时显示可见光标和屏幕批注。

仓库把三部分放在一起：**DSH Go 原生插件**、可选的 **DSH Skydive Mouse 伴生 App**，以及可选的 **UHID 守护进程**。鼠标点击、拖动、滚动和触屏操作仍由 DSH Go 手机操控通道执行；手柄模式只移动可见光标，不点击。

## 组件

| 目录 | 内容 | 版本 | 说明 |
| --- | --- | --- | --- |
| `plugin/` | DSH Go 原生插件 | 0.9.0 | 注册 `skydive_mouse`，支持鼠标/手柄/触屏三种模式；内置 UHID jar |
| `companion/` | 伴生 App「DSH Skydive Mouse」源码 | 1.7.0 | 悬浮光标、多鼠标/颜色、批注和手柄持续移动；需要真机复测 |
| `uhid/` | UHID 守护进程源码 | 随 0.9.0 插件内置 | 通过 Android Shell 创建内核虚拟鼠标；只提供单鼠标兜底 |

伴生 App 的 `minSdk` 是 26（Android 8.0+），`targetSdk` 34，`versionCode` 8。UHID 是插件内置的备用路径，不需要单独安装 APK。

## 功能

### 三种输入模式

| 模式 | 动作 | 需要什么 | 坐标 |
| --- | --- | --- | --- |
| 鼠标模式 | `move`、`click`、`drag`、`scroll` | 可见光标可用；多鼠标/颜色和批注需要伴生 App（多鼠标 1.6.0+，当前 1.7.0） | `click`/`drag`/`scroll` 用截图坐标；`move` 用物理像素 |
| 手柄模式 | `joystick`、`joystick_stop` | **需要伴生 App 1.7.0+**；UHID 不支持 | `joystick_x`、`joystick_y`（半径 100 圆内） |
| 触屏模式 | `touch_tap`、`touch_long` | 只需要 DSH Go 手机操控通道，**不要求伴生 App** | 截图坐标 |

#### 1. 鼠标模式

- `move` 移动光标；`click` 点击（`button:"left"` 默认，`button:"right"` 为长按）；`drag` 拖动；`scroll` 滚动。
- `click`、`drag`、`scroll` 仍和 0.8.0 一样：先从 `mcp__phone__screen(image:true)` 取 `observation`、`image_width`、`image_height`，再传截图坐标。
- 多鼠标和颜色规则见下文；`click`、`drag`、`scroll` 可带 `mouse_id`。
- 鼠标颜色和可见光标由伴生 App 或 UHID 显示；真实点击/拖动/滚动由 DSH Go 手机操控执行。

#### 2. 手柄模式

- 手柄是一个**半径 100 的虚拟圆圈**：`joystick_x` 和 `joystick_y` 是圆内一点；x 向右为正，y 向下为正。
- 离圆心越远，速度越快；在圆心处速度为 0。方向由 `atan2(joystick_y, joystick_x)` 决定：0°向右，90°向下。
- 伴生 App 会持续移动光标，**不会点击**。手柄移动不需要截图坐标。
- 不传 `duration_ms`（或传 0）：持续移动，直到 `joystick_stop`、再次把摇杆设到圆心，或所属 Agent 的回合结束；持续模式最多 30 秒，防止失控。
- 传 `duration_ms`：按指定时间移动后自动停止；当前实现最多 60 秒。
- 可以使用本 Agent 的 `mouse_id` 或默认鼠标；需要伴生 App **1.7.0+**。只有 UHID 时不支持手柄模式。
- 超出圆半径的输入会被限制到圆内；`joystick_x`、`joystick_y` 必须是数字。

#### 3. 触屏模式

- `touch_tap` 直接点按截图坐标；`touch_long` 直接长按截图坐标。
- 同样必须提供最新的 `observation`、`image_width`、`image_height` 和截图坐标。
- 触屏操作**不移动可见光标**；触屏动作会自动停止本 Agent 正在运行的手柄移动。
- 不要求伴生 App，只要 DSH Go 手机操控通道可用即可。
- 真实的点按/长按仍会经过 DSH Go 的确认与安全规则。

### 可见鼠标与多鼠标

- 插件可以显示可见的系统光标，并执行 `show`、`hide`、`move`、`click`、`drag`、`scroll`。
- 每个 Agent（包括子 Agent）最多拥有 **5 个彩色鼠标**。用 `new_mouse` 创建，用 `list_mice` 查看，用 `remove_mouse` 移除；`remove_mouse` 需要指定 `mouse_id`。
- `new_mouse` 可选：
  - `mouse_id`：本 Agent 内的自定义鼠标 id，1–32 位，只允许字母、数字、`_`、`.`、`-`；不传时自动分配 `m1`–`m5`；重复 id 会被拒绝；
  - `color`：`#RRGGBB`（如 `#000000`）或 `red`、`green`、`yellow`、`orange`、`blue`、`white`、`black`；不传时插件会从调色板自动分配颜色，优先使用未使用的颜色。
- 不同子 Agent 可以各自使用不同颜色；`mouse_id` 只在所属 Agent 内有效，不同 Agent 可以使用相同的 `mouse_id`。
- 第一个 Agent 的第一只鼠标会认领伴生 App 的默认光标；之后创建的鼠标使用独立 id。
- `move`、`click`、`drag`、`scroll` 传 `mouse_id` 时操作指定鼠标；不传时使用本 Agent 的默认鼠标（第一只创建的鼠标，移除后取剩余的第一只）。
- `show`、`hide` 传 `mouse_id` 时只操作该鼠标；不传时作用于本 Agent 的全部鼠标；本 Agent 还没有鼠标时，`show` 会创建一个默认鼠标。
- 指定 `mouse_id` 的鼠标操作需要 **DSH Skydive Mouse 1.6.0+**（当前版本 1.7.0）伴生 App。只有 UHID 系统鼠标时只支持单鼠标，没有颜色。
- 多鼠标和颜色的规则来自 0.8.0 新增接口；手柄模式复用本 Agent 的鼠标或默认鼠标。

### 截图坐标与物理像素

- `click`、`drag`、`scroll`、`touch_tap`、`touch_long` 都必须先调用 `mcp__phone__screen(image:true)`，拿到最新的 `observation`、`image_width`、`image_height` 和截图，再带上这些字段和**截图坐标**。
- 每次换屏都要重新读屏；用旧 `observation` 会被拒绝。`mcp__phone__screen(image:true)` 返回的屏幕号（如 `s12`）就是 `observation`。
- DSH Go 自身界面不返回截图，也不能被操作；请先在桌面或普通 App 上完成取图和操作。
- `move` 和批注 `draw_line`、`draw_arrow`、`draw_rect`、`draw_circle` **不使用截图坐标**，而使用物理屏幕像素（例如 2800×1840）。
- 手柄模式使用 `joystick_x` / `joystick_y` 的相对向量，不使用截图坐标。

| 动作 | 坐标 |
| --- | --- |
| `click`、`drag`、`scroll`、`touch_tap`、`touch_long` | 截图坐标；必须带 `observation`、`image_width`、`image_height` |
| `move` | 物理屏幕像素 |
| `draw_line`、`draw_arrow`、`draw_rect`、`draw_circle` | 物理屏幕像素 |
| `joystick`、`joystick_stop` | 半径 100 的虚拟圆圈向量，不需要截图坐标 |

### 批注

- `draw_line` / `draw_arrow` 从 `x,y` 画到 `x2,y2`；`draw_rect` 画圆角矩形；`draw_circle` 以 `x,y` 为圆心、`radius` 为半径。
- 批注可使用 `color` 和 `width`（1–40）；坐标和半径使用物理屏幕像素。
- 批注需要 **DSH Skydive Mouse 1.7.0** 伴生 App 运行。
- 30 秒没有新批注、收到 `clear_annotations` 或一轮对话结束时，批注层会被清理。

### 自动隐藏与清理

- DSH Go 的 `turn.completed` 事件触发后，插件会隐藏当前 Agent 的鼠标；子 Agent 的回合只隐藏它自己的鼠标。
- 插件同时发送批注清理，并尝试隐藏 UHID 系统光标；持续移动的手柄也会随回合结束停止。
- 伴生 App 的批注层只在需要时创建；没有批注时会移除，不会一直挡住触摸屏。
- 离开前也可以显式调用 `hide`、`remove_mouse`、`joystick_stop` 或 `clear_annotations`。

## 版本与验证范围

| 项目 | 版本/环境 |
| --- | --- |
| 插件 | 0.9.0，`dshGo.minApp` 为 2.2.0 |
| 伴生 App | 1.7.0，`minSdk` 26，`targetSdk` 34，`versionCode` 8 |
| 测试环境 | DSH Go 2.3.3、DSH 0.3.0-rc.2、Android 12 / HarmonyOS 4.2 |
| 插件引擎范围 | `>=0.2.1-rc.2 <0.3.0-0 || >=0.3.0-alpha.1 <0.4.0-0` |

**已验证**：在 DSH Go 2.3.3 + DSH 0.3.0-rc.2（Android 12 / HarmonyOS 4.2）上，截图取图 → `skydive_mouse` 截图坐标 `click` / `drag` / `scroll` 的主流程已经验证。

**0.8.0 新增**：每 Agent 最多 5 个彩色鼠标的 `new_mouse` / `list_mice` / `remove_mouse` 接口和颜色规则来自插件和伴生 App 的实现；多鼠标、颜色和批注依赖伴生 App。

**0.9.0 新增（需要真机复测）**：手柄路由、圆圈范围限制、持续/限时、停止，以及 `touch_tap` / `touch_long`，插件侧已用 mock 测试通过；伴生 App 1.7.0 已编译，但还需要安装到真机后完成复测。**在真机复测完成前，不应把 0.9.0 的手柄/触屏模式当作已经完全验证。**

**可选兜底**：只装插件、开启 Android Shell 时，可以用 UHID 单鼠标运行；UHID 不提供颜色、多鼠标、手柄或批注。触屏模式不要求伴生 App，但仍要求 DSH Go 手机操控通道可用。

## 安装

### 1. 安装伴生 App 1.7.0

从 [Releases](https://github.com/Spacr8507/DSH-go-Android-Skydive/releases/tag/v0.9.0) 下载 `DSH-Skydive-Mouse-1.7.0.apk` 并安装。打开 **DSH Skydive Mouse** 后：

1. 允许 **显示在其他应用上层（悬浮窗）**。
2. 在 App 内点 **开启悬浮鼠标**。
3. 允许 **通知**；需要后台存活时点 **后台保活**，允许 **忽略电池优化**。
4. 华为/鸿蒙或其他定制系统如果仍杀后台，请在系统设置里把本 App 的应用启动管理改为手动管理，允许 **自启动、关联启动、后台活动**。
5. 保持伴生 App 运行，再继续安装插件。

手柄模式、多鼠标/颜色和批注都需要伴生 App 1.7.0；触屏模式和 UHID 单鼠标兜底可以不安装伴生 App。

### 2. 安装插件 0.9.0

从 [Releases](https://github.com/Spacr8507/DSH-go-Android-Skydive/releases/tag/v0.9.0) 下载 `DSH-go-Android-Skydive-0.9.0.tgz`，然后在 DSH Go 中：

1. 打开 **设置 › 插件 › 已安装**。
2. 点 Android 本机引擎的 **从本地导入**。
3. 选择 `DSH-go-Android-Skydive-0.9.0.tgz`，核对包名 `local-dsh-go-android-skydive` 和版本 `0.9.0`。
4. 按提示 **重启一次 DSH Go 引擎**，让新插件生效。

DSH Go 的 **从本地导入** 只接受带 `dsh.bundle` 的 `npm pack` tgz，不能用 ZIP 或目录代替。主机上也可以使用：

```sh
dsh plugin --profile web add /绝对路径/DSH-go-Android-Skydive/plugin
```

### 3. 可选：Android Shell / UHID 单鼠标

如果不想安装伴生 App，在 DSH Go 中进入 **设置 › 手机操控**：

1. 打开 **Android Shell**，选择可用的 Shizuku / 无线 ADB / Root 身份。
2. 确认 shell 能读写 `/dev/uhid`。
3. 打开 **Skydive 模式**。

第一次使用 `skydive_mouse` 时 DSH Go 会弹出 Android Shell 确认，属于正常流程。插件包已经内置 `dsh-uhid-mouse.jar`，不需要另外下载守护进程。此路径只有单鼠标，不支持手柄/颜色/批注；触屏模式则直接走手机操控通道。

## 使用顺序

1. 先调用 `mcp__phone__screen(image:true)` 取得当前屏幕的 `observation`、`image_width`、`image_height` 和模型实际收到的截图。
2. 再调用 `skydive_mouse` 的 `click`、`drag`、`scroll`、`touch_tap` 或 `touch_long`，同时传入 `observation`、`image_width`、`image_height` 和截图坐标。
3. 每换一屏重新调用 `mcp__phone__screen(image:true)`，使用新的 `observation`。
4. `move`、批注和手柄不需要截图坐标：`move`/批注用物理像素，手柄用 `joystick_x`/`joystick_y`。

```json
// 先读屏（工具会返回屏幕号和 image_width / image_height）
{ "name": "mcp__phone__screen", "arguments": { "image": true } }

// 截图坐标点击（示例：屏幕号假设为 s12，截图 1300×854）
{
  "name": "skydive_mouse",
  "arguments": {
    "action": "click",
    "observation": "s12",
    "image_width": 1300,
    "image_height": 854,
    "x": 640,
    "y": 420
  }
}
```

`click` 的 `button` 可选 `left`（默认）或 `right`（右键会发长按）；`drag` 使用 `x,y` 到 `x2,y2` 和可选 `duration_ms`（100–2000，默认 400）；`scroll` 使用 `direction`（默认 `down`）和 `amount`（1–3，默认 1）。

### `scroll` 的测试范围

`scroll` 要在真正可滚动的列表页测试，例如 B 站主界面或系统设置列表。桌面壁纸、伙伴小屋桌面页、DSH Go 自身界面和悬浮小窗可能不响应滚动；这些位置没有画面变化，不能作为注入失败的证据。

## 多鼠标示例

下面这些命令都在同一个 Agent 上下文中执行；`mouse_id` 只在本 Agent 内有效。

```json
// 创建两只彩色鼠标
{ "name": "skydive_mouse", "arguments": { "action": "new_mouse", "mouse_id": "left", "color": "#FF3B30" } }
{ "name": "skydive_mouse", "arguments": { "action": "new_mouse", "mouse_id": "right", "color": "#2F8CFF" } }

// 查看本 Agent 的鼠标、颜色、可见性和位置
{ "name": "skydive_mouse", "arguments": { "action": "list_mice" } }

// 先读屏，再用指定鼠标点击（换成最新的 observation 和截图尺寸）
{ "name": "skydive_mouse", "arguments": { "action": "click", "mouse_id": "left", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 640, "y": 420 } }

// 用另一只鼠标拖动（起点和终点都是截图坐标）
{ "name": "skydive_mouse", "arguments": { "action": "drag", "mouse_id": "right", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 640, "y": 420, "x2": 640, "y2": 600, "duration_ms": 400 } }

// 用指定鼠标滚动；scroll 同样要求最新的截图和截图坐标
{ "name": "skydive_mouse", "arguments": { "action": "scroll", "mouse_id": "left", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 640, "y": 420, "direction": "down", "amount": 1 } }

// 只移除指定鼠标
{ "name": "skydive_mouse", "arguments": { "action": "remove_mouse", "mouse_id": "left" } }
```

`show` / `hide` 的规则：

```json
// 只显示 / 隐藏指定鼠标
{ "name": "skydive_mouse", "arguments": { "action": "show", "mouse_id": "left" } }
{ "name": "skydive_mouse", "arguments": { "action": "hide", "mouse_id": "left" } }

// 不传 mouse_id：本 Agent 的全部鼠标一起显示 / 隐藏
{ "name": "skydive_mouse", "arguments": { "action": "show" } }
{ "name": "skydive_mouse", "arguments": { "action": "hide" } }
```

## 手柄与触屏示例

```json
// 手柄：圆内一点；x 向右为正，y 向下为正
// joystick_x=50, joystick_y=-50：向右上方向移动，速度由离圆心距离决定
{ "name": "skydive_mouse", "arguments": { "action": "joystick", "mouse_id": "left", "joystick_x": 50, "joystick_y": -50 } }

// 限时 2 秒后自动停止
{ "name": "skydive_mouse", "arguments": { "action": "joystick", "mouse_id": "left", "joystick_x": 50, "joystick_y": 0, "duration_ms": 2000 } }

// 停止指定手柄；不传 mouse_id 时停止本 Agent 的默认鼠标
{ "name": "skydive_mouse", "arguments": { "action": "joystick_stop", "mouse_id": "left" } }

// 触屏：先读屏，然后直接点按 / 长按截图坐标；不移动可见光标
{ "name": "skydive_mouse", "arguments": { "action": "touch_tap", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 500, "y": 600 } }
{ "name": "skydive_mouse", "arguments": { "action": "touch_long", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 700, "y": 400 } }
```

## 子 Agent 颜色示例

每个子 Agent 有自己的鼠标 id 空间。可以让不同子 Agent 使用不同的颜色；不传 `color` 时插件会自动分配颜色。

```json
// 子 Agent A 的上下文
{ "name": "skydive_mouse", "arguments": { "action": "new_mouse", "mouse_id": "worker", "color": "#FF3B30" } }
{ "name": "skydive_mouse", "arguments": { "action": "click", "mouse_id": "worker", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 300, "y": 500 } }

// 子 Agent B 的上下文；可以重复使用同一个本地 mouse_id
{ "name": "skydive_mouse", "arguments": { "action": "new_mouse", "mouse_id": "worker", "color": "#2F8CFF" } }
{ "name": "skydive_mouse", "arguments": { "action": "click", "mouse_id": "worker", "observation": "s12", "image_width": 1300, "image_height": 854, "x": 800, "y": 500 } }
```

这种颜色区分依赖 **DSH Skydive Mouse 1.7.0**；只有 UHID 时没有颜色，也只有一个系统光标。多个 Agent 同时操作时，真实输入仍共用 DSH Go 的手机操控通道，可能排队或互相影响。

## 安全与边界

- 真实点击、长按、拖动、滚动和触屏操作仍由 **DSH Go 手机操控**执行，会走 DSH Go 的确认、权限和安全限制；插件不会绕过这些确认。
- 手柄模式只移动可见光标，不会点击或长按。
- 登录、验证码、支付、发送消息、删除内容、修改系统设置，或模型没有把握的步骤，应停下让用户确认，必要时转交用户处理（handoff）。
- **不要操作 DSH Go 自身界面**。DSH Go 自身界面不返回截图，也不是 Skydive 的操作目标。
- 用户关闭 Skydive 模式后，插件不再主动接管手机。
- `show` / `hide` / `move` / 手柄 / 批注能给出可见反馈，但不代表有权执行真实输入；真实输入始终以手机操控通道为准。
- 不要把 token、验证码、密码或 keystore 写进 README、脚本或仓库。

## 已知限制

- 实际输入只有一个 DSH Go 手机操控通道；多个 Agent 并发调用可能排队、互相影响，颜色只区分可见光标。
- 多鼠标和颜色需要 **DSH Skydive Mouse 1.6.0+** 伴生 App；只有 UHID 时是单鼠标，没有颜色。
- 手柄模式需要 **伴生 App 1.7.0+**；UHID 不支持手柄。
- 一旦某个 Agent 创建了多鼠标，后续这些鼠标的操作依赖伴生 App 持续运行；伴生 App 停止时不会自动变成 UHID 多鼠标。
- 批注需要伴生 App；UHID 不能画批注。
- 触屏模式不移动可见光标，也不要求伴生 App；但需要手机操控通道。
- `scroll` 需要在真正可滚动的列表页验证；桌面壁纸、DSH Go 自身界面、悬浮小窗可能不响应。
- DSH Go 自身界面的坐标操作受限，且不返回截图；请使用桌面或普通 App。
- 伴生 App 是前台服务，部分系统仍可能杀后台；需要允许悬浮窗、通知、忽略电池优化、自启动、关联启动和后台活动。
- UHID 依赖 Android Shell 对 `/dev/uhid` 的访问；Shizuku、ADB、Root 或设备策略不允许时，请改用伴生 App。
- 0.9.0 的手柄和触屏模式：插件侧 mock 测试通过、伴生 App 1.7.0 已编译，但真机复测尚未完成。
- 本仓库不包含 DSH Go 的 APK 或源码；请先安装支持插件机制的 DSH Go。

## 目录结构

```text
.
├── plugin/                         # DSH Go 原生插件 0.9.0
│   ├── package.json
│   ├── cordis.patch.yml
│   ├── lib/index.js
│   ├── README.md
│   └── assets/dsh-uhid-mouse.jar
├── companion/                      # DSH Skydive Mouse 1.7.0 源码
│   ├── AndroidManifest.xml
│   └── src/dev/dshgo/skydive/*.java
├── uhid/                           # UHID 守护进程源码
│   └── src/com/dshgo/uhid/UhidMouseDaemon.java
├── release/
│   ├── DSH-go-Android-Skydive-0.9.0.tgz
│   └── DSH-Skydive-Mouse-1.7.0.apk
├── README.md
├── LICENSE
├── NOTICE.md
├── BUILDING.md
└── .gitignore
```

`plugin/README.md` 是随插件包分发的说明；本 README 是版本、安装和使用信息的主文档。构建方式见 [BUILDING.md](BUILDING.md)。

## 安装包与 Release

| 文件 | 用途 | GitHub Release |
| --- | --- | --- |
| `DSH-go-Android-Skydive-0.9.0.tgz` | DSH Go 插件 0.9.0（含 UHID jar） | [下载](https://github.com/Spacr8507/DSH-go-Android-Skydive/releases/download/v0.9.0/DSH-go-Android-Skydive-0.9.0.tgz) |
| `DSH-Skydive-Mouse-1.7.0.apk` | DSH Skydive Mouse 伴生 App 1.7.0 | [下载](https://github.com/Spacr8507/DSH-go-Android-Skydive/releases/download/v0.9.0/DSH-Skydive-Mouse-1.7.0.apk) |

两个文件也在仓库的 `release/` 文件夹中；下载整个仓库 ZIP 会同时得到它们。Release 页只放当前版本这两个附件，不放 keystore、构建目录或旧版本。

## 共同作者

- Spacr8507
- DeepSeek

## 许可证与致谢

本项目整体按 **AGPL-3.0** 发布，完整文本见 [LICENSE](LICENSE)。

本项目参考了 **DSH Go**（AGPL-3.0，[ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)）的 Skydive 指针/批注视觉与相关实现，具体参考文件、伴生 App 和 UHID 说明见 [NOTICE.md](NOTICE.md)。DSH Go 的 APK 和源码没有放进本仓库；这是一个社区项目，不是 DSH Go 官方发行版。

仓库不包含 `skydive.keystore`、token、签名口令、`build/` 产物、旧版本 APK 或未经脱敏的个人截图/设备信息。需要迁移或贡献代码时，请保持这些文件在仓库外。

## English summary

DSH-go-Android-Skydive is a community DSH Go plugin with three input modes: mouse, gamepad-style joystick, and direct touch. The mouse mode keeps `move`, `click`, `drag`, and `scroll`; joystick mode takes a point inside a virtual circle of radius 100 and moves a visible cursor without clicking; `touch_tap` and `touch_long` press directly at screenshot coordinates without moving the cursor. Up to five colored cursors can be owned per Agent through the **DSH Skydive Mouse** companion app.

Install companion app **1.7.0** with overlay, notification, battery-optimization, and background/auto-start permissions when you need multi-cursor, colors, joystick, or annotations. Install plugin **0.9.0** in DSH Go and restart the engine. Before `skydive_mouse` `click`/`drag`/`scroll`/`touch_tap`/`touch_long`, call `mcp__phone__screen(image:true)` and pass its `observation`, image dimensions, and screenshot coordinates; `move` and annotations use physical screen pixels. Real input still goes through DSH Go phone control and its confirmations, so never bypass confirmations or operate DSH Go's own UI. Touch mode does not require the companion app; joystick mode requires companion app 1.7.0+ and is not supported by UHID.

Tested environment: DSH Go 2.3.3, DSH 0.3.0-rc.2, Android 12 / HarmonyOS 4.2; companion `minSdk` is 26. The 0.9.0 plugin-side joystick/touch paths have passed mock tests, and companion 1.7.0 has been compiled, but real-device retesting is still pending. Released under AGPL-3.0; see `NOTICE.md` for DSH Go references. Co-authors: Spacr8507 and DeepSeek.
