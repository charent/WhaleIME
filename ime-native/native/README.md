# 原生层构建说明（librime 1.19.2）

联想词、九宫格点选等原先在作者私有 fork 里的能力，这里全部用上游公开接口重建。

- **鲸鱼定制补丁整文件覆盖**：`apply-rime-patches.ps1` 把 `scripts/rime-*-whale.{cc,h}`
  复制进 `librime-1.19.2/src/rime/...`（头文件同时覆盖 `install/<abi>/include/...` 并刷新
  mtime），再安装 `librime-octagram` 插件。覆盖清单与每处改动说明见脚本顶部注释；
  传 `-NoPatch` 时跳过全部鲸鱼覆盖、只装 octagram（用于对照纯上游 1.19.2）。
- **日志**：上游 1.19.2 自带日志门面（`ENABLE_LOGGING=ON`），`whale_jni.cpp` 在
  `startupRime` 里通过公开 API `set_log_handler` 把 librime 日志接管到 logcat
  （tag: `librime`），避免内建 sink 往用户目录写 `*.log`；JNI 边界日志仍走 `YLOG`。
- **插件**：`plugins/librime-octagram` 提供八股文语法模型（源码由 `fetch-sources.ps1`
  下载 master 快照，merged 进 librime 后模块自动进 `kDefaultModules`，同时产出
  `build_grammar` 工具）。
- **JNI 桥只依赖公开 C API**：`whale_jni.cpp` 只 include `rime_api.h`，不引用任何内部 C++ 类。
- **JNI 侧唯一仍绑内部 C++ 的地方**：`associate_rear.cpp`（联想词，上游没有 predict 接口），
  文件头列了升级时要复核的三处签名；1.19.2 的 `StringTable` 要求 MARISA 镜像 8 字节对齐，
  这里已对旧 `table.bin` 做对齐拷贝兜底。引擎内部行为由上面那组鲸鱼补丁覆盖。

移植细节见 `docs/engine-upgrade-implementation.md`，方案取舍与迁移记录见
`docs/engine-stock-vs-custom.md`，纠错/排序补丁的调参与回归见
`docs/pinyin-correction-debugging.md`。

## 目录

```
cpp/
├── CMakeLists.txt          JNI 层构建（只有一个目标：libwhaleime.so）
├── src/
│   ├── whale_jni.cpp       16 个 JNI 方法，全部直通 rime_api.h
│   ├── associate_rear.cpp  联想词（Table + StringTable::Predict）——唯一内部依赖
│   ├── associate_rear.h
│   └── utf8.h              UTF-8 ↔ jstring（规避 NewStringUTF 的 4 字节坑）
├── scripts/
│   ├── fetch-sources.ps1      下载 6 个源码包
│   ├── parallel-download.ps1  HTTP Range 多线程下载
│   ├── build-deps.ps1         交叉编译依赖 + librime → prebuilt/<abi>
│   ├── build-engine.ps1       依赖 + JNI → libs/<abi>/libwhaleime.so
│   ├── rime-version.ps1       librime 版本号唯一来源
│   ├── apply-rime-patches.ps1 覆盖鲸鱼补丁（10 个文件）并安装 octagram 插件
│   ├── gen-t9-algebra.py      生成 t9_pinyin.schema.yaml 的九键键码 algebra
│   │                          （音节表变动后重跑；详见下方「九键方案」）
│   └── boost-regex/           boost 1.86 没有 CMake 工程，这里单独编 libboost_regex.a
├── prebuilt/<abi>/         依赖静态库与头文件（gitignore，由脚本生成）
└── native-build/           源码、构建目录、安装目录（gitignore）
```

## JNI 方法与 Kotlin 的分工

`whale_jni.cpp` 里只有两类东西：结构体编组（`RimeContext` / `RimeStatus` / 候选数组）
和 `rime_get_api()` 的直通。所有能表达成普通字符串/数组操作的逻辑都在 Kotlin：

| 能力 | Kotlin 位置 | 用到的公开 API |
|---|---|---|
| 组合串局部替换（九宫格点选 / 拼音点选） | `Rime.replaceKey` | `get_input` + `set_input` |
| 键名 → 键码 | `RimeKeycode` 常量 | —（X11 keysym） |
| 候选分页 / 全量列表 | `Rime.getCandidates` + `RimeEngine.appendNextPage` | `candidate_list_from_index` / `candidate_list_next` |

候选下标统一是**全局下标**（`candidate_list_*` 的顺序），可以直接喂给 `select_candidate`，
不再有「页内偏移」与「全局下标」两套语义。

## 一键构建

```powershell
# 首次：下载源码（boost 141 MB，走多线程）
pwsh -File scripts\fetch-sources.ps1

# 默认一次编两个 64 位 ABI（固定顺序 x86_64 → arm64-v8a），覆盖到 ime-native/src/main/jniLibs/<abi>/
pwsh -File scripts\build-engine.ps1

# 只编其中一个（32 位已移除，传 armeabi-v7a / x86 会直接报错）
pwsh -File scripts\build-engine.ps1 -Abi x86_64
```

`build-engine.ps1` 默认会先跑 `build-deps.ps1`；依赖已编好时加 `-SkipDeps`
（只改 `cpp/src/**` 时用这个，几秒钟出结果）。

