# Tools for Android — 动态插件宿主

把桌面版 Tools（`app.py`）搬到安卓上，代码在 `tools-android/`。宿主 App 负责导入、管理、按需加载插件；**插件是签名过的插件包（`.tplug`），只保存在宿主内部，不安装到系统**。

优先级（发生冲突时按这个顺序取舍）：

1. **性能**：宿主和共享库经过系统 AOT 编译；插件代码先由 JIT 编译、之后由系统在后台优化；重计算用 C++/Rust（NDK）。
2. **功耗**：除了用户自己启动的前台任务，没有任何后台服务；插件不用时，它的代码不加载、进程不存在。
3. **能力**：插件可以使用宿主声明的全部安卓能力，并带自己的资源和原生库。

---

## 1. 架构总览

```
┌──────────────── Host（唯一安装的 APK）─────────────────┐
│ MainActivity：插件列表 · 导入 / 删除 · 签名校验          │
│ files/plugins/<id>/plugin.apk（只读）+ lib/*.so + 元数据 │
└───────┬───────────────────────────────────────────────┘
        │ 打开插件时才启动
        ▼
┌─ :plugin 进程 ─────────────────────────────────────────┐
│ PluginActivity → DexClassLoader(插件代码, 父 = 宿主)     │
│ Compose / 协程 / plugin-sdk 由宿主提供，内存里只有一份    │
└────────────────────────────────────────────────────────┘
```

- **插件包** = 用 APK 格式打包的插件代码和资源（复用安卓的签名和资源工具链），但从不交给系统安装。
- **导入**：校验签名和 API 版本 → 复制到宿主私有目录并设为只读 → 写下元数据和图标。列表只读元数据，不碰插件代码。这对应桌面版“不 import 就读元数据”。
- **打开**：在独立的 `:plugin` 进程里加载插件代码并创建入口类。这对应桌面版的懒加载。插件崩溃不影响宿主。
- **插件包里只有插件自己的代码和资源**（sample 约 19 KB）：共享库和 `plugin-sdk` 对插件只是 `compileOnly`，运行时由宿主提供。
- **关闭**：最后一个插件界面关闭、且没有用户启动的前台任务时，`:plugin` 进程退出，内存全部归还。这对应桌面版的卸载。
- **删除**：在宿主里删除，插件文件和它的数据一起清掉，不弹系统卸载框。

### 代价

| 方面 | 说明 |
|---|---|
| 插件代码编译 | 插件代码刚导入时走 JIT，头几秒比 AOT 慢；之后系统会在空闲且充电时按使用情况编译它。界面库在宿主里，仍然是 AOT。重计算放 NDK 则没有差别 |
| 宿主体积 | 宿主要完整保留插件会用到的共享库（不能被 R8 裁掉，Android 9+ DEX 不压缩以支持直接 mmap），宿主 APK 约 19 MB；插件包本身不带共享库，只有几十 KB |
| 权限 | 插件共用宿主声明的权限；插件需要新权限时要更新宿主 |

---

## 2. 工程结构（`tools-android/`，Gradle 多模块）

```
tools-android/
├── settings.gradle.kts
├── gradle/libs.versions.toml     ← 所有依赖版本集中管理（宿主和插件必须一致）
├── gradle/plugin-rules.pro       ← 插件包的 R8 规则
├── build-logic/                  ← 公共构建配置（convention plugins）
├── keystore.properties           ← 签名配置（不提交到 git）
├── host/                         ← 宿主 App
├── plugin-sdk/                   ← 插件契约 + 公共主题（Android library）
└── plugins/
    ├── sample/                   ← 每个插件一个模块；sample 是模板
    ├── compass/                  ← 指南针（第一个正式插件）
    ├── particles/                ← GPU 流体粒子 / 藏在里面的时钟（GLES 3）
    ├── axiom/                    ← 科学计算器：自然显示、精确结果、矩阵/统计/分布/表格等 9 个模式
    ├── fx-991cw/                 ← 考试计算器：按键、布局、菜单和显示都照 fx-991CW 制作
    ├── fx-991cnx/                ← 考试计算器：按键、布局、中文菜单和显示都照 fx-991CN X 制作
    ├── ubuntu/                   ← Ubuntu 26.04 虚拟机：终端、图形桌面、文件互传（Android 虚拟化框架）
    └── knowledge-map/            ← 知识地图：导入 zip，可拖动的图谱 + 离线课程页
```

