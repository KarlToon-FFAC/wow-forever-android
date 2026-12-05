/* Android external-memory image import and GPU readback.
 * No producer/consumer or display ownership transfer: AHB has not been used
 * by any external producer. This tests fresh image import, NOT WSI or AHB present.
 */
#include <android/hardware_buffer.h>

static int ahb_has_extension(const VkExtensionProperties *ext,uint32_t count,const char *name) {
    for(uint32_t i=0;i<count;++i) if(!strcmp(ext[i].extensionName,name)) return 1;
    return 0;
}
static int ahb_skip(const char *why) {
    printf("ahb_reason=%s\nahb_import=SKIP\nstatus=PARTIAL\n",why);
    return 2;
}

static int ahb_suite(VkInstance instance,VkPhysicalDevice physical,uint32_t api,uint32_t requested,
                     uint32_t family,const VkPhysicalDeviceMemoryProperties *mp,
                     const VkExtensionProperties *ext,uint32_t ext_count) {
    if(api<VK_API_VERSION_1_1 || requested<VK_API_VERSION_1_1) return ahb_skip("requires_vulkan_1_1");
    if(!ahb_has_extension(ext,ext_count,VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) ||
       !ahb_has_extension(ext,ext_count,VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME))
        return ahb_skip("missing_ahb_or_foreign_queue_extension");
    PFN_vkGetPhysicalDeviceImageFormatProperties2 get_ifp=
        (PFN_vkGetPhysicalDeviceImageFormatProperties2)vkGetInstanceProcAddr(instance,"vkGetPhysicalDeviceImageFormatProperties2");
    if(!get_ifp) return fail("ahb_image_format_proc",VK_ERROR_INITIALIZATION_FAILED);
    const VkImageUsageFlags usage=VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    VkPhysicalDeviceExternalImageFormatInfo external={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO,
        .handleType=VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
    VkPhysicalDeviceImageFormatInfo2 query={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2,
        .pNext=&external,.format=VK_FORMAT_R8G8B8A8_UNORM,.type=VK_IMAGE_TYPE_2D,
        .tiling=VK_IMAGE_TILING_OPTIMAL,.usage=usage};
    VkAndroidHardwareBufferUsageANDROID android_usage={.sType=VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_USAGE_ANDROID};
    VkExternalImageFormatProperties external_props={.sType=VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES,.pNext=&android_usage};
    VkImageFormatProperties2 fmt={.sType=VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2,.pNext=&external_props};
    VkResult r=get_ifp(physical,&query,&fmt);
    if(r==VK_ERROR_FORMAT_NOT_SUPPORTED) return ahb_skip("rgba8_external_image_format");
    if(r!=VK_SUCCESS) return fail("ahb_image_format",r);
    OUT_U("ahb_external_features",external_props.externalMemoryProperties.externalMemoryFeatures);
    if(!(external_props.externalMemoryProperties.externalMemoryFeatures&VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT))
        return ahb_skip("external_image_not_importable");
    printf("ahb_usage=0x%llx\n",(unsigned long long)android_usage.androidHardwareBufferUsage);
    if(!(android_usage.androidHardwareBufferUsage&AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT))
        return fail("ahb_usage_missing_color_output",VK_ERROR_FEATURE_NOT_PRESENT);
    AHardwareBuffer_Desc desc={.width=16,.height=16,.layers=1,.format=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
        .usage=android_usage.androidHardwareBufferUsage};
    AHardwareBuffer *buffer=NULL;
    int alloc=AHardwareBuffer_allocate(&desc,&buffer);
    if(alloc || !buffer) {
        printf("ahb_allocator_result=%d\n",alloc);
        return fail("ahb_allocate",VK_ERROR_OUT_OF_DEVICE_MEMORY);
    }
    AHardwareBuffer_describe(buffer,&desc);
    OUT_U("ahb_stride",desc.stride);
    float priority=1.0f;
    VkDeviceQueueCreateInfo qi={.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
        .queueFamilyIndex=family,.queueCount=1,.pQueuePriorities=&priority};
    const char *extensions[]={VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME,
        VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME};
    VkDeviceCreateInfo di={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,.queueCreateInfoCount=1,.pQueueCreateInfos=&qi,
        .enabledExtensionCount=2,.ppEnabledExtensionNames=extensions};
    VkDevice dev=VK_NULL_HANDLE;CHECK("ahb_create_device",vkCreateDevice(physical,&di,NULL,&dev));
    PFN_vkGetAndroidHardwareBufferPropertiesANDROID get_props=
        (PFN_vkGetAndroidHardwareBufferPropertiesANDROID)vkGetDeviceProcAddr(dev,"vkGetAndroidHardwareBufferPropertiesANDROID");
    if(!get_props) return fail("ahb_properties_proc",VK_ERROR_INITIALIZATION_FAILED);
    VkAndroidHardwareBufferFormatPropertiesANDROID format={.sType=VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID};
    VkAndroidHardwareBufferPropertiesANDROID props={.sType=VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID,.pNext=&format};
    CHECK("ahb_properties",get_props(dev,buffer,&props));
    printf("ahb_allocation_bytes=%llu\n",(unsigned long long)props.allocationSize);
    OUT_U("ahb_memory_type_bits",props.memoryTypeBits);
    OUT_U("ahb_vk_format",format.format);
    if(format.format!=VK_FORMAT_R8G8B8A8_UNORM || !props.allocationSize)
        return fail("ahb_format_mismatch",VK_ERROR_FORMAT_NOT_SUPPORTED);
    VkExternalMemoryImageCreateInfo ei={.sType=VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
        .handleTypes=VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
    VkImageCreateInfo ii={.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,.pNext=&ei,.imageType=VK_IMAGE_TYPE_2D,
        .format=VK_FORMAT_R8G8B8A8_UNORM,.extent={16,16,1},.mipLevels=1,.arrayLayers=1,.samples=VK_SAMPLE_COUNT_1_BIT,
        .tiling=VK_IMAGE_TILING_OPTIMAL,.usage=usage,.sharingMode=VK_SHARING_MODE_EXCLUSIVE,.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED};
    VkImage image=VK_NULL_HANDLE;CHECK("ahb_create_image",vkCreateImage(dev,&ii,NULL,&image));
    /* AHB external images cannot query image memory requirements before binding.
     * Use the Android buffer's allocationSize/memoryTypeBits and a dedicated import.
     */
    uint32_t type=memory_type(mp,props.memoryTypeBits,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if(type==UINT32_MAX) type=memory_type(mp,props.memoryTypeBits,0);
    if(type==UINT32_MAX) return fail("ahb_memory_type",VK_ERROR_FEATURE_NOT_PRESENT);
    VkMemoryDedicatedAllocateInfo dedicated={.sType=VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO,.image=image};
    VkImportAndroidHardwareBufferInfoANDROID import={.sType=VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID,
        .pNext=&dedicated,.buffer=buffer};
    VkMemoryAllocateInfo ai={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,.pNext=&import,
        .allocationSize=props.allocationSize,.memoryTypeIndex=type};
    VkDeviceMemory mem=VK_NULL_HANDLE;
    CHECK("ahb_import_memory",vkAllocateMemory(dev,&ai,NULL,&mem));
    CHECK("ahb_bind_image",vkBindImageMemory(dev,image,mem,0));
    puts("ahb_import=PASS");
    VkQueue queue=VK_NULL_HANDLE;vkGetDeviceQueue(dev,family,0,&queue);
    if(!queue) return fail("ahb_null_queue",VK_ERROR_INITIALIZATION_FAILED);
    HostBuffer output={0};
    CHECK("ahb_readback_buffer",host_buffer(dev,mp,1024,VK_BUFFER_USAGE_TRANSFER_DST_BIT,&output));
    memset(output.mapped,0,1024);
    VkCommandPoolCreateInfo pi={.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,.queueFamilyIndex=family};
    VkCommandPool pool;CHECK("ahb_command_pool",vkCreateCommandPool(dev,&pi,NULL,&pool));
    VkCommandBufferAllocateInfo cai={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
        .commandPool=pool,.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=1};
    VkCommandBuffer cmd;CHECK("ahb_command_buffer",vkAllocateCommandBuffers(dev,&cai,&cmd));
    VkCommandBufferBeginInfo begin={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    CHECK("ahb_begin",vkBeginCommandBuffer(cmd,&begin));
    VkImageMemoryBarrier ib={.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT,.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED,
        .newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.image=image,.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,0,NULL,0,NULL,1,&ib);
    VkClearColorValue green={{0,1,0,1}};
    vkCmdClearColorImage(cmd,image,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,&green,1,&ib.subresourceRange);
    ib.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;ib.dstAccessMask=VK_ACCESS_TRANSFER_READ_BIT;
    ib.oldLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;ib.newLayout=VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,0,NULL,0,NULL,1,&ib);
    VkBufferImageCopy copy={.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1},.imageExtent={16,16,1}};
    vkCmdCopyImageToBuffer(cmd,image,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,output.handle,1,&copy);
    VkBufferMemoryBarrier bb={.sType=VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER,.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT,
        .dstAccessMask=VK_ACCESS_HOST_READ_BIT,.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.buffer=output.handle,.offset=0,.size=1024};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,0,NULL,1,&bb,0,NULL);
    CHECK("ahb_end",vkEndCommandBuffer(cmd));
    VkFenceCreateInfo fi={.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};VkFence fence;
    CHECK("ahb_fence",vkCreateFence(dev,&fi,NULL,&fence));
    VkSubmitInfo si={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO,.commandBufferCount=1,.pCommandBuffers=&cmd};
    CHECK("ahb_submit",vkQueueSubmit(queue,1,&si,fence));
    CHECK("ahb_wait",vkWaitForFences(dev,1,&fence,VK_TRUE,3000000000ULL));
    const volatile uint32_t *pixels=(const volatile uint32_t*)output.mapped;
    for(unsigned i=0;i<256;++i) if(pixels[i]!=0xff00ff00u) {
        printf("ahb_mismatch_pixel=%u\nahb_actual=0x%08x\n",i,(unsigned)pixels[i]);
        return fail("ahb_pixel_mismatch",VK_ERROR_UNKNOWN);
    }
    vkDestroyFence(dev,fence,NULL);vkDestroyCommandPool(dev,pool,NULL);
    destroy_host_buffer(dev,output);vkDestroyImage(dev,image,NULL);vkFreeMemory(dev,mem,NULL);
    AHardwareBuffer_release(buffer);vkDestroyDevice(dev,NULL);vkDestroyInstance(instance,NULL);
    puts("ahb_readback=PASS\nstatus=PASS");return 0;
}
