using System;
using System.Threading;
using Silk.NET.Core;
using Silk.NET.Core.Native;
using Silk.NET.Vulkan;
using Silk.NET.Vulkan.Extensions.KHR;
using VkSemaphore = Silk.NET.Vulkan.Semaphore;

namespace KenshiDroid.Spike;

/// <summary>
/// Through Silk.NET.Vulkan, as MeitouClient does: an instance, a surface from the <c>ANativeWindow</c>
/// (<c>vkCreateAndroidSurfaceKHR</c>), a device with the features Meitou requires (docs/renderer-native.md upstream), a
/// swapchain, and frames cleared to green (runtime checks passed) or red.
/// </summary>
static unsafe class VulkanCheck
{
    public static void Run(Report report, nint nativeWindow, bool runtimeOk, Func<bool> stop)
    {
        var vk = Vk.GetApi();

        // Instance
        var appInfo = new ApplicationInfo { SType = StructureType.ApplicationInfo, ApiVersion = Vk.Version13 };
        string[] instanceExtensions = ["VK_KHR_surface", "VK_KHR_android_surface"];
        byte** instanceNames = (byte**)SilkMarshal.StringArrayToPtr(instanceExtensions);
        var instanceInfo = new InstanceCreateInfo
        {
            SType = StructureType.InstanceCreateInfo,
            PApplicationInfo = &appInfo,
            EnabledExtensionCount = (uint)instanceExtensions.Length,
            PpEnabledExtensionNames = instanceNames,
        };
        Instance instance;
        Require(vk.CreateInstance(&instanceInfo, null, &instance), "vkCreateInstance");
        SilkMarshal.Free((nint)instanceNames);

        if (!vk.TryGetInstanceExtension(instance, out KhrSurface khrSurface)) throw new InvalidOperationException("no VK_KHR_surface");
        if (!vk.TryGetInstanceExtension(instance, out KhrAndroidSurface khrAndroidSurface)) throw new InvalidOperationException("no VK_KHR_android_surface");

        // Surface from the ANativeWindow
        var surfaceInfo = new AndroidSurfaceCreateInfoKHR { SType = StructureType.AndroidSurfaceCreateInfoKhr, Window = (nint*)nativeWindow };
        SurfaceKHR surface;
        Require(khrAndroidSurface.CreateAndroidSurface(instance, &surfaceInfo, null, &surface), "vkCreateAndroidSurfaceKHR");

        // Physical device and a queue family that draws and presents
        uint deviceCount = 0;
        Require(vk.EnumeratePhysicalDevices(instance, &deviceCount, null), "vkEnumeratePhysicalDevices");
        if (deviceCount == 0) throw new InvalidOperationException("no Vulkan device");
        var physicalDevices = stackalloc PhysicalDevice[(int)deviceCount];
        vk.EnumeratePhysicalDevices(instance, &deviceCount, physicalDevices);
        var physicalDevice = physicalDevices[0];

        PhysicalDeviceProperties properties;
        vk.GetPhysicalDeviceProperties(physicalDevice, &properties);
        uint api = properties.ApiVersion;
        report.Line($"vulkan    {SilkMarshal.PtrToString((nint)properties.DeviceName)} API {api >> 22}.{(api >> 12) & 0x3ff}.{api & 0xfff}");

        FormatProperties bc3;
        vk.GetPhysicalDeviceFormatProperties(physicalDevice, Format.BC3UnormBlock, &bc3);
        report.Line($"vulkan    BC3 sampled={(bc3.OptimalTilingFeatures & FormatFeatureFlags.SampledImageBit) != 0}");

        uint familyCount = 0;
        vk.GetPhysicalDeviceQueueFamilyProperties(physicalDevice, &familyCount, null);
        var families = stackalloc QueueFamilyProperties[(int)familyCount];
        vk.GetPhysicalDeviceQueueFamilyProperties(physicalDevice, &familyCount, families);
        uint family = uint.MaxValue;
        for (uint i = 0; i < familyCount; i++)
        {
            Bool32 presents;
            khrSurface.GetPhysicalDeviceSurfaceSupport(physicalDevice, i, surface, &presents);
            if (presents && (families[i].QueueFlags & QueueFlags.GraphicsBit) != 0)
            {
                family = i;
                break;
            }
        }

        if (family == uint.MaxValue) throw new InvalidOperationException("no queue family draws and presents");

        // Device with Meitou's required features: a driver that lacks one fails here.
        float priority = 1f;
        var queueInfo = new DeviceQueueCreateInfo
        {
            SType = StructureType.DeviceQueueCreateInfo,
            QueueFamilyIndex = family,
            QueueCount = 1,
            PQueuePriorities = &priority,
        };
        var features13 = new PhysicalDeviceVulkan13Features
        {
            SType = StructureType.PhysicalDeviceVulkan13Features,
            DynamicRendering = true,
            Synchronization2 = true,
            ShaderDemoteToHelperInvocation = true,
        };
        var features12 = new PhysicalDeviceVulkan12Features
        {
            SType = StructureType.PhysicalDeviceVulkan12Features,
            PNext = &features13,
            TimelineSemaphore = true,
            DescriptorIndexing = true,
            RuntimeDescriptorArray = true,
            DescriptorBindingPartiallyBound = true,
            DescriptorBindingSampledImageUpdateAfterBind = true,
            DescriptorBindingVariableDescriptorCount = true,
            ShaderSampledImageArrayNonUniformIndexing = true,
        };
        var features2 = new PhysicalDeviceFeatures2
        {
            SType = StructureType.PhysicalDeviceFeatures2,
            PNext = &features12,
            Features = new PhysicalDeviceFeatures
            {
                MultiDrawIndirect = true,
                DrawIndirectFirstInstance = true,
                TextureCompressionBC = true,
                SamplerAnisotropy = true,
            },
        };
        string[] deviceExtensions = ["VK_KHR_swapchain"];
        byte** deviceNames = (byte**)SilkMarshal.StringArrayToPtr(deviceExtensions);
        var deviceInfo = new DeviceCreateInfo
        {
            SType = StructureType.DeviceCreateInfo,
            PNext = &features2,
            QueueCreateInfoCount = 1,
            PQueueCreateInfos = &queueInfo,
            EnabledExtensionCount = (uint)deviceExtensions.Length,
            PpEnabledExtensionNames = deviceNames,
        };
        Device device;
        Require(vk.CreateDevice(physicalDevice, &deviceInfo, null, &device), "vkCreateDevice with Meitou's required features");
        SilkMarshal.Free((nint)deviceNames);
        report.Line("PASS vulkan device with Vulkan 1.3, dynamic rendering, synchronization2, timeline, bindless, multi-draw indirect, BC");

        Queue queue;
        vk.GetDeviceQueue(device, family, 0, &queue);
        if (!vk.TryGetDeviceExtension(instance, device, out KhrSwapchain khrSwapchain)) throw new InvalidOperationException("no VK_KHR_swapchain");

        // Swapchain
        SurfaceCapabilitiesKHR caps;
        Require(khrSurface.GetPhysicalDeviceSurfaceCapabilities(physicalDevice, surface, &caps), "surface capabilities");
        uint formatCount = 0;
        khrSurface.GetPhysicalDeviceSurfaceFormats(physicalDevice, surface, &formatCount, null);
        var formats = stackalloc SurfaceFormatKHR[(int)formatCount];
        khrSurface.GetPhysicalDeviceSurfaceFormats(physicalDevice, surface, &formatCount, formats);
        if (formatCount == 0) throw new InvalidOperationException("the surface has no format");
        if ((caps.SupportedUsageFlags & ImageUsageFlags.TransferDstBit) == 0) throw new InvalidOperationException("swapchain images cannot be cleared by transfer");

        uint imageCount = Math.Max(caps.MinImageCount, 3);
        if (caps.MaxImageCount != 0) imageCount = Math.Min(imageCount, caps.MaxImageCount);
        var alpha = (caps.SupportedCompositeAlpha & CompositeAlphaFlagsKHR.OpaqueBitKhr) != 0
            ? CompositeAlphaFlagsKHR.OpaqueBitKhr
            : CompositeAlphaFlagsKHR.InheritBitKhr;
        var swapchainInfo = new SwapchainCreateInfoKHR
        {
            SType = StructureType.SwapchainCreateInfoKhr,
            Surface = surface,
            MinImageCount = imageCount,
            ImageFormat = formats[0].Format,
            ImageColorSpace = formats[0].ColorSpace,
            ImageExtent = caps.CurrentExtent,
            ImageArrayLayers = 1,
            ImageUsage = ImageUsageFlags.ColorAttachmentBit | ImageUsageFlags.TransferDstBit,
            ImageSharingMode = SharingMode.Exclusive,
            PreTransform = caps.CurrentTransform,
            CompositeAlpha = alpha,
            PresentMode = PresentModeKHR.FifoKhr,
            Clipped = true,
        };
        SwapchainKHR swapchain;
        Require(khrSwapchain.CreateSwapchain(device, &swapchainInfo, null, &swapchain), "vkCreateSwapchainKHR");
        khrSwapchain.GetSwapchainImages(device, swapchain, &imageCount, null);
        var images = stackalloc Image[(int)imageCount];
        khrSwapchain.GetSwapchainImages(device, swapchain, &imageCount, images);
        report.Line($"vulkan    swapchain {caps.CurrentExtent.Width}x{caps.CurrentExtent.Height} {formats[0].Format} x{imageCount} transform={caps.CurrentTransform}");

        // Command buffer and synchronisation
        var poolInfo = new CommandPoolCreateInfo
        {
            SType = StructureType.CommandPoolCreateInfo,
            QueueFamilyIndex = family,
            Flags = CommandPoolCreateFlags.ResetCommandBufferBit,
        };
        CommandPool pool;
        Require(vk.CreateCommandPool(device, &poolInfo, null, &pool), "vkCreateCommandPool");
        var allocateInfo = new CommandBufferAllocateInfo
        {
            SType = StructureType.CommandBufferAllocateInfo,
            CommandPool = pool,
            Level = CommandBufferLevel.Primary,
            CommandBufferCount = 1,
        };
        CommandBuffer cmd;
        Require(vk.AllocateCommandBuffers(device, &allocateInfo, &cmd), "vkAllocateCommandBuffers");

        var semaphoreInfo = new SemaphoreCreateInfo { SType = StructureType.SemaphoreCreateInfo };
        VkSemaphore acquired, rendered;
        Require(vk.CreateSemaphore(device, &semaphoreInfo, null, &acquired), "vkCreateSemaphore");
        Require(vk.CreateSemaphore(device, &semaphoreInfo, null, &rendered), "vkCreateSemaphore");
        var fenceInfo = new FenceCreateInfo { SType = StructureType.FenceCreateInfo };
        Fence fence;
        Require(vk.CreateFence(device, &fenceInfo, null, &fence), "vkCreateFence");

        // Frames: a pulsing green (runtime checks passed) or red, until the surface goes away.
        var range = new ImageSubresourceRange(ImageAspectFlags.ColorBit, 0, 1, 0, 1);
        int frame = 0;
        bool reported = false;
        while (!stop())
        {
            uint index;
            var result = khrSwapchain.AcquireNextImage(device, swapchain, ulong.MaxValue, acquired, default, &index);
            if (result is not (Result.Success or Result.SuboptimalKhr))
            {
                report.Line($"vulkan    acquire stopped the loop: {result}");
                break;
            }

            float level = 0.35f + 0.25f * MathF.Sin(frame * 0.05f);
            var colour = new ClearColorValue
            {
                Float32_0 = runtimeOk ? 0f : level,
                Float32_1 = runtimeOk ? level : 0f,
                Float32_2 = 0f,
                Float32_3 = 1f,
            };

            var begin = new CommandBufferBeginInfo { SType = StructureType.CommandBufferBeginInfo, Flags = CommandBufferUsageFlags.OneTimeSubmitBit };
            Require(vk.BeginCommandBuffer(cmd, &begin), "vkBeginCommandBuffer");
            var toClear = new ImageMemoryBarrier
            {
                SType = StructureType.ImageMemoryBarrier,
                DstAccessMask = AccessFlags.TransferWriteBit,
                OldLayout = ImageLayout.Undefined,
                NewLayout = ImageLayout.TransferDstOptimal,
                SrcQueueFamilyIndex = Vk.QueueFamilyIgnored,
                DstQueueFamilyIndex = Vk.QueueFamilyIgnored,
                Image = images[index],
                SubresourceRange = range,
            };
            vk.CmdPipelineBarrier(cmd, PipelineStageFlags.TransferBit, PipelineStageFlags.TransferBit, 0, 0, null, 0, null, 1, &toClear);
            vk.CmdClearColorImage(cmd, images[index], ImageLayout.TransferDstOptimal, &colour, 1, &range);
            var toPresent = toClear with
            {
                SrcAccessMask = AccessFlags.TransferWriteBit,
                DstAccessMask = 0,
                OldLayout = ImageLayout.TransferDstOptimal,
                NewLayout = ImageLayout.PresentSrcKhr,
            };
            vk.CmdPipelineBarrier(cmd, PipelineStageFlags.TransferBit, PipelineStageFlags.BottomOfPipeBit, 0, 0, null, 0, null, 1, &toPresent);
            Require(vk.EndCommandBuffer(cmd), "vkEndCommandBuffer");

            var waitStage = PipelineStageFlags.TransferBit;
            var submit = new SubmitInfo
            {
                SType = StructureType.SubmitInfo,
                WaitSemaphoreCount = 1,
                PWaitSemaphores = &acquired,
                PWaitDstStageMask = &waitStage,
                CommandBufferCount = 1,
                PCommandBuffers = &cmd,
                SignalSemaphoreCount = 1,
                PSignalSemaphores = &rendered,
            };
            Require(vk.QueueSubmit(queue, 1, &submit, fence), "vkQueueSubmit");
            Require(vk.WaitForFences(device, 1, &fence, true, ulong.MaxValue), "vkWaitForFences");
            Require(vk.ResetFences(device, 1, &fence), "vkResetFences");

            var present = new PresentInfoKHR
            {
                SType = StructureType.PresentInfoKhr,
                WaitSemaphoreCount = 1,
                PWaitSemaphores = &rendered,
                SwapchainCount = 1,
                PSwapchains = &swapchain,
                PImageIndices = &index,
            };
            result = khrSwapchain.QueuePresent(queue, &present);
            if (result is not (Result.Success or Result.SuboptimalKhr))
            {
                report.Line($"vulkan    present stopped the loop: {result}");
                break;
            }

            frame++;
            if (!reported && frame == 60)
            {
                reported = true;
                report.Line("PASS vulkan presented 60 frames to the Android surface");
            }
        }

        // The surface is about to be destroyed by Android: release everything that uses it first.
        vk.DeviceWaitIdle(device);
        vk.DestroyFence(device, fence, null);
        vk.DestroySemaphore(device, rendered, null);
        vk.DestroySemaphore(device, acquired, null);
        vk.DestroyCommandPool(device, pool, null);
        khrSwapchain.DestroySwapchain(device, swapchain, null);
        vk.DestroyDevice(device, null);
        khrSurface.DestroySurface(instance, surface, null);
        vk.DestroyInstance(instance, null);
        report.Line($"vulkan    released after {frame} frames");
    }

    static void Require(Result result, string what)
    {
        if (result != Result.Success) throw new InvalidOperationException($"{what}: {result}");
    }
}