### 公共构建设置（build-logic 统一应用）

- `minSdk = 37`（只支持 Android 17 及以上，代码里没有任何旧版本兼容分支），`targetSdk = 37`，`compileSdk = 37.1`。
- AGP 9（内置 Kotlin），Jetpack Compose（Material 3），Gradle 9。所有版本固定在 `gradle/libs.versions.toml`，
  没有动态版本；Gradle wrapper 带 `distributionSha256Sum` 校验。
- Release：R8 full mode、资源压缩、`isDebuggable = false`。
- 宿主和所有插件包用**同一个签名密钥**，这是导入校验的基础。

---

## 3. 插件契约（plugin-sdk）

### 3.1 Manifest 声明

插件没有 Activity，元数据写在 `<application>` 下：

```xml
<application android:label="@string/plugin_name" android:icon="@mipmap/ic_launcher">
  <meta-data android:name="com.zpyin.tools.plugin.API"         android:value="1" />
  <meta-data android:name="com.zpyin.tools.plugin.ID"          android:value="${pluginId}" />
  <meta-data android:name="com.zpyin.tools.plugin.ENTRY"       android:value=".SamplePlugin" />
  <meta-data android:name="com.zpyin.tools.plugin.DESCRIPTION" android:resource="@string/plugin_desc" />
  <meta-data android:name="com.zpyin.tools.plugin.VERSION"     android:value="1.0.0" />
</application>
```

- 模块名就是插件 ID：`plugins/rv-reducer` → ID `rv-reducer`，包名 `com.zpyin.tools.plugin.rv_reducer`。
- `ENTRY` 是入口类，以 `.` 开头时相对于包名。

### 3.2 入口接口

```kotlin
class SamplePlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) { /* 插件界面 */ }
}
```

`PluginHost` 提供：

- `context`、`pluginResources`（插件自己的资源）、`storageDir`（插件私有数据，删除插件时一起删除；持久化建议在 `onPause` 原子落盘）。
- `scope`：跟插件界面同生命周期的协程作用域（界面销毁后，等其中的协程真正结束，包括 `NonCancellable` 写盘，最多约 5 秒，再退出 `:plugin` 进程）；计算放 `Dispatchers.Default`。
- `whileResumed {}`：只在前台运行的工作，离开前台自动取消。
- `registerSensor()`：前台注册、后台自动注销的传感器（对同一传感器重复调用会更新采样率）。
- `requestPermissions(...)`（API 2）：申请运行时权限，返回是否全部授予。宿主已声明 `RECORD_AUDIO` 和 `POST_NOTIFICATIONS`。
- `startTask(type, title) { … }` / `runningTask`（API 2）：用户明确启动的长任务，锁屏或关闭插件界面后继续运行，见 3.4。
- `setDarkSystemBars(dark: Boolean?)`：固定深/浅背景插件（如纯黑 OLED 画布）覆盖状态栏/导航栏图标颜色，传 `null` 恢复跟随系统。
- `close()`：关闭插件。

### 3.3 API 版本

- `plugin.API` 是契约版本号。宿主只打开 API 兼容的插件，不兼容的显示为“需要更新”。
- 契约只增不改；破坏性修改必须升级 API 版本号。当前为 3（2 新增了 `requestPermissions` 和 `startTask`；3 新增了 `TaskType.LONG_RUNNING` 和不备份的数据目录），旧 API 的插件照常可用；
  用到新增接口的插件要在 manifest 里声明对应的 API 版本。
- **共享库版本由指纹自动把关**：`build-logic` 把 Compose BOM、AndroidX、协程和 Kotlin 的版本号算成一个短指纹，写进宿主和每个插件包
  （`com.zpyin.tools.plugin.LIBS`，插件不用自己声明）。导入和打开时两边必须相同，否则显示“Needs rebuild”，不会等到运行时才崩溃。
  没有指纹的旧插件包按 `PluginLayout.LEGACY_LIBS`（加入指纹时的那套版本）处理，不升级共享库就不用重编。这个常量不要改。

### 3.4 前台任务（为 M5 预留）

```kotlin
if (host.requestPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)) {
    val dir = host.storageDir                       // 任务里不要再用 host，它属于界面
    host.startTask(TaskType.MICROPHONE, "Transcribing") {
        update("00:12")                             // 更新通知，可带 0..1 的进度
        /* 录音 / 推理，边做边写入 dir */
    }
}
```

