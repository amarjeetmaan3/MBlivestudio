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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * On-preview box editor (UI only, never part of the stream overlay).
 * - The box always exists; touching outside it never creates a new box.
 * - Drag inside = move, any corner = resize, edges = resize (free mode), two fingers = pinch resize.
 * - lockedAspect (normalized width / height) keeps the shape so the camera image is never stretched.
 * - Buttons sit in a top bar so they never cover the box corners.
 * Values given to callbacks are normalized bottom-left rects: [x0, y0, x1, y1].
 */
internal class CameraCropSelectionView(
    context: android.content.Context,
    private val previewBounds: RectF,
    private val title: String,
    private val hint: String,
    private val confirmLabel: String,
    initialBottomLeftRect: FloatArray,
    private val lockedAspect: Float?,
    private val fixedSize: Boolean,
    private val showShade: Boolean,
    private val onChange: ((FloatArray) -> Unit)?,
    private val onApply: (FloatArray) -> Unit,
    private val onCancel: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 229, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 229, 255); style = Paint.Style.STROKE; strokeWidth = 2f * density
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 8, 12, 18) }
    private val confirmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 153, 180) }
    private val cancelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(65, 73, 82) }
    private val buttonTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 13f * density; textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 14f * density
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 190, 200); textSize = 11.5f * density }

    /** Top-left normalized rect (y grows downward). */
    private val sel = RectF()
    private val startRect = RectF()
    private val barRect = RectF()
    private val confirmBounds = RectF()
    private val cancelBounds = RectF()

    private enum class Gesture { NONE, MOVE, CORNER, EDGE, PINCH }
    private var gesture = Gesture.NONE
    private var corner = 0           // 0 TL, 1 TR, 2 BL, 3 BR
    private var edge = 0             // 0 left, 1 top, 2 right, 3 bottom
    private var downX = 0f
    private var downY = 0f
    private var pinchStartDist = 1f
    private val minEdge = 0.06f

    init {
        isClickable = true
        sel.set(initialBottomLeftRect[0], 1f - initialBottomLeftRect[3], initialBottomLeftRect[2], 1f - initialBottomLeftRect[1])
        clampInside()
    }

    private fun result() = floatArrayOf(sel.left, 1f - sel.bottom, sel.right, 1f - sel.top)

    private fun clampInside() {
        val w = sel.width().coerceIn(minEdge, 1f)
        val h = sel.height().coerceIn(minEdge, 1f)
        val l = sel.left.coerceIn(0f, 1f - w)
        val t = sel.top.coerceIn(0f, 1f - h)
        sel.set(l, t, l + w, t + h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Screen rotated while editing: the preview moved, so close safely (restores previous values).
        if (oldw > 0 && oldh > 0 && (w != oldw || h != oldh)) post { onCancel() }
    }

    private fun layoutBar() {
        val barH = 60f * density
        barRect.set(0f, 0f, width.toFloat(), barH)
        val bw = 92f * density
        val bh = 40f * density
        val gap = 8f * density
        val right = width - 12f * density
        val top = (barH - bh) / 2f
        confirmBounds.set(right - bw, top, right, top + bh)
        cancelBounds.set(right - 2 * bw - gap, top, right - bw - gap, top + bh)
    }

    private fun boxPx() = RectF(
        previewBounds.left + sel.left * previewBounds.width(),
        previewBounds.top + sel.top * previewBounds.height(),
        previewBounds.left + sel.right * previewBounds.width(),
        previewBounds.top + sel.bottom * previewBounds.height()
    )

    private fun fitText(text: String, paint: Paint, maxW: Float): String {
        if (paint.measureText(text) <= maxW) return text
        val n = paint.breakText(text, true, maxW - paint.measureText("…"), null)
        return text.take(max(0, n)) + "…"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (previewBounds.width() <= 0f || previewBounds.height() <= 0f) return
        layoutBar()
        val box = boxPx()

        if (showShade) {
            canvas.drawRect(previewBounds.left, previewBounds.top, previewBounds.right, box.top, shadePaint)
            canvas.drawRect(previewBounds.left, box.bottom, previewBounds.right, previewBounds.bottom, shadePaint)
            canvas.drawRect(previewBounds.left, box.top, box.left, box.bottom, shadePaint)
            canvas.drawRect(box.right, box.top, previewBounds.right, box.bottom, shadePaint)
        }
        canvas.drawRect(box, borderPaint)

        val r = 9f * density
        val corners = listOf(box.left to box.top, box.right to box.top, box.left to box.bottom, box.right to box.bottom)
        if (!fixedSize) corners.forEach { (x, y) -> canvas.drawCircle(x, y, r, handlePaint); canvas.drawCircle(x, y, r, handleRingPaint) }
        if (!fixedSize && lockedAspect == null) {
            val e = 6f * density
            listOf(box.centerX() to box.top, box.centerX() to box.bottom, box.left to box.centerY(), box.right to box.centerY())
                .forEach { (x, y) -> canvas.drawCircle(x, y, e, handlePaint) }
        }

        // Top bar with title, hint and buttons (kept away from the box corners)
        canvas.drawRect(barRect, barPaint)
        val textMax = cancelBounds.left - 26f * density
        canvas.drawText(fitText(title, titlePaint, textMax), 14f * density, 26f * density, titlePaint)
        canvas.drawText(fitText(hint, hintPaint, textMax), 14f * density, 45f * density, hintPaint)
        canvas.drawRoundRect(confirmBounds, 10f * density, 10f * density, confirmPaint)
        canvas.drawRoundRect(cancelBounds, 10f * density, 10f * density, cancelPaint)
        val baseline = confirmBounds.centerY() - (buttonTextPaint.ascent() + buttonTextPaint.descent()) / 2f
        canvas.drawText(confirmLabel, confirmBounds.centerX(), baseline, buttonTextPaint)
        canvas.drawText("CANCEL", cancelBounds.centerX(), baseline, buttonTextPaint)
    }

    private fun nx(x: Float) = ((x - previewBounds.left) / previewBounds.width()).coerceIn(0f, 1f)
    private fun ny(y: Float) = ((y - previewBounds.top) / previewBounds.height()).coerceIn(0f, 1f)

    private fun hitTest(x: Float, y: Float): Gesture {
        val box = boxPx()
        val slop = 30f * density
        if (!fixedSize) {
            val pts = listOf(box.left to box.top, box.right to box.top, box.left to box.bottom, box.right to box.bottom)
            var best = -1; var bestD = Float.MAX_VALUE
            pts.forEachIndexed { i, (px, py) -> val d = hypot(x - px, y - py); if (d < slop && d < bestD) { best = i; bestD = d } }
            if (best >= 0) { corner = best; return Gesture.CORNER }
            if (lockedAspect == null) {
                val inY = y > box.top && y < box.bottom
                val inX = x > box.left && x < box.right
                when {
                    inY && abs(x - box.left) < slop * 0.7f -> { edge = 0; return Gesture.EDGE }
                    inY && abs(x - box.right) < slop * 0.7f -> { edge = 2; return Gesture.EDGE }
                    inX && abs(y - box.top) < slop * 0.7f -> { edge = 1; return Gesture.EDGE }
                    inX && abs(y - box.bottom) < slop * 0.7f -> { edge = 3; return Gesture.EDGE }
                }
            }
        }
        return if (box.contains(x, y)) Gesture.MOVE else Gesture.NONE
    }

    private fun changed() {
        invalidate()
        onChange?.invoke(result())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        layoutBar()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (confirmBounds.contains(event.x, event.y)) { onApply(result()); return true }
                if (cancelBounds.contains(event.x, event.y)) { onCancel(); return true }
                downX = nx(event.x); downY = ny(event.y)
                startRect.set(sel)
                gesture = hitTest(event.x, event.y)
                return true   // swallow every touch while editing; outside the box nothing happens
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!fixedSize && event.pointerCount == 2) {
                    pinchStartDist = max(1f, hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1)))
                    startRect.set(sel)
                    gesture = Gesture.PINCH
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                when (gesture) {
                    Gesture.MOVE -> moveBy(nx(event.x) - downX, ny(event.y) - downY)
                    Gesture.CORNER -> dragCorner(nx(event.x), ny(event.y))
                    Gesture.EDGE -> dragEdge(nx(event.x), ny(event.y))
                    Gesture.PINCH -> if (event.pointerCount >= 2) {
                        val d = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
                        pinch(d / pinchStartDist)
                    }
                    Gesture.NONE -> return true
                }
                changed()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // One finger lifted after a pinch: stop, a new touch starts a fresh move/resize.
                if (gesture == Gesture.PINCH) gesture = Gesture.NONE
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gesture = Gesture.NONE
                return true
            }
        }
        return true
    }

    private fun moveBy(dx: Float, dy: Float) {
        val w = startRect.width(); val h = startRect.height()
        val l = (startRect.left + dx).coerceIn(0f, 1f - w)
        val t = (startRect.top + dy).coerceIn(0f, 1f - h)
        sel.set(l, t, l + w, t + h)
    }

    private fun dragCorner(x: Float, y: Float) {
        // Opposite corner stays fixed
        val ax = if (corner == 0 || corner == 2) startRect.right else startRect.left
        val ay = if (corner == 0 || corner == 1) startRect.bottom else startRect.top
        val toRight = corner == 1 || corner == 3
        val toBottom = corner == 2 || corner == 3
        val maxW = if (toRight) 1f - ax else ax
        val maxH = if (toBottom) 1f - ay else ay
        var w: Float
        var h: Float
        val aspect = lockedAspect
        if (aspect != null) {
            w = max(if (toRight) x - ax else ax - x, (if (toBottom) y - ay else ay - y) * aspect)
            w = min(w, min(maxW, maxH * aspect))
            w = max(w, minEdge * max(1f, aspect))
            h = w / aspect
        } else {
            w = (if (toRight) x - ax else ax - x).coerceIn(minEdge, maxW)
            h = (if (toBottom) y - ay else ay - y).coerceIn(minEdge, maxH)
        }
        val l = if (toRight) ax else ax - w
        val t = if (toBottom) ay else ay - h
        sel.set(l, t, l + w, t + h)
        clampInside()
    }

    private fun dragEdge(x: Float, y: Float) {
        sel.set(startRect)
        when (edge) {
            0 -> sel.left = min(x, startRect.right - minEdge)
            2 -> sel.right = max(x, startRect.left + minEdge)
            1 -> sel.top = min(y, startRect.bottom - minEdge)
            3 -> sel.bottom = max(y, startRect.top + minEdge)
        }
        clampInside()
    }

    private fun pinch(scaleRaw: Float) {
        val sw = startRect.width(); val sh = startRect.height()
        val maxScale = min(1f / sw, 1f / sh)
        val minScale = max(minEdge / sw, minEdge / sh)
        val s = scaleRaw.coerceIn(minScale, maxScale)
        val w = sw * s; val h = sh * s
        val cx = startRect.centerX(); val cy = startRect.centerY()
        sel.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        clampInside()
    }
}

