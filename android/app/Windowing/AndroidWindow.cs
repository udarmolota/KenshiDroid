using System;
using Silk.NET.Core;
using Silk.NET.Core.Contexts;
using Silk.NET.Maths;
using Silk.NET.Windowing;

namespace KenshiDroid.Windowing;

/// <summary>
/// The game asks Silk.NET for a desktop window (<see cref="Window.Create"/>, an <see cref="IWindow"/>); on Android Silk.NET's SDL
/// backend only offers a view (<see cref="IView"/>: one full-screen surface, no position, title or state). This wraps that view as
/// the window the game expects: everything a view has is forwarded (size, events, the Vulkan surface, the event pump), and the
/// desktop-only members answer as a borderless full-screen window that cannot be moved or resized.
/// </summary>
sealed class AndroidWindow(IView view, AndroidWindowPlatform platform) : IWindow
{
    /// <summary>
    /// The SDL view behind the window; Silk.NET's SDL input attaches to it (<see cref="AndroidInputPlatform"/>).
    /// </summary>
    public IView View => view;

    // IView

    public nint Handle => view.Handle;

    public double Time => view.Time;

    public Vector2D<int> FramebufferSize => view.FramebufferSize;

    public bool IsInitialized => view.IsInitialized;

    public bool IsClosing
    {
        get => view.IsClosing;
        set
        {
            if (value && !view.IsClosing) view.Close();
        }
    }

    public event Action<Vector2D<int>>? Resize
    {
        add => view.Resize += value;
        remove => view.Resize -= value;
    }

    public event Action<Vector2D<int>>? FramebufferResize
    {
        add => view.FramebufferResize += value;
        remove => view.FramebufferResize -= value;
    }

    public event Action? Closing
    {
        add => view.Closing += value;
        remove => view.Closing -= value;
    }

    public event Action<bool>? FocusChanged
    {
        add => view.FocusChanged += value;
        remove => view.FocusChanged -= value;
    }

    public event Action? Load
    {
        add => view.Load += value;
        remove => view.Load -= value;
    }

    public event Action<double>? Update
    {
        add => view.Update += value;
        remove => view.Update -= value;
    }

    public event Action<double>? Render
    {
        add => view.Render += value;
        remove => view.Render -= value;
    }

    public void Initialize() => view.Initialize();

    public void DoRender() => view.DoRender();

    public void DoUpdate() => view.DoUpdate();

    public void DoEvents()
    {
        view.DoEvents();
        SoftKeyboard.Poll();
    }

    public void ContinueEvents() => view.ContinueEvents();

    public void Reset() => view.Reset();

    public void Focus() => view.Focus();

    public void Close() => view.Close();

    public Vector2D<int> PointToClient(Vector2D<int> point) => view.PointToClient(point);

    public Vector2D<int> PointToScreen(Vector2D<int> point) => view.PointToScreen(point);

    public Vector2D<int> PointToFramebuffer(Vector2D<int> point) => view.PointToFramebuffer(point);

    public object Invoke(Delegate d, params object[] args) => view.Invoke(d, args);

    public void Run(Action onFrame) => view.Run(onFrame);

    public void Dispose() => view.Dispose();

    // IViewProperties

    public bool ShouldSwapAutomatically
    {
        get => view.ShouldSwapAutomatically;
        set => view.ShouldSwapAutomatically = value;
    }

    public bool IsEventDriven
    {
        get => view.IsEventDriven;
        set => view.IsEventDriven = value;
    }

    public bool IsContextControlDisabled
    {
        get => view.IsContextControlDisabled;
        set => view.IsContextControlDisabled = value;
    }

    public double FramesPerSecond
    {
        get => view.FramesPerSecond;
        set => view.FramesPerSecond = value;
    }

    public double UpdatesPerSecond
    {
        get => view.UpdatesPerSecond;
        set => view.UpdatesPerSecond = value;
    }

    public GraphicsAPI API => view.API;

    public bool VSync
    {
        get => view.VSync;
        set => view.VSync = value;
    }

    public VideoMode VideoMode => view.VideoMode;

    public int? PreferredDepthBufferBits => view.PreferredDepthBufferBits;

    public int? PreferredStencilBufferBits => view.PreferredStencilBufferBits;

    public Vector4D<int>? PreferredBitDepth => view.PreferredBitDepth;

    public int? Samples => view.Samples;

    // Context sources

    public IGLContext? GLContext => view.GLContext;

    public IVkSurface? VkSurface => view.VkSurface;

    public INativeWindow? Native => view.Native;

    // IWindowProperties: a full-screen surface the system sizes; requests to change it are accepted and ignored.

    public bool IsVisible
    {
        get => true;
        set { }
    }

    public Vector2D<int> Position
    {
        get => default;
        set { }
    }

    public Vector2D<int> Size
    {
        get => view.Size;
        set { }
    }

    public string Title { get; set; } = "";

    public WindowState WindowState
    {
        get => WindowState.Fullscreen;
        set { }
    }

    public WindowBorder WindowBorder
    {
        get => WindowBorder.Hidden;
        set { }
    }

    public bool TransparentFramebuffer => false;

    public bool TopMost
    {
        get => false;
        set { }
    }

    public IGLContext? SharedContext => null;

    public string? WindowClass => null;

    // IWindow

    public IWindowHost? Parent => platform;

    public IMonitor? Monitor
    {
        get => platform.GetMainMonitor();
        set { }
    }

    public Rectangle<int> BorderSize => default;

    // Never raised: the surface does not move, change state or receive dropped files.
#pragma warning disable CS0067
    public event Action<Vector2D<int>>? Move;

    public event Action<WindowState>? StateChanged;

    public event Action<string[]>? FileDrop;
#pragma warning restore CS0067

    public void SetWindowIcon(ReadOnlySpan<RawImage> icons)
    {
    }

    public IWindow CreateWindow(WindowOptions opts) => throw new NotSupportedException("Android has one surface: no child windows.");
}