- `MICROPHONE` 用于录音，`MEDIA_PROCESSING` 用于处理已有音视频（系统限制每天约 6 小时）。`LONG_RUNNING`（API 3）用于用户启动、由用户停止的长期运行内容（虚拟机、服务器、几百 MB 的下载），没有时间限制，期间 CPU 保持唤醒。所有插件同一时间只能有一个任务。
- 任务在 `:plugin` 进程的前台服务里运行，带通知和 Stop 按钮。任务结束后立刻释放唤醒锁、停止服务；没有插件界面打开时进程也随之退出。
- 停止 = 取消协程，收尾写盘放在 `finally` + `NonCancellable`。重新打开插件后用 `host.runningTask` 找回任务。
- 宿主从 1.3.0 起声明了 `INTERNET`（ubuntu 插件要下载系统并让虚拟机上网）。权限是整个 App 共用的，所以每个插件技术上都能联网；目前只有 ubuntu 使用。
- `storageDir/no-backup/`（`PluginContract.NO_BACKUP_DIR`，API 3）里的文件不进备份，恢复备份时保留本机原有的，适合很大或可以重新下载的文件。

---

## 4. 宿主功能

- **导入**：系统文件选择器选 `.tplug` → 校验包名前缀、签名（必须包含宿主全部证书）、API 版本、插件 ID → 解压当前 ABI 的 `.so` → 暂存目录写好并同步到存储后，一次 rename 替换；中途失败或断电都不会留下半个插件，旧版本在新版本落盘后才删除。带原生库但没有本机 64 位 ABI 的包会被拒绝。
- **损坏的插件**：文件缺失或读不出来的插件仍会列出，显示“Damaged”，不能打开，但可以删除或重新导入。
- **崩溃提示**：插件进程里未捕获的异常会写进 `files/plugin-crash.txt`；回到宿主时弹窗““<插件>” crashed”，点 Details 可查看并复制堆栈。原生库（`.so`）崩溃没有异常可捕获，改从系统的进程退出记录里读取。
- **备份 / 恢复**：右上角菜单把全部插件和数据写成一个 zip，换手机时在新设备上恢复。恢复时每个插件照常校验签名和版本，整个文件先解压检查完才替换，不完整的备份会被拒绝；
  同名插件的数据会被备份覆盖，其他插件不动。损坏的插件不进备份，并在结果里列出名字。有插件在运行时不允许备份或恢复，备份和恢复期间也不能打开插件。系统自带的云备份和设备迁移仍然关闭。
- **开发用 dropins（仅 debuggable 构建生效）**：`adb push` 到 `Android/data/com.zpyin.tools/files/dropins/` 的插件包，回到宿主时自动复制到私有缓存校验后导入；release 版关闭此入口以防外部存储注入。
- **列表刷新**：只在宿主回到前台时读一次几个小文件；不注册广播，没有常驻开销。
- **权限**：导入和普通插件不需要任何授权，也不需要 `REQUEST_INSTALL_PACKAGES`。清单里声明了录音、通知、前台服务、唤醒锁、高频传感器、联网和虚拟机，只有录音和通知会在用到时弹出授权。虚拟机的两个权限系统不提供弹窗，要用 adb 授予一次，见 ubuntu 插件。
- **界面**：英文界面。固定品牌配色：冷灰中性色加一个靛蓝强调色，跟随系统深浅色，不跟随壁纸取色，所以每台设备看起来一样。状态栏和底部导航栏全透明（edge-to-edge，三键导航也没有灰色遮罩），内容滚到导航栏下面。插件用同一个 `ToolsTheme`，透明系统栏由宿主的 `PluginActivity` 统一开启。

---

## 5. 功耗规则（宿主和所有插件都必须遵守）

1. **没有后台 Service**。只有用户明确要求的长任务（例如锁屏后继续转写）才可以用前台服务，并且任务结束立刻停止。
2. **没有常驻广播接收器、没有 `AlarmManager` 轮询、没有 WakeLock**（前台服务里的必要情况除外）。
3. **传感器**：用 `registerSensor()`，尽量设置 `maxReportLatencyUs` 批量上报；采样率选够用的最低档。
4. **界面没变化就不出帧**：不用无限动画、不用轮询刷新；数据变化驱动重组。
5. **网络**：插件默认不联网；需要时只在前台、按需请求。
6. 插件关闭后进程退出，不保留任何运行中的工作；需要延后执行的任务只能用 `WorkManager`，并加上充电、非低电量等约束。