模拟器验证流程：先编 `x86_64`（原生加载，不经 ARM 转译）装到模拟器上跑通，
同一次编译产出的 `arm64-v8a` 即可直接上真机，不必再单独编译与验证。

## 九键方案（t9_pinyin）的两处硬约束

九键键盘送进引擎的不是拼音，而是按键代表字母（94328426 → `WGDATGAM`），
而 prism 里存的是音节拼写。两者能对上，全靠 `assets/rime/t9_pinyin.schema.yaml`
的 `speller/algebra`：

- **必须用 `derive`（派生一条新的、保留原拼写），不能用 `xlit`（就地改写）**。
  `xlit` 是双拼的用法，改完只剩键码拼写；九键还要留全拼 —— 候选栏点选具体读音后，
  客户端会用 `Rime.replaceKey()` 把键码段换成小写拼音（`zhe'bu`），prism 里没有全拼
  就查不到音节图，点完拼音直接没候选。
- 单键/前缀靠 `abbrev`（只匹配大写键码），敲 9 才看得到 w/x/y/z 开头的字。
- 规则由 `scripts/gen-t9-algebra.py` 从 `build/pinyin.prism.bin` 的 414 个音节生成
  （221 条 derive 覆盖 221 个键码串）。**词库音节表变动后必须重跑**
  `python scripts/gen-t9-algebra.py --write`，否则新音节没有键码拼写。

`assets/rime/build/t9_pinyin.prism.bin` 必须与当前 `pinyin.table.bin` 同源重建
（prism 头里的 dict checksum 要对得上）。项目里原先那份是 1.11.2 时代遗留产物，
checksum 与当前词库不符：平时能跑，但只要触发一次部署（改版本号/换词库），
librime 就会按 schema 重建 prism —— 而缺少 algebra 的历史 schema 重建出来的只有全拼拼写，
九键输入大写键码**一个候选都不会有**（只剩 echo）。这就是 2026-10-26 那次修复的对象。

另外九键必须开 `grammar: language: zh-hans` + `translator/contextual_suggestions`：
同一串按键能切出完全不同的音节（`94328426` → yi'da'tiao / zhe'bu'hao / xie'bu'hao），
覆盖长度又都是满的，没有 n-gram 时只能比「逐词词频之和」，凑巧成词的生僻长词会压过
常用字词组合。

## 依赖版本与关键参数

| 依赖 | 版本 | 说明 |
|---|---|---|
| librime | 1.19.2 | `BUILD_SHARED_LIBS=OFF` → `librime.a`；`ENABLE_LOGGING=ON`（内建日志门面，Android 写 logcat） |
| marisa-trie | 0.3.1 | CMake 工程，`ENABLE_TOOLS=OFF` |
| yaml-cpp | 0.8.0 | 静态 |
| leveldb | 1.23 | 静态，关测试；snappy/crc32c 自动探测为「无」 |
| OpenCC | 1.1.9 | `USE_SYSTEM_MARISA=ON` 复用 0.3.1，避免重复符号 |
| boost | 1.86.0 | 只有 `boost::regex` 需要编译，其余 header-only |

踩过的坑（都已在脚本里处理）：

1. **boost 1.86 的 tarball 没有 CMakeLists**（官方 CMake 工程自 1.87 才有），
   改为用 `scripts/boost-regex` 直接编 `libs/regex/src/*.cpp`。
2. **1.19.2 的 `find_package(Boost 1.83 REQUIRED)`**：交叉编译时
   `CMAKE_FIND_ROOT_PATH_MODE_INCLUDE=ONLY` 会让 `FindBoost` 忽略 `BOOST_INCLUDEDIR`，
   脚本额外传了 `Boost_INCLUDE_DIR`；CMake 3.25+ 仍自带 `FindBoost.cmake`（CMake 4.x 才需要 Boost 1.87+ CONFIG）。
3. **librime 的 `FindYamlCpp` 用两次 `find_path` 判断 0.5 新 API**，
   交叉编译时必须把 `YamlCpp_LIBRARY` / `YamlCpp_INCLUDE_PATH` / `YamlCpp_NEW_API` 全部预设。
4. **OpenCC 的头是 `.hpp`**（不是 `.h`），且 `opencc_config.h` 在 build 目录里生成。
5. **`rime/key_event.h` 依赖 `<X11/keysym.h>`**，Android 没有；JNI 层只 include `rime_api.h`，
   不会碰到它（键码现在由 Kotlin 的 `RimeKeycode` 提供）。
6. **`$Args` 是 PowerShell 自动变量**，函数参数用这个名字会静默丢参数（早期构建全踩过）。
7. **`rime::make` 不存在**，构造 shared_ptr 用 `rime::New<T>`；
   `rime::Table` 的构造函数收 `rime::path` 而非 `std::string`。
8. **UTF-8 ↔ jstring 一律走 `utf8.h`**：`NewStringUTF` 期望 Modified UTF-8，
   4 字节序列（emoji、CJK 扩展 B）会截断。

## 与 Gradle 的关系

不接 `externalNativeBuild`：`libs/` 下同时存在手写等第三方 `.so`，
两条路径都会产出 `libwhaleime.so`，打包时冲突。
`build-engine.ps1` 直接把产物覆盖到 `libs/<abi>/`，Gradle 侧无需改动。
