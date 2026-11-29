package com.mblivestudio

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

internal enum class CameraCropPurpose { SOURCE, OUTPUT }

/**
 * Temporary on-preview selector. It is a UI-only view and is never added to the
 * stream overlay container, so web graphics/lower thirds/text remain independent.
 * Selection values returned to the GL filter are normalized bottom-left coordinates.
 */
internal class CameraCropSelectionView(
    context: android.content.Context,
    private val previewBounds: RectF,
    private val purpose: CameraCropPurpose,
    private val fixedSizePercent: Pair<Float, Float>?,
    initialBottomLeftRect: FloatArray?,
    private val onApply: (FloatArray) -> Unit,
    private val onCancel: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(158, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 153, 180) }
    private val cancelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(65, 73, 82) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
    }

    private val selection = RectF()
    private val confirmBounds = RectF()
    private val cancelBounds = RectF()
    private var gesture = Gesture.NONE
    private var downX = 0f
    private var downY = 0f
    private var startRect = RectF()
    private val minEdge = 0.045f

    private enum class Gesture { NONE, DRAW, MOVE, RESIZE }

    init {
        isClickable = true
        val initial = initialBottomLeftRect
        if (initial != null && initial.size >= 4) {
            selection.set(initial[0], 1f - initial[3], initial[2], 1f - initial[1])
        } else if (fixedSizePercent != null) {
            val w = (fixedSizePercent.first / 100f).coerceIn(minEdge, 1f)
            val h = (fixedSizePercent.second / 100f).coerceIn(minEdge, 1f)
            selection.set((1f - w) / 2f, (1f - h) / 2f, (1f + w) / 2f, (1f + h) / 2f)
        } else {
            selection.set(0.2f, 0.2f, 0.8f, 0.8f)
        }
        clampSelection()
    }

    private fun clampSelection() {
        val w = selection.width().coerceIn(minEdge, 1f)
        val h = selection.height().coerceIn(minEdge, 1f)
        val left = selection.left.coerceIn(0f, 1f - w)
        val top = selection.top.coerceIn(0f, 1f - h)
        selection.set(left, top, left + w, top + h)
    }

    private fun updateButtonBounds() {
        val h = 48f * density
        val gap = 12f * density
        val w = 112f * density
        val y = height - 20f * density - h
        val left = (width - (2f * w + gap)) / 2f
        confirmBounds.set(left, y, left + w, y + h)
        cancelBounds.set(left + w + gap, y, left + 2f * w + gap, y + h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (previewBounds.width() <= 0f || previewBounds.height() <= 0f) return

        val box = RectF(
            previewBounds.left + selection.left * previewBounds.width(),
            previewBounds.top + selection.top * previewBounds.height(),
            previewBounds.left + selection.right * previewBounds.width(),
            previewBounds.top + selection.bottom * previewBounds.height()
        )
        canvas.drawRect(previewBounds.left, previewBounds.top, previewBounds.right, box.top, shadePaint)
        canvas.drawRect(previewBounds.left, box.bottom, previewBounds.right, previewBounds.bottom, shadePaint)
        canvas.drawRect(previewBounds.left, box.top, box.left, box.bottom, shadePaint)
        canvas.drawRect(box.right, box.top, previewBounds.right, box.bottom, shadePaint)
        canvas.drawRoundRect(box, 5f * density, 5f * density, borderPaint)

        val handle = 7f * density
        canvas.drawCircle(box.left, box.top, handle, handlePaint)
        canvas.drawCircle(box.right, box.top, handle, handlePaint)
        canvas.drawCircle(box.left, box.bottom, handle, handlePaint)
        canvas.drawCircle(box.right, box.bottom, handle, handlePaint)

        val title = if (purpose == CameraCropPurpose.SOURCE) "Select camera source area" else "Set output position and size"
        canvas.drawText(title, previewBounds.left + 14f * density, previewBounds.top + 28f * density, hintPaint)
        val instruction = if (fixedSizePercent != null) {
            "Fixed size • drag the box to position it"
        } else {
            "Draw outside the box • drag inside to move • bottom-right to resize"
        }
        canvas.drawText(instruction, previewBounds.left + 14f * density, previewBounds.top + 49f * density, hintPaint)

        updateButtonBounds()
        canvas.drawRoundRect(confirmBounds, 10f * density, 10f * density, buttonPaint)
        canvas.drawRoundRect(cancelBounds, 10f * density, 10f * density, cancelPaint)
        val baseline = confirmBounds.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText("APPLY", confirmBounds.centerX(), baseline, textPaint)
        canvas.drawText("CANCEL", cancelBounds.centerX(), baseline, textPaint)
    }

    private fun normalizedX(x: Float) = ((x - previewBounds.left) / previewBounds.width()).coerceIn(0f, 1f)
    private fun normalizedY(y: Float) = ((y - previewBounds.top) / previewBounds.height()).coerceIn(0f, 1f)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        updateButtonBounds()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (confirmBounds.contains(event.x, event.y)) {
                    val result = floatArrayOf(selection.left, 1f - selection.bottom, selection.right, 1f - selection.top)
                    onApply(result)
                    return true
                }
                if (cancelBounds.contains(event.x, event.y)) {
                    onCancel()
                    return true
                }
                if (!previewBounds.contains(event.x, event.y)) return false

                downX = normalizedX(event.x)
                downY = normalizedY(event.y)
                startRect = RectF(selection)
                val handleX = abs(downX - selection.right)
                val handleY = abs(downY - selection.bottom)
                gesture = when {
                    fixedSizePercent != null -> Gesture.MOVE
                    selection.contains(downX, downY) && handleX < 0.075f && handleY < 0.075f -> Gesture.RESIZE
                    selection.contains(downX, downY) -> Gesture.MOVE
                    else -> Gesture.DRAW
                }
                if (gesture == Gesture.DRAW) selection.set(downX, downY, downX, downY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesture == Gesture.NONE) return false
                val x = normalizedX(event.x)
                val y = normalizedY(event.y)
                when (gesture) {
                    Gesture.DRAW -> selection.set(minOf(downX, x), minOf(downY, y), maxOf(downX, x), maxOf(downY, y))
                    Gesture.MOVE -> {
                        val w = startRect.width()
                        val h = startRect.height()
                        val left = (startRect.left + x - downX).coerceIn(0f, 1f - w)
                        val top = (startRect.top + y - downY).coerceIn(0f, 1f - h)
                        selection.set(left, top, left + w, top + h)
                    }
                    Gesture.RESIZE -> selection.set(startRect.left, startRect.top,
                        x.coerceIn(startRect.left + minEdge, 1f),
                        y.coerceIn(startRect.top + minEdge, 1f))
                    Gesture.NONE -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gesture != Gesture.NONE) {
                    if (selection.width() < minEdge || selection.height() < minEdge) {
                        selection.set(startRect)
                    }
                    clampSelection()
                    gesture = Gesture.NONE
                    invalidate()
                    return true
                }
            }
        }
        return gesture != Gesture.NONE
    }
}

