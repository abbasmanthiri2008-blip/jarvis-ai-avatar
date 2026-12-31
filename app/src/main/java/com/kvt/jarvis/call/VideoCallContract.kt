package com.kvt.jarvis.call

/**
 * Preserved v0.1 in-app video conversation contract.
 * Composes CameraX front camera preview (explicit permission), MediaPipe user visual context,
 * Tamil STT/TTS, Gemma 2 AI, and the dual-mode realistic avatar renderer.
 */
interface JarvisVideoCall {
    fun start()
    fun muteMicrophone(muted: Boolean)
    fun switchCamera()
    fun end()
}
