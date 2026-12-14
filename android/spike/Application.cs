using Android.App;

// MonoMod's exception helper is loaded through a link to libkdexhelper.so (natives/monomod), so the native libraries must exist as
// files on the device, not only inside the APK.
[assembly: Application(ExtractNativeLibs = true)]
