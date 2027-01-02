# 把受版本管理的 librime 源码补丁与插件覆盖进 fetch 出来的源码树。
# librime 源码树在 native-build/（gitignore、每次 fetch 重建），所以任何源码改动
# 必须以补丁文件形式放在 scripts/ 里、由构建脚本覆盖。
#
# 当前补丁清单（ime-native/native/README.md 的补丁说明要与这里同步）：
#   1. rime-corrector-whale.cc         -> src/rime/dict/corrector.cc
#        （邻键表补全上下排斜向邻键 + 14 键大写键位；默认使用已部署 Script 目录上的
#        有界加权 Damerau-Levenshtein DP 扫描：替换(1)/插入(漏打,1)/删除(多打,1)/换位(2)，
#        只返回 distance>0 的结果；尾部删除剪枝（2026-12-27）：同一拼写若只消费前 m 个
#        按键就能以更小编辑距离命中，不再产出更长跨度 —— 修复 kang 吃进下一个音节首字母
#        （jiankanglei 选肩扛后剩 ei）；CORR_ALGO=legacy 仅供测试台回退旧 BFS，
#        目录配置失败不会静默回退）
#   2. rime-syllabifier-whale.cc       -> src/rime/algo/syllabifier.cc
#        （纠错五连修：阈值 5→2 / 惩罚按编辑距离缩放 / 补全改从精确前沿生长，不再被纠错
#        边禁用 / 同段同音节的拼写属性整条取优，纠错边不再被简拼边洗成精确边；撞车时输掉
#        的纠错解释在裁剪后以纠错边补回，简拼与纠错都留得住 / 每段纠错音节限流到 5 条
#        （按误按距离分档，每档 4 条；每起点总计 16 条）；CORR_MAX_SYLLABLES /
#        CORR_MAX_PER_START / CORR_MAX_PER_DISTANCE 覆盖默认值，CORR_STATS=1 打点；
#        纠错边的终点顶点不参与「按拼写类型裁剪」；保留 1.19.2 的 canonicalizer /
#        std::string_view / 分隔符消费等上游改动）
#   3. rime-script-translator-whale.cc -> src/rime/gear/script_translator.cc
#        （纠错候选 comment 末尾追加 "?"；排序主键「可信覆盖 cover = 解释到的字节数 −
#        误按键数」+ 路径代价 probe_path；桶内「原样优先」（deferred / TakeExactEntry，
#        区分 abbrev_input_ / hanging_tail_ / single_syllable_）；简拼串满覆盖桶
#        RerankAbbrevSlot 按「权重 − 拼写长度偏差」重排（Slot::fixed_cover）；
#        短输入纠错提前 HoistCorrections（≤4 字节、按音节分组、上限 8）；纠错展示上限
#        4→8（CORR_DISPLAY_LIMIT 可覆盖）；改键候选标 type=correction；组句 vs 整词
#        cover 打平时整词优先（segmentation_prior 除外）；九键/14 键切分先验
#        translator/segmentation_prior + 句首 n-gram 打分（绕开 octagram 句首
#        context.empty() 返回常数）；preedit 按用户实际按键的精确切分呈现
#        （FaithfulSplit/MeasureExactBytes）；BuildActiveScript +
#        NearSearchCorrector::Configure；ScriptTranslation 累计误按预算过滤；
#        保留 1.19.2 的 canonicalizer / std::string_view 等上游改动）
#   4. rime-spelling-whale.h           -> src/rime/algo/spelling.h
#        （SpellingProperties 增加运行时字段 correction_distance = 纠错边的误按键数，
#        供候选排序按「改了几个键」而不是「改写了几个字节」扣分；不参与 prism 序列化）
#   5. rime-corrector-whale.h          -> src/rime/dict/corrector.h
#        （Corrections 的键从「音节」改成「音节 + 消耗跨度」；Correction 另带
#        spelling_id/syllable_id/spelling_length/spelling_type/prior；
#        NearSearchCorrector::Configure(script, prism, table)）
#   6. rime-table-translator-whale.cc  -> src/rime/gear/table_translator.cc
#        （LazyTableTranslation 大小写兜底：原码整词查不到时依次用全大写、全小写再查一遍，
#        GPU/USB/PDF/HTTP 这类按大写存的缩写词才能被 gpu/usb 敲出来，反向也成立；单键
#        输入不走兜底，且中文方案单键只解释成拼音前缀 —— 整词命中词条整条丢掉
#        （DropWholeWordTranslation）；整串原样命中英文词条固定 quality 1.95）
#   7. rime-vocabulary-whale.h         -> src/rime/dict/vocabulary.h
#        （DictEntry 末尾增加运行时 correction_distance，不参与 table/userdb 序列化）
#   8. rime-poet-whale.h               -> src/rime/gear/poet.h
#        （Poet 每实例保存整条路径累计误按预算与统计）
#   9. rime-poet-whale.cc              -> src/rime/gear/poet.cc
#        （两个组句入口都执行累计误按预算（默认 3，与 script_translator 一致）；
#        Beam 以末词 + 累计误按数区分状态；无 grammar 但预算有限时也走 BeamSearch；
#        CORR_STATS 统计）
#  10. rime-dict-compiler-whale.cc     -> src/rime/dict/dict_compiler.cc
#        （部署链修复：本项目的 assets 只有预编译 *.table.bin / *.prism.bin，没有词库源，
#        reverse.bin 缺失/过期时上游无条件置 rebuild_table，BuildTable 会拿空词表写出
#        空表（62MB -> 3.5KB）覆盖共享预编译表 → 候选全空；改为没有词库源时不重建词表，
#        沿用预编译 table。prism 重建的音节表兜底 1.19.2 上游 BuildPrism 已自带，
#        不再需要额外补丁）
#
# 插件：
#  11. native-build/src/librime-octagram -> plugins/librime-octagram（八股文语法模型，
#      源码由 fetch-sources.ps1 下载；plugins/ 目录为空时 CMake 不收，这里装进去后
#      BUILD_MERGED_PLUGINS 会把它并进 librime，模块自动进 kDefaultModules）

