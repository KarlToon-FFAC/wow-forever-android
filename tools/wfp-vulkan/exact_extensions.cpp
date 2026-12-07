// Adapted from GameNative/vk-layer-surface-format commit 607d1adf40fb8bf89bb042ad72cad928d68c2711 (MIT).
// WFP: only exact optional device extension filtering is exposed by the layer.
// VK_LAYER_GAMENATIVE_surface_format
//
// An implicit Vulkan layer that controls which swapchain surface format an
// application ends up using. It sits ABOVE the ICD, so it works with every
// driver/wrapper (wrapper, wrapper-leegao, wrapper-v2, turnip, vortek, ...)
// without rebuilding any of them.
//
// Primary use: fix the "red/blue swapped" tint by steering the app onto the
// channel order that matches what the WSI scans out. This is zero-copy: the
// layer only reorders/overrides format negotiation, it does not touch pixels.
//
// Three modes (env GAMENATIVE_SF_MODE):
//   prefer  (default) - reorder vkGetPhysicalDeviceSurfaceFormats* so the
//                       target channel order is first. Most apps pick [0].
//   filter            - same, but also hide the non-target orders entirely.
//   force             - rewrite VkSwapchainCreateInfoKHR::imageFormat to the
//                       target order at creation. Adds MUTABLE_FORMAT + an
//                       image-format-list so any view the app makes in its
//                       originally requested format stays valid (zero-copy).
//
// Target order (env GAMENATIVE_SF_TARGET): "rgba8" (default) or "bgra8".
//
// The layer is gated by the manifest's enable_environment
// (ENABLE_SURFACE_FORMAT_LAYER=1), so it is completely inert unless requested.

#include <vulkan/vulkan.h>
#include <vulkan/vk_layer.h>

#include <cstdarg>
#include <cstdlib>
#include <cstring>
#include <cstdio>
#include <strings.h>  // strcasecmp
#include <algorithm>
#include <string_view>
#include <mutex>
#include <unordered_map>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#endif

#define SF_LOG_TAG "wfp_exact_extensions"

#ifndef VK_LAYER_EXPORT
#define VK_LAYER_EXPORT __attribute__((visibility("default")))
#endif

