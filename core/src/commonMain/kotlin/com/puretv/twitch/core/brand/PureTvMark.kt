package com.puretv.twitch.core.brand

/**
 * The PureTV mark: a "P" whose bowl is a play button, with a small "tv" tucked
 * under it. Path data in a 1024 design space (the app icon's circle), shared by
 * the in-app marks on every platform so they match the launcher icons exactly.
 */
object PureTvMark {
    /** The "P", filled even-odd: the play triangle is a hole in its bowl. */
    const val P_BODY =
        "M262 300Q262 244 318 244H520A166 166 0 0 1 520 576H374V724Q374 780 318 780Q262 780 262 724Z" +
            "M470 334L470 486Q470 504 486 495L606 425Q620 416 606 407L486 337Q470 326 470 334Z"

    /** The "tv", stroked with round caps and joins at [TV_STROKE]. */
    const val TV = "M560 640V744Q560 782 596 782M528 676H616M664 676L716 784L768 676"
    const val TV_STROKE = 56f

    /** Bounds of the whole mark, stroke caps included: left, top, right, bottom. */
    val FULL_BOUNDS = floatArrayOf(262f, 244f, 796f, 810f)

    /** Bounds of the "P" alone, for sizes too small for the "tv" to read. */
    val P_BOUNDS = floatArrayOf(262f, 244f, 686f, 780f)
}
