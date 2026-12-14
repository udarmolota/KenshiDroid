using System;
using System.Collections.Generic;
using Silk.NET.Input;
using Silk.NET.Input.Sdl;
using Silk.NET.Windowing;
using Silk.NET.Windowing.Sdl;

namespace KenshiDroid.Windowing;

/// <summary>
/// The window platform Silk.NET offers the game on Android: <see cref="CreateWindow"/> answers with an <see cref="AndroidWindow"/>
/// around the SDL backend's view. Registered ahead of every other platform by <see cref="Register"/>, so the game's own
/// <c>Window.Create</c> comes here with no change to the game.
/// </summary>
sealed class AndroidWindowPlatform(IWindowPlatform sdl) : IWindowPlatform
{
    AndroidWindow? _window;

    static bool s_registered;

    public string Name => "KenshiDroid (SDL view)";

    public bool IsViewOnly => false;

    public bool IsApplicable => sdl.IsApplicable;

    /// <summary>
    /// Sets Silk.NET up for Android before the game starts (the first call only; Silk.NET refuses a second set-up): SDL as the only first-party backend (GLFW has no Android build and
    /// <c>Window.Create</c> would otherwise pick it first), this platform in front of it, and input routed to SDL's.
    /// </summary>
    public static void Register()
    {
        if (s_registered) return;
        s_registered = true;
        Window.ShouldLoadFirstPartyPlatforms(false);
        SdlWindowing.RegisterPlatform();
        var sdl = Window.GetWindowPlatform(viewOnly: true)
            ?? throw new PlatformNotSupportedException("Silk.NET's SDL backend is not available: no view platform is applicable.");
        Window.Prioritize(new AndroidWindowPlatform(sdl));

        InputWindowExtensions.ShouldLoadFirstPartyPlatforms(false);
        SdlInput.RegisterPlatform();
        InputWindowExtensions.Add(new AndroidInputPlatform());
    }

    public IWindow CreateWindow(WindowOptions opts) => _window ??= new AndroidWindow(sdl.GetView(new ViewOptions(opts)), this);

    public IView GetView(ViewOptions? opts = null) => _window?.View ?? sdl.GetView(opts);

    public void ClearContexts() => sdl.ClearContexts();

    public IEnumerable<IMonitor> GetMonitors() => sdl.GetMonitors();

    public IMonitor GetMainMonitor() => sdl.GetMainMonitor();

    public bool IsSourceOfView(IView view) => view is AndroidWindow;
}

/// <summary>
/// Input for an <see cref="AndroidWindow"/> is SDL's input for the view inside it (touch arrives as the mouse: SDL's own
/// touch-to-mouse emulation). Silk.NET's SDL input only recognises its own view type, hence this forwarder.
/// </summary>
sealed class AndroidInputPlatform : IInputPlatform
{
    public bool IsApplicable(IView view) => view is AndroidWindow;

    public IInputContext CreateInput(IView view) => ((AndroidWindow)view).View.CreateInput();
}