namespace {

// ---------------------------------------------------------------------------
// Config
// ---------------------------------------------------------------------------
enum class Mode { Prefer, Filter, Force };

struct Config {
    // Default is Filter, not Prefer: DXVK (and others) pick a surface format
    // from their OWN priority list filtered by support, ignoring the order the
    // surface advertises. Merely reordering (Prefer) therefore changes nothing
    // for DXVK. Filter removes the non-target order so the app cannot pick it.
    Mode mode = Mode::Filter;
    bool targetBGRA = false;  // false => RGBA order, true => BGRA order
    bool verbose = false;
};

Config g_config;
std::once_flag g_configOnce;

void loadConfig() {
    const char* target = std::getenv("GAMENATIVE_SF_TARGET");
    if (target && strcasecmp(target, "bgra8") == 0) g_config.targetBGRA = true;
    else g_config.targetBGRA = false;  // default rgba8

    const char* mode = std::getenv("GAMENATIVE_SF_MODE");
    if (mode && strcasecmp(mode, "prefer") == 0) g_config.mode = Mode::Prefer;
    else if (mode && strcasecmp(mode, "force") == 0) g_config.mode = Mode::Force;
    else g_config.mode = Mode::Filter;  // default

    const char* v = std::getenv("GAMENATIVE_SF_VERBOSE");
    g_config.verbose = v && std::atoi(v) != 0;
}

const Config& config() {
    std::call_once(g_configOnce, loadConfig);
    return g_config;
}

// Emit to logcat (Android) and stderr. `force` ignores verbose gating so a
// single "layer active" line always lands — the smoking gun for pickup.
void emit(bool force, const char* fmt, va_list ap) {
    char buf[512];
    vsnprintf(buf, sizeof(buf), fmt, ap);
#ifdef __ANDROID__
    __android_log_print(force ? ANDROID_LOG_WARN : ANDROID_LOG_INFO,
                        SF_LOG_TAG, "%s", buf);
#endif
    fprintf(stderr, "[" SF_LOG_TAG "] %s\n", buf);
}

void logf(const char* fmt, ...) {
    if (!config().verbose) return;
    va_list ap;
    va_start(ap, fmt);
    emit(false, fmt, ap);
    va_end(ap);
}

// Always emitted (not gated by verbose) — use sparingly.
void logAlways(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    emit(true, fmt, ap);
    va_end(ap);
}

// ---------------------------------------------------------------------------
// Format helpers (only the 32-bit RGBA/BGRA pairs are in scope)
// ---------------------------------------------------------------------------
bool isRGBAOrder(VkFormat f) {
    return f == VK_FORMAT_R8G8B8A8_UNORM || f == VK_FORMAT_R8G8B8A8_SRGB;
}
bool isBGRAOrder(VkFormat f) {
    return f == VK_FORMAT_B8G8R8A8_UNORM || f == VK_FORMAT_B8G8R8A8_SRGB;
}
bool isSwappable(VkFormat f) { return isRGBAOrder(f) || isBGRAOrder(f); }

// Does this format already match the configured target order?
bool matchesTarget(VkFormat f) {
    return config().targetBGRA ? isBGRAOrder(f) : isRGBAOrder(f);
}

// Swap channel order while preserving UNORM/SRGB-ness.
VkFormat swapToTarget(VkFormat f) {
    if (!isSwappable(f)) return f;
    if (config().targetBGRA) {
        if (f == VK_FORMAT_R8G8B8A8_UNORM) return VK_FORMAT_B8G8R8A8_UNORM;
        if (f == VK_FORMAT_R8G8B8A8_SRGB)  return VK_FORMAT_B8G8R8A8_SRGB;
    } else {
        if (f == VK_FORMAT_B8G8R8A8_UNORM) return VK_FORMAT_R8G8B8A8_UNORM;
        if (f == VK_FORMAT_B8G8R8A8_SRGB)  return VK_FORMAT_R8G8B8A8_SRGB;
    }
    return f;  // already target order
}

// ---------------------------------------------------------------------------
// Dispatch tables, keyed by the loader's dispatch pointer.
// ---------------------------------------------------------------------------
void* dispatchKey(void* handle) { return *reinterpret_cast<void**>(handle); }

struct InstanceData {
    PFN_vkGetInstanceProcAddr gipa = nullptr;
    VkInstance instance = VK_NULL_HANDLE;
    PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties = nullptr;
    PFN_vkDestroyInstance DestroyInstance = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceFormatsKHR GetPhysicalDeviceSurfaceFormatsKHR = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceFormats2KHR GetPhysicalDeviceSurfaceFormats2KHR = nullptr;
};

struct DeviceData {
    PFN_vkGetDeviceProcAddr gdpa = nullptr;
    PFN_vkDestroyDevice DestroyDevice = nullptr;
    PFN_vkCreateSwapchainKHR CreateSwapchainKHR = nullptr;
};

std::mutex g_mutex;
std::unordered_map<void*, InstanceData> g_instances;
std::unordered_map<void*, DeviceData> g_devices;

InstanceData getInstanceData(void* handle) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_instances[dispatchKey(handle)];
}
DeviceData getDeviceData(void* handle) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_devices[dispatchKey(handle)];
}

template <typename T>
T* findChainInfo(const void* pNext, VkStructureType type, VkLayerFunction func) {
    auto* p = reinterpret_cast<const T*>(pNext);
    while (p && !(p->sType == type && p->function == func))
        p = reinterpret_cast<const T*>(p->pNext);
    return const_cast<T*>(p);
}

// ---------------------------------------------------------------------------
// WFP exact optional-extension filtering. Never use substring matching.
// Only enumerate filtering; no spoofing of required capabilities.
constexpr bool blocked(std::string_view name) {
    return name == "VK_KHR_swapchain_mutable_format";
}
static_assert(blocked("VK_KHR_swapchain_mutable_format"));
static_assert(!blocked("VK_KHR_swapchain"));
static_assert(!blocked("VK_KHR_image_format_list"));
static_assert(!blocked("VK_KHR_swapchain_mutable_format_extra"));

