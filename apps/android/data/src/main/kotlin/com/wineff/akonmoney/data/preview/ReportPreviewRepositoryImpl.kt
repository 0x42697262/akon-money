package com.wineff.akonmoney.data.preview

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.projection.savedProjection
import com.wineff.akonmoney.data.unusual.unusualSpending
import com.wineff.akonmoney.domain.report.ReportPreviews
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import kotlinx.coroutines.flow.Flow

internal class ReportPreviewRepositoryImpl(private val runner: CoreRunner) : ReportPreviewRepository {
    override fun previews(): Flow<ReportPreviews> = runner.observe {
        val saved = savedProjection()
        ReportPreviews(projection = saved.data, unusual = unusualSpending(saved.out))
    }
}
