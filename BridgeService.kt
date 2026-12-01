package com.nikkilink.app

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class BridgeService : Service() {

    companion object {
        const val CHANNEL_ID = "nikkilink_bridge"
        const val NOTIF_ID = 1001
        private var activeWs: WebSocket? = null

        fun sendJson(obj: JSONObject) {
            activeWs?.send(obj.toString())
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var currentWs: WebSocket? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Searching for Laptop on Wi-Fi..."))
        startAutoConnectLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        currentWs?.close(1000, "Service stopped")
        scope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "NikkiLink Background Sync",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NikkiLink")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun startAutoConnectLoop() {
        scope.launch {
            while (isActive) {
                if (currentWs == null) {
                    val manual = BridgeState.ui.value.manualIp.trim()
                    if (manual.isNotEmpty()) {
                        connectWebSocket("Windows Laptop", manual, 5050)
                    } else {
                        val discovered = discoverPcOnWifi()
                        if (discovered != null) {
                            val (pcName, ip, port) = discovered
                            connectWebSocket(pcName, ip, port)
                        } else {
                            BridgeState.update {
                                it.copy(
                                    connected = false,
                                    statusNote = "Make sure Laptop & Phone are on the same Wi-Fi"
                                )
                            }
                        }
                    }
                } else {
                    sendHello()
                }
                delay(2800)
            }
        }
    }

    private fun discoverPcOnWifi(): Triple<String, String, Int>? {
        var socket: DatagramSocket? = null
        var lock: WifiManager.MulticastLock? = null
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            lock = wm?.createMulticastLock("nikkilink_udp")?.apply {
                setReferenceCounted(true)
                acquire()
            }
            socket = DatagramSocket(5051).apply {
                broadcast = true
                reuseAddress = true
                soTimeout = 1800
            }
            val probe = "NIKKILINK_DISCOVER".toByteArray()
            socket.send(DatagramPacket(probe, probe.size, InetAddress.getByName("255.255.255.255"), 5051))

            val buf = ByteArray(1024)
            val packet = DatagramPacket(buf, buf.size)
            socket.receive(packet)
            val raw = String(packet.data, 0, packet.length)
            val json = JSONObject(raw)
            if (json.optString("service") == "NIKKILINK_PC") {
                Triple(
                    json.optString("pc_name", "Windows Laptop"),
                    json.optString("ip", packet.address.hostAddress ?: ""),
                    json.optInt("port", 5050)
                )
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { socket?.close() } catch (_: Exception) {}
            try { if (lock?.isHeld == true) lock.release() } catch (_: Exception) {}
        }
    }

    private fun connectWebSocket(pcName: String, ip: String, port: Int) {
        val baseUrl = "http://$ip:$port"
        val req = Request.Builder().url("ws://$ip:$port/ws?role=phone").build()
        currentWs = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeWs = webSocket
                BridgeState.update {
                    it.copy(
                        connected = true,
                        pcName = pcName,
                        pcBaseUrl = baseUrl,
                        statusNote = "Auto-connected to $pcName"
                    )
                }
                updateNotification("Connected to $pcName")
                sendHello()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text, baseUrl)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onDisconnected()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onDisconnected()
            }
        })
    }

    private fun onDisconnected() {
        currentWs = null
        activeWs = null
        BridgeState.update {
            it.copy(connected = false, statusNote = "Reconnecting on Wi-Fi...")
        }
        updateNotification("Searching for Laptop on Wi-Fi...")
    }

    private fun sendHello() {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val bat = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val obj = JSONObject().apply {
            put("type", "hello")
            put("name", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("battery", if (bat in 0..100) bat else JSONObject.NULL)
            put("accessibility", NikkiAccessibilityService.instance != null)
        }
        activeWs?.send(obj.toString())
    }

    private fun handleIncomingMessage(raw: String, baseUrl: String) {
        try {
            val json = JSONObject(raw)
            when (json.optString("type")) {
                "ring" -> triggerRingAndVibrate()
                "clipboard" -> {
                    val clipText = json.optString("text", "")
                    scope.launch(Dispatchers.Main) {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("NikkiLink", clipText))
                    }
                    BridgeState.update { it.copy(clipboardText = clipText) }
                }
                "open_url" -> launchUrl(json.optString("url", ""))
                "open_app" -> launchApp(json.optString("package", ""), json.optString("url", ""))
                "download_file" -> {
                    val rel = json.optString("url", "")
                    val fname = json.optString("filename", "shared_file")
                    downloadFile(baseUrl + rel, fname)
                }
                "acc_key" -> NikkiAccessibilityService.instance?.performGlobalKey(json.optString("action", ""))
                "acc_tap" -> NikkiAccessibilityService.instance?.tapNormalized(
                    json.optDouble("x", 0.5).toFloat(),
                    json.optDouble("y", 0.5).toFloat()
                )
                "acc_swipe" -> NikkiAccessibilityService.instance?.swipeNormalized(
                    json.optDouble("x1", 0.5).toFloat(),
                    json.optDouble("y1", 0.75).toFloat(),
                    json.optDouble("x2", 0.5).toFloat(),
                    json.optDouble("y2", 0.25).toFloat()
                )
                "acc_type" -> NikkiAccessibilityService.instance?.typeIntoFocusedField(json.optString("text", ""))
                "state" -> {
                    val d = json.optJSONObject("data") ?: return
                    BridgeState.update {
                        it.copy(
                            isLocked = d.optBoolean("is_locked", it.isLocked),
                            pcAgentLog = d.optString("pc_agent_log", it.pcAgentLog),
                            visionAnswer = d.optString("vision_answer", it.visionAnswer)
                        )
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun triggerRingAndVibrate() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val ringtone = RingtoneManager.getRingtone(applicationContext, uri)
            ringtone.play()
            scope.launch {
                delay(3500)
                if (ringtone.isPlaying) ringtone.stop()
            }
            val vib = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 400), -1))
            }
        } catch (_: Exception) {}
    }

    private fun launchUrl(url: String) {
        if (url.isBlank()) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { startActivity(intent) } catch (_: Exception) {}
    }

    private fun launchApp(pkg: String, fallbackUrl: String) {
        if (fallbackUrl == "camera") {
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try { startActivity(i); return } catch (_: Exception) {}
        }
        if (fallbackUrl == "settings") {
            val i = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try { startActivity(i); return } catch (_: Exception) {}
        }
        if (pkg.isNotBlank()) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                return
            }
        }
        launchUrl(fallbackUrl)
    }

    private fun downloadFile(fullUrl: String, filename: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(fullUrl)).apply {
                setTitle(filename)
                setDescription("Received from Laptop via NikkiLink")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "NikkiLink/$filename")
            }
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
        } catch (_: Exception) {}
    }
}
