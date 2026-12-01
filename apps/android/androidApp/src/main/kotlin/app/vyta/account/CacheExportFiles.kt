package app.vyta.account

import app.vyta.shared.account.ExportFiles
import java.io.File

/** Where exported files are written for the share sheet (`cacheDir/exports`, served by the FileProvider). */
class CacheExportFiles(
    cacheDir: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : ExportFiles {
    val directory: File = File(cacheDir, DIRECTORY)

    override fun clearAll() {
        directory.listFiles()?.forEach { it.delete() }
    }

    override fun clearOlderThan(maxAgeMillis: Long) {
        val limit = nowMillis() - maxAgeMillis
        directory.listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
    }

    companion object {
        const val DIRECTORY = "exports"
    }
}
