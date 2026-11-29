package com.mblivestudio.filters

import android.content.Context
import android.opengl.GLES20
import android.opengl.Matrix
import com.pedro.encoder.input.gl.render.filters.BaseFilterRender
import com.pedro.encoder.utils.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Composites a selected camera-source rectangle into an independent output rectangle.
 * Both rectangles use normalized OpenGL coordinates (origin at bottom-left).
 * The source crop is sampled through SurfaceTexture's transform matrix, so camera
 * rotation and front-camera transforms remain handled by the camera pipeline.
 */
class CameraLayoutFilterRender : BaseFilterRender() {

    private val squareVertexDataFilter = floatArrayOf(
        -1f, -1f, 0f, 0f, 0f,
         1f, -1f, 0f, 1f, 0f,
        -1f,  1f, 0f, 0f, 1f,
         1f,  1f, 0f, 1f, 1f
    )

    private var program = -1
    private var aPositionHandle = -1
    private var aTextureHandle = -1
    private var uMVPMatrixHandle = -1
    private var uSTMatrixHandle = -1
    private var uSamplerHandle = -1
    private var uOutputRectHandle = -1
    private var uSourceCropHandle = -1
    private var uBgColorHandle = -1

    @Volatile private var outputRect = FULL.copyOf()
    @Volatile private var sourceCrop = FULL.copyOf()
    @Volatile private var bgColor = floatArrayOf(0f, 0f, 0f, 1f)

