package com.wineff.akonmoney.domain.error

sealed class DomainError(val code: ErrorCode, message: String?, cause: Throwable? = null) : Exception(message, cause) {
    class Validation(code: ErrorCode, override val message: String) : DomainError(code, message)

    class NotFound(detail: String? = null, code: ErrorCode = ErrorCode.NotFound) : DomainError(code, detail)

    open class Storage(
        override val message: String,
        cause: Throwable? = null,
        code: ErrorCode = ErrorCode.StorageFailed,
    ) : DomainError(code, message, cause)

    class StoredValueMalformed(message: String) : Storage(message, code = ErrorCode.StoredValueMalformed)

    class Network(
        override val message: String,
        cause: Throwable? = null,
        val transient: Boolean = false,
        code: ErrorCode = ErrorCode.RateServiceUnreachable,
    ) : DomainError(code, message, cause)
}
