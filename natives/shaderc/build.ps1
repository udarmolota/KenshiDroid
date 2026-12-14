# Builds libshaderc_shared.so (arm64-v8a) into natives/out/arm64-v8a.
# shaderc v2024.0 with the dependencies its DEPS file pins: the version inside Silk.NET.Shaderc.Native 2.23.0
# (glslang 14.1.0), which MeitouClient's shaders and shader cache are tested against. Apache-2.0 / BSD-3-Clause.
# Usage: natives/shaderc/build.ps1 [-Ndk <path to an NDK>]
param([string]$Ndk)
$ErrorActionPreference = 'Stop'
$tc = & (Join-Path $PSScriptRoot '..\android-toolchain.ps1') -Ndk $Ndk

$src = Join-Path $tc.Work 'src\shaderc'
if (-not (Test-Path (Join-Path $src 'CMakeLists.txt'))) {
    git clone --quiet --depth 1 --branch v2024.0 https://github.com/google/shaderc.git $src
    if ($LASTEXITCODE -ne 0) { throw 'cloning shaderc failed' }
}

# Only what a build without tests needs (DEPS of v2024.0).
$deps = @(
    @{ Path = 'third_party\glslang';       Url = 'https://github.com/KhronosGroup/glslang.git';       Rev = 'd73712b8f6c9047b09e99614e20d456d5ada2390' },
    @{ Path = 'third_party\spirv-headers'; Url = 'https://github.com/KhronosGroup/SPIRV-Headers.git'; Rev = '8b246ff75c6615ba4532fe4fde20f1be090c3764' },
    @{ Path = 'third_party\spirv-tools';   Url = 'https://github.com/KhronosGroup/SPIRV-Tools.git';   Rev = '04896c462d9f3f504c99a4698605b6524af813c1' }
)
foreach ($dep in $deps) {
    $dir = Join-Path $src $dep.Path
    if (Test-Path (Join-Path $dir 'CMakeLists.txt')) { continue }
    New-Item -ItemType Directory -Force $dir | Out-Null
    git -C $dir init --quiet
    git -C $dir fetch --quiet --depth 1 $dep.Url $dep.Rev
    if ($LASTEXITCODE -ne 0) { throw "fetching $($dep.Url) failed" }
    git -C $dir -c advice.detachedHead=false checkout --quiet FETCH_HEAD
}

$build = Join-Path $tc.Work 'shaderc-arm64'
& $tc.CMake -S $src -B $build @($tc.Args) -DSHADERC_SKIP_TESTS=ON -DSHADERC_SKIP_EXAMPLES=ON `
    -DSHADERC_SKIP_COPYRIGHT_CHECK=ON -DSHADERC_SKIP_INSTALL=ON -DSPIRV_SKIP_EXECUTABLES=ON `
    -DENABLE_GLSLANG_BINARIES=OFF -DSPIRV_WERROR=OFF
if ($LASTEXITCODE -ne 0) { throw 'configuring shaderc failed' }
& $tc.CMake --build $build --target shaderc_shared
if ($LASTEXITCODE -ne 0) { throw 'building shaderc failed' }

New-Item -ItemType Directory -Force $tc.Out | Out-Null
$lib = Join-Path $tc.Out 'libshaderc_shared.so'
Copy-Item (Join-Path $build 'libshaderc\libshaderc_shared.so') $lib -Force
& $tc.Strip --strip-unneeded $lib
"{0}  {1} bytes" -f (Split-Path $lib -Leaf), (Get-Item $lib).Length
