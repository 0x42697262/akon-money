package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ffi.NewTagInput
import com.wineff.akonmoney.ffi.SuggestSourceInput
import kotlinx.coroutines.flow.Flow

internal class TagRepositoryImpl(private val runner: CoreRunner) : TagRepository {
    private val usualWindow: Int by lazy { runner.onSession { core.payeeUsualWindow() } }

    override fun tags(): Flow<List<Tag>> = runner.observe { store.listTags().map { it.toDomain() } }

    override fun mostUsed(limit: Int): Flow<List<Tag>> =
        runner.observe { store.mostUsedTags(limit.toLong()).map { it.toDomain() } }

    override fun usage(): Flow<Map<Long, Long>> = runner.observe { store.tagUsage().associate { it.tagId to it.uses } }

    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = runner.call {
        store.suggestTags(
            listOf(query.toInput(SuggestSourceInput.EDITOR)),
            null,
            zoneId(),
            limit.coerceAtLeast(0).toUInt(),
            payeeTagMode(),
        ).firstOrNull()
            .orEmpty()
            .mapNotNull { it.toDomain() }
    }

    override fun payeeUsualWindow(): Int = usualWindow

    override suspend fun renameCategory(from: String, to: String): Int =
        runner.write { store.renameCategory(from, to).toInt() }

    override suspend fun create(draft: TagDraft): Tag = runner.write { store.createTag(draft.toInput()).toDomain() }

    override suspend fun update(id: Long, draft: TagDraft): Tag =
        runner.write { store.updateTag(id, draft.toInput()).toDomain() }

    override suspend fun delete(id: Long) = runner.write { store.deleteTag(id) }
}

private fun TagDraft.toInput(): NewTagInput = NewTagInput(id, name, color, category, isTransfer)