VKAPI_ATTR VkResult VKAPI_CALL
EnumerateDeviceExtensionProperties(VkPhysicalDevice physicalDevice, const char* layerName,
                                   uint32_t* count, VkExtensionProperties* properties) {
    auto inst = getInstanceData(physicalDevice);
    auto down = inst.EnumerateDeviceExtensionProperties;
    if (!down || !count) return VK_ERROR_INITIALIZATION_FAILED;
    if (layerName) return down(physicalDevice, layerName, count, properties);

    std::vector<VkExtensionProperties> all;
    VkResult result = VK_INCOMPLETE;
    for (int attempt=0; attempt<4 && result==VK_INCOMPLETE; ++attempt) {
        uint32_t n=0;
        result=down(physicalDevice, nullptr, &n, nullptr);
        if (result != VK_SUCCESS) return result;
        if (!n) { *count=0; return VK_SUCCESS; }
        all.resize(n);
        result=down(physicalDevice, nullptr, &n, all.data());
        if (result==VK_SUCCESS) all.resize(n);
    }
    if (result != VK_SUCCESS) return result;
    bool required=false, optional=false;
    for (const auto& ext: all) {
        required |= std::strcmp(ext.extensionName, "VK_KHR_swapchain")==0;
        optional |= blocked(ext.extensionName);
    }
    if (required && optional) {
        all.erase(std::remove_if(all.begin(), all.end(), [](const auto& ext) {
            return blocked(ext.extensionName);
        }), all.end());
    }
    logAlways("extensions required_swapchain=%d mutable_before=%d mutable_after=%d",
              int(required), int(optional), int(optional && !required));
    if (!properties) { *count=uint32_t(all.size()); return VK_SUCCESS; }
    const uint32_t written=std::min(*count,uint32_t(all.size()));
    std::copy_n(all.begin(),written,properties);
    *count=written;
    return written==all.size() ? VK_SUCCESS : VK_INCOMPLETE;
}

// ---------------------------------------------------------------------------
// Surface-format query interception (prefer / filter modes)
// ---------------------------------------------------------------------------

// Reorder so target-order formats come first; if filtering, drop the rest
// (but never drop everything).
void applyPreferOrFilter(std::vector<VkSurfaceFormatKHR>& formats) {
    if (config().mode == Mode::Force) return;  // force acts at swapchain create

    std::vector<VkSurfaceFormatKHR> preferred, others;
    for (const auto& sf : formats) {
        if (matchesTarget(sf.format)) preferred.push_back(sf);
        else others.push_back(sf);
    }
    if (preferred.empty()) return;  // nothing to steer toward; leave untouched

    size_t before = formats.size();
    formats.clear();
    formats.insert(formats.end(), preferred.begin(), preferred.end());
    if (config().mode == Mode::Prefer)
        formats.insert(formats.end(), others.begin(), others.end());
    // Mode::Filter keeps only the preferred ones.
    logf("surface formats: %zu -> %zu (%s; first now 0x%x)", before, formats.size(),
         config().mode == Mode::Filter ? "filtered" : "reordered",
         formats.empty() ? 0 : formats.front().format);
}

