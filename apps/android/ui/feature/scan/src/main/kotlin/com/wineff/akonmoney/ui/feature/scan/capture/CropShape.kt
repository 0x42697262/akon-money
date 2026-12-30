package com.wineff.akonmoney.ui.feature.scan.capture

import com.wineff.akonmoney.domain.model.ScanCorner
import kotlin.math.abs
import kotlin.math.hypot

internal object CropShape {
    private const val MIN_SIDE = 0.1f
    private const val MIN_AREA = 0.02f
    private const val HALF = 0.5f

    fun usable(corners: List<ScanCorner>): Boolean {
        if (corners.size < 3) return false
        val next = corners.drop(1) + corners.first()
        val sides = corners.zip(next) { from, to -> hypot(to.x - from.x, to.y - from.y) }
        val area = HALF * abs(corners.zip(next) { from, to -> from.x * to.y - to.x * from.y }.sum())
        return sides.min() >= MIN_SIDE && area >= MIN_AREA
    }
}
