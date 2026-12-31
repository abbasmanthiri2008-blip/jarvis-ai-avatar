package com.kvt.jarvis

import com.kvt.jarvis.avatar.AvatarRenderMode
import com.kvt.jarvis.avatar.HardwareCompatibilityChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareCompatibilityTest {

    @Test
    fun `8gb arm64 android phone recommends mode a and discloses cuda requirement for mode b`() {
        val report = HardwareCompatibilityChecker.evaluate(
            deviceModel = "Vivo V30",
            androidVersion = "Android 15 (API 35)",
            totalRamGb = 8.0,
            availableRamGb = 3.8,
            cpuCores = 8,
            primaryAbi = "arm64-v8a",
            glesVersion = "3.2",
            gpuRenderer = "Adreno 720",
            hasVulkan = true
        )
        assertEquals(AvatarRenderMode.LOCAL_LIGHTWEIGHT, report.recommendedMode)
        assertTrue(report.localModeVerdict.contains("Fully Compatible"))
        assertTrue(report.cloudModeVerdict.contains("CUDA"))
    }
}
