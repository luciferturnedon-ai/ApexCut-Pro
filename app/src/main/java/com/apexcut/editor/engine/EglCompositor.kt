package com.apexcut.editor.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.Surface
import com.apexcut.editor.model.ColorGradeSettings
import com.apexcut.editor.model.TextAnimationType
import com.apexcut.editor.model.TextOverlaySettings
import com.apexcut.editor.model.TimeInterpolationMode
import com.apexcut.editor.model.TimelineClip
import com.apexcut.editor.model.TransitionType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * Multi-track OpenGL ES 2.0 compositor backed by EGL14 ping-pong framebuffers.
 * Works identically for BOTH:
 *  1. Real-time tablet preview (SurfaceTexture from Compose TextureView + hardware OES video slots)
 *  2. Hardware-accelerated video export (MediaCodec.createInputSurface())
 */
class EglCompositor(
    private val width: Int,
    private val height: Int,
    private val outputSurface: Surface,
    private val recordable: Boolean = false
) {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var compositeProgram = 0
    private var passthroughProgram = 0
    private var demoProgram = 0
    private var oesProgram = 0

    // Cached uniform & attribute locations for high-FPS tablet rendering
    private var uCompMvp = -1
    private var uCompTexMatrix = -1
    private var uCompTexelSize = -1
    private var uCompBaseTex = -1
    private var uCompLayerA = -1
    private var uCompLayerB = -1
    private var uCompInterpMode = -1
    private var uCompBlendAlpha = -1
    private var uCompOpacity = -1
    private var uCompBlendMode = -1
    private var uCompTransType = -1
    private var uCompTransProg = -1
    private var uCompTimeSec = -1
    private var uCompColorEnabled = -1
    private var uCompExposure = -1
    private var uCompContrast = -1
    private var uCompHighlights = -1
    private var uCompShadows = -1
    private var uCompWhites = -1
    private var uCompBlacks = -1
    private var uCompSaturation = -1
    private var uCompVibrance = -1
    private var uCompTemperature = -1
    private var uCompTint = -1
    private var uCompVignette = -1
    private var uCompBlur = -1
    private var uCompSharpen = -1
    private var uCompGlitch = -1
    private var uCompGrain = -1
    private var uCompChromaEnabled = -1
    private var uCompChromaColor = -1
    private var uCompChromaSim = -1
    private var uCompChromaSmooth = -1
    private var uCompChromaSpill = -1

    // Ping-pong accumulation FBOs (so multi-track blend modes read true accumulated background)
    private val accumFbo = IntArray(2)
    private val accumTex = IntArray(2)
    private var accumIndex = 0

    // Scratch FBO for rendering procedural demo patterns or converting OES textures to 2D RGBA
    private val scratchFbo = IntArray(1)
    private val scratchTex = IntArray(1)

    // Reusable 2D textures (avoids glGenTextures/glDeleteTextures churn per frame)
    private val reusableTexA = IntArray(1)
    private val reusableTexB = IntArray(1)

    // Flip-Y matrix for Android Bitmap textures
    private val flipYMatrix = FloatArray(16).apply {
        Matrix.setIdentityM(this, 0)
        Matrix.translateM(this, 0, 0f, 1f, 0f)
        Matrix.scaleM(this, 0, 1f, -1f, 1f)
    }

    private val quadVertices: FloatBuffer
    private val quadTexCoords: FloatBuffer
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val mvpMatrix = FloatArray(16)

    // Cache rendered text bitmap to avoid rebuilding identical frames at 60 fps
    private var cachedTextKey: String? = null
    private var cachedTextBitmap: Bitmap? = null

    private var initialized = false

    init {
        val verts = floatArrayOf(
            -1f, -1f, 0f,
             1f, -1f, 0f,
            -1f,  1f, 0f,
             1f,  1f, 0f
        )
        val uvs = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
        quadVertices = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(verts); position(0)
        }
        quadTexCoords = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(uvs); position(0)
        }
        setupEgl()
        setupGl()
        initialized = true
    }

    private fun setupEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        require(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        require(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to init EGL14" }

        val attribs = mutableListOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT
        )
        if (recordable) {
            attribs.add(EGLExt.EGL_RECORDABLE_ANDROID)
            attribs.add(1)
        }
        attribs.add(EGL14.EGL_NONE)

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        require(EGL14.eglChooseConfig(eglDisplay, attribs.toIntArray(), 0, configs, 0, 1, numConfigs, 0)) {
            "Unable to choose EGL config"
        }
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], outputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        makeCurrent()
    }

    fun makeCurrent() {
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun setupGl() {
        compositeProgram = GlShaders.linkProgram(GlShaders.VERTEX_SHADER, GlShaders.COMPOSITE_2D_FRAGMENT)
        passthroughProgram = GlShaders.linkProgram(GlShaders.VERTEX_SHADER, GlShaders.PASSTHROUGH_FRAGMENT)
        demoProgram = GlShaders.linkProgram(GlShaders.VERTEX_SHADER, GlShaders.DEMO_PATTERN_FRAGMENT)
        oesProgram = GlShaders.linkProgram(GlShaders.VERTEX_SHADER, GlShaders.OES_TO_2D_FRAGMENT)

        // Cache composite shader uniform locations
        uCompMvp = GLES20.glGetUniformLocation(compositeProgram, "uMvpMatrix")
        uCompTexMatrix = GLES20.glGetUniformLocation(compositeProgram, "uTexMatrix")
        uCompTexelSize = GLES20.glGetUniformLocation(compositeProgram, "uTexelSize")
        uCompBaseTex = GLES20.glGetUniformLocation(compositeProgram, "uBaseTex")
        uCompLayerA = GLES20.glGetUniformLocation(compositeProgram, "uLayerTexA")
        uCompLayerB = GLES20.glGetUniformLocation(compositeProgram, "uLayerTexB")
        uCompInterpMode = GLES20.glGetUniformLocation(compositeProgram, "uInterpMode")
        uCompBlendAlpha = GLES20.glGetUniformLocation(compositeProgram, "uBlendAlpha")
        uCompOpacity = GLES20.glGetUniformLocation(compositeProgram, "uOpacity")
        uCompBlendMode = GLES20.glGetUniformLocation(compositeProgram, "uBlendMode")
        uCompTransType = GLES20.glGetUniformLocation(compositeProgram, "uTransitionType")
        uCompTransProg = GLES20.glGetUniformLocation(compositeProgram, "uTransitionProgress")
        uCompTimeSec = GLES20.glGetUniformLocation(compositeProgram, "uTimeSec")
        uCompColorEnabled = GLES20.glGetUniformLocation(compositeProgram, "uColorEnabled")
        uCompExposure = GLES20.glGetUniformLocation(compositeProgram, "uExposure")
        uCompContrast = GLES20.glGetUniformLocation(compositeProgram, "uContrast")
        uCompHighlights = GLES20.glGetUniformLocation(compositeProgram, "uHighlights")
        uCompShadows = GLES20.glGetUniformLocation(compositeProgram, "uShadows")
        uCompWhites = GLES20.glGetUniformLocation(compositeProgram, "uWhites")
        uCompBlacks = GLES20.glGetUniformLocation(compositeProgram, "uBlacks")
        uCompSaturation = GLES20.glGetUniformLocation(compositeProgram, "uSaturation")
        uCompVibrance = GLES20.glGetUniformLocation(compositeProgram, "uVibrance")
        uCompTemperature = GLES20.glGetUniformLocation(compositeProgram, "uTemperature")
        uCompTint = GLES20.glGetUniformLocation(compositeProgram, "uTint")
        uCompVignette = GLES20.glGetUniformLocation(compositeProgram, "uVignette")
        uCompBlur = GLES20.glGetUniformLocation(compositeProgram, "uBlur")
        uCompSharpen = GLES20.glGetUniformLocation(compositeProgram, "uSharpen")
        uCompGlitch = GLES20.glGetUniformLocation(compositeProgram, "uGlitch")
        uCompGrain = GLES20.glGetUniformLocation(compositeProgram, "uGrain")
        uCompChromaEnabled = GLES20.glGetUniformLocation(compositeProgram, "uChromaEnabled")
        uCompChromaColor = GLES20.glGetUniformLocation(compositeProgram, "uChromaColor")
        uCompChromaSim = GLES20.glGetUniformLocation(compositeProgram, "uChromaSim")
        uCompChromaSmooth = GLES20.glGetUniformLocation(compositeProgram, "uChromaSmooth")
        uCompChromaSpill = GLES20.glGetUniformLocation(compositeProgram, "uChromaSpill")

        for (i in 0..1) {
            createFbo(width, height, accumFbo, accumTex, i)
        }
        createFbo(width, height, scratchFbo, scratchTex, 0)
        initReusableTexture(reusableTexA)
        initReusableTexture(reusableTexB)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    }

    private fun initReusableTexture(tex: IntArray) {
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun createExternalOesTexture(): Int {
        makeCurrent()
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return tex[0]
    }

    fun deleteTexture(texId: Int) {
        if (texId != 0 && initialized) {
            runCatching {
                makeCurrent()
                GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            }
        }
    }

    private fun createFbo(w: Int, h: Int, fbos: IntArray, texs: IntArray, index: Int) {
        GLES20.glGenFramebuffers(1, fbos, index)
        GLES20.glGenTextures(1, texs, index)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[index])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[index])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texs[index], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    fun beginFrame() {
        makeCurrent()
        accumIndex = 0
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, accumFbo[0])
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0.03f, 0.03f, 0.04f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    /**
     * Draw a live hardware-decoded video frame from a Media3 ExoPlayer SurfaceTexture (OES).
     * Zero CPU copies — runs straight through all GLSL color/FX/chroma/blend/transition shaders!
     */
    fun drawOesClip(
        oesTexId: Int,
        oesMatrix: FloatArray,
        videoW: Int,
        videoH: Int,
        clip: TimelineClip,
        timelineOffsetUs: Long
    ) {
        val tex2d = renderOesToScratch(oesTexId, oesMatrix)
        compositeLayer(
            texA = tex2d,
            texB = tex2d,
            layerW = videoW.coerceAtLeast(1),
            layerH = videoH.coerceAtLeast(1),
            clip = clip,
            timelineOffsetUs = timelineOffsetUs,
            blendAlpha = 0f,
            interpMode = TimeInterpolationMode.FRAME_SAMPLING,
            texMatrix = identityMatrix
        )
    }

    /**
     * Draw a procedural demo pattern layer (Sunset / Cyber Grid / Green-Screen Chroma Subject).
     */
    fun drawDemoClip(
        variant: Int,
        clip: TimelineClip,
        timelineOffsetUs: Long,
        sourceTimeUs: Long
    ) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, scratchFbo[0])
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(demoProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(demoProgram, "uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(demoProgram, "uTexMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(demoProgram, "uVariant"), variant)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(demoProgram, "uTimeSec"), sourceTimeUs / 1_000_000f)
        bindQuad(demoProgram)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        compositeLayer(
            texA = scratchTex[0],
            texB = scratchTex[0],
            layerW = width,
            layerH = height,
            clip = clip,
            timelineOffsetUs = timelineOffsetUs,
            blendAlpha = 0f,
            interpMode = TimeInterpolationMode.FRAME_SAMPLING
        )
    }

    /**
     * Draw a decoded Bitmap pair (supports Frame Blending & Optical Flow slow-motion!).
     */
    fun drawBitmapClip(
        bitmapA: Bitmap,
        bitmapB: Bitmap?,
        clip: TimelineClip,
        timelineOffsetUs: Long,
        blendAlpha: Float,
        interpMode: TimeInterpolationMode,
        flipY: Boolean = true
    ) {
        if (bitmapA.isRecycled) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, reusableTexA[0])
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmapA, 0)

        val useB = bitmapB != null && !bitmapB.isRecycled &&
            blendAlpha > 0.002f && interpMode != TimeInterpolationMode.FRAME_SAMPLING
        val texB = if (useB) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, reusableTexB[0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmapB!!, 0)
            reusableTexB[0]
        } else reusableTexA[0]

        compositeLayer(
            texA = reusableTexA[0],
            texB = texB,
            layerW = bitmapA.width,
            layerH = bitmapA.height,
            clip = clip,
            timelineOffsetUs = timelineOffsetUs,
            blendAlpha = if (useB) blendAlpha else 0f,
            interpMode = interpMode,
            texMatrix = if (flipY) flipYMatrix else identityMatrix
        )
    }

    /**
     * Copy an external OES SurfaceTexture into a standard 2D RGBA texture inside scratchFbo.
     */
    fun renderOesToScratch(oesTexId: Int, oesMatrix: FloatArray): Int {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, scratchFbo[0])
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(oesProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(oesProgram, "uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(oesProgram, "uTexMatrix"), 1, false, oesMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(oesProgram, "uExternalTex"), 0)
        bindQuad(oesProgram)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        return scratchTex[0]
    }

    fun drawTextClip(clip: TimelineClip, timelineOffsetUs: Long) {
        val textSettings = clip.textOverlay ?: return
        val dur = clip.timelineDurationUs.coerceAtLeast(1L)
        val animDur = textSettings.animationDurationUs.coerceAtLeast(1L)
        val inFrac = (timelineOffsetUs.toFloat() / animDur.toFloat()).coerceIn(0f, 1f)
        val outFrac = ((dur - timelineOffsetUs).toFloat() / animDur.toFloat()).coerceIn(0f, 1f)
        val animP = min(inFrac, outFrac)

        val visibleText = if (textSettings.animation == TextAnimationType.TYPEWRITER) {
            val count = (textSettings.text.length * inFrac).toInt().coerceIn(0, textSettings.text.length)
            textSettings.text.take(count)
        } else textSettings.text

        val key = "${width}x${height}:${visibleText}:${textSettings.fontFamily}:${textSettings.fontSizeSp}:" +
            "${textSettings.colorHex}:${textSettings.bold}:${textSettings.italic}:" +
            "${textSettings.strokeEnabled}:${textSettings.strokeColorHex}:${textSettings.strokeWidth}:" +
            "${textSettings.shadowEnabled}:${textSettings.backgroundEnabled}:${textSettings.backgroundColorHex}:${textSettings.alignment}"

        val bmp = if (cachedTextKey == key && cachedTextBitmap?.isRecycled == false) {
            cachedTextBitmap!!
        } else {
            cachedTextBitmap?.recycle()
            renderTextToBitmap(textSettings.copy(text = visibleText), width, height).also {
                cachedTextKey = key
                cachedTextBitmap = it
            }
        }

        val animatedClip = when (textSettings.animation) {
            TextAnimationType.FADE -> clip.copy(transform = clip.transform.copy(opacity = clip.transform.opacity * animP))
            TextAnimationType.SLIDE_UP -> clip.copy(
                transform = clip.transform.copy(
                    positionY = clip.transform.positionY + (1f - KeyframeEvaluator.applyEasing(animP, com.apexcut.editor.model.KeyframeInterpolation.EASE_OUT)) * 0.14f,
                    opacity = clip.transform.opacity * animP
                )
            )
            TextAnimationType.POP_SCALE -> {
                val s = 0.65f + 0.35f * KeyframeEvaluator.applyEasing(animP, com.apexcut.editor.model.KeyframeInterpolation.BEZIER)
                clip.copy(
                    transform = clip.transform.copy(
                        scaleX = clip.transform.scaleX * s,
                        scaleY = clip.transform.scaleY * s,
                        opacity = clip.transform.opacity * (animP * 1.4f).coerceAtMost(1f)
                    )
                )
            }
            else -> clip
        }
        drawBitmapClip(bmp, null, animatedClip, timelineOffsetUs, 0f, TimeInterpolationMode.FRAME_SAMPLING, flipY = true)
    }

    private fun compositeLayer(
        texA: Int,
        texB: Int,
        layerW: Int,
        layerH: Int,
        clip: TimelineClip,
        timelineOffsetUs: Long,
        blendAlpha: Float,
        interpMode: TimeInterpolationMode,
        texMatrix: FloatArray = identityMatrix
    ) {
        val srcAccumIdx = accumIndex
        val dstAccumIdx = 1 - accumIndex
        val dur = clip.timelineDurationUs.coerceAtLeast(1L)
        val frac = (timelineOffsetUs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)

        val posX = KeyframeEvaluator.evaluate(clip.transform.posXKeyframes, frac, clip.transform.positionX)
        val posY = KeyframeEvaluator.evaluate(clip.transform.posYKeyframes, frac, clip.transform.positionY)
        val scaleUniform = KeyframeEvaluator.evaluate(clip.transform.scaleKeyframes, frac, clip.transform.scaleX)
        val sx = (if (clip.transform.uniformScale) scaleUniform else clip.transform.scaleX) * (if (clip.transform.flipH) -1f else 1f)
        val sy = (if (clip.transform.uniformScale) scaleUniform else clip.transform.scaleY) * (if (clip.transform.flipV) -1f else 1f)
        val rotDeg = KeyframeEvaluator.evaluate(clip.transform.rotationKeyframes, frac, clip.transform.rotationDeg)
        val opacity = KeyframeEvaluator.evaluate(clip.transform.opacityKeyframes, frac, clip.transform.opacity)

        // Aspect fit scaling so portrait/4:3 clips don't stretch
        val frameAspect = width.toFloat() / height.coerceAtLeast(1)
        val layerAspect = layerW.toFloat() / layerH.coerceAtLeast(1)
        val fitX = if (layerAspect < frameAspect) layerAspect / frameAspect else 1f
        val fitY = if (layerAspect > frameAspect) frameAspect / layerAspect else 1f

        Matrix.setIdentityM(mvpMatrix, 0)
        Matrix.translateM(mvpMatrix, 0, posX * 2f, -posY * 2f, 0f)
        Matrix.rotateM(mvpMatrix, 0, -rotDeg, 0f, 0f, 1f)
        Matrix.scaleM(mvpMatrix, 0, sx * fitX, sy * fitY, 1f)

        var transType = TransitionType.NONE
        var transProgress = 1f
        if (clip.transition.inType != TransitionType.NONE && timelineOffsetUs < clip.transition.inDurationUs) {
            transType = clip.transition.inType
            transProgress = (timelineOffsetUs.toFloat() / clip.transition.inDurationUs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        } else {
            val rem = dur - timelineOffsetUs
            if (clip.transition.outType != TransitionType.NONE && rem < clip.transition.outDurationUs) {
                transType = clip.transition.outType
                transProgress = (rem.toFloat() / clip.transition.outDurationUs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }
        }

        val cg: ColorGradeSettings = clip.colorGrade
        val fx = clip.effects
        val cKey = fx.chromaKeyColorHex
        val ckR = Color.red(cKey.toInt()) / 255f
        val ckG = Color.green(cKey.toInt()) / 255f
        val ckB = Color.blue(cKey.toInt()) / 255f

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, accumFbo[dstAccumIdx])
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(compositeProgram)

        GLES20.glUniformMatrix4fv(uCompMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uCompTexMatrix, 1, false, texMatrix, 0)
        GLES20.glUniform2f(uCompTexelSize, 1f / layerW.coerceAtLeast(1), 1f / layerH.coerceAtLeast(1))

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, accumTex[srcAccumIdx])
        GLES20.glUniform1i(uCompBaseTex, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA)
        GLES20.glUniform1i(uCompLayerA, 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texB)
        GLES20.glUniform1i(uCompLayerB, 2)

        val interpInt = when (interpMode) {
            TimeInterpolationMode.FRAME_SAMPLING -> 0
            TimeInterpolationMode.FRAME_BLENDING -> 1
            TimeInterpolationMode.OPTICAL_FLOW -> 2
        }
        GLES20.glUniform1i(uCompInterpMode, interpInt)
        GLES20.glUniform1f(uCompBlendAlpha, blendAlpha)
        GLES20.glUniform1f(uCompOpacity, opacity)
        GLES20.glUniform1i(uCompBlendMode, fx.blendMode.shaderIndex)
        GLES20.glUniform1i(uCompTransType, transType.shaderIndex)
        GLES20.glUniform1f(uCompTransProg, transProgress)
        GLES20.glUniform1f(uCompTimeSec, (clip.timelineStartUs + timelineOffsetUs) / 1_000_000f)

        GLES20.glUniform1i(uCompColorEnabled, if (cg.enabled) 1 else 0)
        GLES20.glUniform1f(uCompExposure, cg.exposure)
        GLES20.glUniform1f(uCompContrast, cg.contrast)
        GLES20.glUniform1f(uCompHighlights, cg.highlights)
        GLES20.glUniform1f(uCompShadows, cg.shadows)
        GLES20.glUniform1f(uCompWhites, cg.whites)
        GLES20.glUniform1f(uCompBlacks, cg.blacks)
        GLES20.glUniform1f(uCompSaturation, cg.saturation)
        GLES20.glUniform1f(uCompVibrance, cg.vibrance)
        GLES20.glUniform1f(uCompTemperature, cg.temperature)
        GLES20.glUniform1f(uCompTint, cg.tint)
        GLES20.glUniform1f(uCompVignette, cg.vignette)

        GLES20.glUniform1f(uCompBlur, fx.blurAmount)
        GLES20.glUniform1f(uCompSharpen, maxOf(fx.sharpenAmount, cg.sharpen))
        GLES20.glUniform1f(uCompGlitch, fx.glitchAmount)
        GLES20.glUniform1f(uCompGrain, fx.filmGrain)

        GLES20.glUniform1i(uCompChromaEnabled, if (fx.chromaKeyEnabled) 1 else 0)
        GLES20.glUniform3f(uCompChromaColor, ckR, ckG, ckB)
        GLES20.glUniform1f(uCompChromaSim, fx.chromaSimilarity)
        GLES20.glUniform1f(uCompChromaSmooth, fx.chromaSmoothness)
        GLES20.glUniform1f(uCompChromaSpill, fx.chromaSpill)

        bindQuad(compositeProgram)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        accumIndex = dstAccumIdx
    }

    /**
     * Blits the accumulated multi-track framebuffer to the output Surface and swaps buffers.
     */
    fun endFrame(presentationTimeNs: Long? = null) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(passthroughProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(passthroughProgram, "uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(passthroughProgram, "uTexMatrix"), 1, false, identityMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, accumTex[accumIndex])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(passthroughProgram, "uTexture"), 0)
        bindQuad(passthroughProgram)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        if (presentationTimeNs != null) {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeNs)
        }
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun bindQuad(program: Int) {
        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        quadVertices.position(0)
        quadTexCoords.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, quadVertices)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords)
    }

    private fun renderTextToBitmap(settings: TextOverlaySettings, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val style = when {
            settings.bold && settings.italic -> Typeface.BOLD_ITALIC
            settings.bold -> Typeface.BOLD
            settings.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val tf = Typeface.create(settings.fontFamily, style)
        val scale = h / 1080f
        val textSizePx = (settings.fontSizeSp * 1.45f * scale).coerceAtLeast(18f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = textSizePx
            letterSpacing = settings.letterSpacing
            textAlign = when (settings.alignment) {
                0 -> Paint.Align.LEFT
                2 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
        }
        val lines = settings.text.split('\n')
        val lineHeight = textSizePx * 1.24f
        val totalHeight = lines.size * lineHeight
        val centerX = when (settings.alignment) {
            0 -> w * 0.12f
            2 -> w * 0.88f
            else -> w * 0.5f
        }
        var y = (h - totalHeight) * 0.5f + textSizePx * 0.9f

        if (settings.backgroundEnabled && settings.text.isNotBlank()) {
            val maxLineW = lines.maxOfOrNull { paint.measureText(it) } ?: 0f
            val padX = 28f * scale
            val padY = 18f * scale
            val rect = when (settings.alignment) {
                0 -> RectF(centerX - padX, y - textSizePx - padY, centerX + maxLineW + padX, y + (lines.size - 1) * lineHeight + padY * 1.4f)
                2 -> RectF(centerX - maxLineW - padX, y - textSizePx - padY, centerX + padX, y + (lines.size - 1) * lineHeight + padY * 1.4f)
                else -> RectF(centerX - maxLineW * 0.5f - padX, y - textSizePx - padY, centerX + maxLineW * 0.5f + padX, y + (lines.size - 1) * lineHeight + padY * 1.4f)
            }
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = settings.backgroundColorHex.toInt() }
            canvas.drawRoundRect(rect, 14f * scale, 14f * scale, bgPaint)
        }

        for (line in lines) {
            if (settings.shadowEnabled) {
                paint.setShadowLayer(12f * scale, 0f, 5f * scale, Color.argb(200, 0, 0, 0))
            } else {
                paint.clearShadowLayer()
            }
            if (settings.strokeEnabled && settings.strokeWidth > 0f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = settings.strokeWidth * 2f * scale
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = settings.strokeColorHex.toInt()
                canvas.drawText(line, centerX, y, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = settings.colorHex.toInt()
            canvas.drawText(line, centerX, y, paint)
            y += lineHeight
        }
        return bmp
    }

    fun release() {
        if (!initialized) return
        initialized = false
        cachedTextBitmap?.recycle()
        cachedTextBitmap = null
        runCatching {
            makeCurrent()
            GLES20.glDeleteFramebuffers(2, accumFbo, 0)
            GLES20.glDeleteTextures(2, accumTex, 0)
            GLES20.glDeleteFramebuffers(1, scratchFbo, 0)
            GLES20.glDeleteTextures(1, scratchTex, 0)
            GLES20.glDeleteTextures(1, reusableTexA, 0)
            GLES20.glDeleteTextures(1, reusableTexB, 0)
            if (compositeProgram != 0) GLES20.glDeleteProgram(compositeProgram)
            if (passthroughProgram != 0) GLES20.glDeleteProgram(passthroughProgram)
            if (demoProgram != 0) GLES20.glDeleteProgram(demoProgram)
            if (oesProgram != 0) GLES20.glDeleteProgram(oesProgram)
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
    }
}
