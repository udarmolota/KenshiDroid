using System;
using System.IO;
using System.Linq;
using System.Reflection;
using Android.App;
using Android.Content.PM;
using Android.Util;
using KenshiDroid.Windowing;
using Silk.NET.Windowing.Sdl.Android;

// MonoMod's exception helper is loaded through a link to libkdexhelper.so (natives/monomod), so the native libraries must exist as
// files on the device, not only inside the APK.
[assembly: Application(ExtractNativeLibs = true, Label = "KenshiDroid", Icon = "@mipmap/ic_launcher")]

namespace KenshiDroid;

/// <summary>
/// The one activity: Silk.NET's SDL activity, whose <see cref="OnRun"/> is called on SDL's own thread once the surface exists.
/// It points MeitouClient at the player's Kenshi files and at a data folder, and then calls the game's entry point as the desktop
/// launcher would. When the game returns the process ends: the game keeps static state and cannot start twice in one process.
/// <code>
/// Kenshi/      the player's copy: data/, kenshi_x64.exe, locale/, mods/   (KENSHI_PATH)
///              looked for in the app's internal files folder (/data/user/0/com.kenshidroid/files), then the external one
///              (/sdcard/Android/data/com.kenshidroid/files). Files pushed with adb into the external folder belong to the
///              shell user and the app is denied access to them (seen on Android 17), hence internal first.
/// Meitou/      saves, caches, settings; the working directory; external folder   (MEITOU_DATA_DIR)
/// args.txt     optional: extra command-line options for the game, one per line; internal folder, then external
/// </code>
/// </summary>
[Activity(Label = "KenshiDroid", MainLauncher = true, ScreenOrientation = ScreenOrientation.SensorLandscape,
    ConfigurationChanges = (ConfigChanges)ConfigChangesFlags)]
public sealed class MainActivity : SilkActivity
{
    const string Tag = "KenshiDroid";

    protected override void OnCreate(Android.OS.Bundle? savedInstanceState)
    {
        base.OnCreate(savedInstanceState);
        AttachControls();
    }

    protected override void OnPause()
    {
        CallOverlay("releaseAll", "()V");
        base.OnPause();
    }

    /// <summary>
    /// The on-screen controls (java/com/kenshidroid/controls) go above SDL's surface. They are plain Java with no binding, so they
    /// are called by name.
    /// </summary>
    void AttachControls() => CallOverlay("attach", "(Landroid/app/Activity;)V", new Android.Runtime.JValue(this));

    static void CallOverlay(string method, string signature, params Android.Runtime.JValue[] args)
    {
        try
        {
            nint overlay = Android.Runtime.JNIEnv.FindClass("com/kenshidroid/controls/GameOverlay");
            nint id = Android.Runtime.JNIEnv.GetStaticMethodID(overlay, method, signature);
            Android.Runtime.JNIEnv.CallStaticVoidMethod(overlay, id, args);
        }
        catch (Exception e)
        {
            // The game is playable without the overlay (the bare screen is still SDL's touch-as-mouse).
            Log.Error(Tag, $"on-screen controls: {method} failed: {e}");
        }
    }

    protected override void OnRun()
    {
        int exitCode = 1;
        try
        {
            exitCode = RunGame();
        }
        catch (Exception e)
        {
            // TargetInvocationException wraps whatever the game threw: log the cause in full.
            Log.Error(Tag, $"the game ended with an exception: {(e as TargetInvocationException)?.InnerException ?? e}");
        }

        // Not Finish(): Android would keep the process, and the next start would meet the game's and Silk.NET's used statics.
        Log.Info(Tag, $"exiting with code {exitCode}");
        Java.Lang.JavaSystem.Exit(exitCode);
    }

    int RunGame()
    {
        string external = GetExternalFilesDir(null)?.AbsolutePath
            ?? throw new InvalidOperationException("the app has no external files folder");
        string @internal = FilesDir!.AbsolutePath;

        string? kenshi = new[] { Path.Combine(@internal, "Kenshi"), Path.Combine(external, "Kenshi") }.FirstOrDefault(IsKenshi);
        if (kenshi is null)
        {
            // Without this the game asks for the folder on a console, which Android does not have.
            Log.Error(Tag, $"no readable Kenshi copy (data/gamedata.base) in {@internal}/Kenshi or {external}/Kenshi");
            return 1;
        }

        string data = Path.Combine(external, "Meitou");
        Directory.CreateDirectory(data);

        // The game looks these up as on desktop (docs/launch-options.md upstream); its settings file lives in the working directory.
        Environment.SetEnvironmentVariable("KENSHI_PATH", kenshi);
        Environment.SetEnvironmentVariable("MEITOU_DATA_DIR", data);
        Directory.SetCurrentDirectory(data);
        SeedUserConfig(data);

        string? argsFile = new[] { Path.Combine(@internal, "args.txt"), Path.Combine(external, "args.txt") }.FirstOrDefault(File.Exists);
        string[] args = argsFile is null
            ? []
            : File.ReadAllLines(argsFile).Select(line => line.Trim()).Where(line => line.Length > 0 && line[0] != '#').ToArray();
        Log.Info(Tag, $"KENSHI_PATH={kenshi} MEITOU_DATA_DIR={data} args=[{string.Join(' ', args)}]");

        // Harmony must find a working MonoMod before the game's mod loader touches it; internal storage for the helper drop.
        Log.Info(Tag, MonoModAndroid.Install(Path.Combine(@internal, "monomod")));
        AndroidWindowPlatform.Register();

        // MeitouClient is an executable project; its Main is not public.
        var entry = Assembly.Load("MeitouClient").EntryPoint
            ?? throw new InvalidOperationException("MeitouClient has no entry point");
        object? exit = entry.Invoke(null, [args]);
        Log.Info(Tag, $"the game returned {exit}");
        return exit as int? ?? 0;
    }

    /// <summary>
    /// A first run has no <c>meitou.user.json</c> (the game's settings file, in its working directory): one is written with what a
    /// phone needs to differ from the desktop defaults. The game fills in every other setting itself and owns the file from then on.
    /// Interface scale 160 %: Kenshi's interface is laid out for a monitor, and at 100 % its text is too small to read on a phone
    /// (the game's range is 50 to 200 %, Options &gt; Interface).
    /// Textures one step down (half resolution): the full-size ones are made for desktop video memory. Not used on a run with
    /// <c>--low-end</c>, which sets its own texture quality.
    /// </summary>
    static void SeedUserConfig(string data)
    {
        string file = Path.Combine(data, "meitou.user.json");
        if (File.Exists(file)) return;

        // The keys of "graphics" are the game's own slider names (WorldFrame.*TextureQualitySlider): 0 is full resolution,
        // each step drops one mip level, so 1 is half the size on each side and a quarter of the memory.
        const string Config = """
            {
              "interfaceScale": 1.6,
              "graphics": {
                "Character texture quality": 1,
                "Terrain texture quality": 1,
                "Object & foliage texture quality": 1
              }
            }

            """;
        File.WriteAllText(file, Config);
        Log.Info(Tag, $"first run: wrote {file} (interface scale 160 %, textures one step down)");
    }

    /// <summary>
    /// The game's own test for an install (<c>GameInstall.IsValid</c>), which also fails when the files exist but cannot be read.
    /// </summary>
    static bool IsKenshi(string root)
    {
        try
        {
            return Directory.Exists(Path.Combine(root, "data")) && File.Exists(Path.Combine(root, "data", "gamedata.base"));
        }
        catch (Exception)
        {
            return false;
        }
    }
}
