package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncRepository
import java.io.Serializable

enum class FirstSyncDirection { Upload, Download }

@Immutable
sealed interface Arrival : Serializable {
    data object Created : Arrival

    data class Joined(val backupFileName: String?) : Arrival

    data class Rejoined(val kept: Long, val replaced: Long, val clamped: Long) : Arrival

    data object CompletedEmptyAccount : Arrival

    data class Recovered(val then: Arrival?) : Arrival
}

@Immutable
sealed interface FirstSync {
    val direction: FirstSyncDirection
    val arrival: Arrival

    data class Running(override val direction: FirstSyncDirection, override val arrival: Arrival) : FirstSync

    data class Done(
        override val direction: FirstSyncDirection,
        override val arrival: Arrival,
        val pulled: Long,
        val pushed: Long,
    ) : FirstSync

    data class Failed(override val direction: FirstSyncDirection, override val arrival: Arrival, val code: ErrorCode) :
        FirstSync
}

suspend fun SyncRepository.firstSync(running: FirstSync.Running): FirstSync {
    val result =
        try {
            syncNow()
        } catch (failure: DomainError) {
            SyncActivity.Failed(failure.code)
        }
    return when (result) {
        is SyncActivity.Done -> FirstSync.Done(running.direction, running.arrival, result.pulled, result.pushed)
        is SyncActivity.Failed -> FirstSync.Failed(running.direction, running.arrival, result.code)
        SyncActivity.Idle, SyncActivity.Running -> FirstSync.Done(running.direction, running.arrival, 0, 0)
    }
}

fun SignInResult.arrival(): Arrival = when (this) {
    is SignInResult.Joined -> Arrival.Joined(backupFileName)
    is SignInResult.Rejoined -> Arrival.Rejoined(kept, replaced, clamped)
    is SignInResult.CompletedEmptyAccount -> Arrival.CompletedEmptyAccount
}
