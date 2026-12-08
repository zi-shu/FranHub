package me.rerere.rikkahub.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.WEB_SERVER_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.web.WebServerManager
import org.koin.android.ext.android.inject

private const val TAG = "WebServerService"

class WebServerService : Service() {

    companion object {
        const val ACTION_START = "me.rerere.rikkahub.action.WEB_SERVER_START"
        const val ACTION_STOP = "me.rerere.rikkahub.action.WEB_SERVER_STOP"
        const val EXTRA_PORT = "port"
        const val EXTRA_LOCALHOST_ONLY = "localhost_only"
        const val NOTIFICATION_ID = 2001
    }

    private val webServerManager: WebServerManager by inject()
    private val settingsStore: SettingsStore by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var stateObserverJob: Job? = null
    private var keepScreenJob: Job? = null
    private var screenLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, 8080)
                val localhostOnly = intent.getBooleanExtra(EXTRA_LOCALHOST_ONLY, false)
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startObservingState()
                startObservingKeepScreenOn()
                webServerManager.start(port = port, localhostOnly = localhostOnly)
            }

            ACTION_STOP -> {
                webServerManager.stop()
                serviceScope.launch {
                    // 服务停下后整包接口不该继续有效，DSH 同步模式一并关掉
                    settingsStore.update {
                        it.copy(webServerEnabled = false, webServerDshSyncMode = false)
                    }
                }
                // 不立即 stopSelf，等状态流检测到停止后再结束
            }

            null -> {
                // 兜底：intent 为 null 时根据设置决定是否启动
                if (!startForegroundCompat()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    val settings = settingsStore.awaitLoaded()
                    if (settings.webServerEnabled) {
                        startObservingState()
                        startObservingKeepScreenOn()
                        webServerManager.start(
                            port = settings.webServerPort,
                            localhostOnly = settings.webServerLocalhostOnly
                        )
                    } else {
                        // 服务不启动时整包权限也不该留着
                        settingsStore.update { it.copy(webServerDshSyncMode = false) }
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        applyKeepScreenOn(false)
        serviceScope.cancel()
    }

    private fun startForegroundCompat(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildStartingNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, buildStartingNotification())
            }
            true
        } catch (e: Exception) {
            // 部分 OEM ROM (如 realme UI/ColorOS) 会在系统侧拒绝 FGS 类型权限，
            // 即使 Manifest 已声明 FOREGROUND_SERVICE_SPECIAL_USE 也会抛 SecurityException
            Log.e(TAG, "Failed to start foreground service", e)
            webServerManager.reportError("Failed to start foreground service: ${e.message}")
            false
        }
    }

    private fun startObservingState() {
        if (stateObserverJob != null) return
        stateObserverJob = serviceScope.launch {
            var wasRunning = false
            webServerManager.state.collect { state ->
                when {
                    state.isRunning -> {
                        wasRunning = true
                        val host = if (state.localhostOnly) "localhost" else (state.address ?: "localhost")
                        val url = "http://$host:${state.port}"
                        updateNotification(buildRunningNotification(url))
                    }

                    wasRunning && !state.isRunning && !state.isLoading -> {
                        // 异常停止或其它路径停下时兜底，保证下次开机不会带着旧的整包权限
                        settingsStore.update { it.copy(webServerDshSyncMode = false) }
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun updateNotification(notification: android.app.Notification) {
        val notificationManager =
            getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    /**
     * 服务运行期间按设置保持屏幕常亮。
     *
     * 用 SCREEN_DIM_WAKE_LOCK：屏幕不熄灭，但亮度仍可降到最低，与用户要求一致。
     * 该常量在 API 17 起标记为过时，指向 FLAG_KEEP_SCREEN_ON；后者只对前台 Activity 有效，
     * 服务在后台时管不了屏幕，所以这里只能用唤醒锁。
     */
    @SuppressLint("WakelockTimeout")
    private fun applyKeepScreenOn(hold: Boolean) {
        if (!hold) {
            runCatching { screenLock?.takeIf { it.isHeld }?.release() }
                .onFailure { Log.w(TAG, "释放屏幕唤醒锁失败", it) }
            screenLock = null
            return
        }
        if (screenLock?.isHeld == true) return
        runCatching {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            screenLock = power
                .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "franhub:web-server-screen")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.onFailure { Log.w(TAG, "申请屏幕唤醒锁失败", it) }
    }

    private fun startObservingKeepScreenOn() {
        if (keepScreenJob != null) return
        keepScreenJob = serviceScope.launch {
            combine(
                webServerManager.state,
                settingsStore.settingsFlow,
            ) { state, settings ->
                state.isRunning && settings.webServerKeepScreenOn
            }
                .distinctUntilChanged()
                .collect { hold -> applyKeepScreenOn(hold) }
        }
    }

    private fun buildLaunchPendingIntent() = PendingIntent.getActivity(
        this,
        0,
        packageManager.getLaunchIntentForPackage(packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildStartingNotification() = NotificationCompat.Builder(this, WEB_SERVER_NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_rikkahub)
        .setContentTitle(getString(R.string.notification_channel_web_server))
        .setContentText(getString(R.string.notification_web_server_starting))
        .setContentIntent(buildLaunchPendingIntent())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private fun buildRunningNotification(url: String): android.app.Notification {
        val stopIntent = Intent(this, WebServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, WEB_SERVER_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(getString(R.string.notification_web_server_running))
            .setContentText(url)
            .setContentIntent(buildLaunchPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, getString(R.string.notification_web_server_stop), stopPendingIntent)
            .build()
    }
}
