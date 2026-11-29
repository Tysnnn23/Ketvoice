package com.ketvoice.desktop.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.ketvoice.app.ui.player.PlayerArtworkSize

/*
 * Windows 2.1: the players no longer size their artwork by the Canvas's shape (the owner's rule: no 9:16 portrait on
 * PC; a Canvas takes the cover's square, see [PlayerArt] and [SquareCanvas]). What stays here places a Canvas across a
 * wide page header (Home's hero, an album's motion header) at its own shape, the foot cut first.
 */

/**
 * The media laid out at its own shape across the box, from the top: when the box is shorter only its foot is cut,
 * when it is wider than the box its sides are cut evenly ([PlayerArtworkSize.cover]).
 */
internal fun Modifier.topAnchoredCrop(aspect: Float): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val boxWidth = constraints.maxWidth; val boxHeight = constraints.maxHeight
    val (width, height) = PlayerArtworkSize.cover(boxWidth, boxHeight, aspect)
    val placeable = measurable.measure(Constraints.fixed(width.coerceAtLeast(0), height.coerceAtLeast(0)))
    layout(boxWidth, boxHeight) { placeable.place((boxWidth - placeable.width) / 2, 0) }
}