    init {
        squareVertex = ByteBuffer.allocateDirect(squareVertexDataFilter.size * FLOAT_SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        squareVertex.put(squareVertexDataFilter).position(0)
        Matrix.setIdentityM(MVPMatrix, 0)
        Matrix.setIdentityM(STMatrix, 0)
    }

    /** Sets where the sampled camera region is placed on the output canvas. */
    fun setRect(x0: Float, y0: Float, x1: Float, y1: Float) {
        outputRect = normalizedRect(x0, y0, x1, y1)
    }

    fun setOutputRect(x0: Float, y0: Float, x1: Float, y1: Float) = setRect(x0, y0, x1, y1)

    /** Sets which part of the transformed camera frame is sampled. */
    fun setSourceCrop(x0: Float, y0: Float, x1: Float, y1: Float) {
        sourceCrop = normalizedRect(x0, y0, x1, y1)
    }

    fun resetSourceCrop() {
        sourceCrop = FULL.copyOf()
    }

    fun resetOutputRect() {
        outputRect = FULL.copyOf()
    }

    fun getRect(): FloatArray = outputRect.copyOf()
    fun getSourceCrop(): FloatArray = sourceCrop.copyOf()

    private fun normalizedRect(x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
        val left = minOf(x0, x1).coerceIn(0f, 1f)
        val bottom = minOf(y0, y1).coerceIn(0f, 1f)
        val right = maxOf(x0, x1).coerceIn(0f, 1f)
        val top = maxOf(y0, y1).coerceIn(0f, 1f)
        return floatArrayOf(left, bottom, maxOf(left + 0.001f, right), maxOf(bottom + 0.001f, top))
    }

    fun setBackgroundColor(r: Float, g: Float, b: Float) {
        bgColor = floatArrayOf(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
    }

    override fun initGlFilter(context: Context) {
        val vertexShader = """
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            uniform mat4 uMVPMatrix;
            varying vec2 vOutputCoord;
            void main() {
                gl_Position = uMVPMatrix * aPosition;
                vOutputCoord = aTextureCoord;
            }
        """.trimIndent()

        val fragmentShader = """
            precision mediump float;
            varying vec2 vOutputCoord;
            uniform sampler2D uSampler;
            uniform mat4 uSTMatrix;
            uniform vec4 uOutputRect;
            uniform vec4 uSourceCrop;
            uniform vec4 uBgColor;
            void main() {
                if (vOutputCoord.x >= uOutputRect.x && vOutputCoord.x <= uOutputRect.z &&
                    vOutputCoord.y >= uOutputRect.y && vOutputCoord.y <= uOutputRect.w) {
                    vec2 outputSize = max(uOutputRect.zw - uOutputRect.xy, vec2(0.001));
                    vec2 sourceSize = max(uSourceCrop.zw - uSourceCrop.xy, vec2(0.001));
                    vec2 localCoord = clamp((vOutputCoord - uOutputRect.xy) / outputSize, 0.0, 1.0);
                    vec2 sourceCoord = uSourceCrop.xy + localCoord * sourceSize;
                    vec2 sampleCoord = (uSTMatrix * vec4(sourceCoord, 0.0, 1.0)).xy;
                    gl_FragColor = texture2D(uSampler, sampleCoord);
                } else {
                    gl_FragColor = uBgColor;
                }
            }
        """.trimIndent()

        program = GlUtil.createProgram(vertexShader, fragmentShader)
        aPositionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        aTextureHandle = GLES20.glGetAttribLocation(program, "aTextureCoord")
        uMVPMatrixHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        uSTMatrixHandle = GLES20.glGetUniformLocation(program, "uSTMatrix")
        uSamplerHandle = GLES20.glGetUniformLocation(program, "uSampler")
        uOutputRectHandle = GLES20.glGetUniformLocation(program, "uOutputRect")
        uSourceCropHandle = GLES20.glGetUniformLocation(program, "uSourceCrop")
        uBgColorHandle = GLES20.glGetUniformLocation(program, "uBgColor")
    }

    override fun drawFilter() {
        GLES20.glUseProgram(program)

        squareVertex.position(SQUARE_VERTEX_DATA_POS_OFFSET)
        GLES20.glVertexAttribPointer(aPositionHandle, 3, GLES20.GL_FLOAT, false,
            SQUARE_VERTEX_DATA_STRIDE_BYTES, squareVertex)
        GLES20.glEnableVertexAttribArray(aPositionHandle)

        squareVertex.position(SQUARE_VERTEX_DATA_UV_OFFSET)
        GLES20.glVertexAttribPointer(aTextureHandle, 2, GLES20.GL_FLOAT, false,
            SQUARE_VERTEX_DATA_STRIDE_BYTES, squareVertex)
        GLES20.glEnableVertexAttribArray(aTextureHandle)

        GLES20.glUniformMatrix4fv(uMVPMatrixHandle, 1, false, MVPMatrix, 0)
        GLES20.glUniformMatrix4fv(uSTMatrixHandle, 1, false, STMatrix, 0)
        GLES20.glUniform1i(uSamplerHandle, 0)
        GLES20.glUniform4fv(uOutputRectHandle, 1, outputRect, 0)
        GLES20.glUniform4fv(uSourceCropHandle, 1, sourceCrop, 0)
        GLES20.glUniform4fv(uBgColorHandle, 1, bgColor, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, previousTexId)
    }

    override fun release() {
        if (program >= 0) {
            GLES20.glDeleteProgram(program)
            program = -1
        }
    }

    companion object {
        val FULL = floatArrayOf(0f, 0f, 1f, 1f)
        val SPLIT_LEFT = floatArrayOf(0f, 0f, 0.5f, 1f)
        val SPLIT_RIGHT = floatArrayOf(0.5f, 0f, 1f, 1f)
        val SPLIT_TOP = floatArrayOf(0f, 0.5f, 1f, 1f)
        val SPLIT_BOTTOM = floatArrayOf(0f, 0f, 1f, 0.5f)
        val CORNER_TOP_LEFT = floatArrayOf(0f, 0.65f, 0.35f, 1f)
        val CORNER_TOP_RIGHT = floatArrayOf(0.65f, 0.65f, 1f, 1f)
        val CORNER_BOTTOM_LEFT = floatArrayOf(0f, 0f, 0.35f, 0.35f)
        val CORNER_BOTTOM_RIGHT = floatArrayOf(0.65f, 0f, 1f, 0.35f)
    }
}