internal fun MainActivity.showCameraCropModeDialog() {
    if (!rtmpCamera.isOnPreview) {
        Toast.makeText(this, "Start camera preview before selecting a crop.", Toast.LENGTH_SHORT).show()
        return
    }
    AlertDialog.Builder(this)
        .setTitle("Camera source crop")
        .setItems(arrayOf("Free Size", "Fixed Size")) { _, which ->
            if (which == 0) {
                showCameraCropSelection(null)
            } else {
                showFixedCameraCropSizeDialog()
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

private fun MainActivity.showFixedCameraCropSizeDialog() {
    val density = resources.displayMetrics.density
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
    }
    val widthInput = EditText(this).apply {
        hint = "Width (%)"
        inputType = InputType.TYPE_CLASS_NUMBER
        setText("60")
        setSingleLine(true)
    }
    val heightInput = EditText(this).apply {
        hint = "Height (%)"
        inputType = InputType.TYPE_CLASS_NUMBER
        setText("60")
        setSingleLine(true)
    }
    content.addView(TextView(this).apply { text = "Enter crop width and height as a percentage of the camera frame." })
    content.addView(widthInput)
    content.addView(heightInput)

    val dialog = AlertDialog.Builder(this)
        .setTitle("Fixed crop size")
        .setView(content)
        .setPositiveButton("Continue", null)
        .setNegativeButton("Cancel", null)
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val w = widthInput.text.toString().toFloatOrNull()
            val h = heightInput.text.toString().toFloatOrNull()
            if (w == null || h == null || w !in 1f..100f || h !in 1f..100f) {
                Toast.makeText(this, "Enter width and height between 1% and 100%.", Toast.LENGTH_SHORT).show()
            } else {
                dialog.dismiss()
                showCameraCropSelection(Pair(w, h))
            }
        }
    }
    dialog.show()
}

internal fun MainActivity.showCameraCropSelection(fixedSize: Pair<Float, Float>?) {
    if (!rtmpCamera.isOnPreview) {
        Toast.makeText(this, "Start camera preview before selecting a crop.", Toast.LENGTH_SHORT).show()
        return
    }
    attachCameraCropSelector(CameraCropPurpose.SOURCE, fixedSize, null)
}

internal fun MainActivity.showCameraOutputPlacement() {
    if (!rtmpCamera.isOnPreview) {
        Toast.makeText(this, "Start camera preview before positioning the crop.", Toast.LENGTH_SHORT).show()
        return
    }
    attachCameraCropSelector(CameraCropPurpose.OUTPUT, null, cameraLayoutFilter.getRect())
}

private fun MainActivity.attachCameraCropSelector(
    purpose: CameraCropPurpose,
    fixedSize: Pair<Float, Float>?,
    initialRect: FloatArray?
) {
    val root = findViewById<RelativeLayout>(R.id.rootLayout)
    val previewRect = RectF(openGlView.x, openGlView.y, openGlView.x + openGlView.width, openGlView.y + openGlView.height)
    if (previewRect.width() <= 0f || previewRect.height() <= 0f) {
        Toast.makeText(this, "Camera preview is not ready yet.", Toast.LENGTH_SHORT).show()
        return
    }

    lateinit var selector: CameraCropSelectionView
    selector = CameraCropSelectionView(
        this, previewRect, purpose, fixedSize, initialRect,
        onApply = { rect ->
            if (purpose == CameraCropPurpose.SOURCE) {
                cameraLayoutFilter.setSourceCrop(rect[0], rect[1], rect[2], rect[3])
                cameraLayoutFilter.resetOutputRect()
                Toast.makeText(this, "Camera source crop applied.", Toast.LENGTH_SHORT).show()
            } else {
                cameraLayoutFilter.setOutputRect(rect[0], rect[1], rect[2], rect[3])
                Toast.makeText(this, "Camera output position applied.", Toast.LENGTH_SHORT).show()
            }
            root.removeView(selector)
            updateSnapshot()
        },
        onCancel = { root.removeView(selector) }
    )
    root.addView(selector, RelativeLayout.LayoutParams(
        RelativeLayout.LayoutParams.MATCH_PARENT,
        RelativeLayout.LayoutParams.MATCH_PARENT
    ))
    selector.bringToFront()
}

internal fun MainActivity.resetCameraCrop() {
    cameraLayoutFilter.resetSourceCrop()
    cameraLayoutFilter.resetOutputRect()
}
