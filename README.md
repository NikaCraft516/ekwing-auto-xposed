# ekwing-auto-xposed

**ekwingX** —— 翼课网学生端（`com.ekwing.students`）的 LSPosed 模块，用于自动完成**你自己账号**的客观题。

> **相关项目**：[ekwing-auto](https://github.com/NikaCraft516/ekwing-auto) —— 同一件事的**电脑端**实现，
> 用 Chrome DevTools Protocol 驱动真实浏览器作答，只需要 Python，不需要 root 或 Xposed。
>
> 两者是两个独立项目：网页版走浏览器调试端口，这边走 Android 进程内 hook，
> 工具链、语言、调试方式都不同，所以分开存放。

| | 本项目（手机端） | [ekwing-auto](https://github.com/NikaCraft516/ekwing-auto)（电脑端） |
|---|---|---|
| 运行位置 | 手机 App 进程内 | 电脑上的真实浏览器 |
| 前提 | LSPosed（root）或 LSPatch（免 root） | Python 3 + Edge/Chrome |
| 覆盖面 | 客观题（填空/选择/判断/听写/完成句子） | 同左，另含页面级操作 |
| 依赖 | 无第三方库 | 仅标准库 |

> 仅限本人账号与本人作业。不做批量换号 / 代做。

## 当前进度

| 阶段 | 状态 |
|---|---|
| 设备与环境核查 | ✅ 完成 |
| 反编译定位 hook 点 | ✅ 完成 |
| 侦察模块（hook 网络层，确认 App 是否拿到标准答案） | ✅ 完成 |
| 填空题（biz 104 单句首字母填空） | ✅ 实测 A（3/3，2 秒） |
| 选词填空（词汇-多句选词填空） | ✅ 实测 A（7/7，2 秒） |
| 选择题 A–D（阅读理解等） | ✅ 实测 A（5/5，2 秒） |
| 判断题 T/F（听力判断 205） | ✅ 实测 A（5/5） |
| 词语听写（030） | ✅ 实测 A（44/44，2 秒） |
| **完成句子（biz 118，一题多空）** | ✅ 实测 A（22/22，2 秒） |
| 填空题（biz 104 单句首字母填空） | ✅ 实测 A（3/3，2 秒） |
| 选词填空（词汇-多句选词填空） | ✅ 实测 A（7/7，2 秒） |
| 选择题 A–D（阅读理解等） | ✅ 实测 A（5/5，2 秒） |
| 判断题 T/F（听力判断 205） | ✅ 实测 A（5/5） |

### 听写（030）怎么做的

取题响应结构不同：`data[0].ques_item[].text`（不是 `question.qus_item`）。

写入模型也不一样：

```
ans[i] = 第 i 个单词        // 组件 data 里的数组，长度 = 词数
listenInput[i]._value = 同值 // 输入框的回显
→ 调组件自己的 doSub()
```

答案由服务器下发（44 个词），所以不需要识别语音。**纯朗读类**
（读记词语 / 跟读 / 背诵）才是真正无法自动完成的。

### 提交方法是怎么选出来的

H5 里 `doSub()` 的写法是 `this[this.doType + "Sub"]()`，而 `doType` 是每个页面
`.vue` 里写死的 prop：

| 页面 | doType | 提交方法 |
|---|---|---|
| hwSingleChoiceSlideTab.vue | `singleChoiceSlideTab` | `singleChoiceSlideTabSub` |
| hwListenChoice.vue | `listenChoice` | `listenChoiceSub` |
| hwWordBlank.vue | `wordBlank` | `wordBlankSub` |
| 完成句子（biz 118，组件名 `wordSpell`） | `wordSpell` | `wordSpellSub` |

完成句子比较特殊：一题里有多条句子，每条又有多个空，
`qus_item[].answer` 是**按空拆好的 JSON 数组**（如 `["made","more","convenient"]`），
而 H5 用 `wordSpell` 组件的 `ansArr` + store 的 `ansMap` 存答案。
模块现在会把整个数组写进 `ansMap[qid]`，再把当前页的 `.input-model`
输入框按 `activeIndex` 回填并触发 `input` 事件，最后调 `wordSpellSub()`。
实测 7 句 22 空一次提交全对。

所以模块**按运行时的 `doType` 决定路径**，而不是靠 `qus_item[].items` 猜 ——
判断题的 `items` 是空的，之前按 items 判断会误走填空分支。

映射规则也随之分叉：

- 选择题：`hwAnswer[i] = orders[答案字母-'A']`
- 判断题（T/F）：`hwAnswer[i] = 'T'/'F'`（无 orders，直接用答案字母）
- 填空题：`ansMap[qid] = [答案]`

### 已验证的两种链路

**填空（biz 104）**

```
OkHttp hook 抓 /student/hw/getacpfcontent
  └─ 解析 qus_item[].answer（"[l]aws" → "laws"），按 qid 建映射
       ↓
HwWebContentAct.onResume → 找 WebView → evaluateJavascript
  └─ store.state.ansMap[qid] = ["laws"]      // 必须是 0 基数组
       ↓
调页面的 wordBlankSub()                       // 104 专用提交
```

**选择题 A–D（阅读理解等）**

```
同一份答案映射（qid → 答案字母）
       ↓
store.state.hwAnswer[i] = orders[字母-'A']     // 关键是这个映射：
                                              // 答案字母当下标去查 orders
       ↓
调页面的 singleChoiceSlideTabSub()
```

> `orders` 是选项的显示顺序，平台每次进入都会重排。答案字母是**下标**，
> 不是「该字母在 orders 里的位置」—— 这一点靠服务端回执 `std_ans` 反推验证。

### 踩过的坑

- `upSpellAns` 只传 `quesIndex` 不生效；带 `itemIndex` 时真值判断会让 0 被跳过、1 留空洞；
- 直接调 `doSub()` 走的是 `ansArr` 路径，104 实际走 `wordBlankSub()`；
- H5 按钮用自定义 `mobListener("tap")`，合成 `click` / `touch` 都点不动提交，最终改用直接调组件方法；
- 页面里的 `orders` 可能是数组也可能是 JSON 字符串，两种都要兼容；
- 泛型接口实现（`ValueCallback<String>`）和匿名内部类都会让 build-tools 34 的 R8 NPE；
- 响应是 gzip，`peekBody().string()` 拿到的是压缩字节，要先解压。

### 待做

- 判断题 T/F（听力判断 205）：选项是 True/False，已有 `listenChoiceSub`，但还没在真机上跑到
- 纯朗读 / 跟读 / 背诵（原生页面）按设计不自动做，只提示
- 把探测逻辑从「onResume 触发」改成更稳定的页面加载完成回调

## 环境核查结果（2026-11-28）

| 项目 | 结果 |
|---|---|
| 设备 | PGZ110 / Android 15 (SDK 35) / arm64-v8a |
| Root | KernelSU（`u:r:ksu:s0`） |
| Xposed | LSPosed（`zygisk_lsposed` + `org.lsposed.manager`） |
| 目标 App | `com.ekwing.students` v5.2.8（versionCode 502080, targetSdk 31） |
| 技术栈 | 原生 Java/Kotlin，6 个 dex，**无 Flutter/RN** |
| 作业页 | 原生 Activity（`HwAllTypeListActivity`），**不是 WebView** |
| 混淆 | 无，类名可读 |
| 网络层 | OkHttp + Gson（无 Retrofit） |

有价值的类名线索：

- `com.ekwing.study.core.HwAllTypeListActivity` —— 待完成列表
- `com.ekwing.study.core.result.HWSubmitResultActivity` —— 提交结果页
- `com.ekwing.study.entity.HwConSubmitEntity` / `ChoiceItemEntity` / `ExamAnswerEntity`
- `com.ekwing.study.entity.AnswerAnalysisEnitity` / `HwGrammarWordAnswerBean`

## 目录结构

```
ekwing-auto-xposed/
├─ README.md
├─ AndroidManifest.xml
├─ src/                    模块源码（Java）
├─ build/                  构建产物（.gitignore）
└─ tools/                  本地工具链，不入库
   ├─ jdk/                 JDK 17
   ├─ android-sdk/         cmdline-tools + platform-34 + build-tools 34.0.0
   ├─ jadx/                jadx 1.5.1（反编译 App / H5 用）
   ├─ api-82.jar           Xposed API 82
   └─ debug.keystore       首次 build 自动生成
```

## 工具链

不依赖 Gradle / Android Studio，用 SDK build-tools 手动构建（aapt2 → javac → d8 → apksigner），
少装一大坨东西，也避开 AGP 对新版 JDK 的兼容问题。

换电脑后重新搭一套（全部放在 `tools/`，已被 `.gitignore` 排除）：

| 组件 | 版本/来源 | 放置位置 |
|---|---|---|
| JDK | Temurin 17（`api.adoptium.net`） | `tools/jdk/jdk-17.x` |
| Android cmdline-tools | `commandlinetools-win-*_latest.zip` | `tools/android-sdk/cmdline-tools/latest` |
| SDK 平台 | `platforms;android-34` | 由 sdkmanager 装 |
| 构建工具 | `build-tools;34.0.0` | 由 sdkmanager 装 |
| Xposed API | `de.robv.android.xposed:api:82`（Maven Central 没有，用阿里云 jcenter 镜像） | `tools/api-82.jar` |
| jadx | 1.5.1（GitHub release） | `tools/jadx` |

一次性配置：

```powershell
$env:JAVA_HOME = "C:\dsh\ekwing-auto-xposed\tools\jdk\jdk-17.0.21.1+2"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
tools\android-sdk\cmdline-tools\latest\bin\sdkmanager.bat --sdk_root=tools\android-sdk "platforms;android-34" "build-tools;34.0.0"
powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1
# 产物 build\ekwingx.apk；首次会自动生成 tools\debug.keystore
```

> `api-82.jar` 镜像地址：
> `https://maven.aliyun.com/repository/jcenter/de/robv/android/xposed/api/82/api-82.jar`

### 真机调试通道

- `files/ekwingx.dump`：存在时只 dump Vue 组件树，不提交
- `files/ekwingx.eval.js`：存在时每个作业页 onResume 后执行这段 JS，结果写到日志 `JS[eval]`
  - **必须放在 App 内部目录** `/data/user/0/com.ekwing.students/files/ekwingx.eval.js`
    （root 可写、App 可读；放 `/sdcard/Android/data/...` 在部分机型上 App 读不到，会 EACCES）
  - 用法：`adb push x.js /data/local/tmp/x.js && adb shell "cp /data/local/tmp/x.js /data/user/0/com.ekwing.students/files/ekwingx.eval.js && chown 10494:10494 ..."`

## 两种使用形态

### A. 独立模块（LSPosed，需要 root）

安装 APK → LSPosed 启用 → 勾选作用域「翼课学生」。

- 设置入口：翼课网「设置」页里的「ekwingX」一行 → 弹出面板
- 总开关：独立 App 只能靠 root 把标志文件写进宿主目录（KernelSU 需授权一次）

### B. patch 进宿主 App（LSPatch，免 root）

模块本身是标准 Xposed 模块，可以直接被 LSPatch 嵌进 `com.ekwing.students`：

1. LSPatch → 选择已安装的「翼课学生」
2. 「本地模块」选中 `build/ekwingx.apk`
3. 生成并安装 patch 后的 APK

patch 之后的差异：

| 项目 | 独立模块 | patch 进 App |
|---|---|---|
| 总开关（设置页入口的 Dialog） | ✅ 免 root | ✅ 免 root |
| 总开关（桌面图标打开的独立 App） | ⚠️ 需要 root | 不适用 |
| 日志读/清（Dialog 内） | ✅ 免 root | ✅ 免 root |
| 设置入口 | ✅ | ✅（Dialog，不依赖宿主清单声明） |
| 模块 App 是否必须安装 | 是 | **否**（代码已在宿主进程里） |

> 说明：设置页入口弹出的 Dialog 跑在**宿主 App 进程**里，所以它能直接写宿主的
> SharedPreferences、直接读写宿主的外部目录 —— 不需要 root。
> 只有从桌面图标打开的那个独立 App 是另一个进程，才需要 root。

patch 的代价：签名变化需卸载原版（丢登录态）、翼课网每次更新要重新 patch。

### 对 patch 的兼容性约定

- 入口类：`io.github.nikacraft516.ekwingx.MainHook`（由 `assets/xposed_init` 指定）
- 不依赖模块 App 安装；不申请任何权限
- 设置入口用 **Dialog** 而非 Activity —— 宿主的清单里没有我们的 Activity，启动会失败
- hook 点：`okhttp3.internal.http.RealInterceptorChain#proceed`、
  `Activity#onResume`（作业 H5 页）、`UserSettingPageAct#onResume`（设置入口）

## 已知问题

- **重装模块 APK 后 LSPosed 会缓存旧代码**（配置仍是启用、作用域也对，但跑的还是上一版 dex）。
  解决办法：LSPosed → 模块 → ekwingX → 把启用开关关一次再打开，然后强制停止并重启翼课网。
- **换了签名不同的构建机后覆盖安装会失败**（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。
  `tools/debug.keystore` 与旧机器不同，要先卸载模块再装；卸载会清掉 LSPosed 里的启用/作用域，
  需要重新勾一次「翼课学生」。
- **重装翼课网 App 后，LSPosed 里的作用域会丢失**（条目随包卸载被移除）。
  需要去模块页搜索 `ekwing` 把「翼课学生」重新勾上。

## 版本记录

### v1.7

- 新增 **「关于」面板 + 检查更新**
  - 入口：模块设置页的「关于 · 检查更新」按钮；翼课网「设置 → ekwingX」面板里的同名按钮
  - 面板显示：版本号（versionName + versionCode）、作者、许可证、GitHub 项目地址（可点）
  - 「检查更新」：请求 GitHub Releases API，比较 `tag_name` 和当前版本，
    有新版本就显示「发现新版本 vX.Y · 点此下载」，点了打开下载链接
  - **自动检查**：打开界面时自动查一次，24 小时内不重复查；发现新版本会弹 Toast
  - 新增 `INTERNET` 权限（只用于访问 `api.github.com`）
  - 版本号常量在 `About.java`（`VERSION` / `VERSION_CODE`），发版时和 manifest 同步改

### v1.6

- 应用名改为 **ekwingX**（桌面名称、设置页入口、面板标题统一）
- LSPosed 模块描述改为「为翼课学生增强功能 · 自动作答客观题（仅本人账号）」

### v1.5

- 新增：适配 **完成句子（biz 118）**
  - 取题响应里 `question.qus_item[].answer` 是每个空的答案数组，
    例：`["made","more","convenient"]`；旧代码只取 `[0]`，所以每题只填了第一个空
  - 现在按整组答案写入 `store.ansMap[qid] = [词1, 词2, …]`，
    并把当前页的 `.input-model`（H5 的假输入框）按 `item-index` 回填、派发 `input` 事件，
    最后调组件的 `wordSpellSub()`（页面 `doType = wordSpell`）
  - 实测：同步训练 12-04「完成句子」7 句 22 空，一次提交 **A（22/22，2 秒）**
  - 顺带把提交组件的查找改成优先看 `store.list.question.qus_item`，
    不再依赖 `doSub` 组件上一定挂着 `list`
- 新增：真机调试通道 `files/ekwingx.eval.js`（见「工具链 / 真机调试通道」），
  不用重装模块就能在页面里跑 JS 探查
- 修复：换电脑后重建 `tools/` 工具链的可复现步骤写进 README

### v1.4

- 修复：模块设置里的「打开翼课网」误报「未安装」
  - 原因是 Android 11+ 的包可见性：模块 targetSdk 31，没声明 `<queries>` 时
    `getLaunchIntentForPackage` 查不到别的 App，直接返回 null
  - 清单加上 `<queries><package android:name="com.ekwing.students" /></queries>` 即可

### v1.3

- 新增：在 LSPosed 里显示「推荐应用」
  - 模块清单声明 `xposedscope` 字符串数组（`res/values/arrays.xml`），值为 `com.ekwing.students`
  - LSPosed 会在作用域页把「翼课学生」标成「推荐应用」并自动勾选
  - 注意：**LSPosed 只在首次安装模块时读取这个信息**，覆盖安装不会刷新 ——
    想看到标签需要卸载模块后重新安装

### v1.2

- 修复：`||` 多答案被判错（详见下）
- 实测：单句首字母填空 C → **A**（6/6）、短文适当形式填空 B → **A**（8/8）

### v1.1

- 修复：**做完一题后模块失效，必须重启 App 才能做下一题**
  - 根因 1：防重复提交的计时是进程级静态变量，且判断还在认旧字符串（`submitted`），
    实际从 JS 改返回 `choice:`/`fill:`/`dict:` 之后就失效了 —— 现在按新返回值判断，窗口缩到 8 秒
  - 根因 2：新题目的取题响应可能晚于页面 `onResume`，旧代码直接放弃且不重试 ——
    现在会按 qid 匹配判断「答案是否属于当前页」，不匹配就每 1.5 秒重试，最多 10 次
- 新增：**朗读/口语题提示**
  - 朗读题是原生页面（`com.ekwing.study.oral.*`），不是 H5，所以单独 hook 了 Activity，
    进入时弹一句「这是朗读/口语题，需要你自己完成」，不提交、不干扰
- 已验证：连续做两道客观题（中间不重启）都是 A

### v1.0

- 首个版本：填空 / 选词填空 / 选择 / 判断 / 听写

## 许可证

本项目采用 **GNU General Public License v3.0**，全文见 [LICENSE](LICENSE)。

你可以自由使用、修改、再分发，但衍生作品必须以同样的协议开源，且不提供任何担保。

> 说明：GPLv3 只覆盖本仓库的代码。翼课网 App 及其内容另有其授权，
> 本项目不附带、也不授予任何与之相关的权利。

## 边界

- 只处理自己账号的作业；
- 不做批量登录 / 多账号 / 代做；
- 模块不分发给他人使用。
