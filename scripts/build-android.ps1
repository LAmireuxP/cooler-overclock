#requires -Version 5.1
<#
.SYNOPSIS
    散热超频（Cooler Overclock）从零构建脚本。

.DESCRIPTION
    仅通过环境变量定位 Android SDK / NDK（零硬编码个人路径）：
      ANDROID_HOME       Android SDK 根目录
      ANDROID_NDK_HOME   Android NDK 根目录

    步骤：
      1. 使用 NDK 的 clang 交叉链接器编译 arm64-v8a 与 armeabi-v7a 的 libb9x_core.so
      2. 将两份 .so 复制到 android/app/src/main/jniLibs/<abi>/
      3. 写入 android/local.properties（sdk.dir 取自 ANDROID_HOME）
      4. 运行 :app:assembleRelease，产物复制到 build/apk/cooler-overclock-v<versionName>.apk
         （版本号自动读取 android/app/build.gradle.kts 的 versionName）

    可选发布签名环境变量（缺省时回退 Android 标准 debug 签名）：
      SIGNING_STORE_FILE / SIGNING_STORE_PASSWORD / SIGNING_KEY_ALIAS / SIGNING_KEY_PASSWORD

.PARAMETER SkipNative
    跳过 Rust 原生库编译，仅使用 jniLibs 中已有的 .so 进行 Gradle 构建。

.PARAMETER SkipTests
    构建前跳过 `cargo test --workspace`（默认执行）。

.EXAMPLE
    $env:ANDROID_HOME = "<你的 Android SDK 目录>"
    $env:ANDROID_NDK_HOME = "<你的 Android NDK 目录>"
    pwsh -File scripts/build-android.ps1
#>
[CmdletBinding()]
param(
    [switch]$SkipNative,
    [switch]$SkipTests,
    [string]$Cargo = "cargo"
)

$ErrorActionPreference = "Stop"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$AndroidDir = Join-Path $RepoRoot "android"
$JniLibsDir = Join-Path $AndroidDir "app\src\main\jniLibs"
$BuildGradleFile = Join-Path $AndroidDir "app\build.gradle.kts"
$BuildGradleText = Get-Content -LiteralPath $BuildGradleFile -Raw
if ($BuildGradleText -notmatch 'versionName\s*=\s*"([^"]+)"') {
    throw "无法从 $BuildGradleFile 解析 versionName。"
}
$AppVersion = $Matches[1]
$OutputApk = Join-Path $RepoRoot "build\apk\cooler-overclock-v$AppVersion.apk"

function Get-RequiredEnv {
    param([Parameter(Mandatory = $true)][string]$Name)
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($value)) {
        throw "环境变量 $Name 未设置。请先设置 ANDROID_HOME 与 ANDROID_NDK_HOME。"
    }
    return $value
}

function Resolve-GradleCommand {
    param([string]$ProjectDir)
    $isWindowsHost = ($env:OS -eq "Windows_NT") -or ($PSVersionTable.PSEdition -eq "Core" -and $IsWindows)
    $wrapperJar = Join-Path $ProjectDir "gradle\wrapper\gradle-wrapper.jar"
    if (Test-Path $wrapperJar) {
        if ($isWindowsHost) {
            return @{ Command = (Join-Path $ProjectDir "gradlew.bat"); Prefix = @() }
        }
        return @{ Command = (Join-Path $ProjectDir "gradlew"); Prefix = @() }
    }
    $gradle = Get-Command "gradle" -ErrorAction SilentlyContinue
    if ($null -eq $gradle) {
        throw "未找到 gradle-wrapper.jar，且 PATH 中没有 gradle。请先执行 `gradle wrapper --gradle-version 9.7.1` 或安装 Gradle 9.7.1。"
    }
    return @{ Command = $gradle.Source; Prefix = @() }
}

$SdkHome = Get-RequiredEnv "ANDROID_HOME"
$NdkHome = Get-RequiredEnv "ANDROID_NDK_HOME"

if (-not (Test-Path -LiteralPath $SdkHome)) { throw "ANDROID_HOME 指向的目录不存在：$SdkHome" }
if (-not (Test-Path -LiteralPath $NdkHome)) { throw "ANDROID_NDK_HOME 指向的目录不存在：$NdkHome" }
if (-not (Test-Path -LiteralPath (Join-Path $AndroidDir "settings.gradle.kts"))) {
    throw "未找到 Android 工程目录：$AndroidDir"
}

