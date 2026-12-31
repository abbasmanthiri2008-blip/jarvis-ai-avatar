package com.kvt.jarvis.avatar

enum class AvatarExpression(val displayName: String, val tamilLabel: String) {
    NEUTRAL("Neutral", "இயல்பு"),
    HAPPY("Smiling", "புன்னகை"),
    LAUGHING("Laughing", "சிரிப்பு"),
    SAD("Sad", "வருத்தம்"),
    ANGRY("Angry", "கோபம்"),
    SURPRISED("Surprised", "ஆச்சரியம்"),
    THINKING("Thinking", "சிந்தனை")
}

enum class AvatarRenderMode(val displayName: String, val shortLabel: String) {
    LOCAL_LIGHTWEIGHT("Mode A • Local Lightweight", "LOCAL"),
    CLOUD_ADVANCED("Mode B • Cloud GPU (MuseTalk + LivePortrait)", "CLOUD GPU")
}

enum class AnimationQuality(val label: String, val targetFps: Int, val meshDetail: String) {
    BATTERY_SAVER("Balanced (30 fps)", 30, "Optimized for 8GB RAM"),
    HIGH("Smooth (60 fps)", 60, "Full spring physics + shading"),
    ULTRA("Studio (60 fps + AO)", 60, "Full cavity shading + micro-motion")
}

enum class VisemeType {
    SIL, // Silence / closed neutral
    PP,  // p, b, m, ப, ம (bilabial press)
    FF,  // f, v, வ (labiodental)
    TH,  // th, த, ந, ன (dental)
    DD,  // t, d, ட, ண (retroflex/alveolar)
    KK,  // k, g, க, ங (velar)
    CH,  // ch, j, ச, ஞ, ஜ (palatal affricate)
    SS,  // s, z, sh, ச, ஸ, ஷ (sibilant)
    NN,  // n, ng, ந, ன, ண, ங, ஞ (nasal)
    RR,  // r, l, ர, ற, ல, ள, ழ (tap/lateral/retroflex approximant)
    AA,  // a, aa, அ, ஆ (wide open)
    E,   // e, ae, எ, ஏ, ஐ (mid spread)
    I,   // i, ee, இ, ஈ (narrow smile)
    O,   // o, oo, ஒ, ஓ, ஔ (rounded open)
    U    // u, uu, உ, ஊ (tight funnel/pucker)
}

data class VisemeFrame(
    val timestampMs: Long,
    val durationMs: Long,
    val viseme: VisemeType,
    val intensity: Float = 1.0f,
    val syllable: String = ""
)

data class FacePoint(val x: Float, val y: Float, val z: Float)

data class DetectedFaceData(
    val landmarks: List<FacePoint>, // 478 normalized points in [0..1] image coords
    val imageWidth: Int,
    val imageHeight: Int,
    val hasIris: Boolean,
    val sourceLabel: String,
    val boundingBoxWidthRatio: Float,
    val faceConfidenceNote: String
)

/**
 * ARKit-compatible blendshape coefficients + 2.5D head pose driving the
 * OpenGL ES 3.0 textured deformable face mesh in real time.
 */
data class FaceBlendshapes(
    val jawOpen: Float = 0f,
    val mouthClose: Float = 0f,
    val mouthFunnel: Float = 0f,
    val mouthPucker: Float = 0f,
    val mouthStretch: Float = 0f,
    val mouthSmileLeft: Float = 0f,
    val mouthSmileRight: Float = 0f,
    val mouthFrownLeft: Float = 0f,
    val mouthFrownRight: Float = 0f,
    val mouthPress: Float = 0f,
    val cheekSquintLeft: Float = 0f,
    val cheekSquintRight: Float = 0f,
    val eyeBlinkLeft: Float = 0f,
    val eyeBlinkRight: Float = 0f,
    val eyeWideLeft: Float = 0f,
    val eyeWideRight: Float = 0f,
    val eyeLookX: Float = 0f, // -1 left, +1 right
    val eyeLookY: Float = 0f, // -1 down, +1 up
    val browInnerUp: Float = 0f,
    val browDownLeft: Float = 0f,
    val browDownRight: Float = 0f,
    val browOuterUpLeft: Float = 0f,
    val browOuterUpRight: Float = 0f,
    val noseSneer: Float = 0f,
    val headYaw: Float = 0f,   // normalized [-1..1] (~±12 deg visual range)
    val headPitch: Float = 0f, // normalized [-1..1] (~±9 deg)
    val headRoll: Float = 0f,  // normalized [-1..1] (~±8 deg)
    val breathOffset: Float = 0f,
    val activeViseme: VisemeType = VisemeType.SIL,
    val audioEnergy: Float = 0f
)

data class UserVisualContext(
    val faceDetected: Boolean = false,
    val smileScore: Float = 0f,
    val blinkScore: Float = 0f,
    val surpriseScore: Float = 0f,
    val frownScore: Float = 0f,
    val gazeOffsetX: Float = 0f, // [-1..1] where user is in front-camera frame
    val gazeOffsetY: Float = 0f,
    val timestampMs: Long = 0L
)

data class SyncDiagnostics(
    val activeViseme: VisemeType = VisemeType.SIL,
    val audioPositionMs: Long = 0L,
    val audioDurationMs: Long = 0L,
    val estimatedDriftMs: Long = 0L,
    val rmsEnergy: Float = 0f,
    val currentFps: Int = 0,
    val syncMethod: String = "Idle"
)

data class AvatarSettings(
    val renderMode: AvatarRenderMode = AvatarRenderMode.LOCAL_LIGHTWEIGHT,
    val quality: AnimationQuality = AnimationQuality.HIGH,
    val emotionIntensity: Float = 0.85f,       // 0.0 - 1.5
    val lipSyncSensitivity: Float = 1.0f,      // 0.4 - 1.8
    val avOffsetMs: Int = 0,                   // -150 to +150 ms user tuning
    val enableAudioDrivenSync: Boolean = true,
    val enableEyeGazeTracking: Boolean = true,
    val enableUserCameraContext: Boolean = false,
    val selectedVoiceName: String? = null,
    val speechRate: Float = 0.96f,
    val speechPitch: Float = 1.0f,
    val cloudServerUrl: String = "",
    val cloudPrivacyConsentGiven: Boolean = false
)

data class HardwareReport(
    val deviceModel: String,
    val androidVersion: String,
    val totalRamGb: Double,
    val availableRamGb: Double,
    val cpuCores: Int,
    val primaryAbi: String,
    val glesVersion: String,
    val gpuRenderer: String,
    val hasVulkan: Boolean,
    val recommendedMode: AvatarRenderMode,
    val localModeVerdict: String,
    val cloudModeVerdict: String,
    val warnings: List<String>
)