param(
  [Parameter(Mandatory = $true)][string]$SrcRoot,
  # install 目录里的头文件副本也要覆盖，否则 include 优先级会吃掉源码树的改动
  [string]$InstallDir,
  # 只装 octagram 插件、跳过全部鲸鱼补丁（用于验证纯上游 1.19.2 能否编过）
  [switch]$NoPatch
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'rime-version.ps1')

$RimeSrc = Join-Path $SrcRoot $RimeDirName

$patched = @()

if (-not $NoPatch) {
  # 补丁文件 → 源码树相对路径；Install 表示头文件还要同步到 install/<abi>/include
  $patches = @(
    @{ Src = 'rime-corrector-whale.cc'; Dst = 'src/rime/dict/corrector.cc'; Install = $false },
    @{ Src = 'rime-syllabifier-whale.cc'; Dst = 'src/rime/algo/syllabifier.cc'; Install = $false },
    @{ Src = 'rime-script-translator-whale.cc'; Dst = 'src/rime/gear/script_translator.cc'; Install = $false },
    @{ Src = 'rime-table-translator-whale.cc'; Dst = 'src/rime/gear/table_translator.cc'; Install = $false },
    @{ Src = 'rime-poet-whale.cc'; Dst = 'src/rime/gear/poet.cc'; Install = $false },
    @{ Src = 'rime-dict-compiler-whale.cc'; Dst = 'src/rime/dict/dict_compiler.cc'; Install = $false },
    @{ Src = 'rime-spelling-whale.h'; Dst = 'src/rime/algo/spelling.h'; Install = $true },
    @{ Src = 'rime-corrector-whale.h'; Dst = 'src/rime/dict/corrector.h'; Install = $true },
    @{ Src = 'rime-vocabulary-whale.h'; Dst = 'src/rime/dict/vocabulary.h'; Install = $true },
    @{ Src = 'rime-poet-whale.h'; Dst = 'src/rime/gear/poet.h'; Install = $true }
  )

  foreach ($p in $patches) {
    $src = Join-Path $PSScriptRoot $p.Src
    if (-not (Test-Path $src)) { throw "缺少补丁文件: $src" }
    $dst = Join-Path $RimeSrc ($p.Dst -replace '/', '\')
    if (-not (Test-Path (Split-Path -Parent $dst))) {
      throw "librime 源码树不完整，缺少目标目录: $(Split-Path -Parent $dst)"
    }
    Copy-Item $src $dst -Force
    $patched += $dst
    if ($p.Install -and $InstallDir) {
      $installed = Join-Path $InstallDir (($p.Dst -replace '^src/', 'include/') -replace '/', '\')
      if (Test-Path $installed) {
        Copy-Item $src $installed -Force
        $patched += $installed
      }
    }
  }

  # 刷新被覆盖文件的 mtime：Copy-Item 会保留源文件的修改时间，补丁文件比上次的
  # 目标文件时间戳更早时 ninja 会判定「无需重编」，改了半天等于白改（踩过）。
  foreach ($f in $patched) {
    if (Test-Path $f) { (Get-Item $f).LastWriteTime = Get-Date }
  }
}

# ---------------------------------------------------------------- octagram 插件
$octagramSrc = Join-Path $SrcRoot 'librime-octagram'

$octagramDst = Join-Path $RimeSrc 'plugins\librime-octagram'
if (Test-Path $octagramSrc) {
  if (Test-Path $octagramDst) { Remove-Item -Recurse -Force $octagramDst }
  Copy-Item -Recurse $octagramSrc $octagramDst
  # 工具（build_grammar）一并编出来，供 .gram 预编译用
} else {
  Write-Warning 'librime-octagram 源码不存在（fetch-sources.ps1），跳过语法插件'
}
