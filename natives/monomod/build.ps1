# Builds libkdlc.so and libkdexhelper.so (arm64-v8a) into natives/out/arm64-v8a with the NDK's clang.
# Usage: natives/monomod/build.ps1 [-Ndk <path to an NDK>]
param(
    [string]$Ndk = $(if ($env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME } else {
        (Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\ndk" -Directory | Sort-Object Name | Select-Object -Last 1).FullName })
)
$ErrorActionPreference = 'Stop'
$clang = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
if (-not (Test-Path $clang)) { throw "clang not found under the NDK at $Ndk" }
$src = $PSScriptRoot
$out = Join-Path $PSScriptRoot '..\out\arm64-v8a'
New-Item -ItemType Directory -Force $out | Out-Null

# API 29 is the app's minimum; 16 KB pages for Android 15+ devices.
$common = @('--target=aarch64-linux-android29', '-shared', '-fPIC', '-O2', '-Wall', '-Wextra',
            '-Wl,-z,max-page-size=16384', '-Wl,--build-id=none')

& $clang @common -o (Join-Path $out 'libkdlc.so') (Join-Path $src 'kdlc.c') -llog -ldl
if ($LASTEXITCODE -ne 0) { throw 'libkdlc.so failed to build' }

# The unwinder (_Unwind_*) comes from the NDK's static libunwind, linked in by the clang driver.
& $clang @common -o (Join-Path $out 'libkdexhelper.so') (Join-Path $src 'exhelper.c') (Join-Path $src 'exhelper_arm64.S')
if ($LASTEXITCODE -ne 0) { throw 'libkdexhelper.so failed to build' }

Get-ChildItem $out -Filter 'libkd*.so' | ForEach-Object { "{0}  {1} bytes" -f $_.Name, $_.Length }
