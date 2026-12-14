using System;
using Android.Runtime;
using Silk.NET.SDL;

namespace KenshiDroid.Windowing;

/// <summary>
/// Android's on-screen keyboard for the game's text fields (a save's name, a character's name). The overlay's "KB" button
/// (Java, <c>GameOverlay.takeKeyboardToggle</c>) only raises a flag; this is asked once a frame on the game thread
/// (<see cref="AndroidWindow.DoEvents"/>) and starts or stops SDL's text input there. SDL then shows or hides the keyboard and
/// delivers what is typed as text events, which Silk.NET hands to the game as typed characters. On Android SDL does not start
/// text input by itself, so without this a field would get no characters at all.
/// </summary>
static class SoftKeyboard
{
    static Sdl? s_sdl;
    static nint s_overlay, s_take;
    static bool s_unavailable;

    public static void Poll()
    {
        if (s_unavailable) return;

        try
        {
            if (s_take == 0)
            {
                // A global reference: FindClass gives a local one, which does not outlive this call.
                s_overlay = JNIEnv.NewGlobalRef(JNIEnv.FindClass("com/kenshidroid/controls/GameOverlay"));
                s_take = JNIEnv.GetStaticMethodID(s_overlay, "takeKeyboardToggle", "()Z");
            }

            if (!JNIEnv.CallStaticBooleanMethod(s_overlay, s_take)) return;

            var sdl = s_sdl ??= Sdl.GetApi();
            if (sdl.IsTextInputActive() == SdlBool.True) sdl.StopTextInput();
            else sdl.StartTextInput();
        }
        catch (Exception e)
        {
            s_unavailable = true;
            Android.Util.Log.Error("KenshiDroid", $"on-screen keyboard is off: {e}");
        }
    }
}
