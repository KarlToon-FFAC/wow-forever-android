/* One 4x4 image, upload -> compute texelFetch -> SSBO -> host readback.
 * Test endpoints use exact 0/1 values, avoiding interpolation rounding ambiguities.
 * All transient allocations are released on success. On Vulkan failure the
 * standalone process exits; the OS reclaims its resources without a risky idle wait.
 */
#include "texture_shader_spv.h"

typedef struct {
    VkBuffer handle;
    VkDeviceMemory memory;
    void *mapped;
} HostBuffer;

static uint32_t memory_type(const VkPhysicalDeviceMemoryProperties *mp,uint32_t bits,VkMemoryPropertyFlags flags) {
    for(uint32_t i=0;i<mp->memoryTypeCount;++i)
        if((bits&(1u<<i)) && (mp->memoryTypes[i].propertyFlags&flags)==flags) return i;
    return UINT32_MAX;
}

static VkResult host_buffer(VkDevice dev,const VkPhysicalDeviceMemoryProperties *mp,
                            VkDeviceSize bytes,VkBufferUsageFlags usage,HostBuffer *out) {
    VkBufferCreateInfo bi={.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,.size=bytes,
        .usage=usage,.sharingMode=VK_SHARING_MODE_EXCLUSIVE};
    VkResult r=vkCreateBuffer(dev,&bi,NULL,&out->handle);
    if(r!=VK_SUCCESS) return r;
    VkMemoryRequirements req;vkGetBufferMemoryRequirements(dev,out->handle,&req);
    uint32_t type=memory_type(mp,req.memoryTypeBits,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if(type==UINT32_MAX) return VK_ERROR_FEATURE_NOT_PRESENT;
    VkMemoryAllocateInfo ai={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,.allocationSize=req.size,.memoryTypeIndex=type};
    r=vkAllocateMemory(dev,&ai,NULL,&out->memory);if(r!=VK_SUCCESS) return r;
    r=vkBindBufferMemory(dev,out->handle,out->memory,0);if(r!=VK_SUCCESS) return r;
    r=vkMapMemory(dev,out->memory,0,bytes,0,&out->mapped);
    return r==VK_SUCCESS && !out->mapped ? VK_ERROR_MEMORY_MAP_FAILED : r;
}

static void destroy_host_buffer(VkDevice dev,HostBuffer b) {
    vkUnmapMemory(dev,b.memory);vkDestroyBuffer(dev,b.handle,NULL);vkFreeMemory(dev,b.memory,NULL);
}

/* Returns 0 for PASS or SKIP, 1 for FAIL. Caller records independent stage evidence. */
static int sample_texture(VkPhysicalDevice physical,VkDevice dev,VkQueue queue,uint32_t family,
    const VkPhysicalDeviceMemoryProperties *mp,const char *name,VkFormat format,
    const uint8_t *data,size_t bytes) {
    VkFormatProperties fp;vkGetPhysicalDeviceFormatProperties(physical,format,&fp);
    VkFormatFeatureFlags need=VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT|VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
    if((fp.optimalTilingFeatures&need)!=need) {
        printf("sample_%s=SKIP_FORMAT\n",name);return 0;
    }
    VkImageFormatProperties ifp;
    VkResult r=vkGetPhysicalDeviceImageFormatProperties(physical,format,VK_IMAGE_TYPE_2D,
        VK_IMAGE_TILING_OPTIMAL,VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT,0,&ifp);
    if(r==VK_ERROR_FORMAT_NOT_SUPPORTED) {printf("sample_%s=SKIP_FORMAT\n",name);return 0;}
    const char *stage="image_format";
#define T_CHECK(label, expr) do {stage=(label); r=(expr);if(r!=VK_SUCCESS) goto error;} while(0)
    if(r!=VK_SUCCESS) goto error;
    HostBuffer upload={0},output={0};
    T_CHECK("upload_buffer",host_buffer(dev,mp,bytes,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,&upload));
    T_CHECK("output_buffer",host_buffer(dev,mp,64,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,&output));
    memcpy(upload.mapped,data,bytes);memset(output.mapped,0,64);
    VkImageCreateInfo ii={.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,.imageType=VK_IMAGE_TYPE_2D,
        .format=format,.extent={4,4,1},.mipLevels=1,.arrayLayers=1,.samples=VK_SAMPLE_COUNT_1_BIT,
        .tiling=VK_IMAGE_TILING_OPTIMAL,.usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT,
        .sharingMode=VK_SHARING_MODE_EXCLUSIVE,.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED};
    VkImage image;T_CHECK("create_image",vkCreateImage(dev,&ii,NULL,&image));
    VkMemoryRequirements req;vkGetImageMemoryRequirements(dev,image,&req);
    uint32_t type=memory_type(mp,req.memoryTypeBits,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if(type==UINT32_MAX) type=memory_type(mp,req.memoryTypeBits,0);
    if(type==UINT32_MAX) {stage="image_memory_type";r=VK_ERROR_FEATURE_NOT_PRESENT;goto error;}
    VkMemoryAllocateInfo mai={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,.allocationSize=req.size,.memoryTypeIndex=type};
    VkDeviceMemory memory;T_CHECK("image_memory",vkAllocateMemory(dev,&mai,NULL,&memory));
    T_CHECK("bind_image",vkBindImageMemory(dev,image,memory,0));
    VkImageViewCreateInfo vi={.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,.image=image,
        .viewType=VK_IMAGE_VIEW_TYPE_2D,.format=format,.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
    VkImageView view;T_CHECK("image_view",vkCreateImageView(dev,&vi,NULL,&view));
    VkSamplerCreateInfo sci={.sType=VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
        .magFilter=VK_FILTER_NEAREST,.minFilter=VK_FILTER_NEAREST,.mipmapMode=VK_SAMPLER_MIPMAP_MODE_NEAREST,
        .addressModeU=VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,.addressModeV=VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeW=VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,.maxLod=0};
    VkSampler sampler;T_CHECK("sampler",vkCreateSampler(dev,&sci,NULL,&sampler));
    VkDescriptorSetLayoutBinding binds[2]={
        {.binding=0,.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,.descriptorCount=1,.stageFlags=VK_SHADER_STAGE_COMPUTE_BIT},
        {.binding=1,.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,.descriptorCount=1,.stageFlags=VK_SHADER_STAGE_COMPUTE_BIT}};
    VkDescriptorSetLayoutCreateInfo li={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,.bindingCount=2,.pBindings=binds};
    VkDescriptorSetLayout layout;T_CHECK("descriptor_layout",vkCreateDescriptorSetLayout(dev,&li,NULL,&layout));
    VkPipelineLayoutCreateInfo pli={.sType=VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,.setLayoutCount=1,.pSetLayouts=&layout};
    VkPipelineLayout pl;T_CHECK("pipeline_layout",vkCreatePipelineLayout(dev,&pli,NULL,&pl));
    VkShaderModuleCreateInfo smi={.sType=VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
        .codeSize=sizeof(wfp_texture_shader),.pCode=wfp_texture_shader};
    VkShaderModule shader;T_CHECK("shader_module",vkCreateShaderModule(dev,&smi,NULL,&shader));
    VkComputePipelineCreateInfo pci={.sType=VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,.layout=pl,
        .stage={.sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,.stage=VK_SHADER_STAGE_COMPUTE_BIT,.module=shader,.pName="main"}};
    VkPipeline pipeline;T_CHECK("compute_pipeline",vkCreateComputePipelines(dev,VK_NULL_HANDLE,1,&pci,NULL,&pipeline));
    VkDescriptorPoolSize sizes[2]={{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,1},{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1}};
    VkDescriptorPoolCreateInfo dpi={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,.maxSets=1,.poolSizeCount=2,.pPoolSizes=sizes};
    VkDescriptorPool dp;T_CHECK("descriptor_pool",vkCreateDescriptorPool(dev,&dpi,NULL,&dp));
    VkDescriptorSetAllocateInfo dai={.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,.descriptorPool=dp,
        .descriptorSetCount=1,.pSetLayouts=&layout};
    VkDescriptorSet ds;T_CHECK("descriptor_set",vkAllocateDescriptorSets(dev,&dai,&ds));
    VkDescriptorImageInfo dii={.sampler=sampler,.imageView=view,.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkDescriptorBufferInfo dbi={.buffer=output.handle,.offset=0,.range=64};
    VkWriteDescriptorSet writes[2]={
        {.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,.dstSet=ds,.dstBinding=0,.descriptorCount=1,.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,.pImageInfo=&dii},
        {.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,.dstSet=ds,.dstBinding=1,.descriptorCount=1,.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,.pBufferInfo=&dbi}};
    vkUpdateDescriptorSets(dev,2,writes,0,NULL);
    VkCommandPoolCreateInfo cpi={.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,.queueFamilyIndex=family};
    VkCommandPool cp;T_CHECK("command_pool",vkCreateCommandPool(dev,&cpi,NULL,&cp));
    VkCommandBufferAllocateInfo cai={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,.commandPool=cp,
        .level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=1};
    VkCommandBuffer cmd;T_CHECK("command_buffer",vkAllocateCommandBuffers(dev,&cai,&cmd));
    VkCommandBufferBeginInfo begin={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    T_CHECK("begin",vkBeginCommandBuffer(cmd,&begin));
    VkImageMemoryBarrier ib={.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask=0,.dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT,.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED,
        .newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.image=image,.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,0,NULL,0,NULL,1,&ib);
    VkBufferImageCopy copy={.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1},.imageExtent={4,4,1}};
    vkCmdCopyBufferToImage(cmd,upload.handle,image,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,1,&copy);
    ib.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;ib.dstAccessMask=VK_ACCESS_SHADER_READ_BIT;
    ib.oldLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;ib.newLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,0,0,NULL,0,NULL,1,&ib);
    vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pipeline);
    vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pl,0,1,&ds,0,NULL);
    vkCmdDispatch(cmd,1,1,1);
    VkBufferMemoryBarrier bb={.sType=VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER,.srcAccessMask=VK_ACCESS_SHADER_WRITE_BIT,
        .dstAccessMask=VK_ACCESS_HOST_READ_BIT,.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.buffer=output.handle,.offset=0,.size=64};
    vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,0,NULL,1,&bb,0,NULL);
    T_CHECK("end",vkEndCommandBuffer(cmd));
    VkFenceCreateInfo fi={.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    VkFence fence;T_CHECK("fence",vkCreateFence(dev,&fi,NULL,&fence));
    VkSubmitInfo si={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO,.commandBufferCount=1,.pCommandBuffers=&cmd};
    T_CHECK("submit",vkQueueSubmit(queue,1,&si,fence));
    T_CHECK("wait",vkWaitForFences(dev,1,&fence,VK_TRUE,3000000000ULL));
    const volatile uint32_t *pixels=(const volatile uint32_t*)output.mapped;
    for(unsigned i=0;i<16;++i) {
        uint32_t expected=(i%2==0)?0xff0000ffu:0xff00ff00u;
        if(pixels[i]!=expected) {
            printf("sample_%s_pixel=%u\nsample_%s_actual=0x%08x\nsample_%s_expected=0x%08x\n",
                name,i,name,(unsigned)pixels[i],name,(unsigned)expected);
            stage="pixel_mismatch";r=VK_ERROR_UNKNOWN;goto error;
        }
    }
    vkDestroyFence(dev,fence,NULL);vkDestroyCommandPool(dev,cp,NULL);
    vkDestroyDescriptorPool(dev,dp,NULL);vkDestroyPipeline(dev,pipeline,NULL);vkDestroyShaderModule(dev,shader,NULL);
    vkDestroyPipelineLayout(dev,pl,NULL);vkDestroyDescriptorSetLayout(dev,layout,NULL);
    vkDestroySampler(dev,sampler,NULL);vkDestroyImageView(dev,view,NULL);vkDestroyImage(dev,image,NULL);vkFreeMemory(dev,memory,NULL);
    destroy_host_buffer(dev,upload);destroy_host_buffer(dev,output);
    printf("sample_%s=PASS\n",name);
    return 0;
error:
    printf("sample_%s=FAIL\nsample_%s_stage=%s\nsample_%s_vk_result=%d\n",name,name,stage,name,(int)r);
    return 1;
#undef T_CHECK
}

static int texture_suite(VkPhysicalDevice physical,VkDevice dev,VkQueue queue,uint32_t family,
                         const VkPhysicalDeviceMemoryProperties *mp,VkBool32 bc_enabled) {
    uint8_t rgba[64];
    for(unsigned i=0;i<16;++i) {
        rgba[4*i]=i%2==0?255:0;rgba[4*i+1]=i%2==0?0:255;
        rgba[4*i+2]=0;rgba[4*i+3]=255;
    }
    /* RGB565 red=0xf800, green=0x07e0; indices 0,1,0,1 per row. */
    const uint8_t bc1[8]={0x00,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    const uint8_t bc2[16]={255,255,255,255,255,255,255,255,0x00,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    const uint8_t bc3[16]={255,0,0,0,0,0,0,0,0x00,0xf8,0xe0,0x07,0x44,0x44,0x44,0x44};
    if(sample_texture(physical,dev,queue,family,mp,"rgba8",VK_FORMAT_R8G8B8A8_UNORM,rgba,sizeof(rgba))) return 1;
    if(!bc_enabled) {puts("sample_bc1=SKIP_FEATURE\nsample_bc2=SKIP_FEATURE\nsample_bc3=SKIP_FEATURE");return 0;}
    if(sample_texture(physical,dev,queue,family,mp,"bc1",VK_FORMAT_BC1_RGBA_UNORM_BLOCK,bc1,sizeof(bc1))) return 1;
    if(sample_texture(physical,dev,queue,family,mp,"bc2",VK_FORMAT_BC2_UNORM_BLOCK,bc2,sizeof(bc2))) return 1;
    return sample_texture(physical,dev,queue,family,mp,"bc3",VK_FORMAT_BC3_UNORM_BLOCK,bc3,sizeof(bc3));
}