### 刷新率

不锁帧率。系统自适应刷新（如三星“自适应”流畅度）在滚动和动画时跑满 120 Hz，静止时降到最低档。界面没变化就不出帧，是 120 Hz 和低功耗同时成立的前提。

---

## 6. 性能规则

**启动**
- `Application.onCreate` 里不做任何初始化；需要的东西懒加载。
- 首帧之前不做 I/O；数据在首帧之后异步加载。插件代码在后台线程加载。

**界面**
- Compose：参数用稳定类型（不可变数据类），长列表用 `LazyColumn` / `LazyVerticalGrid` 并提供 `key`。
- 复杂实时图形（传感器曲线、机器人姿态）用 `Canvas` 直接绘制，或用 `SurfaceView` + OpenGL ES / Vulkan。
- 主线程不做计算和 I/O；debug 版本自动打开 `StrictMode` 检查。

**计算**
- 一般计算：Kotlin，放 `Dispatchers.Default`，热点循环里不分配对象。
- 重计算：C++（NDK，`-O3`、LTO、`arm64-v8a`，可用 NEON）或 Rust，通过 JNI 调用；一次调用传一大块数据。插件的 `.so` 放在插件包里，导入时自动解压。
- AI 推理（语音转写）：whisper.cpp（NDK 编译），或使用系统语音识别作为备用。

**性能预算（中端设备，release 版本）**

| 指标 | 目标 |
|---|---|
| 宿主冷启动到首帧 | < 300 ms |
| 插件打开到首帧 | < 400 ms |
| 滚动 / 动画掉帧 | 0（按屏幕刷新率计算，60/90/120 Hz） |
| 宿主后台 CPU 占用 | 0 |
| 插件关闭后残留进程 / 工作 | 0 |

以上是目标，不是实测结果。宿主当前版本为 1.3.0，只通过了 JVM 单元测试、lint 和 release 构建，性能、功耗和真机行为还没有测量。

---

## 7. 测量方法

```bash
# 启动时间
adb shell am start -W -n com.zpyin.tools/.host.MainActivity

# 帧时间与掉帧（插件运行在宿主的 :plugin 进程）
adb shell dumpsys gfxinfo com.zpyin.tools framestats

# 内存
adb shell dumpsys meminfo com.zpyin.tools:plugin

# 插件关闭后进程是否退出
adb shell ps -A | grep com.zpyin.tools

# 系统级跟踪：Perfetto（ui.perfetto.dev）或 Android Studio Profiler
# 功耗：Android Studio Power Profiler，或 adb bugreport 后用 Battery Historian 分析
```

---

## 8. 构建与使用

```bash
cd tools-android

# 宿主
./gradlew :host:assembleRelease             # → ../Claude outputs/apk/Tools-host.apk
./gradlew :host:installDebug                # 直接装到连着的设备

# 插件包（统一输出到 ../Claude outputs/apk/）
./gradlew :plugins:sample:exportPlugin      # → ../Claude outputs/apk/sample.tplug
./gradlew :plugins:compass:exportPlugin     # → ../Claude outputs/apk/compass.tplug
./gradlew :plugins:particles:exportPlugin   # → ../Claude outputs/apk/particles.tplug
./gradlew :plugins:axiom:exportPlugin       # → ../Claude outputs/apk/axiom.tplug
./gradlew :plugins:fx-991cw:exportPlugin    # → ../Claude outputs/apk/fx-991cw.tplug
./gradlew :plugins:fx-991cnx:exportPlugin   # → ../Claude outputs/apk/fx-991cnx.tplug
./gradlew :plugins:knowledge-map:exportPlugin # → ../Claude outputs/apk/knowledge-map.tplug
# 单元测试（宿主、SDK、计算器引擎）
./gradlew testDebugUnitTest

# 开发时直接推给宿主（回到 Tools 自动导入）
adb push "../Claude outputs/apk/sample.tplug" /sdcard/Android/data/com.zpyin.tools/files/dropins/
```

也可以把 `.tplug` 拷到设备上，在 Tools 里点“导入插件”。

### 长期维护

- **不要随意升级共享库**（Compose、AndroidX、Kotlin、协程）。插件在运行时用宿主里的这些库；升级后宿主和所有插件必须一起重新编译、重新导入。
  不升级就不需要维护：已经编译好的宿主和插件可以一直用。
