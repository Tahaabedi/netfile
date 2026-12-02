package com.netfile.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.net.Uri

class FtpServerService : Service() {
    private var server: LocalFtpServer? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            server?.stop()
            server = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val port = intent?.getIntExtra(EXTRA_PORT, 2121) ?: 2121
        val user = intent?.getStringExtra(EXTRA_USER) ?: "abedinet"
        val pass = intent?.getStringExtra(EXTRA_PASS) ?: ""
        val names = intent?.getStringArrayListExtra(EXTRA_NAMES) ?: arrayListOf()
        val uris = intent?.getStringArrayListExtra(EXTRA_URIS) ?: arrayListOf()
        val roots = names.zip(uris).map { it.first to Uri.parse(it.second) }
        if (roots.isEmpty()) { stopSelf(); return START_NOT_STICKY }
        createChannel()
        val notification: Notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
                .setContentTitle("abediNet FTP Server")
                .setContentText("سرور FTP فعال است • پورت $port")
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("abediNet FTP Server").setContentText("FTP فعال است").setSmallIcon(android.R.drawable.stat_sys_upload_done).build()
        }
        startForeground(41, notification)
        server?.stop()
        server = LocalFtpServer(applicationContext, port, user, pass, roots).also { it.start() }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "FTP Server", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onDestroy() { server?.stop(); server = null; super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.netfile.app.FTP_START"
        const val ACTION_STOP = "com.netfile.app.FTP_STOP"
        const val EXTRA_PORT = "port"
        const val EXTRA_USER = "username"
        const val EXTRA_PASS = "password"
        const val EXTRA_NAMES = "root_names"
        const val EXTRA_URIS = "root_uris"
        private const val CHANNEL = "abedinet_ftp_server"
    }
}