VKAPI_ATTR VkResult VKAPI_CALL
GetPhysicalDeviceSurfaceFormatsKHR(VkPhysicalDevice physicalDevice, VkSurfaceKHR surface,
                                   uint32_t* pCount, VkSurfaceFormatKHR* pSurfaceFormats) {
    InstanceData inst = getInstanceData(physicalDevice);
    auto down = inst.GetPhysicalDeviceSurfaceFormatsKHR;

    // Query the full list from below, then rewrite.
    uint32_t n = 0;
    VkResult r = down(physicalDevice, surface, &n, nullptr);
    if (r < 0) return r;
    std::vector<VkSurfaceFormatKHR> all(n);
    if (n) {
        r = down(physicalDevice, surface, &n, all.data());
        if (r < 0) return r;
        all.resize(n);
    }
    applyPreferOrFilter(all);

    if (!pSurfaceFormats) {
        *pCount = static_cast<uint32_t>(all.size());
        return VK_SUCCESS;
    }
    uint32_t toWrite = static_cast<uint32_t>(all.size());
    VkResult ret = VK_SUCCESS;
    if (*pCount < toWrite) { toWrite = *pCount; ret = VK_INCOMPLETE; }
    for (uint32_t i = 0; i < toWrite; ++i) pSurfaceFormats[i] = all[i];
    *pCount = toWrite;
    return ret;
}

VKAPI_ATTR VkResult VKAPI_CALL
GetPhysicalDeviceSurfaceFormats2KHR(VkPhysicalDevice physicalDevice,
                                    const VkPhysicalDeviceSurfaceInfo2KHR* pSurfaceInfo,
                                    uint32_t* pCount, VkSurfaceFormat2KHR* pSurfaceFormats) {
    InstanceData inst = getInstanceData(physicalDevice);
    auto down = inst.GetPhysicalDeviceSurfaceFormats2KHR;

    uint32_t n = 0;
    VkResult r = down(physicalDevice, pSurfaceInfo, &n, nullptr);
    if (r < 0) return r;
    std::vector<VkSurfaceFormat2KHR> all(n);
    for (auto& e : all) { e.sType = VK_STRUCTURE_TYPE_SURFACE_FORMAT_2_KHR; e.pNext = nullptr; }
    if (n) {
        r = down(physicalDevice, pSurfaceInfo, &n, all.data());
        if (r < 0) return r;
        all.resize(n);
    }

    std::vector<VkSurfaceFormatKHR> flat;
    flat.reserve(all.size());
    for (const auto& e : all) flat.push_back(e.surfaceFormat);
    applyPreferOrFilter(flat);

    if (!pSurfaceFormats) {
        *pCount = static_cast<uint32_t>(flat.size());
        return VK_SUCCESS;
    }
    uint32_t toWrite = static_cast<uint32_t>(flat.size());
    VkResult ret = VK_SUCCESS;
    if (*pCount < toWrite) { toWrite = *pCount; ret = VK_INCOMPLETE; }
    for (uint32_t i = 0; i < toWrite; ++i) {
        pSurfaceFormats[i].sType = VK_STRUCTURE_TYPE_SURFACE_FORMAT_2_KHR;
        pSurfaceFormats[i].surfaceFormat = flat[i];
    }
    *pCount = toWrite;
    return ret;
}

// ---------------------------------------------------------------------------
// Swapchain creation interception (force mode, zero-copy override)
// ---------------------------------------------------------------------------
VKAPI_ATTR VkResult VKAPI_CALL
CreateSwapchainKHR(VkDevice device, const VkSwapchainCreateInfoKHR* pCreateInfo,
                   const VkAllocationCallbacks* pAllocator, VkSwapchainKHR* pSwapchain) {
    DeviceData dev = getDeviceData(device);

    if (config().mode != Mode::Force || !isSwappable(pCreateInfo->imageFormat) ||
        matchesTarget(pCreateInfo->imageFormat)) {
        return dev.CreateSwapchainKHR(device, pCreateInfo, pAllocator, pSwapchain);
    }

    VkFormat original = pCreateInfo->imageFormat;
    VkFormat target = swapToTarget(original);
    VkFormat compat[2] = { target, original };

    // Mutable + format list so an app view in `original` over `target` storage
    // is legal (both are in the 32-bit compatibility class) -> zero-copy swap.
    VkImageFormatListCreateInfo formatList{};
    formatList.sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_LIST_CREATE_INFO;
    formatList.pNext = pCreateInfo->pNext;
    formatList.viewFormatCount = 2;
    formatList.pViewFormats = compat;

    VkSwapchainCreateInfoKHR info = *pCreateInfo;
    info.pNext = &formatList;
    info.flags |= VK_SWAPCHAIN_CREATE_MUTABLE_FORMAT_BIT_KHR;
    info.imageFormat = target;

    logf("force: swapchain imageFormat 0x%x -> 0x%x", original, target);
    VkResult r = dev.CreateSwapchainKHR(device, &info, pAllocator, pSwapchain);
    if (r != VK_SUCCESS) {
        logf("force path failed (0x%x); retrying unmodified", r);
        return dev.CreateSwapchainKHR(device, pCreateInfo, pAllocator, pSwapchain);
    }
    return r;
}