- **签名密钥要备份**。密钥丢失后无法再更新宿主，也无法给新插件签名。
- **宿主升级边界**：M5 需要的录音权限和前台服务已经在 1.2.0 预留。联网和虚拟机在 1.3.0 加入。以后只有新的系统权限、共享库升级或 Android 大版本的兼容问题才需要更新宿主。
- 每次导出插件都会自动检查类名（见“插件构建规则”），宿主在导入和打开时核对共享库指纹（见 3.3）。

签名：所有 release 包（宿主和每个插件）都用专用发布密钥 `tools-android/release.jks`（RSA 4096，有效期到 2126 年，别名 `tools`）签名，
密码在 `tools-android/keystore.properties`。证书 SHA-256：`69:6B:4E:F8:7E:89:61:C8:1A:14:A5:66:17:48:69:41:19:F2:77:F8:3E:51:96:0B:06:AF:CA:0A:5E:16:4F:91`。
这两个文件已在 `.gitignore` 里，**不要提交到 git**；备份在 `Claude outputs/keys/`（含说明 `KEYS-README.txt`），请再另存至少一份到别处。
丢失密钥后宿主无法再更新，新编译的插件也无法导入。没有 `keystore.properties` 时导出任务直接报错，不会产出签名不对的包；debug 构建不受影响，始终用 debug 密钥。
源码用本地 git 管理（仓库在 `APP/`），密钥和 `Claude outputs/` 都已排除。

### 新增插件

1. 复制 `plugins/sample` 为 `plugins/<id>`，在 `settings.gradle.kts` 加 `include(":plugins:<id>")`。
2. 改 `strings.xml` 里的名称和描述、`ENTRY` 指向入口类。
3. 实现 `ToolPlugin.Content(host)`。前台才跑的工作用 `host.whileResumed {}`，传感器用 `host.registerSensor()`，
   数据放 `host.storageDir`，插件自己的资源用 `host.pluginResources`。

### 插件构建规则（不要改）

- 插件对共享库和 `plugin-sdk` 只能是 `compileOnly`（`build-logic` 已统一设置）。如果打进包里，R8 会把它们当成封闭世界：
  插件里没有人创建 Compose 的 `Composer` 或 `PluginHost`，R8 就认定这些值只能是 null，把插件界面代码优化成 `throw null`，一打开就崩。
- 插件代码不混淆（`gradle/plugin-rules.pro` 里的 `-dontobfuscate`）。混淆后的类名（`a`、`b`…）会和宿主自己的混淆类重名，
  父加载器优先，于是加载到宿主的类，报 `NoSuchMethodError`。
- `exportPlugin` 会检查包里每个类都在 `com/zpyin/tools/plugin/<id>/` 下面，否则直接构建失败，坏包导不出来。

---

## 9. 桌面版插件的移植计划

| 桌面插件 | 安卓插件 | 实现方式 |
|---|---|---|
| cycloid_reducer | `plugins/cycloid` | Kotlin 计算 + Compose 表单和图表；第一个移植，用来验证整条链路 |
| rv_reducer | `plugins/rv-reducer` | 同上，复用 cycloid 的公共计算代码 |
| humanoid_robot | `plugins/humanoid` | Kotlin 计算；如有 3D 显示用 OpenGL ES |
| word_trainer | `plugins/word-trainer` | 本地数据库存单词和掌握度；导入 / 导出 xlsx（优先用轻量 xlsx 解析或 CSV） |
| sensor_panel | `plugins/sensor-panel` | SensorManager + Canvas 实时曲线 |
| audio_transcriber | `plugins/transcriber` | whisper.cpp（NDK）；长任务用前台服务 |
| upgrader | 宿主内置 | 改为“导入 / 更新插件包” |

桌面版的插件源码和数据（xlsx、页面）已移到废纸篓的 `APP-old-code-2026-12-12`，移植时从那里取；清空废纸篓后就找不回了。

---

## 10. 里程碑

