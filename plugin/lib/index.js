// DSH-go-Android-Skydive
// Runs in the DSH engine and contributes a native settings entry, a control panel,
// a composer action, a system-prompt section and a skydive_mouse tool.
// The visible cursor is a real UHID system mouse created through DSH Go's
// Android Shell channel (localhost:39218). The optional companion app
// "DSH Skydive Mouse" (localhost:39217) remains as a fallback. Real input still
// goes through DSH Go's safety-gated phone-control channel.
import { access, copyFile, mkdir, readFile } from 'node:fs/promises'
import net from 'node:net'
import { fileURLToPath } from 'node:url'

export const name = 'local-dsh-go-android-skydive'

const PHONE_BRIDGE = '/var/lib/dsh-app/phone/bridge.json'
const MOUSE_PORT = 39217
const UHID_PORT = 39218
const UHID_JAR_SOURCE = fileURLToPath(new URL('../assets/dsh-uhid-mouse.jar', import.meta.url))
const UHID_JAR_PUBLIC = '/sdcard/Download/DSH-Go/dsh-uhid-mouse.jar'
const UHID_START_COMMAND = 'J=/sdcard/Download/DSH-Go/dsh-uhid-mouse.jar; C=/data/local/tmp/dsh-uhid-mouse.jar; cp "$J" "$C" || exit 3; (if command -v setsid >/dev/null 2>&1; then setsid nohup /system/bin/app_process -Djava.class.path="$C" /system/bin --nice-name=dsh_uhid_mouse com.dshgo.uhid.UhidMouseDaemon 39218 </dev/null >/data/local/tmp/dsh-uhid-mouse.log 2>&1 & else nohup /system/bin/app_process -Djava.class.path="$C" /system/bin --nice-name=dsh_uhid_mouse com.dshgo.uhid.UhidMouseDaemon 39218 </dev/null >/data/local/tmp/dsh-uhid-mouse.log 2>&1 & fi); sleep 1; echo DSH_WM; wm size 2>/dev/null; echo DSH_LOG; tail -n 3 /data/local/tmp/dsh-uhid-mouse.log 2>/dev/null; echo DSH_UHID_STARTED'
let uhidPhysical = null
let uhidScreenSize = null
let uhidJarReady = Promise.resolve()
const RULES = [
  'DSH Skydive 模式已开启。',
  '当用户明确要求操作这台手机时，先读屏，再用 DSH Go 的手机操控工具和 skydive_mouse 工具行动。',
  '需要鼠标动作时用 skydive_mouse。鼠标模式沿用 move/click/drag/scroll；伴生 App 运行中时优先使用它（多鼠标和颜色必须用它），没有伴生 App 时才用 Android Shell 启动 UHID 单鼠标。',
  '调用 skydive_mouse 的 click/drag/scroll 前，先用 mcp__phone__screen(image:true) 拿一张当前截图，把屏幕号 observation、image_width、image_height 和截图坐标一起传给 skydive_mouse。截图坐标通常如 1300×854，不是物理屏 2800×1840；每换一屏都要重新读屏。DSH Go 自己的界面不给截图，先在桌面或普通 App 上操作。move 和画批注使用物理屏幕像素。',
  '一个 Agent 最多拥有 5 个鼠标：用 skydive_mouse 的 new_mouse 创建（可传 color 如 #000000 和自定义 mouse_id），用 list_mice 查看、remove_mouse 移除。之后在 show/hide/move/click/drag/scroll 里传 mouse_id；不同子 Agent 用不同颜色。move/click/drag/scroll 不传 mouse_id 时用本 Agent 默认鼠标；show/hide 不传时作用于本 Agent 全部鼠标。',
  '多鼠标和颜色需要 DSH Skydive Mouse 伴生 App；只有 UHID 系统鼠标时只能单鼠标、没有颜色。',
  '手柄模式用 skydive_mouse 的 joystick 动作：joystick_x、joystick_y 是半径为 100 的虚拟圆圈内选的点，离圆心越远速度越快，角度决定移动方向（0°向右，90°向下）；joystick_stop 停止，传 duration_ms 可限时；持续模式有 30 秒安全上限。手柄移动只动光标，不点击；需要伴生 App 和本 Agent 的彩色鼠标。',
  '触屏模式用 skydive_mouse 的 touch_tap / touch_long 动作：直接在截图坐标点按或长按，不移动可见鼠标；同样需要 observation、image_width、image_height 和截图坐标。',
  '需要在屏幕上圈画或指点时，用 skydive_mouse 的 draw_line、draw_arrow、draw_rect、draw_circle 动作（坐标用屏幕像素）；用 clear_annotations 清除。批注需要 DSH Skydive Mouse 伴生 App 运行，且会留在屏幕上直到清除。',
  '实际点击、长按和滑动仍由 DSH Go 手机操控工具执行，会走手机操控确认；不要绕过确认，也不要用未受控的捷径代替。',
  '遇到登录、验证码、支付、发送、删除、系统设置或你不确定的步骤，停下让用户确认或交给用户处理。',
  '不要操作 DSH Go 自己的界面。用户说关闭 Skydive 模式后，不再主动接管手机。',
].join('\n')

const START_ZH = [
  '进入 Skydive 模式：先查看手机当前屏幕，用 skydive_mouse 移动系统鼠标并执行左键、右键、拖动或滚动；需要输入文字时再用手机操控工具。',
  '坐标动作前先用 mcp__phone__screen(image:true) 拿最新 observation 和 image_width/image_height，再把截图坐标传给 skydive_mouse；move/画批注才用物理屏幕像素。',
  '每一步先读屏再操作；遇到登录、验证码、支付、发送、删除或系统设置，停下来让我确认或由我处理。',
  '不要操作 DSH Go 自己的界面。',
  '',
  '任务：把这里换成你要做的事',
].join('\n')

const START_EN = [
  'Enter Skydive mode: read the phone screen first, use skydive_mouse to move the system cursor and perform left click, right click, drag, or scroll; use phone control for typing when needed.',
  'Before click/drag/scroll, call mcp__phone__screen(image:true) for the latest observation and image_width/image_height, then pass them with screenshot coordinates to skydive_mouse. Screenshots are usually 1300×854, not the 2800×1840 physical screen. Re-read after every screen change. DSH Go\'s own UI does not return a screenshot; use the desktop or a normal app.',
  'Read before every action. For login, verification codes, payments, sending, deletion, or system settings, stop and ask me or hand off.',
  'Do not operate the DSH Go interface itself.',
  '',
  'Task: replace this with what you want done',
].join('\n')

const isZh = (locale) => !String(locale ?? '').startsWith('en')

function boolOf(value) {
  if (typeof value === 'boolean') return value
  if (value && typeof value === 'object' && typeof value.checked === 'boolean') return value.checked
  if (typeof value === 'string') {
    if (value === 'true' || value === '1' || value === 'on') return true
    if (value === 'false' || value === '0' || value === 'off') return false
  }
  return undefined
}

function shortError(error) {
  const message = String(error?.message ?? error ?? '')
  return message.length > 240 ? `${message.slice(0, 240)}…` : message
}

function fail(message) {
  return { ok: false, message }
}

async function phoneBridgeStatus() {
  try {
    await access(PHONE_BRIDGE)
    return { available: true, zh: '已检测到', en: 'Detected' }
  } catch {
    return { available: false, zh: '未检测到', en: 'Not detected' }
  }
}

// ---------------------------------------------------------------------------
// Companion app: plain line-delimited JSON over 127.0.0.1:39217.

function mouseRequest(command, options = {}) {
  const timeoutMs = options.timeoutMs ?? 3000
  const signal = options.signal
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new Error('已取消'))
      return
    }
    const socket = net.createConnection({ host: '127.0.0.1', port: MOUSE_PORT })
    let buffer = ''
    let done = false
    let timer
    let onAbort

    const finish = (fn, value) => {
      if (done) return
      done = true
      clearTimeout(timer)
      if (onAbort) signal?.removeEventListener('abort', onAbort)
      try {
        socket.destroy()
      } catch {
        // The socket may already be closed.
      }
      fn(value)
    }

    timer = setTimeout(() => finish(reject, new Error('虚拟鼠标 App 响应超时')), timeoutMs)
    timer.unref?.()
    if (signal) {
      onAbort = () => finish(reject, new Error('已取消'))
      signal.addEventListener('abort', onAbort, { once: true })
    }

    socket.setEncoding('utf8')
    socket.on('connect', () => {
      try {
        socket.write(`${JSON.stringify(command)}\n`)
      } catch (error) {
        finish(reject, error)
      }
    })
    socket.on('data', (chunk) => {
      buffer += chunk
      const newline = buffer.indexOf('\n')
      if (newline < 0) return
      try {
        finish(resolve, JSON.parse(buffer.slice(0, newline)))
      } catch (error) {
        finish(reject, error)
      }
    })
    socket.on('error', (error) => finish(reject, error))
    socket.on('close', () => {
      if (!done) finish(reject, new Error('虚拟鼠标 App 已关闭连接'))
    })
  })
}

async function mouseRunning() {
  try {
    const response = await mouseRequest({ cmd: 'status' }, { timeoutMs: 800 })
    return response?.ok === true
  } catch {
    return false
  }
}

function mouseErrorText(zh) {
  return zh
    ? '虚拟鼠标 App 未启动，未执行屏幕动作。请先打开 DSH Skydive Mouse，允许悬浮窗并点“开启悬浮鼠标”。'
    : 'The DSH Skydive Mouse overlay app is not running, so no screen action was performed. Open it, allow overlays, and turn on the floating mouse.'
}

async function requireMouse(zh) {
  try {
    const response = await mouseRequest({ cmd: 'status' }, { timeoutMs: 900 })
    if (response?.ok === true) return null
  } catch {
    // Fall through to the friendly error.
  }
  return mouseErrorText(zh)
}


const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

