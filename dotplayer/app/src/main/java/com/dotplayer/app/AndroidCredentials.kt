package com.dotplayer.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dotplayer.demo.SmbLogin
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private class AndroidSecrets(private val alias: String) {
    fun seal(scope: String, text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(scope.toByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun open(scope: String, encrypted: String): String {
        val ivBytes = 12
        val payload = Base64.decode(encrypted, Base64.NO_WRAP)
        if (payload.size <= ivBytes) throw GeneralSecurityException("Invalid encrypted credential")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, payload, 0, ivBytes))
        cipher.updateAAD(scope.toByteArray())
        return cipher.doFinal(payload, ivBytes, payload.size - ivBytes).toString(Charsets.UTF_8)
    }

    @Synchronized
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        if (!create) throw GeneralSecurityException("Credential key is unavailable")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
}

internal object SmbAccountEncryption {
    private val secrets = AndroidSecrets("dotplayer.smb-accounts.v1")

    fun encrypt(scope: String, login: SmbLogin) =
        secrets.seal(scope, JSONObject().put("account", login.account).put("password", login.password).toString())

    fun decrypt(scope: String, encoded: String): SmbLogin {
        val login = JSONObject(secrets.open(scope, encoded))
        return SmbLogin(login.getString("account"), login.getString("password"))
    }
}

internal object TmdbCredentials : DataMigration<Preferences> {
    private val secrets = AndroidSecrets("dotplayer.tmdb.v1")
    private val legacyDefault = stringPreferencesKey("tmdb-default-token")
    private val legacyOverride = stringPreferencesKey("tmdb-token-override")
    private val sealedDefault = stringPreferencesKey("tmdb-default-secure")
    private val sealedOverride = stringPreferencesKey("tmdb-override-secure")

    fun default(data: Preferences): String = token(data, sealedDefault, legacyDefault).orEmpty()
    fun override(data: Preferences): String? = token(data, sealedOverride, legacyOverride)

    fun writeDefault(data: MutablePreferences, token: String) {
        data[sealedDefault] = secrets.seal(sealedDefault.name, token)
        data.remove(legacyDefault)
        clearOverride(data)
    }

    fun writeOverride(data: MutablePreferences, token: String) {
        data[sealedOverride] = secrets.seal(sealedOverride.name, token)
        data.remove(legacyOverride)
    }

    fun clearOverride(data: MutablePreferences) {
        data.remove(sealedOverride)
        data.remove(legacyOverride)
    }

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData.contains(legacyDefault) || currentData.contains(legacyOverride)

    override suspend fun migrate(currentData: Preferences): Preferences = runCatching {
        currentData.toMutablePreferences().apply {
            for ((legacy, sealed) in listOf(legacyDefault to sealedDefault, legacyOverride to sealedOverride)) {
                this[legacy]?.let { if (!contains(sealed)) this[sealed] = secrets.seal(sealed.name, it) }
                remove(legacy)
            }
        }
    }.getOrDefault(currentData)

    override suspend fun cleanUp() = Unit

    private fun token(data: Preferences, sealed: Preferences.Key<String>, legacy: Preferences.Key<String>): String? {
        val encrypted = data[sealed] ?: return data[legacy]
        return runCatching { secrets.open(sealed.name, encrypted) }.getOrDefault("")
    }
}