// ---------------------------------------------------------------------------
// Instance / device lifecycle
// ---------------------------------------------------------------------------
VKAPI_ATTR VkResult VKAPI_CALL CreateInstance(const VkInstanceCreateInfo* pCreateInfo,
                                              const VkAllocationCallbacks* pAllocator,
                                              VkInstance* pInstance) {
    auto* chain = findChainInfo<VkLayerInstanceCreateInfo>(
        pCreateInfo->pNext, VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO, VK_LAYER_LINK_INFO);
    if (!chain || !chain->u.pLayerInfo) return VK_ERROR_INITIALIZATION_FAILED;

    PFN_vkGetInstanceProcAddr nextGIPA = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    auto createInstance =
        reinterpret_cast<PFN_vkCreateInstance>(nextGIPA(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!createInstance) return VK_ERROR_INITIALIZATION_FAILED;

    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;  // advance for next layer
    VkResult r = createInstance(pCreateInfo, pAllocator, pInstance);
    if (r != VK_SUCCESS) return r;

    InstanceData data;
    data.gipa = nextGIPA;
    data.instance = *pInstance;
    data.EnumerateDeviceExtensionProperties =
        reinterpret_cast<PFN_vkEnumerateDeviceExtensionProperties>(
            nextGIPA(*pInstance,"vkEnumerateDeviceExtensionProperties"));
    data.DestroyInstance =
        reinterpret_cast<PFN_vkDestroyInstance>(nextGIPA(*pInstance, "vkDestroyInstance"));
    data.GetPhysicalDeviceSurfaceFormatsKHR =
        reinterpret_cast<PFN_vkGetPhysicalDeviceSurfaceFormatsKHR>(
            nextGIPA(*pInstance, "vkGetPhysicalDeviceSurfaceFormatsKHR"));
    data.GetPhysicalDeviceSurfaceFormats2KHR =
        reinterpret_cast<PFN_vkGetPhysicalDeviceSurfaceFormats2KHR>(
            nextGIPA(*pInstance, "vkGetPhysicalDeviceSurfaceFormats2KHR"));

    std::lock_guard<std::mutex> lock(g_mutex);
    g_instances[dispatchKey(*pInstance)] = data;
    logAlways("ACTIVE: exact optional extension enumeration only; surface formats untouched");
    return VK_SUCCESS;
}

VKAPI_ATTR void VKAPI_CALL DestroyInstance(VkInstance instance,
                                           const VkAllocationCallbacks* pAllocator) {
    InstanceData inst = getInstanceData(instance);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_instances.erase(dispatchKey(instance));
    }
    if (inst.DestroyInstance) inst.DestroyInstance(instance, pAllocator);
}

