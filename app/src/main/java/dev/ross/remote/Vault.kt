package dev.ross.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Vault(context: Context) : Store {
    private val data = context.getSharedPreferences("remote", Context.MODE_PRIVATE)
    override var profiles: Profiles
        get() = Profiles.decode(data.getString("profiles", "").orEmpty())
        set(value) {
            data.edit { putString("profiles", value.encode()) }
        }

    private val key: SecretKey by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("remote-token", null) as? SecretKey)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            "remote-token",
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setKeySize(256)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    }

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    private fun binding(tv: Tv) = (tv.id + "|" + tv.pin).toByteArray()

    override suspend fun token(tv: Tv): String? =
        withContext(Dispatchers.IO) {
            if (tv.plain || tv.pin.isEmpty()) return@withContext null
            val raw = data.getString("t." + tv.id, null) ?: return@withContext null
            val bytes = Base64.getDecoder().decode(raw)
            cipher().run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
                updateAAD(binding(tv))
                String(doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
            }
        }

    override suspend fun saveToken(tv: Tv, token: String?) =
        withContext(Dispatchers.IO) {
            val slot = "t." + tv.id
            // Pairing must not report success while the key or earlier profile
            // writes are still queued. Only wait on the IO dispatcher.
            val editor = data.edit()
            if (token == null) editor.remove(slot)
            else {
                require(!tv.plain && tv.pin.isNotEmpty())
                val encrypted =
                    cipher().run {
                        init(Cipher.ENCRYPT_MODE, key)
                        updateAAD(binding(tv))
                        Base64.getEncoder().encodeToString(iv + doFinal(token.toByteArray()))
                    }
                editor.putString(slot, encrypted)
            }
            check(editor.commit()) { "Pairing storage unavailable" }
        }
}
