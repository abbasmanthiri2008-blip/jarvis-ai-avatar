package com.kvt.jarvis.avatar

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

/**
 * Upgraded Avatar Engine contract replacing the legacy 2D photo animation scaffold.
 *
 * Mode A (Local Lightweight): MediaPipe 478-landmark face tracking + OpenGL ES 3.0
 * deformable textured 3D-weighted face mesh + Tamil phoneme/audio-RMS lip sync.
 *
 * Mode B (Cloud Advanced): Optional TLS/WebSocket adapter to a GPU server running
 * MuseTalk (audio-driven lip-sync) and LivePortrait (expressive portrait animation).
 */
interface AvatarEngine {
    val activeMode: StateFlow<AvatarRenderMode>
    val currentExpression: StateFlow<AvatarExpression>
    val currentBlendshapes: StateFlow<FaceBlendshapes>
    val syncDiagnostics: StateFlow<SyncDiagnostics>

    fun setPortrait(uri: Uri)
    fun setSpeechVisemes(phonemeTimeline: List<VisemeFrame>, audioDurationMs: Long)
    fun setExpression(expression: AvatarExpression, holdMs: Long = 0L)
    fun updateUserVisualContext(context: UserVisualContext)
    fun setRenderMode(mode: AvatarRenderMode)
}
