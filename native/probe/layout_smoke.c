#define VK_USE_PLATFORM_WIN32_KHR
#include <vulkan/vulkan.h>
#include <stddef.h>

_Static_assert(sizeof(VkApplicationInfo) == 48, "VkApplicationInfo size");
_Static_assert(offsetof(VkApplicationInfo, apiVersion) == 44, "VkApplicationInfo apiVersion");
_Static_assert(sizeof(VkInstanceCreateInfo) == 64, "VkInstanceCreateInfo size");
_Static_assert(offsetof(VkInstanceCreateInfo, ppEnabledExtensionNames) == 56, "instance extensions");
_Static_assert(sizeof(VkQueueFamilyProperties) == 24, "VkQueueFamilyProperties size");
_Static_assert(offsetof(VkQueueFamilyProperties, minImageTransferGranularity) == 12, "queue granularity");
_Static_assert(sizeof(VkGraphicsPipelineCreateInfo) == 144, "VkGraphicsPipelineCreateInfo size");
_Static_assert(offsetof(VkGraphicsPipelineCreateInfo, pRasterizationState) == 64, "pipeline rasterization");
_Static_assert(sizeof(VkWin32SurfaceCreateInfoKHR) == 40, "VkWin32SurfaceCreateInfoKHR size");
_Static_assert(offsetof(VkWin32SurfaceCreateInfoKHR, hwnd) == 32, "Win32 HWND");
_Static_assert(sizeof(VkSwapchainCreateInfoKHR) == 104, "VkSwapchainCreateInfoKHR size");
_Static_assert(offsetof(VkSwapchainCreateInfoKHR, oldSwapchain) == 96, "old swapchain");
_Static_assert(sizeof(VkPresentInfoKHR) == 64, "VkPresentInfoKHR size");
_Static_assert(offsetof(VkPresentInfoKHR, pImageIndices) == 48, "present image indices");
_Static_assert(sizeof(VkBufferCreateInfo) == 56, "VkBufferCreateInfo size");
_Static_assert(sizeof(VkMemoryRequirements) == 24, "VkMemoryRequirements size");
_Static_assert(sizeof(VkMemoryAllocateInfo) == 32, "VkMemoryAllocateInfo size");
_Static_assert(sizeof(VkPhysicalDeviceMemoryProperties) == 520, "VkPhysicalDeviceMemoryProperties size");
_Static_assert(offsetof(VkPhysicalDeviceProperties, limits.maxDrawIndirectCount) == 560, "multi draw limit");
_Static_assert(offsetof(VkPhysicalDeviceProperties, apiVersion) == 0, "physical device API version");
_Static_assert(sizeof(VkPhysicalDeviceFeatures2) == 240, "feature chain size");
_Static_assert(offsetof(VkPhysicalDeviceFeatures2, features) == 16, "core device features offset");
_Static_assert(offsetof(VkPhysicalDeviceFeatures, multiDrawIndirect) == 36, "multi draw feature offset");
_Static_assert(offsetof(VkPhysicalDeviceFeatures, drawIndirectFirstInstance) == 40, "indirect instance feature offset");
_Static_assert(sizeof(VkPhysicalDeviceBufferDeviceAddressFeatures) == 32, "device address feature size");
_Static_assert(sizeof(VkMemoryAllocateFlagsInfo) == 24, "memory flags size");
_Static_assert(sizeof(VkBufferDeviceAddressInfo) == 24, "buffer address info size");
_Static_assert(sizeof(VkDrawIndexedIndirectCommand) == 20, "indexed indirect command size");
_Static_assert(offsetof(VkDrawIndexedIndirectCommand, firstInstance) == 16, "indirect first instance offset");
_Static_assert(offsetof(VkPhysicalDeviceMemoryProperties, memoryTypes) == 4, "memory types");
_Static_assert(sizeof(VkMemoryType) == 8, "VkMemoryType size");
_Static_assert(sizeof(VkVertexInputBindingDescription) == 12, "vertex binding size");
_Static_assert(sizeof(VkVertexInputAttributeDescription) == 16, "vertex attribute size");
_Static_assert(sizeof(VkImageCreateInfo) == 88, "image info size");
_Static_assert(sizeof(VkImageMemoryBarrier) == 72, "image barrier size");
_Static_assert(sizeof(VkSamplerCreateInfo) == 80, "sampler info size");
_Static_assert(sizeof(VkPipelineDepthStencilStateCreateInfo) == 104, "depth stencil state size");
_Static_assert(sizeof(VkPhysicalDeviceProperties) == 824, "device properties size");
_Static_assert(offsetof(VkPhysicalDeviceProperties, limits.timestampPeriod) == 720, "timestamp period");
_Static_assert(sizeof(VkQueryPoolCreateInfo) == 32, "timestamp pool info size");
