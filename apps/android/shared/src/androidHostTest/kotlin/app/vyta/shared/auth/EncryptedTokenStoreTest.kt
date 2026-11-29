package app.vyta.shared.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Covers encryption + persistence logic with a plain Tink keyset. The Android Keystore master key wrapping
 * (AndroidKeysetManager) needs a real device/emulator and is covered by a future instrumented test.
 */
class EncryptedTokenStoreTest {
    private lateinit var aead: Aead

    @BeforeTest
    fun setUp() {
        AeadConfig.register()
        aead =
            KeysetHandle
                .generateNew(KeyTemplates.get("AES256_GCM"))
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    /** In-memory DataStore: the file-backed one cannot rewrite its file on Windows hosts (rename over existing). */
    private class FakePrefsDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(state.value)
            state.value = next
            return next
        }
    }

    private val dataStore = FakePrefsDataStore()

    private fun newStore(aead: Aead = this.aead) = EncryptedDataStoreTokenStore(dataStore, aead)

    private val session = StoredSession("access-secret-123", 42L, "refresh-secret-456", User("u", "a@b.ru", "user"))

    @Test
    fun roundTripsAndIsEncryptedOnDisk() =
        runTest {
            val store = newStore()
            store.save(session)
            assertEquals(session, store.load())
            val raw =
                dataStore.data
                    .first()
                    .asMap()
                    .values
                    .joinToString()
            assertFalse("access-secret-123" in raw)
            assertFalse("refresh-secret-456" in raw)
            assertTrue(raw.isNotEmpty())
        }

    @Test
    fun clearRemovesSession() =
        runTest {
            val store = newStore()
            store.save(session)
            store.clear()
            assertNull(store.load())
        }

    @Test
    fun undecryptableBlobYieldsNullAndIsDropped() =
        runTest {
            newStore().save(session)
            AeadConfig.register()
            val otherKey =
                KeysetHandle
                    .generateNew(KeyTemplates.get("AES256_GCM"))
                    .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            val store = newStore(otherKey)
            assertNull(store.load())
            assertNull(newStore().load())
        }

    private class ThrowingDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("corrupt") }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("corrupt")
    }

    private object NoApi : AuthApi {
        override suspend fun registerStart(request: RegisterStartRequest) = error("unused")

        override suspend fun registerVerify(request: VerifyCodeRequest) = error("unused")

        override suspend fun registerComplete(request: RegisterCompleteRequest) = error("unused")

        override suspend fun passwordForgot(request: ForgotPasswordRequest) = error("unused")

        override suspend fun passwordVerify(request: VerifyCodeRequest) = error("unused")

        override suspend fun passwordReset(request: ResetPasswordRequest) = error("unused")

        override suspend fun login(request: LoginRequest) = error("unused")

        override suspend fun refresh(refreshToken: String) = error("unused")

        override suspend fun logout(refreshToken: String) = error("unused")

        override suspend fun me() = error("unused")
    }

    @Test
    fun loadNeverThrowsAndRestoreYieldsSignedOut() =
        runTest {
            val store = EncryptedDataStoreTokenStore(ThrowingDataStore(), aead)
            assertNull(store.load())
            val manager = SessionManager(NoApi, store)
            manager.restore()
            assertEquals(SessionState.SignedOut, manager.state.value)
        }

    @Test
    fun provisionRebuildsOnceAfterReset() {
        var builds = 0
        var resets = 0
        val result =
            provisionAead(
                build = { if (builds++ == 0) throw GeneralSecurityException("bad keyset") else aead },
                reset = { resets++ },
            )
        assertEquals(aead, result)
        assertEquals(1, resets)
        assertEquals(2, builds)
    }

    @Test
    fun provisionReturnsNullWhenStillFailing() {
        var resets = 0
        val result = provisionAead(build = { throw GeneralSecurityException("keystore gone") }, reset = { resets++ })
        assertNull(result)
        assertEquals(1, resets)
    }

    @Test
    fun provisionDoesNotResetWhenHealthy() {
        var resets = 0
        assertEquals(aead, provisionAead(build = { aead }, reset = { resets++ }))
        assertEquals(0, resets)
    }
}
