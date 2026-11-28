package app.vyta.shared.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private const val KEYSET_NAME = "vyta_auth_keyset"
private const val KEYSET_PREFS = "vyta_auth_keyset_prefs"
private const val MASTER_KEY_ALIAS = "vyta_auth_master_key"
private const val MASTER_KEY_URI = "android-keystore://$MASTER_KEY_ALIAS"
private const val DATASTORE_NAME = "vyta_auth_session"
private val ASSOCIATED_DATA = "vyta.session.v1".encodeToByteArray()

/**
 * Session blob = JSON encrypted with Tink AES-256-GCM, stored base64 in Jetpack DataStore.
 * The Tink keyset is wrapped by an Android Keystore master key, so the plaintext session never touches disk.
 * An undecryptable blob (e.g. keystore reset after restore) is treated as signed out.
 */
@OptIn(ExperimentalEncodingApi::class)
class EncryptedDataStoreTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val aead: Aead,
) : TokenStore {
    private val key = stringPreferencesKey("session")

    override suspend fun save(session: StoredSession) {
        val plain = AuthJson.encodeToString(StoredSession.serializer(), session).encodeToByteArray()
        val blob = Base64.encode(aead.encrypt(plain, ASSOCIATED_DATA))
        dataStore.edit { it[key] = blob }
    }

    /** Never throws: unreadable storage or an undecryptable blob means "no session" and the blob is dropped. */
    @Suppress("TooGenericExceptionCaught")
    override suspend fun load(): StoredSession? =
        try {
            val blob = dataStore.data.first()[key]
            blob?.let {
                val plain = aead.decrypt(Base64.decode(it), ASSOCIATED_DATA)
                AuthJson.decodeFromString(StoredSession.serializer(), plain.decodeToString())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            runCatching { clear() }
            null
        }

    override suspend fun clear() {
        dataStore.edit { it.remove(key) }
    }
}

/**
 * Builds the AEAD; on failure runs [reset] (wipe keyset, master key, stored blob) and retries exactly once.
 * Returns null if it still fails, so callers can fall back to a non-persistent store.
 */
@Suppress("TooGenericExceptionCaught")
internal fun provisionAead(build: () -> Aead, reset: () -> Unit): Aead? =
    try {
        build()
    } catch (ignoredFirst: Exception) {
        runCatching(reset)
        try {
            build()
        } catch (ignoredAgain: Exception) {
            null
        }
    }

/**
 * Master key URI is always set (minSdk 26 supports Keystore), so Tink never stores the keyset in cleartext:
 * if the Keystore is unusable, build() throws and we end up in the in-memory fallback instead.
 */
private fun buildKeystoreAead(context: Context): Aead {
    AeadConfig.register()
    val handle =
        AndroidKeysetManager
            .Builder()
            .withSharedPref(context, KEYSET_NAME, KEYSET_PREFS)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
    return handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
}

private fun resetKeyMaterial(context: Context) {
    context.deleteSharedPreferences(KEYSET_PREFS)
    runCatching {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(MASTER_KEY_ALIAS)
    }
    context.preferencesDataStoreFile(DATASTORE_NAME).delete()
}

/** Never throws; without usable secure storage the user simply stays signed out (in-memory store). */
fun createAndroidTokenStore(context: Context, ioDispatcher: CoroutineDispatcher = Dispatchers.IO): TokenStore {
    val aead =
        provisionAead(build = { buildKeystoreAead(context) }, reset = { resetKeyMaterial(context) })
            ?: return InMemoryTokenStore()
    val dataStore =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(SupervisorJob() + ioDispatcher),
            produceFile = { context.preferencesDataStoreFile(DATASTORE_NAME) },
        )
    return EncryptedDataStoreTokenStore(dataStore, aead)
}