private fun isFull(r: FloatArray) = r[0] <= 0.001f && r[1] <= 0.001f && r[2] >= 0.999f && r[3] >= 0.999f
private fun centered(w: Float, h: Float) = floatArrayOf((1f - w) / 2f, (1f - h) / 2f, (1f + w) / 2f, (1f + h) / 2f)

internal fun MainActivity.showCameraCropModeDialog() {
    if (!rtmpCamera.isOnPreview) {
        Toast.makeText(this, "Start camera preview before selecting a crop.", Toast.LENGTH_SHORT).show()
        return
    }
    AlertDialog.Builder(this)
        .setTitle("Camera crop")
        .setItems(arrayOf("Free Size", "Fixed Size")) { _, which ->
            if (which == 0) startCameraCropStep1(null) else showFixedCameraCropSizeDialog()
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
    val widthInput = EditText(this).apply { hint = "Width (%)"; inputType = InputType.TYPE_CLASS_NUMBER; setText("60"); setSingleLine(true) }
    val heightInput = EditText(this).apply { hint = "Height (%)"; inputType = InputType.TYPE_CLASS_NUMBER; setText("60"); setSingleLine(true) }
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
            if (w == null || h == null || w !in 5f..100f || h !in 5f..100f) {
                Toast.makeText(this, "Enter width and height between 5% and 100%.", Toast.LENGTH_SHORT).show()
            } else {
                dialog.dismiss()
                startCameraCropStep1(Pair(w, h))
            }
        }
    }
    dialog.show()
}

