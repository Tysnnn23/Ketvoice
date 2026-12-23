package com.ketvoice.app.data

/**
 * The size of a cover asked from the catalogue's image server (9.3). It hands out 1000 × 1000 pictures (150 to 250 KB); a tile
 * or a row of [SMALL_PX] pixels at most is served by the same picture at that size, about 70 % lighter, never enlarged.
 */
internal object CoverSizes {
    const val SMALL_PX = 500
    private const val WHOLE = "/1000x1000-000000-80-0-0.jpg"
    private const val SMALL = "/${SMALL_PX}x$SMALL_PX-000000-80-0-0.jpg"

    /** The address of the lighter picture, or null when [url] has none. */
    fun small(url: String): String? = if (url.endsWith(WHOLE) && ".dzcdn.net/" in url) url.removeSuffix(WHOLE) + SMALL else null

    /** The address that suits a picture shown [width] × [height] pixels ([url] itself for a large one, or an unknown size). */
    fun forSize(url: String, width: Int?, height: Int?): String =
        if (width == null || height == null || width !in 1..SMALL_PX || height !in 1..SMALL_PX) url else small(url) ?: url
}
