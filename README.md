<p align="center">
  <img src="docs/logo.png" alt="KenshiDroid" width="256">
</p>

# KenshiDroid

**Unofficial Kenshi for Android.** KenshiDroid runs the PC game Kenshi on Android phones and tablets through
[MeitouClient](https://github.com/VlcekM/MeitouClient), an open-source reimplementation of Kenshi's engine,
using **your own copy of the game**.

> Work in progress: not released yet. This repository will receive the source code with the first release.

## What it is

- An Android launcher that runs Kenshi natively on ARM64 (no PC emulation), on the Vulkan renderer of
  MeitouClient.
- **No game files are included.** You need your own copy of Kenshi (Steam). KenshiDroid reads the game's data
  files from your copy; nothing of the game is in this repository or in the app.
- On-screen controls built for Kenshi (camera stick, mouse on the screen, right-button orders, keyboard),
  game language from your copy's translations, and a performance overlay.

## Status

- The game boots to its main menu and into play on a Snapdragon (Adreno) phone.
- Planned for the first release: importing your game files and downloading them with your Steam account,
  mods, controls editor, graphics settings for phones.
- Mali and PowerVR GPUs need texture conversion and come later.

Target devices: Android 11+, ARM64, Vulkan 1.3, 12 GB RAM recommended.

## Credits

- [MeitouClient](https://github.com/VlcekM/MeitouClient), the Kenshi engine reimplementation this app hosts
  (GPL-3.0-or-later).
- On-screen controls derived from [Zomdroid](https://github.com/udarmolota/zomdroid) (MIT).

## Legal

KenshiDroid is a fan project. It is **not affiliated with or endorsed by Lo-Fi Games**, the developer of
Kenshi. Kenshi is a trademark of its owner. Buy the game to play it.

Licence: GPL-3.0 (see [LICENSE](LICENSE)).
