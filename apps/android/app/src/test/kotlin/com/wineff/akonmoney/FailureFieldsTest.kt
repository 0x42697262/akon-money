package com.wineff.akonmoney

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HTTP_NOT_FOUND = 404

class FailureFieldsTest {
    @Test
    fun `a failed provisional refresh logs its kind and code but not its detail`() {
        val refused = DomainError.Network(
            "https://rates.invalid/secret",
            code = ErrorCode.RateServiceRefused(HTTP_NOT_FOUND),
        )

        assertEquals(mapOf("kind" to "Network", "code" to "rate_service_refused"), failureFields(refused))
    }

    @Test
    fun `a background failure that is not a DomainError logs only its kind`() {
        assertEquals(mapOf("kind" to "IllegalStateException"), failureFields(IllegalStateException("secret")))
    }
}
