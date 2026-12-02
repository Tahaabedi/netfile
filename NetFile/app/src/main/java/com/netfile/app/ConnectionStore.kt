package com.netfile.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedConnection(
    val id:String, val name:String, val protocol:String, val host:String,
    val port:Int, val share:String="", val username:String="", val password:String="",
    val domain:String="", val remotePath:String="/"
)

class ConnectionStore(context:Context) {
    private val prefs=context.getSharedPreferences("abedinet_connections",Context.MODE_PRIVATE)
    private val alias="abedinet_storage_key"
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(alias,null) as? SecretKey)?.let{return it}
        val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }
    fun load():List<SavedConnection> = try {
        val raw=prefs.getString("data",null)?:return emptyList()
        val packed=Base64.decode(raw,Base64.DEFAULT)
        val iv=packed.copyOfRange(0,12); val encrypted=packed.copyOfRange(12,packed.size)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,iv))
        val arr=JSONArray(String(cipher.doFinal(encrypted),Charsets.UTF_8))
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { o ->
            SavedConnection(o.getString("id"),o.getString("name"),o.getString("protocol"),o.getString("host"),
                o.getInt("port"),o.optString("share"),o.optString("username"),o.optString("password"),
                o.optString("domain"),o.optString("remotePath","/"))
        } }
    } catch(_:Exception){ emptyList() }
    fun save(items:List<SavedConnection>) {
        val arr=JSONArray()
        items.forEach { c -> arr.put(JSONObject().apply {
            put("id",c.id);put("name",c.name);put("protocol",c.protocol);put("host",c.host);put("port",c.port)
            put("share",c.share);put("username",c.username);put("password",c.password);put("domain",c.domain);put("remotePath",c.remotePath)
        }) }
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val packed=cipher.iv+cipher.doFinal(arr.toString().toByteArray(Charsets.UTF_8))
        prefs.edit().putString("data",Base64.encodeToString(packed,Base64.NO_WRAP)).apply()
    }
}
