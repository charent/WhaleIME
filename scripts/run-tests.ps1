#!/usr/bin/env pwsh
<#
.SYNOPSIS
    跑单元测试（JUnit4 + Truth + Robolectric）。

.DESCRIPTION
    覆盖三个可以纯 JVM/Robolectric 跑的模块：

      :ime-vendor  pinyin4j（真实拼音表）与表达式求值
      :ime-core    编码换算、文本规则、词库索引、偏好/数据库/备份
      :ime-ui      裁剪几何等纯逻辑

    :app 只有 BaseApplication 外壳，不单独跑；:ime-native 是载荷模块，没有 Kotlin 代码。
    引擎（librime/JNI）、Compose 渲染、ImeService 会话仍只能装到真机验证。

.PARAMETER Module
    all（默认）/ vendor / core / ui，只到某个模块时反馈更快。

.PARAMETER Filter
    传给 Gradle 的 --tests 过滤串（类名或方法名通配）。配合 -Module 使用，
    因为 --tests 对每个 test 任务都生效，过滤不到会让任务失败。

.EXAMPLE
    pwsh -File scripts/run-tests.ps1

.EXAMPLE
    pwsh -File scripts/run-tests.ps1 -Module core -Filter "com.whale.ime.engine.schema.*"
#>
[CmdletBinding()]
param(
    [ValidateSet('all', 'vendor', 'core', 'ui')]
    [string]$Module = 'all',
    [string]$Filter
)

$ErrorActionPreference = 'Stop'

$Repo = Split-Path -Parent $PSScriptRoot
$Gradlew = if ($IsWindows) { Join-Path $Repo 'gradlew.bat' } else { Join-Path $Repo 'gradlew' }

if (-not (Test-Path -LiteralPath $Gradlew)) {
    Write-Host "  [FAIL] 找不到 Gradle wrapper: $Gradlew" -ForegroundColor Red
    exit 1
}

$Tasks = switch ($Module) {
    'vendor' { @(':ime-vendor:testDebugUnitTest') }
    'core'   { @(':ime-core:testDebugUnitTest') }
    'ui'     { @(':ime-ui:testDebugUnitTest') }
    default  { @(':ime-vendor:testDebugUnitTest', ':ime-core:testDebugUnitTest', ':ime-ui:testDebugUnitTest') }
}

$GradleArgs = @('--console=plain') + $Tasks
if ($Filter) {
    if ($Module -eq 'all') {
        Write-Host "  [FAIL] -Filter 必须配合 -Module 使用" -ForegroundColor Red
        exit 1
    }
    $GradleArgs += @('--tests', $Filter)
}

Write-Host "`n=== 单元测试 ($Module) ===" -ForegroundColor Cyan
Push-Location $Repo
try {
    & $Gradlew @GradleArgs
    $ExitCode = $LASTEXITCODE
} finally {
    Pop-Location
}

if ($ExitCode -ne 0) {
    Write-Host "`n单元测试失败。报告：" -ForegroundColor Red
    Write-Host "  ime-vendor/build/reports/tests/testDebugUnitTest/index.html"
    Write-Host "  ime-core/build/reports/tests/testDebugUnitTest/index.html"
    Write-Host "  ime-ui/build/reports/tests/testDebugUnitTest/index.html"
    exit $ExitCode
}

Write-Host "`n全部通过。" -ForegroundColor Green
