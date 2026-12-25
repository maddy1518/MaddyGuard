package com.maddyguard.app

import android.Manifest
import android.app.AppOpsManager
import android.app.Dialog
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val uiScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var localTts: TextToSpeech? = null
    private var localTtsReady = false

    private var activeTab = "home" // home, timeline, alerts, settings
    private var pinUnlocked = false

    // Root containers
    private lateinit var homeView: ScrollView
    private lateinit var listView: LinearLayout
    private lateinit var settingsView: ScrollView
    private lateinit var pinOverlay: LinearLayout
    private val navTabs = HashMap<String, LinearLayout>()

    // Home UI refs
    private lateinit var txtGuardState: TextView
    private lateinit var switchGuard: Switch
    private lateinit var txtVoicePill: TextView
    private lateinit var txtStatUnlocks: TextView
    private lateinit var txtStatActive: TextView
    private lateinit var txtStatAlerts: TextView
    private lateinit var permBanner: LinearLayout
    private lateinit var recentContainer: LinearLayout

    // Timeline / Alerts UI refs
    private lateinit var txtPageTitle: TextView
    private lateinit var txtPageSub: TextView
    private lateinit var btnClearPage: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var sessionAdapter: SessionAdapter

    // Settings UI refs
    private lateinit var settingsContainer: LinearLayout

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshAllData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localTts = TextToSpeech(this, this)
        setContentView(buildRootLayout())

        val filter = IntentFilter(GuardService.BROADCAST_SESSION_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(updateReceiver, filter)
        }

        if (GuardPrefs.getAppPin(this).isNotEmpty() && !pinUnlocked) {
            pinOverlay.visibility = View.VISIBLE
        } else {
            pinOverlay.visibility = View.GONE
        }

        switchTab("home")
        refreshAllData()
    }

    override fun onResume() {
        super.onResume()
        refreshAllData()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
        try { unregisterReceiver(updateReceiver) } catch (_: Exception) {}
        try { localTts?.stop(); localTts?.shutdown() } catch (_: Exception) {}
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            localTtsReady = true
            localTts?.language = Locale("en", "IN")
            localTts?.setSpeechRate(0.98f)
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun rounded(fill: String, stroke: String? = null, r: Int = 16, strokeDp: Float = 1f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fill))
            cornerRadius = dp(r).toFloat()
            if (stroke != null) setStroke((strokeDp * resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(stroke))
        }
    }

    private fun blueHeroBg(): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#1D4ED8"), Color.parseColor("#2563EB"))
        )
    }

    private fun ripple(bg: GradientDrawable, color: String = "#22000000"): RippleDrawable {
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor(color)), bg, null)
    }

    // ==================== ROOT LAYOUT (VARIANT 3: ROYAL BLUE + CRISP WHITE) ====================
    private fun buildRootLayout(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#F3F6FA"))
        }

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val content = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        homeView = buildHomeScreen()
        listView = buildListScreen()
        settingsView = buildSettingsScreen()

        content.addView(homeView)
        content.addView(listView)
        content.addView(settingsView)

        shell.addView(content)
        shell.addView(buildBottomNav())
        root.addView(shell)

        pinOverlay = buildPinOverlay()
        root.addView(pinOverlay)

        return root
    }

    private fun buildHomeScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }

        // ---- ROYAL TRUST BLUE HERO HEADER ----
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = blueHeroBg()
            setPadding(dp(18), dp(18), dp(18), dp(54))
        }

        // Top Bar inside Hero
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        val shieldBadge = TextView(this).apply {
            text = "🛡️"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setPadding(0, 0, dp(8), 0)
        }
        val brandTitle = TextView(this).apply {
            text = "Maddy Guard"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val lockIcon = TextView(this).apply {
            text = "🔒"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = ripple(rounded("#24FFFFFF", "#44FFFFFF", 18), "#44FFFFFF")
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { showSetPinDialog() }
        }
        topRow.addView(shieldBadge)
        topRow.addView(brandTitle)
        topRow.addView(lockIcon)
        hero.addView(topRow)

        // Guard Active Row + Toggle
        val guardRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        txtGuardState = TextView(this).apply {
            text = "Guard Active"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        switchGuard = Switch(this).apply {
            scaleX = 1.25f
            scaleY = 1.25f
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            trackTintList = ColorStateList.valueOf(Color.parseColor("#66FFFFFF"))
            setOnCheckedChangeListener { _, checked -> onGuardToggled(checked) }
        }
        guardRow.addView(txtGuardState)
        guardRow.addView(switchGuard)
        hero.addView(guardRow)

        // Translucent Voice Greeting Pill
        txtVoicePill = TextView(this).apply {
            text = "🎙️  Voice: Welcome Kaushik Sanghani"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = ripple(rounded("#26FFFFFF", "#45FFFFFF", 20), "#44FFFFFF")
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
            setOnClickListener {
                val msg = GuardPrefs.getVoiceMessage(this@MainActivity)
                if (localTtsReady) localTts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "test_pill")
                Toast.makeText(this@MainActivity, "Speaking: \"$msg\"", Toast.LENGTH_SHORT).show()
            }
        }
        hero.addView(txtVoicePill)
        col.addView(hero)

        // ---- OVERLAPPING 3 CRISP WHITE STAT CARDS ----
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = -dp(36)
            }
        }

        fun makeStatCard(icon: String, label: String, valColor: String, marginEndDp: Int): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded("#FFFFFF", "#E2E8F0", 18, 1f)
                elevation = dp(4).toFloat()
                setPadding(dp(10), dp(14), dp(10), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
            }
            card.addView(TextView(this).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            })
            val tvVal = TextView(this).apply {
                text = "0"
                setTextColor(Color.parseColor(valColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(2))
            }
            card.addView(tvVal)
            card.addView(TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            return card to tvVal
        }

        val (c1, v1) = makeStatCard("🔓", "Unlocks", "#0F172A", 8)
        val (c2, v2) = makeStatCard("⏱️", "Active", "#0F172A", 8)
        val (c3, v3) = makeStatCard("🔔", "Alerts", "#DC2626", 0)
        txtStatUnlocks = v1
        txtStatActive = v2
        txtStatAlerts = v3
        c1.setOnClickListener { switchTab("timeline") }
        c2.setOnClickListener { switchTab("timeline") }
        c3.setOnClickListener { switchTab("alerts") }

        statsRow.addView(c1)
        statsRow.addView(c2)
        statsRow.addView(c3)
        col.addView(statsRow)

        // ---- SETUP PERMISSION BANNER (ONLY IF NEEDED) ----
        permBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded("#EFF6FF", "#BFDBFE", 14, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(14), dp(14), 0)
            }
            setOnClickListener { switchTab("settings") }
        }
        permBanner.addView(TextView(this).apply {
            text = "⚙️  Finish 2 quick permissions so photos & app history work automatically →"
            setTextColor(Color.parseColor("#1E40AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        })
        col.addView(permBanner)

        // ---- RECENT UNLOCK SESSIONS HEADER ----
        val secHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(10))
        }
        secHdr.addView(TextView(this).apply {
            text = "Recent Unlock Sessions"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        secHdr.addView(TextView(this).apply {
            text = "See all"
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { switchTab("timeline") }
        })
        col.addView(secHdr)

        recentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
        }
        col.addView(recentContainer)

        scroll.addView(col)
        return scroll
    }

    private fun buildListScreen(): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }

        // Compact Royal Blue Page Header
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = blueHeroBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val tCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        txtPageTitle = TextView(this).apply {
            text = "Unlock Timeline"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        txtPageSub = TextView(this).apply {
            text = "Saved in Pictures/Maddy Guard"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        tCol.addView(txtPageTitle)
        tCol.addView(txtPageSub)
        btnClearPage = TextView(this).apply {
            text = "Clear"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = ripple(rounded("#26FFFFFF", "#45FFFFFF", 10), "#44FFFFFF")
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { confirmClearHistory(activeTab == "alerts") }
        }
        hdr.addView(tCol)
        hdr.addView(btnClearPage)
        col.addView(hdr)

        recycler = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(16))
            clipToPadding = false
        }
        sessionAdapter = SessionAdapter(
            onClick = { s -> showSessionDetailDialog(s) },
            scope = uiScope
        )
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = sessionAdapter
        col.addView(recycler)

        return col
    }

    private fun buildSettingsScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = blueHeroBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        hdr.addView(TextView(this).apply {
            text = "Settings & Protection"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        hdr.addView(TextView(this).apply {
            text = "Voice greeting, permissions, PIN lock & storage saver"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        outer.addView(hdr)

        settingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }
        outer.addView(settingsContainer)
        scroll.addView(outer)
        return scroll
    }

    private fun buildBottomNav(): LinearLayout {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(10).toFloat()
            setPadding(dp(4), dp(8), dp(4), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val items = listOf(
            Triple("home", "🏠", "Home"),
            Triple("timeline", "🕒", "Timeline"),
            Triple("alerts", "🔔", "Alerts"),
            Triple("settings", "⚙️", "Settings")
        )
        items.forEach { (key, icon, title) ->
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                isClickable = true
                setOnClickListener { switchTab(key) }
            }
            tab.addView(TextView(this).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            })
            tab.addView(TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(2), 0, 0)
            })
            navTabs[key] = tab
            nav.addView(tab)
        }
        return nav
    }

    private fun buildPinOverlay(): LinearLayout {
        val ov = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = blueHeroBg()
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true
        }
        ov.addView(TextView(this).apply {
            text = "🛡️"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
        })
        ov.addView(TextView(this).apply {
            text = "Maddy Guard Locked"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        })
        ov.addView(TextView(this).apply {
            text = "Enter your 4-digit PIN to view logs"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(18))
        })
        val input = EditText(this).apply {
            hint = "Enter PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            background = rounded("#FFFFFF", null, 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        ov.addView(input)

        val btn = TextView(this).apply {
            text = "Unlock App"
            setTextColor(Color.parseColor("#1D4ED8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ripple(rounded("#FFFFFF", null, 14))
            setPadding(dp(24), dp(12), dp(24), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
            setOnClickListener {
                if (input.text.toString() == GuardPrefs.getAppPin(this@MainActivity)) {
                    pinUnlocked = true
                    input.setText("")
                    ov.visibility = View.GONE
                } else {
                    input.setText("")
                    Toast.makeText(this@MainActivity, "Wrong PIN!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        ov.addView(btn)
        return ov
    }

    // ==================== NAVIGATION & DATA REFRESH ====================
    private fun switchTab(tab: String) {
        activeTab = tab
        homeView.visibility = if (tab == "home") View.VISIBLE else View.GONE
        listView.visibility = if (tab == "timeline" || tab == "alerts") View.VISIBLE else View.GONE
        settingsView.visibility = if (tab == "settings") View.VISIBLE else View.GONE

        navTabs.forEach { (k, view) ->
            val lbl = view.getChildAt(1) as TextView
            if (k == tab) {
                lbl.setTextColor(Color.parseColor("#2563EB"))
                view.background = rounded("#EFF6FF", null, 12)
            } else {
                lbl.setTextColor(Color.parseColor("#64748B"))
                view.background = null
            }
        }
        refreshAllData()
    }

    private fun refreshAllData() {
        val enabled = GuardPrefs.isGuardEnabled(this)
        switchGuard.setOnCheckedChangeListener(null)
        switchGuard.isChecked = enabled
        switchGuard.setOnCheckedChangeListener { _, c -> onGuardToggled(c) }
        txtGuardState.text = if (enabled) "Guard Active" else "Guard Paused"

        val voiceOn = GuardPrefs.isVoiceEnabled(this)
        txtVoicePill.text = if (voiceOn) "🎙️  Voice: ${GuardPrefs.getVoiceMessage(this)}" else "🔇  Voice Greeting Off (Tap Settings)"

        val all = SessionStore.loadAll(this)
        val todayStart = SessionStore.startOfTodayMs()
        val todaySessions = all.filter { it.unlockTime >= todayStart }
        val unlockCount = todaySessions.count { !it.isWrongPin }
        val activeMs = todaySessions.sumOf { it.durationMs }
        val alertCount = all.count { it.isWrongPin }

        txtStatUnlocks.text = unlockCount.toString()
        txtStatActive.text = formatDurationShort(activeMs)
        txtStatAlerts.text = alertCount.toString()

        val needsPerm = !hasCameraPerm() || !hasUsageAccess()
        permBanner.visibility = if (needsPerm) View.VISIBLE else View.GONE

        renderRecentCards(all.take(4))

        if (activeTab == "timeline") {
            txtPageTitle.text = "Unlock Timeline"
            txtPageSub.text = "${all.size} sessions • Photos in Pictures/Maddy Guard"
            sessionAdapter.submit(all)
        } else if (activeTab == "alerts") {
            val alerts = all.filter { it.isWrongPin }
            txtPageTitle.text = "Wrong PIN Alerts"
            txtPageSub.text = "${alerts.size} failed unlock attempt(s)"
            sessionAdapter.submit(alerts)
        } else if (activeTab == "settings") {
            renderSettingsCards()
        }
    }

    private fun renderRecentCards(items: List<UnlockSession>) {
        recentContainer.removeAllViews()
        if (items.isEmpty()) {
            recentContainer.addView(TextView(this).apply {
                text = "No unlock sessions yet.\nTurn ON Guard Active above, lock your phone, and unlock it to see your first photo & app usage log!"
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                background = rounded("#FFFFFF", "#E2E8F0", 16, 1f)
                setPadding(dp(18), dp(22), dp(18), dp(22))
            })
            return
        }
        items.forEach { s ->
            val card = buildSessionCardView(s)
            recentContainer.addView(card)
        }
    }

    private fun buildSessionCardView(s: UnlockSession): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(rounded("#FFFFFF", if (s.isWrongPin) "#FECACA" else "#E2E8F0", 16, 1f))
            elevation = dp(2).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { showSessionDetailDialog(s) }
        }

        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(if (s.isWrongPin) "#FEE2E2" else "#EFF6FF", null, 12)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
        }
        loadPhotoThumb(thumb, s.photoUri)
        card.addView(thumb)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val timeFmt = SimpleDateFormat("hh:mm a", Locale.US).format(Date(s.unlockTime))
        val durTxt = if (s.isWrongPin) "Failed Attempt" else if (s.durationMs > 0) formatDurationShort(s.durationMs) else "Active now"
        topLine.addView(TextView(this).apply {
            text = "$timeFmt  •  $durTxt"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (s.isWrongPin) {
            topLine.addView(TextView(this).apply {
                text = "WRONG PIN"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.DEFAULT_BOLD
                background = rounded("#EF4444", null, 8)
                setPadding(dp(7), dp(3), dp(7), dp(3))
            })
        } else {
            topLine.addView(TextView(this).apply {
                text = "●"
                setTextColor(Color.parseColor("#10B981"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        }
        info.addView(topLine)

        // App usage pills row
        val pillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        if (s.isWrongPin) {
            pillsRow.addView(TextView(this).apply {
                text = "Unauthorized unlock attempt captured"
                setTextColor(Color.parseColor("#B91C1C"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
        } else if (s.apps.isEmpty()) {
            pillsRow.addView(TextView(this).apply {
                text = if (s.lockTime == 0L) "Session running — app usage logs on lock" else "Home screen / Quick check"
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
        } else {
            val pillBgs = listOf("#DCFCE7" to "#166534", "#EFF6FF" to "#1D4ED8", "#FEF3C7" to "#92400E")
            s.apps.take(3).forEachIndexed { idx, app ->
                val (bgHex, txHex) = pillBgs[idx % pillBgs.size]
                pillsRow.addView(TextView(this).apply {
                    text = "${app.appName.take(10)} ${formatDurationShort(app.durationMs)}"
                    setTextColor(Color.parseColor(txHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = rounded(bgHex, null, 8)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(5)
                    }
                })
            }
        }
        info.addView(pillsRow)
        card.addView(info)
        return card
    }

    // ==================== SETTINGS SCREEN ====================
    private fun renderSettingsCards() {
        settingsContainer.removeAllViews()

        fun addSectionTitle(t: String) {
            settingsContainer.addView(TextView(this).apply {
                text = t
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(10), 0, dp(6))
            })
        }

        fun addSettingRow(title: String, sub: String, rightText: String, rightColor: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ripple(rounded("#FFFFFF", "#E2E8F0", 14, 1f))
                setPadding(dp(14), dp(13), dp(14), dp(13))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
                setOnClickListener { onClick() }
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            left.addView(TextView(this).apply {
                text = title
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            })
            left.addView(TextView(this).apply {
                text = sub
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(left)
            row.addView(TextView(this).apply {
                text = rightText
                setTextColor(Color.parseColor(rightColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), 0, 0, 0)
            })
            settingsContainer.addView(row)
        }

        addSectionTitle("VOICE GREETING")
        val vOn = GuardPrefs.isVoiceEnabled(this)
        addSettingRow(
            "Welcome Voice on Unlock",
            if (vOn) "Speaks when phone unlocks" else "Currently muted",
            if (vOn) "ON" else "OFF",
            if (vOn) "#10B981" else "#94A3B8"
        ) {
            GuardPrefs.setVoiceEnabled(this, !vOn)
            refreshAllData()
        }
        addSettingRow(
            "Greeting Message",
            "\"${GuardPrefs.getVoiceMessage(this)}\"",
            "Edit",
            "#2563EB"
        ) { showEditVoiceDialog() }

        val silentOk = GuardPrefs.isRespectSilent(this)
        addSettingRow(
            "Stay Quiet on Silent Mode",
            "Skip greeting when phone is on Silent/Vibrate",
            if (silentOk) "ON" else "OFF",
            if (silentOk) "#10B981" else "#94A3B8"
        ) {
            GuardPrefs.setRespectSilent(this, !silentOk)
            refreshAllData()
        }

        addSectionTitle("PERMISSIONS SETUP (ONE-TIME)")
        addSettingRow(
            "1. Camera Permission",
            "Captures photo into Pictures/Maddy Guard",
            if (hasCameraPerm()) "✅ Ready" else "Allow →",
            if (hasCameraPerm()) "#10B981" else "#DC2626"
        ) { requestRuntimePermissions() }

        addSettingRow(
            "2. App Usage Access",
            "Shows which apps ran during each unlock session",
            if (hasUsageAccess()) "✅ Ready" else "Enable →",
            if (hasUsageAccess()) "#10B981" else "#DC2626"
        ) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }

        addSettingRow(
            "3. Wrong PIN Alert (Optional)",
            "Takes alert photo when someone enters wrong PIN",
            if (isDeviceAdminActive()) "✅ Ready" else "Enable →",
            if (isDeviceAdminActive()) "#10B981" else "#2563EB"
        ) { requestDeviceAdmin() }

        addSettingRow(
            "4. Battery Unrestricted",
            "Prevents phone from stopping Maddy Guard",
            if (isBatteryIgnoring()) "✅ Ready" else "Open →",
            if (isBatteryIgnoring()) "#10B981" else "#2563EB"
        ) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {}
        }

        addSectionTitle("SECURITY & STORAGE")
        val hasPin = GuardPrefs.getAppPin(this).isNotEmpty()
        addSettingRow(
            "App PIN Lock",
            if (hasPin) "4-digit PIN protects your photos & logs" else "Add PIN so others can't delete history",
            if (hasPin) "Change" else "Set PIN",
            "#2563EB"
        ) { showSetPinDialog() }

        val days = GuardPrefs.getAutoCleanDays(this)
        addSettingRow(
            "Auto-Clean Old Photos",
            "Keeps Wrong PIN alerts safe; cleans old normal photos",
            if (days == 0) "Off" else "$days Days",
            "#2563EB"
        ) { showAutoCleanDialog() }

        addSettingRow(
            "Photo Folder Location",
            "Phone Storage → Pictures → Maddy Guard",
            "📁 Folder",
            "#64748B"
        ) { Toast.makeText(this, "Photos save in: Pictures/Maddy Guard", Toast.LENGTH_LONG).show() }
    }

    // ==================== GUARD TOGGLE & PERMISSIONS ====================
    private fun onGuardToggled(enabled: Boolean) {
        if (enabled) {
            if (!hasCameraPerm()) {
                requestRuntimePermissions()
                switchGuard.isChecked = false
                return
            }
            GuardPrefs.setGuardEnabled(this, true)
            try {
                ContextCompat.startForegroundService(this, Intent(this, GuardService::class.java))
            } catch (_: Exception) {}
            Toast.makeText(this, "Maddy Guard Active 🛡️", Toast.LENGTH_SHORT).show()
        } else {
            GuardPrefs.setGuardEnabled(this, false)
            stopService(Intent(this, GuardService::class.java))
            Toast.makeText(this, "Maddy Guard Paused", Toast.LENGTH_SHORT).show()
        }
        refreshAllData()
    }

    private fun hasCameraPerm(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun isDeviceAdminActive(): Boolean {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(ComponentName(this, GuardAdminReceiver::class.java))
    }

    private fun isBatteryIgnoring(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 2001)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2001 && hasCameraPerm()) {
            onGuardToggled(true)
        }
    }

    private fun requestDeviceAdmin() {
        val comp = ComponentName(this, GuardAdminReceiver::class.java)
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Allows Maddy Guard to snap a photo when someone enters the wrong PIN.")
        }
        startActivity(intent)
    }

    // ==================== DIALOGS ====================
    private fun showEditVoiceDialog() {
        val edit = EditText(this).apply {
            setText(GuardPrefs.getVoiceMessage(this@MainActivity))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Welcome Voice Message")
            .setView(edit)
            .setPositiveButton("Save & Test") { _, _ ->
                val txt = edit.text.toString().trim().ifBlank { "Welcome Kaushik Sanghani" }
                GuardPrefs.setVoiceMessage(this, txt)
                refreshAllData()
                if (localTtsReady) localTts?.speak(txt, TextToSpeech.QUEUE_FLUSH, null, "save_test")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSetPinDialog() {
        val edit = EditText(this).apply {
            hint = "4-digit PIN (leave blank to remove)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Maddy Guard App PIN")
            .setMessage("Protect your unlock photos & app history with a 4-digit PIN.")
            .setView(edit)
            .setPositiveButton("Save") { _, _ ->
                val p = edit.text.toString().trim()
                if (p.isEmpty()) {
                    GuardPrefs.setAppPin(this, "")
                    Toast.makeText(this, "App PIN removed", Toast.LENGTH_SHORT).show()
                } else if (p.length == 4) {
                    GuardPrefs.setAppPin(this, p)
                    pinUnlocked = true
                    Toast.makeText(this, "App PIN saved 🔒", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Please enter exactly 4 digits", Toast.LENGTH_SHORT).show()
                }
                refreshAllData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAutoCleanDialog() {
        val labels = arrayOf("Keep Forever (Off)", "Delete after 7 Days", "Delete after 15 Days", "Delete after 30 Days")
        val vals = intArrayOf(0, 7, 15, 30)
        AlertDialog.Builder(this)
            .setTitle("Auto-Clean Old Unlock Photos")
            .setItems(labels) { _, which ->
                GuardPrefs.setAutoCleanDays(this, vals[which])
                SessionStore.runAutoClean(this)
                refreshAllData()
            }
            .show()
    }

    private fun confirmClearHistory(alertsOnly: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(if (alertsOnly) "Clear All Alerts?" else "Clear All Unlock History?")
            .setMessage("This will remove the records and their photos from Pictures/Maddy Guard.")
            .setPositiveButton("Clear") { _, _ ->
                SessionStore.clearAll(this, alertsOnly)
                refreshAllData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSessionDetailDialog(s: UnlockSession) {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded("#FFFFFF", "#E2E8F0", 20, 1f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val fullTime = SimpleDateFormat("dd MMM, hh:mm:ss a", Locale.US).format(Date(s.unlockTime))
        box.addView(TextView(this).apply {
            text = if (s.isWrongPin) "⚠️ Wrong PIN Attempt" else "🔓 Unlock Session"
            setTextColor(Color.parseColor(if (s.isWrongPin) "#DC2626" else "#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = "$fullTime  •  Duration: ${if (s.durationMs > 0) formatDurationShort(s.durationMs) else "—"}"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(10))
        })

        val photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded("#0F172A", null, 14)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250))
        }
        loadPhotoThumb(photo, s.photoUri, 720)
        box.addView(photo)

        if (s.apps.isNotEmpty()) {
            box.addView(TextView(this).apply {
                text = "Apps Used In This Session"
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(12), 0, dp(6))
            })
            s.apps.forEach { app ->
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(4), dp(3), dp(4), dp(3))
                }
                r.addView(TextView(this).apply {
                    text = app.appName
                    setTextColor(Color.parseColor("#1E293B"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                r.addView(TextView(this).apply {
                    text = formatDurationShort(app.durationMs)
                    setTextColor(Color.parseColor("#2563EB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                })
                box.addView(r)
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
        }
        fun dlgBtn(txt: String, bg: String, tc: String, act: () -> Unit): TextView = TextView(this).apply {
            text = txt
            setTextColor(Color.parseColor(tc))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ripple(rounded(bg, null, 10))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener { act() }
        }
        if (!s.photoUri.isNullOrBlank()) {
            btnRow.addView(dlgBtn("Share", "#EFF6FF", "#1D4ED8") { sharePhoto(s.photoUri) })
        }
        btnRow.addView(dlgBtn("Delete", "#FEE2E2", "#DC2626") {
            SessionStore.deleteSession(this, s.id, true)
            dlg.dismiss()
            refreshAllData()
        })
        btnRow.addView(dlgBtn("Close", "#F1F5F9", "#334155") { dlg.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })
        box.addView(btnRow)

        dlg.setContentView(box)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun sharePhoto(uriStr: String) {
        try {
            val uri = if (uriStr.startsWith("content://")) Uri.parse(uriStr)
            else FileProvider.getUriForFile(this, "$packageName.fileprovider", File(uriStr))
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share Unlock Photo"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not share photo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadPhotoThumb(iv: ImageView, uriStr: String?, maxDim: Int = 180) {
        if (uriStr.isNullOrBlank()) return
        uiScope.launch(Dispatchers.IO) {
            val bmp = decodeScaledBitmap(this@MainActivity, uriStr, maxDim)
            withContext(Dispatchers.Main) { if (bmp != null) iv.setImageBitmap(bmp) }
        }
    }

    companion object {
        fun decodeScaledBitmap(c: Context, uriStr: String, maxDim: Int): Bitmap? {
            return try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (uriStr.startsWith("content://")) {
                    c.contentResolver.openInputStream(Uri.parse(uriStr))?.use { BitmapFactory.decodeStream(it, null, opts) }
                } else {
                    BitmapFactory.decodeFile(uriStr, opts)
                }
                var sample = 1
                while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) sample *= 2
                val real = BitmapFactory.Options().apply { inSampleSize = sample }
                if (uriStr.startsWith("content://")) {
                    c.contentResolver.openInputStream(Uri.parse(uriStr))?.use { BitmapFactory.decodeStream(it, null, real) }
                } else {
                    BitmapFactory.decodeFile(uriStr, real)
                }
            } catch (_: Throwable) {
                null
            }
        }

        fun formatDurationShort(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return when {
                h > 0 -> "${h}h ${m}m"
                m > 0 -> "${m}m ${s}s"
                else -> "${s}s"
            }
        }
    }
}

// ==================== TIMELINE / ALERTS RECYCLER ADAPTER ====================
class SessionAdapter(
    private val onClick: (UnlockSession) -> Unit,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<SessionAdapter.VH>() {

    private var list: List<UnlockSession> = emptyList()

    fun submit(items: List<UnlockSession>) {
        list = items
        notifyDataSetChanged()
    }

    class VH(
        val card: LinearLayout,
        val thumb: ImageView,
        val title: TextView,
        val badge: TextView,
        val sub: TextView
    ) : RecyclerView.ViewHolder(card)

    private fun dp(c: Context, v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics
    ).toInt()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12))
            elevation = dp(c, 2).toFloat()
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(c, 10)
            }
        }
        val thumb = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(c, 54), dp(c, 54)).apply { marginEnd = dp(c, 12) }
        }
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val top = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(c).apply {
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = TextView(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(c, 7), dp(c, 3), dp(c, 7), dp(c, 3))
        }
        top.addView(title)
        top.addView(badge)

        val sub = TextView(c).apply {
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(c, 4), 0, 0)
        }
        col.addView(top)
        col.addView(sub)
        card.addView(thumb)
        card.addView(col)
        return VH(card, thumb, title, badge, sub)
    }

    override fun onBindViewHolder(h: VH, pos: Int) {
        val s = list[pos]
        val c = h.card.context
        h.card.background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(c, 16).toFloat()
            setStroke(dp(c, 1), Color.parseColor(if (s.isWrongPin) "#FECACA" else "#E2E8F0"))
        }
        h.thumb.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (s.isWrongPin) "#FEE2E2" else "#EFF6FF"))
            cornerRadius = dp(c, 12).toFloat()
        }
        h.thumb.setImageDrawable(null)
        h.thumb.tag = s.id
        if (!s.photoUri.isNullOrBlank()) {
            val id = s.id
            scope.launch(Dispatchers.IO) {
                val bmp = MainActivity.decodeScaledBitmap(c, s.photoUri, 180)
                withContext(Dispatchers.Main) {
                    if (bmp != null && h.thumb.tag == id) h.thumb.setImageBitmap(bmp)
                }
            }
        }

        val timeFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(s.unlockTime))
        val dur = if (s.isWrongPin) "Failed" else if (s.durationMs > 0) MainActivity.formatDurationShort(s.durationMs) else "Active"
        h.title.text = "$timeFmt • $dur"

        if (s.isWrongPin) {
            h.badge.visibility = View.VISIBLE
            h.badge.text = "WRONG PIN"
            h.badge.setTextColor(Color.WHITE)
            h.badge.background = GradientDrawable().apply {
                setColor(Color.parseColor("#EF4444"))
                cornerRadius = dp(c, 8).toFloat()
            }
            h.sub.text = "Unauthorized unlock attempt captured"
            h.sub.setTextColor(Color.parseColor("#B91C1C"))
        } else {
            h.badge.visibility = View.GONE
            h.sub.setTextColor(Color.parseColor("#475569"))
            h.sub.text = if (s.apps.isEmpty()) "Home screen / Quick unlock"
            else s.apps.take(4).joinToString("  •  ") { "${it.appName} (${MainActivity.formatDurationShort(it.durationMs)})" }
        }
        h.card.setOnClickListener { onClick(s) }
    }

    override fun getItemCount(): Int = list.size
}
