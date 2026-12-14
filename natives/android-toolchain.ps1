# Shared by the build scripts in natives/: finds the NDK, CMake and Ninja of the local Android SDK and returns the
# CMake arguments for an arm64-v8a build (API 29, static libc++, 16 KB pages for Android 15+).
param([string]$Ndk)
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
if (-not $Ndk) {
    $Ndk = if ($env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME } else {
        (Get-ChildItem "$sdk\ndk" -Directory | Sort-Object Name | Select-Object -Last 1).FullName }
}
$cmakeDir = (Get-ChildItem "$sdk\cmake" -Directory | Sort-Object Name | Select-Object -Last 1).FullName
$toolchain = Join-Path $Ndk 'build\cmake\android.toolchain.cmake'
if (-not (Test-Path $toolchain)) { throw "no Android toolchain file under the NDK at $Ndk" }
[pscustomobject]@{
    Ndk   = $Ndk
    CMake = Join-Path $cmakeDir 'bin\cmake.exe'
    Strip = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe'
    Args  = @('-G', 'Ninja', "-DCMAKE_MAKE_PROGRAM=$(Join-Path $cmakeDir 'bin\ninja.exe')",
              "-DCMAKE_TOOLCHAIN_FILE=$toolchain", '-DANDROID_ABI=arm64-v8a', '-DANDROID_PLATFORM=android-29',
              '-DANDROID_STL=c++_static', '-DCMAKE_BUILD_TYPE=Release',
              '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384')
    Out   = Join-Path $PSScriptRoot 'out\arm64-v8a'
    Work  = Join-Path $PSScriptRoot 'build'
}
