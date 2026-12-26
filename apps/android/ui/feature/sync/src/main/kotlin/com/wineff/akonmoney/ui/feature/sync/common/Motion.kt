package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay

private const val SHAKE_STEP_MILLIS = 45
private val SHAKE_STEPS = listOf(-1f, 1f, -1f, 1f, 0f)

@Composable
fun Modifier.shakeOn(trigger: Any?): Modifier {
    val offset = remember { Animatable(0f) }
    val distance = with(LocalDensity.current) { SyncUiConstants.SHAKE_DISTANCE * density }
    LaunchedEffect(trigger) {
        if (trigger != null) {
            SHAKE_STEPS.forEach { step -> offset.animateTo(step * distance, tween(SHAKE_STEP_MILLIS)) }
        }
    }
    return this.graphicsLayer { translationX = offset.value }
}

private const val STAGE_MILLIS = 260
private const val STAGE_SLIDE_FRACTION = 8

fun <S> stageTransition(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
    (fadeIn(tween(STAGE_MILLIS)) + slideInHorizontally(tween(STAGE_MILLIS)) { width -> width / STAGE_SLIDE_FRACTION })
        .togetherWith(fadeOut(tween(STAGE_MILLIS / 2)))
}

private const val REVEAL_MILLIS = 300
private const val STEP_REVEAL_MILLIS = 400

@Composable
fun Modifier.revealInTurn(index: Int, stepMillis: Int = STEP_REVEAL_MILLIS): Modifier {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay((index * stepMillis).toLong())
        shown.animateTo(1f, tween(REVEAL_MILLIS))
    }
    return this.graphicsLayer { alpha = shown.value }
}
