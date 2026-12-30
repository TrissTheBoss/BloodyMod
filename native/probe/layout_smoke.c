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
