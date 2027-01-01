package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanLine
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagRowKind
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.scan.ScanProgress
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateChoice
import com.wineff.akonmoney.ui.feature.scan.review.ReviewDialog
import com.wineff.akonmoney.ui.feature.scan.review.ReviewEvent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewLoad
import com.wineff.akonmoney.ui.feature.scan.review.ReviewMessage
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val MANILA = ZoneId.of("Asia/Manila")
private val CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), MANILA)
private val TODAY = LocalDate.of(2026, 12, 30)
private const val FIRST_SCAN_KEY = "scan-1"
private const val OTHER_SCAN_KEY = "scan-other"

class ReviewViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scans = FakeScans()
    private val settings = FakeSettings()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.scanned(): ScanSession {
        val session = session(this, scans, settings)
        session.start("/cache/scan/capture-1.jpg", ScanCrop.Full)
        return session
    }

    private fun TestScope.review(session: ScanSession, saved: SavedStateHandle = SavedStateHandle()): ReviewViewModel {
        val viewModel =
            ReviewViewModel(saved, session, scans, settings, fakeTags(), fakePreferences(), fakeCurrency(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.loadedWith(tags: FakeTags): ReviewViewModel {
        val session = scanned()
        dispatcher.scheduler.advanceUntilIdle()
        val viewModel =
            ReviewViewModel(
                SavedStateHandle(),
                session,
                scans,
                settings,
                tags,
                fakePreferences(),
                fakeCurrency(),
                CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.loaded(saved: SavedStateHandle = SavedStateHandle()): ReviewViewModel {
        val session = scanned()
        dispatcher.scheduler.advanceUntilIdle()
        assertIs<ScanProgress.Ready>(session.progress.value)
        return review(session, saved).also { advanceUntilIdle() }
    }

    @Test
    fun `the review shows the scanned rows, flagged rows unchecked, and the session result is consumed`() =
        runTest(dispatcher) {
            val session = scanned()
            advanceUntilIdle()
            val viewModel = review(session)
            advanceUntilIdle()
            val state = viewModel.state.value
            assertEquals(ReviewLoad.Content, state.load)
            assertEquals(ScanProgress.Idle, session.progress.value)
            assertEquals(6, state.rows.size)
            val vat = state.rows.last()
            assertEquals(false, vat.included)
            assertEquals(ScanRowFlag.VatInside, vat.flag)
            assertEquals(5, state.savedCount)
            assertEquals("₱1,535.00", state.sumText)
            assertEquals(RECEIPT_DATE, state.headerDate)
            assertEquals(false, state.rows.first().showDate)
            assertEquals(listOf(EATING_OUT), state.rows.first().tags)
            assertTrue(state.rows.first().suggested)
            assertEquals("Kusina Verde", state.sharedNote)
            assertEquals("Kusina Verde · CHKN ADOBO · 2 × ₱195", state.sharedExample)
            assertEquals("₱301.00", state.reconciliation?.differenceText)
            assertEquals(4, state.untaggedCount)
            assertTrue(state.discountSeen)
            assertEquals(listOf("TOTAL", "CASH"), state.notUsed.map { it.label })
        }

    @Test
    fun `a transfer confirmation shows its amount and fee rows, and the notice of money received or a failure`() =
        runTest(dispatcher) {
            scans.parse =
                receipt(listOf(row("Transfer", 150_000), row("Fee", 1_500, ScanRowKind.Service)), null)
                    .copy(
                        storeName = null,
                        lines = listOf(ScanLine("", 150_000, ScanLineReason.Repeated)),
                        confirmation = ScanConfirmation.Transfer,
                    )
            val sent = loaded().state.value
            assertEquals(listOf("Transfer", "Fee"), sent.rows.map { it.title })
            assertEquals("₱1,515.00", sent.sumText)
            assertEquals("", sent.sharedNote)
            assertEquals(listOf(ScanLineReason.Repeated), sent.notUsed.map { it.reason })
            for ((flag, problem) in listOf(
                ScanRowFlag.MoneyReceived to ScanProblem.MoneyReceived,
                ScanRowFlag.TransferFailed to ScanProblem.TransferFailed,
                ScanRowFlag.NotCompleted to ScanProblem.NotCompleted,
                ScanRowFlag.UnparsedLine to ScanProblem.UnclearTransaction,
            )) {
                scans.parse = receipt(listOf(row("Transfer", 150_000, flag = flag)), null)
                    .copy(storeName = null, problems = listOf(problem))
                val state = loaded().state.value
                assertEquals(0, state.savedCount)
                assertEquals(flag, state.rows.single().flag)
                assertEquals(listOf(problem), state.problems)
            }
        }

    @Test
    fun `a suggestion carries its reason, a tap accepts it and the cross dismisses it for good`() =
        runTest(dispatcher) {
            val viewModel = loaded()
            val first = viewModel.state.value.rows.first()
            assertEquals(TagReason.SameItem(PAST_DATE), first.reason)
            viewModel.acceptSuggestion(first.id)
            advanceUntilIdle()
            val accepted = viewModel.state.value.rows.first()
            assertEquals(listOf(EATING_OUT) to false, accepted.tags to accepted.suggested)
            assertNull(accepted.reason)
            viewModel.removeTags(first.id)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.rows.first().tags.isEmpty())

            val again = loaded()
            again.dismissSuggestion(1)
            advanceUntilIdle()
            val dismissed = again.state.value.rows.first()
            assertTrue(dismissed.tags.isEmpty() && !dismissed.suggested && dismissed.reason == null)
            again.setSuggestTags(false)
            again.setSuggestTags(true)
            advanceUntilIdle()
            assertTrue(again.state.value.rows.first().tags.isEmpty(), "a dismissed suggestion never comes back")
        }

    @Test
    fun `a confirmation offers a new tag named for its payee, and creating it tags the payee's rows`() =
        runTest(dispatcher) {
            val tags = FakeTags()
            scans.parse =
                receipt(
                    listOf(
                        row("Payment · SPX Express", 74_900),
                        row("Fee · SPX Express", 1_500, ScanRowKind.Service),
                    ),
                    null,
                ).copy(storeName = null, confirmation = ScanConfirmation.Payment, payee = "SPX Express")
            scans.suggestions = mapOf("Fee · SPX Express" to listOf(TagSuggestion(TAXES.id, TagReason.TagName)))
            val viewModel = loadedWith(tags)
            assertEquals(
                listOf(
                    TagQuery("Payment · SPX Express", "SPX Express", TagRowKind.Item),
                    TagQuery("Fee · SPX Express", "SPX Express", TagRowKind.Fee),
                ),
                scans.queries,
            )
            val rows = viewModel.state.value.rows
            assertEquals("SPX Express", rows[0].newTag)
            assertNull(rows[1].newTag, "a fee row never offers the payee's tag")
            assertEquals(TagReason.TagName, rows[1].reason)

            viewModel.openNewTag(rows[0].id)
            advanceUntilIdle()
            val sheet = assertIs<ReviewDialog.NewTag>(viewModel.state.value.dialog)
            assertEquals("SPX Express", sheet.name)
            viewModel.setNewTagName("Shipping")
            viewModel.setNewTagCategory("Bills")
            viewModel.events.test {
                viewModel.createNewTag()
                assertEquals(ReviewEvent.Message(ReviewMessage.TagCreated, name = "Shipping"), awaitItem())
            }
            advanceUntilIdle()
            assertEquals(listOf(TagDraft("Shipping", TAXES.color, "Bills", false)), tags.created)
            val state = viewModel.state.value
            assertNull(state.dialog)
            assertEquals(listOf("Shipping"), state.rows[0].tags.map { it.name })
            assertEquals(false, state.rows[0].suggested)
            assertEquals(listOf(TAXES), state.rows[1].tags, "the fee row keeps its own suggestion")
        }

    @Test
    fun `a payee set is suggested whole with one reason, and each of its tags can be dismissed alone`() =
        runTest(dispatcher) {
            scans.parse =
                receipt(listOf(row("Transfer · ZED", 50_000), row("Fee · ZED", 1_500, ScanRowKind.Service)), null)
                    .copy(storeName = null, confirmation = ScanConfirmation.Transfer, payee = "ZED")
            val set = TagReason.LearnedPayee("ZED", 7, set = true)
            val fees = TagReason.LearnedPayeeFee("ZED", 2, set = true)
            scans.suggestions =
                mapOf(
                    "Transfer · ZED" to
                        listOf(
                            TagSuggestion(EATING_OUT.id, set),
                            TagSuggestion(DRINKS.id, set),
                            TagSuggestion(TAXES.id, TagReason.Similar("ZED")),
                        ),
                    "Fee · ZED" to listOf(TagSuggestion(TAXES.id, fees), TagSuggestion(DRINKS.id, fees)),
                )
            val viewModel = loaded()
            val rows = viewModel.state.value.rows
            assertEquals(listOf(listOf(EATING_OUT, DRINKS), listOf(TAXES, DRINKS)), rows.map { it.tags })
            assertEquals(listOf(set, fees), rows.map { it.reason })
            assertTrue(rows.all { it.suggested })

            viewModel.dismissSuggestedTag(rows[0].id, EATING_OUT.id)
            advanceUntilIdle()
            val left = viewModel.state.value.rows[0]
            assertEquals(listOf(DRINKS) to true, left.tags to left.suggested)
            assertEquals(set, left.reason)
            viewModel.dismissSuggestedTag(rows[0].id, DRINKS.id)
            advanceUntilIdle()
            val none = viewModel.state.value.rows[0]
            assertTrue(none.tags.isEmpty() && !none.suggested && none.reason == null)
            viewModel.setSuggestTags(false)
            viewModel.setSuggestTags(true)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.rows[0].tags.isEmpty(), "a dismissed set never comes back")
            assertEquals(listOf(TAXES, DRINKS), viewModel.state.value.rows[1].tags)
        }

    @Test
    fun `the tags of one past expense are suggested together, and each can be dismissed alone`() = runTest(dispatcher) {
        val same = TagReason.SameItem(PAST_DATE)
        scans.suggestions =
            mapOf(
                "CHKN ADOBO · 2 × ₱195" to
                    listOf(TagSuggestion(EATING_OUT.id, same), TagSuggestion(DRINKS.id, same)),
            )
        val viewModel = loaded()
        val row = viewModel.state.value.rows.first()
        assertEquals(listOf(EATING_OUT, DRINKS) to same, row.tags to row.reason)
        viewModel.dismissSuggestedTag(row.id, DRINKS.id)
        advanceUntilIdle()
        val left = viewModel.state.value.rows.first()
        assertEquals(Triple(listOf(EATING_OUT), true, same), Triple(left.tags, left.suggested, left.reason))
    }

    @Test
    fun `a fee row shows one suggested tag even when several tags are named for fees`() = runTest(dispatcher) {
        scans.parse =
            receipt(listOf(row("Transfer · ANA", 50_000), row("Fee · ANA", 1_500, ScanRowKind.Service)), null)
                .copy(storeName = null, confirmation = ScanConfirmation.Transfer, payee = "ANA")
        scans.suggestions =
            mapOf(
                "Fee · ANA" to
                    listOf(TagSuggestion(TAXES.id, TagReason.TagName), TagSuggestion(DRINKS.id, TagReason.TagName)),
                "Transfer · ANA" to
                    listOf(
                        TagSuggestion(EATING_OUT.id, TagReason.TagName),
                        TagSuggestion(DRINKS.id, TagReason.TagName),
                    ),
            )
        val rows = loaded().state.value.rows
        assertEquals(listOf(listOf(EATING_OUT), listOf(TAXES)), rows.map { it.tags })
    }

    @Test
    fun `a new tag goes only to the rows of the same payee, never to a row added by hand`() = runTest(dispatcher) {
        val tags = FakeTags()
        scans.parse =
            receipt(listOf(row("Transfer · ANA", 50_000)), null)
                .copy(storeName = null, confirmation = ScanConfirmation.Transfer, payee = "ANA")
        val viewModel = loadedWith(tags)
        viewModel.onDraftResult(DraftResult(DraftTarget(FIRST_SCAN_KEY), ExpenseSeed(note = "Snacks"), 20_000))
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.rows.size)
        viewModel.openNewTag(1)
        viewModel.createNewTag()
        advanceUntilIdle()
        val rows = viewModel.state.value.rows
        assertEquals(listOf("ANA"), rows[0].tags.map { it.name })
        assertTrue(rows[1].tags.isEmpty(), "the row added by hand has no payee")
    }

    @Test
    fun `a new tag is a transfer only in a category whose tags are all transfers`() = runTest(dispatcher) {
        val loan = Tag(8, "Loan", "#AAAAAA", "Bills", true)
        val savings = Tag(9, "Savings", "#5856D6", "Transfers", true)
        val tags = FakeTags(listOf(loan, TAXES, savings))
        scans.parse =
            receipt(listOf(row("Transfer · ANA", 50_000), row("Transfer · ANA", 60_000)), null)
                .copy(storeName = null, confirmation = ScanConfirmation.Transfer, payee = "ANA")
        val viewModel = loadedWith(tags)
        viewModel.openNewTag(1)
        viewModel.setNewTagCategory("Bills")
        viewModel.createNewTag()
        advanceUntilIdle()
        viewModel.removeTags(2)
        viewModel.openNewTag(2)
        viewModel.setNewTagName("Sent to Ana")
        viewModel.setNewTagCategory("Transfers")
        viewModel.createNewTag()
        advanceUntilIdle()
        viewModel.openNewTag(2)
        viewModel.setNewTagName("Ana misc")
        viewModel.setNewTagCategory("Other")
        viewModel.createNewTag()
        advanceUntilIdle()
        assertEquals(listOf(false, true, false), tags.created.map { it.isTransfer })
        assertEquals(listOf(loan.color, savings.color, ScanConstants.NEW_TAG_COLOR), tags.created.map { it.color })
    }

    @Test
    fun `a tag that cannot be created keeps the sheet open and says why`() = runTest(dispatcher) {
        val tags = FakeTags().apply { createFailure = DomainError.Validation(ErrorCode.TagNameTaken, "taken") }
        scans.parse =
            receipt(listOf(row("Transfer · ANA", 50_000)), null)
                .copy(storeName = null, confirmation = ScanConfirmation.Transfer, payee = "ANA")
        val viewModel = loadedWith(tags)
        viewModel.openNewTag(1)
        viewModel.events.test {
            viewModel.createNewTag()
            assertEquals(ReviewEvent.Error(ErrorCode.TagNameTaken), awaitItem())
        }
        assertIs<ReviewDialog.NewTag>(viewModel.state.value.dialog)
        assertTrue(viewModel.state.value.rows.single().tags.isEmpty())
    }

    @Test
    fun `checking a flagged row and unchecking another follow in the count and the sum`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.toggleIncluded(6)
        viewModel.toggleIncluded(4)
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(5, state.savedCount)
        assertEquals("₱986.50", state.sumText)
    }

    @Test
    fun `rows that add up to the printed total say so`() = runTest(dispatcher) {
        scans.parse = receipt(listOf(row("HALO-HALO", 12_000), row("TURON", 3_000)), total = 15_000)
        val viewModel = loaded()
        val reconciliation = viewModel.state.value.reconciliation
        assertEquals(true, reconciliation?.matches)
        assertEquals("₱150.00", reconciliation?.totalText)
    }

    @Test
    fun `the note for every row can change and be removed`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.setSharedNote("Kusina")
        advanceUntilIdle()
        assertEquals("Kusina · CHKN ADOBO · 2 × ₱195", viewModel.state.value.sharedExample)
        viewModel.removeSharedNote()
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.sharedNoteOpen)
        assertNull(viewModel.state.value.sharedExample)
        viewModel.setSharedNote("x".repeat(80))
        advanceUntilIdle()
        assertEquals(FakeScans.MAX_SHARED, viewModel.state.value.sharedNote.length)
    }

    @Test
    fun `one date for every row, then undo`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.setYesterday()
            assertEquals(ReviewEvent.Message(ReviewMessage.DatesSet, date = TODAY.minusDays(1)), awaitItem())
        }
        advanceUntilIdle()
        assertEquals(TODAY.minusDays(1), viewModel.state.value.headerDate)
        viewModel.undo()
        advanceUntilIdle()
        assertEquals(RECEIPT_DATE, viewModel.state.value.headerDate)
    }

    @Test
    fun `a deleted row comes back with undo`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.deleteRow(2)
        advanceUntilIdle()
        assertEquals(5, viewModel.state.value.rows.size)
        viewModel.undo()
        advanceUntilIdle()
        assertEquals(6, viewModel.state.value.rows.size)
    }

    @Test
    fun `a possible duplicate can be skipped or kept, and skip all skips the rest`() = runTest(dispatcher) {
        scans.duplicateNotes =
            mapOf("PNCT CANTON" to expense(9, 24_500, "Pancit"), "LUMPIA SHNGHI" to expense(10, 67_000, "Lumpia"))
        val viewModel = loaded()
        var state = viewModel.state.value
        assertEquals(2, state.duplicateCount)
        assertEquals(DuplicateChoice.Open, state.rows[1].duplicate?.choice)
        viewModel.skipDuplicate(2)
        advanceUntilIdle()
        state = viewModel.state.value
        assertEquals(DuplicateChoice.Skipped, state.rows[1].duplicate?.choice)
        assertEquals(4, state.savedCount)
        viewModel.keepDuplicate(2)
        advanceUntilIdle()
        assertNull(viewModel.state.value.rows[1].duplicate)
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        state = viewModel.state.value
        assertEquals(DuplicateChoice.Skipped, state.rows[3].duplicate?.choice)
        assertEquals(0, state.duplicateCount)
    }

    @Test
    fun `long press selection sets one tag on every selected row`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.startSelection(2)
        viewModel.toggleSelection(3)
        viewModel.toggleSelection(4)
        viewModel.openTagsForSelection()
        advanceUntilIdle()
        assertEquals(ReviewDialog.Tags(listOf(2L, 3L, 4L)), viewModel.state.value.dialog)
        viewModel.pickerToggle(DRINKS.id)
        viewModel.events.test {
            viewModel.confirmTags()
            assertEquals(ReviewEvent.Message(ReviewMessage.TagSet, 3), awaitItem())
        }
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(false, state.selecting)
        assertEquals(listOf(DRINKS), state.rows[2].tags)
        assertEquals(false, state.rows[2].suggested)
    }

    @Test
    fun `add row opens the quick add sheet in draft mode on the receipt date and the result becomes a row`() =
        runTest(dispatcher) {
            val viewModel = loaded()
            viewModel.events.test {
                viewModel.addRow()
                val route = assertIs<Route.AddExpense>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
                assertEquals(RECEIPT_DATE, route.seed.date)
                val target = requireNotNull(route.target)
                viewModel.onDraftResult(
                    DraftResult(
                        target,
                        ExpenseSeed("45", "PHP", RECEIPT_DATE, LocalTime.NOON, listOf(DRINKS.id), "Halo-halo"),
                        4_500,
                    ),
                )
                assertEquals(ReviewEvent.Message(ReviewMessage.RowAdded), awaitItem())
            }
            runCurrent()
            val added = viewModel.state.value.rows.last()
            assertEquals("Halo-halo", added.title)
            assertEquals(added.id, viewModel.state.value.highlighted)
            assertEquals(6, viewModel.state.value.savedCount)
        }

    @Test
    fun `a row edited in edit expense keeps its typed note, and the shared note no longer applies to it`() =
        runTest(dispatcher) {
            val viewModel = loaded()
            viewModel.events.test {
                viewModel.editRow(1)
                val route = assertIs<Route.NewExpenseForm>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
                assertEquals("Kusina Verde · CHKN ADOBO · 2 × ₱195", route.seed.note)
                assertEquals("390.00", route.seed.expression)
                assertEquals(LocalTime.of(19, 42), route.seed.time)
                val target = requireNotNull(route.target)
                assertEquals(DraftTarget(target.requestKey, 1, 0, 6), target)
                viewModel.onDraftResult(DraftResult(target, route.seed.copy(note = "Chicken adobo"), 39_000))
                assertEquals(ReviewEvent.Message(ReviewMessage.RowUpdated), awaitItem())
            }
            viewModel.setSharedNote("Other place")
            advanceUntilIdle()
            assertEquals("Chicken adobo", viewModel.state.value.rows.first().title)
            viewModel.save()
            advanceUntilIdle()
            assertEquals("Chicken adobo", scans.saved.single().first().notes)
        }

    @Test
    fun `delete row from edit expense removes the row`() = runTest(dispatcher) {
        val viewModel = loaded()
        val target = DraftTarget(FIRST_SCAN_KEY, 3, 2, 6)
        viewModel.onDraftResult(DraftResult(target, ExpenseSeed(), 0, deleted = true))
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 4L, 5L, 6L), viewModel.state.value.rows.map { it.id })
    }

    @Test
    fun `a not used amount can be added as a row`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.addLine(1)
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals("CASH", state.rows.last().title)
        assertEquals(listOf("TOTAL"), state.notUsed.map { it.label })
    }

    @Test
    fun `save writes every saved row at once with the composed notes, then closes`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.save()
            val saved = assertIs<ReviewEvent.Saved>(awaitItem())
            assertEquals(5, saved.expenses.size)
        }
        val drafts = scans.saved.single()
        assertEquals(5, drafts.size)
        assertEquals("Kusina Verde · CHKN ADOBO · 2 × ₱195", drafts.first().notes)
        assertEquals(DraftAmount.Minor(39_000), drafts.first().amount)
        assertEquals(listOf(EATING_OUT.id), drafts.first().tagIds)
        assertEquals(RECEIPT_DATE, drafts.first().spentAt.toLocalDate())
        assertEquals(LocalTime.of(19, 42), drafts.first().spentAt.toLocalTime())
        assertTrue(drafts.none { it.notes.contains("VAT") }, "the unchecked VAT row is not saved")
        advanceUntilIdle()
        assertEquals(ReviewLoad.Closed, viewModel.state.value.load)
    }

    @Test
    fun `a failed save keeps every row and saves nothing`() = runTest(dispatcher) {
        scans.saveFailure = DomainError.Validation(ErrorCode.NoteTooLong(64), "note")
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.save()
            assertEquals(ReviewEvent.Error(ErrorCode.NoteTooLong(64)), awaitItem())
        }
        advanceUntilIdle()
        assertTrue(scans.saved.isEmpty())
        assertEquals(6, viewModel.state.value.rows.size)
        assertEquals(false, viewModel.state.value.saving)
    }

    @Test
    fun `the rows, the note for every row and the choices survive process death without the session`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = loaded(saved)
            first.setSharedNote("Kusina")
            first.toggleIncluded(6)
            first.deleteRow(2)
            advanceUntilIdle()
            val restored = review(session(this, scans), saved.afterProcessDeath())
            advanceUntilIdle()
            val state = restored.state.value
            assertEquals(ReviewLoad.Content, state.load)
            assertEquals("Kusina", state.sharedNote)
            assertEquals(listOf(1L, 3L, 4L, 5L, 6L), state.rows.map { it.id })
            assertEquals(true, state.rows.last().included)
        }

    @Test
    fun `without a result or saved rows the review is gone`() = runTest(dispatcher) {
        val viewModel = review(session(this, scans))
        advanceUntilIdle()
        assertEquals(ReviewLoad.Gone, viewModel.state.value.load)
    }

    @Test
    fun `show scrolls to the first saved row without a tag`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.showUntagged()
            assertEquals(ReviewEvent.ScrollTo(1), awaitItem())
        }
        runCurrent()
        assertEquals(2L, viewModel.state.value.highlighted)
        advanceUntilIdle()
        assertNull(viewModel.state.value.highlighted)
    }

    @Test
    fun `turning suggestions off drops the unconfirmed suggested tags`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.setSuggestTags(false)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.rows.first().tags.isEmpty())
        assertEquals(false, settings.state.value.suggestTags)
        viewModel.setSuggestTags(true)
        advanceUntilIdle()
        assertEquals(listOf(EATING_OUT), viewModel.state.value.rows.first().tags)
    }

    @Test
    fun `discard asks first when there are rows, then leaves exactly once`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.requestDiscard()
        advanceUntilIdle()
        assertEquals(ReviewDialog.Discard, viewModel.state.value.dialog)
        viewModel.events.test {
            viewModel.discard()
            assertEquals(ReviewEvent.Close, awaitItem())
            advanceUntilIdle()
            expectNoEvents()
        }
        assertEquals(ReviewLoad.Closed, viewModel.state.value.load, "not Gone, which would go back a second time")
    }

    @Test
    fun `a saved review is closed, not gone`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(ReviewLoad.Closed, viewModel.state.value.load)
    }

    @Test
    fun `the note shortened mark shows when the shared note pushes a row past 64 characters`() = runTest(dispatcher) {
        scans.parse =
            receipt(listOf(row("SUPER LONG ITEM NAME FROM A VERY WORDY RECEIPT PRINTER", 10_000)), total = null)
        val viewModel = loaded()
        viewModel.setSharedNote("Kusina Verde Restaurant and Cafe")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.rows.single().noteShortened)
        viewModel.removeSharedNote()
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.rows.single().noteShortened)
    }

    @Test
    fun `rows on different dates have no header date and each row shows its date`() = runTest(dispatcher) {
        val other = row("TURON", 3_000).copy(date = RECEIPT_DATE.minusDays(2))
        scans.parse = receipt(listOf(row("HALO-HALO", 12_000), other), total = null)
        val viewModel = loaded()
        val state = viewModel.state.value
        assertNull(state.headerDate)
        assertTrue(state.rows.all { it.showDate })
        viewModel.toggleIncluded(2)
        advanceUntilIdle()
        assertEquals(RECEIPT_DATE, viewModel.state.value.headerDate, "only saved rows decide the header date")
        assertEquals(false, viewModel.state.value.rows.first().showDate)
    }

    @Test
    fun `a negative not used line becomes a row of its exact magnitude`() = runTest(dispatcher) {
        scans.parse =
            receipt().copy(lines = listOf(ScanLine("MEMBER DISC", -2_050, ScanLineReason.Discount)))
        val viewModel = loaded()
        viewModel.addLine(0)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(DraftAmount.Minor(2_050), scans.saved.single().last().amount)
        assertEquals("Kusina Verde · MEMBER DISC", scans.saved.single().last().notes)
    }

    @Test
    fun `skip all duplicates can be undone`() = runTest(dispatcher) {
        scans.duplicateNotes =
            mapOf("PNCT CANTON" to expense(9, 24_500, "Pancit"), "LUMPIA SHNGHI" to expense(10, 67_000, "Lumpia"))
        val viewModel = loaded()
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        assertEquals(3, viewModel.state.value.savedCount)
        viewModel.undo()
        advanceUntilIdle()
        assertEquals(5, viewModel.state.value.savedCount)
        assertEquals(2, viewModel.state.value.duplicateCount)
    }

    @Test
    fun `a later change clears the undo, so undo never reverts it`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.deleteRow(2)
        viewModel.toggleIncluded(6)
        viewModel.undo()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(5, state.rows.size, "the delete stays: a later change ended the undo window")
        assertEquals(true, state.rows.last().included)
    }

    @Test
    fun `the selection survives process death`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = loaded(saved)
        first.startSelection(2)
        first.toggleSelection(3)
        advanceUntilIdle()
        val restored = review(session(this, scans), saved.afterProcessDeath())
        advanceUntilIdle()
        assertEquals(true, restored.state.value.selecting)
        assertEquals(listOf(2L, 3L), restored.state.value.rows.filter { it.selected }.map { it.id })
    }

    @Test
    fun `a draft result for another review changes nothing here`() = runTest(dispatcher) {
        val viewModel = loaded()
        val before = viewModel.state.value.rows
        viewModel.onDraftResult(DraftResult(DraftTarget(OTHER_SCAN_KEY, 1, 0, 6), ExpenseSeed(note = "Other"), 1))
        viewModel.onDraftResult(DraftResult(DraftTarget(OTHER_SCAN_KEY), ExpenseSeed(note = "Other row"), 2))
        advanceUntilIdle()
        assertEquals(before, viewModel.state.value.rows)
    }

    @Test
    fun `a row without its own time is saved at the receipt time`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.addRow()
            val route = assertIs<Route.AddExpense>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
            val seed = ExpenseSeed("45", "PHP", RECEIPT_DATE, null, emptyList(), "Halo-halo")
            viewModel.onDraftResult(DraftResult(requireNotNull(route.target), seed, 4_500))
            assertEquals(ReviewEvent.Message(ReviewMessage.RowAdded), awaitItem())
            viewModel.save()
            assertIs<ReviewEvent.Saved>(awaitItem())
        }
        val added = scans.saved.single().single { it.notes == "Kusina Verde · Halo-halo" }
        assertEquals(LocalTime.of(19, 42), added.spentAt.toLocalTime())
    }

    @Test
    fun `a row returned with its note untouched still follows the note for every row`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.editRow(1)
            val route = assertIs<Route.NewExpenseForm>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
            viewModel.onDraftResult(DraftResult(requireNotNull(route.target), route.seed, 40_000))
            assertEquals(ReviewEvent.Message(ReviewMessage.RowUpdated), awaitItem())
        }
        viewModel.setSharedNote("Other place")
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        val first = scans.saved.single().first()
        assertEquals(DraftAmount.Minor(40_000), first.amount)
        assertEquals("Other place · CHKN ADOBO · 2 × ₱195", first.notes)
    }

    @Test
    fun `an unchecked row edited in edit expense is checked`() = runTest(dispatcher) {
        val viewModel = loaded()
        assertEquals(false, viewModel.state.value.rows.last().included)
        viewModel.events.test {
            viewModel.editRow(6)
            val route = assertIs<Route.NewExpenseForm>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
            viewModel.onDraftResult(DraftResult(requireNotNull(route.target), route.seed, 12_150))
            assertEquals(ReviewEvent.Message(ReviewMessage.RowUpdated), awaitItem())
        }
        advanceUntilIdle()
        assertEquals(true, viewModel.state.value.rows.last().included)
        assertEquals(6, viewModel.state.value.savedCount)
    }
}
