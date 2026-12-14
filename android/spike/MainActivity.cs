using System;
using System.Runtime.InteropServices;
using System.Threading;
using Android.App;
using Android.Content.PM;
using Android.OS;
using Android.Runtime;
using Android.Views;

namespace KenshiDroid.Spike;

/// <summary>
/// One full-screen <see cref="SurfaceView"/>. When its surface exists, a large-stack thread runs the runtime checks and then
/// presents a colour through Vulkan: green when every check passed, red otherwise. Results go to logcat (tag <c>KDSpike</c>)
/// and to <c>spike.txt</c> in the app's external files folder.
/// </summary>
[Activity(Label = "KenshiDroid spike", MainLauncher = true, ScreenOrientation = ScreenOrientation.SensorLandscape,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize | ConfigChanges.KeyboardHidden)]
public sealed class MainActivity : Activity, ISurfaceHolderCallback
{
    Thread? _worker;
    volatile bool _stop;
    nint _nativeWindow;

    protected override void OnCreate(Bundle? savedInstanceState)
    {
        base.OnCreate(savedInstanceState);
        var view = new SurfaceView(this);
        view.Holder!.AddCallback(this);
        SetContentView(view);
    }

    public void SurfaceCreated(ISurfaceHolder holder)
    {
        _nativeWindow = ANativeWindow_fromSurface(JNIEnv.Handle, holder.Surface!.Handle);
        _stop = false;
        string? folder = GetExternalFilesDir(null)?.AbsolutePath ?? FilesDir?.AbsolutePath;
        string privateFolder = FilesDir!.AbsolutePath;
        nint window = _nativeWindow;

        // The game will run on its own thread with a large stack; the spike does the same.
        _worker = new Thread(() => Run(window, folder, privateFolder), 16 * 1024 * 1024) { Name = "spike", IsBackground = true };
        _worker.Start();
    }

    public void SurfaceChanged(ISurfaceHolder holder, [GeneratedEnum] Android.Graphics.Format format, int width, int height)
    {
    }

    public void SurfaceDestroyed(ISurfaceHolder holder)
    {
        // The surface must outlive every Vulkan call on it: stop the worker first.
        _stop = true;
        _worker?.Join();
        _worker = null;
        if (_nativeWindow != 0) ANativeWindow_release(_nativeWindow);
        _nativeWindow = 0;
    }

    void Run(nint window, string? folder, string privateFolder)
    {
        var report = new Report(folder);
        bool ok = true;
        try
        {
            ok &= RuntimeChecks.Run(report, folder, privateFolder);
        }
        catch (Exception e)
        {
            ok = false;
            report.Line($"FAIL runtime checks threw: {e}");
        }

        try
        {
            VulkanCheck.Run(report, window, ok, () => _stop);
        }
        catch (Exception e)
        {
            ok = false;
            report.Line($"FAIL vulkan threw: {e}");
        }

        report.Line(ok ? "SPIKE RESULT: all checks passed" : "SPIKE RESULT: a check FAILED");
    }

    [DllImport("android")]
    static extern nint ANativeWindow_fromSurface(nint env, nint surface);

    [DllImport("android")]
    static extern void ANativeWindow_release(nint window);
}

/// <summary>
/// Lines to logcat and to a text file that <c>adb pull</c> can fetch.
/// </summary>
sealed class Report
{
    const string Tag = "KDSpike";
    readonly string? _path;
    readonly object _gate = new();

    public Report(string? folder)
    {
        _path = folder is null ? null : System.IO.Path.Combine(folder, "spike.txt");
        try
        {
            if (_path is not null) System.IO.File.WriteAllText(_path, "");
        }
        catch (Exception e)
        {
            Android.Util.Log.Warn(Tag, $"cannot write {_path}: {e.Message}");
            _path = null;
        }
    }

    public void Line(string text)
    {
        Android.Util.Log.Info(Tag, text);
        if (_path is null) return;
        lock (_gate)
        {
            try
            {
                System.IO.File.AppendAllText(_path, text + "\n");
            }
            catch (Exception)
            {
                // logcat still has the line
            }
        }
    }
}
