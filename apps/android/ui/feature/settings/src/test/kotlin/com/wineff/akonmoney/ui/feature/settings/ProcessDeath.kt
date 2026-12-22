package com.wineff.akonmoney.ui.feature.settings

import androidx.lifecycle.SavedStateHandle
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

fun SavedStateHandle.afterProcessDeath(): SavedStateHandle =
    SavedStateHandle(keys().associateWith { key -> roundTrip(get<Any?>(key)) })

private fun roundTrip(value: Any?): Any? {
    val bytes = ByteArrayOutputStream().also { out -> ObjectOutputStream(out).use { it.writeObject(value) } }
    return ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() }
}
