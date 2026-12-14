using System;
using System.IO;
using System.Reflection;
using System.Reflection.Emit;
using System.Runtime;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Runtime.Intrinsics;
using System.Runtime.Loader;
using HarmonyLib;

namespace KenshiDroid.Spike;

/// <summary>
/// What MeitouClient needs from the runtime besides Vulkan: a JIT for emitted IL, one <see cref="AssemblyLoadContext"/> per
/// code mod loading an assembly from a file, and Harmony 3 patches (docs/modding.md upstream).
/// </summary>
static class RuntimeChecks
{
    /// <param name="folder">Where the stand-in mod assembly is written (external files folder).</param>
    /// <param name="privateFolder">The app's internal files folder, for MonoMod's helper drop.</param>
    public static bool Run(Report report, string? folder, string privateFolder)
    {
        report.Line($"runtime   {RuntimeInformation.FrameworkDescription} on {RuntimeInformation.RuntimeIdentifier}");
        report.Line($"runtime   corelib {typeof(object).Assembly.GetName().Version}, mono={Type.GetType("Mono.RuntimeStructs") is not null}");
        report.Line($"runtime   dynamic code supported={RuntimeFeature.IsDynamicCodeSupported} compiled={RuntimeFeature.IsDynamicCodeCompiled}");
        report.Line($"runtime   server GC={GCSettings.IsServerGC} latency={GCSettings.LatencyMode} cores={Environment.ProcessorCount}");
        report.Line($"runtime   Vector128 accelerated={Vector128.IsHardwareAccelerated} AdvSimd={System.Runtime.Intrinsics.Arm.AdvSimd.IsSupported}");
        report.Line($"runtime   IsAndroid={OperatingSystem.IsAndroid()} IsLinux={OperatingSystem.IsLinux()} base={AppContext.BaseDirectory}");

        bool ok = true;
        ok &= Check(report, "dynamic method (JIT of emitted IL)", DynamicMethodRuns);
        ok &= Check(report, "assembly from a file in its own AssemblyLoadContext", () => LoadContextLoads(folder));
        ok &= Check(report, "MonoMod set up for Android", () => MonoModAndroid.Install(Path.Combine(privateFolder, "monomod")));
        ok &= Check(report, "Harmony postfix patch", HarmonyPatches);
        ok &= Check(report, "SustainedLowLatency GC mode", LowLatencySets);
        return ok;
    }

    static bool Check(Report report, string name, Func<string> check)
    {
        try
        {
            report.Line($"PASS {name}: {check()}");
            return true;
        }
        catch (Exception e)
        {
            report.Line($"FAIL {name}: {e}");
            return false;
        }
    }

    static string DynamicMethodRuns()
    {
        var method = new DynamicMethod("Add", typeof(int), [typeof(int), typeof(int)]);
        var il = method.GetILGenerator();
        il.Emit(OpCodes.Ldarg_0);
        il.Emit(OpCodes.Ldarg_1);
        il.Emit(OpCodes.Add);
        il.Emit(OpCodes.Ret);
        int sum = method.CreateDelegate<Func<int, int, int>>()(40, 2);
        if (sum != 42) throw new InvalidOperationException($"40 + 2 gave {sum}");
        return "40 + 2 = 42";
    }

    /// <summary>
    /// Writes a small assembly to disk (standing in for a mod's .dll) and loads it the way Meitou's ModLoadContext does.
    /// </summary>
    static string LoadContextLoads(string? folder)
    {
        if (folder is null) throw new InvalidOperationException("no writable folder");
        string path = Path.Combine(folder, "SpikePlugin.dll");

        var builder = new PersistedAssemblyBuilder(new AssemblyName("SpikePlugin"), typeof(object).Assembly);
        var type = builder.DefineDynamicModule("SpikePlugin").DefineType("SpikePlugin.Entry",
            TypeAttributes.Public | TypeAttributes.Abstract | TypeAttributes.Sealed);
        var answer = type.DefineMethod("Answer", MethodAttributes.Public | MethodAttributes.Static, typeof(int), Type.EmptyTypes);
        var il = answer.GetILGenerator();
        il.Emit(OpCodes.Ldc_I4, 1068);
        il.Emit(OpCodes.Ret);
        type.CreateType();
        builder.Save(path);

        var context = new AssemblyLoadContext("mod spike", isCollectible: false);
        var assembly = context.LoadFromAssemblyPath(path);
        object? value = assembly.GetType("SpikePlugin.Entry", throwOnError: true)!.GetMethod("Answer")!.Invoke(null, null);
        if (value is not 1068) throw new InvalidOperationException($"Answer() gave {value}");
        return $"{assembly.GetName().Name} from {path} in '{AssemblyLoadContext.GetLoadContext(assembly)?.Name}'";
    }

    static string HarmonyPatches()
    {
        if (Target() != 1) throw new InvalidOperationException("the target does not return 1 before patching");
        var harmony = new Harmony("kenshidroid.spike");
        var original = typeof(RuntimeChecks).GetMethod(nameof(Target), BindingFlags.NonPublic | BindingFlags.Static)!;
        var postfix = typeof(RuntimeChecks).GetMethod(nameof(TargetPostfix), BindingFlags.NonPublic | BindingFlags.Static)!;
        harmony.Patch(original, postfix: new HarmonyMethod(postfix));
        int patched = Target();
        if (patched != 42) throw new InvalidOperationException($"the patched target returned {patched}, not 42");

        harmony.UnpatchAll("kenshidroid.spike");
        int restored = Target();
        if (restored != 1) throw new InvalidOperationException($"the unpatched target returned {restored}, not 1");
        return "1 -> 42 -> 1";
    }

    [MethodImpl(MethodImplOptions.NoInlining)]
    static int Target() => 1;

    static void TargetPostfix(ref int __result) => __result = 42;

    static string LowLatencySets()
    {
        var before = GCSettings.LatencyMode;
        GCSettings.LatencyMode = GCLatencyMode.SustainedLowLatency;
        var after = GCSettings.LatencyMode;
        GCSettings.LatencyMode = before;
        if (after != GCLatencyMode.SustainedLowLatency) throw new InvalidOperationException($"the mode stayed {after}");
        return $"{before} -> {after}";
    }
}
