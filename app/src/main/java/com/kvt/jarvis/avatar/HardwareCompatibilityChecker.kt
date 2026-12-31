package com.kvt.jarvis.avatar

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Verifies real device hardware before choosing between Mode A (Local Lightweight)
 * and Mode B (Cloud GPU MuseTalk + LivePortrait).
 *
 * MuseTalk v1.5 (~3.4 GB unet.pth + VAE + audio encoder) and LivePortrait (~0.6–1.2 GB fp16)
 * require NVIDIA CUDA GPUs with >= 4–8 GB dedicated VRAM for real-time inference.
 * They cannot run smoothly alongside Gemma 2 2B Q4 (~1.7–2.2 GB RAM) on an 8 GB phone GPU.
 */
object HardwareCompatibilityChecker {

    fun inspect(context: Context, gpuRenderer: String = "Pending GL init"): HardwareReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val availRamGb = memInfo.availMem / (1024.0 * 1024.0 * 1024.0)
        val cpuCores = Runtime.getRuntime().availableProcessors()
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val configInfo = am.deviceConfigurationInfo
        val glesVersion = configInfo.glEsVersion ?: "unknown"
        val hasVulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)

        return evaluate(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            totalRamGb = totalRamGb,
            availableRamGb = availRamGb,
            cpuCores = cpuCores,
            primaryAbi = primaryAbi,
            glesVersion = glesVersion,
            gpuRenderer = gpuRenderer,
            hasVulkan = hasVulkan
        )
    }

    /**
     * Pure JVM-testable compatibility evaluator.
     */
    fun evaluate(
        deviceModel: String,
        androidVersion: String,
        totalRamGb: Double,
        availableRamGb: Double,
        cpuCores: Int,
        primaryAbi: String,
        glesVersion: String,
        gpuRenderer: String,
        hasVulkan: Boolean
    ): HardwareReport {
        val warnings = mutableListOf<String>()
        val isArm64 = primaryAbi.contains("arm64")
        val hasGles3 = glesVersion.startsWith("3.")

        if (!hasGles3) {
            warnings += "OpenGL ES 3.0+ is required for full 3D-weighted avatar mesh shaders (detected: $glesVersion)."
        }
        if (totalRamGb < 5.5) {
            warnings += "Low RAM (${"%.1f".format(totalRamGb)} GB). Avoid running Gemma 2 2B simultaneously with camera tracking."
        } else if (totalRamGb < 8.5) {
            warnings += "8 GB class RAM detected: Mode A uses <50 MB extra so Gemma 2 2B Q4 (~2 GB) can coexist safely."
        }
        if (availableRamGb < 1.8) {
            warnings += "Only ${"%.1f".format(availableRamGb)} GB free RAM right now. Close background apps before loading Gemma 2."
        }
        if (!isArm64) {
            warnings += "Primary ABI is $primaryAbi; native llama.cpp Gemma 2 builds target arm64-v8a."
        }

        val localVerdict = when {
            !hasGles3 -> "Limited (OpenGL ES 3.0 unavailable)"
            totalRamGb >= 7.0 -> "Fully Compatible • 30–60 fps MediaPipe + GLES 3.0 Mesh"
            totalRamGb >= 4.0 -> "Compatible • Recommend Balanced 30 fps profile"
            else -> "Tight Memory • Close background apps during Video Call"
        }

        val cloudVerdict = "CUDA Required • On-device MuseTalk (~4–8 GB VRAM CUDA) & LivePortrait " +
            "(~4 GB+ VRAM CUDA) are NOT supported on mobile GPUs ($gpuRenderer). Use optional HTTPS Cloud GPU server."

        return HardwareReport(
            deviceModel = deviceModel,
            androidVersion = androidVersion,
            totalRamGb = totalRamGb,
            availableRamGb = availableRamGb,
            cpuCores = cpuCores,
            primaryAbi = primaryAbi,
            glesVersion = glesVersion,
            gpuRenderer = gpuRenderer,
            hasVulkan = hasVulkan,
            recommendedMode = AvatarRenderMode.LOCAL_LIGHTWEIGHT,
            localModeVerdict = localVerdict,
            cloudModeVerdict = cloudVerdict,
            warnings = warnings
        )
    }
}
