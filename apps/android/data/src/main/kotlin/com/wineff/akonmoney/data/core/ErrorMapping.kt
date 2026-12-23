package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.InternalException
import java.io.IOException

internal fun FfiException.toDomainError(): DomainError = when (this) {
    is FfiException.Validation -> DomainError.Validation(code.toDomain(), detail)
    is FfiException.NotFound -> DomainError.NotFound(detail, code.toDomain())
    is FfiException.Storage -> DomainError.Storage(detail, this, code.toDomain())
}

internal fun IOException.toDomainError(): DomainError = DomainError.Storage(javaClass.name, this, ErrorCode.FileFailed)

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
