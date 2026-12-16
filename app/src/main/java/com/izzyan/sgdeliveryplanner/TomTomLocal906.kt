package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.time.YearMonth
import java.time.ZoneOffset
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class TomTomLocal906(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("tomtom_traffic_testing_906",Context.MODE_PRIVATE)
    private val alias = "sgdelivery.tomtom.testing.906"
    private fun secret(create: Boolean): SecretKey? {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val previous = keystore.getKey(alias,null) as? SecretKey
        if (previous != null || !create) return previous
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    fun readKey(): String = runCatching {
        val iv = Base64.decode(prefs.getString("encrypted_iv","").orEmpty(),Base64.NO_WRAP)
        val data = Base64.decode(prefs.getString("encrypted_key","").orEmpty(),Base64.NO_WRAP)
        if (iv.size != 12 || data.isEmpty()) return@runCatching ""
        val key = secret(false) ?: return@runCatching ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,iv))
        c.doFinal(data).toString(Charsets.UTF_8)
    }.getOrDefault("")
    fun saveKey(key: String): Boolean = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,requireNotNull(secret(true)))
        prefs.edit().putString("encrypted_iv",Base64.encodeToString(c.iv,Base64.NO_WRAP))
            .putString("encrypted_key",Base64.encodeToString(c.doFinal(key.toByteArray()),Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
    fun forgetKey() { prefs.edit().remove("encrypted_iv").remove("encrypted_key").apply() }
    fun reserve(): Boolean = synchronized(quotaLock) {
        val month = YearMonth.now(ZoneOffset.UTC).toString()
        val previous = prefs.getString("quota_month","").orEmpty()
        val next = tomTomQuota906(previous,prefs.getInt("quota_count",0),month) ?: return@synchronized false
        prefs.edit().putString("quota_month",maxOf(month,previous)).putInt("quota_count",next).commit()
    }
    companion object { private val quotaLock = Any() }
}
