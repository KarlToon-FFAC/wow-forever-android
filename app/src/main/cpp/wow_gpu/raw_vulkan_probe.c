/* Stock Android Vulkan probe. Standalone PIE, no Wine, wrapper or Turnip.
 * stdout is a bounded key=value protocol; no user/game/account data.
 */
#ifdef __ANDROID__
#define VK_USE_PLATFORM_ANDROID_KHR
#endif
#include <vulkan/vulkan.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>

#define MAX_DEVICES 16
#define MAX_QUEUES 128
#define MAX_EXT 512
#define OUT_U(k,v) printf(k "=%u\n",(unsigned)(v))
#define CHECK(stage, expr) do { VkResult r_ = (expr); if(r_ != VK_SUCCESS) return fail(stage,r_); } while(0)
static int fail(const char *stage, VkResult r) {
    printf("failure_stage=%s\nvk_result=%d\nstatus=FAIL\n",stage,(int)r);
    fflush(stdout);
    return 1;
}
static void clean_text(const char *s) {
    for (size_t i=0; i<255 && s[i]; ++i) {
        unsigned char c=(unsigned char)s[i];
        putchar(c>=32 && c<=126 && c!='=' ? c : '?');
    }
}
static const char *dtype(VkPhysicalDeviceType t) {
    switch(t) {
        case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "integrated";
        case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "discrete";
        case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "virtual";
        case VK_PHYSICAL_DEVICE_TYPE_CPU: return "cpu";
        default: return "other";
    }
}
#include "texture_probe.h"
#ifdef __ANDROID__
#include "ahb_probe.h"
#endif

