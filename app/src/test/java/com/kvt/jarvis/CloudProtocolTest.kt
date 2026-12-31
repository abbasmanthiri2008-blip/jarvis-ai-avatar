package com.kvt.jarvis

import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.CloudAvatarClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudProtocolTest {

    @Test
    fun `cloud client rejects insecure http urls`() {
        val client = CloudAvatarClient()
        assertTrue(client.validateServerUrl("http://gpu.example.com").isFailure)
        assertTrue(client.validateServerUrl("https://gpu.example.com/").isSuccess)
    }

    @Test
    fun `health and render json parse accurately`() {
        val health = CloudAvatarClient.parseHealthJson(
            """{"ok":true,"gpu_name":"NVIDIA L4","vram_gb":24.0,"musetalk_ready":true,"liveportrait_ready":false,"message":"ok"}"""
        )
        assertTrue(health.reachable)
        assertEquals("NVIDIA L4", health.gpuName)
        assertTrue(health.musetalkReady)

        val render = CloudAvatarClient.parseRenderJson(
            """{"avatar_id":"abc123","video_url":"/api/v1/outputs/job.mp4","duration_ms":2450,"fps":25,"engine":"musetalk+liveportrait","latency_ms":640}"""
        )
        assertEquals("abc123", render.avatarId)
        assertEquals(2450L, render.durationMs)
        assertEquals(25, render.fps)
        assertTrue(CloudAvatarClient.buildRenderMetadataJson("abc123", AvatarExpression.HAPPY, 0.9f).contains("HAPPY"))
    }
}