function uhidRequest(payload, options = {}) {
  const timeoutMs = options.timeoutMs ?? 2000
  const signal = options.signal
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new Error('已取消'))
      return
    }
    const socket = net.createConnection({ host: '127.0.0.1', port: UHID_PORT })
    let buffer = ''
    let done = false
    let timer
    let onAbort
    const finish = (fn, value) => {
      if (done) return
      done = true
      clearTimeout(timer)
      if (onAbort) signal?.removeEventListener('abort', onAbort)
      try {
        socket.destroy()
      } catch {
        // Already closed.
      }
      fn(value)
    }
    timer = setTimeout(() => finish(reject, new Error('UHID 鼠标响应超时')), timeoutMs)
    timer.unref?.()
    if (signal) {
      onAbort = () => finish(reject, new Error('已取消'))
      signal.addEventListener('abort', onAbort, { once: true })
    }
    socket.setEncoding('utf8')
    socket.on('connect', () => {
      try {
        socket.write(`${payload}\n`)
      } catch (error) {
        finish(reject, error)
      }
    })
    socket.on('data', (chunk) => {
      buffer += chunk
      const newline = buffer.indexOf('\n')
      if (newline < 0) return
      finish(resolve, buffer.slice(0, newline).trim())
    })
    socket.on('error', (error) => finish(reject, error))
    socket.on('close', () => {
      if (!done) finish(reject, new Error('UHID 鼠标连接已关闭'))
    })
  })
}

function parseUhidStatus(line) {
  const out = {}
  for (const part of String(line).split(/\s+/).slice(2)) {
    const index = part.indexOf('=')
    if (index > 0) out[part.slice(0, index)] = part.slice(index + 1)
  }
  return out
}

async function uhidPing() {
  try {
    const line = await uhidRequest('PING', { timeoutMs: 800 })
    return line.startsWith('OK')
  } catch {
    return false
  }
}

async function uhidStatus() {
  try {
    const line = await uhidRequest('STATUS', { timeoutMs: 800 })
    if (!line.startsWith('OK')) return null
    const raw = parseUhidStatus(line)
    return {
      ...raw,
      visible: raw.visible === '1',
      width: Number(raw.width),
      height: Number(raw.height),
      x: Number(raw.x),
      y: Number(raw.y),
      started: raw.started === '1',
      opened: raw.opened === '1',
    }
  } catch {
    return null
  }
}

async function ensureUhidScreen(exec, landscape) {
  if (!uhidPhysical) return null
  let width = uhidPhysical.w
  let height = uhidPhysical.h
  if ((landscape && width < height) || (!landscape && width > height)) {
    const swap = width
    width = height
    height = swap
  }
  if (uhidScreenSize?.w === width && uhidScreenSize?.h === height) return uhidScreenSize
  const reply = await uhidRequest(`SIZE ${width} ${height}`, { timeoutMs: 1500, signal: exec?.signal })
  if (!reply.startsWith('OK')) throw new Error(reply || 'UHID 无法设置屏幕尺寸')
  uhidScreenSize = { w: width, h: height }
  return uhidScreenSize
}

async function prepareUhid(exec, landscape) {
  if (!uhidPhysical) {
    const status = await uhidStatus()
    if (status?.width && status?.height) uhidPhysical = { w: status.width, h: status.height }
  }
  if (uhidPhysical) return ensureUhidScreen(exec, landscape)
  const status = await uhidStatus()
  if (status?.width && status?.height) uhidScreenSize = { w: status.width, h: status.height }
  return uhidScreenSize
}

async function startUhid(exec) {
  await uhidJarReady
  const shell = await callPhoneTool('android_shell', { command: UHID_START_COMMAND, timeout_ms: 20000 }, exec)
  if (shell.isError) {
    return { ok: false, message: shell.text || 'Android Shell 拒绝了启动虚拟鼠标的请求。' }
  }
  const sizeMatch = shell.text.match(/Physical size:\s*(\d+)x(\d+)/i)
  if (sizeMatch) uhidPhysical = { w: Number(sizeMatch[1]), h: Number(sizeMatch[2]) }
  for (let attempt = 0; attempt < 12; attempt += 1) {
    if (await uhidPing()) return { ok: true }
    await sleep(120)
  }
  const tail = shell.text.replace(/\s+/g, ' ').trim().slice(0, 320)
  return {
    ok: false,
    message: `UHID 鼠标没有启动。请确认 设置 › 手机操控 › Android Shell 已开启，并且 shell 能读写 /dev/uhid。${tail}`,
  }
}

async function ensureMouse(exec, options = {}) {
  if (await mouseRunning()) return { kind: 'companion' }
  if (await uhidPing()) return { kind: 'uhid' }
  if (options.start !== false) {
    if (await startCompanionApp(exec)) return { kind: 'companion' }
    const started = await startUhid(exec)
    if (started.ok) return { kind: 'uhid' }
    return {
      kind: null,
      message: `${started.message} 如果不想使用 Android Shell，请安装并打开 DSH Skydive Mouse 伴生 App。`,
    }
  }
  return {
    kind: null,
    message: '没有可用的虚拟鼠标。请在 设置 › 手机操控 › Android Shell 开启后重试；或启动 DSH Skydive Mouse 伴生 App。',
  }
}

async function captureScreen(exec, image) {
  const startedAt = Date.now()
  const debug = () => {
    const caller = exec?.phoneCaller || {}
    return [
      `hasPhoneCaller=${Boolean(exec?.phoneCaller)}`,
      `sessionId=${caller.sessionId ?? '-'}`,
      `runId=${caller.runId ?? '-'}`,
      `callId=${exec?.callId ?? '-'}`,
      `elapsedMs=${Date.now() - startedAt}`,
    ].join('; ')
  }
  let result
  try {
    result = await callPhoneTool('screen', { image: image === true, detail: true }, exec)
  } catch (error) {
    throw new Error(`读屏调用失败（${debug()}）：${error?.message || error}`)
  }
  if (result.isError) throw new Error(result.text || '读屏失败')
  const match = result.text.match(/屏幕\s+([sb]\d+)/)
  if (!match) {
    const raw = String(result.text || '').replace(/\s+/g, ' ').trim()
    const parts = Array.isArray(result.contentTypes) ? result.contentTypes.join(',') : 'unknown'
    const detail = `${debug()}; isError=${result.isError}; parts=${parts || 'none'}; textLength=${String(result.text || '').length}; raw=${raw ? raw.slice(0, 240) : 'empty'}`
    throw new Error(`读屏没有返回屏幕号（${detail}）`)
  }
  return { observation: match[1], landscape: /横屏/.test(result.text), text: result.text }
}

/**
 * Coordinate actions need the observation and screenshot dimensions from the
 * model's own `mcp__phone__screen(image:true)` call. DSH Go only accepts
 * coordinate gestures against a screenshot that the model actually received
 * and kept; a screenshot read only by this plugin is rejected, so never
 * silently fall back to a second direct screen read here.
 */
function gestureInputs(args) {
  const observation = typeof args?.observation === 'string' ? args.observation.trim() : ''
  const imageWidth = Number(args?.image_width)
  const imageHeight = Number(args?.image_height)
  if (!observation) {
    return { error: '坐标操作需要先调用 mcp__phone__screen(image:true)，并把返回的屏幕号作为 observation 传入。' }
  }
  if (!Number.isInteger(imageWidth) || imageWidth <= 0 || !Number.isInteger(imageHeight) || imageHeight <= 0) {
    return { error: '坐标操作需要 image_width 和 image_height（screen(image:true) 返回的截图尺寸，如 1300、854）。' }
  }
  return { observation, imageWidth, imageHeight }
}

function imagePointIn(x, y, imageWidth, imageHeight) {
  if (x < 0 || x >= imageWidth || y < 0 || y >= imageHeight) return null
  return { x, y }
}

async function physicalSizeForMouse(mouse, signal) {
  if (mouse.kind === 'companion') {
    try {
      const status = await mouseRequest({ cmd: 'status' }, { timeoutMs: 1200, signal })
      const width = Number(status.width)
      const height = Number(status.height)
      if (width > 0 && height > 0) return { width, height }
    } catch {
      // Fall back to the un-scaled coordinates.
    }
  }
  if (mouse.kind === 'uhid') {
    const status = await uhidStatus()
    if (status?.width > 0 && status.height > 0) return { width: status.width, height: status.height }
  }
  return null
}

function scaleImagePoint(point, imageWidth, imageHeight, physical) {
  if (!physical) return point
  return {
    x: Math.max(0, Math.min(physical.width - 1, Math.round(point.x * physical.width / imageWidth))),
    y: Math.max(0, Math.min(physical.height - 1, Math.round(point.y * physical.height / imageHeight))),
  }
}

function ownerKeyOf(exec) {
  return String(exec?.agent?.id ?? exec?.phoneCaller?.sessionId ?? 'unknown')
}

function ownerMouseState(owner) {
  let state = agentMice.get(owner)
  if (!state) {
    state = { mice: new Map(), defaultId: null }
    agentMice.set(owner, state)
  }
  return state
}

