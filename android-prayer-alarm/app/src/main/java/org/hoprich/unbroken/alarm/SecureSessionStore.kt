package org.hoprich.unbroken.alarm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

internal class SecureSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("native_auth", Context.MODE_PRIVATE)
    private val alias = "uf_native_auth_v1"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun existingKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(alias,null) as? SecretKey ?: error("Session key unavailable")
    }
    @Synchronized fun save(s: JSONObject) {
        check(!prefs.getBoolean("signed_out",false))
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key())
        val data = c.doFinal(s.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("session",Base64.encodeToString(c.iv,Base64.NO_WRAP)+":"+Base64.encodeToString(data,Base64.NO_WRAP)).commit())
    }
    @Synchronized fun load(): JSONObject? {
        if (prefs.getBoolean("signed_out",false)) return null
        val raw = prefs.getString("session",null) ?: return null
        val parts = raw.split(":"); require(parts.size == 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,existingKey(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
        return JSONObject(String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8))
    }
    // Independent cryptographic invalidation if preference persistence fails.
    @Synchronized fun clear() {
        val marker = runCatching { prefs.edit().clear().putBoolean("signed_out",true).commit() }.getOrDefault(false)
        val destroyed = runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks.deleteEntry(alias)
            !ks.containsAlias(alias)
        }.getOrDefault(false)
        check(marker || destroyed) { "Durable session invalidation failed" }
    }
    @Synchronized fun beginLogin() { check(prefs.edit().clear().commit()) }
}
