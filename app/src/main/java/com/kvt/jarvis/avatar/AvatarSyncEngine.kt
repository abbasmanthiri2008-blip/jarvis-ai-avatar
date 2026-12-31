package com.kvt.jarvis.avatar

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Real-time blendshape & A/V synchronization engine.
 *
 * Drives smooth spring-damped facial motion at 30–60 fps combining:
 * - Tamil phoneme viseme timeline aligned to exact audio playback clock
 * - Real PCM WAV RMS audio envelope (genuine audio-driven jaw/lip energy)
 * - Context-driven emotional expressions with intensity scaling
 * - Organic blinking (variable interval + occasional double blink)
 * - Micro-saccades & live user gaze tracking (when front camera enabled)
 * - Subtle breathing & expressive speaking head nods
 */
class AvatarSyncEngine(
    private val random: Random = Random.Default
) {
    private var activeTimeline: List<VisemeFrame> = emptyList()
    private var activeEnvelope: AudioEnvelope? = null
    private var audioDurationMs: Long = 0L
    private var speechStartNano: Long = 0L
    private var externalClockProvider: (() -> Long)? = null
    private var isSpeaking: Boolean = false
    private var syncMethodLabel: String = "Idle"

    private var targetExpression: AvatarExpression = AvatarExpression.NEUTRAL
    private var expressionExpireMs: Long = 0L
    private var userContext: UserVisualContext = UserVisualContext()

    // Blink scheduler
    private var nextBlinkAtMs: Long = 2400L
    private var blinkStartMs: Long = -1000L
    private var blinkDurationMs: Long = 165L
    private var pendingDoubleBlink: Boolean = false

    // Saccade scheduler
    private var nextSaccadeAtMs: Long = 1300L
    private var saccadeX: Float = 0f
    private var saccadeY: Float = 0f

    // Current smoothed blendshape state
    private var current = FaceBlendshapes()
    private var lastFrameMs: Long = 0L

    fun startSpeech(
        timeline: List<VisemeFrame>,
        durationMs: Long,
        envelope: AudioEnvelope? = null,
        nowMs: Long = System.nanoTime() / 1_000_000L,
        clockProvider: (() -> Long)? = null
    ) {
        val aligned = if (durationMs > 0L) TamilPhonemeMapper.alignToAudioDuration(timeline, durationMs) else timeline
        activeTimeline = aligned
        activeEnvelope = envelope
        audioDurationMs = durationMs.coerceAtLeast(
            aligned.lastOrNull()?.let { it.timestampMs + it.durationMs } ?: 0L
        )
        speechStartNano = nowMs * 1_000_000L
        externalClockProvider = clockProvider
        isSpeaking = true
        syncMethodLabel = when {
            clockProvider != null && envelope != null -> "WAV PCM Clock + Tamil Visemes"
            envelope != null -> "Audio RMS + Tamil Visemes"
            else -> "Phoneme Timeline Clock"
        }
    }

    fun stopSpeech() {
        isSpeaking = false
        activeEnvelope = null
        externalClockProvider = null
        syncMethodLabel = "Idle"
    }

    fun setExpression(expression: AvatarExpression, holdMs: Long = 0L, nowMs: Long = System.nanoTime() / 1_000_000L) {
        targetExpression = expression
        expressionExpireMs = if (holdMs > 0L) nowMs + holdMs else 0L
    }

    fun triggerBlink(nowMs: Long = System.nanoTime() / 1_000_000L) {
        blinkStartMs = nowMs
        blinkDurationMs = 175L
    }

    fun updateUserVisualContext(context: UserVisualContext) {
        userContext = context
    }

    fun currentExpression(): AvatarExpression = targetExpression

    fun step(
        nowMs: Long,
        settings: AvatarSettings,
        currentFps: Int = 60
    ): Pair<FaceBlendshapes, SyncDiagnostics> {
        val dtSec = if (lastFrameMs == 0L) 0.016f
        else ((nowMs - lastFrameMs).coerceIn(4L, 100L) / 1000f)
        lastFrameMs = nowMs

        if (expressionExpireMs in 1..nowMs) {
            targetExpression = AvatarExpression.NEUTRAL
            expressionExpireMs = 0L
        }

        // 1. Speech playback clock & A/V drift estimate
        val estimatedPosMs = if (isSpeaking) (nowMs - (speechStartNano / 1_000_000L)).coerceAtLeast(0L) else 0L
        val rawAudioPosMs = if (isSpeaking) {
            (externalClockProvider?.invoke() ?: estimatedPosMs).coerceAtLeast(0L)
        } else 0L
        val driftMs = if (isSpeaking && externalClockProvider != null) rawAudioPosMs - estimatedPosMs else 0L
        val syncPosMs = (rawAudioPosMs + settings.avOffsetMs).coerceAtLeast(0L)

        if (isSpeaking && audioDurationMs > 0L && rawAudioPosMs >= audioDurationMs + 80L) {
            stopSpeech()
        }

        // 2. Sample Tamil viseme + real PCM RMS energy
        val visemeSample = if (isSpeaking && activeTimeline.isNotEmpty()) {
            TamilPhonemeMapper.sampleAt(activeTimeline, syncPosMs)
        } else {
            VisemeSample(VisemeType.SIL, 0f, VisemeType.SIL, 0f)
        }

        val rmsEnergy = if (isSpeaking && settings.enableAudioDrivenSync) {
            activeEnvelope?.sampleAt(syncPosMs) ?: (visemeSample.primaryWeight * 0.65f)
        } else 0f

        val lipGain = settings.lipSyncSensitivity.coerceIn(0.4f, 1.8f)
        val visTarget = computeVisemeTargets(visemeSample, rmsEnergy, lipGain, settings.enableAudioDrivenSync)

        // 3. Emotion targets scaled by user's emotion intensity slider
        val emGain = settings.emotionIntensity.coerceIn(0f, 1.5f)
        val tSec = nowMs / 1000.0
        val emTarget = computeEmotionTargets(targetExpression, emGain, tSec, isSpeaking)

        // 4. Natural blinking (never robotic constant period)
        if (nowMs >= nextBlinkAtMs) {
            blinkStartMs = nowMs
            blinkDurationMs = 135L + random.nextLong(70L)
            if (pendingDoubleBlink) {
                nextBlinkAtMs = nowMs + blinkDurationMs + 120L + random.nextLong(90L)
                pendingDoubleBlink = false
            } else {
                pendingDoubleBlink = random.nextFloat() < 0.16f
                nextBlinkAtMs = nowMs + 2200L + random.nextLong(3200L)
            }
        }
        val blinkElapsed = nowMs - blinkStartMs
        val blinkValue = if (blinkElapsed in 0..blinkDurationMs) {
            val u = blinkElapsed.toFloat() / blinkDurationMs.toFloat()
            // Asymmetric eyelid curve: fast close, slightly gentler open
            if (u < 0.35f) (u / 0.35f) else (1f - ((u - 0.35f) / 0.65f)).coerceIn(0f, 1f)
        } else 0f

        // 5. Eye gaze: live user tracking when camera enabled + subtle micro-saccades
        if (nowMs >= nextSaccadeAtMs) {
            saccadeX = (random.nextFloat() - 0.5f) * 0.16f
            saccadeY = (random.nextFloat() - 0.5f) * 0.10f
            nextSaccadeAtMs = nowMs + 900L + random.nextLong(2100L)
        }
        val hasFreshUser = settings.enableEyeGazeTracking &&
            userContext.faceDetected &&
            (nowMs - userContext.timestampMs) < 1500L
        val targetGazeX = (if (hasFreshUser) userContext.gazeOffsetX * 0.72f else 0f) +
            emTarget.gazeX + saccadeX
        val targetGazeY = (if (hasFreshUser) userContext.gazeOffsetY * 0.55f else 0f) +
            emTarget.gazeY + saccadeY

        // 6. Breathing + gentle conversational head motion
        val breath = (sin(tSec * 2.0 * PI * 0.24) * 0.5 + 0.5).toFloat()
        val talkNod = if (isSpeaking) (sin(tSec * 6.5) * 0.14 * rmsEnergy).toFloat() else 0f
        val idleYaw = (sin(tSec * 0.52) * 0.12 + sin(tSec * 1.15) * 0.05).toFloat()
        val idleRoll = (sin(tSec * 0.38) * 0.08).toFloat()

        val targetYaw = (idleYaw + emTarget.headYaw + (if (hasFreshUser) userContext.gazeOffsetX * 0.24f else 0f)).coerceIn(-1f, 1f)
        val targetPitch = (talkNod + emTarget.headPitch + (if (hasFreshUser) userContext.gazeOffsetY * 0.18f else 0f)).coerceIn(-1f, 1f)
        val targetRoll = (idleRoll + emTarget.headRoll).coerceIn(-1f, 1f)

        val rawTarget = FaceBlendshapes(
            jawOpen = (visTarget.jawOpen + emTarget.jawOpen).coerceIn(0f, 1f),
            mouthClose = visTarget.mouthClose.coerceIn(0f, 1f),
            mouthFunnel = visTarget.mouthFunnel.coerceIn(0f, 1f),
            mouthPucker = visTarget.mouthPucker.coerceIn(0f, 1f),
            mouthStretch = visTarget.mouthStretch.coerceIn(0f, 1f),
            mouthSmileLeft = (emTarget.smile + visTarget.smileBoost).coerceIn(0f, 1f),
            mouthSmileRight = (emTarget.smile + visTarget.smileBoost).coerceIn(0f, 1f),
            mouthFrownLeft = emTarget.frown.coerceIn(0f, 1f),
            mouthFrownRight = emTarget.frown.coerceIn(0f, 1f),
            mouthPress = visTarget.mouthPress.coerceIn(0f, 1f),
            cheekSquintLeft = (emTarget.cheekSquint + visTarget.smileBoost * 0.3f).coerceIn(0f, 1f),
            cheekSquintRight = (emTarget.cheekSquint + visTarget.smileBoost * 0.3f).coerceIn(0f, 1f),
            eyeBlinkLeft = maxOf(blinkValue, emTarget.eyeSquint).coerceIn(0f, 1f),
            eyeBlinkRight = maxOf(blinkValue, emTarget.eyeSquint).coerceIn(0f, 1f),
            eyeWideLeft = emTarget.eyeWide.coerceIn(0f, 1f),
            eyeWideRight = emTarget.eyeWide.coerceIn(0f, 1f),
            eyeLookX = targetGazeX.coerceIn(-1f, 1f),
            eyeLookY = targetGazeY.coerceIn(-1f, 1f),
            browInnerUp = (emTarget.browInnerUp + if (isSpeaking) rmsEnergy * 0.14f else 0f).coerceIn(0f, 1f),
            browDownLeft = emTarget.browDownLeft.coerceIn(0f, 1f),
            browDownRight = emTarget.browDownRight.coerceIn(0f, 1f),
            browOuterUpLeft = (emTarget.browOuterUpLeft + if (isSpeaking) rmsEnergy * 0.08f else 0f).coerceIn(0f, 1f),
            browOuterUpRight = emTarget.browOuterUpRight.coerceIn(0f, 1f),
            noseSneer = emTarget.noseSneer.coerceIn(0f, 1f),
            headYaw = targetYaw,
            headPitch = targetPitch,
            headRoll = targetRoll,
            breathOffset = breath,
            activeViseme = visemeSample.primary,
            audioEnergy = rmsEnergy
        )

        // Asymmetric exponential smoothing: mouth snaps fast for crisp Tamil consonants, head/brows stay silky
        val mouthLerp = 1f - kotlin.math.exp(-26f * dtSec)
        val eyeLerp = 1f - kotlin.math.exp(-32f * dtSec)
        val emoLerp = 1f - kotlin.math.exp(-8f * dtSec)
        val poseLerp = 1f - kotlin.math.exp(-5.5f * dtSec)

        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

        current = FaceBlendshapes(
            jawOpen = lerp(current.jawOpen, rawTarget.jawOpen, mouthLerp),
            mouthClose = lerp(current.mouthClose, rawTarget.mouthClose, mouthLerp),
            mouthFunnel = lerp(current.mouthFunnel, rawTarget.mouthFunnel, mouthLerp),
            mouthPucker = lerp(current.mouthPucker, rawTarget.mouthPucker, mouthLerp),
            mouthStretch = lerp(current.mouthStretch, rawTarget.mouthStretch, mouthLerp),
            mouthSmileLeft = lerp(current.mouthSmileLeft, rawTarget.mouthSmileLeft, emoLerp),
            mouthSmileRight = lerp(current.mouthSmileRight, rawTarget.mouthSmileRight, emoLerp),
            mouthFrownLeft = lerp(current.mouthFrownLeft, rawTarget.mouthFrownLeft, emoLerp),
            mouthFrownRight = lerp(current.mouthFrownRight, rawTarget.mouthFrownRight, emoLerp),
            mouthPress = lerp(current.mouthPress, rawTarget.mouthPress, mouthLerp),
            cheekSquintLeft = lerp(current.cheekSquintLeft, rawTarget.cheekSquintLeft, emoLerp),
            cheekSquintRight = lerp(current.cheekSquintRight, rawTarget.cheekSquintRight, emoLerp),
            eyeBlinkLeft = lerp(current.eyeBlinkLeft, rawTarget.eyeBlinkLeft, eyeLerp),
            eyeBlinkRight = lerp(current.eyeBlinkRight, rawTarget.eyeBlinkRight, eyeLerp),
            eyeWideLeft = lerp(current.eyeWideLeft, rawTarget.eyeWideLeft, emoLerp),
            eyeWideRight = lerp(current.eyeWideRight, rawTarget.eyeWideRight, emoLerp),
            eyeLookX = lerp(current.eyeLookX, rawTarget.eyeLookX, eyeLerp),
            eyeLookY = lerp(current.eyeLookY, rawTarget.eyeLookY, eyeLerp),
            browInnerUp = lerp(current.browInnerUp, rawTarget.browInnerUp, emoLerp),
            browDownLeft = lerp(current.browDownLeft, rawTarget.browDownLeft, emoLerp),
            browDownRight = lerp(current.browDownRight, rawTarget.browDownRight, emoLerp),
            browOuterUpLeft = lerp(current.browOuterUpLeft, rawTarget.browOuterUpLeft, emoLerp),
            browOuterUpRight = lerp(current.browOuterUpRight, rawTarget.browOuterUpRight, emoLerp),
            noseSneer = lerp(current.noseSneer, rawTarget.noseSneer, emoLerp),
            headYaw = lerp(current.headYaw, rawTarget.headYaw, poseLerp),
            headPitch = lerp(current.headPitch, rawTarget.headPitch, poseLerp),
            headRoll = lerp(current.headRoll, rawTarget.headRoll, poseLerp),
            breathOffset = rawTarget.breathOffset,
            activeViseme = rawTarget.activeViseme,
            audioEnergy = rawTarget.audioEnergy
        )

        val diag = SyncDiagnostics(
            activeViseme = if (isSpeaking) visemeSample.primary else VisemeType.SIL,
            audioPositionMs = rawAudioPosMs,
            audioDurationMs = if (isSpeaking) audioDurationMs else 0L,
            estimatedDriftMs = driftMs,
            rmsEnergy = rmsEnergy,
            currentFps = currentFps,
            syncMethod = syncMethodLabel
        )
        return current to diag
    }

    private data class VisemeTargets(
        val jawOpen: Float = 0f,
        val mouthClose: Float = 0f,
        val mouthFunnel: Float = 0f,
        val mouthPucker: Float = 0f,
        val mouthStretch: Float = 0f,
        val mouthPress: Float = 0f,
        val smileBoost: Float = 0f
    )

    private fun computeVisemeTargets(
        sample: VisemeSample,
        rms: Float,
        gain: Float,
        audioDriven: Boolean
    ): VisemeTargets {
        var jaw = 0f
        var close = 0f
        var funnel = 0f
        var pucker = 0f
        var stretch = 0f
        var press = 0f
        var smile = 0f

        fun accumulate(v: VisemeType, w: Float) {
            if (w <= 0f) return
            when (v) {
                VisemeType.SIL -> close += 0.1f * w
                VisemeType.PP -> { press += 0.92f * w; close += 0.85f * w }
                VisemeType.FF -> { jaw += 0.18f * w; pucker += 0.25f * w; press += 0.35f * w }
                VisemeType.TH -> { jaw += 0.34f * w; stretch += 0.25f * w }
                VisemeType.DD -> { jaw += 0.42f * w; stretch += 0.18f * w }
                VisemeType.KK -> { jaw += 0.48f * w }
                VisemeType.CH -> { jaw += 0.30f * w; funnel += 0.50f * w }
                VisemeType.SS -> { jaw += 0.16f * w; stretch += 0.55f * w }
                VisemeType.NN -> { jaw += 0.28f * w; close += 0.22f * w }
                VisemeType.RR -> { jaw += 0.40f * w; funnel += 0.32f * w }
                VisemeType.AA -> { jaw += 0.92f * w }
                VisemeType.E -> { jaw += 0.56f * w; stretch += 0.48f * w; smile += 0.14f * w }
                VisemeType.I -> { jaw += 0.28f * w; stretch += 0.72f * w; smile += 0.22f * w }
                VisemeType.O -> { jaw += 0.68f * w; funnel += 0.78f * w }
                VisemeType.U -> { jaw += 0.32f * w; pucker += 0.88f * w; funnel += 0.52f * w }
            }
        }

        accumulate(sample.primary, sample.primaryWeight)
        accumulate(sample.secondary, sample.secondaryWeight)

        // Blend phoneme articulation with true audio energy so pauses close cleanly
        val energyMod = if (audioDriven) (0.35f + 0.85f * rms) else 1.0f
        return VisemeTargets(
            jawOpen = (jaw * energyMod * gain).coerceIn(0f, 1f),
            mouthClose = close.coerceIn(0f, 1f),
            mouthFunnel = (funnel * energyMod * gain).coerceIn(0f, 1f),
            mouthPucker = (pucker * energyMod * gain).coerceIn(0f, 1f),
            mouthStretch = (stretch * energyMod * gain).coerceIn(0f, 1f),
            mouthPress = (press * gain).coerceIn(0f, 1f),
            smileBoost = (smile * energyMod).coerceIn(0f, 0.35f)
        )
    }

    private data class EmotionTargets(
        val smile: Float = 0f,
        val frown: Float = 0f,
        val cheekSquint: Float = 0f,
        val jawOpen: Float = 0f,
        val eyeSquint: Float = 0f,
        val eyeWide: Float = 0f,
        val browInnerUp: Float = 0f,
        val browDownLeft: Float = 0f,
        val browDownRight: Float = 0f,
        val browOuterUpLeft: Float = 0f,
        val browOuterUpRight: Float = 0f,
        val noseSneer: Float = 0f,
        val gazeX: Float = 0f,
        val gazeY: Float = 0f,
        val headYaw: Float = 0f,
        val headPitch: Float = 0f,
        val headRoll: Float = 0f
    )

    private fun computeEmotionTargets(
        expr: AvatarExpression,
        gain: Float,
        tSec: Double,
        speaking: Boolean
    ): EmotionTargets = when (expr) {
        AvatarExpression.NEUTRAL -> EmotionTargets()
        AvatarExpression.HAPPY -> EmotionTargets(
            smile = 0.72f * gain,
            cheekSquint = 0.48f * gain,
            browOuterUpLeft = 0.14f * gain,
            browOuterUpRight = 0.14f * gain,
            headPitch = 0.06f * gain
        )
        AvatarExpression.LAUGHING -> {
            val chuckle = ((sin(tSec * 14.0) * 0.5 + 0.5) * if (speaking) 0.25 else 0.45).toFloat()
            EmotionTargets(
                smile = 0.96f * gain,
                cheekSquint = 0.80f * gain,
                eyeSquint = 0.32f * gain,
                jawOpen = (0.30f + chuckle * 0.38f) * gain,
                browOuterUpLeft = 0.24f * gain,
                browOuterUpRight = 0.24f * gain,
                headPitch = (0.12f - chuckle * 0.22f) * gain,
                headRoll = (sin(tSec * 4.5) * 0.16f).toFloat() * gain
            )
        }
        AvatarExpression.SAD -> EmotionTargets(
            frown = 0.74f * gain,
            browInnerUp = 0.72f * gain,
            browDownLeft = 0.15f * gain,
            browDownRight = 0.15f * gain,
            eyeSquint = 0.12f * gain,
            gazeY = -0.22f * gain,
            headPitch = -0.24f * gain,
            headRoll = 0.14f * gain
        )
        AvatarExpression.ANGRY -> EmotionTargets(
            browDownLeft = 0.88f * gain,
            browDownRight = 0.88f * gain,
            frown = 0.58f * gain,
            noseSneer = 0.65f * gain,
            eyeSquint = 0.22f * gain,
            headPitch = -0.10f * gain
        )
        AvatarExpression.SURPRISED -> EmotionTargets(
            browInnerUp = 0.82f * gain,
            browOuterUpLeft = 0.85f * gain,
            browOuterUpRight = 0.85f * gain,
            eyeWide = 0.88f * gain,
            jawOpen = (if (speaking) 0.18f else 0.42f) * gain,
            headPitch = 0.14f * gain
        )
        AvatarExpression.THINKING -> EmotionTargets(
            browInnerUp = 0.25f * gain,
            browDownLeft = 0.42f * gain,
            browOuterUpRight = 0.52f * gain,
            gazeX = 0.42f * gain,
            gazeY = 0.36f * gain,
            headYaw = 0.20f * gain,
            headRoll = 0.26f * gain
        )
    }
}
