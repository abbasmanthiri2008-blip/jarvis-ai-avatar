package com.kvt.jarvis.avatar

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3.0 real-time deformable portrait mesh renderer.
 *
 * - Uploads the user's real portrait photo as a high-res GL texture (100% identity preservation).
 * - Animates all 468 MediaPipe facial vertices + outer halo/border at 30–60 fps.
 * - Renders subtle iris/pupil UV gaze displacement inside the real eye contours.
 * - Renders a physically feathered inner oral cavity with subtle upper teeth hint
 *   strictly bounded by the displaced inner lip polygon when the jaw opens.
 * - Optional live wireframe/landmark debug overlay so users can inspect real mesh deformation.
 */
class RealisticAvatarGLRenderer(
    private val context: Context,
    private val syncEngine: AvatarSyncEngine,
    private val settingsProvider: () -> AvatarSettings,
    private val onDiagnostics: (SyncDiagnostics) -> Unit,
    private val onGpuDetected: (String) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile private var pendingBitmap: Bitmap? = null
    @Volatile private var pendingFaceData: DetectedFaceData? = null
    @Volatile private var uploadedBitmap: Bitmap? = null
    @Volatile private var uploadedFaceData: DetectedFaceData? = null
    @Volatile private var showDebugMesh: Boolean = false
    @Volatile private var lastReportTimeMs: Long = 0L

    private var meshProgram = 0
    private var mouthProgram = 0
    private var debugProgram = 0
    private var portraitTexId = 0

    private var geometry: PortraitMeshGeometry? = null
    private var meshVertexBuf: FloatBuffer? = null
    private var meshIndexBuf: ShortBuffer? = null
    private var mouthVertexBuf: FloatBuffer? = null
    private var mouthIndexBuf: ShortBuffer? = null

    private var viewWidth = 1
    private var viewHeight = 1
    private var imageAspect = 0.75f

    private var fpsCounter = 0
    private var fpsWindowStartMs = 0L
    private var currentFps = 0

    fun setAvatarData(bitmap: Bitmap, faceData: DetectedFaceData) {
        if (bitmap.isRecycled) return
        // Avoid re-uploading texture & reallocating DirectByteBuffers on every micRms/diagnostics recomposition!
        if (bitmap === uploadedBitmap && faceData === uploadedFaceData) return
        pendingBitmap = bitmap
        pendingFaceData = faceData
    }

    fun setShowDebugMesh(enabled: Boolean) {
        showDebugMesh = enabled
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.024f, 0.055f, 0.102f, 1.0f)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        val rendererName = GLES30.glGetString(GLES30.GL_RENDERER) ?: "Unknown GLES GPU"
        onGpuDetected(rendererName)

        // Reset texture handle on fresh EGL context so avatar re-uploads cleanly after pause/resume
        portraitTexId = 0
        val prevBmp = uploadedBitmap
        val prevFace = uploadedFaceData
        uploadedBitmap = null
        uploadedFaceData = null
        if (pendingBitmap == null && prevBmp != null && !prevBmp.isRecycled && prevFace != null) {
            pendingBitmap = prevBmp
            pendingFaceData = prevFace
        }

        meshProgram = createProgram(MESH_VERTEX_SHADER, MESH_FRAGMENT_SHADER)
        mouthProgram = createProgram(MOUTH_VERTEX_SHADER, MOUTH_FRAGMENT_SHADER)
        debugProgram = createProgram(DEBUG_VERTEX_SHADER, DEBUG_FRAGMENT_SHADER)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        // Upload any newly chosen portrait texture & build its canonical 540-vertex mesh on GL thread
        val bmp = pendingBitmap
        val face = pendingFaceData
        if (bmp != null && face != null && !bmp.isRecycled) {
            pendingBitmap = null
            pendingFaceData = null
            try {
                uploadPortraitTexture(bmp)
                imageAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                val geo = PortraitMeshGeometry(context, face)
                geometry = geo
                meshVertexBuf = allocateFloatBuffer(geo.packedVertices.size)
                meshIndexBuf = allocateShortBuffer(geo.meshIndices)
                mouthVertexBuf = allocateFloatBuffer(geo.mouthVertexBuffer.size)
                mouthIndexBuf = allocateShortBuffer(geo.mouthIndices)
                uploadedBitmap = bmp
                uploadedFaceData = face
            } catch (_: Throwable) {
                return
            }
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val geo = geometry ?: return
        if (portraitTexId == 0) return

        val nowMs = System.nanoTime() / 1_000_000L
        fpsCounter++
        if (fpsWindowStartMs == 0L) fpsWindowStartMs = nowMs
        if (nowMs - fpsWindowStartMs >= 1000L) {
            currentFps = fpsCounter
            fpsCounter = 0
            fpsWindowStartMs = nowMs
        }

        val settings = settingsProvider()
        val (blendshapes, diag) = syncEngine.step(nowMs, settings, currentFps)
        geo.update(blendshapes, nowMs / 1000f)

        if (nowMs - lastReportTimeMs >= 90L) {
            lastReportTimeMs = nowMs
            onDiagnostics(diag)
        }

        // Aspect-preserving center-crop transform (fills screen cleanly, zero stretching!)
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (viewAspect > imageAspect) {
            scaleX = 1.0f
            scaleY = viewAspect / imageAspect
        } else {
            scaleX = imageAspect / viewAspect
            scaleY = 1.0f
        }
        // Subtle zoom so head turns stay framed neatly with zero border seam
        val zoom = 1.03f
        val sx = scaleX * zoom
        val sy = scaleY * zoom

        // 1. Draw textured deformable full-portrait mesh (with shader eye-gaze UV shift!)
        val mvb = meshVertexBuf ?: return
        mvb.clear()
        mvb.put(geo.packedVertices)
        mvb.position(0)

        GLES30.glUseProgram(meshProgram)
        val uScale = GLES30.glGetUniformLocation(meshProgram, "uScale")
        val uTex = GLES30.glGetUniformLocation(meshProgram, "uTexture")
        val uLEye = GLES30.glGetUniformLocation(meshProgram, "uLeftEyeCenter")
        val uREye = GLES30.glGetUniformLocation(meshProgram, "uRightEyeCenter")
        val uEyeRad = GLES30.glGetUniformLocation(meshProgram, "uEyeRadii")
        val uGaze = GLES30.glGetUniformLocation(meshProgram, "uGazeOffset")

        GLES30.glUniform2f(uScale, sx, sy)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, portraitTexId)
        GLES30.glUniform1i(uTex, 0)
        GLES30.glUniform2f(uLEye, geo.leftEyeCenterX, geo.leftEyeCenterY)
        GLES30.glUniform2f(uREye, geo.rightEyeCenterX, geo.rightEyeCenterY)
        GLES30.glUniform2f(uEyeRad, geo.leftEyeRadius, geo.rightEyeRadius)
        // Subtle iris shift strictly bounded inside real eye socket
        val maxIrisShift = geo.leftEyeRadius * 0.22f
        val gazeShiftX = blendshapes.eyeLookX * maxIrisShift * (1f - blendshapes.eyeBlinkLeft * 0.9f)
        val gazeShiftY = -blendshapes.eyeLookY * maxIrisShift * 0.55f * (1f - blendshapes.eyeBlinkLeft * 0.9f)
        GLES30.glUniform2f(uGaze, gazeShiftX, gazeShiftY)

        val stride = 5 * 4
        val aPos = GLES30.glGetAttribLocation(meshProgram, "aPos")
        val aUv = GLES30.glGetAttribLocation(meshProgram, "aUv")
        val aShade = GLES30.glGetAttribLocation(meshProgram, "aShade")

        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glEnableVertexAttribArray(aUv)
        GLES30.glEnableVertexAttribArray(aShade)

        mvb.position(0)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, stride, mvb)
        mvb.position(2)
        GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, stride, mvb)
        mvb.position(4)
        GLES30.glVertexAttribPointer(aShade, 1, GLES30.GL_FLOAT, false, stride, mvb)

        GLES30.glDrawElements(
            GLES30.GL_TRIANGLES,
            geo.meshIndices.size,
            GLES30.GL_UNSIGNED_SHORT,
            meshIndexBuf
        )

        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aUv)
        GLES30.glDisableVertexAttribArray(aShade)

        // 2. Render realistic inner mouth cavity strictly inside displaced inner lip contour
        val mouthOpenFactor = (blendshapes.jawOpen * (1f - blendshapes.mouthPress * 0.85f)).coerceIn(0f, 1f)
        if (mouthOpenFactor > 0.04f) {
            val cb = mouthVertexBuf ?: return
            cb.clear()
            cb.put(geo.mouthVertexBuffer)
            cb.position(0)

            GLES30.glUseProgram(mouthProgram)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(mouthProgram, "uScale"), sx, sy)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(mouthProgram, "uOpen"), mouthOpenFactor)
            val aoBoost = if (settings.quality == AnimationQuality.ULTRA) 1.0f else 0.78f
            GLES30.glUniform1f(GLES30.glGetUniformLocation(mouthProgram, "uAo"), aoBoost)

            val mPos = GLES30.glGetAttribLocation(mouthProgram, "aPos")
            val mUv = GLES30.glGetAttribLocation(mouthProgram, "aCavityUv")
            val mStride = 4 * 4

            GLES30.glEnableVertexAttribArray(mPos)
            GLES30.glEnableVertexAttribArray(mUv)
            cb.position(0)
            GLES30.glVertexAttribPointer(mPos, 2, GLES30.GL_FLOAT, false, mStride, cb)
            cb.position(2)
            GLES30.glVertexAttribPointer(mUv, 2, GLES30.GL_FLOAT, false, mStride, cb)

            GLES30.glDrawElements(
                GLES30.GL_TRIANGLES,
                geo.mouthIndices.size,
                GLES30.GL_UNSIGNED_SHORT,
                mouthIndexBuf
            )
            GLES30.glDisableVertexAttribArray(mPos)
            GLES30.glDisableVertexAttribArray(mUv)
        }

        // 3. Optional live landmark mesh wireframe overlay (Avatar Studio verification toggle)
        if (showDebugMesh) {
            GLES30.glUseProgram(debugProgram)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(debugProgram, "uScale"), sx, sy)
            val dPos = GLES30.glGetAttribLocation(debugProgram, "aPos")
            GLES30.glEnableVertexAttribArray(dPos)
            mvb.position(0)
            GLES30.glVertexAttribPointer(dPos, 2, GLES30.GL_FLOAT, false, stride, mvb)
            GLES30.glLineWidth(1.5f)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 468)
            GLES30.glDrawElements(
                GLES30.GL_LINES,
                minOf(geo.meshIndices.size, 898 * 3),
                GLES30.GL_UNSIGNED_SHORT,
                meshIndexBuf
            )
            GLES30.glDisableVertexAttribArray(dPos)
        }
    }

    private fun uploadPortraitTexture(bitmap: Bitmap) {
        if (portraitTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(portraitTexId), 0)
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        portraitTexId = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, portraitTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    private fun allocateFloatBuffer(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun allocateShortBuffer(data: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(data)
            position(0)
        }

    private fun createProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSource)
        return GLES30.glCreateProgram().also { prog ->
            GLES30.glAttachShader(prog, vs)
            GLES30.glAttachShader(prog, fs)
            GLES30.glLinkProgram(prog)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
        }
    }

    private fun compileShader(type: Int, src: String): Int =
        GLES30.glCreateShader(type).also { shader ->
            GLES30.glShaderSource(shader, src)
            GLES30.glCompileShader(shader)
        }

    companion object {
        private const val MESH_VERTEX_SHADER = """
            #version 300 es
            in vec2 aPos;
            in vec2 aUv;
            in float aShade;
            uniform vec2 uScale;
            out vec2 vUv;
            out float vShade;
            void main() {
                vec2 ndc = vec2(aPos.x * 2.0 - 1.0, 1.0 - aPos.y * 2.0);
                gl_Position = vec4(ndc * uScale, 0.0, 1.0);
                vUv = aUv;
                vShade = aShade;
            }
        """

        private const val MESH_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec2 vUv;
            in float vShade;
            uniform sampler2D uTexture;
            uniform vec2 uLeftEyeCenter;
            uniform vec2 uRightEyeCenter;
            uniform vec2 uEyeRadii;
            uniform vec2 uGazeOffset;
            out vec4 fragColor;
            void main() {
                vec2 uv = vUv;
                // Subtle realistic iris/pupil UV gaze displacement inside real eye sockets
                float dl = length((vUv - uLeftEyeCenter) / vec2(uEyeRadii.x, uEyeRadii.x * 0.56));
                float dr = length((vUv - uRightEyeCenter) / vec2(uEyeRadii.y, uEyeRadii.y * 0.56));
                float wl = smoothstep(0.92, 0.25, dl);
                float wr = smoothstep(0.92, 0.25, dr);
                uv -= uGazeOffset * max(wl, wr);
                vec4 col = texture(uTexture, clamp(uv, 0.001, 0.999));
                // Subtle vignette-preserved 3D micro-shading from head motion
                fragColor = vec4(col.rgb * vShade, 1.0);
            }
        """

        private const val MOUTH_VERTEX_SHADER = """
            #version 300 es
            in vec2 aPos;
            in vec2 aCavityUv;
            uniform vec2 uScale;
            out vec2 vUv;
            void main() {
                vec2 ndc = vec2(aPos.x * 2.0 - 1.0, 1.0 - aPos.y * 2.0);
                gl_Position = vec4(ndc * uScale, 0.0, 1.0);
                vUv = aCavityUv;
            }
        """

        private const val MOUTH_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec2 vUv;
            uniform float uOpen;
            uniform float uAo;
            out vec4 fragColor;
            void main() {
                vec2 p = vUv - vec2(0.5);
                float r = length(p * vec2(1.85, 2.0));
                float edgeMask = smoothstep(1.02, 0.62, r);

                // Deep natural oral cavity gradient
                vec3 deep = vec3(0.08, 0.025, 0.032);
                vec3 warm = vec3(0.28, 0.10, 0.11);
                vec3 col = mix(warm, deep, smoothstep(0.1, 0.85, 1.0 - vUv.y));

                // Soft upper teeth band visible on open vowels (never harsh white!)
                float teethY = smoothstep(0.16, 0.28, vUv.y) * smoothstep(0.47, 0.31, vUv.y);
                float teethX = smoothstep(0.12, 0.28, vUv.x) * smoothstep(0.88, 0.72, vUv.x);
                float teethMask = teethY * teethX * smoothstep(0.10, 0.45, uOpen);
                vec3 teethCol = vec3(0.76, 0.72, 0.68) * (0.85 - 0.2 * abs(vUv.x - 0.5));
                col = mix(col, teethCol, teethMask * 0.76);

                // Soft lower tongue contour
                float tongueMask = smoothstep(0.58, 0.88, vUv.y) * smoothstep(0.18, 0.42, vUv.x) * smoothstep(0.82, 0.58, vUv.x);
                col = mix(col, vec3(0.42, 0.15, 0.17), tongueMask * 0.58);

                // Inner lip ambient occlusion shadow
                col *= (1.0 - (0.35 * uAo * smoothstep(0.35, 1.0, r)));
                float alpha = edgeMask * smoothstep(0.03, 0.16, uOpen);
                fragColor = vec4(col, alpha);
            }
        """

        private const val DEBUG_VERTEX_SHADER = """
            #version 300 es
            in vec2 aPos;
            uniform vec2 uScale;
            void main() {
                vec2 ndc = vec2(aPos.x * 2.0 - 1.0, 1.0 - aPos.y * 2.0);
                gl_Position = vec4(ndc * uScale, 0.0, 1.0);
                gl_PointSize = 5.0;
            }
        """

        private const val DEBUG_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            out vec4 fragColor;
            void main() {
                fragColor = vec4(0.337, 0.851, 1.0, 0.42);
            }
        """
    }
}
