cmake_minimum_required(VERSION 3.4.1)
project(kenshidroid)
message(STATUS "CMake configuring at: ${CMAKE_CURRENT_SOURCE_DIR}")
cmake_policy(SET CMP0079 NEW)
set(CMAKE_C_STANDARD 11)

# The native side of a .NET game (MeitouClient) on the stock CoreCLR for Android. Everything here comes
# from RimDroid's RimWorld 1.7 path. RimDroid's other targets (box64, the X server, the Unity player's
# shims, FMOD decoding, and the libraries only RimWorld's engine asks for: ImGui, VMA, stb, its audio)
# are not built; their sources are still in this folder until they are removed.

# libclrhost.so — starts .NET (coreclr_initialize / coreclr_execute_assembly) in ClrActivity's ":clr"
# process. The runtime itself (libcoreclr.so, ...) comes from the runtime pack (app/build.gradle).
add_library(clrhost SHARED clrhost/clrhost.c)
target_link_libraries(clrhost log dl)

# libglfw.so — GLFW 3.4's API over ClrActivity's surface (window, input, Vulkan surface through
# VK_KHR_android_surface). MeitouClient opens its window with GLFW through Silk.NET.
add_library(glfw SHARED glfw_android/glfw_android.c)
target_link_libraries(glfw android log dl)

# libvulkan.so — forwards to the system loader but hides the display rotation from the game (surface
# reported as IDENTITY, swapchains created with IDENTITY; the compositor rotates), and re-encodes BC
# textures to ETC2/EAC for GPUs without BC (bctranscode.cpp: bcdec + etcpak). Always -O2: the block
# encoder runs while the game loads.
add_library(vulkan_wrapper SHARED
    vulkan_wrapper/vulkan_wrapper.c
    vulkan_wrapper/bctranscode.cpp
    texcache/etcpak/ProcessRGB.cpp
    texcache/etcpak/Tables.cpp
    texcache/etcpak/Dither.cpp
    vulkan_wrapper/vulkan_private_loader.c
)
set_target_properties(vulkan_wrapper PROPERTIES OUTPUT_NAME "vulkan")
target_compile_options(vulkan_wrapper PRIVATE -O2 $<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions -fno-rtti>)
target_link_libraries(vulkan_wrapper glfw linkernsbypass dl log)   # glfw: rd_frame_tick, the FPS counter

# liblinkernsbypass (BSD-2-Clause, Billy Laws): linker namespaces for the private Vulkan loader below.
add_subdirectory(liblinkernsbypass)

# libvkdriverhook.so: with vulkan_private_loader.c (in libvulkan.so above), runs the game on an imported Vulkan
# driver (a Turnip build for Adreno, PanVK for Mali) instead of the phone's own. Loaded into a linker namespace of
# its own ahead of a private copy of the system libvulkan.so; -z global puts it before libdl there, so the copy's
# lookup of the phone's driver gets the imported one. Ported from DAO (XDroid360).
add_library(vkdriverhook SHARED vulkan_wrapper/vkdriverhook.c)
target_compile_options(vkdriverhook PRIVATE -fvisibility=hidden -Wall -Wextra)
target_link_options(vkdriverhook PRIVATE -Wl,-z,global -Wl,-z,max-page-size=16384)

# librdglibc.so — glibc's ABI for the libc calls where bionic differs (__errno_location, sysconf, mmap):
# MonoMod inside Harmony P/Invokes "libc" as on desktop Linux; the startup hook sends them here.
# Linked with dl: CoreCLR looks the other libc symbols up through this library's dependencies.
add_library(rdglibc SHARED rdglibc/rdglibc.c)
target_link_libraries(rdglibc log dl)

# librdexhelper.so — MonoMod's native exception helper for Android (theirs is glibc-only); librdglibc
# hands it to MonoMod. The unwinder comes from the NDK's static libunwind.
enable_language(ASM)
add_library(rdexhelper SHARED rdglibc/exhelper.c rdglibc/exhelper_arm64.S)
