package app.vyta.shared.auth

import kotlinx.coroutines.flow.MutableStateFlow

/** Non-persistent store: used in tests and as the safe fallback when secure storage cannot be provisioned. */
class InMemoryTokenStore(
    initial: StoredSession? = null,
) : TokenStore {
    private val state = MutableStateFlow(initial)
    val session: StoredSession? get() = state.value

    override suspend fun save(session: StoredSession) {
        state.value = session
    }

    override suspend fun load(): StoredSession? = state.value

    override suspend fun clear() {
        state.value = null
    }
}
