package com.example.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.crypto.E2eeCryptoManager
import com.example.model.ServerStatus
import com.example.model.TransferLogEntry
import com.example.network.NetworkUtils
import com.example.storage.SharedFolderStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object ServerRuntimeHub {
    private val _status = MutableStateFlow(ServerStatus())
    val status: StateFlow<ServerStatus> = _status.asStateFlow()

    private val _transferLogs = MutableStateFlow<List<TransferLogEntry>>(emptyList())
    val transferLogs: StateFlow<List<TransferLogEntry>> = _transferLogs.asStateFlow()

    private var activeServer: LocalHttpServer? = null

    fun attachServer(server: LocalHttpServer?) {
        activeServer = server
    }

    fun updateStatus(transform: (ServerStatus) -> ServerStatus) {
        _status.update(transform)
    }

    fun updateLiveConfig(
        pin: String,
        folderUri: String?,
        folderName: String,
        e2eeEnabled: Boolean,
        invalidateSessions: Boolean = false
    ) {
        activeServer?.updateConfig(pin, folderUri, folderName, e2eeEnabled, invalidateSessions)
        _status.update {
            it.copy(
                pin = pin,
                activeFolderName = folderName,
                e2eeEnabled = e2eeEnabled,
                keyFingerprint = computePinFingerprint(pin)
            )
        }
    }

    fun addTransferLog(entry: TransferLogEntry) {
        _transferLogs.update { list -> (listOf(entry) + list).take(100) }
    }

    fun clearLogs() {
        _transferLogs.value = emptyList()
    }

    fun computePinFingerprint(pin: String): String {
        val key = E2eeCryptoManager.deriveAesKey(pin, "VenuShareFP".toByteArray())
        return E2eeCryptoManager.keyFingerprint(key)
    }
}

class ShareServerService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_SERVER"
        const val ACTION_STOP = "com.example.action.STOP_SERVER"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_PIN = "extra_pin"
        const val EXTRA_FOLDER_URI = "extra_folder_uri"
        const val EXTRA_FOLDER_NAME = "extra_folder_name"
        const val EXTRA_E2EE = "extra_e2ee"

        private const val CHANNEL_ID = "venushare_server_channel"
        private const val NOTIFICATION_ID = 4405
    }

    private var httpServer: LocalHttpServer? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServerAndSelf()
            }
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, 8080)
                val pin = intent.getStringExtra(EXTRA_PIN) ?: "1234"
                val folderUri = intent.getStringExtra(EXTRA_FOLDER_URI)
                val folderName = intent.getStringExtra(EXTRA_FOLDER_NAME) ?: "Shared Folder"
                val e2ee = intent.getBooleanExtra(EXTRA_E2EE, true)
                startServer(port, pin, folderUri, folderName, e2ee)
            }
            else -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startServer(
        port: Int,
        pin: String,
        folderUri: String?,
        folderName: String,
        e2ee: Boolean
    ) {
        val ip = NetworkUtils.getLocalIpAddress(this)
        val notification = buildNotification(ip, port, pin, folderName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireWifiLock()

        try {
            httpServer?.stop()
            val storage = SharedFolderStorage(applicationContext)
            val server = LocalHttpServer(
                context = applicationContext,
                storage = storage,
                onSessionCountChanged = { count ->
                    ServerRuntimeHub.updateStatus { it.copy(activeSessions = count) }
                },
                onTransferLogged = { entry ->
                    ServerRuntimeHub.addTransferLog(entry)
                }
            )
            server.updateConfig(pin, folderUri, folderName, e2ee)
            server.start(port)
            httpServer = server
            ServerRuntimeHub.attachServer(server)

            ServerRuntimeHub.updateStatus {
                it.copy(
                    isRunning = true,
                    ipAddress = ip,
                    port = port,
                    pin = pin,
                    activeFolderName = folderName,
                    e2eeEnabled = e2ee,
                    keyFingerprint = ServerRuntimeHub.computePinFingerprint(pin),
                    lastError = null
                )
            }
            registerMdnsService(port)
        } catch (e: Throwable) {
            releaseWifiLock()
            ServerRuntimeHub.updateStatus {
                it.copy(
                    isRunning = false,
                    lastError = e.message ?: "Failed to bind port $port"
                )
            }
            stopSelf()
        }
    }

    private fun acquireWifiLock() {
        releaseWifiLock()
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "VenuShare:ServerLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWifiLock() {
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Throwable) {
        }
        wifiLock = null
    }

    private fun registerMdnsService(port: Int) {
        unregisterMdnsService()
        try {
            val mgr = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "VenuShare-Venushan"
                serviceType = "_http._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo?) {
                    ServerRuntimeHub.updateStatus { it.copy(mdnsPublished = true) }
                }
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    ServerRuntimeHub.updateStatus { it.copy(mdnsPublished = false) }
                }
                override fun onServiceUnregistered(arg0: NsdServiceInfo?) {
                    ServerRuntimeHub.updateStatus { it.copy(mdnsPublished = false) }
                }
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            }
            registrationListener = listener
            mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
        }
    }

    private fun unregisterMdnsService() {
        try {
            registrationListener?.let { nsdManager?.unregisterService(it) }
        } catch (_: Throwable) {
        }
        registrationListener = null
        ServerRuntimeHub.updateStatus { it.copy(mdnsPublished = false) }
    }

    private fun stopServerAndSelf() {
        unregisterMdnsService()
        releaseWifiLock()
        httpServer?.stop()
        httpServer = null
        ServerRuntimeHub.attachServer(null)
        ServerRuntimeHub.updateStatus {
            it.copy(isRunning = false, activeSessions = 0, mdnsPublished = false)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterMdnsService()
        releaseWifiLock()
        httpServer?.stop()
        httpServer = null
        ServerRuntimeHub.attachServer(null)
        ServerRuntimeHub.updateStatus { it.copy(isRunning = false, activeSessions = 0, mdnsPublished = false) }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.server_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.server_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(ip: String, port: Int, pin: String, folderName: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ShareServerService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("VenuShare Active • PIN: $pin")
            .setContentText("http://$ip:$port • Sharing $folderName")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.action_stop_server), stopIntent)
            .build()
    }
}
