package com.novalab.hawatch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.novalab.hawatch.MainActivity

/**
 * Optional keep-alive ForegroundService so the Mi Fitness XMS bridge can stay active
 * while the companion UI is backgrounded.
 *
 * Uses foregroundServiceType="specialUse" matching AndroidManifest.xml (targetSdk 37).
 * Guards startForeground/startForegroundService against SecurityException and
 * IllegalStateException so toggling never crashes on Android 14–16+.
 */
class BridgeForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "HA Watch Bridge",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "รักษาการเชื่อมต่อระหว่าง Xiaomi Watch S4 และ Home Assistant"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("HA Watch Bridge กำลังทำงาน")
            .setContentText("เชื่อมต่อ Home Assistant กับ Xiaomi Watch S4 ผ่าน Mi Fitness")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ha_watch_bridge_fgs"
        private const val NOTIF_ID = 4201
        private const val ACTION_STOP = "com.novalab.hawatch.STOP_FGS"

        fun startSafely(context: Context): Boolean {
            val intent = Intent(context, BridgeForegroundService::class.java)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
        }

        fun stopSafely(context: Context) {
            try {
                context.stopService(Intent(context, BridgeForegroundService::class.java))
            } catch (_: Exception) {
                // ignore
            }
        }
    }
}
