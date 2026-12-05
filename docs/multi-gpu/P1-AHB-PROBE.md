# P1-B3: AHardwareBuffer external image import
基线 e3c6105：CI 47495761788 全部通过（host Vulkan、Android、Windows ARM64 PE 编译、测试、APK）。
- 通过独立原生进程固定参数 --ahb，scope=android-ahb，原有 raw Vulkan 测试不受 AHB failure 影响。使用 Android stock loader，NDK API29+。
- 查询 Vulkan 1.1+、VK_ANDROID_external_memory_android_hardware_buffer、VK_EXT_queue_family_foreign、external image importability 和 VkAndroidHardwareBufferUsageANDROID。根据实际返回的 usage 分配 16×16 RGBA8 AHB；不猜测 vendor usage。
- 使用 Android allocationSize/memoryTypeBits 和 VkMemoryDedicatedAllocateInfo 导入/绑定 image，禁止在绑定前调用 vkGetImageMemoryRequirements；新分配无外部 producer，初始内容 UNDEFINED。GPU clear 绿色、copy 到 staging buffer、fence 后检查 256 个像素。只有两项 PASS 才通过。缺扩展/格式记 PARTIAL/SKIP，不假称成功。
- 独立报告、15s 子进程 watchdog、失败阶段/VkResult。AHB import/readback 不等同于 Surface swapchain、跨进程 fence/ownership transfer、XServer、实际 Android compositor。不能据此给 CapabilityEvidence.present/rawDevice 赋 PASS。
- 参考 Khronos: https://docs.vulkan.org/spec/latest/chapters/memory.html ; https://docs.vulkan.org/refpages/latest/refpages/source/VkAndroidHardwareBufferUsageANDROID.html
- 手机：GPU 诊断 → 测试真实系统 Vulkan；再独立点“测试 AHardwareBuffer 图像导入”；复制两份报告。麒麟9010仅双系统 Android 侧。
- 验收：host smoke 不能运行 Android AHB；Android NDK 编译、完整 APK 与 JUnit；Mali/Maleoon/Adreno 真机各三次、成功/不支持/失败/timeout 均能回到 UI。真实跨进程共享与呈现仍待后续。
