package com.maddyguard.app

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class GuardService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "maddy_guard_channel"
        const val NOTIF_ID = 7001
        const val ACTION_WRONG_PIN = "com.maddyguard.app.ACTION_WRONG_PIN"
        const val ACTION_TEST_VOICE = "com.maddyguard.app.ACTION_TEST_VOICE"
        const val BROADCAST_SESSION_UPDATED = "com.maddyguard.app.SESSION_UPDATED"
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var activeSessionId: String? = null
    private var activeUnlockTime: Long = 0L
    private var activePhotoUri: String? = null
    private var isReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT -> handlePhoneUnlocked()
                Intent.ACTION_SCREEN_OFF -> handlePhoneLocked()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundSafely()
        tts = TextToSpeech(this, this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenReceiver, filter)
        isReceiverRegistered = true
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.language = Locale("en", "IN")
            tts?.setSpeechRate(0.98f)
            tts?.setPitch(1.02f)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely()
        when (intent?.action) {
            ACTION_WRONG_PIN -> handleWrongPinAttempt()
            ACTION_TEST_VOICE -> speakWelcome(force = true)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            isReceiverRegistered = false
        }
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Maddy Guard Active",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Maddy Guard ready to log unlocks and protect your phone"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(ch)
        }
    }

    private fun startForegroundSafely() {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Maddy Guard Active")
            .setContentText("Monitoring unlock sessions • Pictures/Maddy Guard")
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            } catch (_: Exception) {
                startForeground(NOTIF_ID, notif)
            }
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun handlePhoneUnlocked() {
        if (!GuardPrefs.isGuardEnabled(this)) return
        val now = System.currentTimeMillis()
        val id = "s_$now"
        activeSessionId = id
        activeUnlockTime = now
        activePhotoUri = null

        // Speak welcome greeting
        speakWelcome(force = false)

        // Save initial unlock record immediately
        SessionStore.upsert(
            this,
            UnlockSession(
                id = id,
                unlockTime = now,
                lockTime = 0L,
                durationMs = 0L,
                photoUri = null,
                isWrongPin = false,
                apps = emptyList()
            )
        )
        notifyUi()

        // Capture front selfie into Pictures/Maddy Guard
        FrontCameraCapturer(this).captureToMaddyFolder(isAlert = false) { uri ->
            activePhotoUri = uri
            val current = SessionStore.loadAll(this).find { it.id == id }
            if (current != null) {
                SessionStore.upsert(this, current.copy(photoUri = uri))
            }
            SessionStore.runAutoClean(this)
            notifyUi()
        }
    }

    private fun handlePhoneLocked() {
        val id = activeSessionId ?: return
        val start = activeUnlockTime
        if (start <= 0L) return
        val end = System.currentTimeMillis()
        val dur = (end - start).coerceAtLeast(1000L)

        val usedApps = collectSessionApps(start, end)
        val existing = SessionStore.loadAll(this).find { it.id == id }
        SessionStore.upsert(
            this,
            UnlockSession(
                id = id,
                unlockTime = start,
                lockTime = end,
                durationMs = dur,
                photoUri = existing?.photoUri ?: activePhotoUri,
                isWrongPin = false,
                apps = usedApps
            )
        )
        activeSessionId = null
        activeUnlockTime = 0L
        notifyUi()
    }

    private fun handleWrongPinAttempt() {
        if (!GuardPrefs.isGuardEnabled(this)) return
        val now = System.currentTimeMillis()
        val id = "alert_$now"
        SessionStore.upsert(
            this,
            UnlockSession(
                id = id,
                unlockTime = now,
                lockTime = now,
                durationMs = 0L,
                photoUri = null,
                isWrongPin = true,
                apps = emptyList()
            )
        )
        notifyUi()

        FrontCameraCapturer(this).captureToMaddyFolder(isAlert = true) { uri ->
            val current = SessionStore.loadAll(this).find { it.id == id }
            if (current != null) {
                SessionStore.upsert(this, current.copy(photoUri = uri))
            }
            notifyUi()
        }
    }

    private fun speakWelcome(force: Boolean) {
        if (!force && !GuardPrefs.isVoiceEnabled(this)) return
        if (!force && GuardPrefs.isRespectSilent(this)) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val mode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
            if (mode != AudioManager.RINGER_MODE_NORMAL) return
        }
        val msg = GuardPrefs.getVoiceMessage(this)
        if (ttsReady) {
            tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "welcome_utt")
        }
    }

    private fun collectSessionApps(startMs: Long, endMs: Long): List<AppUsageItem> {
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            // Query slight window before start to catch already-open app
            val events = usm.queryEvents((startMs - 5000L).coerceAtLeast(0L), endMs + 1000L)
            val ev = UsageEvents.Event()
            val activeStart = HashMap<String, Long>()
            val totals = HashMap<String, Long>()

            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val pkg = ev.packageName ?: continue
                if (isSystemNoise(pkg)) continue
                val t = ev.timeStamp.coerceIn(startMs, endMs)
                @Suppress("DEPRECATION")
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        activeStart[pkg] = t
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        val s = activeStart.remove(pkg) ?: startMs
                        if (t > s) totals[pkg] = (totals[pkg] ?: 0L) + (t - s)
                    }
                }
            }
            // Close any app still in foreground when screen turned off
            activeStart.forEach { (pkg, s) ->
                if (endMs > s) totals[pkg] = (totals[pkg] ?: 0L) + (endMs - s)
            }

            totals.entries
                .filter { it.value >= 1000L }
                .sortedByDescending { it.value }
                .take(8)
                .map { (pkg, ms) ->
                    AppUsageItem(pkg, resolveAppName(pkg), ms)
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isSystemNoise(pkg: String): Boolean {
        val l = pkg.lowercase(Locale.getDefault())
        return l == "com.android.systemui" ||
            l.contains("launcher") ||
            l == "android" ||
            l.contains("keyguard")
    }

    private fun resolveAppName(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun notifyUi() {
        try {
            sendBroadcast(Intent(BROADCAST_SESSION_UPDATED).setPackage(packageName))
        } catch (_: Exception) {}
    }
}