/** Step 1: choose which part of the camera to use. The full camera is shown while choosing. */
private fun MainActivity.startCameraCropStep1(fixedSize: Pair<Float, Float>?) {
    val oldSource = cameraLayoutFilter.getSourceCrop()
    val oldOutput = cameraLayoutFilter.getRect()
    cameraLayoutFilter.resetSourceCrop()
    cameraLayoutFilter.resetOutputRect()

    val initial = when {
        fixedSize != null -> centered(fixedSize.first / 100f, fixedSize.second / 100f)
        !isFull(oldSource) -> oldSource
        else -> centered(0.6f, 0.6f)
    }
    attachCameraBoxEditor(
        title = "Step 1 of 2 • Camera area",
        hint = if (fixedSize != null) "Fixed size • drag the box to position it" else "Drag inside to move • corners/edges to resize • pinch",
        confirmLabel = "NEXT",
        initial = initial,
        lockedAspect = null,
        fixedSize = fixedSize != null,
        showShade = true,
        onChange = null,
        onApply = { source -> startCameraCropStep2(source, oldSource, oldOutput) },
        onCancel = {
            cameraLayoutFilter.setSourceCrop(oldSource[0], oldSource[1], oldSource[2], oldSource[3])
            cameraLayoutFilter.setOutputRect(oldOutput[0], oldOutput[1], oldOutput[2], oldOutput[3])
            updateSnapshot()
        }
    )
}

