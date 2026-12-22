package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.InternalException
import java.io.IOException

internal fun FfiException.toDomainError(): DomainError = when (this) {
    is FfiException.Validation -> DomainError.Validation(detail)
    is FfiException.NotFound -> DomainError.NotFound(detail)
    is FfiException.Storage -> DomainError.Storage(detail, this)
}

internal fun IOException.toDomainError(): DomainError = DomainError.Storage(message ?: javaClass.name, this)

internal fun InternalException.toDomainError(): DomainError = DomainError.Storage(DataMessages.STORE_FAILED, this)

internal inline fun <T> mappingErrors(block: () -> T): T = try {
    mappingFailures(block)
} catch (error: InternalException) {
    throw error.toDomainError()
}

internal inline fun <T> mappingFailures(block: () -> T): T = try {
    block()
} catch (error: FfiException) {
    throw error.toDomainError()
} catch (error: IOException) {
    throw error.toDomainError()
}