VKAPI_ATTR VkResult VKAPI_CALL CreateDevice(VkPhysicalDevice physicalDevice,
                                            const VkDeviceCreateInfo* pCreateInfo,
                                            const VkAllocationCallbacks* pAllocator,
                                            VkDevice* pDevice) {
    auto* chain = findChainInfo<VkLayerDeviceCreateInfo>(
        pCreateInfo->pNext, VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO, VK_LAYER_LINK_INFO);
    if (!chain || !chain->u.pLayerInfo) return VK_ERROR_INITIALIZATION_FAILED;

    PFN_vkGetInstanceProcAddr nextGIPA = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr nextGDPA = chain->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    auto createDevice =
        reinterpret_cast<PFN_vkCreateDevice>(nextGIPA(getInstanceData(physicalDevice).instance, "vkCreateDevice"));
    if (!createDevice) return VK_ERROR_INITIALIZATION_FAILED;

    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;
    VkResult r = createDevice(physicalDevice, pCreateInfo, pAllocator, pDevice);
    if (r != VK_SUCCESS) return r;

    DeviceData data;
    data.gdpa = nextGDPA;
    data.DestroyDevice =
        reinterpret_cast<PFN_vkDestroyDevice>(nextGDPA(*pDevice, "vkDestroyDevice"));
    data.CreateSwapchainKHR =
        reinterpret_cast<PFN_vkCreateSwapchainKHR>(nextGDPA(*pDevice, "vkCreateSwapchainKHR"));

    std::lock_guard<std::mutex> lock(g_mutex);
    g_devices[dispatchKey(*pDevice)] = data;
    return VK_SUCCESS;
}

VKAPI_ATTR void VKAPI_CALL DestroyDevice(VkDevice device,
                                         const VkAllocationCallbacks* pAllocator) {
    DeviceData dev = getDeviceData(device);
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_devices.erase(dispatchKey(device));
    }
    if (dev.DestroyDevice) dev.DestroyDevice(device, pAllocator);
}

// ---------------------------------------------------------------------------
// proc-addr dispatch
// ---------------------------------------------------------------------------
#define INTERCEPT(name) \
    if (std::strcmp(pName, "vk" #name) == 0) return reinterpret_cast<PFN_vkVoidFunction>(name);

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetDeviceProcAddr(VkDevice device, const char* pName);

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetInstanceProcAddr(VkInstance instance,
                                                             const char* pName) {
    INTERCEPT(GetInstanceProcAddr);
    INTERCEPT(CreateInstance);
    INTERCEPT(DestroyInstance);
    INTERCEPT(CreateDevice);
    INTERCEPT(GetDeviceProcAddr);
    INTERCEPT(EnumerateDeviceExtensionProperties);
    INTERCEPT(DestroyDevice);

    if (instance == VK_NULL_HANDLE) return nullptr;
    InstanceData inst = getInstanceData(instance);
    return inst.gipa ? inst.gipa(instance, pName) : nullptr;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL GetDeviceProcAddr(VkDevice device, const char* pName) {
    INTERCEPT(GetDeviceProcAddr);
    INTERCEPT(DestroyDevice);

    if (device == VK_NULL_HANDLE) return nullptr;
    DeviceData dev = getDeviceData(device);
    return dev.gdpa ? dev.gdpa(device, pName) : nullptr;
}

}  // namespace

// ---------------------------------------------------------------------------
// Loader interface
// ---------------------------------------------------------------------------
extern "C" {

VK_LAYER_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL
VkLayerSF_GetInstanceProcAddr(VkInstance instance, const char* pName) {
    return GetInstanceProcAddr(instance, pName);
}

VK_LAYER_EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL
VkLayerSF_GetDeviceProcAddr(VkDevice device, const char* pName) {
    return GetDeviceProcAddr(device, pName);
}

VK_LAYER_EXPORT VKAPI_ATTR VkResult VKAPI_CALL
vkNegotiateLoaderLayerInterfaceVersion(VkNegotiateLayerInterface* pVersionStruct) {
    if (!pVersionStruct || pVersionStruct->sType != LAYER_NEGOTIATE_INTERFACE_STRUCT)
        return VK_ERROR_INITIALIZATION_FAILED;
    if (pVersionStruct->loaderLayerInterfaceVersion > 2)
        pVersionStruct->loaderLayerInterfaceVersion = 2;
    pVersionStruct->pfnGetInstanceProcAddr = VkLayerSF_GetInstanceProcAddr;
    pVersionStruct->pfnGetDeviceProcAddr = VkLayerSF_GetDeviceProcAddr;
    pVersionStruct->pfnGetPhysicalDeviceProcAddr = nullptr;
    return VK_SUCCESS;
}

}  // extern "C"
