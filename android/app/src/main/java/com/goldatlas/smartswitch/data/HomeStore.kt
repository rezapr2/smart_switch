package com.goldatlas.smartswitch.data

import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException

/**
 * Saves the [Home] in the app's own storage. Access passwords go in a file of their own, kept out of backups
 * (see res/xml/backup_rules.xml).
 */
class HomeStore(directory: File) {
    private val homeFile = AtomicFile(File(directory, "home.json"))
    private val secretsFile = AtomicFile(File(directory, SECRETS_FILE))
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    suspend fun load(): Pair<Home, Map<String, String>> = withContext(Dispatchers.IO) {
        val home = read(homeFile)?.let { runCatching { json.decodeFromString<Home>(it) }.getOrNull() } ?: Home()
        val secrets = read(secretsFile)
            ?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            .orEmpty()
        home to secrets
    }

    suspend fun save(home: Home) = withContext(Dispatchers.IO) { write(homeFile, json.encodeToString(home)) }

    suspend fun saveSecrets(secrets: Map<String, String>) =
        withContext(Dispatchers.IO) { write(secretsFile, json.encodeToString(secrets)) }

    private fun read(file: AtomicFile): String? = try {
        file.readFully().toString(Charsets.UTF_8)
    } catch (_: FileNotFoundException) {
        null
    }

    private fun write(file: AtomicFile, text: String) {
        val stream = file.startWrite()
        try {
            stream.write(text.toByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    companion object {
        const val SECRETS_FILE = "secrets.json"
    }
}
