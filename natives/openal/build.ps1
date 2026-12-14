# Builds libopenal.so (arm64-v8a) into natives/out/arm64-v8a.
# OpenAL Soft 1.23.1 at the commit MeitouClient's own macOS build uses (tools/scripts/build-native-macos.sh
# upstream); the version of Silk.NET.OpenAL.Soft.Native 1.23.1. LGPL-2.0-or-later: shipped as a shared library.
# Usage: natives/openal/build.ps1 [-Ndk <path to an NDK>]
param([string]$Ndk)
$ErrorActionPreference = 'Stop'
$tc = & (Join-Path $PSScriptRoot '..\android-toolchain.ps1') -Ndk $Ndk

$rev = 'd3875f333fb6abe2f39d82caca329414871ae53b'
$src = Join-Path $tc.Work 'src\openal-soft'
if (-not (Test-Path (Join-Path $src 'CMakeLists.txt'))) {
    New-Item -ItemType Directory -Force $src | Out-Null
    git -C $src init --quiet
    git -C $src fetch --quiet --depth 1 https://github.com/kcat/openal-soft.git $rev
    if ($LASTEXITCODE -ne 0) { throw 'fetching OpenAL Soft failed' }
    git -C $src -c advice.detachedHead=false checkout --quiet FETCH_HEAD
}

$build = Join-Path $tc.Work 'openal-arm64'
& $tc.CMake -S $src -B $build @($tc.Args) '-DCMAKE_POLICY_VERSION_MINIMUM=3.5' -DALSOFT_UTILS=OFF -DALSOFT_EXAMPLES=OFF `
    -DALSOFT_TESTS=OFF -DALSOFT_INSTALL=OFF -DALSOFT_EMBED_HRTF_DATA=ON
if ($LASTEXITCODE -ne 0) { throw 'configuring OpenAL Soft failed' }
& $tc.CMake --build $build
if ($LASTEXITCODE -ne 0) { throw 'building OpenAL Soft failed' }

New-Item -ItemType Directory -Force $tc.Out | Out-Null
$lib = Join-Path $tc.Out 'libopenal.so'
Copy-Item (Join-Path $build 'libopenal.so') $lib -Force
& $tc.Strip --strip-unneeded $lib
"{0}  {1} bytes" -f (Split-Path $lib -Leaf), (Get-Item $lib).Length
