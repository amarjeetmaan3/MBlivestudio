package com.mblivestudio

import android.view.View
import android.view.ViewGroup
import android.widget.Toast

/**
 * Up/down order of overlays (text, lower third, logo/photos, web overlay, scoreboard, stream chat).
 * Order is kept with a tiny translationZ per overlay, so views are never removed/re-added
 * (a WebView would blank or reload). The same order is used by the studio, the stream and touch.
 * Newly added overlays always go on top.
 */
private const val LAYER_STEP = 0.01f

internal enum class LayerMove { TO_FRONT, FORWARD, BACKWARD, TO_BACK }

internal fun MainActivity.setupOverlayLayerOrder() {
    applyLayerOrder(orderedOverlayLayers())
    overlayContainer.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
        override fun onChildViewAdded(parent: View?, child: View?) {
            if (child == null) return
            val list = orderedOverlayLayers().filter { it !== child }.toMutableList()
            list.add(child)
            applyLayerOrder(list)
        }
        override fun onChildViewRemoved(parent: View?, child: View?) {}
    })
}

/** Bottom to top. */
private fun MainActivity.orderedOverlayLayers(): List<View> =
    (0 until overlayContainer.childCount)
        .map { overlayContainer.getChildAt(it) }
        .withIndex()
        .sortedWith(compareBy({ it.value.z }, { it.index }))
        .map { it.value }

private fun MainActivity.applyLayerOrder(list: List<View>) {
    list.forEachIndexed { i, v ->
        v.elevation = 0f
        v.translationZ = (i + 1) * LAYER_STEP
    }
    overlayContainer.invalidate()
}

/** Number of overlays currently on screen (used to decide whether to show the layer options). */
internal fun MainActivity.visibleOverlayLayerCount(): Int =
    (0 until overlayContainer.childCount).count { overlayContainer.getChildAt(it).visibility == View.VISIBLE }

internal fun MainActivity.moveOverlayLayer(target: View, move: LayerMove) {
    val all = orderedOverlayLayers().toMutableList()
    if (target !in all) return
    // Steps count only visible overlays, so one tap always visibly changes something.
    val visible = all.filter { it.visibility == View.VISIBLE || it === target }
    val pos = visible.indexOf(target)
    val newPos = when (move) {
        LayerMove.TO_FRONT -> visible.size - 1
        LayerMove.FORWARD -> (pos + 1).coerceAtMost(visible.size - 1)
        LayerMove.BACKWARD -> (pos - 1).coerceAtLeast(0)
        LayerMove.TO_BACK -> 0
    }
    if (newPos == pos) {
        Toast.makeText(this, if (newPos == 0) "Already at the bottom" else "Already on top", Toast.LENGTH_SHORT).show()
        return
    }
    val reorderedVisible = visible.toMutableList().apply { removeAt(pos); add(newPos, target) }
    // Put the visible ones back into their slots; hidden overlays keep their places.
    val slots = all.indices.filter { all[it].visibility == View.VISIBLE || all[it] === target }
    val result = all.toMutableList()
    slots.forEachIndexed { i, slot -> result[slot] = reorderedVisible[i] }
    applyLayerOrder(result)
    updateOverlayMenuButtonPosition()
    updateSnapshot()
}
