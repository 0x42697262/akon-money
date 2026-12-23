package com.wineff.akonmoney.domain.error

sealed class DomainError(message: String?, cause: Throwable? = null) : Exception(message, cause) {
    class Validation(override val message: String) : DomainError(message)

    class NotFound(detail: String? = null) : DomainError(detail)

    open class Storage(override val message: String, cause: Throwable? = null) : DomainError(message, cause)

    class StoredValueMalformed(message: String) : Storage(message)

    class Network(override val message: String, cause: Throwable? = null, val transient: Boolean = false) :
        DomainError(message, cause)
}
