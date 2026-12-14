using System;
using System.IO;
using System.Reflection;

namespace KenshiDroid.Spike;

/// <summary>
/// Makes MonoMod (the detour engine merged into Harmony's <c>0Harmony.dll</c>) work on Android, where it has Linux arm64 support
/// that three things keep it from reaching (PLAN.md, "Step 2 follow-up"):
/// <list type="bullet">
/// <item>its platform detection reports Android (<c>/data</c> and <c>/system/build.prop</c> exist) and then throws:
/// the detected OS is set to Linux here;</item>
/// <item>it P/Invokes <c>"libc"</c> with glibc's ABI: the app references a copy of <c>0Harmony.dll</c> whose imports name
/// <c>"kdlc"</c>, our shim <c>libkdlc.so</c> (android/build/HarmonyAndroid.targets, natives/monomod). A DllImport resolver
/// cannot do this: the .NET for Android host binds P/Invokes by library name before resolvers run;</item>
/// <item>it drops its glibc exception helper into <c>/tmp</c>: the drop folder becomes one of ours, where the shim's
/// <c>mkstemp</c> swaps the file for <c>libkdexhelper.so</c>.</item>
/// </list>
/// Must run before Harmony is first used.
/// </summary>
static class MonoModAndroid
{
    /// <param name="dropFolder">A folder of the app's own where files can be created and linked (internal storage, not the SD card:
    /// symbolic links are not allowed on external storage).</param>
    public static string Install(string dropFolder)
    {
        var harmony = typeof(HarmonyLib.Harmony).Assembly;

        // The helper is dropped where mkstemp works (MonoMod's Switches reads AppContext data "MonoMod.<switch>").
        Directory.CreateDirectory(dropFolder);
        AppContext.SetData("MonoMod.HelperDropPath", dropFolder);

        // Run the detection (reading the property does), then answer Linux in place of Android.
        var detection = harmony.GetType("MonoMod.Utils.PlatformDetection", throwOnError: true)!;
        var osProperty = detection.GetProperty("OS", BindingFlags.Public | BindingFlags.Static)!;
        object? detected = osProperty.GetValue(null);
        var os = detection.GetField("os", BindingFlags.NonPublic | BindingFlags.Static)
            ?? throw new MissingFieldException("MonoMod.Utils.PlatformDetection", "os");
        os.SetValue(null, Enum.Parse(os.FieldType, "Linux"));
        object? arch = detection.GetProperty("Architecture", BindingFlags.Public | BindingFlags.Static)!.GetValue(null);
        return $"MonoMod OS {detected} -> {osProperty.GetValue(null)}, architecture {arch}, helper drop folder {dropFolder}";
    }
}
