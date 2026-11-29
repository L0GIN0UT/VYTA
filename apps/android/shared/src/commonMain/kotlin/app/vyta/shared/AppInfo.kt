package app.vyta.shared

object AppInfo {
    const val NAME: String = "VYTA"

    fun versionLabel(version: String): String = "$NAME v${version.trim()}"
}
