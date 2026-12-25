<p align="center">
  <img src="docs/logo.png" alt="KenshiDroid" width="256">
</p>

# KenshiDroid

**Kenshi mobile: an unofficial Android launcher.** KenshiDroid runs the PC game Kenshi on Android phones and tablets through
[MeitouClient](https://github.com/VlcekM/MeitouClient), an open-source reimplementation of Kenshi's engine,
using **your own copy of the game**.

> **KenshiDroid is in beta.** It plays, but expect rough edges: tell us how it runs on your phone
> (see [Feedback](#feedback)).

## Features

- ✔️ **Native ARM64**, no PC emulation: MeitouClient runs on .NET for Android and draws with Vulkan on the
  phone's own GPU driver
- ✔️ **Game download inside the app**, from **Steam** or **GOG**, or import of a **ZIP** of your PC game folder
- ✔️ **A copy of the game as a ZIP** in `Download/KenshiDroid` (on by default when downloading, or from an
  instance's ⋮ menu), to make a new instance later without downloading again
- ✔️ **Mods**: Steam Workshop and ZIP files, with a load order
- ✔️ **Texture quality** per instance: MeitouClient's five levels, from Maximum to Lowest (**Low** by default)
- ✔️ **On-screen controls** made for Kenshi: a mouse cursor, left and right buttons, camera stick, pause,
  inventory and keys, with a layout editor and icon packs
- ✔️ **Gamepad support** with a [layout made for Kenshi](#gamepad), and your own action on any button
- ✔️ **Context menu by long press**, as holding the right button on a PC: it stays open, tap an order to pick it
- ✔️ **Camera**: hold **Ctrl** and move the right stick to turn it; **zoom** with a two-finger pinch or the
  on-screen scroll bar
- ✔️ **Game language** from the translations in your copy of the game
- ✔️ **Import / Export** of saves, game settings, mods and controls, to keep or move to another phone
- ✔️ **Bug reports** in one tap, with the logs that show what your phone was doing

## Project status & what to expect

Tested so far on a Snapdragon phone (Adreno GPU): the game plays smoothly in towns.

- **Mali GPUs** cannot read the PC textures (BC formats). KenshiDroid converts them to ETC2 as they
  load: it works, but it costs memory and loading time, and it is being tested with this release.
- **RE_Kenshi plugin mods** (mods with a `.dll`) do not run in MeitouClient. Many have ports made for it on the
  Workshop, marked "[Meitou Client]": install the port instead of the original.

The load grows with the game: a big squad, a large base and big towns and fights weigh on the processor more
than graphics do, and on memory more than anything.

## Gamepad

Connect a gamepad and play: the default layout is made for Kenshi.

| Button | Action |
|---|---|
| **Left stick** | Move the camera |
| **Right stick** | Move the cursor |
| **LT** | Left click |
| **RT** | Right click |
| **LB / RB** | Rotate the camera left / right |
| **B + LB / RB** | Tilt the camera down / up |
| **Y / X** | Zoom in / out |
| **A** | Tap: map. Hold: Shift |
| **B** (hold) | Ctrl |
| **D-pad ↓** | Pause |
| **D-pad ← / ↑ / →** | Game speed 1x / 2x / 5x |
| **L3** | Next squad |
| **R3** | Hide the interface |
| **Select** | Inventory |
| **Start** | Game menu (Esc) |

You can choose your own action for any button in the launcher: side menu → **Gamepad**.

## System requirements

- Android 11 or newer, ARM64, Vulkan 1.3
- ✅ **Minimum: 6 GB of RAM.** Kenshi keeps much of the world in memory; with less, Android closes the game.
- ✅ **Minimum processor: Snapdragon 865 / Dimensity 1000–1100 class or better.**
- ⭐ **Recommended: 8 GB of RAM or more**
- About 13 GB of free storage per instance (the game, MeitouClient's caches and saves), and as much again for
  the ZIP copy of the game

On a weaker phone, lower **Texture quality** in the instance settings first: it saves the most memory.

## Get it only from GitHub

Download KenshiDroid only from the [Releases page](https://github.com/udarmolota/KenshiDroid/releases).
Copies from other sites may be changed, and KenshiDroid asks for your **Steam** or **GOG** login to download
the game. The real app uses it only to sign in there and never stores your password. Repacked launchers are
not supported.

Releases are signed with my own key. Certificate fingerprint (SHA-256):

```
F8:5A:43:7A:50:90:FB:84:B9:EB:2A:4C:BF:F5:AB:C0:7E:4D:3B:A2:D5:C4:BE:02:59:63:6F:3A:62:4E:D2:C6
```

You can check it in apps like MT Manager or App Manager.

Chrome may warn that the APK "can be dangerous": it says so about any new APK it has not seen many downloads
of. Keep the file (Chrome's downloads list → **Keep**) or download it with another browser.

## Getting the game files

**From Steam, inside the launcher.** Sign in with your Steam account on the download page; the launcher
fetches the Windows build of Kenshi (about 10 GB) straight into a new instance, under the name you give it.

**From GOG, inside the launcher.** Side menu → **Sign in to GOG**, then **Download Kenshi**. The launcher
finds Kenshi in your library and fetches it the way GOG Galaxy does.

**From a ZIP.** Pack the Kenshi folder of your PC install (the one with `kenshi_x64.exe` and `data/`) and
import it with **+**. The ZIP copy the launcher makes imports the same way.

Your saves stay in the instance. Before deleting an instance, export them (**Import / Export** → Saves).

## Supporting development

This is an independent project. To help keep it going, contributions are welcome via
[Ko-Fi](https://ko-fi.com/udarmolota).

## Feedback

Please report issues or request features via
[GitHub Issues](https://github.com/udarmolota/KenshiDroid/issues). Tap **Report a bug** in the app's side menu
right after the problem happens, and attach the ZIP so we can see what your device is doing.

Playing on a phone we have not heard of yet, especially one with a Mali GPU or 6–8 GB of RAM? **Tell us how
it runs**: every report makes the requirements more precise.

TG: [t.me/udarmolota](https://t.me/udarmolota) ·
Reddit: [r/UdarMolotaDev](https://www.reddit.com/r/UdarMolotaDev/)

## Building

The release APK is built by GitHub Actions (`.github/workflows/build.yml`). To build it yourself on Windows:

1. Clone [our MeitouClient fork](https://github.com/udarmolota/MeitouClient), branch `android`, into `meitou/`.
2. Build the native libraries: `natives/shaderc/build.ps1` and `natives/openal/build.ps1` (Android NDK).
3. Run `tools/kenshi/build-meitou.ps1` (.NET 11 SDK): MeitouClient, the startup hook and the native libraries
   go where Gradle picks them up.
4. `gradlew assembleDebug`.

## Credits & third-party sources

- [MeitouClient](https://github.com/VlcekM/MeitouClient) by VlcekM and contributors: the Kenshi engine
  reimplementation this app hosts (GPL-3.0-or-later)
- [.NET](https://github.com/dotnet/runtime): the runtime MeitouClient runs on
- [JavaSteam](https://github.com/Longi94/JavaSteam): Steam sign-in and downloads
- [Zomdroid](https://github.com/udarmolota/zomdroid) (MIT): the on-screen controls, the controls editor and
  the low-memory Steam download are ported from it
- [RimDroid](https://github.com/udarmolota/RimDroid): the launcher this one is built on, with the Steam
  Workshop and the texture conversion for Mali
- shaderc, glslang, SPIRV-Tools, OpenAL Soft, FreeType, Silk.NET
- Full list with licenses: `NOTICE`

## Legal

KenshiDroid is a fan project. It is **not affiliated with or endorsed by Lo-Fi Games**, the developer of
Kenshi. Kenshi is a trademark of its owner. No file of the game is in this repository or in the app: buy the
game to play it.

## License

GPL-3.0; see `LICENSE`, `NOTICE` and `LICENSES/`. Third-party components are listed in `NOTICE` with their own
licenses.
