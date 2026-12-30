# 构建说明

仓库只包含源码、插件内置的 `assets/dsh-uhid-mouse.jar`，以及 `release/` 中当前版本的两个发布文件（插件 tgz 和伴生 APK）。其他 APK、dex、keystore 和构建目录都不入库。以下步骤不依赖 Gradle，按现有源码的手动构建方式整理。

## 前置工具

- JDK 17 或更新版本（`javac`、`java`）
- Android SDK：`platforms/android-34/android.jar`、`build-tools` 里的 `aapt2`、`zipalign`、`apksigner`
- `d8`（Android build-tools 自带的 `d8`，或 Android R8 的 `r8.jar`）
- Node.js + npm（仅打包插件时需要）
- 自己的 APK 签名密钥（keystore）；**不要把密钥或口令提交到仓库**

下面的命令用变量表示 SDK 路径，按自己的安装位置调整：

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
export BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"

# 如果 build-tools 没有 d8，可用 r8.jar 里的 D8 入口：
export R8_JAR="/path/to/r8.jar"
```

## 插件打包

发布到 GitHub Release 的插件文件是 `npm pack` 打出的 tgz，不是 ZIP。仓库的 `plugin/package.json` 已用 `files` 声明需要打包的文件，否则 npm 会漏掉 `lib/index.js` 和 `assets/dsh-uhid-mouse.jar`。

```sh
cd plugin
npm pack --pack-destination ../dist
```

`npm pack` 不执行发布，也不需要 npm 登录；本插件包的 `"private": true`，不发布到 npm registry。

产物：

```text
dist/local-dsh-go-android-skydive-0.9.0.tgz
```

检查包内容：

```sh
tar -tzf dist/local-dsh-go-android-skydive-0.9.0.tgz
```

应只包含：

```text
package/package.json
package/README.md
package/cordis.patch.yml
package/lib/index.js
package/assets/dsh-uhid-mouse.jar
```

> GitHub Release 的 `DSH-go-Android-Skydive-0.9.0.tgz` 使用本次提供的 0.9.0 包。仓库中的 `package.json` 补上了 `files` 清单，便于以后从源码重新打包；没有修改插件代码。

安装验证（DSH 主机上）：

```sh
dsh plugin --profile web add /绝对路径/plugin
```

然后在 DSH Go 里启用插件；改过 `plugin/lib/index.js` 后要重启本机引擎。Android 手机上也可以直接把上述 tgz 通过 **设置 › 插件 › 已安装 › 从本地导入** 安装。

## 伴生 App：DSH Skydive Mouse 1.7.0

> `companion/AndroidManifest.xml` 目前用 `package="dev.dshgo.skydive"`、`versionName="1.7.0"`、`versionCode="8"`。发布新版本时先改这里，确保与 Release 标题一致。

该 App 没有资源文件，使用 Android 平台自带的主题和图标（`android.R`），所以不需要额外的 `res/` 目录。

```sh
cd companion
mkdir -p build/classes build/dex

# 1. 生成包含二进制 AndroidManifest.xml 的未签名 APK
"$BUILD_TOOLS/aapt2" link \
  -o build/companion-unsigned.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml

# 2. 编译 Java，生成 class 文件
javac --release 8 \
  -cp "$ANDROID_JAR" \
  -d build/classes \
  $(find src -name '*.java')

# 3. 转成 dex
if [ -x "$BUILD_TOOLS/d8" ]; then
  "$BUILD_TOOLS/d8" --min-api 26 --lib "$ANDROID_JAR" \
    --output build/dex $(find build/classes -name '*.class')
else
  java -cp "$R8_JAR" com.android.tools.r8.D8 \
    --min-api 26 --lib "$ANDROID_JAR" \
    --output build/dex $(find build/classes -name '*.class')
fi

# 4. 把 classes.dex 放进 APK（不要在这里再用 aapt2 add，zip 即可）
( cd build && zip -j companion-unsigned.apk dex/classes.dex )

# 5. 对齐并签名；keystore 放在仓库外
"$BUILD_TOOLS/zipalign" -f 4 \
  build/companion-unsigned.apk \
  build/companion-aligned.apk

"$BUILD_TOOLS/apksigner" sign \
  --ks /path/to/your-release.keystore \
  --ks-key-alias your-key-alias \
  --out build/DSH-Skydive-Mouse-1.7.0.apk \
  build/companion-aligned.apk

# 6. 验证签名
"$BUILD_TOOLS/apksigner" verify --verbose build/DSH-Skydive-Mouse-1.7.0.apk
```

签名口令用你自己的密钥库管理，不要写进命令历史、脚本或仓库。没有 keystore 时可以先做到第 5 步校验编译结果；Release 的 APK 使用发布者自己的签名。

## UHID 守护进程（可选）

`uhid/` 编译成插件包里的 `plugin/assets/dsh-uhid-mouse.jar`。它只需要一个 `classes.dex`，不依赖 Android APK 或外部库。

```sh
cd uhid
mkdir -p build/classes build/dex

javac --release 8 \
  -cp "$ANDROID_JAR" \
  -d build/classes \
  src/com/dshgo/uhid/UhidMouseDaemon.java

if [ -x "$BUILD_TOOLS/d8" ]; then
  "$BUILD_TOOLS/d8" --min-api 26 --lib "$ANDROID_JAR" \
    --output build/dex $(find build/classes -name '*.class')
else
  java -cp "$R8_JAR" com.android.tools.r8.D8 \
    --min-api 26 --lib "$ANDROID_JAR" \
    --output build/dex $(find build/classes -name '*.class')
fi

# 仓库里的 jar 只含 classes.dex；在 dex 目录里执行，避免带 META-INF
( cd build/dex && zip -q ../../../plugin/assets/dsh-uhid-mouse.jar classes.dex )
```

检查：

```sh
unzip -l plugin/assets/dsh-uhid-mouse.jar
```

应只有 `classes.dex`（目录项可忽略）。

插件启动 UHID 时会把它复制到 `/sdcard/Download/DSH-Go/dsh-uhid-mouse.jar`，再通过 DSH Go 的 Android Shell 用 `app_process` 启动。运行需要 shell 对 `/dev/uhid` 有读写权限；这部分不需要额外 APK。

## 发布前检查

- 不要提交 `skydive.keystore`、`*.jks`、`*.keystore`、签名口令、token、API key；
- 不要提交 `build/`、`classes/`、`*.dex`、`*.idsig`、`.dsh/` 临时文件或 `/var/lib/dsh-app/phone/bridge.json`；
- 不要提交 DSH Go 自身的 APK 或源码；
- 不要提交未经脱敏的个人截图、设备标识或日志；
- 检查 `git status` 和 `git ls-files`，确认只有本仓库的源码和文档；
- Release 只放当前版本的插件 tgz 和伴生 APK，不放 keystore、构建目录或旧版本。
- 仓库的 `release/` 只保留当前版本的这两个发布文件；它们与 GitHub Release 的附件一致。

## 本环境的验证记录

本仓库的构建步骤在 Android 平台 API 34（`/opt/android-tools/android.jar`）、aapt2 2.19、D8 8.2.47、Node.js 24 环境中验证过：伴生 App 可以生成未签名 APK，UHID 守护进程可以生成只含 `classes.dex` 的 jar，插件 `npm pack` 包包含 `lib/index.js` 和 `assets/dsh-uhid-mouse.jar`。不同 SDK 版本的路径/版本号按自己的环境替换即可。
