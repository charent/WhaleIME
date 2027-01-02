# librime 1.17.0 → 1.19.2 引擎升级方案

- 日期：2027-01-02
- 基线：`main` @ `a4ae8bf`（纠错尾部删除剪枝）
- 目标：原生层从 librime 1.17.0 升到上游 1.19.2（跨 1.18.0 / 1.19.0 / 1.19.1 / 1.19.2 四个 release）
- 参考：`ime-native/native/README.md`、`docs/engine-upgrade-implementation.md`
- 交接入库：`.gitignore` 忽略 `/handoff/`，本文件需 `git add -f handoff/rime-1.19.2-upgrade-plan.md`

---

## 0. 一句话结论

真正的硬变化只有两处：**上游自带日志门面且 Android 已内置 logcat 输出**（删掉 `rime-no-logging-android.h` 补丁），以及**10 个「整文件覆盖」的鲸鱼补丁要按 1.19.2 源码逐个 rebase**（其中 `dict_compiler.cc`、`table_translator.cc`、`vocabulary.h` 上游改动最大）。`rime_api.h` 只有向后兼容的新增，JNI 桥的风格（只依赖公开函数表 + `WHALE_HAS_API` 判存在）不用改；table / prism 格式仍是 4.0，预编译词库理论可直用，但要实测旧 `pinyin.table.bin` 在 1.19.2 下的 8 字节对齐与新 MARISA 读取。

---

## 1. 已核实的事实（写方案时逐一查过，不要重复怀疑）

