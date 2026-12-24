package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.R

private const val PUSH_MILLIS = 280
private const val PUSH_DIVISOR = 4
private const val PAGE_ANIMATION = "scenariosPage"

@Composable
fun ScenariosContent(state: ScenariosState, actions: ScenariosActions, snackbarHostState: SnackbarHostState? = null) {
    when (state.load) {
        LoadState.Content -> Pages(state, actions, snackbarHostState)
        LoadState.Error -> Frame(actions) { modifier -> ErrorScreen(actions.onRetry, modifier) }
        LoadState.Loading, LoadState.Empty -> Frame(actions) { modifier -> LoadingScreen(modifier) }
    }
    if (state.load == LoadState.Content) ScenarioSheets(state, actions)
}

@Composable
private fun Frame(actions: ScenariosActions, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.scenarios_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding -> content(Modifier.padding(padding)) }
}

@Composable
private fun Pages(state: ScenariosState, actions: ScenariosActions, snackbarHostState: SnackbarHostState?) {
    AnimatedContent(targetState = state.page, transitionSpec = { push() }, label = PAGE_ANIMATION) { page ->
        when (page) {
            ScenariosPage.Home -> HomePage(state, actions, snackbarHostState)
            ScenariosPage.Editor -> EditorPage(state, actions, snackbarHostState)
            ScenariosPage.Details -> DetailsPage(state, actions, snackbarHostState)
        }
    }
}

private fun AnimatedContentTransitionScope<ScenariosPage>.push(): ContentTransform {
    val forward = targetState.ordinal > initialState.ordinal
    val enter =
        slideInHorizontally(tween(PUSH_MILLIS)) { width ->
            if (forward) width / PUSH_DIVISOR else -width / PUSH_DIVISOR
        } +
            fadeIn(tween(PUSH_MILLIS))
    val exit =
        slideOutHorizontally(tween(PUSH_MILLIS)) { width ->
            if (forward) -width / PUSH_DIVISOR else width / PUSH_DIVISOR
        } +
            fadeOut(tween(PUSH_MILLIS))
    return enter togetherWith exit
}
