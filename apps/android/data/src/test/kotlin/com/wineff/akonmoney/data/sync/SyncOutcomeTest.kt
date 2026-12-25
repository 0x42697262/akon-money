package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.domain.error.ErrorCode
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncOutcomeTest {
    @Test
    fun `a transient failure is retried with backoff and one that needs the user stops`() {
        assertEquals(SyncOutcome.Retry, SyncOutcome.of(ErrorCode.SyncNetworkFailed))
        assertEquals(SyncOutcome.Retry, SyncOutcome.of(ErrorCode.SyncUnavailable(5)))
        assertEquals(SyncOutcome.Retry, SyncOutcome.of(ErrorCode.SyncRateLimited(5)))
        assertEquals(SyncOutcome.Retry, SyncOutcome.of(ErrorCode.SyncKeystoreFailed))
        assertEquals(SyncOutcome.Stop, SyncOutcome.of(ErrorCode.SyncDeviceRevoked))
        assertEquals(
            SyncOutcome.Stop,
            SyncOutcome.of(ErrorCode.SyncTamperSuspected(com.wineff.akonmoney.domain.error.SyncTamperCheck.Rollback)),
        )
        assertEquals(SyncOutcome.Stop, SyncOutcome.of(ErrorCode.SyncIdentityUnknown))
    }

    @Test
    fun `nothing to do is a success`() {
        assertEquals(SyncOutcome.Done, SyncOutcome.of(ErrorCode.SyncNotSignedIn))
        assertEquals(SyncOutcome.Done, SyncOutcome.of(ErrorCode.SyncNotConfigured))
    }
}