function parseMouseColor(raw) {
  const value = typeof raw === 'string' ? raw.trim() : ''
  if (!value) return { value: null }
  if (/^#[0-9a-fA-F]{6}$/.test(value)) return { value: value.toUpperCase() }
  const names = {
    red: '#FF3B30',
    green: '#34C759',
    yellow: '#FFCC00',
    orange: '#FF9500',
    blue: '#2F8CFF',
    white: '#FFFFFF',
    black: '#000000',
  }
  const named = names[value.toLowerCase()]
  if (named) return { value: named }
  return { error: '颜色必须是 #RRGGBB（如 #000000）或 red/green/yellow/orange/blue/white/black。' }
}

function autoMouseColor(owner) {
  const used = new Set()
  for (const state of agentMice.values()) {
    for (const mouse of state.mice.values()) used.add(String(mouse.color).toUpperCase())
  }
  for (const color of MOUSE_COLOR_PALETTE) {
    if (!used.has(color)) return color
  }
  return MOUSE_COLOR_PALETTE[ownerMouseState(owner).mice.size % MOUSE_COLOR_PALETTE.length]
}

function nextMouseId(state) {
  for (let i = 1; i <= MAX_MICE_PER_AGENT; i += 1) {
    if (!state.mice.has(`m${i}`)) return `m${i}`
  }
  return null
}

async function startCompanionApp(exec) {
  if (await mouseRunning()) return true
  try {
    const opened = await callPhoneTool('open', { url: 'dshskydive://start' }, exec)
    if (opened.isError) return false
  } catch {
    return false
  }
  for (let attempt = 0; attempt < 24; attempt += 1) {
    if (await mouseRunning()) return true
    await sleep(150)
  }
  return false
}

async function ensureCompanionApp(exec) {
  if (await mouseRunning()) return true
  return await startCompanionApp(exec)
}

async function ensureMouseForOwner(exec, owner, requestedId) {
  const state = agentMice.get(owner)
  if (requestedId || (state && state.mice.size > 0)) {
    if (!(await ensureCompanionApp(exec))) {
      return { kind: null, message: '本 Agent 的彩色鼠标需要 DSH Skydive Mouse 伴生 App 运行。' }
    }
    return { kind: 'companion' }
  }
  return await ensureMouse(exec, { start: true })
}

async function createAgentMouse(exec, owner, args) {
  const state = ownerMouseState(owner)
  if (state.mice.size >= MAX_MICE_PER_AGENT) {
    return { error: `每个 Agent 最多 ${MAX_MICE_PER_AGENT} 个鼠标；本 Agent 已满。` }
  }
  let localId = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
  if (localId) {
    if (!/^[A-Za-z0-9_.-]{1,32}$/.test(localId)) {
      return { error: 'mouse_id 只能包含字母、数字、_ . -，长度 1–32。' }
    }
    if (state.mice.has(localId)) return { error: `本 Agent 已有 mouse_id「${localId}」。` }
  } else {
    localId = nextMouseId(state)
    if (!localId) return { error: `每个 Agent 最多 ${MAX_MICE_PER_AGENT} 个鼠标。` }
  }
  const parsedColor = parseMouseColor(args?.color)
  if (parsedColor.error) return { error: parsedColor.error }
  const color = parsedColor.value || autoMouseColor(owner)
  if (!(await ensureCompanionApp(exec))) {
    return { error: '多鼠标和颜色需要 DSH Skydive Mouse 伴生 App 运行。' }
  }
  let companionId
  if (legacyDefaultOwner === null) {
    companionId = 'default'
    try {
      const created = await mouseRequest({ cmd: 'create', mouse: companionId, color }, { timeoutMs: 1800 })
      if (created?.ok !== true) return { error: created?.error || '伴生 App 创建默认鼠标失败。' }
      const shown = await mouseRequest({ cmd: 'show', mouse: companionId }, { timeoutMs: 1500 })
      if (shown?.ok !== true) return { error: shown?.error || '伴生 App 显示默认鼠标失败。' }
      legacyDefaultOwner = owner
    } catch (error) {
      return { error: `伴生 App 创建鼠标失败：${shortError(error)}` }
    }
  } else {
    companionId = `sd:${owner}:${localId}`
    try {
      const created = await mouseRequest({ cmd: 'create', mouse: companionId, color }, { timeoutMs: 1800 })
      if (created?.ok !== true) return { error: created?.error || '伴生 App 创建鼠标失败。' }
      const shown = await mouseRequest({ cmd: 'show', mouse: companionId }, { timeoutMs: 1500 })
      if (shown?.ok !== true) return { error: shown?.error || '伴生 App 显示鼠标失败。' }
    } catch (error) {
      return { error: `伴生 App 创建鼠标失败：${shortError(error)}` }
    }
  }
  const record = { localId, companionId, color }
  state.mice.set(localId, record)
  if (!state.defaultId) state.defaultId = localId
  return { record, state }
}

async function resolveAgentMouse(exec, args) {
  const owner = ownerKeyOf(exec)
  const state = ownerMouseState(owner)
  const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
  if (requested) {
    const record = state.mice.get(requested)
    if (!record) {
      return { error: `本 Agent 没有 mouse_id「${requested}」；先 new_mouse 创建，或 list_mice 查看。` }
    }
    return { owner, state, record }
  }
  if (state.defaultId && state.mice.has(state.defaultId)) {
    return { owner, state, record: state.mice.get(state.defaultId) }
  }
  if (state.mice.size > 0) {
    const [id, record] = state.mice.entries().next().value
    state.defaultId = id
    return { owner, state, record }
  }
  const created = await createAgentMouse(exec, owner, {})
  if (created.error) return { error: created.error }
  return { owner, state: created.state, record: created.record }
}

async function hideOwnerMice(owner) {
  const state = agentMice.get(owner)
  if (state && state.mice.size > 0) {
    for (const record of state.mice.values()) {
      try {
        await mouseRequest({ cmd: 'hide', mouse: record.companionId }, { timeoutMs: 800 })
      } catch {
        // A missing companion is not a failure here.
      }
    }
    return
  }
  if (legacyDefaultOwner === null) {
    try {
      await mouseRequest({ cmd: 'hide' }, { timeoutMs: 800 })
    } catch {
      // No companion running.
    }
  }
}

async function cleanupStaleCompanionMice() {
  if (!(await mouseRunning())) return
  try {
    const listing = await mouseRequest({ cmd: 'list' }, { timeoutMs: 1200 })
    try {
      await mouseRequest({ cmd: 'joystick_stop', mouse: 'default' }, { timeoutMs: 800 })
    } catch {
      // Older companion builds do not support joystick.
    }
    const mice = Array.isArray(listing?.mice) ? listing.mice : []
    for (const item of mice) {
      if (typeof item?.id === 'string' && item.id.startsWith('sd:')) {
        try {
          await mouseRequest({ cmd: 'remove', mouse: item.id }, { timeoutMs: 1200 })
        } catch {
          // Ignore a cursor that was already removed.
        }
      }
    }
  } catch {
    // Older companion builds do not support list.
  }
}

// ---------------------------------------------------------------------------
// Phone-control bridge used for the actual tap / long-press / swipe.

class PhoneRpc {
  constructor(socket) {
    this.socket = socket
    this.buffer = ''
    this.pending = new Map()
    this.nextId = 1
    socket.setEncoding('utf8')
    socket.on('data', (chunk) => this.onData(chunk))
    socket.on('error', (error) => this.fail(error))
    socket.on('close', () => this.fail(new Error('手机操控桥已断开')))
  }

  onData(chunk) {
    this.buffer += chunk
    let newline
    while ((newline = this.buffer.indexOf('\n')) >= 0) {
      const line = this.buffer.slice(0, newline).replace(/\r$/, '')
      this.buffer = this.buffer.slice(newline + 1)
      if (!line) continue
      let message
      try {
        message = JSON.parse(line)
      } catch {
        continue
      }
      if (!message || message.id === undefined) continue
      const entry = this.pending.get(message.id)
      if (!entry) continue
      this.pending.delete(message.id)
      if (message.error) {
        entry.reject(new Error(message.error.message ?? '手机操控桥返回错误'))
      } else {
        entry.resolve(message.result ?? {})
      }
    }
  }

  fail(error) {
    for (const entry of this.pending.values()) entry.reject(error)
    this.pending.clear()
  }

  request(method, params, timeoutMs, signal) {
    if (signal?.aborted) return Promise.reject(new Error('已取消'))
    const id = this.nextId++
    return new Promise((resolve, reject) => {
      const entry = {
        resolve,
        reject,
        timer: undefined,
        onAbort: undefined,
      }
      const cleanup = () => {
        clearTimeout(entry.timer)
        if (entry.onAbort) signal?.removeEventListener('abort', entry.onAbort)
      }
      const settleResolve = (value) => {
        cleanup()
        resolve(value)
      }
      const settleReject = (error) => {
        cleanup()
        reject(error)
      }
      entry.resolve = settleResolve
      entry.reject = settleReject
      if (timeoutMs > 0) {
        entry.timer = setTimeout(() => {
          if (!this.pending.delete(id)) return
          settleReject(new Error('手机操控桥请求超时'))
        }, timeoutMs)
        entry.timer.unref?.()
      }
      if (signal) {
        entry.onAbort = () => {
          if (!this.pending.delete(id)) return
          settleReject(new Error('已取消'))
        }
        signal.addEventListener('abort', entry.onAbort, { once: true })
      }
      this.pending.set(id, entry)
      try {
        this.socket.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, ...(params === undefined ? {} : { params }) })}\n`)
      } catch (error) {
        if (this.pending.delete(id)) settleReject(error)
      }
    })
  }

  notify(method, params) {
    try {
      this.socket.write(`${JSON.stringify({ jsonrpc: '2.0', method, ...(params === undefined ? {} : { params }) })}\n`)
    } catch {
      // A closing socket will fail the next request.
    }
  }

  close() {
    this.fail(new Error('手机操控桥连接已关闭'))
    try {
      this.socket.destroy()
    } catch {
      // Already closed.
    }
  }
}

function dial(target, timeoutMs) {
  return new Promise((resolve, reject) => {
    const socket = net.createConnection(target)
    const timer = setTimeout(() => {
      socket.destroy()
      reject(new Error('连接手机操控桥超时'))
    }, timeoutMs)
    timer.unref?.()
    const onError = (error) => {
      clearTimeout(timer)
      reject(error)
    }
    socket.once('error', onError)
    socket.once('connect', () => {
      clearTimeout(timer)
      socket.removeListener('error', onError)
      resolve(socket)
    })
  })
}

async function openPhoneBridge(signal, connectTimeoutMs = 4000, initTimeoutMs = 6000) {
  const config = JSON.parse(await readFile(PHONE_BRIDGE, 'utf8'))
  const targets = []
  if (typeof config.abstract === 'string' && config.abstract) targets.push({ path: `\0${config.abstract}` })
  if (Number.isInteger(config.tcpPort) && config.tcpPort > 0) targets.push({ host: '127.0.0.1', port: config.tcpPort })

  let lastError
  for (const target of targets) {
    let socket
    try {
      socket = await dial(target, connectTimeoutMs)
      const rpc = new PhoneRpc(socket)
      socket.write(`${JSON.stringify({ dshPhone: 1, token: String(config.token ?? '') })}\n`)
      await rpc.request('initialize', {
        protocolVersion: '2025-11-25',
        capabilities: {},
        clientInfo: { name: 'dsh-go-skydive-mouse', version: '1.0.0' },
      }, initTimeoutMs, signal)
      rpc.notify('notifications/initialized')
      return rpc
    } catch (error) {
      lastError = error
      try {
        socket?.destroy()
      } catch {
        // Ignore cleanup failures.
      }
    }
  }
  throw lastError ?? new Error('没有可用的手机操控桥')
}

// Direct phone calls use the same run identity as the Agent turn. The phone app
// only releases the MAIN screen lease on an exact dsh-go/phone-run-end for a
// caller that declared runLifecycle. Remember runs we touched so the turn-end
// hook can release them; without this a direct relay connection can hold the
// screen lease until the engine restarts (DSH Go issue #846).
const activePhoneRuns = new Map()

// One Agent may own up to five coloured companion cursors. The legacy shared
// "default" cursor is claimed by the first Agent that creates a mouse, so a
// fresh install does not leave an extra unowned cursor on the screen.
const agentMice = new Map()
let legacyDefaultOwner = null
const MAX_MICE_PER_AGENT = 5
const MOUSE_COLOR_PALETTE = [
  '#2F8CFF', '#FF9500', '#34C759', '#AF52DE', '#FF3B30',
  '#00C7BE', '#FFCC00', '#FF2D55', '#5856D6', '#A2845E',
]

function rememberPhoneRun(exec) {
  if (!exec?.phoneCaller?.sessionId || !exec?.phoneCaller?.runId) return
  const { sessionId, runId } = exec.phoneCaller
  activePhoneRuns.set(`${sessionId}\u0000${runId}`, { sessionId, runId })
}

async function endPhoneRun(run, completion) {
  const rpc = await openPhoneBridge(undefined, 1000, 1000)
  try {
    await rpc.request('dsh-go/phone-run-end', {
      v: 1,
      sessionId: run.sessionId,
      runId: run.runId,
      completion,
    }, 1000)
  } finally {
    rpc.close()
  }
}

async function releasePhoneRuns(payload) {
  if (activePhoneRuns.size === 0) return
  const sessionId = payload?.scope?.sessionId
  const completion = payload?.reason === 'completed' ? 'completed' : 'other'
  for (const [key, run] of [...activePhoneRuns]) {
    if (sessionId && run.sessionId !== sessionId) continue
    try {
      await endPhoneRun(run, completion)
      activePhoneRuns.delete(key)
    } catch {
      // Keep the entry so a later turn can retry releasing it.
    }
  }
}

async function callPhoneTool(toolName, args, exec) {
  const rpc = await openPhoneBridge(exec.signal)
  try {
    const params = { name: toolName, arguments: args }
    if (exec.phoneCaller) {
      rememberPhoneRun(exec)
      params._meta = {
        'dsh-go/phone-caller': {
          v: 1,
          sessionId: exec.phoneCaller.sessionId,
          runId: exec.phoneCaller.runId,
          callId: exec.callId,
          runLifecycle: 1,
        },
      }
    }
    // PhoneRpc.request already unwraps the JSON-RPC message and resolves to
    // the MCP result itself ({ content, isError }), not the whole message.
    // Using response.result here silently turned every successful phone tool
    // call into an empty result (textLength=0, parts=none).
    const result = await rpc.request('tools/call', params, 300000, exec.signal)
    const text = (Array.isArray(result.content) ? result.content : [])
      .filter((part) => part && part.type === 'text' && typeof part.text === 'string')
      .map((part) => part.text)
      .join('\n')
      .trim()
    return {
      isError: result.isError === true,
      text,
      contentTypes: (Array.isArray(result.content) ? result.content : []).map((part) => part && part.type ? part.type : 'unknown'),
    }
  } finally {
    rpc.close()
  }
}

// ---------------------------------------------------------------------------
// Native UI.

function panelView(zh) {
  return {
    type: 'stack',
    title: zh ? 'Skydive 模式' : 'Skydive mode',
    children: [
      {
        type: 'metric',
        label: zh ? '状态' : 'Status',
        value: { $: 'data.mode' },
        tone: { $: 'data.modeTone' },
        caption: zh ? 'DSH 通过可见光标和手机操控接管本机' : 'DSH controls this phone with a visible cursor and phone control',
      },
      {
        type: 'callout',
        tone: 'info',
        text: zh
          ? '可见光标可由 Android Shell 的 UHID 系统鼠标或 DSH Skydive Mouse 伴生 App 显示；真实点击/拖动/滚动仍走 DSH Go 手机操控和确认。使用步骤见「Skydive 使用说明」。'
          : 'The visible cursor can come from the UHID system mouse (Android Shell) or the DSH Skydive Mouse companion app; real click/drag/scroll still goes through DSH Go phone control and confirmations. See the Skydive guide for steps.',
      },
      {
        type: 'keyValue',
        items: [
          [zh ? '控制通道' : 'Channel', zh ? '手机无障碍 / Shizuku' : 'Accessibility / Shizuku'],
          [zh ? '手机操控桥' : 'Phone bridge', { $: 'data.bridge' }],
          [zh ? '虚拟鼠标' : 'Mouse', { $: 'data.mouse' }],
        ],
      },
      {
        type: 'text',
        tone: 'muted',
        text: zh
          ? '当前已验证可用的路径是 DSH Skydive Mouse 伴生 App + 原生 screen(image:true) 的 observation；有 Android Shell 时也可启动 UHID。详细步骤、坐标规范和 scroll 注意事项见「Skydive 使用说明」。'
          : 'The verified path is the DSH Skydive Mouse companion app plus the observation from native screen(image:true); UHID is also available with Android Shell. See the Skydive guide for steps, coordinate rules, and scroll notes.',
      },
      {
        type: 'actions',
        items: [
          {
            label: zh ? '插入开始指令' : 'Insert start prompt',
            action: 'prompt',
            icon: 'play',
            style: 'primary',
          },
          {
            label: zh ? '显示鼠标' : 'Show cursor',
            action: 'show_mouse',
            icon: 'add',
          },
          {
            label: zh ? '切换模式' : 'Toggle mode',
            action: 'toggle',
            icon: 'power',
          },
        ],
      },
    ],
  }
}

function guideView(zh) {
  return {
    type: 'stack',
    title: zh ? 'Skydive 使用说明' : 'Skydive guide',
    children: [
      {
        type: 'callout',
        tone: 'info',
        text: zh
          ? '顺序：先在桌面或普通 App 上调用 mcp__phone__screen(image:true)，再用 skydive_mouse 的 click/drag/scroll。DSH Go 自己的界面不返回截图。'
          : 'Order: first call mcp__phone__screen(image:true) on the desktop or a normal app, then use skydive_mouse click/drag/scroll. DSH Go\'s own UI does not return a screenshot.',
      },
      {
        type: 'list',
        items: [
          {
            title: zh ? '1. 读屏拿编号和尺寸' : '1. Read screen for id and size',
            subtitle: zh
              ? 'mcp__phone__screen(image:true) 返回 observation、image_width、image_height，常见为 1300×854。'
              : 'mcp__phone__screen(image:true) returns observation, image_width, and image_height, usually 1300×854.',
          },
          {
            title: zh ? '2. 用截图坐标操作' : '2. Use screenshot coordinates',
            subtitle: zh
              ? 'click/drag/scroll 同时传 observation、image_width、image_height 和截图坐标；插件负责换算物理光标位置。'
              : 'Pass observation, image_width, image_height, and screenshot coordinates to click/drag/scroll; the plugin maps them to the physical cursor position.',
          },
          {
            title: zh ? '3. 换屏重新读' : '3. Re-read after a screen change',
            subtitle: zh
              ? '每次屏幕变化都重新调用 screen(image:true)，旧 observation 会失效。'
              : 'Call screen(image:true) again after every screen change; an old observation becomes invalid.',
          },
          {
            title: zh ? '4. 坐标分工' : '4. Coordinate spaces',
            subtitle: zh
              ? 'click/drag/scroll 用截图坐标；move 和画批注用物理屏幕像素（如 2800×1840）。'
              : 'click/drag/scroll use screenshot coordinates; move and annotations use physical screen pixels (e.g. 2800×1840).',
          },
          {
            title: zh ? '5. scroll 的目标' : '5. Scroll target',
            subtitle: zh
              ? 'scroll 要在真正可滚动的列表页（B站主界面、设置列表等）测；桌面壁纸、DSH Go 界面、悬浮小窗可能不接收滚动。'
              : 'Test scroll on a genuinely scrollable list (Bilibili home, Settings); the wallpaper desktop, DSH Go UI, and floating mini windows may ignore it.',
          },
          {
            title: zh ? '6. 伴生 App' : '6. Companion app',
            subtitle: zh
              ? '当前已验证的是 DSH Skydive Mouse 伴生 App 路径。它有前台服务；被系统杀掉时插件会尝试用 dshskydive://start 自动拉起（1.5.0+ 可避免旧主界面跳出）。'
              : 'The verified path uses the DSH Skydive Mouse companion app. It runs a foreground service; if the system kills it, the plugin tries dshskydive://start (1.5.0+ avoids bringing an old task forward).',
          },
          {
            title: zh ? '7. 多鼠标与颜色' : '7. Multiple mice and colours',
            subtitle: zh
              ? '每个 Agent 最多 5 个彩色鼠标：new_mouse 创建（可带 color 如 #000000、自定义 mouse_id），list_mice 查看，remove_mouse 移除；动作里传 mouse_id。不同子 Agent 可各用不同颜色；move/click/drag/scroll 不传时用本 Agent 默认鼠标，show/hide 不传时作用于本 Agent 全部鼠标。'
              : 'Each Agent can own up to 5 coloured cursors: create with new_mouse (optional color such as #000000 and mouse_id), inspect with list_mice, release with remove_mouse, and pass mouse_id to actions. Subagents can use different colours; omitting mouse_id uses the Agent\'s default mouse for move/click/drag/scroll and all its mice for show/hide.',
          },
          {
            title: zh ? '8. 手柄模式 / 触屏模式' : '8. Gamepad mode / Touch mode',
            subtitle: zh
              ? '鼠标模式：现有 move/click/drag/scroll。手柄模式：joystick 传入半径 100 虚拟圆圈内一点（离中心越远越快，角度定方向），joystick_stop 停止；移动光标不点击。触屏模式：touch_tap / touch_long 直接在截图坐标点按或长按，不移动光标。'
              : 'Mouse mode uses the existing move/click/drag/scroll. Gamepad mode: joystick takes a point inside a virtual circle of radius 100 (distance controls speed, angle controls direction), joystick_stop stops it; it moves the cursor without clicking. Touch mode: touch_tap/touch_long tap or long-press the screenshot coordinate directly without moving the cursor.',
          },
        ],
      },
      {
        type: 'callout',
        tone: 'warn',
        text: zh
          ? 'scroll 在桌面或悬浮小窗上没有画面变化，不代表注入失败；请换到 B站主界面、设置或其他真实列表页再测。DSH Go 自身界面也不给截图。'
          : 'No visible scroll on the desktop or a floating mini window does not prove injection failed; try Bilibili home, Settings, or another real list. DSH Go\'s own UI also returns no screenshot.',
      },
    ],
  }
}

function mouseTool(isEnabled) {
  return {
    name: 'skydive_mouse',
    description: '在 DSH Skydive 模式下操作本机，支持三种模式：鼠标模式用 move/click/drag/scroll；手柄模式用 joystick，输入半径为 100 的圆圈内一点，由距离决定速度、角度决定方向，持续移动光标，joystick_stop 停止；触屏模式用 touch_tap/touch_long，直接在截图坐标点按或长按，不移动光标。每个 Agent 可用 new_mouse 拥有最多 5 个不同颜色的鼠标，用 mouse_id 指定；不同子 Agent 可选择不同 #RRGGBB 颜色。click/drag/scroll 与 touch_tap/touch_long 前必须先调用 mcp__phone__screen(image:true) 取一张模型实际收到的截图，然后把屏幕号、image_width、image_height 和截图坐标一起传入；DSH Go 自身界面不给截图，先在桌面或普通 App 上操作。真实输入仍通过 DSH Go 手机操控执行，会走确认。move 和画批注使用物理屏幕像素。',
    parameters: {
      type: 'object',
      properties: {
        action: {
          type: 'string',
          enum: ['status', 'show', 'hide', 'move', 'click', 'drag', 'scroll', 'joystick', 'joystick_stop', 'touch_tap', 'touch_long', 'new_mouse', 'list_mice', 'remove_mouse', 'draw_line', 'draw_arrow', 'draw_rect', 'draw_circle', 'clear_annotations'],
          description: '动作：status/show/hide 管理可见光标；move 只移动；click 用 button 选左/右键；drag 从 x,y 滑到 x2,y2；scroll 按 direction 滚动；joystick 用手柄圆圈点移动光标；joystick_stop 停止手柄；touch_tap/touch_long 直接点按/长按；new_mouse 为本 Agent 创建彩色鼠标；list_mice 查看；remove_mouse 移除；draw_line/arrow 从 x,y 到 x2,y2；draw_rect 画圆角矩形；draw_circle 以 x,y 为圆心、radius 为半径；clear_annotations 清除批注。',
        },
        joystick_x: { type: 'number', description: 'joystick 用。虚拟圆圈（半径 100）内的 x，-100 到 100；离圆心越远速度越快，0 为停止。' },
        joystick_y: { type: 'number', description: 'joystick 用。虚拟圆圈内的 y，-100 到 100；屏幕坐标中负数向上、正数向下。' },
        x: { type: 'integer', description: 'x 坐标。click/drag/scroll、touch_tap/touch_long 用最新的 mcp__phone__screen(image:true) 截图坐标（如 1300×854）；move 和画批注用物理屏幕像素。' },
        y: { type: 'integer', description: 'y 坐标。click/drag/scroll、touch_tap/touch_long 用截图坐标；move 和画批注用物理屏幕像素。' },
        x2: { type: 'integer', description: 'drag 的终点 x 坐标（截图坐标）。' },
        y2: { type: 'integer', description: 'drag 的终点 y 坐标（截图坐标）。' },
        mouse_id: { type: 'string', description: '可选/新建时可选。已有鼠标的本 Agent 内 id；new_mouse 可自定义 id；不传操作使用本 Agent 默认鼠标。' },
        observation: { type: 'string', description: 'click/drag/scroll、touch_tap/touch_long 必填。最近一次 mcp__phone__screen(image:true) 返回的屏幕号；换屏后要重新读屏拿新的。' },
        image_width: { type: 'integer', description: 'click/drag/scroll、touch_tap/touch_long 必填。手机工具返回的截图宽度（如 1300）。' },
        image_height: { type: 'integer', description: 'click/drag/scroll、touch_tap/touch_long 必填。手机工具返回的截图高度（如 854）。' },
        button: { type: 'string', enum: ['left', 'right'], description: 'click 用，默认 left；right 会发长按。触屏长按请用 touch_long。' },
        direction: { type: 'string', enum: ['up', 'down', 'left', 'right'], description: 'scroll 用，默认 down。' },
        amount: { type: 'integer', description: 'scroll 的幅度，1-3，默认 1。' },
        duration_ms: { type: 'integer', description: 'drag 用时 100-2000 毫秒，默认 400；joystick 可选限时 0-60000 毫秒，省略或 0 表示持续移动直到 joystick_stop/回合结束（最长 30 秒）。' },
        radius: { type: 'integer', description: 'draw_circle 用，圆的半径（屏幕像素）。' },
        color: { type: 'string', description: 'new_mouse 的鼠标颜色或批注颜色，可选 red/green/yellow/orange/blue/white/black 或 #RRGGBB（如 #000000）。' },
        width: { type: 'integer', description: '批注线宽，1-40，默认 6。' },
      },
      required: ['action'],
      additionalProperties: false,
    },
    output: {
      schema: {
        type: 'object',
        properties: {
          ok: { type: 'boolean' },
          message: { type: 'string' },
        },
        required: ['ok', 'message'],
        additionalProperties: false,
      },
      render: (args, value) => [{ type: 'text', text: value.message }],
    },
    host: 'independent',
    timeoutMs: 300000,
    async execute(args, exec) {
      if (!isEnabled()) {
        return fail('Skydive 模式未开启。请先在 设置 › 手机操控 › Skydive 模式 开启。')
      }
      const action = String(args?.action ?? '')
      const intArg = (name, required = false) => {
        const value = args?.[name]
        if (value === undefined || value === null) {
          return required ? { error: `缺少 ${name}` } : { value: undefined }
        }
        const number = Number(value)
        if (!Number.isInteger(number)) return { error: `${name} 必须是整数` }
        return { value: number }
      }
      const signal = exec.signal
      try {
        if (action === 'status') {
          try {
            const status = await mouseRequest({ cmd: 'status' }, { timeoutMs: 1200, signal })
            const state = agentMice.get(ownerKeyOf(exec))
            const mine = state ? `本 Agent 有 ${state.mice.size} 个鼠标（用 list_mice 查看）。` : ''
            return {
              ok: true,
              message: `伴生悬浮鼠标运行中：可见=${status.visible === true}，位置 (${status.x}, ${status.y})，屏幕 ${status.width}×${status.height}。${mine}`.trim(),
            }
          } catch {
            // Fall back to the legacy UHID mouse.
          }
          const uhid = await uhidStatus()
          if (uhid) {
            return {
              ok: true,
              message: `UHID 系统鼠标运行中：可见=${uhid.visible}，位置 (${uhid.x}, ${uhid.y})，屏幕 ${uhid.width}×${uhid.height}。`,
            }
          }
          return fail('没有运行中的虚拟鼠标。请在 设置 › 手机操控 › Android Shell 开启后重试；或启动 DSH Skydive Mouse 伴生 App。')
        }

        if (action === 'new_mouse') {
          const owner = ownerKeyOf(exec)
          const created = await createAgentMouse(exec, owner, args)
          if (created.error) return fail(created.error)
          return {
            ok: true,
            message: `已创建鼠标 mouse_id=${created.record.localId}，颜色 ${created.record.color}（本 Agent ${created.state.mice.size}/${MAX_MICE_PER_AGENT}）。`,
          }
        }

        if (action === 'list_mice') {
          const owner = ownerKeyOf(exec)
          const state = agentMice.get(owner)
          if (!state || state.mice.size === 0) {
            return { ok: true, message: '本 Agent 还没有鼠标；可用 new_mouse 创建，最多 5 个。' }
          }
          let companionMice = []
          try {
            const listing = await mouseRequest({ cmd: 'list' }, { timeoutMs: 1200 })
            companionMice = Array.isArray(listing?.mice) ? listing.mice : []
          } catch {
            // The companion may be stopped; still list the local records.
          }
          const byId = new Map(companionMice.map((item) => [item.id, item]))
          const lines = []
          for (const record of state.mice.values()) {
            const live = byId.get(record.companionId)
            const marker = record.localId === state.defaultId ? ' [默认]' : ''
            const liveText = live
              ? ` ${live.visible ? '可见' : '隐藏'} (${live.x}, ${live.y})`
              : ' 伴生 App 未报告'
            lines.push(`- ${record.localId} ${record.color}${marker}${liveText}`)
          }
          return {
            ok: true,
            message: `本 Agent 的鼠标（${state.mice.size}/${MAX_MICE_PER_AGENT}）：\n${lines.join('\n')}`,
          }
        }

        if (action === 'remove_mouse') {
          const owner = ownerKeyOf(exec)
          const state = agentMice.get(owner)
          if (!state || state.mice.size === 0) {
            return { ok: true, message: '本 Agent 没有鼠标。' }
          }
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          if (!requested) return fail('remove_mouse 需要 mouse_id。')
          const record = state.mice.get(requested)
          if (!record) return fail(`本 Agent 没有 mouse_id「${requested}」。`)
          try {
            await mouseRequest({ cmd: 'remove', mouse: record.companionId }, { timeoutMs: 1200 })
          } catch {
            // Remove the local record even if the companion is already gone.
          }
          state.mice.delete(requested)
          if (legacyDefaultOwner === owner && record.companionId === 'default') {
            legacyDefaultOwner = null
          }
          if (state.defaultId === requested) {
            state.defaultId = state.mice.size > 0 ? state.mice.keys().next().value : null
          }
          return { ok: true, message: `已移除鼠标 mouse_id=${requested}。` }
        }

        if (action === 'show') {
          const owner = ownerKeyOf(exec)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          const mouse = await ensureMouseForOwner(exec, owner, requested)
          if (!mouse.kind) return fail(mouse.message)
          if (mouse.kind === 'uhid') {
            if (requested) return fail('指定 mouse_id 需要 DSH Skydive Mouse 伴生 App 运行。')
            await uhidRequest('SHOW', { timeoutMs: 1200, signal })
            return { ok: true, message: '系统鼠标光标已显示。' }
          }
          const state = ownerMouseState(owner)
          if (requested) {
            const record = state.mice.get(requested)
            if (!record) return fail(`本 Agent 没有 mouse_id「${requested}」。`)
            await mouseRequest({ cmd: 'show', mouse: record.companionId }, { timeoutMs: 1200, signal })
            return { ok: true, message: `已显示鼠标 ${requested}（${record.color}）。` }
          }
          if (state.mice.size === 0) {
            const created = await createAgentMouse(exec, owner, {})
            if (created.error) return fail(created.error)
            return { ok: true, message: `已创建并显示鼠标 ${created.record.localId}（${created.record.color}）。` }
          }
          for (const record of state.mice.values()) {
            await mouseRequest({ cmd: 'show', mouse: record.companionId }, { timeoutMs: 1200, signal })
          }
          return { ok: true, message: `已显示本 Agent 的全部 ${state.mice.size} 个鼠标。` }
        }

        if (action === 'hide') {
          const owner = ownerKeyOf(exec)
          const state = agentMice.get(owner)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          if (requested || (state && state.mice.size > 0)) {
            if (!(await ensureCompanionApp(exec))) {
              return fail('多鼠标需要 DSH Skydive Mouse 伴生 App 运行。')
            }
            if (!requested) {
              for (const record of state.mice.values()) {
                await mouseRequest({ cmd: 'hide', mouse: record.companionId }, { timeoutMs: 1200, signal })
              }
              return { ok: true, message: `已隐藏本 Agent 的 ${state.mice.size} 个鼠标。` }
            }
            const record = state?.mice.get(requested)
            if (!record) return fail(`本 Agent 没有 mouse_id「${requested}」。`)
            await mouseRequest({ cmd: 'hide', mouse: record.companionId }, { timeoutMs: 1200, signal })
            return { ok: true, message: `已隐藏鼠标 ${requested}。` }
          }
          if (await mouseRunning()) {
            if (legacyDefaultOwner === null) {
              try {
                await mouseRequest({ cmd: 'hide' }, { timeoutMs: 1200, signal })
                return { ok: true, message: '悬浮鼠标已隐藏。' }
              } catch {
                // Fall through to the no-mouse message.
              }
            }
            return { ok: true, message: '本 Agent 还没有创建过鼠标。' }
          }
          if (await uhidPing()) {
            await uhidRequest('HIDE', { timeoutMs: 1200, signal })
            return { ok: true, message: '系统鼠标光标已隐藏。' }
          }
          return { ok: true, message: '没有运行中的虚拟鼠标。' }
        }

        if (action === 'touch_tap' || action === 'touch_long') {
          const x = intArg('x', true)
          const y = intArg('y', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          const gesture = gestureInputs(args)
          if (gesture.error) return fail(gesture.error)
          if (!imagePointIn(x.value, y.value, gesture.imageWidth, gesture.imageHeight)) {
            return fail(`截图坐标 (${x.value}, ${y.value}) 不在 ${gesture.imageWidth}×${gesture.imageHeight} 内。`)
          }
          // Switching to direct touch should not leave a held gamepad stick
          // moving a coloured cursor. Stop this Agent's sticks first.
          const owner = ownerKeyOf(exec)
          const state = agentMice.get(owner)
          if (state && state.mice.size > 0 && await mouseRunning()) {
            for (const record of state.mice.values()) {
              try {
                await mouseRequest({ cmd: 'joystick_stop', mouse: record.companionId }, { timeoutMs: 800, signal })
              } catch {
                // The companion cursor may already be gone.
              }
            }
          }
          const phone = await callPhoneTool('tap_xy', {
            observation: gesture.observation,
            x: x.value,
            y: y.value,
            action: action === 'touch_long' ? 'long' : 'tap',
          }, exec)
          if (phone.isError) return fail(phone.text || '手机操控拒绝了这次触屏操作。')
          return {
            ok: true,
            message: `${action === 'touch_long' ? '触屏长按' : '触屏点按'}已执行于截图坐标 (${x.value}, ${y.value})，未移动可见光标。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
          }
        }

        if (action === 'clear_annotations') {
          if (!(await mouseRunning())) {
            return fail('批注需要 DSH Skydive Mouse 伴生 App 运行。')
          }
          await mouseRequest({ cmd: 'clear_annotations' }, { timeoutMs: 1500, signal })
          return { ok: true, message: '屏幕批注已清除。' }
        }

        if (action === 'draw_line' || action === 'draw_arrow' || action === 'draw_rect' || action === 'draw_circle') {
          if (!(await mouseRunning())) {
            return fail('批注需要 DSH Skydive Mouse 伴生 App 运行。')
          }
          const x = intArg('x', true)
          const y = intArg('y', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          const command = {
            cmd: action,
            x: x.value,
            y: y.value,
            color: typeof args?.color === 'string' ? args.color.trim() : '',
            width: Math.max(1, Math.min(40, Number(args?.width) || 6)),
          }
          if (action === 'draw_circle') {
            const radius = intArg('radius', true)
            if (radius.error) return fail(radius.error)
            if (radius.value <= 0) return fail('radius 必须大于 0。')
            command.radius = radius.value
          } else {
            const x2 = intArg('x2', true)
            const y2 = intArg('y2', true)
            if (x2.error) return fail(x2.error)
            if (y2.error) return fail(y2.error)
            command.x2 = x2.value
            command.y2 = y2.value
          }
          const reply = await mouseRequest(command, { timeoutMs: 1500, signal })
          if (reply?.ok !== true) return fail(reply?.error || '批注绘制失败。')
          return {
            ok: true,
            message: `已绘制${action === 'draw_line' ? '线段' : action === 'draw_arrow' ? '箭头' : action === 'draw_rect' ? '矩形' : '圆圈'}。`,
          }
        }

        if (action === 'move') {
          const x = intArg('x', true)
          const y = intArg('y', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          const owner = ownerKeyOf(exec)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          const mouse = await ensureMouseForOwner(exec, owner, requested)
          if (!mouse.kind) return fail(mouse.message)
          if (mouse.kind === 'uhid') {
            if (requested) return fail('指定 mouse_id 需要 DSH Skydive Mouse 伴生 App 运行。')
            const screen = await captureScreen(exec, false)
            await prepareUhid(exec, screen.landscape)
            const reply = await uhidRequest(`MOVE ${x.value} ${y.value}`, { timeoutMs: 1500, signal })
            if (!reply.startsWith('OK')) return fail(reply)
            return { ok: true, message: `系统鼠标已移动到 (${x.value}, ${y.value})。` }
          }
          const resolved = await resolveAgentMouse(exec, args)
          if (resolved.error) return fail(resolved.error)
          const record = resolved.record
          await mouseRequest({ cmd: 'move', mouse: record.companionId, x: x.value, y: y.value, duration_ms: 120 }, { timeoutMs: 1500, signal })
          return { ok: true, message: `鼠标 ${record.localId}（${record.color}）已移动到 (${x.value}, ${y.value})。` }
        }

        if (action === 'joystick') {
          if (!(await ensureCompanionApp(exec))) {
            return fail('手柄模式需要 DSH Skydive Mouse 伴生 App 运行。')
          }
          const resolved = await resolveAgentMouse(exec, args)
          if (resolved.error) return fail(resolved.error)
          const record = resolved.record
          const jx = Number(args?.joystick_x ?? 0)
          const jy = Number(args?.joystick_y ?? 0)
          if (!Number.isFinite(jx) || !Number.isFinite(jy)) {
            return fail('joystick_x 和 joystick_y 必须是数字。')
          }
          const distance = Math.hypot(jx, jy)
          const scale = distance > 100 ? 100 / distance : 1
          const pointX = jx * scale
          const pointY = jy * scale
          const speed = Math.min(100, Math.hypot(pointX, pointY))
          let duration = 0
          if (args?.duration_ms !== undefined && args?.duration_ms !== null) {
            const parsed = Number(args.duration_ms)
            if (!Number.isFinite(parsed) || parsed < 0) {
              return fail('duration_ms 必须是非负数字。')
            }
            duration = Math.min(60000, Math.round(parsed))
          }
          const reply = await mouseRequest({
            cmd: 'joystick',
            mouse: record.companionId,
            joystick_x: pointX,
            joystick_y: pointY,
            duration_ms: duration,
          }, { timeoutMs: 1500, signal })
          if (reply?.ok !== true) return fail(reply?.error || '手柄移动命令失败。')
          if (speed < 1) {
            return { ok: true, message: `鼠标 ${record.localId} 的手柄已回到圆心，停止移动。` }
          }
          const direction = (Math.atan2(pointY, pointX) * 180 / Math.PI + 360) % 360
          const timing = duration > 0
            ? `限时 ${duration}ms`
            : '持续移动（最多 30 秒；用 joystick_stop 停止）'
          return {
            ok: true,
            message: `鼠标 ${record.localId}（${record.color}）手柄：方向 ${Math.round(direction)}°（0°向右，90°向下），速度 ${Math.round(speed)}%，${timing}。`,
          }
        }

        if (action === 'joystick_stop') {
          const owner = ownerKeyOf(exec)
          const state = agentMice.get(owner)
          if (!state || state.mice.size === 0) {
            return { ok: true, message: '本 Agent 没有可停止的手柄鼠标。' }
          }
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          let record
          if (requested) {
            record = state.mice.get(requested)
            if (!record) return fail(`本 Agent 没有 mouse_id「${requested}」。`)
          } else {
            record = state.defaultId ? state.mice.get(state.defaultId) : null
            if (!record) record = state.mice.values().next().value
          }
          try {
            await ensureCompanionApp(exec)
            await mouseRequest({ cmd: 'joystick_stop', mouse: record.companionId }, { timeoutMs: 1200, signal })
          } catch {
            // The cursor is already gone; there is nothing left to stop.
          }
          return { ok: true, message: `已停止手柄移动：鼠标 ${record.localId}。` }
        }

        if (action === 'click') {
          const x = intArg('x', true)
          const y = intArg('y', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          const gesture = gestureInputs(args)
          if (gesture.error) return fail(gesture.error)
          if (!imagePointIn(x.value, y.value, gesture.imageWidth, gesture.imageHeight)) {
            return fail(`坐标 (${x.value}, ${y.value}) 不在截图 ${gesture.imageWidth}×${gesture.imageHeight} 内。`)
          }
          const button = args?.button === 'right' ? 'right' : 'left'
          const owner = ownerKeyOf(exec)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          const mouse = await ensureMouseForOwner(exec, owner, requested)
          if (!mouse.kind) return fail(mouse.message)
          let physical = null
          if (mouse.kind === 'uhid') {
            if (requested) return fail('指定 mouse_id 需要 DSH Skydive Mouse 伴生 App 运行。')
            await prepareUhid(exec, gesture.imageWidth > gesture.imageHeight)
            physical = await physicalSizeForMouse(mouse, signal)
            const point = scaleImagePoint({ x: x.value, y: y.value }, gesture.imageWidth, gesture.imageHeight, physical)
            const moved = await uhidRequest(`MOVE ${point.x} ${point.y}`, { timeoutMs: 1500, signal })
            if (!moved.startsWith('OK')) return fail(moved)
            let phone
            try {
              phone = await callPhoneTool('tap_xy', {
                observation: gesture.observation,
                x: x.value,
                y: y.value,
                action: button === 'right' ? 'long' : 'tap',
              }, exec)
            } finally {
              try {
                await uhidRequest('SHOW', { timeoutMs: 1200, signal })
              } catch {
                // The phone action already happened; a missing cursor refresh is not fatal.
              }
            }
            if (phone.isError) return fail(phone.text || '手机操控拒绝了这次点击。')
            return {
              ok: true,
              message: `${button === 'right' ? '右键（长按）' : '左键'}已执行于截图坐标 (${x.value}, ${y.value})（物理 ${point.x}, ${point.y}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
            }
          }
          const resolved = await resolveAgentMouse(exec, args)
          if (resolved.error) return fail(resolved.error)
          const record = resolved.record
          physical = await physicalSizeForMouse(mouse, signal)
          const point = scaleImagePoint({ x: x.value, y: y.value }, gesture.imageWidth, gesture.imageHeight, physical)
          await mouseRequest({ cmd: 'move', mouse: record.companionId, x: point.x, y: point.y, duration_ms: 100 }, { timeoutMs: 1500, signal })
          const phone = await callPhoneTool('tap_xy', {
            observation: gesture.observation,
            x: x.value,
            y: y.value,
            action: button === 'right' ? 'long' : 'tap',
          }, exec)
          if (phone.isError) return fail(phone.text || '手机操控拒绝了这次点击。')
          try {
            await mouseRequest({ cmd: 'pulse', mouse: record.companionId, button }, { timeoutMs: 1200, signal })
          } catch {
            // A missing ripple is not a failure.
          }
          return {
            ok: true,
            message: `${button === 'right' ? '右键（长按）' : '左键'}已执行于截图坐标 (${x.value}, ${y.value})（物理 ${point.x}, ${point.y}），鼠标 ${record.localId}（${record.color}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
          }
        }

        if (action === 'drag') {
          const x = intArg('x', true)
          const y = intArg('y', true)
          const x2 = intArg('x2', true)
          const y2 = intArg('y2', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          if (x2.error) return fail(x2.error)
          if (y2.error) return fail(y2.error)
          const gesture = gestureInputs(args)
          if (gesture.error) return fail(gesture.error)
          if (!imagePointIn(x.value, y.value, gesture.imageWidth, gesture.imageHeight)
              || !imagePointIn(x2.value, y2.value, gesture.imageWidth, gesture.imageHeight)) {
            return fail(`截图坐标不在 ${gesture.imageWidth}×${gesture.imageHeight} 内。`)
          }
          const duration = Math.max(100, Math.min(2000, Number(args?.duration_ms) || 400))
          const owner = ownerKeyOf(exec)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          const mouse = await ensureMouseForOwner(exec, owner, requested)
          if (!mouse.kind) return fail(mouse.message)
          let physical = null
          if (mouse.kind === 'uhid') {
            if (requested) return fail('指定 mouse_id 需要 DSH Skydive Mouse 伴生 App 运行。')
            await prepareUhid(exec, gesture.imageWidth > gesture.imageHeight)
            physical = await physicalSizeForMouse(mouse, signal)
            const start = scaleImagePoint({ x: x.value, y: y.value }, gesture.imageWidth, gesture.imageHeight, physical)
            const end = scaleImagePoint({ x: x2.value, y: y2.value }, gesture.imageWidth, gesture.imageHeight, physical)
            const dragged = await uhidRequest(`DRAG ${start.x} ${start.y} ${end.x} ${end.y} ${duration}`, { timeoutMs: 2500, signal })
            if (!dragged.startsWith('OK')) return fail(dragged)
            let phone
            try {
              phone = await callPhoneTool('tap_xy', {
                observation: gesture.observation,
                x: x.value,
                y: y.value,
                x2: x2.value,
                y2: y2.value,
                action: 'swipe',
                duration_ms: duration,
              }, exec)
            } finally {
              try {
                await uhidRequest('SHOW', { timeoutMs: 1200, signal })
              } catch {
                // Ignore cursor refresh failure.
              }
            }
            if (phone.isError) return fail(phone.text || '手机操控拒绝了这次拖动。')
            return {
              ok: true,
              message: `拖动截图坐标 (${x.value}, ${y.value}) → (${x2.value}, ${y2.value}) 已执行（物理 ${start.x}, ${start.y} → ${end.x}, ${end.y}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
            }
          }
          const resolved = await resolveAgentMouse(exec, args)
          if (resolved.error) return fail(resolved.error)
          const record = resolved.record
          physical = await physicalSizeForMouse(mouse, signal)
          const start = scaleImagePoint({ x: x.value, y: y.value }, gesture.imageWidth, gesture.imageHeight, physical)
          const end = scaleImagePoint({ x: x2.value, y: y2.value }, gesture.imageWidth, gesture.imageHeight, physical)
          await mouseRequest({ cmd: 'drag', mouse: record.companionId, x: start.x, y: start.y, x2: end.x, y2: end.y, duration_ms: duration }, { timeoutMs: 2500, signal })
          const phone = await callPhoneTool('tap_xy', {
            observation: gesture.observation,
            x: x.value,
            y: y.value,
            x2: x2.value,
            y2: y2.value,
            action: 'swipe',
            duration_ms: duration,
          }, exec)
          if (phone.isError) return fail(phone.text || '手机操控拒绝了这次拖动。')
          return {
            ok: true,
            message: `拖动截图坐标 (${x.value}, ${y.value}) → (${x2.value}, ${y2.value}) 已执行（物理 ${start.x}, ${start.y} → ${end.x}, ${end.y}），鼠标 ${record.localId}（${record.color}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
          }
        }

        if (action === 'scroll') {
          const x = intArg('x', true)
          const y = intArg('y', true)
          if (x.error) return fail(x.error)
          if (y.error) return fail(y.error)
          const gesture = gestureInputs(args)
          if (gesture.error) return fail(gesture.error)
          if (!imagePointIn(x.value, y.value, gesture.imageWidth, gesture.imageHeight)) {
            return fail(`截图坐标 (${x.value}, ${y.value}) 不在 ${gesture.imageWidth}×${gesture.imageHeight} 内。`)
          }
          const direction = ['up', 'down', 'left', 'right'].includes(args?.direction) ? args.direction : 'down'
          const amount = Math.max(1, Math.min(3, Number(args?.amount) || 1))
          const owner = ownerKeyOf(exec)
          const requested = typeof args?.mouse_id === 'string' ? args.mouse_id.trim() : ''
          const mouse = await ensureMouseForOwner(exec, owner, requested)
          if (!mouse.kind) return fail(mouse.message)
          if (mouse.kind === 'uhid') {
            if (requested) return fail('指定 mouse_id 需要 DSH Skydive Mouse 伴生 App 运行。')
            await prepareUhid(exec, gesture.imageWidth > gesture.imageHeight)
          }
          const resolved = mouse.kind === 'companion' ? await resolveAgentMouse(exec, args) : { record: null }
          if (resolved.error) return fail(resolved.error)
          const record = resolved.record
          const physical = await physicalSizeForMouse(mouse, signal)
          const width = gesture.imageWidth
          const height = gesture.imageHeight
          const base = Math.max(40, Math.round(Math.min(width, height) * 0.28))
          const distance = Math.max(40, Math.round(base * (1 + 0.35 * (amount - 1))))
          const clamp = (value, min, max) => Math.max(min, Math.min(max, value))
          let sx = clamp(x.value, 0, width - 1)
          let sy = clamp(y.value, 0, height - 1)
          let ex = sx
          let ey = sy
          if (direction === 'down') {
            sy = clamp(sy + distance / 2, 0, height - 1)
            ey = clamp(sy - distance, 0, height - 1)
          } else if (direction === 'up') {
            sy = clamp(sy - distance / 2, 0, height - 1)
            ey = clamp(sy + distance, 0, height - 1)
          } else if (direction === 'right') {
            sx = clamp(sx - distance / 2, 0, width - 1)
            ex = clamp(sx + distance, 0, width - 1)
          } else {
            sx = clamp(sx + distance / 2, 0, width - 1)
            ex = clamp(sx - distance, 0, width - 1)
          }
          // tap_xy requires integer screen pixels; distance/2 can produce a
          // fractional coordinate and make every scroll fail validation.
          sx = Math.round(sx)
          sy = Math.round(sy)
          ex = Math.round(ex)
          ey = Math.round(ey)
          const start = scaleImagePoint({ x: sx, y: sy }, width, height, physical)
          const end = scaleImagePoint({ x: ex, y: ey }, width, height, physical)
          if (mouse.kind === 'uhid') {
            const dragged = await uhidRequest(`DRAG ${start.x} ${start.y} ${end.x} ${end.y} 320`, { timeoutMs: 2500, signal })
            if (!dragged.startsWith('OK')) return fail(dragged)
            let phone
            try {
              phone = await callPhoneTool('tap_xy', {
                observation: gesture.observation,
                x: sx,
                y: sy,
                x2: ex,
                y2: ey,
                action: 'swipe',
                duration_ms: 320,
              }, exec)
            } finally {
              try {
                await uhidRequest('SHOW', { timeoutMs: 1200, signal })
              } catch {
                // Ignore cursor refresh failure.
              }
            }
            if (phone.isError) return fail(phone.text || '手机操控拒绝了这次滚动。')
            return {
              ok: true,
              message: `滚动（${direction}）已执行于截图坐标 (${sx}, ${sy}) → (${ex}, ${ey})（物理 ${start.x}, ${start.y} → ${end.x}, ${end.y}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
            }
          }
          await mouseRequest({ cmd: 'drag', mouse: record.companionId, x: start.x, y: start.y, x2: end.x, y2: end.y, duration_ms: 320 }, { timeoutMs: 2500, signal })
          const phone = await callPhoneTool('tap_xy', {
            observation: gesture.observation,
            x: sx,
            y: sy,
            x2: ex,
            y2: ey,
            action: 'swipe',
            duration_ms: 320,
          }, exec)
          if (phone.isError) return fail(phone.text || '手机操控拒绝了这次滚动。')
          return {
            ok: true,
            message: `滚动（${direction}）已执行于截图坐标 (${sx}, ${sy}) → (${ex}, ${ey})（物理 ${start.x}, ${start.y} → ${end.x}, ${end.y}），鼠标 ${record.localId}（${record.color}）。${phone.text ? ` ${phone.text.slice(0, 240)}` : ''}`.trim(),
          }
        }

        return fail(`未知动作：${action}`)
      } catch (error) {
        if (exec.signal?.aborted) return fail('已取消。')
        return fail(`动作失败：${shortError(error)}`)
      }
    },
  }
}

export function apply(ctx) {
  let enabled = false
  let ready = Promise.resolve()
  let store = null
  const settingsEmitters = new Set()

  uhidJarReady = (async () => {
    try {
      await mkdir('/sdcard/Download/DSH-Go', { recursive: true })
      await copyFile(UHID_JAR_SOURCE, UHID_JAR_PUBLIC)
    } catch {
      // The Android Shell startup path will report a missing jar later.
    }
  })()

  ctx.inject(['dshGo'], (dsh) => {
    const go = dsh.dshGo
    try {
      store = go.storage
    } catch {
      store = null
    }

    ready = (async () => {
      if (!store) return
      try {
        const value = await store.get('enabled')
        if (typeof value === 'boolean') enabled = value
      } catch {
        // Storage is optional; keep the in-memory default when unavailable.
      }
    })()
    ready.then(() => cleanupStaleCompanionMice()).catch(() => {})

    dsh.inject(['systemPrompt'], (sp) => {
      sp.systemPrompt.section({
        name: 'app:dsh-skydive',
        order: 3000,
        interpolate: false,
        text: () => (enabled ? RULES : ''),
      })
    })

    dsh.inject(['tools'], (toolsCtx) => {
      toolsCtx.tools.register(mouseTool(() => enabled))
    })

    if (typeof go.settings === 'function') {
      go.settings(async (scope, emit, caps) => {
        await ready
        const zh = isZh(caps.locale)
        const push = () => emit({
          'skydive-enabled': {
            checked: enabled,
            subtitle: zh
              ? (enabled ? '已开启 · 用鼠标操控本机' : '未开启 · 让 DSH 用鼠标操控本机')
              : (enabled ? 'On · DSH controls this phone' : 'Off · let DSH control this phone'),
          },
        })
        settingsEmitters.add(push)
        push()
        return () => settingsEmitters.delete(push)
      })
    }

    async function setEnabled(next) {
      enabled = next
      try {
        if (store) await store.set('enabled', enabled)
      } catch {
        // Keep the mode usable in this engine session even if persistence fails.
      }
      for (const push of [...settingsEmitters]) {
        try {
          push()
        } catch {
          // A closed settings feed must not break the toggle.
        }
      }
      try {
        await uhidRequest(enabled ? 'SHOW' : 'HIDE', { timeoutMs: 700 })
      } catch {
        // The UHID daemon may not be running yet; it still has the setting.
      }
      try {
        // Turning the mode off hides every coloured Agent cursor, not only the
        // legacy default one. Turning it on leaves showing to the next tool call.
        await mouseRequest({ cmd: enabled ? 'show' : 'hide_all' }, { timeoutMs: 700 })
      } catch {
        // The companion app may not be running yet.
      }
    }

    const panelPatch = () => ({
      enabled,
      mode: enabled ? 'ON' : 'OFF',
      modeTone: enabled ? 'good' : 'warn',
    })

    go.panel('skydive', {
      view: (scope, caps) => panelView(isZh(caps.locale)),
      data: async (scope, emit, caps) => {
        await ready
        const zh = isZh(caps.locale)
        const [bridge, uhid, companion] = await Promise.all([phoneBridgeStatus(), uhidStatus(), mouseRunning()])
        const mouse = uhid
          ? (zh ? 'UHID 系统鼠标' : 'UHID system mouse')
          : companion
            ? (zh ? '伴生 App' : 'Companion app')
            : (zh ? '未启动' : 'Not running')
        emit({
          ...panelPatch(),
          bridge: zh ? bridge.zh : bridge.en,
          bridgeTone: bridge.available ? 'good' : 'warn',
          mouse,
          mouseTone: uhid || companion ? 'good' : 'warn',
        })
        return () => {}
      },
      actions: {
        prompt: async (scope, event) => {
          await ready
          const zh = isZh(event.locale)
          if (!enabled) {
            return {
              toast: zh
                ? '请先在 设置 › 手机操控 › Skydive 模式 开启'
                : 'Turn on Settings › Phone control › Skydive mode first',
            }
          }
          return { insert: zh ? START_ZH : START_EN }
        },
        show_mouse: async (scope, event) => {
          const zh = isZh(event.locale)
          if (await uhidPing()) {
            try {
              await uhidRequest('SHOW', { timeoutMs: 1200 })
              return { toast: zh ? '系统鼠标光标已显示' : 'System cursor shown' }
            } catch {
              // Fall through to the companion.
            }
          }
          try {
            const response = await mouseRequest({ cmd: 'show' }, { timeoutMs: 1200 })
            if (response?.ok !== true) throw new Error('show failed')
            return { toast: zh ? '悬浮鼠标已显示' : 'Floating cursor shown' }
          } catch {
            return {
              toast: zh
                ? '鼠标未启动。先让 Agent 调用一次 skydive_mouse，或打开 DSH Skydive Mouse'
                : 'Mouse is not running. Call skydive_mouse once or open DSH Skydive Mouse',
            }
          }
        },
        toggle: async (scope, event) => {
          await ready
          await setEnabled(!enabled)
          const zh = isZh(event.locale)
          return {
            type: 'patch',
            id: 'skydive',
            data: panelPatch(),
            toast: zh ? (enabled ? 'Skydive 已开启' : 'Skydive 已关闭') : (enabled ? 'Skydive on' : 'Skydive off'),
          }
        },
      },
    })

    go.panel('skydive-guide', {
      view: (scope, caps) => guideView(isZh(caps.locale)),
    })

    go.on('skydive-enabled', async (scope, event) => {
      await ready
      const next = boolOf(event.value)
      await setEnabled(next === undefined ? !enabled : next)
      const zh = isZh(event.locale)
      return {
        type: 'patch',
        id: 'skydive',
        data: panelPatch(),
        toast: zh ? (enabled ? 'Skydive 已开启' : 'Skydive 已关闭') : (enabled ? 'Skydive on' : 'Skydive off'),
      }
    })

    go.on('skydive-start', async (scope, event) => {
      await ready
      const zh = isZh(event.locale)
      if (!enabled) {
        return {
          toast: zh
            ? '请先在 设置 › 手机操控 › Skydive 模式 开启'
            : 'Turn on Settings › Phone control › Skydive mode first',
        }
      }
      return { insert: zh ? START_ZH : START_EN }
    })

    if (typeof go.onEvent === 'function') {
      go.onEvent('turn.completed', async (payload) => {
        // Release the phone screen lease even if Skydive mode was turned off
        // during the turn. Sequential calls to the direct relay would otherwise
        // leave the MAIN lease held after the turn ends.
        const release = releasePhoneRuns(payload).catch(() => {})
        if (!enabled) {
          await release
          return
        }
        const owner = payload?.scope?.sessionId
        if (owner) {
          try {
            await hideOwnerMice(owner)
          } catch {
            // The companion app is not running.
          }
        } else {
          try {
            await mouseRequest({ cmd: 'hide' }, { timeoutMs: 800 })
          } catch {
            // The companion app is not running.
          }
        }
        try {
          await mouseRequest({ cmd: 'clear_annotations' }, { timeoutMs: 800 })
        } catch {
          // The companion app is not running or an older APK lacks annotations.
        }
        try {
          await uhidRequest('HIDE', { timeoutMs: 800 })
        } catch {
          // The UHID daemon is not running.
        }
        await release
      })
    }
  })
}
