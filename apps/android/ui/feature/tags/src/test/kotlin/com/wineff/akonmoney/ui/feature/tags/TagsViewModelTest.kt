package com.wineff.akonmoney.ui.feature.tags

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MALFORMED_SETTING = "synthetic malformed setting"

private const val STORAGE_FAILURE = "synthetic storage failure"

private const val PICKED_ICON = "local_parking"

private const val NEW_TAG_ID = 81L

class TagsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val tags = FakeTagRepository()
    private val preferences = FakePreferencesRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun refusingIcons(): PreferencesRepository = object : PreferencesRepository by preferences {
        override suspend fun setTagIcon(tagId: Long, icon: String?): Unit = throw DomainError.Storage(MALFORMED_SETTING)
    }

    @Test
    fun `a refused icon write after a new tag is saved closes the editor and never creates it twice`() =
        runTest(dispatcher) {
            val viewModel = TagsViewModel(SavedStateHandle(), tags, refusingIcons())
            backgroundScope.launch { viewModel.state.collect {} }
            viewModel.openNew()
            viewModel.updateForm(viewModel.form().copy(name = "Parking", icon = "local_parking"))

            viewModel.events.test {
                viewModel.saveTag()
                assertEquals(TagsEvent.SavedWithoutSettings(ErrorCode.StorageFailed), awaitItem())
            }
            viewModel.saveTag()

            assertEquals(listOf("Parking"), tags.created.map { it.name })
            assertNull(viewModel.state.value.dialog)
        }

    @Test
    fun `a refused icon write still saves the newly typed category`() = runTest(dispatcher) {
        val viewModel = TagsViewModel(SavedStateHandle(), tags, refusingIcons())
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.openNew()
        viewModel.updateForm(viewModel.form().copy(name = "Ramen", newCategory = "Noodles", icon = PICKED_ICON))

        viewModel.events.test {
            viewModel.saveTag()
            assertEquals(TagsEvent.SavedWithoutSettings(ErrorCode.StorageFailed), awaitItem())
        }

        assertEquals(PreferenceDefaults.categories + "Trips" + "Noodles", preferences.categoryWrites.single())
    }

    @Test
    fun `a refused icon cleanup after a delete still reports the delete with a generic message`() =
        runTest(dispatcher) {
            val viewModel = TagsViewModel(SavedStateHandle(), tags, refusingIcons())
            backgroundScope.launch { viewModel.state.collect {} }
            viewModel.openEdit(COFFEE.id)
            viewModel.askDeleteTag()

            viewModel.events.test {
                viewModel.confirmDeleteTag()
                assertEquals(TagsEvent.TagDeleted("Coffee"), awaitItem())
                assertEquals(TagsEvent.SavedWithoutSettings(ErrorCode.StorageFailed), awaitItem())
                expectNoEvents()
            }
            assertEquals(listOf(COFFEE.id), tags.deleted)
        }

    private class MalformedIcons(private val delegate: FakePreferencesRepository) : PreferencesRepository by delegate {
        var malformed = true
        var storageFailing = false
        var resets = 0
        val iconWrites = mutableListOf<Pair<Long, String?>>()

        override suspend fun setTagIcon(tagId: Long, icon: String?) {
            iconWrites += tagId to icon
            if (storageFailing) throw DomainError.Storage(STORAGE_FAILURE)
            if (malformed) throw DomainError.StoredValueMalformed(MALFORMED_SETTING)
            delegate.setTagIcon(tagId, icon)
        }

        override suspend fun resetTagIcons() {
            resets += 1
            malformed = false
            delegate.resetTagIcons()
        }
    }

    private fun TestScope.refusedNewTag(
        icons: MalformedIcons,
        handle: SavedStateHandle = SavedStateHandle(),
    ): TagsViewModel {
        val viewModel = TagsViewModel(handle, tags, icons)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.openNew()
        viewModel.updateForm(viewModel.form().copy(name = "Milk tea", newCategory = "Snacks", icon = PICKED_ICON))
        return viewModel
    }

    @Test
    fun `unreadable tag icons offer a reset, and confirming it resets and saves the icon`() = runTest(dispatcher) {
        val icons = MalformedIcons(preferences)
        val viewModel = refusedNewTag(icons)
        val retry = IconRetry(NEW_TAG_ID, PICKED_ICON)

        viewModel.events.test {
            viewModel.saveTag()
            assertEquals(TagsEvent.IconsUnreadable(retry), awaitItem())
            viewModel.askResetIcons(retry)
            assertEquals(TagsDialog.ConfirmResetIcons(retry), viewModel.state.value.dialog)

            viewModel.confirmResetIcons()
            assertEquals(TagsEvent.IconsReset, awaitItem())
        }
        assertEquals(1, icons.resets)
        assertEquals(mapOf(NEW_TAG_ID to PICKED_ICON), preferences.prefs.value.tagIcons)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `cancelling the tag icon reset writes nothing`() = runTest(dispatcher) {
        val icons = MalformedIcons(preferences)
        val viewModel = refusedNewTag(icons)
        val retry = IconRetry(NEW_TAG_ID, PICKED_ICON)
        viewModel.events.test {
            viewModel.saveTag()
            assertEquals(TagsEvent.IconsUnreadable(retry), awaitItem())
        }

        viewModel.askResetIcons(retry)
        viewModel.dismissDialog()
        viewModel.confirmResetIcons()

        assertEquals(0, icons.resets)
        assertEquals(listOf<Pair<Long, String?>>(NEW_TAG_ID to PICKED_ICON), icons.iconWrites)
        assertEquals(emptyMap(), preferences.prefs.value.tagIcons)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `unreadable tag icons after a delete offer a reset that clears them and writes no icon`() =
        runTest(dispatcher) {
            val icons = MalformedIcons(preferences)
            val viewModel = TagsViewModel(SavedStateHandle(), tags, icons)
            backgroundScope.launch { viewModel.state.collect {} }
            viewModel.openEdit(COFFEE.id)
            viewModel.askDeleteTag()
            val retry = IconRetry(COFFEE.id, null)

            viewModel.events.test {
                viewModel.confirmDeleteTag()
                assertEquals(TagsEvent.TagDeleted("Coffee"), awaitItem())
                assertEquals(TagsEvent.IconsUnreadable(retry), awaitItem())
                viewModel.askResetIcons(retry)
                viewModel.confirmResetIcons()
                assertEquals(TagsEvent.IconsReset, awaitItem())
            }
            assertEquals(1, icons.resets)
            assertEquals(listOf<Pair<Long, String?>>(COFFEE.id to null, COFFEE.id to null), icons.iconWrites)
        }

    @Test
    fun `a confirmed reset retries first and leaves icons that became readable alone`() = runTest(dispatcher) {
        val icons = MalformedIcons(preferences)
        val viewModel = refusedNewTag(icons)
        val retry = IconRetry(NEW_TAG_ID, PICKED_ICON)

        viewModel.events.test {
            viewModel.saveTag()
            assertEquals(TagsEvent.IconsUnreadable(retry), awaitItem())
            viewModel.askResetIcons(retry)
            icons.malformed = false
            viewModel.confirmResetIcons()
            expectNoEvents()
        }
        assertEquals(0, icons.resets)
        assertEquals(mapOf(NEW_TAG_ID to PICKED_ICON), preferences.prefs.value.tagIcons)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a storage failure on the retry inside a confirmed reset reports it and resets nothing`() =
        runTest(dispatcher) {
            val icons = MalformedIcons(preferences)
            val viewModel = refusedNewTag(icons)
            val retry = IconRetry(NEW_TAG_ID, PICKED_ICON)

            viewModel.events.test {
                viewModel.saveTag()
                assertEquals(TagsEvent.IconsUnreadable(retry), awaitItem())
                viewModel.askResetIcons(retry)
                icons.storageFailing = true
                viewModel.confirmResetIcons()
                assertEquals(TagsEvent.SavedWithoutSettings(ErrorCode.StorageFailed), awaitItem())
                expectNoEvents()
            }
            assertEquals(0, icons.resets)
            assertEquals(emptyMap(), preferences.prefs.value.tagIcons)
        }

    @Test
    fun `a late Reset tap never replaces an open tag form`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(COFFEE.id)
        val editing = viewModel.state.value.dialog

        viewModel.askResetIcons(IconRetry(NEW_TAG_ID, PICKED_ICON))

        assertEquals(editing, viewModel.state.value.dialog)
    }

    @Test
    fun `the tag icon reset confirmation survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        val retry = IconRetry(NEW_TAG_ID, PICKED_ICON)
        first.askResetIcons(retry)

        val restored = started(handle.afterProcessDeath())

        assertEquals(TagsDialog.ConfirmResetIcons(retry), restored.state.value.dialog)
    }

    @Test
    fun `a core error shows the error state and retry loads the list again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : TagRepository by tags {
                override fun tags(): Flow<List<Tag>> = failure.guard(tags.tags())
            }
        val viewModel = TagsViewModel(SavedStateHandle(), guarded, preferences)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): TagsViewModel {
        val viewModel = TagsViewModel(handle, tags, preferences)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the tag editor form and the search survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.setSearch("foo")
        first.openEdit(1)
        first.updateForm(
            first.form().copy(name = "Street food", newCategory = "Snacks", isTransfer = true, icon = PICKED_ICON),
        )
        val typed = first.form()

        val restored = started(handle.afterProcessDeath())

        assertEquals("foo", restored.state.value.search)
        assertEquals(typed, restored.form())
        assertEquals(PICKED_ICON, restored.form().icon)
    }

    @Test
    fun `the delete-tag confirmation survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openEdit(COFFEE.id)
        first.askDeleteTag()
        val asked = assertIs<TagsDialog.ConfirmDeleteTag>(first.state.value.dialog)

        val restored = started(handle.afterProcessDeath())

        assertEquals(asked, restored.state.value.dialog)
    }

    @Test
    fun `the delete-category confirmation survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openCategories()
        first.askDeleteCategory("Bills")
        val asked = assertIs<TagsDialog.ConfirmDeleteCategory>(first.state.value.dialog)

        val restored = started(handle.afterProcessDeath())

        assertEquals(asked, restored.state.value.dialog)
        assertEquals(TagsDialog.ConfirmDeleteCategory("Bills", 2), restored.state.value.dialog)
    }

    @Test
    fun `a form that was saving comes back editable without its error`() {
        val saving = TagForm(name = "Parking", saving = true, error = TagFormError.Store(ErrorCode.StorageFailed))

        val restored = SavedTagsDialog.of(TagsDialog.Editor(saving))?.toDialog()

        assertEquals(TagsDialog.Editor(saving.copy(saving = false, error = null)), restored)
    }

    @Test
    fun `the icon and color pickers come back with their form after process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openNew()
        first.updateForm(first.form().copy(name = "Parking"))
        first.openIconPicker()
        first.searchIcons("car")
        first.selectIconGroup(IconGroup.entries.last())

        val second = handle.afterProcessDeath()
        val withIcons = started(second)
        val icons = assertIs<TagsDialog.IconPicker>(withIcons.state.value.dialog)
        assertEquals(IconPickerState("car", IconGroup.entries.last()), icons.picker)
        assertEquals("Parking", icons.form.name)

        withIcons.closeIconPicker()
        withIcons.openColorPicker()
        withIcons.editHex("#00ff7f")
        withIcons.selectColorSegment(ColorSegment.Sliders)
        withIcons.editHex("#12")
        val colors = started(second.afterProcessDeath()).colorPicker()
        assertEquals(Rgb(0, 255, 127), colors.rgb)
        assertEquals("#12", colors.hexText)
        assertEquals(ColorSegment.Sliders, colors.segment)
    }

    @Test
    fun `a typed category name survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openCategories()
        first.startRenameCategory("Food")
        first.updateCategoryName("Meals")

        val restored = started(handle.afterProcessDeath())

        assertEquals(TagsDialog.CategoryName(original = "Food", text = "Meals"), restored.state.value.dialog)
    }

    private fun TagsState.layout(): List<Pair<String, List<String>>> =
        sections.map { section -> section.category to section.rows.map { it.tag.name } }

    private fun TagsViewModel.form(): TagForm = assertIs<TagsDialog.Editor>(state.value.dialog).form

    @Test
    fun `tags group by the saved category order, then extra categories, with usage counts`() = runTest(dispatcher) {
        val state = started().state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(
            listOf(
                "Food" to listOf("Coffee", "Daily Food", "Grocery"),
                "Bills" to listOf("Electricity", "Internet"),
                "Banking" to listOf("Savings"),
                "Trips" to listOf("Travel"),
            ),
            state.layout(),
        )
        assertEquals(1_204L, state.sections[0].rows[1].uses)
        assertTrue(state.sections[2].allTransfers)
        assertFalse(state.sections[0].allTransfers)
        assertEquals(PreferenceDefaults.categories + "Trips", state.categories.map { it.name })
        assertEquals(3, state.categories.first { it.name == "Food" }.tagCount)
        assertEquals(0, state.categories.first { it.name == "Health" }.tagCount)
        assertEquals(7, state.tagCount)
    }

    @Test
    fun `the saved tag order wins over names inside a category`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(categories = listOf("Bills", "Food"), tagOrder = listOf(1, 0, 15))
        val state = started().state.value

        assertEquals(
            listOf(
                "Bills" to listOf("Internet", "Electricity"),
                "Food" to listOf("Grocery", "Daily Food", "Coffee"),
                "Banking" to listOf("Savings"),
                "Trips" to listOf("Travel"),
            ),
            state.layout(),
        )
    }

    @Test
    fun `search matches tag names and categories and turns reordering off`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setSearch("co")
        advanceUntilIdle()
        assertEquals(listOf("Food" to listOf("Coffee")), viewModel.state.value.layout())
        assertFalse(viewModel.state.value.canReorder)

        viewModel.setSearch("bills")
        advanceUntilIdle()
        assertEquals(listOf("Bills" to listOf("Electricity", "Internet")), viewModel.state.value.layout())

        viewModel.setSearch(null)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canReorder)
        assertEquals(4, viewModel.state.value.sections.size)
    }

    @Test
    fun `dragging a tag reorders it inside its category and the drop saves every tag id`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.move("tag:0", "tag:3")
        viewModel.move("tag:0", "tag:12")
        advanceUntilIdle()
        assertEquals(
            listOf("Daily Food", "Coffee", "Grocery"),
            viewModel.state.value.sections[0].rows.map {
                it.tag.name
            },
        )
        assertTrue(preferences.tagOrderWrites.isEmpty())

        viewModel.commitOrder()
        advanceUntilIdle()

        assertEquals(listOf(listOf(0L, 3, 1, 12, 15, 72, 80)), preferences.tagOrderWrites)
        assertTrue(preferences.categoryWrites.isEmpty())
        assertEquals(
            listOf("Daily Food", "Coffee", "Grocery"),
            viewModel.state.value.sections[0].rows.map {
                it.tag.name
            },
        )
    }

    @Test
    fun `dragging a category moves its block and keeps empty categories in their slots`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.move("category:Banking", "tag:12")
        advanceUntilIdle()
        assertEquals(listOf("Food", "Banking", "Bills", "Trips"), viewModel.state.value.sections.map { it.category })

        viewModel.commitOrder()
        advanceUntilIdle()

        assertEquals(
            listOf(
                listOf("Food", "Banking", "Shopping", "Investment", "Health") +
                    listOf("Bills", "Giving", "Other", "Custom", "Trips"),
            ),
            preferences.categoryWrites,
        )
        assertEquals(listOf(listOf(3L, 0, 1, 72, 12, 15, 80)), preferences.tagOrderWrites)
    }

    @Test
    fun `a new tag needs a name and lands in a newly typed category`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        advanceUntilIdle()
        assertEquals(TagForm(), viewModel.form())

        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals(TagFormError.NameRequired, viewModel.form().error)

        viewModel.updateForm(viewModel.form().copy(name = " Ramen ", newCategory = "Noodles", color = "#ff2d55"))
        viewModel.saveTag()
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertEquals(listOf(TagDraft("Ramen", "#FF2D55", "Noodles", false)), tags.created)
        assertEquals(PreferenceDefaults.categories + "Trips" + "Noodles", preferences.categoryWrites.single())
        assertEquals("Noodles" to listOf("Ramen"), viewModel.state.value.layout().last())
    }

    @Test
    fun `a typed category reuses an existing one ignoring case`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        viewModel.updateForm(TagForm(name = "Bread", newCategory = "food"))
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals("Food", tags.created.single().category)
        assertTrue(preferences.categoryWrites.isEmpty())
    }

    @Test
    fun `store validation errors stay on the sheet`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(GROCERY.id)
        viewModel.updateForm(viewModel.form().copy(name = "Coffee"))
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals(TagFormError.Store(ErrorCode.TagNameTaken), viewModel.form().error)
        assertEquals("Coffee", viewModel.form().name)
        assertTrue(tags.updated.isEmpty())
    }

    @Test
    fun `the ID field shows only when editable IDs are on and must be a whole number`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        assertFalse(viewModel.form().showId)

        preferences.prefs.value = Preferences(modifiableTagIds = true)
        advanceUntilIdle()
        viewModel.openEdit(ELECTRICITY.id)
        assertTrue(viewModel.form().showId)
        assertEquals("12", viewModel.form().idText)

        viewModel.updateForm(viewModel.form().copy(idText = "-4"))
        viewModel.saveTag()
        assertEquals(TagFormError.IdInvalid, viewModel.form().error)
        viewModel.updateForm(viewModel.form().copy(idText = ""))
        viewModel.saveTag()
        assertEquals(TagFormError.IdRequired, viewModel.form().error)

        viewModel.updateForm(viewModel.form().copy(idText = "3"))
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals(TagFormError.Store(ErrorCode.TagIdOrNameTaken), viewModel.form().error)

        viewModel.updateForm(viewModel.form().copy(idText = "112", isTransfer = true))
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals(12L to TagDraft("Electricity", "#FF3B30", "Bills", true, 112), tags.updated.single())
    }

    @Test
    fun `a custom color must be a hex color`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(TRAVEL.id)
        viewModel.updateForm(viewModel.form().copy(customColor = "#12"))
        viewModel.saveTag()
        assertEquals(TagFormError.ColorInvalid, viewModel.form().error)

        viewModel.updateForm(viewModel.form().copy(customColor = "#123abc", color = "#123abc"))
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals("#123ABC", tags.updated.single().second.color)
    }

    private fun TagsViewModel.colorPicker(): ColorPickerState =
        assertIs<TagsDialog.ColorPicker>(state.value.dialog).picker

    @Test
    fun `the custom color sheet opens on the tag color and Done applies it and remembers it`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(COFFEE.id)
        viewModel.openColorPicker()
        assertEquals(Rgb(162, 132, 94), viewModel.colorPicker().rgb)
        assertEquals("#A2845E", viewModel.colorPicker().hexText)
        assertEquals(ColorSegment.Grid, viewModel.colorPicker().segment)

        viewModel.selectColorSegment(ColorSegment.Sliders)
        viewModel.pickColor(Rgb(18, 52, 86))
        assertEquals(ColorSegment.Sliders, viewModel.colorPicker().segment)
        assertEquals("#123456", viewModel.colorPicker().hexText)
        viewModel.applyColor()
        advanceUntilIdle()

        assertEquals("#123456", viewModel.form().color)
        assertNull(viewModel.form().customColor)
        assertEquals(listOf("#123456"), preferences.prefs.value.recentColors)
        assertEquals(listOf("#123456"), viewModel.state.value.recentColors)
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals("#123456", tags.updated.single().second.color)
    }

    @Test
    fun `Cancel closes the color sheet and keeps the color the tag had`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(COFFEE.id)
        viewModel.openColorPicker()
        viewModel.pickColor(Rgb(1, 2, 3))
        assertEquals("#010203", viewModel.colorPicker().hex)
        viewModel.cancelColorPicker()
        advanceUntilIdle()

        assertEquals(COFFEE.color, viewModel.form().color)
        assertTrue(preferences.prefs.value.recentColors.isEmpty())
    }

    @Test
    fun `typed hex changes the color only when valid and Done waits for a valid hex`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        viewModel.openColorPicker()

        viewModel.editHex(" ff9500 ")
        assertEquals(Rgb(255, 149, 0), viewModel.colorPicker().rgb)
        assertTrue(viewModel.colorPicker().hexValid)
        viewModel.editHex("#12")
        assertEquals("#12", viewModel.colorPicker().hexText)
        assertEquals(Rgb(255, 149, 0), viewModel.colorPicker().rgb)
        assertFalse(viewModel.colorPicker().hexValid)
        viewModel.applyColor()
        assertIs<TagsDialog.ColorPicker>(viewModel.state.value.dialog)

        viewModel.editHex("#00ff7f")
        viewModel.applyColor()
        advanceUntilIdle()
        assertEquals("#00FF7F", viewModel.form().color)
    }

    @Test
    fun `spectrum drags keep their hue through greys and the sliders follow`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        viewModel.openColorPicker()

        viewModel.pickSpectrum(Hsv(200f, 0f, 128f / 255f))
        assertEquals(Rgb(128, 128, 128), viewModel.colorPicker().rgb)
        assertEquals(200f, viewModel.colorPicker().hsv.hue)
        assertEquals("#808080", viewModel.colorPicker().hexText)

        viewModel.pickColor(Rgb(64, 64, 64))
        assertEquals(200f, viewModel.colorPicker().hsv.hue)
        viewModel.pickColor(Rgb(0, 0, 0))
        assertEquals(200f, viewModel.colorPicker().hsv.hue)
        assertEquals(0f, viewModel.colorPicker().hsv.value)
        viewModel.pickColor(Rgb(255, 0, 0))
        assertEquals(Hsv(0f, 1f, 1f), viewModel.colorPicker().hsv)
    }

    @Test
    fun `recent colors list newest first, skip presets and keep six`() = runTest(dispatcher) {
        val saved = listOf("#111111", "#222222", "#333333", "#444444", "#555555", "#666666")
        preferences.prefs.value = Preferences(recentColors = saved)
        val viewModel = started()
        assertEquals(saved, viewModel.state.value.recentColors)

        viewModel.openNew()
        viewModel.openColorPicker()
        viewModel.pickColor(Rgb(255, 149, 0))
        viewModel.applyColor()
        advanceUntilIdle()
        assertEquals("#FF9500", viewModel.form().color)
        assertEquals(saved, preferences.prefs.value.recentColors)

        viewModel.openColorPicker()
        viewModel.editHex("333333")
        viewModel.applyColor()
        advanceUntilIdle()
        assertEquals(
            listOf("#333333", "#111111", "#222222", "#444444", "#555555", "#666666"),
            preferences.prefs.value.recentColors,
        )
    }

    @Test
    fun `deleting a tag confirms with its usage and can go back to the editor`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(COFFEE.id)
        viewModel.askDeleteTag()
        val confirm = assertIs<TagsDialog.ConfirmDeleteTag>(viewModel.state.value.dialog)
        assertEquals(311L, confirm.form.uses)

        viewModel.cancelDeleteTag()
        assertEquals("Coffee", viewModel.form().name)

        viewModel.events.test {
            viewModel.askDeleteTag()
            viewModel.confirmDeleteTag()
            advanceUntilIdle()
            assertEquals(TagsEvent.TagDeleted("Coffee"), awaitItem())
        }
        assertEquals(listOf(COFFEE.id), tags.deleted)
        assertNull(viewModel.state.value.dialog)
        assertEquals(listOf("Daily Food", "Grocery"), viewModel.state.value.sections[0].rows.map { it.tag.name })
    }

    @Test
    fun `the icon picker searches and filters by group, then the pick saves with the tag`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openEdit(COFFEE.id)
        assertNull(viewModel.form().icon)

        viewModel.openIconPicker()
        val picker = assertIs<TagsDialog.IconPicker>(viewModel.state.value.dialog)
        assertEquals(IconPickerState(), picker.picker)
        assertEquals("Coffee", picker.form.name)

        viewModel.selectIconGroup(IconGroup.Food)
        assertEquals(IconGroup.Food, viewModel.picker().group)
        viewModel.searchIcons("cof")
        assertEquals(IconPickerState(query = "cof", group = IconGroup.Food), viewModel.picker())
        viewModel.selectIconGroup(null)
        assertEquals(IconPickerState(query = "cof"), viewModel.picker())

        viewModel.pickIcon("coffee_maker")
        assertEquals("coffee_maker", viewModel.form().icon)
        assertTrue(preferences.prefs.value.tagIcons.isEmpty())

        viewModel.saveTag()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
        assertEquals(mapOf(COFFEE.id to "coffee_maker"), preferences.prefs.value.tagIcons)

        viewModel.openEdit(COFFEE.id)
        assertEquals("coffee_maker", viewModel.form().icon)
        viewModel.openIconPicker()
        viewModel.closeIconPicker()
        assertEquals("coffee_maker", viewModel.form().icon)
        viewModel.openIconPicker()
        viewModel.resetIcon()
        assertNull(viewModel.form().icon)
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals(emptyMap(), preferences.prefs.value.tagIcons)
    }

    @Test
    fun `a new tag keeps its picked icon under the id it gets`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openNew()
        viewModel.updateForm(viewModel.form().copy(name = "Milk tea"))
        viewModel.openIconPicker()
        viewModel.pickIcon("emoji_food_beverage")
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals(mapOf(81L to "emoji_food_beverage"), preferences.prefs.value.tagIcons)
    }

    @Test
    fun `renumbering or deleting a tag moves or removes its icon entry`() = runTest(dispatcher) {
        preferences.prefs.value =
            Preferences(modifiableTagIds = true, tagIcons = mapOf(COFFEE.id to "coffee", ELECTRICITY.id to "bolt"))
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.updateForm(viewModel.form().copy(idText = "112"))
        viewModel.saveTag()
        advanceUntilIdle()
        assertEquals(mapOf(COFFEE.id to "coffee", 112L to "bolt"), preferences.prefs.value.tagIcons)

        viewModel.openEdit(COFFEE.id)
        viewModel.askDeleteTag()
        viewModel.confirmDeleteTag()
        advanceUntilIdle()
        assertEquals(mapOf(112L to "bolt"), preferences.prefs.value.tagIcons)
    }

    @Test
    fun `renumbering a left-out tag keeps it left out of Momentum under its new id`() = runTest(dispatcher) {
        preferences.prefs.value =
            Preferences(
                modifiableTagIds = true,
                momentum = MomentumSettings(excludedTagIds = listOf(COFFEE.id, ELECTRICITY.id)),
            )
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.updateForm(viewModel.form().copy(idText = "112"))
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals(listOf(COFFEE.id, 112L), preferences.prefs.value.momentum.excludedTagIds)
    }

    @Test
    fun `deleting a left-out tag drops it, so a new tag that reuses its id is not left out`() = runTest(dispatcher) {
        preferences.prefs.value =
            Preferences(
                modifiableTagIds = true,
                momentum = MomentumSettings(excludedTagIds = listOf(COFFEE.id, ELECTRICITY.id)),
            )
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.askDeleteTag()
        viewModel.confirmDeleteTag()
        advanceUntilIdle()
        assertEquals(listOf(COFFEE.id), preferences.prefs.value.momentum.excludedTagIds)

        viewModel.openNew()
        viewModel.updateForm(viewModel.form().copy(name = "Solar", idText = ELECTRICITY.id.toString()))
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals(ELECTRICITY.id, tags.items.value.single { it.name == "Solar" }.id)
        assertEquals(listOf(COFFEE.id), preferences.prefs.value.momentum.excludedTagIds)
    }

    @Test
    fun `renumbering an impulse-prone tag keeps it chosen for Impulse under its new id`() = runTest(dispatcher) {
        preferences.prefs.value =
            Preferences(modifiableTagIds = true, impulse = ImpulseSettings(tagIds = listOf(COFFEE.id, ELECTRICITY.id)))
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.updateForm(viewModel.form().copy(idText = "112"))
        viewModel.saveTag()
        advanceUntilIdle()

        assertEquals(listOf(COFFEE.id, 112L), preferences.prefs.value.impulse.tagIds)
    }

    @Test
    fun `deleting an impulse-prone tag drops it, so a new tag that reuses its id is not chosen`() =
        runTest(dispatcher) {
            preferences.prefs.value =
                Preferences(
                    modifiableTagIds = true,
                    impulse = ImpulseSettings(tagIds = listOf(COFFEE.id, ELECTRICITY.id)),
                )
            val viewModel = started()
            viewModel.openEdit(ELECTRICITY.id)
            viewModel.askDeleteTag()
            viewModel.confirmDeleteTag()
            advanceUntilIdle()
            assertEquals(listOf(COFFEE.id), preferences.prefs.value.impulse.tagIds)

            viewModel.openNew()
            viewModel.updateForm(viewModel.form().copy(name = "Solar", idText = ELECTRICITY.id.toString()))
            viewModel.saveTag()
            advanceUntilIdle()

            assertEquals(ELECTRICITY.id, tags.items.value.single { it.name == "Solar" }.id)
            assertEquals(listOf(COFFEE.id), preferences.prefs.value.impulse.tagIds)
        }

    @Test
    fun `a refused Momentum write still drops the deleted tag from Impulse`() = runTest(dispatcher) {
        preferences.prefs.value =
            Preferences(
                momentum = MomentumSettings(excludedTagIds = listOf(ELECTRICITY.id)),
                impulse = ImpulseSettings(tagIds = listOf(COFFEE.id, ELECTRICITY.id)),
            )
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setMomentumSettings(settings: MomentumSettings): Unit =
                    throw DomainError.Storage(STORAGE_FAILURE)
            }
        val viewModel = TagsViewModel(SavedStateHandle(), tags, refusing)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.askDeleteTag()

        viewModel.events.test {
            viewModel.confirmDeleteTag()
            advanceUntilIdle()
            assertIs<TagsEvent.TagDeleted>(awaitItem())
            assertEquals(TagsEvent.SavedWithoutSettings(ErrorCode.StorageFailed), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(listOf(COFFEE.id), preferences.prefs.value.impulse.tagIds)
        assertEquals(listOf(ELECTRICITY.id), preferences.prefs.value.momentum.excludedTagIds)
    }

    @Test
    fun `deleting the last impulse-prone tag returns Impulse to the default names`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(impulse = ImpulseSettings(tagIds = listOf(ELECTRICITY.id)))
        val viewModel = started()
        viewModel.openEdit(ELECTRICITY.id)
        viewModel.askDeleteTag()
        viewModel.confirmDeleteTag()
        advanceUntilIdle()

        assertEquals(ImpulseSettings.DEFAULT, preferences.prefs.value.impulse)
    }

    private fun TagsViewModel.picker(): IconPickerState = assertIs<TagsDialog.IconPicker>(state.value.dialog).picker

    @Test
    fun `adding a category rejects blanks and duplicates ignoring case`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCategories()
        viewModel.startAddCategory()
        viewModel.saveCategoryName()
        assertEquals(CategoryNameError.Required, assertIs<TagsDialog.CategoryName>(viewModel.state.value.dialog).error)

        viewModel.updateCategoryName("food ")
        viewModel.saveCategoryName()
        assertEquals(CategoryNameError.Duplicate, assertIs<TagsDialog.CategoryName>(viewModel.state.value.dialog).error)

        viewModel.updateCategoryName(" Pets ")
        viewModel.saveCategoryName()
        advanceUntilIdle()
        assertEquals(TagsDialog.Categories, viewModel.state.value.dialog)
        assertEquals(PreferenceDefaults.categories + "Trips" + "Pets", preferences.categoryWrites.single())
        assertEquals(0, viewModel.state.value.categories.last().tagCount)
    }

    @Test
    fun `renaming a category moves its tags and keeps its place`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCategories()
        viewModel.startRenameCategory("Bills")
        viewModel.updateCategoryName("Utilities")
        viewModel.saveCategoryName()
        advanceUntilIdle()

        assertEquals(listOf("Bills" to "Utilities"), tags.renames)
        assertEquals("Utilities", preferences.categoryWrites.single()[1])
        assertEquals("Utilities" to listOf("Electricity", "Internet"), viewModel.state.value.layout()[1])
        assertEquals(TagsDialog.Categories, viewModel.state.value.dialog)
    }

    @Test
    fun `deleting a category moves its tags to Custom`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCategories()
        viewModel.askDeleteCategory("Trips")
        assertEquals(TagsDialog.ConfirmDeleteCategory("Trips", 1), viewModel.state.value.dialog)

        viewModel.confirmDeleteCategory()
        advanceUntilIdle()

        assertEquals(listOf("Trips" to "Custom"), tags.renames)
        assertEquals(PreferenceDefaults.categories, preferences.categoryWrites.single())
        assertEquals("Custom" to listOf("Travel"), viewModel.state.value.layout().last())
        assertEquals(TagsDialog.Categories, viewModel.state.value.dialog)
    }

    @Test
    fun `deleting an empty category only drops it from the list`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.askDeleteCategory("Health")
        viewModel.confirmDeleteCategory()
        advanceUntilIdle()

        assertTrue(tags.renames.isEmpty())
        assertFalse("Health" in preferences.categoryWrites.single())
    }
}
