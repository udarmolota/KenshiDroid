// KenshiDroidClrHooks: the startup hook of MeitouClient on the stock .NET runtime for Android, started by
// libclrhost (STARTUP_HOOKS, set by KenshiEngine.java). It runs before the game's Main and does what a desktop
// launcher and a desktop Linux would have done for it:
//  - the working directory is MeitouClient's data folder (MEITOU_DATA_DIR, set by ClrActivity): the game keeps
//    its settings file there; the host started it in the folder of its assemblies;
//  - a first run gets a settings file with what a phone needs to differ from the desktop defaults;
//  - Harmony: MonoMod inside it P/Invokes glibc's "libc" (and "libdl.so.2"), which go to librdglibc.so, and it
//    refuses to work on the OS it detects as Android although its Linux arm64 support fits: the detected OS is
//    set to Linux. Both when 0Harmony is loaded, before its first use.
using System;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;

internal static class StartupHook
{
    const string Tag = "KenshiDroid/clrhooks";

    public static void Initialize()
    {
        try
        {
            UseDataFolder();
        }
        catch (Exception e)
        {
            Console.WriteLine(Tag + ": data folder: " + e);
        }

        AppDomain.CurrentDomain.AssemblyLoad += OnAssemblyLoad;
        Console.WriteLine(Tag + ": ready");
    }

    // ---- data folder ----------------------------------------------------------------------------

    static void UseDataFolder()
    {
        string? data = Environment.GetEnvironmentVariable("MEITOU_DATA_DIR");
        if (string.IsNullOrEmpty(data)) return;

        Directory.CreateDirectory(data);
        Directory.SetCurrentDirectory(data);
        SeedUserConfig(data);
    }

    // A first run has no meitou.user.json: one is written with the interface at 160 % (Kenshi's interface is
    // laid out for a monitor; at 100 % its text is too small to read on a phone) and textures one step down
    // (half resolution; the keys are the game's own slider names). The game fills in the rest and owns the
    // file from then on.
    static void SeedUserConfig(string data)
    {
        string file = Path.Combine(data, "meitou.user.json");
        if (File.Exists(file)) return;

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
        Console.WriteLine(Tag + ": first run: wrote " + file);
    }

    // ---- Harmony / MonoMod ----------------------------------------------------------------------

    static nint s_glibc;

    static void OnAssemblyLoad(object? sender, AssemblyLoadEventArgs e)
    {
        if (e.LoadedAssembly.GetName().Name != "0Harmony") return;

        try
        {
            PrepareMonoMod(e.LoadedAssembly);
        }
        catch (Exception ex)
        {
            Console.WriteLine(Tag + ": Harmony will not patch: " + ex);
        }
    }

    static void PrepareMonoMod(Assembly harmony)
    {
        NativeLibrary.SetDllImportResolver(harmony, ResolveGlibc);

        // Run the detection (reading the property does), then answer Linux in place of Android.
        Type detection = harmony.GetType("MonoMod.Utils.PlatformDetection", throwOnError: true)!;
        PropertyInfo os = detection.GetProperty("OS", BindingFlags.Public | BindingFlags.Static)!;
        object? detected = os.GetValue(null);
        FieldInfo field = detection.GetField("os", BindingFlags.NonPublic | BindingFlags.Static)
            ?? throw new MissingFieldException("MonoMod.Utils.PlatformDetection", "os");
        field.SetValue(null, Enum.Parse(field.FieldType, "Linux"));
        Console.WriteLine(Tag + ": MonoMod OS " + detected + " -> " + os.GetValue(null));
    }

    static nint ResolveGlibc(string library, Assembly assembly, DllImportSearchPath? path)
    {
        if (library != "libc" && library != "libc.so.6" && library != "libdl.so.2") return 0;

        if (s_glibc == 0) s_glibc = NativeLibrary.Load("librdglibc.so");
        return s_glibc;
    }
}
