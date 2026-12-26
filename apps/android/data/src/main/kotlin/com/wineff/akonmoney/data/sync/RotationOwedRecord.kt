package com.wineff.akonmoney.data.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

internal class RotationOwedRecord(private val file: File?) {
    private val state: MutableStateFlow<Boolean> by lazy { MutableStateFlow(file?.exists() == true) }

    val owed: StateFlow<Boolean> get() = state

    fun mark() {
        file?.let { record ->
            record.parentFile?.mkdirs()
            record.writeBytes(ByteArray(0))
        }
        state.value = true
    }

    fun clear() {
        file?.delete()
        state.value = false
    }
}
