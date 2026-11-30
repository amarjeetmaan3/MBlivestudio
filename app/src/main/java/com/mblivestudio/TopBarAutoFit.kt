package com.mblivestudio

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Keeps the top bar on one line on any screen width.
 * GO LIVE always keeps its full size. When space runs out, the other items shrink step by step:
 * 1 = tighter padding / smaller text, 2 = STREAMS becomes icon-only, 3 = smallest pills, quota without icon.
 * Wide screens (tablet, landscape) stay at level 0, exactly as designed.
 */
private class TopBarState {
    var level = -1
    var lastSignature = ""
}

private val topBarState = TopBarState()

internal fun MainActivity.setupTopBarAutoFit() {
    val bar = findViewById<LinearLayout>(R.id.topControlBar) ?: return
    topBarState.level = -1
    topBarState.lastSignature = ""
    bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val sig = topBarSignature(bar)
        if (sig != topBarState.lastSignature) bar.post { fitTopBar() }
    }
}

/** Force a fresh fit (used after rotation, in case a layout pass was missed). */
internal fun MainActivity.refreshTopBarFit() {
    topBarState.lastSignature = ""
    fitTopBar()
}

/** Only things that change the space needed (not the sizes we change ourselves). */
private fun MainActivity.topBarSignature(bar: LinearLayout): String {
    val timer = findViewById<TextView>(R.id.tvLiveTimer)
    val viewers = findViewById<TextView>(R.id.tvViewerCount)
    val quota = findViewById<TextView>(R.id.tvApiQuota)
    return "${bar.width}|${timer.visibility}:${timer.text.length}|${viewers.visibility}:${viewers.text.length}|" +
        "${quota.visibility}:${quota.text.length}|${btnGoLive.text}"
}

private fun MainActivity.fitTopBar() {
    val bar = findViewById<LinearLayout>(R.id.topControlBar) ?: return
    if (bar.width <= 0) return
    val available = bar.width - bar.paddingLeft - bar.paddingRight
    var chosen = 3
    for (level in 0..3) {
        applyTopBarLevel(level)
        if (topBarNeededWidth(bar) <= available) { chosen = level; break }
    }
    if (chosen != 3) applyTopBarLevel(chosen)
    topBarState.level = chosen
    topBarState.lastSignature = topBarSignature(bar)
}

private fun topBarNeededWidth(bar: LinearLayout): Int {
    val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    var total = 0
    fun add(v: View) {
        if (v.visibility == View.GONE) return
        if (v.id == R.id.topTelemetryGroup && v is ViewGroup) {
            for (i in 0 until v.childCount) add(v.getChildAt(i))
            return
        }
        v.measure(spec, spec)
        val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
        total += v.measuredWidth + (lp?.marginStart ?: 0) + (lp?.marginEnd ?: 0)
    }
    for (i in 0 until bar.childCount) add(bar.getChildAt(i))
    return total
}

private fun MainActivity.applyTopBarLevel(level: Int) {
    val profile = findViewById<ImageView>(R.id.ivProfilePhoto)
    val timer = findViewById<TextView>(R.id.tvLiveTimer)
    val viewers = findViewById<TextView>(R.id.tvViewerCount)
    val quota = findViewById<TextView>(R.id.tvApiQuota)
    val streams = findViewById<Button>(R.id.btnStreamsManager)
    val goLive = btnGoLive

    fun sp(v: TextView, size: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    fun padH(v: View, d: Int) = v.setPadding(dp(d), v.paddingTop, dp(d), v.paddingBottom)
    fun marginStart(v: View, d: Int) { (v.layoutParams as? LinearLayout.LayoutParams)?.let { it.marginStart = dp(d); v.layoutParams = it } }
    fun marginEnd(v: View, d: Int) { (v.layoutParams as? LinearLayout.LayoutParams)?.let { it.marginEnd = dp(d); v.layoutParams = it } }

    // Profile photo
    val photo = if (level >= 3) 38 else 46
    profile.layoutParams = profile.layoutParams.apply { width = dp(photo); height = dp(photo) }

    // Telemetry pills
    val pillText = when (level) { 0 -> 13f; 1, 2 -> 11.5f; else -> 10f }
    val pillPad = when (level) { 0 -> 12; 1, 2 -> 8; else -> 5 }
    val pillGap = 4
    val iconGap = if (level == 0) 6 else 4
    listOf(timer, viewers, quota).forEach {
        sp(it, if (it === quota && level == 0) 12f else pillText)
        padH(it, if (level == 0 && it !== timer) 11 else pillPad)
        marginStart(it, if (level == 0) (if (it === viewers) 6 else 8) else pillGap)
        it.compoundDrawablePadding = dp(iconGap)
    }
    quota.setCompoundDrawablesRelativeWithIntrinsicBounds(if (level >= 3) 0 else R.drawable.ic_api_quota, 0, 0, 0)

    // STREAMS button
    if (level >= 2) {
        streams.text = ""
        streams.compoundDrawablePadding = 0
        padH(streams, 11)
    } else {
        streams.text = getString(R.string.btn_streams)
        streams.compoundDrawablePadding = dp(if (level == 0) 7 else 5)
        padH(streams, if (level == 0) 15 else 10)
    }
    marginEnd(streams, if (level == 0) 8 else 6)

    // GO LIVE: text always shown in full, only padding/size tighten a little
    sp(goLive, when (level) { 0 -> 13f; 1, 2 -> 12f; else -> 11f })
    padH(goLive, when (level) { 0 -> 18; 1, 2 -> 12; else -> 10 })
    goLive.letterSpacing = if (level == 0) 0.07f else 0.02f
    goLive.compoundDrawablePadding = dp(if (level == 0) 7 else 4)
}
