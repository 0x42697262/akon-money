package com.wineff.akonmoney.ui.feature.scan.capture

import com.wineff.akonmoney.domain.model.ScanCorner
import kotlin.math.abs
import kotlin.math.hypot

internal object CropShape {
    private const val CORNERS = 4
    private const val MIN_SIDE = 0.1f
    private const val MIN_AREA = 0.02f
    private const val HALF = 0.5f

    fun usable(corners: List<ScanCorner>): Boolean {
        if (corners.size != CORNERS) return false
        var twiceArea = 0f
        var shortest = Float.MAX_VALUE
        corners.forEachIndexed { index, from ->
            val to = corners[(index + 1) % CORNERS]
            twiceArea += from.x * to.y - to.x * from.y
            shortest = minOf(shortest, hypot(to.x - from.x, to.y - from.y))
        }
        return shortest >= MIN_SIDE && HALF * abs(twiceArea) >= MIN_AREA
    }
}
