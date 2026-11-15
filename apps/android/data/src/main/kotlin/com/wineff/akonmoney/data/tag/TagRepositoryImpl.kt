package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ffi.NewTagInput
import kotlinx.coroutines.flow.Flow

internal class TagRepositoryImpl(private val runner: CoreRunner) : TagRepository {
    override fun tags(): Flow<List<Tag>> = runner.observe { store.listTags().map { it.toDomain() } }

    override fun mostUsed(limit: Int): Flow<List<Tag>> =
        runner.observe { store.mostUsedTags(limit.toLong()).map { it.toDomain() } }

    override suspend fun create(draft: TagDraft): Tag = runner.write { store.createTag(draft.toInput()).toDomain() }

    override suspend fun update(id: Long, draft: TagDraft): Tag =
        runner.write { store.updateTag(id, draft.toInput()).toDomain() }

    override suspend fun delete(id: Long) = runner.write { store.deleteTag(id) }
}

private fun TagDraft.toInput(): NewTagInput = NewTagInput(id, name, color, category, isTransfer)
