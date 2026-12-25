package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.backup.DocumentStreams
import com.wineff.akonmoney.domain.model.FileLocation
import java.io.File
import java.io.OutputStream

internal class AutomaticBackupFiles(private val directory: File, private val streams: DocumentStreams) {
    fun copy(fileName: String, target: FileLocation): Long {
        val source = File(directory, fileName)
        return source.inputStream().use { input -> open(target).use { output -> input.copyTo(output) } }
    }

    private fun open(target: FileLocation): OutputStream = when (target) {
        is FileLocation.Path -> File(target.path).outputStream()
        is FileLocation.Document -> streams.openOutput(target.uri)
    }
}
