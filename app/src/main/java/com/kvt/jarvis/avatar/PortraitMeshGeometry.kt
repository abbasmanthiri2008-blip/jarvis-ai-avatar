package com.kvt.jarvis.avatar

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Builds the seamless full-portrait deformable mesh anchored to MediaPipe's
 * 468 canonical facial landmarks (`assets/face_mesh_tris.bin`, 898 official triangles).
 *
 * Topology:
 * - Vertices [0..467]: real detected facial landmarks (skin, eyes, brows, nose, lips, jaw)
 * - Vertices [468..503]: outer smooth halo ring around head/hair/neck/ears (pinned smoothly)
 * - Vertices [504..539]: image-perimeter boundary vertices along [0..1] square (fully pinned)
 *
 * Extra overlay geometry:
 * - Inner mouth cavity fan strictly following the displaced inner lip loop (10 upper + 10 lower)
 *   so speech opens into a realistic shaded oral cavity with soft teeth hint — never stretched black lips!
 */
class PortraitMeshGeometry(
    context: Context,
    val faceData: DetectedFaceData
) {
    // Base canonical triangle indices from assets/face_mesh_tris.bin (898 face triangles)
    private val baseFaceTris: ShortArray = loadCanonicalTriangles(context)

    // Ordered 36-vertex FACEMESH_FACE_OVAL loop (clockwise/counter-clockwise around jaw & forehead)
    private val faceOvalLoop = intArrayOf(
        10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288,
        397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136,
        172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109
    )

    // Ordered inner lip contour (official MediaPipe indices)
    val upperLipInner = intArrayOf(78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308)
    val lowerLipInner = intArrayOf(78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308)
    private val outerLipUpper = intArrayOf(61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291)
    private val outerLipLower = intArrayOf(61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291)

    // Eye contours (subject's right eye = viewer's left, subject's left eye = viewer's right)
    private val rightEyeUpper = intArrayOf(33, 246, 161, 160, 159, 158, 157, 173, 133)
    private val rightEyeLower = intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133)
    private val leftEyeUpper = intArrayOf(362, 398, 384, 385, 386, 387, 388, 466, 263)
    private val leftEyeLower = intArrayOf(362, 382, 381, 380, 374, 373, 390, 249, 263)

    // Eyebrows
    private val rightBrowInner = intArrayOf(55, 107, 65, 66)
    private val rightBrowOuter = intArrayOf(46, 53, 52, 70, 63, 105)
    private val leftBrowInner = intArrayOf(285, 336, 295, 296)
    private val leftBrowOuter = intArrayOf(276, 283, 282, 300, 293, 334)

    val totalVertices = 468 + faceOvalLoop.size * 2 // 540 vertices
    val restX = FloatArray(totalVertices)
    val restY = FloatArray(totalVertices)
    val restZ = FloatArray(totalVertices)
    val texU = FloatArray(totalVertices)
    val texV = FloatArray(totalVertices)

    // Current deformed vertex positions (in normalized [0..1] image coords)
    val curX = FloatArray(totalVertices)
    val curY = FloatArray(totalVertices)

    // Full triangle index buffer (face + inner-ring + outer-ring)
    val meshIndices: ShortArray

    // Mouth cavity fan (center + 20 inner lip perimeter points)
    val mouthVertexBuffer = FloatArray(22 * 4) // x, y, u, v (local cavity UV)
    val mouthIndices: ShortArray

    // Anatomical metrics computed from the uploaded portrait
    val faceCenterX: Float
    val faceCenterY: Float
    val faceWidth: Float
    val faceHeight: Float
    val mouthCenterX: Float
    val mouthCenterY: Float
    val mouthHalfWidth: Float
    val leftEyeCenterX: Float
    val leftEyeCenterY: Float
    val leftEyeHalfH: Float
    val rightEyeCenterX: Float
    val rightEyeCenterY: Float
    val rightEyeHalfH: Float
    val noseTipX: Float
    val noseTipY: Float

    // Precomputed per-vertex region weights for super fast 60 fps CPU/GL update
    private val lipUpperWeight = FloatArray(468)
    private val lipLowerWeight = FloatArray(468)
    private val jawWeight = FloatArray(468)
    private val smileLeftWeight = FloatArray(468)
    private val smileRightWeight = FloatArray(468)
    private val mouthSideWeight = FloatArray(468) // -1 left corner .. +1 right corner
    private val mouthCornerProx = FloatArray(468)
    private val rightLidUpperW = FloatArray(468)
    private val rightLidLowerW = FloatArray(468)
    private val leftLidUpperW = FloatArray(468)
    private val leftLidLowerW = FloatArray(468)
    private val rightBrowInnerW = FloatArray(468)
    private val rightBrowOuterW = FloatArray(468)
    private val leftBrowInnerW = FloatArray(468)
    private val leftBrowOuterW = FloatArray(468)
    private val noseSneerW = FloatArray(468)
    private val cheekLeftW = FloatArray(468)
    private val cheekRightW = FloatArray(468)
    private val rigWeight = FloatArray(totalVertices) // head pose follow factor

    // Eye region polygon masks for real shader-based iris gaze shift
    val leftEyeRadius: Float
    val rightEyeRadius: Float

    // Output packed vertex array for OpenGL ES [x, y, u, v, shade]
    val packedVertices = FloatArray(totalVertices * 5)

    // Pre-allocated blink eyelid overlay quads (2 eyes)
    val eyeShadePoints = FloatArray(4) // lx, ly, rx, ry

    init {
        val lm = faceData.landmarks
        for (i in 0 until 468) {
            val p = lm[i]
            restX[i] = p.x
            restY[i] = p.y
            restZ[i] = p.z
            texU[i] = p.x
            texV[i] = p.y
            rigWeight[i] = 1.0f
        }

        // Compute face bounds & key centers
        val fMinX = faceOvalLoop.minOf { restX[it] }
        val fMaxX = faceOvalLoop.maxOf { restX[it] }
        val fMinY = faceOvalLoop.minOf { restY[it] }
        val fMaxY = faceOvalLoop.maxOf { restY[it] }
        faceCenterX = (fMinX + fMaxX) * 0.5f
        faceCenterY = (fMinY + fMaxY) * 0.5f
        faceWidth = max(fMaxX - fMinX, 0.1f)
        faceHeight = max(fMaxY - fMinY, 0.12f)

        mouthCenterX = (restX[61] + restX[291] + restX[13] + restX[14]) * 0.25f
        mouthCenterY = (restY[13] + restY[14]) * 0.5f
        mouthHalfWidth = max(abs(restX[291] - restX[61]) * 0.5f, faceWidth * 0.14f)

        rightEyeCenterX = (restX[33] + restX[133]) * 0.5f
        rightEyeCenterY = (restY[159] + restY[145]) * 0.5f
        rightEyeHalfH = max(abs(restY[145] - restY[159]) * 0.5f, faceHeight * 0.015f)
        rightEyeRadius = max(abs(restX[133] - restX[33]) * 0.48f, 0.01f)

        leftEyeCenterX = (restX[362] + restX[263]) * 0.5f
        leftEyeCenterY = (restY[386] + restY[374]) * 0.5f
        leftEyeHalfH = max(abs(restY[374] - restY[386]) * 0.5f, faceHeight * 0.015f)
        leftEyeRadius = max(abs(restX[263] - restX[362]) * 0.48f, 0.01f)

        noseTipX = restX[1]
        noseTipY = restY[1]

        // Build outer halo ring (468..503) & edge-pinned perimeter ring (504..539)
        val n = faceOvalLoop.size
        val haloStart = 468
        val borderStart = 468 + n
        for (k in 0 until n) {
            val ovIdx = faceOvalLoop[k]
            val dx = restX[ovIdx] - faceCenterX
            val dy = restY[ovIdx] - faceCenterY
            val angle = atan2(dy, dx)

            // Halo expands smoothly to include ears, hair, neck & collar
            val hx = (faceCenterX + dx * 1.48f).coerceIn(0.02f, 0.98f)
            val hy = (faceCenterY + dy * (if (dy > 0) 1.52f else 1.62f)).coerceIn(0.02f, 0.98f)
            restX[haloStart + k] = hx
            restY[haloStart + k] = hy
            restZ[haloStart + k] = 0.05f
            texU[haloStart + k] = hx
            texV[haloStart + k] = hy
            rigWeight[haloStart + k] = 0.32f

            // Project ray to exact [0..1] image boundary square so zero corners are missed
            val c = cos(angle)
            val s = sin(angle)
            val tx = if (c > 0.0001f) (1f - faceCenterX) / c
            else if (c < -0.0001f) (0f - faceCenterX) / c else 10f
            val ty = if (s > 0.0001f) (1f - faceCenterY) / s
            else if (s < -0.0001f) (0f - faceCenterY) / s else 10f
            val t = min(tx, ty).coerceAtLeast(0.01f)
            val bx = (faceCenterX + c * t).coerceIn(0f, 1f)
            val by = (faceCenterY + s * t).coerceIn(0f, 1f)
            restX[borderStart + k] = bx
            restY[borderStart + k] = by
            restZ[borderStart + k] = 0.1f
            texU[borderStart + k] = bx
            texV[borderStart + k] = by
            rigWeight[borderStart + k] = 0.0f
        }

        // Stitch full index list: canonical 898 face tris + 72 halo tris + 72 border tris
        val extraTris = n * 4 // 144 extra triangles
        meshIndices = ShortArray(baseFaceTris.size + extraTris * 3)
        baseFaceTris.copyInto(meshIndices, 0)
        var ptr = baseFaceTris.size
        for (k in 0 until n) {
            val kNext = (k + 1) % n
            val o0 = faceOvalLoop[k].toShort()
            val o1 = faceOvalLoop[kNext].toShort()
            val h0 = (haloStart + k).toShort()
            val h1 = (haloStart + kNext).toShort()
            val b0 = (borderStart + k).toShort()
            val b1 = (borderStart + kNext).toShort()

            meshIndices[ptr++] = o0; meshIndices[ptr++] = h0; meshIndices[ptr++] = o1
            meshIndices[ptr++] = o1; meshIndices[ptr++] = h0; meshIndices[ptr++] = h1

            meshIndices[ptr++] = h0; meshIndices[ptr++] = b0; meshIndices[ptr++] = h1
            meshIndices[ptr++] = h1; meshIndices[ptr++] = b0; meshIndices[ptr++] = b1
        }

        // Build inner mouth fan indices (center 0 + ring 1..20 wrapping back to 1)
        val mTris = ArrayList<Short>(20 * 3)
        for (k in 1..20) {
            val next = if (k == 20) 1 else k + 1
            mTris += 0.toShort()
            mTris += k.toShort()
            mTris += next.toShort()
        }
        mouthIndices = mTris.toShortArray()

        // Precompute smooth anatomical vertex weights
        precomputeWeights()
        update(FaceBlendshapes(), 0f)
    }

    private fun precomputeWeights() {
        val upperSet = (upperLipInner + outerLipUpper).toSet()
        val lowerSet = (lowerLipInner + outerLipLower).toSet()
        val rEyeUpSet = rightEyeUpper.toSet()
        val rEyeLowSet = rightEyeLower.toSet()
        val lEyeUpSet = leftEyeUpper.toSet()
        val lEyeLowSet = leftEyeLower.toSet()

        for (i in 0 until 468) {
            val x = restX[i]
            val y = restY[i]

            // Distance to mouth
            val mdx = (x - mouthCenterX) / mouthHalfWidth
            val mdy = (y - mouthCenterY) / (faceHeight * 0.14f)
            val mDist = hypot(mdx, mdy)

            mouthSideWeight[i] = mdx.coerceIn(-1.5f, 1.5f)
            mouthCornerProx[i] = smoothstep(1.35f, 0.25f, abs(abs(mdx) - 0.95f)) *
                smoothstep(1.4f, 0.0f, abs(mdy))

            // Lips
            if (i in upperSet) {
                lipUpperWeight[i] = if (i in upperLipInner) 1.0f else 0.72f
            } else if (y < mouthCenterY && y > noseTipY - faceHeight * 0.01f && abs(mdx) < 1.35f) {
                lipUpperWeight[i] = 0.28f * smoothstep(1.35f, 0.2f, mDist)
            }

            if (i in lowerSet) {
                lipLowerWeight[i] = if (i in lowerLipInner) 1.0f else 0.80f
            } else if (y >= mouthCenterY && abs(mdx) < 1.65f) {
                lipLowerWeight[i] = 0.35f * smoothstep(1.8f, 0.2f, mDist)
            }

            // Smooth jaw opening gradient below mouth center (excludes nose & upper face)
            if (y >= mouthCenterY - faceHeight * 0.012f && i !in upperSet) {
                val chinFactor = smoothstep(mouthCenterY - faceHeight * 0.02f, mouthCenterY + faceHeight * 0.10f, y)
                val horizFactor = smoothstep(faceWidth * 0.62f, faceWidth * 0.12f, abs(x - mouthCenterX))
                jawWeight[i] = chinFactor * horizFactor
                if (i in lowerSet) jawWeight[i] = max(jawWeight[i], 0.96f)
            }

            // Smile/frown corners & cheeks
            val dLeftCorner = hypot((x - restX[61]) / (faceWidth * 0.26f), (y - restY[61]) / (faceHeight * 0.20f))
            val dRightCorner = hypot((x - restX[291]) / (faceWidth * 0.26f), (y - restY[291]) / (faceHeight * 0.20f))
            smileLeftWeight[i] = smoothstep(1.1f, 0.0f, dLeftCorner)
            smileRightWeight[i] = smoothstep(1.1f, 0.0f, dRightCorner)

            val dCheekL = hypot((x - restX[205]) / (faceWidth * 0.22f), (y - restY[205]) / (faceHeight * 0.16f))
            val dCheekR = hypot((x - restX[425]) / (faceWidth * 0.22f), (y - restY[425]) / (faceHeight * 0.16f))
            cheekLeftW[i] = smoothstep(1.0f, 0.0f, dCheekL)
            cheekRightW[i] = smoothstep(1.0f, 0.0f, dCheekR)

            // Eyelids (keep corners 33, 133, 362, 263 pinned!)
            if (i in rEyeUpSet && i != 33 && i != 133) rightLidUpperW[i] = 1.0f
            else if (i in rEyeLowSet && i != 33 && i != 133) rightLidLowerW[i] = 0.85f
            if (i in lEyeUpSet && i != 362 && i != 263) leftLidUpperW[i] = 1.0f
            else if (i in lEyeLowSet && i != 362 && i != 263) leftLidLowerW[i] = 0.85f

            // Eyebrow influence with soft falloff to forehead
            rightBrowInnerW[i] = influenceFromSet(x, y, rightBrowInner, faceWidth * 0.15f, faceHeight * 0.09f)
            rightBrowOuterW[i] = influenceFromSet(x, y, rightBrowOuter, faceWidth * 0.16f, faceHeight * 0.09f)
            leftBrowInnerW[i] = influenceFromSet(x, y, leftBrowInner, faceWidth * 0.15f, faceHeight * 0.09f)
            leftBrowOuterW[i] = influenceFromSet(x, y, leftBrowOuter, faceWidth * 0.16f, faceHeight * 0.09f)

            // Nose sneer / upper lip lift
            val dNose = hypot((x - noseTipX) / (faceWidth * 0.18f), (y - (noseTipY - faceHeight * 0.02f)) / (faceHeight * 0.12f))
            noseSneerW[i] = smoothstep(1.0f, 0.0f, dNose) * if (i == 1 || i == 4) 0.15f else 1.0f
        }
    }

    private fun influenceFromSet(x: Float, y: Float, set: IntArray, rx: Float, ry: Float): Float {
        var best = 0f
        for (idx in set) {
            val d = hypot((x - restX[idx]) / rx, (y - restY[idx]) / ry)
            val w = smoothstep(1.0f, 0.0f, d)
            if (w > best) best = w
        }
        return best
    }

    /**
     * Applies real-time ARKit-compatible blendshapes + 2.5D head pose directly
     * onto the 540-vertex full-portrait mesh and updates the inner mouth cavity polygon.
     */
    fun update(b: FaceBlendshapes, timeSec: Float) {
        val jawDrop = b.jawOpen * faceHeight * 0.092f * (1f - b.mouthPress * 0.72f)
        val upperLipRaise = b.jawOpen * faceHeight * 0.013f * (1f - b.mouthPress * 0.85f)
        val smileAmp = ((b.mouthSmileLeft + b.mouthSmileRight) * 0.5f)
        val frownAmp = ((b.mouthFrownLeft + b.mouthFrownRight) * 0.5f)
        val stretchX = b.mouthStretch * faceWidth * 0.026f
        val puckerX = (b.mouthPucker * 0.8f + b.mouthFunnel * 0.35f) * faceWidth * 0.036f
        val pressShift = b.mouthPress * faceHeight * 0.008f

        // 2.5D head pose coefficients (subtle, photorealistic, never rubbery!)
        val yawShift = b.headYaw * faceWidth * 0.055f
        val pitchShift = -b.headPitch * faceHeight * 0.045f
        val rollRad = b.headRoll * 0.075f
        val cosR = cos(rollRad)
        val sinR = sin(rollRad)
        val breathY = -b.breathOffset * faceHeight * 0.008f

        for (i in 0 until totalVertices) {
            var x = restX[i]
            var y = restY[i]
            var shade = 1.0f

            if (i < 468) {
                // 1. Mouth articulation (Tamil lip-sync)
                val uLip = lipUpperWeight[i]
                val lLip = lipLowerWeight[i]
                val jw = jawWeight[i]
                if (jw > 0f) {
                    y += jawDrop * jw
                    // Subtle narrowing when jaw drops wide
                    x -= (x - mouthCenterX) * 0.06f * b.jawOpen * jw
                }
                if (uLip > 0f) {
                    y -= upperLipRaise * uLip
                    y += pressShift * uLip
                    y -= b.mouthFunnel * faceHeight * 0.014f * uLip
                    y -= b.noseSneer * faceHeight * 0.012f * uLip
                }
                if (lLip > 0f) {
                    y -= pressShift * lLip
                    y += b.mouthFunnel * faceHeight * 0.010f * lLip
                }

                // Horizontal lip shaping (E/I stretch vs O/U pucker)
                val mVertEnv = max(uLip, max(lLip, mouthCornerProx[i]))
                if (mVertEnv > 0f) {
                    val side = mouthSideWeight[i].coerceIn(-1.1f, 1.1f)
                    x += side * stretchX * mVertEnv
                    x -= side * puckerX * mVertEnv
                }

                // 2. Emotional smile / frown & cheek lift (Duchenne smile!)
                val sl = smileLeftWeight[i]
                val sr = smileRightWeight[i]
                if (sl > 0f) {
                    x -= b.mouthSmileLeft * faceWidth * 0.022f * sl
                    y -= b.mouthSmileLeft * faceHeight * 0.024f * sl
                    y += b.mouthFrownLeft * faceHeight * 0.022f * sl
                }
                if (sr > 0f) {
                    x += b.mouthSmileRight * faceWidth * 0.022f * sr
                    y -= b.mouthSmileRight * faceHeight * 0.024f * sr
                    y += b.mouthFrownRight * faceHeight * 0.022f * sr
                }
                val chL = cheekLeftW[i]
                val chR = cheekRightW[i]
                if (chL > 0f) y -= (b.cheekSquintLeft * 0.7f + smileAmp * 0.3f) * faceHeight * 0.018f * chL
                if (chR > 0f) y -= (b.cheekSquintRight * 0.7f + smileAmp * 0.3f) * faceHeight * 0.018f * chR

                // 3. Natural Eyelid Blink & Eye Wide
                if (rightLidUpperW[i] > 0f) {
                    val closeTarget = rightEyeCenterY + rightEyeHalfH * 0.32f
                    val closedY = y + (closeTarget - y) * b.eyeBlinkRight
                    y = closedY - b.eyeWideRight * faceHeight * 0.014f
                    shade -= b.eyeBlinkRight * 0.14f
                }
                if (rightLidLowerW[i] > 0f) {
                    val closeTarget = rightEyeCenterY + rightEyeHalfH * 0.35f
                    y += (closeTarget - y) * b.eyeBlinkRight * 0.58f
                    y += b.eyeWideRight * faceHeight * 0.008f
                }
                if (leftLidUpperW[i] > 0f) {
                    val closeTarget = leftEyeCenterY + leftEyeHalfH * 0.32f
                    val closedY = y + (closeTarget - y) * b.eyeBlinkLeft
                    y = closedY - b.eyeWideLeft * faceHeight * 0.014f
                    shade -= b.eyeBlinkLeft * 0.14f
                }
                if (leftLidLowerW[i] > 0f) {
                    val closeTarget = leftEyeCenterY + leftEyeHalfH * 0.35f
                    y += (closeTarget - y) * b.eyeBlinkLeft * 0.58f
                    y += b.eyeWideLeft * faceHeight * 0.008f
                }

                // 4. Eyebrow articulation
                val browLift = faceHeight * 0.032f
                y -= b.browInnerUp * browLift * max(rightBrowInnerW[i], leftBrowInnerW[i])
                y -= b.browOuterUpRight * browLift * rightBrowOuterW[i]
                y -= b.browOuterUpLeft * browLift * leftBrowOuterW[i]
                y += b.browDownRight * browLift * 0.85f * max(rightBrowInnerW[i], rightBrowOuterW[i] * 0.65f)
                y += b.browDownLeft * browLift * 0.85f * max(leftBrowInnerW[i], leftBrowOuterW[i] * 0.65f)
                shade -= (b.browDownLeft * leftBrowInnerW[i] + b.browDownRight * rightBrowInnerW[i]) * 0.09f

                // 5. Nose sneer
                if (noseSneerW[i] > 0f) {
                    y -= b.noseSneer * faceHeight * 0.011f * noseSneerW[i]
                }

                // Slight ambient shading under jaw when speaking/smiling
                shade -= (frownAmp * 0.04f * mouthCornerProx[i])
            }

            // 6. Smooth 2.5D head pose + breathing (weighted by rigWeight so image edges stay locked!)
            val rw = rigWeight[i]
            if (rw > 0f) {
                val relX = x - faceCenterX
                val relY = y - faceCenterY
                // Pseudo-3D depth parallax: nose projects further forward than ears
                val depthParallax = if (i < 468) (1.0f - (restZ[i] * 2.2f)).coerceIn(0.65f, 1.35f) else 0.72f
                val rx = relX * cosR - relY * sinR
                val ry = relX * sinR + relY * cosR
                x = faceCenterX + relX + (rx - relX) * rw + yawShift * rw * depthParallax
                y = faceCenterY + relY + (ry - relY) * rw + pitchShift * rw * depthParallax + breathY * rw

                // Subtle directional key lighting responding to head yaw
                if (i < 468) {
                    val normSide = (relX / (faceWidth * 0.5f)).coerceIn(-1f, 1f)
                    shade += normSide * b.headYaw * 0.065f
                }
            }

            // Clamp outer perimeter vertices strictly inside [0..1]
            if (i >= 468 + faceOvalLoop.size) {
                x = restX[i]
                y = restY[i]
            }

            curX[i] = x
            curY[i] = y

            val o = i * 5
            packedVertices[o] = x
            packedVertices[o + 1] = y
            packedVertices[o + 2] = texU[i]
            packedVertices[o + 3] = texV[i]
            packedVertices[o + 4] = shade.coerceIn(0.68f, 1.15f)
        }

        // Update inner mouth cavity polygon strictly from the displaced inner lip landmarks!
        updateMouthCavity(b)
    }

    private fun updateMouthCavity(b: FaceBlendshapes) {
        // Loop clockwise: upperLipInner[0..10], lowerLipInner[9..1] (20 unique perimeter points)
        val ring = IntArray(20)
        for (i in 0..10) ring[i] = upperLipInner[i]
        for (i in 0 until 9) ring[11 + i] = lowerLipInner[9 - i]

        var cx = 0f
        var cy = 0f
        for (idx in ring) {
            cx += curX[idx]
            cy += curY[idx]
        }
        cx /= ring.size
        cy /= ring.size

        // Vertex 0: cavity center
        mouthVertexBuffer[0] = cx
        mouthVertexBuffer[1] = cy
        mouthVertexBuffer[2] = 0.5f
        mouthVertexBuffer[3] = 0.5f

        val halfW = max(abs(curX[308] - curX[78]) * 0.5f, 0.005f)
        val halfH = max(abs(curY[14] - curY[13]) * 0.5f, 0.002f)

        // Small inward pull on opening prevents cavity from leaking past closed edges
        val inset = if (b.jawOpen > 0.05f) 0.96f else 0.72f
        for (k in 0 until 20) {
            val idx = ring[k]
            val vx = cx + (curX[idx] - cx) * inset
            val vy = cy + (curY[idx] - cy) * inset
            val o = (k + 1) * 4
            mouthVertexBuffer[o] = vx
            mouthVertexBuffer[o + 1] = vy
            mouthVertexBuffer[o + 2] = ((vx - cx) / halfW * 0.5f + 0.5f).coerceIn(0f, 1f)
            mouthVertexBuffer[o + 3] = ((vy - cy) / halfH * 0.5f + 0.5f).coerceIn(0f, 1f)
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = if (edge0 < edge1) ((x - edge0) / (edge1 - edge0))
        else ((edge0 - x) / (edge0 - edge1))
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun loadCanonicalTriangles(context: Context): ShortArray {
        val bytes = context.assets.open("face_mesh_tris.bin").use { it.readBytes() }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val triCount = bb.int
        val arr = ShortArray(triCount * 3)
        for (i in arr.indices) {
            arr[i] = bb.short
        }
        return arr
    }
}