1. **M1 宿主主体**（已完成）：工程骨架、`plugin-sdk`、导入 / 删除、签名校验、按需加载、示例插件。
   **compass**（已完成）：指南针。旋转矢量传感器（含倾斜补偿，缺失时依次退回地磁旋转矢量、加速度计 + 磁力计），
   按屏幕方向换算（手机竖起超过约 60° 时改用视线方向，不会翻转 180°），磁北，校准提示，水平气泡，过 N/E/S/W 轻震。表盘只绘制一次，转动只是图层变换；
   设备静止时动画停下，不出帧。传感器 50 Hz，只在插件界面前台时运行。
   **particles**（已完成，第 3 版，GPU）：流体 + 粒子，始终纯黑背景（OLED），除了关闭按钮只有右上角一个淡色切换 Random / Clock（记在插件数据目录）。
   **需要 OpenGL ES 3.0**（半精度浮点渲染目标、transform feedback；清单里声明了 `glEsVersion 0x00030000`）。`GLSurfaceView` + EGL 3，暂停时保留上下文。
   流体按 Pavel Dobryakov 的 WebGL Fluid Simulation（MIT 许可，版权声明和许可全文在 `Shaders.kt` 和每个着色器源码里）改写：
   稳定流体（速度 160 网格、染料 1024、半精度纹理、压力 20 次迭代、涡度 curl 30）、bloom、sunrays。
   上面是 52 万个 GPU 粒子（顶点缓冲 ping-pong + transform feedback）：速度 = 流体速度 + 解析 curl 噪声，颜色取脚下的染料，叠加混合 1.5–2 px 点。
   Random：泊松间隔（平均约 0.45 秒，20% 概率连发 1–4 下）在随机位置溅起，方向、力度（长尾）、大小、鲜艳 HSV 颜色都随机。
   Clock：同样的溅起变细变暗，每分钟在后台线程画一次当前时间（24 小时 HH:MM）的模糊遮罩，往染料里极弱地持续注入颜色，
   约 20% 的粒子顺着遮罩梯度漂移；随流体被冲散，正常看是乱流，眯眼才看得出数字。多指触摸：手指主要搅动流体（小半径、几乎全是速度），只带少量随手指速度增加、单次和每帧都封顶的染料，颜色沿笔画渐变，不会大片高亮。
   **这是唯一一直出帧的插件**（需求如此）：平时 60 Hz，触摸中和大溅起后 0.5 秒 120 Hz（`Surface.setFrameRate`）；
   GL 线程跟随生命周期 onResume / onPause，后台不渲染；插件关闭时 GL 线程和上下文一起销毁。
   帧时间超标时自动降级：52 万粒子 → 26 万 → 13 万 + 染料 640。Mac（Apple M5，Chrome WebGL2 / ANGLE Metal，同一套着色器）
   在平板原生 2960×1848 下实测约 5.6 ms/帧（流体 + 后处理约 1.1 ms，粒子绘制占大头）；平板上的实际值要在真机确认。
   **axiom**（全面升级，9 个模式）：原创设计的科学 & 图形计算器（靛蓝强调色、纯黑 OLED 背景，不复制任何品牌的按键布局和外观）。
   引擎全部自写、在 JVM 上单元测试：Pratt 解析（隐式乘法、一元负号、后缀 ! % ² ³ ⁻¹、右结合 ^（上标模板是独立的指数，2³! 就是 (2³)!）、ᴇ 记数法）；
   精确模式（有理数、带分数 a b/c、a+b√r 根式、π 的倍数、质因数分解 FACT、度分秒 °′″ 与 `dms()`、S⇔D 切换）与小数模式（Norm1/2、Fix、Sci、ENG）；复数（i、a+bi、r∠θ、abs/arg/conj，Deg/Rad/Grad）；
   常用函数（三角/反三角/sec/csc/cot/双曲、log/log₂/ln/logₐ、根、阶乘、nPr/nCr、取整、gcd/lcm/mod、Pol/Rec、Ran#/RanInt）；
   微积分 d/dx（按求导法则做自动微分，不适用时用 Ridders 差分）、∫（全局自适应 Gauss–Kronrod 15，端点奇点做变换，发散时报 Math ERROR）、Σ、Π；SOLVE（4 次以内多项式给出全部根，含精确根和复根；其他方程用阻尼牛顿 + 扫描二分）；
   2–4 元线性方程组；变量 A–F、x、y、M、Ans、PreAns，支持变量总览弹窗查看/插入/单项清除，STO / M+ / M−；Base-N（32 位补码，and/or/xor/xnor/Not/Neg）；
   Math ERROR / Syntax ERROR，语法错误时光标跳到出错位置。
   显示与交互：自绘的二维公式编辑树（分数、根号、上标、∫ / Σ / Π / d/dx 模板、绝对值），光标可用方向键或点按移动；输入时提供防抖实时预览（点按直接确认）；支持撤销/重做（含误按 AC 恢复）；**计算出结果后继续做后续运算时保留原式（按优先级自动补括号，按分数键将整式置为分子），不再强制替换成 `Ans`**；顶部状态栏可直接点按切换角度制与复数模式；结果栏支持一键复制、S⇔D、带分数、质因数分解、度分秒切换；历史记录支持回填编辑与一键复制。
   **交互式绘图模式（Graph）**：最多 4 条独立配色函数曲线 `f₁(x)`–`f₄(x)`（支持显隐切换与持久化），手势拖拽平移、双指捏合缩放、Fit Y / Reset，以及 Trace 曲线追踪（实时十字准星坐标）与自动识别零点、y 轴截距、局部极值及曲线交点（静态按需绘制，静止不出帧）。
   **矩阵与向量 / 统计 / 分布 / 表格 / 单位 / 电子表格**（其余 7 个模式，引擎均有 JVM 单元测试）：
   矩阵 MatA–D（最大 4×4）+ MatAns，元素可以是复数：加减乘、数乘、det、迹 Tr、伴随矩阵 Adj、Trn、共轭转置 Trnᴴ、逆、Iden、Rref、Rank、整数次幂、逐元素绝对值；向量 VctA–D（2D/3D）+ VctAns：加减、数乘、Dot、Cross、Angle、UnitV、Norm。
   统计：单变量和成对 x–y 数据，可选频数列；n、均值、Σx、Σx²、总体/样本标准差、min、Q1、中位数、Q3、max；
   频数可以是小数（此时四分位数用加权分位数）；回归 a+bx、二次、ln x、e^x、ab^x、ax^b、1/x，给出系数和 r、r²，可求 x̂ / ŷ；散点图带拟合曲线（静态 Canvas）。
   分布：正态 PD/CD/逆（左、右、中心尾）、二项 PD/CD/逆、泊松 PD/CD/逆，t、χ²、F 的 PD/CD/逆；自写 erf、正则化 Γ / B 函数和鞍点展开（N 很大时仍保持精度），逆用二分；输入即算，带分布图，参数会保存。
   数值表：f(x) 和可选 g(x)，起点/终点/步长（最多 45 行），附 f 的曲线图（只在内容变化时重绘）。
   单位：12 类（长度、面积、体积、质量、速度、压强、能量、功率、温度、角度、时间、数据），点哪一行就从哪个单位换算；49 个 CODATA 2022 常数，↗ 插入计算器。
   电子表格：A–E × 45 行，数字或公式（A1 引用，Sum/Mean/Min/Max 可混用区域、单元格和数值，如 Sum(A1:B5,C1)），改动即重算，循环引用标 Circular ERROR；长按单元格（或打开 Select range）选中矩形区域，可复制、剪切、粘贴、清除，向下填充 / 向右填充；复制和填充按相对位置调整 A1 引用，`$A$1` 这类绝对引用保持不变，剪切粘贴则原样移动公式，移出表格的引用显示 #REF!。
   矩阵和向量的计算结果也进入历史记录（带 Matrix / Vector 标签），点一下回到对应模式重新编辑。溢出（如 10^400、200!）一律显示 Math ERROR。
   **界面重做**：纯黑 OLED 深色 + 浅色两套主题跟随系统，靛蓝强调色；圆角按键按数字 / 运算符 / 等号 / 功能分色阶，8dp 网格、等宽数字；
   按下只有轻微缩放（无常驻动画），结果淡入上移；平板横屏左侧导航栏（图标 + 文字）、中间内容、右侧键盘，竖屏顶部模式条 + 内容 + 键盘；全面屏透明系统栏，触控目标 ≥ 48dp。
   精度对照：`plugins/axiom/src/test/oracle/make_oracle.py` 用 mpmath 生成参考值 `oracle.tsv`（含随机表达式、方程、回归），`OracleTest` 逐条比较引擎结果；改过脚本后重新运行它即可。
   截图测试：`./gradlew :plugins:axiom:testDebugUnitTest -Paxiom.screens=true` 用 Robolectric 原生绘制把 9 个模式的深浅色、横竖屏（共 36 张）渲染到 `Claude outputs/screens/axiom/`（默认跳过）。
   **fx-991cw**（1.0.0）：照 fx-991CW 制作的考试计算器，13 个应用。`Machine` 是纯 Kotlin 的整机状态机（按键进、192×63 点阵出），`Case` 画机身，`CalculatorPlugin` 接触摸和生命周期。
   `ManualTest` 按说明书逐键操作并与说明书截图逐点比对；截图不在项目里，用 `-Pfx.figures=<目录>` 指定，不指定就跳过，剩余差异记在 `Figures.KNOWN`。界面截图：`-Pfx.screens=true`。
   机身文字含第三方商标，只供个人使用；公开发布前把 `Keyboard.kt` 里的 MAKER / MODEL / SERIES 以及插件名和说明里的型号改掉。
   **fx-991cnx**（1.0.0）：照 fx-991CN X（中文菜单版）制作，10 个模式，结构与 fx-991cw 相同，计算内核是各自独立的一份。测试时加 `-Pfx.figures=<目录>` 可与教程截图逐点比对，加 `-Pfx.screens=true` 可输出机身截图到 `Claude outputs/screens/fx-991cnx/`；教程截图有版权，不入库。机身上的品牌字样在 `Keyboard.kt` 开头的四个常量里，公开发布前应清空。
   **ubuntu**（1.0.0，系统、终端、桌面和文件互传已在 Mac 的虚拟机里测过，还没有在平板上验证）：用 Android 虚拟化框架（AVF）运行完整的 Ubuntu 26.04 LTS，目标设备是支持非受保护虚拟机的平板（天玑 9400+）。
   系统镜像和内核模块首次使用时从 Ubuntu 官方下载并校验 SHA-256；内核用 Ubuntu 24.04 的官方 6.8 版，打在插件包里（26.04 的 7.0 内核开了 `ARM64_HAFT`，有天玑手机因此卡死）。
   内核文件由 `fetchKernel` 任务下载到 `plugins/ubuntu/kernel/`，不提交到 git；升级内核时 `build.gradle.kts` 和 `Images.kt` 里的校验值要一起改。
   AVF 的接口不在公开 SDK 里，全部经反射调用（`Avf.kt`）。启动前要授权一次，卸载宿主后失效：
   `adb shell pm grant com.zpyin.tools android.permission.MANAGE_VIRTUAL_MACHINE`、`adb shell pm grant com.zpyin.tools android.permission.USE_CUSTOM_VIRTUAL_MACHINE`。
   虚拟机作为 `LONG_RUNNING` 任务运行，关闭界面后继续。每次启动由 `assets/guest/stage.py` 先配置系统再交给 systemd；`agent.py` 只通过 vsock 与插件通信，不监听网络。
   终端是自写的 xterm 兼容实现（`Term.kt`），桌面是 Xfce + TigerVNC，客户端自写（`Desktop.kt`）。没有声音和 GPU 加速。
   **knowledge-map**（1.1.0）：导入 Knowledge Map 文件夹的 zip（自动找到 `_km/manifest.js`，先完整解压检查再替换旧内容）。
   图谱、目录、搜索、进度和标记是原生 Compose；图谱的连线来自 `_km/ctl/x*.js` 里的 `pre`（先学哪一页）。
   课程正文（公式、滑块、动画）本身是 JavaScript，在 WebView 里离线运行，去掉网页自带的顶栏和侧栏，由原生界面提供同样的功能：每个界面都能切换中英/EN/中文和明暗（跟随系统/浅色/深色），课程页内可打开目录并搜索；页面由 `Pages.kt` 从插件数据目录读出，不联网。
   **内容是个人资料，不进 git**：测试用虚构内容；加 `-Pkm.zip=<zip 路径>` 才用真实内容测试，并把界面截图写到 `Claude outputs/screens/knowledge-map/`。
2. **M2 第一个插件**：cycloid，完成 Baseline Profile 和性能预算测量。
3. **M3 其余计算插件**：rv-reducer、humanoid。
4. **M4 word-trainer**：数据库 + xlsx 导入导出。
5. **M5 sensor-panel、transcriber**：传感器和 NDK 推理。

---

## 11. 已知限制

- 插件必须和宿主同签名；别人写的插件要用你的密钥重新签名才能导入。
- 宿主和插件必须用同一套共享库版本（`libs.versions.toml`）编译；升级 Compose 等共享库后，插件要一起重新编译。
- 插件需要的权限必须先在宿主里声明（已声明的见第 4 节）。
- 插件 UI 是原生代码，修改后必须重新编译插件包，再导入一次。