# ---------------------------------------------------------------------------
# 1. 编译 Rust 原生核心（两个 ABI）
# ---------------------------------------------------------------------------
if (-not $SkipNative) {
    $isWindowsHost = ($env:OS -eq "Windows_NT") -or ($PSVersionTable.PSEdition -eq "Core" -and $IsWindows)
    $hostTag = if ($isWindowsHost) { "windows-x86_64" } elseif ($IsMacOS) { "darwin-x86_64" } else { "linux-x86_64" }
    $clangSuffix = if ($isWindowsHost) { ".cmd" } else { "" }
    $ndkBin = Join-Path $NdkHome "toolchains\llvm\prebuilt\$hostTag\bin"
    if (-not (Test-Path -LiteralPath $ndkBin)) {
        throw "未在 NDK 中找到 LLVM 工具链目录：$ndkBin"
    }

    $linkerArm64 = Join-Path $ndkBin "aarch64-linux-android26-clang$clangSuffix"
    $linkerArmv7 = Join-Path $ndkBin "armv7a-linux-androideabi26-clang$clangSuffix"
    foreach ($linker in @($linkerArm64, $linkerArmv7)) {
        if (-not (Test-Path -LiteralPath $linker)) {
            throw "未找到 NDK 交叉链接器：$linker"
        }
    }

    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $linkerArm64
    $env:CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER = $linkerArmv7

    $targets = @(
        @{ Triple = "aarch64-linux-android";       Abi = "arm64-v8a" },
        @{ Triple = "armv7-linux-androideabi";     Abi = "armeabi-v7a" }
    )

    foreach ($t in $targets) {
        Write-Host "==> cargo build --release --target $($t.Triple) -p b9x-jni"
        Push-Location $RepoRoot
        try {
            & $Cargo build --release --target $t.Triple -p b9x-jni --locked
            if ($LASTEXITCODE -ne 0) {
                throw "cargo build 失败（target=$($t.Triple)，exit=$LASTEXITCODE）"
            }
        } finally {
            Pop-Location
        }

        $builtSo = Join-Path $RepoRoot "target\$($t.Triple)\release\libb9x_core.so"
        if (-not (Test-Path -LiteralPath $builtSo)) {
            throw "未找到编译产物：$builtSo"
        }
        $destDir = Join-Path $JniLibsDir $t.Abi
        New-Item -ItemType Directory -Force -Path $destDir | Out-Null
        Copy-Item -LiteralPath $builtSo -Destination (Join-Path $destDir "libb9x_core.so") -Force
        Write-Host "    -> android/app/src/main/jniLibs/$($t.Abi)/libb9x_core.so"
    }
}

foreach ($abi in @("arm64-v8a", "armeabi-v7a")) {
    $so = Join-Path $JniLibsDir "$abi\libb9x_core.so"
    if (-not (Test-Path -LiteralPath $so)) {
        throw "缺少原生库：$so（去掉 -SkipNative 重新构建，或先运行 scripts/build-android.ps1）。"
    }
}

# ---------------------------------------------------------------------------
# 2. 可选：运行 Rust 工作区测试
# ---------------------------------------------------------------------------
if (-not $SkipTests) {
    Write-Host "==> cargo test --workspace"
    Push-Location $RepoRoot
    try {
        & $Cargo test --workspace --locked
        if ($LASTEXITCODE -ne 0) {
            throw "cargo test 失败（exit=$LASTEXITCODE）"
        }
    } finally {
        Pop-Location
    }
}

# ---------------------------------------------------------------------------
# 3. 写入 local.properties（sdk.dir 来自 ANDROID_HOME，不进入版本库）
# ---------------------------------------------------------------------------
$sdkForward = $SdkHome -replace "\\", "/"
$localProps = Join-Path $AndroidDir "local.properties"
Set-Content -LiteralPath $localProps -Value "sdk.dir=$sdkForward" -Encoding ASCII
Write-Host "==> android/local.properties（sdk.dir 取自 ANDROID_HOME）"

# ---------------------------------------------------------------------------
# 4. Gradle assembleRelease
# ---------------------------------------------------------------------------
$gradleCmd = Resolve-GradleCommand -ProjectDir $AndroidDir
Write-Host "==> $($gradleCmd.Command) :app:assembleRelease --console=plain"
Push-Location $AndroidDir
try {
    & $gradleCmd.Command @($gradleCmd.Prefix + @(":app:assembleRelease", "--console=plain"))
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle 构建失败（exit=$LASTEXITCODE）"
    }
} finally {
    Pop-Location
}

$builtApk = Join-Path $AndroidDir "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path -LiteralPath $builtApk)) {
    throw "未找到 Release APK：$builtApk"
}
$outDir = Split-Path -Parent $OutputApk
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
Copy-Item -LiteralPath $builtApk -Destination $OutputApk -Force

$hash = (Get-FileHash -LiteralPath $OutputApk -Algorithm SHA256).Hash
Write-Host ""
Write-Host "构建完成：$OutputApk"
Write-Host "SHA-256：$hash"
