package com.notwearable.app.personal

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A small file of personal data. Kept in the app's no-backup folder, so Android's cloud backup
 * never takes it, and written in one piece, so a power cut leaves the old version or the new.
 */
class PrivateFile(private val file: File) {
    fun read(): String? = runCatching { file.readText() }.getOrNull()

    fun write(text: String) {
        val temporary = File(file.path + ".tmp")
        temporary.writeText(text)
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    fun delete() {
        file.delete()
        File(file.path + ".tmp").delete()
    }
}
