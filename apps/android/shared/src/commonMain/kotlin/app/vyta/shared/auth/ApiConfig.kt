package app.vyta.shared.auth

/** Base URL of the backend, e.g. `https://api.example.com`. Supplied by the app, never hardcoded in shared. */
data class ApiConfig(
    val baseUrl: String,
) {
    fun url(path: String): String = baseUrl.trimEnd('/') + path
}