### 1.1 版本与发布
| 版本 | 发布日期 | 定位 |
|---|---|---|
| 1.18.0 | 2026-11-25 | 功能大版本：和弦/双角色键、`CandidatePreview`、`commit_raw_input`、构建与性能大改 |
| 1.19.0 | 2026-12-19 | 内建日志门面取代 spdlog、`CacheDb`、`rime_bench`、紧凑词表类型重写、加载失败高延迟修复 (#1316) |
| 1.19.1 | 2026-12-30 | 稳定性：配置缓存互斥、`ProcessKey` use-after-free、按键绑定失效修复 |
| 1.19.2 | 2026-12-31 | 性能与修复：功能键不再提交原始键码、大音节拼写映射保留、多处查询/组图优化 |

### 1.2 公开 C API（1.17.0 → 1.19.2，已 diff `src/rime_api.h`）
- 新增结构 `RimeCandidatePreview` 与函数表成员 `get_candidate_preview` / `free_candidate_preview`
- 新增日志回调：`RimeLogHandler` / `RimeSetLogHandler` / 函数表成员 `set_log_handler`
- 新增宏 `RIME_STRUCT_INIT(Type, var)`（`whale_jni.cpp` 现有 `RIME_STRUCT` 继续可用）
- `RimeRegisterModule` 改为 `RIME_FLAVORED(RimeRegisterModule)`（ODR 修复，静态链接插件注册相关）
- **既有函数签名无破坏性变化**，`WHALE_HAS_API` / `RIME_STRUCT_HAS_MEMBER` 兼容路径继续成立

### 1.3 日志（本项目最直接的删补丁项）
- 1.18 去 glog，1.19 去 spdlog，1.19.2 只剩内建门面：`src/rime/logging.h`、`logging.cc`、`log_sink.h`
- `CMakeLists.txt`：`option(ENABLE_LOGGING "Enable the built-in logging facade" ON)`，不再依赖任何日志库
- `doc/logging.md` 明确：Android 上内建 sink 会把每条记录写 logcat，tag 取 `app_name`，只传 message 文本；CMake 在树内自动链 `log`
- 用 `RimeSetLogHandler(handler, user_data)`（或函数表 `set_log_handler`）可以接管全部日志；传 `NULL` 恢复内建 sink
- `ENABLE_LOGGING=OFF` 仍存在：编译进 `src/rime/no_logging.h`，所有日志函数变成 no-op
- 现有 `scripts/rime-no-logging-android.h` **不兼容 1.19.2**：新版 `no_logging.h` 依赖 `log_sink.h`、需提供 `VlogIsOn()`/`SetVlogLevel()` 内联实现，旧补丁直接覆盖会编译失败

### 1.4 构建系统（已读 1.19.2 `CMakeLists.txt`）
- `cmake_minimum_required(VERSION 3.25)`：SDK 里 3.31.6 满足
- 标准仍是 `CMAKE_CXX_STANDARD 17`（changelog 里 "support c++20" 只是约束清理，没有强制 20），JNI 侧 17 不用动
- Boost：`find_package(Boost 1.83.0 QUIET CONFIG)` 失败后 `REQUIRED MODULE`；当前 1.86 满足版本要求，且**实测 SDK CMake 3.31.6 仍带 `FindBoost.cmake`**（README 旧说法不准确）；只有将来升到 CMake 4.x 才需改走 Boost 1.87+ 的 CONFIG 或自带 `BoostConfig.cmake`
- 依赖查找模块：`FindYamlCpp/FindLevelDb/FindMarisa/FindOpencc` 仍在，变量名与现有 build-deps 预设（`*_LIBRARY` / `*_INCLUDE_PATH` / `YamlCpp_NEW_API`）继续有效；`FindGlog/FindGflags/FindIconv` 已删除（本项目没用）；OpenCC 模块新增可选 `Opencc_DICT_DIR`（非 REQUIRED，缺不影响配置）
- 插件仍走 `plugins/*` + `BUILD_MERGED_PLUGINS`；1.19.0 `plugins/plugins_module.cc` 改动很小，静态链接新增了里程碑式的 `RIME_EXTRA_MODULES` 注入（1.18 起），需要实测 `whale_jni.cpp` 里手动 `rime_require_module_octagram()` 是否还有必要/符号是否仍存在
- 1.18 去掉了 glog/spdlog，静态库不再有 glog 相关依赖；`-llog` 仍需要（内建日志在 Android 用 `__android_log_write`，`whale_jni` 自己也用）

### 1.5 数据与格式兼容
- `table.cc`：`kTableFormatLatest = "Rime::Table/4.0"`，`kTableFormatLowestCompatible = 4.0`，与 1.17 相同 → 旧 `*.table.bin` 可加载
- `string_table.h`：新增 `StringTable::kImageAlignment = 8`、`StringTable::IsAligned(ptr)`；**表构建时 MARISA 镜像按 8 字节对齐**（1.19.0 "align MARISA images to 8 bytes"），旧表若未对齐存在读取风险，必须实测
- `associate_rear.cpp` 依赖的三处签名 1.19.2 全部仍在：`Table::Load()`、`metadata()->string_table` / `string_table_size`、`StringTable(const char*, size_t)` / `Predict(const string&, vector<StringId>*)` / `GetString(StringId)`（Table 类与 Metadata 字段布局无破坏性变化）
- 1.18/1.19 行为变化会触达用户数据：用户库打开失败自动恢复 (#1260)、`private_mode` 下跳过学习、学习 tick/undo 跨会话一致、忽略 dee 极小的用户库条目、`customize_bool` 按布尔存储、无词库源时 `dict_compiler` 的打包/音节表行为重写（"keep syllabary intact when packing is skipped" 与本项目 `dict_compiler-whale` 属于同一片区域）

### 1.6 各鲸鱼补丁对应的上游文件改动幅度（1.17.0 → 1.19.2）
| 覆盖目标 | 补丁文件 | 上游改动 | rebase 风险 |
|---|---|---|---|
| `src/rime/no_logging.h` | `rime-no-logging-android.h` | 文件重写（依赖 `log_sink.h`） | **删除补丁**，改走 `RimeSetLogHandler` |
| `src/rime/dict/corrector.cc/.h` | `rime-corrector-whale.cc/.h` | +15/-11、+4/-4 | 低 |
| `src/rime/algo/syllabifier.cc` | `rime-syllabifier-whale.cc` | +43/-31（另有 `.h` +27/-10） | 中（1.18 "honor translator delimiters when syllabifying" 改在同区域） |
| `src/rime/algo/spelling.h` | `rime-spelling-whale.h` | +2/-2 | 低 |
| `src/rime/dict/vocabulary.h` | `rime-vocabulary-whale.h` | +52/-32（Vocabulary 改 blob 紧凑布局，`DictEntry` 字段仍在） | 中 |
| `src/rime/gear/poet.h/.cc` | `rime-poet-whale.h/.cc` | +2/-2、+19/-13 | 中 |
| `src/rime/gear/script_translator.cc` | `rime-script-translator-whale.cc` | +39/-28（`.h` +9/-8） | 高 |
| `src/rime/gear/table_translator.cc` | `rime-table-translator-whale.cc` | +41/-27（`.h` +7/-7） | 高（1.19 改了候选合并排序 #1296） |
| `src/rime/dict/dict_compiler.cc` | `rime-dict-compiler-whale.cc` | +175/-69（`.h` +6/-4） | 高（部署链几乎重写） |
| 插件 `librime-octagram` | `fetch-sources.ps1` 下载 master 快照 | 1.19.2 的 `grammar_module.cc`/`RIME_REGISTER_MODULE` 改动 | 中（先编译看是否炸） |

---

## 2. 方案总览（分阶段，每阶段可停在绿点）

```
P0 准备与基线  →  P1 脚本与构建链升级  →  P2 日志改造  →  P3 补丁 rebase
→  P4 原生层接口复核  →  P5 数据与行为回归  →  P6 文档与收尾
```

原则：
- **先让 1.19.2 上游纯源码 + 零鲸鱼补丁在 Android 编过**，再逐个恢复补丁；任何一步失败都能定位是「上游升级问题」还是「补丁移植问题」
- 依赖版本采取「**最小改动优先**」：先沿用 marisa 0.3.1 / yaml-cpp 0.8.0 / leveldb 1.23 / OpenCC 1.1.9 / boost 1.86，仅在上游确实编不过时按第 4 节规则单独升；不要一次把依赖全 bump 导致问题叠加
- 不引入模拟器外的验证工具；按仓库惯例，编码完成后至少保证 debug 包可编、原生库可产出并上模拟器冒烟

---

## 3. 分阶段实施步骤

### P0 准备与基线（约 30 分钟）
1. 打标签/分支：`git switch -c upgrade/librime-1.19.2`，确认 `git status` 干净
2. 备份当前的 `ime-native/src/main/jniLibs/{arm64-v8a,x86_64}/libwhaleime.so` 到工作区外临时目录（回滚用）
3. 记录基线：当前 1.17.0 的 `libwhaleime.so` 体积（strip 后）与误按/合法语料评测结果（`ime-native/native/scripts/eval-corpus-pinyin.tsv`、`gen-*-typo.py` 产出的语料），供升级后对比
4. 保留一份 1.17 源码树：暂不删除 `native-build/src/librime-1.17.0`，改名为 `native-build/src/librime-1.17.0.bak` 或直接留着并让新脚本指向 `librime-1.19.2`，方便 diff 补丁

### P1 脚本与构建链升级（约 1–2 小时 + 首次全量编译）
1. **集中版本号**：当前 `librime-1.17.0` 硬编码在 `fetch-sources.ps1`、`apply-rime-patches.ps1`（15 处）、`build-deps.ps1`（第 203 行）、`build-deployer.ps1`（第 60 行）。新增共享 `scripts/rime-version.ps1`（或各脚本顶部读同一个 `$RimeVersion = '1.19.2'`），把目录名拼成 `librime-$RimeVersion`，避免下次升级再漏改
2. `fetch-sources.ps1`：librime 条目改为 tag `1.19.2`、归档名与目录名同步；顺手检查 `librime-octagram` 的 master 快照是否仍能对 1.19.2 编译（见 P3 末尾）
3. `build-deps.ps1`：
   - `-S ...\librime-1.17.0` 改为版本变量
   - `'-DENABLE_LOGGING=OFF'` → `'-DENABLE_LOGGING=ON'`（与 P2 配套；若暂时保留 OFF 也可以，但计划删掉 no_logging 补丁后建议直接 ON）
   - 保留 `-DCMAKE_SHARED_LINKER_FLAGS=-llog`、`-DCMAKE_EXE_LINKER_FLAGS=-llog`（内建日志在 Android 写 logcat）
   - `apply-rime-patches.ps1` 调用不变，脚本本身在 P3 更新
   - 确认 `prebuilt/<abi>/` 与 `install/` 完整覆盖（旧脚本原有逻辑，注意升级后旧 `install/include` 里残留 1.17 头文件会被 1.19 安装覆盖，但建议对 `native-build/build` 与 `native-build/install` 先 `-Clean` 一次，避免增量脏缓存）
4. 纯上游验证：临时让 `apply-rime-patches.ps1` 只装 octagram、不覆盖任何 `.cc/.h`（或加 `-NoPatch` 开关）跑一次：
   ```powershell
   pwsh -File scripts/build-deps.ps1 -Abi x86_64 -Clean
   ```
   验收：librime 1.19.2 configure + build + install 成功，产出 `librime.a`；若 configure 在 Boost/OpenCC/YamlCpp/LevelDb 处失败，按第 4 节规则单独处理依赖
5. `build-deployer.ps1` 同步版本目录；升级后补跑一次确认 `rime_deployer` 与 `build_grammar` 仍能构建（部署链与 `.gram` 生成依赖它们）

### P2 日志改造（约 1 小时）
目标：**删除 `scripts/rime-no-logging-android.h`，不再覆盖上游 `no_logging.h`**。
1. 在 `whale_jni.cpp` 初始化流程（`Api()` 取得之后、`Api()->startup`/`initialize` 之前）安装日志处理器：
   - 用 `WHALE_HAS_API(set_log_handler)` 判断存在后调用 `Api()->set_log_handler(handler, nullptr)`
   - handler 内 `__android_log_write(priority, "librime", message)`，级别映射：Info/Warning/Error/Fatal → `ANDROID_LOG_INFO/WARN/ERROR/FATAL`，保留 file/line 可拼进消息前缀
   - 这样避免内建 sink 在 `traits.log_dir`（当前指向用户目录）落盘生成 `*.INFO.log` 等文件，既省 IO 又避免污染用户数据目录
2. 若选择更省事：不接管 handler，直接用内建 sink。此时必须确认 `traits.log_dir` 的行为（会写日志文件到用户目录，需评估磁盘/隐私影响），推荐仍用 handler 接管
3. 删除 `scripts/rime-no-logging-android.h`，并从 `apply-rime-patches.ps1` 的复制清单、mtime 刷新清单、`ime-native/native/README.md`、`ime-native/native/scripts/apply-rime-patches.ps1` 注释中移除它
4. 保留 `whale_jni.cpp` 的 `YLOG`（JNI 边界诊断），另注释说明 librime 日志现由 `set_log_handler` 路由到 logcat
5. 更新 `whale_jni.cpp:35-36` 旧注释（glog 关闭的说法已过期）；`traits.distribution_version = "1.19.2"`

验收：`adb logcat -s rime.whale:V`（app_name）不依赖 `ENABLE_LOGGING` 宏猜测即可看到 librime 加载/部署日志；用户目录无新增 `*.log` 文件。

### P3 鲸鱼补丁 rebase（核心工作量，约 1–2 天）
统一方法（因为这些补丁是**整文件副本**，不是 diff）：
1. 取 1.17.0 原文件与 `rime-*-whale.*` 做 diff，得到「鲸鱼变更集」
2. 取 1.19.2 对应文件，按变更集做三方合并（优先手工合并，保留既有注释与调参依据）
3. 每合完一个文件就单独编一次（`build-deps.ps1` 或 `build-engine.ps1`）并跑相关评测/对拍，别攒到最后一起编

逐个文件要点：

**A. 低风险（直接合并）**
- `rime-corrector-whale.cc/.h`：邻键表 + 有界加权编辑距离扫描、`Corrections` 以「音节 + 消耗跨度」为键、`spelling_length`/`prior`；核对上游 `corrector.h` 的公开成员与新 include
- `rime-spelling-whale.h`：`SpellingProperties` 增加运行时字段 `correction_distance`；确认不参与 prism 序列化
- `rime-vocabulary-whale.h`：`DictEntry` 末尾加 `correction_distance`（不参与 table/userdb 序列化）。1.19.2 的 `DictEntry` 结构仍在且新增的是 build 期 `Vocabulary` 类型（blob 紧凑存储），合并后核对 `DictEntry` 的默认成员与排序函数未受影响
- `rime-poet-whale.h/.cc`：累计误按预算、Beam 状态以「末词 + 累计误按数」区分、默认预算 3。上游 `poet.cc` 有 19 行改动，注意 `MakeSentence`/`MakeSentences`/`ContextualWeighted` 签名变化

**B. 中风险（同区域被上游改过，逐行核对）**
- `rime-syllabifier-whale.cc`：纠错五连修（阈值 5→2、惩罚按距离缩放、补全从精确前沿生长、同段同音节取优、纠错限流）。1.18 改过 "honor translator delimiters when syllabifying (#1234)" 且 1.19 有 "keep syllabary intact when packing is skipped"，可能导致上游 `BuildSyllableGraph` 的函数切分/参数变化，合并后重点回归分隔符输入（如 `xi'an`、带 `'` 的预编辑）与误按语料
- `rime-script-translator-whale.cc`：五部分（`?` 角标、可信 cover 排序、桶内原样优先、组句 vs 整词、preedit 按用户按键精确切分）+ 九键切分先验重排 + `HoistCorrections` + `RerankAbbrevSlot`。上游 1.19 改了候选合并排序与 `script_translator.h` 9 行，是最需要仔细合的一个文件；合并后必须对比 `librime` 1.17 与 1.19.2 相同语料的 top1/top5 评测
- `rime-table-translator-whale.cc`：`LazyTableTranslation` 大小写兜底。1.19.0 修了 "table_translator sort candidate list merged by prism mapping (#1296)"，兜底逻辑要接在新的排序入口之后，单键输入不走兜底的行为要保留

**C. 高风险（上游重写了同段逻辑，可能需要重新确认补丁是否还必要）**
- `rime-dict-compiler-whale.cc`：本项目两处部署链修复——
  1. 无词库源时不重建空表、沿用预编译 table
  2. 单表词典从 `primary_table` 的 syllabary chunk 兜底取音节表，保证 `pinyin.custom.yaml` 的 algebra patch 能重建 prism
  
  上游 1.19.2 对 `dict_compiler.cc` 动了 +175/-69（含 "build the syllable graph from flat containers"、"keep syllabary intact when packing is skipped"、加载失败高延迟 #1316），且 1.9.x 时代就有 "skip dict compilation when no source" 之类的演进。**先确认这两处是否已被上游部分或全部解决**；若已解决则删补丁，只保留仍缺失的部分，并重新验证设备端 `Rime.redeploy()`：
  - 改模糊音/纠错开关后触发部署，不得写出空 `*.table.bin`
  - `pinyin.custom.yaml` 的 `speller/algebra` patch 必须生效（prism 重建成功）
  - 设备端用户目录与共享目录的加载优先级不变

**D. 插件：`librime-octagram`**
- 继续用 master 快照下载；1.19.2 对插件注册（`RIME_FLAVORED`、插件静态链接引用生成）有改动
- 若 master 编译失败：先看是否只是 include/日志宏/`Vocabulary` 类型变化，做最小本地上游快照 + 补丁；必要时 pin 到与 1.19.2 兼容的 commit 并在 `fetch-sources.ps1` 记录
- 验收：`build_grammar` 可编、`rime_deployer` 可编、`libwhaleime.so` 内有 octagram 模块注册符号

**E. 每合完一批后的固定动作**
- 更新 `apply-rime-patches.ps1` 的复制清单、mtime 刷新清单、头文件同步到 `-InstallDir` 的清单
- `apply-rime-patches.ps1` 顶部注释里的补丁说明同步（也是 `ime-native/native/README.md` 的来源）
- 编译检查 `build-deps.ps1 -Abi x86_64`（含 install 头文件）
- 跑原生相关回归脚本（`scripts/dfx` / 语料评测；见 P5）

### P4 原生层接口复核（约 2 小时）
1. `associate_rear.cpp`（唯一内部 C++ 依赖）
   - 三处签名未破坏，编译期自然校验
   - **新增对齐风险**：1.19.2 `StringTable` 要求 MARISA 镜像 8 字节对齐（`kImageAlignment = 8`、`IsAligned`），旧 assets 里的 `pinyin.table.bin` 由 1.17 或更早构建，可能不满足。`EnsureTable()` 里构造 `StringTable(meta->string_table.get(), meta->string_table_size)` 前建议增加：
     - 若 `!StringTable::IsAligned(ptr)`，拷贝到 8 字节对齐缓冲（`std::vector<char>` + 手动对齐/new 保证）再构造，或认定不可用返回 false
   - 用模拟器实测联想词（`你好` → 后续联想）正常，且无崩溃/乱码
2. `whale_jni.cpp`
   - 只 include `rime_api.h` 的约束不变；核对 `RIME_STRUCT`、`WHALE_HAS_API` 在 1.19.2 的宏定义仍可用
   - 静态链接插件注册：确认 `rime_require_module_octagram()` 在 1.19.2 编译产物中是否仍是 mangled 符号、是否仍需要显式 require（1.18 起上游有静态插件模块引用生成机制，可能可删）。验证方式：`llvm-nm -C ime-native/native/native-build/build/x86_64/jni/libwhaleime.so | Select-String octagram`，以及模拟器上 `grammar` 生效（关闭/开启 `grammar/language` 对比候选排序或看启动日志无 "module not found"）
   - 新增 API 均为可选（`get_candidate_preview` 可留作后续「候选内联预览」特性，不在本次升级范围）
3. `CMakeLists.txt`：仅更新顶部注释的版本号；最终链接的 `log` 已在列表里，无需新增；若 OpenCC 升级到 1.4.x，注意头文件与库名不变
4. `build-engine.ps1`：确认原生目录名/脚本变量一致，无需改产物目录逻辑

### P5 数据与行为回归（约半天，模拟器 + 真机各一轮）
1. **冒烟验证流程**（沿用 README）：
   ```powershell
   pwsh -File scripts\build-engine.ps1 -Abi x86_64
   # 装 x86_64 debug 包到模拟器
   pwsh -File scripts\deploy-apk.ps1
   ```
   通过后再编 `arm64-v8a` 装真机；记录 strip 后体积变化（参考基线）
2. 必测功能清单：
   - 26 键拼音输入与候选排序、误按纠错（`zhonguo→中国`、`niha→你好`、`shng→生`、`jiankanglei` 不吞后一首字母）
   - 九键 `t9_pinyin`（大小写键码、点选拼音回填 `replaceKey`、`t9_pinyin.prism.bin` 同源）、双拼、简拼/缩写串（`lsishi→老师`、`shgyici→上一次`）
   - 模糊音/纠错开关切换触发 `Rime.redeploy()`：不写出空表、prism 重建成功、候选变化生效（即 `dict_compiler-whale` 两处修复的回归）
   - 联想词（`associate_rear`）
   - 候选 comment 的 `?` 角标与可信 cover/原样优先排序（对比升级前后误按语料 top1/top5）
   - 用户词库：学词、跨会话保留、导入/导出备份、损坏/旧版本用户库打开不崩（1.18 新自动恢复逻辑）
   - 分页、候选面板分段选择（依赖 preedit 切分）、emoji/符号、剪贴板/键盘功能键（1.19.2 修了 "do not commit raw key codes for function keys"，重点测退格/回车/方向键不误上屏）
   - schema 切换、部署耗时与内存（1.19.0/1.19.2 性能改动，顺带确认无退化）
   - `ENABLE_LOGGING=ON` 后确认用户目录不落日志文件、logcat 有 librime 日志
3. Gradle 侧：`.\gradlew.bat :app:assembleDebug` 通过；按 `handoff/unit-test-handoff.md` 跑 `scripts/run-tests.ps1` 全量单测不回归

### P6 文档与收尾（约 1 小时）
更新所有硬编码 `1.17.0` / 旧日志描述的位置：
- `ime-native/native/scripts/fetch-sources.ps1`、`build-deps.ps1`、`build-deployer.ps1`、`apply-rime-patches.ps1` 顶部注释
- `ime-native/native/README.md`：标题、目录说明、补丁清单（删除 `rime-no-logging-android.h` 条目、新增日志路由说明）、依赖版本表（librime 1.19.2、`ENABLE_LOGGING=ON`）、踩坑记录补充（StringTable 8 字节对齐、Boost find_package、OpenCC/Yaml 版本若升级）
- `ime-native/native/src/whale_jni.cpp:35-36` 注释与 `traits.distribution_version`
- `ime-native/native/CMakeLists.txt:1` 注释
- `ime-native/README.md:92-93`（旧文档说「librime 只改 1 处 no_logging」，已明显过期）、`:105`
- `AGENTS.md:8`、`README.md:12,118,299`、`privacy-policy.md:135`、`ime-ui/src/main/res/raw/privacypolicy.json`（对应文案一并改，避免法务声明版本不一致）
- `docs/engine-upgrade-implementation.md` 追加「1.17.0 → 1.19.2」一节（实施记录、踩坑、数据兼容结论）
- 提交规范：本仓库按现有提交风格（中文摘要 + 说明），不要把 `native-build/`、`prebuilt/` 纳入 git（均在 .gitignore）；只提交脚本/补丁/文档/`jniLibs/libwhaleime.so`（按仓库现有跟踪情况确认）与 handoff 文档（`git add -f`）

---

## 4. 依赖升级判定规则（若纯上游编译失败）

按以下顺序逐个验证，**一次只动一个依赖**：

| 依赖 | 当前 | 上游 1.19.2 基准 | 处理规则 |
|---|---|---|---|
| CMake | SDK 3.31.6 | ≥3.25 | 满足，无需动 |
| Boost | 1.86.0 | ≥1.83，CI 用新版本 | 先保留 1.86；若 `find_package` 失败，用 SDK 自带 FindBoost 的 `BOOST_INCLUDEDIR/BOOST_LIBRARYDIR` 预设（现有脚本已传）排错；CMake 4.x 才需升 Boost ≥1.87 走 CONFIG 或提供最小 `BoostConfig.cmake` |
| OpenCC | 1.1.9 | 1.4.2 | 1.19.2 把 simplifier 里的 OpenCC 封装拆成 `gear/opencc.{h,cc}`，若编译报 API/头文件缺失，升到 1.4.2（需同步 `fetch-sources.ps1`、`build-deps.ps1` 的目录名与 CMake 参数；`USE_SYSTEM_MARISA=ON` 等既有坑继续沿用） |
| yaml-cpp | 0.8.0 | 0.9.0 | 先保留；报错再升 0.9.0，同时核对 `FindYamlCpp` 变量（`YamlCpp_NEW_API` 仍在） |
| leveldb | 1.23 | 新提交 9527d75 | 先保留；报 API 错误再升，CMake 选项 `LEVELDB_*` 不变 |
| marisa-trie | 0.3.1 | 0.3.1 | 不动 |
| octagram | master 快照 | master | 见 P3-D |

任何依赖升级都必须同步更新 `fetch-sources.ps1` 的 URL/归档名/目录名、`build-deps.ps1` 的源目录参数，并 `-Clean` 重建该依赖。

---

## 5. 验证命令清单（按顺序执行）

```powershell
# 1) 1.19.2 源码下载（先删旧 librime 目录或改名为 .bak 保留对比）
pwsh -File ime-native/native/scripts/fetch-sources.ps1

# 2) 纯上游 / 打完补丁后分别全量构建 x86_64（含依赖清缓存）
pwsh -File ime-native/native/scripts/build-deps.ps1 -Abi x86_64 -Clean

# 3) 构建 JNI 库并覆盖 jniLibs
pwsh -File ime-native/native/scripts/build-engine.ps1 -Abi x86_64 -SkipDeps

# 4) 宿主工具（部署/语法模型工具）
pwsh -File ime-native/native/scripts/build-deployer.ps1

# 5) 装模拟器验证 → 通过后编 arm64 出最终库
pwsh -File ime-native/native/scripts/build-engine.ps1 -Abi arm64-v8a -SkipDeps
pwsh -File scripts/deploy-apk.ps1

# 6) 单测与 APK 构建
pwsh -File scripts/run-tests.ps1
.\gradlew.bat :app:assembleDebug
```

---

## 6. 风险、回退与工作量

### 风险清单
| 风险 | 影响 | 缓解 |
|---|---|---|
| 旧 `pinyin.table.bin` 的 MARISA 镜像非 8 字节对齐 | 联想词加载失败或崩溃 | `associate_rear` 加 `StringTable::IsAligned` 判断 + 对齐拷贝兜底；实测不通过则用 1.19.2 的 `rime_deployer` 重建 assets 词库（并核对 `t9_pinyin.prism.bin` 同源） |
| `dict_compiler-whale` 移植不准 | 设备端 redeploy 写空表/空 prism，候选全空 | 先读 1.19.2 新 `dict_compiler.cc` 判断上游是否已修；合并后必测开关模糊音/纠错触发 redeploy |
| `table_translator`/`script_translator` 排序逻辑被上游 #1296/新合并逻辑影响 | 候选排序回归（尤其大写缩写词、纠错候选） | 升级前后各跑一次误按/合法语料对比 top1/top5，有回退再调 |
| octagram 快照与 1.19.2 不兼容 | 语法模型编译失败或运行缺失 | 先编后测；必要时 pin commit 或最小本地补丁 |
| 内建日志默认写文件到用户目录或日志量过大 | IO/隐私/卡顿 | 统一用 `set_log_handler` 接管到 logcat；VLOG 默认关闭 |
| 依赖版本连锁升级 | 问题叠加难定位 | 严格遵守第 4 节「一次只动一个」 |
| 用户数据行为变化（用户库自动恢复、dee 过滤、customize_bool 布尔化） | 用户词库/自定义丢失或配置表现变化 | P5 专项回归 + 备份导入导出测试 |

### 回退方案
- 出问题直接切回升级分支的基线：`git switch main`（或 `git revert` 升级提交），旧的 `libwhaleime.so` 已备份在 P0
- 老 `native-build/src/librime-1.17.0` 若保留为 `.bak`，回退时改回目录名并重跑 `build-deps.ps1`
- assets 词库（`ime-native/src/main/assets/rime/build/*.bin`）若被重建过，单独 revert 对应文件即可

### 工作量预估
| 阶段 | 预估 |
|---|---|
| P0 + P1 | 0.5 天（含首次依赖全量编译） |
| P2 日志 | 0.5 天 |
| P3 补丁 rebase | 1–2 天（最大头：`dict_compiler.cc`、`table_translator.cc`、`script_translator.cc`） |
| P4 原生复核 | 0.5 天 |
| P5 回归 | 0.5–1 天（模拟器 + 真机） |
| P6 文档 | 0.5 天 |
| 合计 | 约 3.5–5 天 |

---

## 7. 交接备注（给下一位执行者）

- 方案里所有文件路径、变量名、上游改动幅度都以 2027-01-02 当天查到的 1.19.2 源码/API/CHANGELOG 为准；动手前先核对当前工作区是否已有人在 1.17→1.19 分支上有提交
- 不要一次引 1.18 的新特性（`CandidatePreview`、`commit_raw_input`、双角色键等）——本次目标是**等价升级**，新 API 只保持兼容即可
- `ime-native/README.md:92-93` 和部分脚本注释早就过期（还写「librime 只改 no_logging 一处」），升级时一并以真实补丁清单为准修正
- `docs/pinyin-correction-debugging.md`（C15/C19/C20）与 `docs/pinyin-candidate-ranking.md` 记录了纠错排序的调参依据，rebase `syllabifier/script_translator/poet` 时以这些文档为准做回归，不要随手改默认参数
