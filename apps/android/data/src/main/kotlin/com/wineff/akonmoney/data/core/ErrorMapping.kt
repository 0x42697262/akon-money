package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.ffi.FfiException
import java.io.IOException

internal fun FfiException.toDomainError(): DomainError = when (this) {
    is FfiException.Validation -> DomainError.Validation(detail)
    is FfiException.NotFound -> DomainError.NotFound(detail)
    is FfiException.Storage -> DomainError.Storage(detail, this)
}

internal fun IOException.toDomainError(): DomainError = DomainError.Storage(message ?: javaClass.name, this)

internal inline fun <T> mappingErrors(block: () -> T): T = try {
    block()
} catch (error: FfiException) {
    throw error.toDomainError()
} catch (error: IOException) {
    throw error.toDomainError()
}
