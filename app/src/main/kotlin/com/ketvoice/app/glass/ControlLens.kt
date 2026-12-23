package com.ketvoice.app.glass

internal data class ControlLens(val heightPx: Float, val amountPx: Float) {
    companion object {
        /**
         * The lens of a control held under a finger: a drop that magnifies. Its band stays within the control and its
         * reach under half the band, so what lies beneath is drawn out towards the rim and never folds back on itself.
         */
        fun held(minEdgePx: Float, density: Float): ControlLens =
            forControl(minEdgePx, density, 14f, 14f).let { l -> l.copy(heightPx = minOf(l.heightPx, minEdgePx * .4f)) }
                .let { l -> l.copy(amountPx = l.heightPx * .46f) }

        /** Bound the optical band/displacement to the actual control, including tiny thumbs. */
        fun forControl(minEdgePx: Float, density: Float, heightDp: Float, amountDp: Float): ControlLens {
            if (!minEdgePx.isFinite() || !density.isFinite() || minEdgePx <= 0f || density <= 0f) return ControlLens(0f, 0f)
            fun scaled(value: Float, limit: Float): Float =
                if (value.isFinite() && value > 0f) (value * density).coerceAtMost(minEdgePx * limit) else 0f
            return ControlLens(scaled(heightDp, .45f), scaled(amountDp, .8f))
        }
    }
}
