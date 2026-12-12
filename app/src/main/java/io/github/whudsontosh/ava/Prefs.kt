package io.github.whudsontosh.ava

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Settings, and the keys to your PC and Pi. Keys are encrypted with a key kept in Android's keystore, so they can't
 * be read from a backup or another app.
 */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ava", Context.MODE_PRIVATE)

    /** The PC's address, e.g. https://msi.tail1234.ts.net (no trailing slash). */
    var base: String
        get() = sp.getString("base", "") ?: ""
        set(v) = sp.edit().putString("base", v.trimEnd('/')).apply()
    var token: String
        get() = secret("token")
        set(v) = setSecret("token", v)
    var pcName: String
        get() = sp.getString("pc", "") ?: ""
        set(v) = sp.edit().putString("pc", v).apply()
    val paired get() = base.isNotEmpty() && token.isNotEmpty()

    /** The Pi's own public address and this device's key for it (notes straight to the Pi, with the PC off). */
    var piUrl: String
        get() = sp.getString("piUrl", "") ?: ""
        set(v) = sp.edit().putString("piUrl", v.trimEnd('/')).apply()
    var piToken: String
        get() = secret("piToken")
        set(v) = setSecret("piToken", v)
    var piName: String
        get() = sp.getString("piName", "") ?: ""
        set(v) = sp.edit().putString("piName", v).apply()
    val piDirect get() = piUrl.isNotEmpty() && piToken.isNotEmpty()
    fun forgetPi() { piUrl = ""; piToken = ""; piName = "" }

    var penSeen: Boolean
        get() = sp.getBoolean("penSeen", false)
        set(v) = sp.edit().putBoolean("penSeen", v).apply()
    /** Draw with a finger too (off once a pen has been used, unless switched on). */
    var fingerDraw: Boolean
        get() = if (sp.contains("fingerDraw")) sp.getBoolean("fingerDraw", true) else !penSeen
        set(v) = sp.edit().putBoolean("fingerDraw", v).apply()
    var speakNotes: Boolean
        get() = sp.getBoolean("speakNotes", false)
        set(v) = sp.edit().putBoolean("speakNotes", v).apply()
    var stayConnected: Boolean
        get() = sp.getBoolean("live", false)
        set(v) = sp.edit().putBoolean("live", v).apply()
    /** The newest notification already shown. */
    var noticeSeq: Long
        get() = sp.getLong("noticeSeq", 0)
        set(v) = sp.edit().putLong("noticeSeq", v).apply()

    fun unpair() { base = ""; token = ""; pcName = ""; noticeSeq = 0 }

    // ---- encryption --------------------------------------------------------------------------------------------
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun setSecret(name: String, value: String) {
        if (value.isEmpty()) { sp.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(value.toByteArray())
        sp.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    private fun secret(name: String): String {
        val s = sp.getString(name, null) ?: return ""
        return try {
            val raw = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12))
        } catch (e: Exception) { "" }
    }

    private companion object { const val ALIAS = "ava-secrets" }
}
