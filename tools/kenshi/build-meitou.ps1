# Builds what the app needs from outside Gradle and puts it where Gradle picks it up:
#   - MeitouClient's assemblies (meitou/, Release)       -> app/src/dotnet/assets/dotnet/meitou/
#   - the startup hook (tools/kenshi/clrhooks)           -> app/src/dotnet/assets/dotnet/kenshihooks/
#   - native libraries (natives/out, built by natives/*/build.ps1, and FreeType from FreeTypeSharp's
#     Android package)                                    -> app/src/main/jniLibs/arm64-v8a/
# All three targets are build outputs and are not committed. Run it again after changing meitou/ or the hook.
# Needs the .NET 11 SDK. Usage: tools/kenshi/build-meitou.ps1 [-Dotnet <path to dotnet.exe>]
param([string]$Dotnet = $(if (Get-Command dotnet -ErrorAction SilentlyContinue) { 'dotnet' } else { 'C:\Program Files\dotnet\dotnet.exe' }))
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$assets = Join-Path $root 'app\src\dotnet\assets\dotnet'
$work = Join-Path $root 'app\build\kenshi'

# MeitouClient: published without an app host or a runtime identifier (plain IL, the runtime is the app's).
# The commit goes into the assembly: a multiplayer server refuses a client whose tag and commit differ from its own,
# and the .revision file a plain build writes is not among the files copied below. Seven digits, as in a shallow clone.
$commit = & git -C (Join-Path $root 'meitou') rev-parse --short=7 HEAD
if ($LASTEXITCODE -ne 0 -or -not $commit) { throw 'cannot read the commit of meitou/' }
$publish = Join-Path $work 'publish'
if (Test-Path $publish) { Remove-Item -Recurse -Force $publish }
& $Dotnet publish (Join-Path $root 'meitou\src\Meitou.Game\Meitou.Game.csproj') -c Release -o $publish -p:UseAppHost=false "-p:BuildGitCommit=$commit" -nologo -v:m
if ($LASTEXITCODE -ne 0) { throw 'publishing MeitouClient failed' }
$meitou = Join-Path $assets 'meitou'
if (Test-Path $meitou) { Remove-Item -Recurse -Force $meitou }
New-Item -ItemType Directory -Force $meitou | Out-Null
Copy-Item (Join-Path $publish '*.dll') $meitou
"MeitouClient: {0} assemblies" -f (Get-ChildItem $meitou -Filter *.dll).Count

# The startup hook.
$hooks = Join-Path $assets 'kenshihooks'
if (Test-Path $hooks) { Remove-Item -Recurse -Force $hooks }
New-Item -ItemType Directory -Force $hooks | Out-Null
& $Dotnet build (Join-Path $PSScriptRoot 'clrhooks\KenshiDroidClrHooks.csproj') -c Release -o (Join-Path $work 'hooks') -nologo -v:m
if ($LASTEXITCODE -ne 0) { throw 'building the startup hook failed' }
Copy-Item (Join-Path $work 'hooks\KenshiDroidClrHooks.dll') $hooks
'startup hook: KenshiDroidClrHooks.dll'

# Native libraries.
$jni = Join-Path $root 'app\src\main\jniLibs\arm64-v8a'
New-Item -ItemType Directory -Force $jni | Out-Null
foreach ($lib in 'libshaderc_shared.so', 'libopenal.so') {
    $built = Join-Path $root "natives\out\arm64-v8a\$lib"
    if (-not (Test-Path $built)) { throw "$lib is not built: run natives/shaderc/build.ps1 and natives/openal/build.ps1" }
    Copy-Item $built $jni -Force
}
# FreeType: FreeTypeSharp (a dependency of MeitouClient, restored by the publish above) carries it for Android.
$aar = Get-ChildItem (Join-Path $env:USERPROFILE '.nuget\packages\freetypesharp') -Recurse -Filter FreeTypeSharp.aar | Select-Object -First 1
if (-not $aar) { throw 'FreeTypeSharp.aar is not in the NuGet cache' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($aar.FullName)
try {
    $entry = $zip.GetEntry('jni/arm64-v8a/libfreetype.so')
    if (-not $entry) { throw 'no arm64 libfreetype.so in FreeTypeSharp.aar' }
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $jni 'libfreetype.so'), $true)
} finally { $zip.Dispose() }
Get-ChildItem $jni -Filter *.so | ForEach-Object { "{0}  {1} bytes" -f $_.Name, $_.Length }
