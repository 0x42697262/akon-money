package com.wineff.akonmoney.data.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

internal class RotationOwedRecord(private val file: File?) {
    private val version = MutableStateFlow(0)
    private var loaded = false
    private var owedAt: Long? = null

    val changes: StateFlow<Int> = version.asStateFlow()

    @Synchronized
    fun owedAtEpoch(): Long? {
        if (!loaded) {
            owedAt =
                file?.takeIf {
                    it.exists()
                }?.let { record -> record.readText().trim().toLongOrNull() ?: Long.MAX_VALUE }
            loaded = true
        }
        return owedAt
    }

    @Synchronized
    fun mark(keyEpoch: Long): Boolean {
        val earlier = owedAtEpoch()
        file?.let { record ->
            record.parentFile?.mkdirs()
            record.writeText(keyEpoch.toString())
        }
        owedAt = keyEpoch
        loaded = true
        version.value += 1
        return earlier == null || earlier < keyEpoch
    }

    @Synchronized
    fun clear() {
        file?.delete()
        owedAt = null
        loaded = true
        version.value += 1
    }
}