int main(int argc,char **argv) {
    setvbuf(stdout,NULL,_IONBF,0);
    #ifdef WFP_HOST_TEST
    (void)argc;(void)argv;
    puts("schema=1\nscope=host-software-test");
#else
    int ahb_mode=argc==2 && !strcmp(argv[1],"--ahb");
    if(argc!=1 && !ahb_mode) return 64;
    puts(ahb_mode?"schema=1\nscope=android-ahb":"schema=1\nscope=android-system");
#endif
    uint32_t loader=VK_API_VERSION_1_0;
    PFN_vkEnumerateInstanceVersion enumerate_version =
        (PFN_vkEnumerateInstanceVersion)vkGetInstanceProcAddr(VK_NULL_HANDLE,"vkEnumerateInstanceVersion");
    if (enumerate_version) CHECK("loader_version",enumerate_version(&loader));
    OUT_U("loader_api",loader);
    uint32_t requested=loader<VK_API_VERSION_1_3?loader:VK_API_VERSION_1_3;
    VkApplicationInfo app={.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName="WFP raw probe",.apiVersion=requested};
    VkInstanceCreateInfo ici={.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,.pApplicationInfo=&app};
    VkInstance instance=VK_NULL_HANDLE;
    CHECK("create_instance",vkCreateInstance(&ici,NULL,&instance));
    uint32_t n=0;
    CHECK("enumerate_devices_count",vkEnumeratePhysicalDevices(instance,&n,NULL));
    OUT_U("device_count",n);
    if(n==0 || n>MAX_DEVICES) return fail("device_count",VK_ERROR_INITIALIZATION_FAILED);
    VkPhysicalDevice devices[MAX_DEVICES];
    CHECK("enumerate_devices",vkEnumeratePhysicalDevices(instance,&n,devices));
    if(n!=1) {
        for(uint32_t i=0;i<n;++i) {
            VkPhysicalDeviceProperties p; vkGetPhysicalDeviceProperties(devices[i],&p);
            printf("device_%u=",i);clean_text(p.deviceName);putchar('\n');
            printf("device_%u_api=%u\n",i,p.apiVersion);
        }
        return fail("ambiguous_physical_device",VK_ERROR_INITIALIZATION_FAILED);
    }
    VkPhysicalDevice physical=devices[0];
    VkPhysicalDeviceProperties props; vkGetPhysicalDeviceProperties(physical,&props);
    printf("device_name=");clean_text(props.deviceName);putchar('\n');
    printf("device_type=%s\n",dtype(props.deviceType));
    OUT_U("physical_api",props.apiVersion);
    OUT_U("vendor_id",props.vendorID); OUT_U("device_id",props.deviceID);
    OUT_U("driver_version",props.driverVersion);
    printf("pipeline_cache_uuid=");
    for(unsigned i=0;i<VK_UUID_SIZE;++i) printf("%02x",props.pipelineCacheUUID[i]);
    putchar('\n');
    OUT_U("max_image_2d",props.limits.maxImageDimension2D);
    OUT_U("max_bound_descriptor_sets",props.limits.maxBoundDescriptorSets);
    OUT_U("max_per_stage_sampled_images",props.limits.maxPerStageDescriptorSampledImages);
    OUT_U("max_draw_indirect_count",props.limits.maxDrawIndirectCount);
#ifndef WFP_HOST_TEST
    if(props.deviceType==VK_PHYSICAL_DEVICE_TYPE_CPU)
        return fail("software_device",VK_ERROR_FEATURE_NOT_PRESENT);
#endif
    VkPhysicalDeviceFeatures f; vkGetPhysicalDeviceFeatures(physical,&f);
    OUT_U("feature_robustBufferAccess",f.robustBufferAccess);
    OUT_U("feature_textureCompressionBC",f.textureCompressionBC);
    OUT_U("feature_textureCompressionASTC_LDR",f.textureCompressionASTC_LDR);
    OUT_U("feature_geometryShader",f.geometryShader);
    OUT_U("feature_tessellationShader",f.tessellationShader);
    OUT_U("feature_multiDrawIndirect",f.multiDrawIndirect);
    OUT_U("feature_drawIndirectFirstInstance",f.drawIndirectFirstInstance);
    OUT_U("feature_shaderInt64",f.shaderInt64);
    PFN_vkGetPhysicalDeviceFeatures2 get_features2 =
        (PFN_vkGetPhysicalDeviceFeatures2)vkGetInstanceProcAddr(instance,"vkGetPhysicalDeviceFeatures2");
    if(get_features2 && requested>=VK_API_VERSION_1_1 && props.apiVersion>=VK_API_VERSION_1_1) {
        VkPhysicalDeviceFeatures2 f2={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
        VkPhysicalDeviceVulkan12Features f12={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
        VkPhysicalDeviceVulkan13Features f13={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
        if(requested>=VK_API_VERSION_1_2 && props.apiVersion>=VK_API_VERSION_1_2) {
            f2.pNext=&f12;
            if(requested>=VK_API_VERSION_1_3 && props.apiVersion>=VK_API_VERSION_1_3) f12.pNext=&f13;
        }
        get_features2(physical,&f2);
        if(f2.pNext) {
            OUT_U("feature_timelineSemaphore",f12.timelineSemaphore);
            OUT_U("feature_vulkanMemoryModel",f12.vulkanMemoryModel);
            OUT_U("feature_hostQueryReset",f12.hostQueryReset);
            OUT_U("feature_descriptorIndexing",f12.descriptorIndexing);
        }
        if(f12.pNext) {
            OUT_U("feature_synchronization2",f13.synchronization2);
            OUT_U("feature_dynamicRendering",f13.dynamicRendering);
            OUT_U("feature_maintenance4",f13.maintenance4);
            OUT_U("feature_shaderDemoteToHelperInvocation",f13.shaderDemoteToHelperInvocation);
        }
    }
    uint32_t ext_count=0;
    CHECK("enumerate_extensions_count",vkEnumerateDeviceExtensionProperties(physical,NULL,&ext_count,NULL));
    if(ext_count>MAX_EXT) return fail("extension_limit",VK_ERROR_INITIALIZATION_FAILED);
    VkExtensionProperties ext[MAX_EXT];
    CHECK("enumerate_extensions",vkEnumerateDeviceExtensionProperties(physical,NULL,&ext_count,ext));
    OUT_U("extension_count",ext_count);
    for(uint32_t i=0;i<ext_count;++i) {
        printf("extension_%u=",i);clean_text(ext[i].extensionName);putchar('\n');
    }
    const VkFormat formats[]={VK_FORMAT_BC1_RGB_UNORM_BLOCK,VK_FORMAT_BC1_RGB_SRGB_BLOCK,
        VK_FORMAT_BC1_RGBA_UNORM_BLOCK,VK_FORMAT_BC1_RGBA_SRGB_BLOCK,VK_FORMAT_BC2_UNORM_BLOCK,VK_FORMAT_BC2_SRGB_BLOCK,
        VK_FORMAT_BC3_UNORM_BLOCK,VK_FORMAT_BC3_SRGB_BLOCK,VK_FORMAT_BC4_UNORM_BLOCK,VK_FORMAT_BC4_SNORM_BLOCK,
        VK_FORMAT_BC5_UNORM_BLOCK,VK_FORMAT_BC5_SNORM_BLOCK,VK_FORMAT_BC6H_UFLOAT_BLOCK,VK_FORMAT_BC6H_SFLOAT_BLOCK,
        VK_FORMAT_BC7_UNORM_BLOCK,VK_FORMAT_BC7_SRGB_BLOCK};
    const char *names[]={"bc1_rgb","bc1_rgb_srgb","bc1_rgba","bc1_rgba_srgb","bc2","bc2_srgb","bc3","bc3_srgb",
        "bc4","bc4_snorm","bc5","bc5_snorm","bc6h_ufloat","bc6h_sfloat","bc7","bc7_srgb"};
    for(unsigned i=0;i<sizeof(formats)/sizeof(formats[0]);++i) {
        VkFormatProperties fp;vkGetPhysicalDeviceFormatProperties(physical,formats[i],&fp);
        printf("format_%s_optimal=0x%x\n",names[i],(unsigned)fp.optimalTilingFeatures);
    }
    uint32_t qn=0;vkGetPhysicalDeviceQueueFamilyProperties(physical,&qn,NULL);
    if(qn==0 || qn>MAX_QUEUES) return fail("queue_count",VK_ERROR_INITIALIZATION_FAILED);
    VkQueueFamilyProperties qs[MAX_QUEUES]; vkGetPhysicalDeviceQueueFamilyProperties(physical,&qn,qs);
    OUT_U("queue_count",qn);
    uint32_t graphics=UINT32_MAX, graphics_compute=UINT32_MAX;
    for(uint32_t i=0;i<qn;++i) {
        printf("queue_%u_flags=0x%x\n",i,(unsigned)qs[i].queueFlags);
        printf("queue_%u_count=%u\n",i,qs[i].queueCount);
        if(graphics==UINT32_MAX && qs[i].queueCount && (qs[i].queueFlags&VK_QUEUE_GRAPHICS_BIT)) graphics=i;
        if(graphics_compute==UINT32_MAX && qs[i].queueCount &&
            (qs[i].queueFlags&(VK_QUEUE_GRAPHICS_BIT|VK_QUEUE_COMPUTE_BIT))==(VK_QUEUE_GRAPHICS_BIT|VK_QUEUE_COMPUTE_BIT)) graphics_compute=i;
    }
    if(graphics==UINT32_MAX) return fail("no_graphics_queue",VK_ERROR_FEATURE_NOT_PRESENT);
    if(graphics_compute!=UINT32_MAX) graphics=graphics_compute;
    OUT_U("graphics_queue",graphics);
    OUT_U("graphics_queue_compute",(qs[graphics].queueFlags&VK_QUEUE_COMPUTE_BIT)!=0);
    VkPhysicalDeviceMemoryProperties mp;vkGetPhysicalDeviceMemoryProperties(physical,&mp);
    OUT_U("memory_heap_count",mp.memoryHeapCount);
    for(uint32_t i=0;i<mp.memoryHeapCount;++i)
        printf("heap_%u_bytes=%llu\n",i,(unsigned long long)mp.memoryHeaps[i].size);
#ifdef __ANDROID__
    if(ahb_mode) return ahb_suite(instance,physical,props.apiVersion,requested,graphics,&mp,ext,ext_count);
#endif
    float priority=1.0f;
    VkDeviceQueueCreateInfo qi={.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
        .queueFamilyIndex=graphics,.queueCount=1,.pQueuePriorities=&priority};
    VkPhysicalDeviceFeatures enabled={.textureCompressionBC=f.textureCompressionBC};
    VkDeviceCreateInfo di={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,.queueCreateInfoCount=1,.pQueueCreateInfos=&qi,.pEnabledFeatures=&enabled};
    VkDevice dev=VK_NULL_HANDLE;CHECK("create_device",vkCreateDevice(physical,&di,NULL,&dev));
    VkQueue queue=VK_NULL_HANDLE;vkGetDeviceQueue(dev,graphics,0,&queue);
    if(!queue) return fail("null_graphics_queue",VK_ERROR_INITIALIZATION_FAILED);
    /* Real GPU transfer and CPU readback, not just a successful device handle. */
    VkBufferCreateInfo bi={.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,.size=4096,
        .usage=VK_BUFFER_USAGE_TRANSFER_DST_BIT,.sharingMode=VK_SHARING_MODE_EXCLUSIVE};
    VkBuffer buffer=VK_NULL_HANDLE; CHECK("create_buffer",vkCreateBuffer(dev,&bi,NULL,&buffer));
    VkMemoryRequirements req;vkGetBufferMemoryRequirements(dev,buffer,&req);
    uint32_t memtype=UINT32_MAX;
    for(uint32_t i=0;i<mp.memoryTypeCount;++i)
        if((req.memoryTypeBits&(1u<<i)) &&
            (mp.memoryTypes[i].propertyFlags&VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) &&
            (mp.memoryTypes[i].propertyFlags&VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)){memtype=i;break;}
    if(memtype==UINT32_MAX) return fail("host_coherent_memory",VK_ERROR_FEATURE_NOT_PRESENT);
    VkMemoryAllocateInfo ai={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
        .allocationSize=req.size,.memoryTypeIndex=memtype};
    VkDeviceMemory mem=VK_NULL_HANDLE;CHECK("allocate_memory",vkAllocateMemory(dev,&ai,NULL,&mem));
    CHECK("bind_buffer",vkBindBufferMemory(dev,buffer,mem,0));
    void *mapped=NULL;CHECK("map_memory",vkMapMemory(dev,mem,0,4096,0,&mapped));
    if(!mapped) return fail("null_mapped_memory",VK_ERROR_MEMORY_MAP_FAILED);
    memset(mapped,0,4096);
    VkCommandPoolCreateInfo pi={.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,.queueFamilyIndex=graphics};
    VkCommandPool pool=VK_NULL_HANDLE;CHECK("create_command_pool",vkCreateCommandPool(dev,&pi,NULL,&pool));
    VkCommandBufferAllocateInfo cai={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,.commandPool=pool,
        .level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=1};
    VkCommandBuffer cmd=VK_NULL_HANDLE;CHECK("allocate_command_buffer",vkAllocateCommandBuffers(dev,&cai,&cmd));
    VkCommandBufferBeginInfo begin={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    CHECK("begin_command_buffer",vkBeginCommandBuffer(cmd,&begin));
    vkCmdFillBuffer(cmd,buffer,0,4096,0x5a17c0deu);
    VkBufferMemoryBarrier barrier={.sType=VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER,
        .srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT,.dstAccessMask=VK_ACCESS_HOST_READ_BIT,
        .srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .buffer=buffer,.offset=0,.size=4096};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,0,NULL,1,&barrier,0,NULL);
    CHECK("end_command_buffer",vkEndCommandBuffer(cmd));
    VkFenceCreateInfo fi={.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    VkFence fence=VK_NULL_HANDLE;CHECK("create_fence",vkCreateFence(dev,&fi,NULL,&fence));
    VkSubmitInfo si={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO,.commandBufferCount=1,.pCommandBuffers=&cmd};
    CHECK("queue_submit",vkQueueSubmit(queue,1,&si,fence));
    CHECK("wait_fence",vkWaitForFences(dev,1,&fence,VK_TRUE,3000000000ULL));
    const volatile uint32_t *words=(const volatile uint32_t*)mapped;
    for(unsigned i=0;i<1024;++i) if(words[i]!=0x5a17c0deu)
        return fail("readback_mismatch",VK_ERROR_UNKNOWN);
    vkUnmapMemory(dev,mem);vkDestroyFence(dev,fence,NULL);vkDestroyCommandPool(dev,pool,NULL);
    vkDestroyBuffer(dev,buffer,NULL);vkFreeMemory(dev,mem,NULL);
    puts("transfer_readback=PASS");
    if(qs[graphics].queueFlags&VK_QUEUE_COMPUTE_BIT) {
        if(texture_suite(physical,dev,queue,graphics,&mp,enabled.textureCompressionBC))
            return fail("texture_suite",VK_ERROR_UNKNOWN);
    } else {
        puts("sample_rgba8=SKIP_QUEUE\nsample_bc1=SKIP_QUEUE\nsample_bc2=SKIP_QUEUE\nsample_bc3=SKIP_QUEUE");
    }
    vkDestroyDevice(dev,NULL);vkDestroyInstance(instance,NULL);
    puts("status=PASS");
    return 0;
}
