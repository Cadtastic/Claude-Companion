package dev.companion.data.android

import android.content.res.AssetManager
import dev.companion.data.config.ConfigSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Reads the repo defaults (the JSON files in `config/`) that the app module
 * packages as assets.
 */
class AssetConfigSource(
    private val assets: AssetManager,
) : ConfigSource {
    override suspend fun read(fileName: String): String? =
        withContext(Dispatchers.IO) {
            try {
                assets.open(fileName).bufferedReader().use { it.readText() }
            } catch (_: FileNotFoundException) {
                null
            }
        }
}
