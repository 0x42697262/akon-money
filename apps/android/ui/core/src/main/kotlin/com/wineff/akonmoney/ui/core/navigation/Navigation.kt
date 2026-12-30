package com.wineff.akonmoney.ui.core.navigation

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wineff.akonmoney.domain.model.Expense

interface RouteNavigator {
    fun navigate(route: Route)

    fun back()

    fun backTo(route: Route) = back()

    fun replace(route: Route) {
        back()
        navigate(route)
    }
}

fun interface ExpenseUndo {
    fun offer(deleted: List<Expense>)

    fun offer(deleted: Expense) = offer(listOf(deleted))
}

private object NoRouteNavigator : RouteNavigator {
    override fun navigate(route: Route) = Unit

    override fun back() = Unit
}

object RouteExtras {
    val ROUTE: CreationExtras.Key<Route> = object : CreationExtras.Key<Route> {}
}

val LocalRouteNavigator = staticCompositionLocalOf<RouteNavigator> { NoRouteNavigator }

val LocalExpenseUndo = staticCompositionLocalOf { ExpenseUndo {} }

fun interface SavedExpensesUndo {
    fun offer(saved: List<Expense>)
}

val LocalSavedExpensesUndo = staticCompositionLocalOf { SavedExpensesUndo {} }

val LocalBottomBarHidden = staticCompositionLocalOf<MutableState<Boolean>> { mutableStateOf(false) }

val LocalHistorySeed = staticCompositionLocalOf<MutableState<HistorySeed?>> { mutableStateOf(null) }

val LocalSnackbarHostState = staticCompositionLocalOf { SnackbarHostState() }

val LocalViewModelFactory =
    staticCompositionLocalOf<ViewModelProvider.Factory> { error("LocalViewModelFactory not provided") }

@Composable
inline fun <reified VM : ViewModel> routeViewModel(route: Route, key: String = route.toString()): VM {
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    val defaults = (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras
    val extras = MutableCreationExtras(defaults ?: CreationExtras.Empty).apply { set(RouteExtras.ROUTE, route) }
    return viewModel(
        modelClass = VM::class,
        viewModelStoreOwner = owner,
        key = key,
        factory = LocalViewModelFactory.current,
        extras = extras,
    )
}
