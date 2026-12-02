package com.netfile.app

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

object NetworkDiscovery {
    suspend fun findSmbHosts(context:Context):List<String> = withContext(Dispatchers.IO) {
        val wifi=context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ip=wifi.dhcpInfo?.ipAddress ?: 0
        if(ip==0) return@withContext emptyList()
        val prefix=(ip and 255).toString()+"."+((ip shr 8) and 255)+"."+((ip shr 16) and 255)+"."
        coroutineScope {
            (1..254).map { last -> async(Dispatchers.IO) {
                val host=prefix+last
                try { Socket().use { it.connect(InetSocketAddress(host,445),350) };host }
                catch(_:Exception){null}
            } }.awaitAll().filterNotNull()
        }
    }
}
