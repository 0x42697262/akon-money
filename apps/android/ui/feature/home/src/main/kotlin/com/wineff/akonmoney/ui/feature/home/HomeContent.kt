package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.PageTabs
import com.wineff.akonmoney.ui.core.components.RestoreConfirmDialog
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.util.currentLocale
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

private val PageTabsBottomPadding = 8.dp

@Stable
class HomeActions(
    val onAdd: () -> Unit = {},
    val onOpenAdd: () -> Unit = {},
    val onAddOn: (LocalDate) -> Unit = {},
    val onGroupBy: (GroupBy) -> Unit = {},
    val onSelectDay: (LocalDate) -> Unit = {},
    val onPreviousMonth: () -> Unit = {},
    val onNextMonth: () -> Unit = {},
    val onOpenInsights: () -> Unit = {},
    val onSearch: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onConfirmRestore: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun HomeContent(
    state: HomeState,
    pagerState: PagerState,
    actions: HomeActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val calendarPage = state.load == LoadState.Content && pagerState.currentPage == HomePage.Calendar.ordinal
    val stepper = remember { MonthStepper() }
    Scaffold(
        modifier = modifier,
        topBar = { HomeTopBar(state, calendarPage, actions, stepper) },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            if (state.load == LoadState.Content) HomeFab(pagerState.currentPage == HomePage.Pace.ordinal, actions)
        },
    ) { padding ->
        when (state.load) {
            LoadState.Loading -> LoadingScreen(Modifier.padding(padding))
            LoadState.Empty -> HomeEmpty(actions, Modifier.padding(padding))
            LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))
            LoadState.Content -> HomePages(state, pagerState, actions, padding, stepper)
        }
    }
    when (val dialog = state.dialog) {
        is HomeDialog.ConfirmRestore ->
            RestoreConfirmDialog(
                summary = dialog.summary,
                onConfirm = actions.onConfirmRestore,
                onDismiss = actions.onDismissDialog,
                signedIn = dialog.signedIn,
            )

        null -> Unit
    }
}

@Composable
private fun HomeTopBar(state: HomeState, calendarPage: Boolean, actions: HomeActions, stepper: MonthStepper) {
    val calendar = state.calendar
    if (calendarPage && calendar != null) {
        CenterAlignedTopAppBar(
            title = {
                Text(
                    text = calendar.month.format(
                        DateFormats.formatter(DateSkeleton.MonthYear, currentLocale()),
                    ),
                )
            },
            navigationIcon = {
                IconButton(onClick = { stepper.step(MonthStep.Previous, actions.onPreviousMonth) }) {
                    Icon(AkonIcons.ChevronLeft, contentDescription = stringResource(R.string.home_previous_month))
                }
            },
            actions = {
                IconButton(onClick = { stepper.step(MonthStep.Next, actions.onNextMonth) }) {
                    Icon(AkonIcons.ChevronRight, contentDescription = stringResource(R.string.home_next_month))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        )
    } else {
        AppBar(
            title = monthTitle(YearMonth.from(state.today)),
            actions = {
                if (state.load == LoadState.Content) {
                    IconButton(onClick = actions.onSearch) {
                        Icon(AkonIcons.Search, contentDescription = stringResource(R.string.home_search))
                    }
                }
            },
        )
    }
}

@Composable
internal fun monthTitle(month: YearMonth): String = month.month.getDisplayName(TextStyle.FULL, currentLocale())

@Composable
private fun HomeFab(extended: Boolean, actions: HomeActions) {
    if (extended) {
        ExtendedFloatingActionButton(
            onClick = actions.onOpenAdd,
            modifier = Modifier.testTag(TestTags.HOME_ADD_FAB),
            icon = { Icon(AkonIcons.Add, contentDescription = null) },
            text = { Text(text = stringResource(R.string.home_add)) },
        )
    } else {
        FloatingActionButton(onClick = actions.onOpenAdd, modifier = Modifier.testTag(TestTags.HOME_ADD_FAB)) {
            Icon(AkonIcons.Add, contentDescription = stringResource(R.string.home_add))
        }
    }
}

@Composable
private fun HomeEmpty(actions: HomeActions, modifier: Modifier) {
    EmptyScreen(
        title = stringResource(R.string.home_empty_title),
        modifier = modifier.testTag(TestTags.HOME_EMPTY),
        message = stringResource(R.string.home_empty_message),
        icon = AkonIcons.Savings,
        actions =
        listOf(
            EmptyScreenAction(
                title = stringResource(R.string.home_empty_restore),
                icon = AkonIcons.Restore,
                primary = true,
                testTag = TestTags.HOME_RESTORE,
                onClick = actions.onRestore,
            ),
            EmptyScreenAction(
                title = stringResource(R.string.home_empty_add),
                icon = AkonIcons.Add,
                testTag = TestTags.HOME_ADD_FIRST,
                onClick = actions.onAdd,
            ),
        ),
    )
}

@Composable
private fun HomePages(
    state: HomeState,
    pagerState: PagerState,
    actions: HomeActions,
    padding: PaddingValues,
    stepper: MonthStepper,
) {
    val scope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTabs(
            titles =
            listOf(
                stringResource(R.string.home_page_pace),
                stringResource(R.string.home_page_breakdown),
                stringResource(R.string.home_page_calendar),
            ),
            selectedIndex = pagerState.currentPage,
            onSelect = { scope.launch { pagerState.animateScrollToPage(it) } },
            modifier = Modifier.padding(bottom = PageTabsBottomPadding),
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().testTag(TestTags.HOME_PAGER),
            verticalAlignment = Alignment.Top,
            key = { it },
        ) { page ->
            val bottom = PaddingValues(bottom = padding.calculateBottomPadding() + HomeDimens.FabClearance)
            when (HomePage.entries[page]) {
                HomePage.Pace -> PacePage(state, actions, bottom)
                HomePage.Breakdown -> BreakdownPage(state.breakdown, actions, bottom)
                HomePage.Calendar -> CalendarPage(state, actions, bottom, stepper)
            }
        }
    }
}

object HomeDimens {
    val FabClearance = 88.dp
}