/** Step 2: place the chosen part on screen. Moves live; the shape is locked so the image is never stretched. */
private fun MainActivity.startCameraCropStep2(source: FloatArray, restoreSource: FloatArray, restoreOutput: FloatArray) {
    cameraLayoutFilter.setSourceCrop(source[0], source[1], source[2], source[3])
    val aspect = (source[2] - source[0]) / (source[3] - source[1])

    val currentAspect = (restoreOutput[2] - restoreOutput[0]) / (restoreOutput[3] - restoreOutput[1])
    val initial = if (!isFull(restoreOutput) && abs(currentAspect - aspect) < 0.02f) {
        restoreOutput
    } else {
        var w = 0.6f
        var h = w / aspect
        if (h > 0.85f) { h = 0.85f; w = h * aspect }
        if (w > 1f) { w = 1f; h = w / aspect }
        centered(w, h)
    }
    cameraLayoutFilter.setOutputRect(initial[0], initial[1], initial[2], initial[3])

    attachCameraBoxEditor(
        title = "Step 2 of 2 • Place on screen",
        hint = "Drag to move • corners or pinch to resize",
        confirmLabel = "DONE",
        initial = initial,
        lockedAspect = aspect,
        fixedSize = false,
        showShade = false,
        onChange = { r -> cameraLayoutFilter.setOutputRect(r[0], r[1], r[2], r[3]) },
        onApply = { r ->
            cameraLayoutFilter.setOutputRect(r[0], r[1], r[2], r[3])
            updateSnapshot()
            Toast.makeText(this, "Camera crop applied.", Toast.LENGTH_SHORT).show()
        },
        onCancel = {
            cameraLayoutFilter.setSourceCrop(restoreSource[0], restoreSource[1], restoreSource[2], restoreSource[3])
            cameraLayoutFilter.setOutputRect(restoreOutput[0], restoreOutput[1], restoreOutput[2], restoreOutput[3])
            updateSnapshot()
        }
    )
}

/** "Move / Resize" button: jump straight to step 2 with the current crop. */
internal fun MainActivity.showCameraOutputPlacement() {
    if (!rtmpCamera.isOnPreview) {
        Toast.makeText(this, "Start camera preview before positioning the camera.", Toast.LENGTH_SHORT).show()
        return
    }
    val source = cameraLayoutFilter.getSourceCrop()
    startCameraCropStep2(source, source, cameraLayoutFilter.getRect())
}

private fun MainActivity.attachCameraBoxEditor(
    title: String,
    hint: String,
    confirmLabel: String,
    initial: FloatArray,
    lockedAspect: Float?,
    fixedSize: Boolean,
    showShade: Boolean,
    onChange: ((FloatArray) -> Unit)?,
    onApply: (FloatArray) -> Unit,
    onCancel: () -> Unit
) {
    val root = findViewById<RelativeLayout>(R.id.rootLayout)
    val previewRect = RectF(openGlView.x, openGlView.y, openGlView.x + openGlView.width, openGlView.y + openGlView.height)
    if (previewRect.width() <= 0f || previewRect.height() <= 0f) {
        onCancel()
        Toast.makeText(this, "Camera preview is not ready yet.", Toast.LENGTH_SHORT).show()
        return
    }
    lateinit var editor: CameraCropSelectionView
    var closed = false
    fun close() { if (!closed) { closed = true; root.removeView(editor) } }
    editor = CameraCropSelectionView(
        this, previewRect, title, hint, confirmLabel, initial, lockedAspect, fixedSize, showShade,
        onChange = onChange,
        onApply = { r -> if (!closed) { close(); onApply(r) } },
        onCancel = { if (!closed) { close(); onCancel() } }
    )
    root.addView(editor, RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT))
    editor.bringToFront()
}

internal fun MainActivity.resetCameraCrop() {
    cameraLayoutFilter.resetSourceCrop()
    cameraLayoutFilter.resetOutputRect()
}
