package com.solosystem.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.solosystem.app.coach.ChatMsg
import com.solosystem.app.coach.CoachConfig
import com.solosystem.app.coach.GeminiClient
import com.solosystem.app.data.GameRepository
import com.solosystem.app.profile.UserProfile
import com.solosystem.app.theme.AppThemeId
import com.solosystem.app.theme.AppThemeTokens
import com.solosystem.app.theme.ThemeCatalog
import com.solosystem.app.theme.ThemeManager
import com.solosystem.app.ui.ButtonStyle
import com.solosystem.app.ui.GlassBackdropView
import com.solosystem.app.ui.GlassBannerController
import com.solosystem.app.ui.GlassIconDrawable
import com.solosystem.app.ui.GlassIconType
import com.solosystem.app.ui.GlassProgressBar
import com.solosystem.app.ui.GlassUi
import com.solosystem.app.ui.ThemePreviewCardFactory
import com.solosystem.app.updater.AppUpdater

class MainActivity : Activity() {

    private companion object {
        const val TAB_OVERVIEW = "overview"
        const val TAB_QUESTS = "quests"
        const val TAB_NUTRI = "nutrition"
        const val TAB_COACH = "coach"
        const val TAB_SETTINGS = "settings"
        const val STATE_SELECTED_TAB = "selected_tab"
    }

    private lateinit var repo: GameRepository
    private lateinit var updater: AppUpdater

    private var currentThemeId: AppThemeId = AppThemeId.MIDNIGHT_GALAXY
    private var tokens: AppThemeTokens = ThemeCatalog.midnightGalaxy
    private var ambientEffectsEnabled: Boolean = true
    private var selectedTab: String = TAB_OVERVIEW

    private lateinit var rootFrame: FrameLayout
    private lateinit var backdropView: GlassBackdropView
    private lateinit var scrollView: ScrollView
    private lateinit var contentContainer: LinearLayout
    private lateinit var topBarContainer: FrameLayout
    private lateinit var bottomDockContainer: FrameLayout
    private lateinit var transitionOverlay: View
    private lateinit var bannerHost: FrameLayout
    private lateinit var bannerController: GlassBannerController

    private var updateButtonView: LinearLayout? = null
    private var updateProgressBar: GlassProgressBar? = null
    private var updateStatusLabel: TextView? = null
    private var currentUpdateStatus: String = "بررسی و نصب بروزرسانی"
    private var currentDownloadPct: Int? = null
    private var activeDialog: Dialog? = null

    private lateinit var coachCfg: CoachConfig
    private var coachMessages: MutableList<ChatMsg> = mutableListOf()
    private var coachBusy = false
    private var showCoachConfig = false

    private lateinit var profile: UserProfile
    private var onboardStep = 0
    private var editingProfile = false
    private var aiBusy = false
    private var workoutNote = ""

    private class ProfileDraft(
        var name: String = "", var gender: String = "m", var age: String = "",
        var h: String = "", var w: String = "", var activity: String = "mid",
        var goal: String = "keep", var place: String = "home"
    )
    private var draft = ProfileDraft()
    private var draftReady = false

    /** onCreate already rendered the whole UI; the first onResume must not build it a second time. */
    private var skipNextResumeRender = true
    private var edName: EditText? = null
    private var edAge: EditText? = null
    private var edH: EditText? = null
    private var edW: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        selectedTab = savedInstanceState?.getString(STATE_SELECTED_TAB) ?: TAB_OVERVIEW
        repo = GameRepository(this)
        coachCfg = CoachConfig(this)
        profile = UserProfile(this)
        coachMessages = coachCfg.loadMessages()
        currentThemeId = ThemeManager.getThemeId(this)
        tokens = ThemeCatalog.get(currentThemeId)
        ambientEffectsEnabled = ThemeManager.isAmbientEffectsEnabled(this)

        updater = AppUpdater(
            activity = this,
            onStatusText = { status ->
                currentUpdateStatus = status
                GlassUi.setGlassButtonText(updateButtonView, status)
            },
            onDownloadProgress = { pct ->
                currentDownloadPct = pct
                syncUpdateProgressUi()
            },
            onMessage = { title, message, isError ->
                bannerController.show(
                    tokens = tokens,
                    title = title,
                    message = message,
                    icon = if (isError) GlassIconType.WARNING else GlassIconType.CHECK_CIRCLE,
                    isWarning = isError,
                    durationMs = (3200L + message.length * 70L).coerceIn(3200L, 12000L)
                )
            },
            onUpdateAvailable = { tag, onConfirm ->
                showThemedDialog(
                    title = "نسخه جدید: $tag",
                    message = "نسخه جدید Solo System آماده است. می‌خوای دانلود و نصب بشه؟",
                    positiveText = "بروزرسانی",
                    negativeText = "بعداً",
                    icon = GlassIconType.UPDATE,
                    onPositive = onConfirm
                )
            }
        )

        repo.checkNewDay()
        buildRootScaffold()
        ThemeManager.applySystemBars(window, tokens)
        backdropView.applyTheme(tokens, ambientEffectsEnabled)
        renderAll(animateContent = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SELECTED_TAB, selectedTab)
    }

    override fun onResume() {
        super.onResume()
        if (::repo.isInitialized) {
            repo.checkNewDay()
            backdropView.resumeEffects()
            if (skipNextResumeRender) {
                skipNextResumeRender = false
            } else {
                renderAll(animateContent = false)
            }
        }
    }

    override fun onPause() {
        captureDraft()
        if (::backdropView.isInitialized) {
            backdropView.pauseEffects()
        }
        super.onPause()
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        if (::bannerController.isInitialized) {
            bannerController.dismissImmediate()
        }
        super.onDestroy()
    }

    // ---------- Root Scaffold & Theme Switching ----------

    private fun buildRootScaffold() {
        rootFrame = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(tokens.windowBg)
        }

        // 1. Atmospheric hardware-accelerated backdrop
        backdropView = GlassBackdropView(this)
        rootFrame.addView(
            backdropView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 2. Scrollable screen content
        val screenWidthDp = resources.configuration.screenWidthDp
        val horizontalPaddingDp = if (screenWidthDp >= 600) {
            ((screenWidthDp - 540) / 2).coerceAtLeast(24)
        } else {
            16
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                GlassUi.dp(this@MainActivity, 84),
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                GlassUi.dp(this@MainActivity, 108)
            )
        }

        scrollView = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            addView(
                contentContainer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        rootFrame.addView(
            scrollView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 3. Floating glass top bar
        topBarContainer = FrameLayout(this).apply {
            setPadding(
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                GlassUi.dp(this@MainActivity, 12),
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                0
            )
        }
        rootFrame.addView(
            topBarContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        // 4. Floating glass bottom navigation dock
        bottomDockContainer = FrameLayout(this).apply {
            setPadding(
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                0,
                GlassUi.dp(this@MainActivity, horizontalPaddingDp),
                GlassUi.dp(this@MainActivity, 16)
            )
        }
        rootFrame.addView(
            bottomDockContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        // 5. Smooth theme transition veil
        transitionOverlay = View(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        rootFrame.addView(
            transitionOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 6. Floating themed toast/banner host
        bannerHost = FrameLayout(this)
        rootFrame.addView(
            bannerHost,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        bannerController = GlassBannerController(bannerHost)

        setContentView(rootFrame)
    }

    private fun switchTheme(newTheme: AppThemeId) {
        if (newTheme == currentThemeId) return

        val previousBg = tokens.windowBg
        val savedScrollY = scrollView.scrollY

        currentThemeId = newTheme
        tokens = ThemeCatalog.get(newTheme)
        ThemeManager.setTheme(this, newTheme)

        // Smooth visual crossfade from previous theme backdrop into the new theme
        transitionOverlay.animate().cancel()
        transitionOverlay.setBackgroundColor(ColorUtils.setAlphaComponent(previousBg, 210))
        transitionOverlay.alpha = 1f
        transitionOverlay.visibility = View.VISIBLE

        rootFrame.setBackgroundColor(tokens.windowBg)
        ThemeManager.applySystemBars(window, tokens)
        backdropView.applyTheme(tokens, ambientEffectsEnabled)
        renderAll(animateContent = false)
        scrollView.post { scrollView.scrollTo(0, savedScrollY) }

        transitionOverlay.animate()
            .alpha(0f)
            .setDuration(290L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { transitionOverlay.visibility = View.GONE }
            .start()

        bannerController.show(
            tokens = tokens,
            title = "تم ${newTheme.titleFa} فعال شد",
            message = newTheme.titleEn,
            icon = GlassIconType.THEME_LAYERS,
            durationMs = 2200L
        )
    }

    private fun toggleAmbientEffects() {
        ambientEffectsEnabled = !ambientEffectsEnabled
        ThemeManager.setAmbientEffectsEnabled(this, ambientEffectsEnabled)
        backdropView.applyTheme(tokens, ambientEffectsEnabled)
        renderAll(animateContent = false)
    }

    private fun selectTab(tab: String) {
        if (selectedTab == tab) return
        selectedTab = tab
        scrollView.scrollTo(0, 0)
        renderAll(animateContent = true)
    }

    private fun renderAll(animateContent: Boolean) {
        if (!profile.onboarded || editingProfile) {
            renderOnboarding()
            return
        }
        renderTopBar()
        renderBottomDock()
        renderActiveScreen(animateContent)
    }

    // ---------- Top Bar & Floating Navigation Dock ----------

    private fun renderTopBar() {
        topBarContainer.removeAllViews()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(GlassUi.dp(context, 14), GlassUi.dp(context, 10), GlassUi.dp(context, 14), GlassUi.dp(context, 10))
            background = GlassUi.glassSurface(
                context = context,
                fillTop = tokens.topBarFill,
                fillBottom = tokens.topBarFill,
                borderColor = tokens.topBarBorder,
                highlightColor = tokens.cardBorderHighlight,
                cornerDp = 18f,
                hasSpecularSheen = tokens.hasSpecularSheen
            )
            elevation = GlassUi.dpF(context, 4f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = tokens.cardShadowColor
                outlineSpotShadowColor = tokens.cardShadowColor
            }
        }

        // Brand emblem + title
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(tv("S O L O   S Y S T E M", 10f, tokens.textEyebrow, bold = true))
        brandCol.addView(tv(screenTitleFa(selectedTab), 16f, tokens.textPrimary, bold = true))
        bar.addView(brandCol)

        // Compact rank pill
        val rankPill = GlassUi.pillBadge(
            context = this,
            text = "${repo.rank()}-RANK · LV.${repo.level()}",
            textColor = tokens.accentPrimary,
            fillColor = tokens.accentSoftBg,
            borderColor = tokens.accentSoftBorder
        )
        bar.addView(
            rankPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = GlassUi.dp(this@MainActivity, 8)
            }
        )

        // Quick theme switcher shortcut button
        val themeShortcut = GlassUi.iconContainer(
            context = this,
            iconType = GlassIconType.THEME_LAYERS,
            iconColor = tokens.textPrimary,
            bgColor = tokens.badgeFill,
            borderColor = tokens.badgeBorder,
            boxSizeDp = 34,
            iconSizeDp = 17
        ).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { selectTab(TAB_SETTINGS) }
        }
        GlassUi.attachPressMicroInteraction(themeShortcut)
        bar.addView(themeShortcut)

        topBarContainer.addView(
            bar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun screenTitleFa(tab: String): String = when (tab) {
        TAB_QUESTS -> "مأموریت‌های روزانه"
        TAB_NUTRI -> "کالری و تغذیه"
        TAB_COACH -> "مربی هوشمند"
        TAB_SETTINGS -> "تنظیمات و ظاهر"
        else -> "پنل وضعیت بازیکن"
    }

    private fun renderBottomDock() {
        bottomDockContainer.removeAllViews()

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            val pad = GlassUi.dp(context, 6)
            setPadding(pad, pad, pad, pad)
            background = GlassUi.glassSurface(
                context = context,
                fillTop = tokens.navDockFillTop,
                fillBottom = tokens.navDockFillBottom,
                borderColor = tokens.navDockBorder,
                highlightColor = tokens.cardBorderHighlight,
                cornerDp = tokens.dockCornerDp,
                hasSpecularSheen = tokens.hasSpecularSheen
            )
            elevation = GlassUi.dpF(context, 10f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = tokens.cardShadowColor
                outlineSpotShadowColor = tokens.cardShadowColor
            }
        }

        val tabs = listOf(
            Triple(TAB_OVERVIEW, "نمای کلی", GlassIconType.OVERVIEW),
            Triple(TAB_QUESTS, "مأموریت‌ها", GlassIconType.QUESTS),
            Triple(TAB_NUTRI, "کالری", GlassIconType.STREAK_FLAME),
            Triple(TAB_COACH, "مربی", GlassIconType.BOLT),
            Triple(TAB_SETTINGS, "تنظیمات", GlassIconType.SETTINGS)
        )

        for ((key, label, iconType) in tabs) {
            val active = selectedTab == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(
                    GlassUi.dp(context, 4),
                    GlassUi.dp(context, 8),
                    GlassUi.dp(context, 4),
                    GlassUi.dp(context, 8)
                )
                if (active) {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(tokens.navActiveFillStart, tokens.navActiveFillEnd)
                    ).apply {
                        cornerRadius = GlassUi.dpF(context, 18f)
                        setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.navActiveBorder)
                    }
                } else {
                    setBackgroundColor(Color.TRANSPARENT)
                }
                setOnClickListener { selectTab(key) }
            }
            GlassUi.attachPressMicroInteraction(item)

            val tint = if (active) tokens.navActiveIconText else tokens.navInactiveIconText
            item.addView(ImageView(this).apply {
                setImageDrawable(GlassIconDrawable(iconType, tint, GlassUi.dp(context, 19)))
                layoutParams = LinearLayout.LayoutParams(
                    GlassUi.dp(context, 19),
                    GlassUi.dp(context, 19)
                )
            })
            item.addView(tv(label, 10.5f, tint, bold = active).apply {
                gravity = Gravity.CENTER
                setPadding(0, GlassUi.dp(context, 4), 0, 0)
            })

            dock.addView(
                item,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = GlassUi.dp(this@MainActivity, 2)
                    marginEnd = GlassUi.dp(this@MainActivity, 2)
                }
            )
        }

        bottomDockContainer.addView(
            dock,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    // ---------- Screen Routing ----------

    private fun renderActiveScreen(animate: Boolean) {
        contentContainer.removeAllViews()
        updateButtonView = null
        updateProgressBar = null
        updateStatusLabel = null

        when (selectedTab) {
            TAB_QUESTS -> buildQuestsScreen()
            TAB_NUTRI -> buildNutritionScreen()
            TAB_COACH -> buildCoachScreen()
            TAB_SETTINGS -> buildSettingsScreen()
            else -> buildOverviewScreen()
        }

        if (animate) {
            contentContainer.alpha = 0f
            contentContainer.translationY = GlassUi.dpF(this, 10f)
            contentContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            contentContainer.alpha = 1f
            contentContainer.translationY = 0f
        }
    }

    // ---------- Screen 1: Overview (Home) ----------

    private fun buildOverviewScreen() {
        contentContainer.addView(sectionHeader("PLAYER OVERVIEW", "هر روز قوی‌تر از دیروز"))

        // Hero Glass Level Card
        val hero = GlassUi.glassCard(this, tokens, elevated = true, cornerDp = tokens.heroCornerDp)
        val pad = GlassUi.dp(this, 20)
        hero.setPadding(pad, pad, pad, pad)

        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val levelCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        levelCol.addView(tv("PLAYER LEVEL", 10.5f, tokens.textEyebrow, bold = true))
        levelCol.addView(tv("${repo.level()}", 46f, tokens.textPrimary, bold = true).apply {
            setPadding(0, GlassUi.dp(context, 2), 0, 0)
        })
        heroTop.addView(levelCol)

        // Elevated glass Rank emblem
        val rankBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(
                GlassUi.dp(context, 18),
                GlassUi.dp(context, 12),
                GlassUi.dp(context, 18),
                GlassUi.dp(context, 12)
            )
            background = GlassUi.glassSurface(
                context = context,
                fillTop = tokens.badgeFill,
                fillBottom = tokens.badgeFill,
                borderColor = tokens.accentSoftBorder,
                highlightColor = tokens.cardBorderHighlight,
                cornerDp = 16f,
                hasSpecularSheen = tokens.hasSpecularSheen
            )
        }
        rankBox.addView(tv("RANK", 9.5f, tokens.textMuted, bold = true).apply { gravity = Gravity.CENTER })
        rankBox.addView(tv("${repo.rank()}-RANK", 18f, tokens.accentPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, GlassUi.dp(context, 2), 0, 0)
        })
        heroTop.addView(rankBox)
        hero.addView(heroTop)

        // XP Progress readout + bar
        val xpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, GlassUi.dp(context, 12), 0, GlassUi.dp(context, 6))
        }
        xpRow.addView(
            tv("تجربه فعلی", 12f, tokens.textSecondary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        xpRow.addView(tv("${repo.xp()} / ${repo.xpNeeded()} XP", 12.5f, tokens.textPrimary, bold = true))
        hero.addView(xpRow)

        val xpFraction = repo.xp().toFloat() / repo.xpNeeded().coerceAtLeast(1)
        hero.addView(progressBar(xpFraction, isSuccess = false, heightDp = 9))

        contentContainer.addView(hero)

        // 2x2 Metrics Grid
        contentContainer.addView(sectionHeader("SYSTEM METRICS", "آمار کلی عملکرد"))
        addMetricRow(
            metricCard("Current XP", repo.xp().toString(), GlassIconType.XP_STAR, tokens.accentPrimary, tokens.accentSoftBg, tokens.accentSoftBorder),
            metricCard("Daily Streak", "${repo.streak()} روز", GlassIconType.STREAK_FLAME, tokens.streakColor, ColorUtils.setAlphaComponent(tokens.streakColor, 30), ColorUtils.setAlphaComponent(tokens.streakColor, 80))
        )
        addMetricRow(
            metricCard("Completed", repo.totalCompleted().toString(), GlassIconType.CHECK_CIRCLE, tokens.success, tokens.successSoftBg, tokens.successSoftBorder),
            metricCard("BMI", if (profile.hasBody()) String.format(java.util.Locale.US, "%.1f", profile.bmi()) else "—", GlassIconType.DIAMOND, tokens.accentSecondary, tokens.accentSoftBg, tokens.accentSoftBorder)
        )

        // Today's Quests Summary Card
        contentContainer.addView(sectionHeader("TODAY'S QUESTS", "پیشرفت مأموریت‌های امروز"))
        val quests = repo.quests()
        val completedCount = quests.count { repo.questProgress(it.key) >= it.target }
        val questSummaryCard = GlassUi.glassCard(this, tokens)

        val summaryTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, GlassUi.dp(context, 8))
        }
        summaryTop.addView(
            tv("$completedCount از ${quests.size} مأموریت تکمیل شده", 14f, tokens.textPrimary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        summaryTop.addView(GlassUi.pillBadge(
            context = this,
            text = if (repo.isDone()) "تکمیل شد" else "+${repo.dailyRewardXp()} XP",
            textColor = if (repo.isDone()) tokens.success else tokens.accentPrimary,
            fillColor = if (repo.isDone()) tokens.successSoftBg else tokens.accentSoftBg,
            borderColor = if (repo.isDone()) tokens.successSoftBorder else tokens.accentSoftBorder
        ))
        questSummaryCard.addView(summaryTop)
        questSummaryCard.addView(
            progressBar(completedCount.toFloat() / quests.size.coerceAtLeast(1), isSuccess = true, heightDp = 8)
        )

        for ((idx, q) in quests.withIndex()) {
            val cur = repo.questProgress(q.key)
            val isQDone = cur >= q.target
            if (idx > 0) questSummaryCard.addView(hairlineDivider())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, GlassUi.dp(context, 10), 0, GlassUi.dp(context, 10))
            }
            row.addView(
                tv(q.title, 13.5f, tokens.textPrimary, bold = isQDone),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(
                tv(
                    "${GameRepository.formatNumber(cur)} / ${GameRepository.formatNumber(q.target)} ${q.unit}",
                    12.5f,
                    if (isQDone) tokens.success else tokens.textSecondary,
                    bold = true
                )
            )
            questSummaryCard.addView(row)
        }
        contentContainer.addView(questSummaryCard)

        if (repo.hasPenalty()) {
            contentContainer.addView(penaltyCard("دیروز مأموریت کامل نشد؛ ۳۰ XP کسر و Streak صفر شد."))
        }

        val goBtn = GlassUi.glassButton(
            context = this,
            tokens = tokens,
            label = "رفتن به مأموریت‌های روزانه",
            style = ButtonStyle.PRIMARY,
            icon = GlassIconType.ARROW_LEFT,
            minHeightDp = 50
        ) {
            selectTab(TAB_QUESTS)
        }
        contentContainer.addView(
            goBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = GlassUi.dp(this@MainActivity, 4)
            }
        )
    }

    // ---------- Screen 2: Daily Quests ----------

    private fun buildQuestsScreen() {
        contentContainer.addView(sectionHeader("DAILY QUESTS", "مأموریت‌های امروزت را کامل کن تا پاداش بگیری"))

        val quests = repo.quests()
        val completedCount = quests.count { repo.questProgress(it.key) >= it.target }

        // Status Header Glass Card
        val statusCard = GlassUi.glassCard(this, tokens, elevated = true)
        val statusTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusTop.addView(
            GlassUi.iconContainer(
                context = this,
                iconType = if (repo.isDone()) GlassIconType.CHECK_CIRCLE else GlassIconType.QUESTS,
                iconColor = if (repo.isDone()) tokens.success else tokens.accentPrimary,
                bgColor = if (repo.isDone()) tokens.successSoftBg else tokens.accentSoftBg,
                borderColor = if (repo.isDone()) tokens.successSoftBorder else tokens.accentSoftBorder,
                boxSizeDp = 42,
                iconSizeDp = 21
            ).apply {
                layoutParams = LinearLayout.LayoutParams(GlassUi.dp(context, 42), GlassUi.dp(context, 42)).apply {
                    marginEnd = GlassUi.dp(context, 12)
                }
            }
        )

        val statusTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusTextCol.addView(
            tv(
                if (repo.isDone()) "تمام مأموریت‌های امروز کامل شدند!"
                else "پاداش تکمیل کامل: +${repo.dailyRewardXp()} XP",
                14.5f,
                if (repo.isDone()) tokens.success else tokens.textPrimary,
                bold = true
            )
        )
        statusTextCol.addView(
            tv(
                if (repo.isDone()) "عالی بود! فردا دوباره مأموریت‌ها بازنشانی می‌شوند."
                else "$completedCount از ${quests.size} مأموریت انجام شده است",
                12f,
                tokens.textSecondary
            ).apply {
                setPadding(0, GlassUi.dp(context, 3), 0, 0)
            }
        )
        statusTop.addView(statusTextCol)
        statusCard.addView(statusTop)
        statusCard.addView(
            progressBar(completedCount.toFloat() / quests.size.coerceAtLeast(1), isSuccess = repo.isDone(), heightDp = 8).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    GlassUi.dp(context, 8)
                ).apply {
                    topMargin = GlassUi.dp(context, 14)
                }
            }
        )
        contentContainer.addView(statusCard)

        // Individual Quest Cards
        for (q in quests) {
            val cur = repo.questProgress(q.key)
            val isQDone = cur >= q.target
            val card = GlassUi.glassCard(this, tokens)

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(
                tv(q.title, 15.5f, tokens.textPrimary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            header.addView(
                tv(
                    "${GameRepository.formatNumber(cur)} / ${GameRepository.formatNumber(q.target)} ${q.unit}",
                    13f,
                    if (isQDone) tokens.success else tokens.accentPrimary,
                    bold = true
                )
            )
            card.addView(header)

            card.addView(
                progressBar(cur / q.target.coerceAtLeast(0.1f), isSuccess = isQDone, heightDp = 8).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        GlassUi.dp(context, 8)
                    ).apply {
                        topMargin = GlassUi.dp(context, 10)
                        bottomMargin = GlassUi.dp(context, 12)
                    }
                }
            )

            if (!repo.isDone() && !isQDone) {
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                actions.addView(
                    GlassUi.glassButton(
                        context = this,
                        tokens = tokens,
                        label = "+ ${GameRepository.formatNumber(q.step)} ${q.unit}",
                        style = ButtonStyle.PRIMARY,
                        minHeightDp = 42
                    ) {
                        handleQuestProgress(q, q.step)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = GlassUi.dp(this@MainActivity, 6)
                    }
                )
                actions.addView(
                    GlassUi.glassButton(
                        context = this,
                        tokens = tokens,
                        label = "تکمیل مأموریت",
                        style = ButtonStyle.SUCCESS,
                        minHeightDp = 42
                    ) {
                        handleQuestProgress(q, q.target)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = GlassUi.dp(this@MainActivity, 6)
                    }
                )
                card.addView(actions)
            } else if (isQDone) {
                val doneRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                doneRow.addView(
                    GlassUi.pillBadge(
                        context = this,
                        text = "✓ تکمیل شد",
                        textColor = tokens.success,
                        fillColor = tokens.successSoftBg,
                        borderColor = tokens.successSoftBorder
                    )
                )
                card.addView(doneRow)
            }

            contentContainer.addView(card)
        }

        if (repo.hasPenalty()) {
            contentContainer.addView(penaltyCard("دیروز مأموریت کامل نشد؛ ۳۰ XP کسر و Streak صفر شد."))
        }

        buildWorkoutAiCard()
    }

    private fun handleQuestProgress(quest: com.solosystem.app.data.Quest, amount: Float) {
        val result = repo.addProgress(quest, amount)
        renderAll(animateContent = false)
        if (result != null && result.completedNow) {
            if (result.leveledUp) {
                showThemedDialog(
                    title = "ارتقای سطح!",
                    message = "تبریک! تمام مأموریت‌های روزانه کامل شدند و الان سطح ${result.newLevel} (رتبه ${repo.rank()}-RANK) هستی.",
                    positiveText = "ادامه",
                    icon = GlassIconType.XP_STAR
                )
            } else {
                bannerController.show(
                    tokens = tokens,
                    title = "مأموریت روزانه کامل شد!",
                    message = "+${result.rewardXp} XP به تجربه تو اضافه شد",
                    icon = GlassIconType.CHECK_CIRCLE,
                    durationMs = 3600L
                )
            }
        }
    }

    // ---------- Screen 4: Settings (Theme Switcher + Visual Performance + Updater) ----------



    // ---------- Onboarding / Profile ----------

    private fun normNum(s: String): String {
        val sb = StringBuilder()
        for (c in s.trim()) {
            sb.append(
                when (c) {
                    in '۰'..'۹' -> '0' + (c - '۰')
                    in '٠'..'٩' -> '0' + (c - '٠')
                    '٫', ',', '،', '/' -> '.'
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    private fun plain(t: String): String = t
        .replace("**", "").replace("__", "")
        .replace(Regex("(?m)^#+\\s*"), "")
        .replace(Regex("(?m)^\\s*[*]\\s+"), "• ")

    private fun captureDraft() {
        edName?.let { draft.name = it.text.toString() }
        edAge?.let { draft.age = it.text.toString() }
        edH?.let { draft.h = it.text.toString() }
        edW?.let { draft.w = it.text.toString() }
    }

    private fun renderOnboarding() {
        topBarContainer.removeAllViews()
        bottomDockContainer.removeAllViews()
        contentContainer.removeAllViews()
        updateButtonView = null
        updateProgressBar = null
        updateStatusLabel = null
        if (!profile.onboarded && onboardStep == 0) buildWelcomeScreen() else buildProfileForm()
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    private fun buildWelcomeScreen() {
        contentContainer.addView(sectionHeader("SYSTEM", ""))
        val card = GlassUi.glassCard(this, tokens, elevated = true, cornerDp = tokens.heroCornerDp)
        val pad = GlassUi.dp(this, 22)
        card.setPadding(pad, pad, pad, pad)
        card.addView(tv("[ سیستم ]", 13f, tokens.textEyebrow, bold = true))
        card.addView(tv("به Solo System خوش اومدی", 24f, tokens.textPrimary, bold = true).apply {
            setPadding(0, GlassUi.dp(context, 8), 0, GlassUi.dp(context, 8))
        })
        card.addView(
            tv(
                "بازیکن جدید شناسایی شد. برای اینکه مأموریت‌ها، کالری و تمرین‌ها مخصوص خودت باشن، چند تا مشخصات ساده لازم دارم: سن، قد، وزن و هدفت.\n\nاین اطلاعات فقط روی گوشی خودت می‌مونه.",
                14f, tokens.textSecondary
            ).apply { setLineSpacing(0f, 1.25f) }
        )
        card.addView(
            GlassUi.glassButton(this, tokens, "شروع", ButtonStyle.PRIMARY) {
                onboardStep = 1
                renderOnboarding()
            }.apply {
                (layoutParams as? LinearLayout.LayoutParams)?.topMargin = GlassUi.dp(context, 18)
            }
        )
        contentContainer.addView(card)
    }

    private fun profileEdit(hint: String, initial: String, mode: Int): EditText {
        return EditText(this).apply {
            setText(initial)
            this.hint = hint
            textSize = 14f
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textMuted)
            setSingleLine(true)
            inputType = when (mode) {
                1 -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                2 -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            val pad = GlassUi.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(tokens.badgeFill)
                cornerRadius = GlassUi.dpF(context, 12f)
                setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.badgeBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = GlassUi.dp(context, 10) }
        }
    }

    private fun fieldLabel(text: String): TextView = tv(text, 12f, tokens.textSecondary, bold = true).apply {
        setPadding(0, GlassUi.dp(context, 4), 0, GlassUi.dp(context, 6))
    }

    private fun choiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = GlassUi.dp(context, 10) }
        }
        for ((key, label) in options) {
            row.addView(
                GlassUi.glassButton(
                    this, tokens, label,
                    if (key == selected) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                    minHeightDp = 42
                ) { onSelect(key) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = GlassUi.dp(this@MainActivity, 3)
                    marginEnd = GlassUi.dp(this@MainActivity, 3)
                }
            )
        }
        return row
    }

    private fun buildProfileForm() {
        if (!draftReady) {
            draft = ProfileDraft(
                name = profile.name, gender = profile.gender,
                age = if (profile.age > 0) profile.age.toString() else "",
                h = if (profile.heightCm > 0) profile.num(profile.heightCm) else "",
                w = if (profile.weightKg > 0) profile.num(profile.weightKg) else "",
                activity = profile.activity, goal = profile.goal, place = profile.place
            )
            draftReady = true
        }
        contentContainer.addView(sectionHeader("PLAYER SETUP", "مشخصاتت رو وارد کن تا برنامه مخصوص خودت ساخته بشه"))
        val card = GlassUi.glassCard(this, tokens, elevated = true)

        card.addView(fieldLabel("اسم (اختیاری)"))
        edName = profileEdit("مثلاً سینا", draft.name, 0).also { card.addView(it) }
        card.addView(fieldLabel("سن"))
        edAge = profileEdit("مثلاً 25", draft.age, 2).also { card.addView(it) }
        card.addView(fieldLabel("قد (سانتی‌متر)"))
        edH = profileEdit("مثلاً 175", draft.h, 1).also { card.addView(it) }
        card.addView(fieldLabel("وزن (کیلوگرم)"))
        edW = profileEdit("مثلاً 70", draft.w, 1).also { card.addView(it) }

        card.addView(fieldLabel("جنسیت"))
        card.addView(choiceRow(listOf("m" to "آقا", "f" to "خانم"), draft.gender) {
            captureDraft(); draft.gender = it; renderOnboarding()
        })
        card.addView(fieldLabel("سطح فعالیت روزانه"))
        card.addView(choiceRow(listOf("low" to "کم‌تحرک", "mid" to "متوسط", "high" to "فعال"), draft.activity) {
            captureDraft(); draft.activity = it; renderOnboarding()
        })
        card.addView(fieldLabel("هدف"))
        card.addView(choiceRow(listOf("lose" to "کاهش وزن", "keep" to "حفظ وزن", "gain" to "افزایش وزن"), draft.goal) {
            captureDraft(); draft.goal = it; renderOnboarding()
        })
        card.addView(fieldLabel("محل تمرین"))
        card.addView(choiceRow(listOf("home" to "خانه", "outdoor" to "بیرون", "gym" to "باشگاه"), draft.place) {
            captureDraft(); draft.place = it; renderOnboarding()
        })

        card.addView(
            GlassUi.glassButton(this, tokens, if (profile.onboarded) "ذخیره" else "ذخیره و شروع", ButtonStyle.SUCCESS) {
                saveProfileDraft()
            }
        )
        if (editingProfile) {
            card.addView(
                GlassUi.glassButton(this, tokens, "انصراف", ButtonStyle.SECONDARY) {
                    captureDraft()
                    editingProfile = false
                    draftReady = false
                    edName = null; edAge = null; edH = null; edW = null
                    renderAll(false)
                }.apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.topMargin = GlassUi.dp(context, 8)
                }
            )
        }
        contentContainer.addView(card)
    }

    private fun profileError(msg: String) {
        bannerController.show(
            tokens = tokens, title = "مشخصات ناقصه", message = msg,
            icon = GlassIconType.WARNING, isWarning = true
        )
    }

    private fun saveProfileDraft() {
        captureDraft()
        val age = normNum(draft.age).toIntOrNull()
        val h = normNum(draft.h).toFloatOrNull()
        val w = normNum(draft.w).toFloatOrNull()
        if (age == null || age !in 10..90) return profileError("سن باید بین ۱۰ تا ۹۰ باشه")
        if (h == null || h < 100f || h > 250f) return profileError("قد رو به سانتی‌متر وارد کن (بین ۱۰۰ تا ۲۵۰)")
        if (w == null || w < 25f || w > 300f) return profileError("وزن رو به کیلوگرم وارد کن (بین ۲۵ تا ۳۰۰)")
        profile.name = draft.name.trim()
        profile.gender = draft.gender
        profile.age = age
        profile.heightCm = h
        profile.weightKg = w
        profile.activity = draft.activity
        profile.goal = draft.goal
        profile.place = draft.place
        profile.onboarded = true
        editingProfile = false
        draftReady = false
        edName = null; edAge = null; edH = null; edW = null
        renderAll(false)
    }

    // ---------- Shared AI helpers ----------

    private fun aiResultView(key: String): TextView {
        val saved = coachCfg.saved(key)
        return TextView(this).apply {
            text = saved
            visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE
            textSize = 14f
            setTextColor(tokens.textPrimary)
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.2f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            val pad = GlassUi.dp(context, 14)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(tokens.badgeFill)
                cornerRadius = GlassUi.dpF(context, 14f)
                setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.badgeBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = GlassUi.dp(context, 12) }
        }
    }

    private fun runAi(system: String, prompt: String, key: String, out: TextView) {
        if (!coachCfg.isReady()) {
            bannerController.show(
                tokens = tokens,
                title = "اتصال تنظیم نشده",
                message = "اول از تب «مربی» آدرس Worker و توکن رو وارد کن",
                icon = GlassIconType.WARNING,
                isWarning = true
            )
            return
        }
        if (aiBusy) return
        aiBusy = true
        out.visibility = View.VISIBLE
        out.text = "در حال فکر کردن..."
        GeminiClient.ask(coachCfg, system, listOf(ChatMsg(true, prompt))) { reply, error ->
            aiBusy = false
            if (reply != null) {
                val t = plain(reply)
                coachCfg.save(key, t)
                if (!isFinishing && !isDestroyed) out.text = t
            } else {
                val old = coachCfg.saved(key)
                out.text = old
                out.visibility = if (old.isEmpty()) View.GONE else View.VISIBLE
                if (!isFinishing && !isDestroyed) {
                    bannerController.show(
                        tokens = tokens, title = "خطا", message = error ?: "نامشخص",
                        icon = GlassIconType.WARNING, isWarning = true
                    )
                }
            }
        }
    }

    private val aiStyleRules =
        "فارسی، ساده و کوتاه جواب بده. از مارک‌داون (ستاره، #، جدول) استفاده نکن؛ برای لیست از خط تیره یا شماره استفاده کن. " +
            "مشاوره‌ی پزشکی نده؛ اگه بیماری خاص، بارداری، دیابت یا درد/آسیب مطرح بود، توصیه کن با پزشک مشورت کنه. " +
            "برای زیر ۱۸ سال هیچ رژیم کاهش وزن یا کم‌کردن شدید کالری پیشنهاد نده."

    // ---------- Screen: Calories & Nutrition ----------

    private fun softMetric(label: String, value: String, icon: GlassIconType, color: Int): LinearLayout =
        metricCard(label, value, icon, color, ColorUtils.setAlphaComponent(color, 30), ColorUtils.setAlphaComponent(color, 80))

    private fun buildNutritionScreen() {
        contentContainer.addView(sectionHeader("CALORIES & BODY", "محاسبه بر اساس قد، وزن و هدف خودت"))

        if (!profile.hasBody()) {
            contentContainer.addView(
                GlassUi.glassButton(this, tokens, "وارد کردن مشخصات", ButtonStyle.PRIMARY) {
                    editingProfile = true; onboardStep = 1; renderAll(false)
                }
            )
            return
        }

        val (lo, hi) = profile.idealRangeKg()
        val bmiCard = GlassUi.glassCard(this, tokens, elevated = true)
        bmiCard.addView(tv("BMI", 10.5f, tokens.textEyebrow, bold = true))
        bmiCard.addView(
            tv(String.format(java.util.Locale.US, "%.1f  —  %s", profile.bmi(), profile.bmiLabel()), 24f, tokens.textPrimary, bold = true).apply {
                setPadding(0, GlassUi.dp(context, 4), 0, GlassUi.dp(context, 4))
            }
        )
        bmiCard.addView(tv("قد ${profile.num(profile.heightCm)} cm  |  وزن ${profile.num(profile.weightKg)} kg  |  وزن مناسب حدود $lo تا $hi کیلو", 12f, tokens.textSecondary))
        contentContainer.addView(bmiCard)

        addMetricRow(
            softMetric("Daily Target", "${profile.targetCalories()} kcal", GlassIconType.STREAK_FLAME, tokens.streakColor),
            softMetric("Maintenance", "${profile.tdee()} kcal", GlassIconType.BOLT, tokens.accentPrimary)
        )
        addMetricRow(
            softMetric("Protein", "${profile.proteinGrams()} g", GlassIconType.XP_STAR, tokens.accentSecondary),
            softMetric("Water", "${profile.waterLiters()} L", GlassIconType.CHECK_CIRCLE, tokens.success)
        )
        contentContainer.addView(
            tv(
                "BMR شما ${profile.bmr()} کالری است (انرژی پایه‌ی بدن در استراحت). هدف: ${profile.goalFa()}. اعداد تقریبی هستن و جایگزین نظر پزشک یا متخصص تغذیه نیستن.",
                11.5f, tokens.textMuted
            ).apply { setPadding(GlassUi.dp(context, 4), 0, GlassUi.dp(context, 4), GlassUi.dp(context, 10)) }
        )
        contentContainer.addView(
            GlassUi.glassButton(this, tokens, "ویرایش مشخصات", ButtonStyle.SECONDARY, minHeightDp = 42) {
                editingProfile = true; onboardStep = 1; draftReady = false; renderAll(false)
            }
        )

        // AI food advice
        contentContainer.addView(sectionHeader("AI NUTRITION", "غذا و کالری مناسب تمرین، با هوش مصنوعی"))
        val card = GlassUi.glassCard(this, tokens)
        val out = aiResultView("nutri")

        val system = "تو متخصص تغذیه‌ی ورزشی داخل یک برنامه‌ی تمرینی هستی. غذاهای ایرانی و در دسترس پیشنهاد بده و کالری تقریبی هر مورد رو با عدد بگو. " +
            aiStyleRules + " مشخصات کاربر: ${profile.summary()}"

        val quick = listOf(
            "قبل تمرین" to "قبل از تمرینم چی بخورم؟ ۳ گزینه‌ی ساده با کالری تقریبی و اینکه چند دقیقه قبل تمرین بخورم",
            "بعد تمرین" to "بعد از تمرین چی بخورم تا ریکاوری و عضله‌سازی خوب باشه؟ ۳ گزینه با کالری و پروتئین تقریبی",
            "برنامه امروز" to "یه برنامه‌ی غذایی یک‌روزه (صبحانه، ناهار، شام، میان‌وعده) نزدیک به کالری هدفم بده و کالری هر وعده رو بنویس"
        )
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        for ((label, q) in quick) {
            chips.addView(
                GlassUi.glassButton(this, tokens, label, ButtonStyle.PRIMARY, minHeightDp = 42) {
                    runAi(system, q, "nutri", out)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = GlassUi.dp(this@MainActivity, 3)
                    marginEnd = GlassUi.dp(this@MainActivity, 3)
                }
            )
        }
        card.addView(chips)

        val input = profileEdit("سوالت درباره‌ی غذا یا کالری...", "", 0).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = GlassUi.dp(context, 12)
        }
        card.addView(input)
        card.addView(
            GlassUi.glassButton(this, tokens, "بپرس", ButtonStyle.SECONDARY, minHeightDp = 42) {
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) runAi(system, q, "nutri", out)
            }
        )
        card.addView(out)
        contentContainer.addView(card)
    }

    // ---------- AI workout suggestions (inside Quests screen) ----------

    private fun buildWorkoutAiCard() {
        contentContainer.addView(sectionHeader("AI WORKOUT", "بگو کجا تمرین می‌کنی تا مربی حرکت‌های مناسب بده"))
        val card = GlassUi.glassCard(this, tokens)
        val out = aiResultView("workout")
        val note = profileEdit("توضیح اختیاری: مثلاً ۲۰ دقیقه، تمرین شکم، بدون وسیله", workoutNote, 0)

        card.addView(fieldLabel("محل تمرین"))
        card.addView(choiceRow(listOf("home" to "خانه", "outdoor" to "بیرون", "gym" to "باشگاه"), profile.place) {
            workoutNote = note.text.toString()
            profile.place = it
            renderActiveScreen(false)
        })
        card.addView(note)

        val system = "تو مربی بدنسازی و ورزش داخل یک برنامه‌ی تمرینی هستی. حرکت‌های ایمن و مناسب سطح کاربر پیشنهاد بده؛ " +
            "اگه خانه است بدون وسیله، اگه بیرون است حرکت‌های فضای باز مثل دویدن، پیاده‌روی تند، پله، پارک و نرده، و اگه باشگاه است حرکت با دستگاه و وزنه. " +
            "برای هر حرکت اسم، تعداد ست و تکرار (یا زمان) و یک نکته‌ی فرم بگو. گرم‌کردن و سردکردن کوتاه رو هم بنویس. " +
            aiStyleRules + " سطح بازی: ${repo.level()}. مشخصات کاربر: ${profile.summary()}"

        card.addView(
            GlassUi.glassButton(this, tokens, "پیشنهاد تمرین", ButtonStyle.PRIMARY, minHeightDp = 44) {
                workoutNote = note.text.toString()
                val extra = if (workoutNote.isBlank()) "" else " توضیح کاربر: $workoutNote."
                runAi(system, "یه تمرین برای امروز در محل «${profile.placeFa()}» بده.$extra", "workout", out)
            }
        )
        card.addView(out)
        contentContainer.addView(card)
    }

    // ---------- Screen: AI Coach (Gemini via Cloudflare Worker) ----------

    private fun fmtNum(v: Float): String =
        if (v % 1f == 0f) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)

    private fun coachSystemPrompt(): String {
        val quests = repo.quests().joinToString("؛ ") {
            "${it.title}: ${fmtNum(repo.questProgress(it.key))} از ${fmtNum(it.target)} ${it.unit}"
        }
        return "تو «سیستم» و مربی تناسب اندام بازیکن در یک برنامه‌ی الهام‌گرفته از Solo Leveling هستی. " +
            "همیشه فارسی، کوتاه، مشخص و انگیزشی جواب بده و لحنت کمی شبیه سیستم بازی باشه. " +
            "فقط درباره‌ی ورزش، تمرین، تغذیه‌ی عمومی، ریکاوری و انگیزه کمک کن. " +
            "مشاوره‌ی پزشکی نده؛ اگه کسی از درد شدید، سرگیجه یا آسیب گفت، بگو تمرین رو قطع کنه و به پزشک مراجعه کنه. " +
            "اطلاعات بازیکن: سطح ${repo.level()}، رتبه ${repo.rank()}، XP ${repo.xp()}/${repo.xpNeeded()}، " +
            "روزهای پشت سر هم ${repo.streak()}. مأموریت امروز: $quests. مشخصات بازیکن: ${profile.summary()}"
    }

    private fun styledEdit(hint: String, initial: String, secret: Boolean = false): EditText {
        return EditText(this).apply {
            setText(initial)
            this.hint = hint
            textSize = 14f
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textMuted)
            setSingleLine(true)
            textDirection = View.TEXT_DIRECTION_LTR
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            val pad = GlassUi.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(tokens.badgeFill)
                cornerRadius = GlassUi.dpF(context, 12f)
                setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.badgeBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = GlassUi.dp(context, 8) }
        }
    }

    private fun buildCoachConfigCard() {
        contentContainer.addView(sectionHeader("CONNECTION", "آدرس Worker کلودفلر و توکن برنامه (کلید Gemini فقط داخل Worker می‌مونه)"))
        val card = GlassUi.glassCard(this, tokens)
        val url = styledEdit("https://your-worker.example.com", coachCfg.workerUrl)
        val token = styledEdit("APP_TOKEN", coachCfg.token, secret = true)
        val model = styledEdit("gemini-2.5-flash", coachCfg.model)
        card.addView(tv("آدرس Worker", 12f, tokens.textSecondary))
        card.addView(url)
        card.addView(tv("توکن برنامه", 12f, tokens.textSecondary))
        card.addView(token)
        card.addView(tv("نام مدل", 12f, tokens.textSecondary))
        card.addView(model)
        card.addView(GlassUi.glassButton(this, tokens, "ذخیره", ButtonStyle.PRIMARY) {
            coachCfg.workerUrl = url.text.toString()
            coachCfg.token = token.text.toString()
            coachCfg.model = model.text.toString()
            showCoachConfig = false
            renderActiveScreen(false)
        })
        contentContainer.addView(card)
    }

    private fun coachBubble(msg: ChatMsg): TextView {
        val user = msg.fromUser
        return TextView(this).apply {
            text = msg.text
            textSize = 14f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextColor(if (user) tokens.textOnAccent else tokens.textPrimary)
            val pad = GlassUi.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(if (user) tokens.accentPrimary else tokens.badgeFill)
                cornerRadius = GlassUi.dpF(context, 14f)
                if (!user) setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.badgeBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (user) Gravity.START else Gravity.END
                bottomMargin = GlassUi.dp(context, 8)
                marginStart = GlassUi.dp(context, if (user) 0 else 28)
                marginEnd = GlassUi.dp(context, if (user) 28 else 0)
            }
        }
    }

    private fun sendCoachMessage(text: String, list: LinearLayout) {
        val clean = text.trim()
        if (clean.isEmpty() || coachBusy) return
        coachBusy = true
        val mine = ChatMsg(true, clean)
        coachMessages.add(mine)
        coachCfg.saveMessages(coachMessages)
        list.addView(coachBubble(mine))
        val typing = coachBubble(ChatMsg(false, "در حال فکر کردن..."))
        list.addView(typing)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }

        GeminiClient.ask(coachCfg, coachSystemPrompt(), coachMessages.toList()) { reply, error ->
            coachBusy = false
            if (isFinishing || isDestroyed) {
                // Screen was rotated / closed while waiting: keep the answer in the stored history.
                if (reply != null) {
                    val stored = coachCfg.loadMessages()
                    stored.add(ChatMsg(false, plain(reply)))
                    coachCfg.saveMessages(stored)
                }
                return@ask
            }
            list.removeView(typing)
            if (reply != null) {
                val m = ChatMsg(false, plain(reply))
                coachMessages.add(m)
                coachCfg.saveMessages(coachMessages)
                list.addView(coachBubble(m))
                scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
            } else if (!isFinishing) {
                bannerController.show(
                    tokens = tokens,
                    title = "خطا در مربی",
                    message = error ?: "نامشخص",
                    icon = GlassIconType.WARNING,
                    isWarning = true
                )
            }
        }
    }

    private fun buildCoachScreen() {
        contentContainer.addView(sectionHeader("AI COACH", "مربی هوشمند Gemini؛ برنامه‌ی تمرین، نکته و انگیزه"))

        if (!coachCfg.isReady() || showCoachConfig) {
            buildCoachConfigCard()
            if (!coachCfg.isReady()) return
        }

        val card = GlassUi.glassCard(this, tokens)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (coachMessages.isEmpty()) {
            list.addView(coachBubble(ChatMsg(false, "سلام بازیکن! من مربی سیستم هستم. درباره‌ی تمرین امروز، برنامه یا ریکاوری هر چی می‌خوای بپرس.")))
        } else {
            for (m in coachMessages) list.addView(coachBubble(m))
        }
        card.addView(list)

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val quick = listOf("برنامه تمرین امروز" to "با توجه به سطح و مأموریت امروزم یه برنامه‌ی تمرین کوتاه بده",
            "نکته برای رشد" to "چطور سریع‌تر قوی بشم؟ ۳ نکته‌ی کاربردی بگو")
        for ((label, q) in quick) {
            chips.addView(
                GlassUi.glassButton(this, tokens, label, ButtonStyle.SECONDARY, minHeightDp = 38) {
                    sendCoachMessage(q, list)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = GlassUi.dp(this@MainActivity, 3)
                    marginEnd = GlassUi.dp(this@MainActivity, 3)
                }
            )
        }
        card.addView(chips)

        val input = EditText(this).apply {
            hint = "سوالت رو بنویس..."
            textSize = 14f
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textMuted)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            val pad = GlassUi.dp(context, 12)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(tokens.badgeFill)
                cornerRadius = GlassUi.dpF(context, 12f)
                setStroke(maxOf(1, GlassUi.dp(context, 1)), tokens.badgeBorder)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, GlassUi.dp(context, 10), 0, 0)
        }
        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            GlassUi.glassButton(this, tokens, "ارسال", ButtonStyle.PRIMARY, minHeightDp = 44) {
                val t = input.text.toString()
                input.setText("")
                sendCoachMessage(t, list)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = GlassUi.dp(this@MainActivity, 8)
            }
        )
        card.addView(row)
        contentContainer.addView(card)

        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        tools.addView(
            GlassUi.glassButton(this, tokens, "پاک کردن گفتگو", ButtonStyle.SECONDARY, minHeightDp = 40) {
                coachMessages.clear()
                coachCfg.saveMessages(coachMessages)
                renderActiveScreen(false)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = GlassUi.dp(this@MainActivity, 4)
            }
        )
        tools.addView(
            GlassUi.glassButton(this, tokens, "تنظیمات اتصال", ButtonStyle.SECONDARY, minHeightDp = 40) {
                showCoachConfig = !showCoachConfig
                renderActiveScreen(false)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = GlassUi.dp(this@MainActivity, 4)
            }
        )
        contentContainer.addView(tools)
    }

    private fun buildSettingsScreen() {
        // 1. Dedicated Theme Selection Section
        contentContainer.addView(sectionHeader("APPEARANCE & THEMES", "تم ظاهری برنامه را انتخاب کن (اعمال فوری بدون ریستارت)"))

        for (themeId in AppThemeId.entries) {
            val previewCard = ThemePreviewCardFactory.create(
                context = this,
                activeTokens = tokens,
                themeId = themeId,
                isSelected = themeId == currentThemeId,
                onSelect = { chosen -> switchTheme(chosen) }
            )
            contentContainer.addView(previewCard)
        }

        // 2. Visual Effects & Performance Control
        contentContainer.addView(sectionHeader("PERFORMANCE", "بهینه‌سازی جلوه‌های بصری"))
        val perfCard = GlassUi.glassCard(this, tokens)
        val perfRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleAmbientEffects() }
        }
        val perfTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        perfTextCol.addView(tv("افکت‌های نورپردازی و ستاره‌ها", 14f, tokens.textPrimary, bold = true))
        perfTextCol.addView(
            tv(
                "غیرفعال کردن در گوشی‌های ضعیف‌تر مصرف باتری را کاهش می‌دهد",
                11.5f,
                tokens.textSecondary
            ).apply {
                setPadding(0, GlassUi.dp(context, 3), 0, 0)
            }
        )
        perfRow.addView(perfTextCol)

        perfRow.addView(
            GlassUi.pillBadge(
                context = this,
                text = if (ambientEffectsEnabled) "فعال" else "خاموش",
                textColor = if (ambientEffectsEnabled) tokens.textOnAccent else tokens.textMuted,
                fillColor = if (ambientEffectsEnabled) tokens.accentPrimary else tokens.badgeFill,
                borderColor = if (ambientEffectsEnabled) tokens.accentSoftBorder else tokens.badgeBorder
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = GlassUi.dp(context, 10)
                }
            }
        )
        perfCard.addView(perfRow)
        contentContainer.addView(perfCard)

        // 3. System Update Section (Preserved GitHub Updater)
        contentContainer.addView(sectionHeader("SYSTEM UPDATE", "مدیریت نسخه و بروزرسانی خودکار"))
        val updateCard = GlassUi.glassCard(this, tokens)

        val verRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, GlassUi.dp(context, 12))
        }
        verRow.addView(
            GlassUi.iconContainer(
                context = this,
                iconType = GlassIconType.UPDATE,
                iconColor = tokens.accentPrimary,
                bgColor = tokens.accentSoftBg,
                borderColor = tokens.accentSoftBorder,
                boxSizeDp = 38,
                iconSizeDp = 19
            ).apply {
                layoutParams = LinearLayout.LayoutParams(GlassUi.dp(context, 38), GlassUi.dp(context, 38)).apply {
                    marginEnd = GlassUi.dp(context, 12)
                }
            }
        )
        val verCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        verCol.addView(tv("نسخه فعلی ${BuildConfig.VERSION_NAME}", 14.5f, tokens.textPrimary, bold = true))
        val statusLabel = tv("اتصال به GitHub Releases برای بررسی نسخه جدید", 11.5f, tokens.textSecondary)
        updateStatusLabel = statusLabel
        verCol.addView(statusLabel)
        verRow.addView(verCol)
        updateCard.addView(verRow)

        val dlBar = progressBar(0f, isSuccess = false, heightDp = 7).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                GlassUi.dp(context, 7)
            ).apply {
                bottomMargin = GlassUi.dp(context, 12)
            }
        }
        updateProgressBar = dlBar
        updateCard.addView(dlBar)

        val checkBtn = GlassUi.glassButton(
            context = this,
            tokens = tokens,
            label = currentUpdateStatus,
            style = ButtonStyle.PRIMARY,
            icon = GlassIconType.UPDATE,
            minHeightDp = 48
        ) {
            updater.checkUpdate()
        }
        updateButtonView = checkBtn
        updateCard.addView(
            checkBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        contentContainer.addView(updateCard)
        syncUpdateProgressUi()

        // 4. Footer Identity
        contentContainer.addView(
            tv("SOLO SYSTEM  •  KEEP MOVING FORWARD", 10f, tokens.textMuted, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, GlassUi.dp(context, 14), 0, GlassUi.dp(context, 8))
            }
        )
    }

    private fun syncUpdateProgressUi() {
        val pct = currentDownloadPct
        val bar = updateProgressBar ?: return
        val label = updateStatusLabel ?: return
        if (pct != null) {
            bar.visibility = View.VISIBLE
            bar.setProgressFraction(pct / 100f)
            label.text = "در حال دریافت بسته بروزرسانی ($pct%)"
        } else {
            bar.visibility = View.GONE
            label.text = "اتصال به GitHub Releases برای بررسی نسخه جدید"
        }
    }

    // ---------- Shared UI Helpers ----------

    private fun tv(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    }

    private fun sectionHeader(eyebrow: String, subtitle: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                GlassUi.dp(context, 4),
                GlassUi.dp(context, 10),
                GlassUi.dp(context, 4),
                GlassUi.dp(context, 10)
            )
            addView(tv(eyebrow, 11f, tokens.textEyebrow, bold = true))
            if (subtitle.isNotEmpty()) {
                addView(tv(subtitle, 12.5f, tokens.textSecondary).apply {
                    setPadding(0, GlassUi.dp(context, 2), 0, 0)
                })
            }
        }
    }

    private fun metricCard(
        label: String,
        value: String,
        icon: GlassIconType,
        iconColor: Int,
        softBg: Int,
        softBorder: Int
    ): LinearLayout {
        val card = GlassUi.glassCard(this, tokens)
        val pad = GlassUi.dp(this, 14)
        card.setPadding(pad, pad, pad, pad)

        card.addView(GlassUi.iconContainer(this, icon, iconColor, softBg, softBorder, 36, 18))
        card.addView(tv(label, 10.5f, tokens.textMuted, bold = true).apply {
            setPadding(0, GlassUi.dp(context, 10), 0, GlassUi.dp(context, 2))
        })
        card.addView(tv(value, 21f, tokens.textPrimary, bold = true))
        return card
    }

    private fun addMetricRow(first: LinearLayout, second: LinearLayout) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(
            first,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = GlassUi.dp(this@MainActivity, 6)
                bottomMargin = GlassUi.dp(this@MainActivity, 12)
            }
        )
        row.addView(
            second,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = GlassUi.dp(this@MainActivity, 6)
                bottomMargin = GlassUi.dp(this@MainActivity, 12)
            }
        )
        contentContainer.addView(row)
    }

    private fun progressBar(fraction: Float, isSuccess: Boolean, heightDp: Int): GlassProgressBar {
        return GlassProgressBar(
            context = this,
            trackColor = tokens.progressTrack,
            fillStartColor = if (isSuccess) tokens.progressSuccessStart else tokens.progressFillStart,
            fillEndColor = if (isSuccess) tokens.progressSuccessEnd else tokens.progressFillEnd,
            initialProgress = fraction
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                GlassUi.dp(context, heightDp)
            )
        }
    }

    private fun hairlineDivider(): View {
        return View(this).apply {
            setBackgroundColor(tokens.dividerColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxOf(1, GlassUi.dp(context, 1))
            )
        }
    }

    private fun penaltyCard(message: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = GlassUi.dp(context, 14)
            setPadding(pad, pad, pad, pad)
            background = GlassUi.glassSurface(
                context = context,
                fillTop = tokens.warningSoftBg,
                fillBottom = tokens.warningSoftBg,
                borderColor = tokens.warningSoftBorder,
                highlightColor = tokens.cardBorderHighlight,
                cornerDp = tokens.cardCornerDp,
                hasSpecularSheen = false
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = GlassUi.dp(context, 12)
            }
        }
        card.addView(
            GlassUi.iconContainer(
                context = this,
                iconType = GlassIconType.WARNING,
                iconColor = tokens.warning,
                bgColor = tokens.warningSoftBg,
                borderColor = tokens.warningSoftBorder,
                boxSizeDp = 36,
                iconSizeDp = 18
            ).apply {
                layoutParams = LinearLayout.LayoutParams(GlassUi.dp(context, 36), GlassUi.dp(context, 36)).apply {
                    marginEnd = GlassUi.dp(context, 12)
                }
            }
        )
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(tv("هشدار سیستم", 13.5f, tokens.warning, bold = true))
        col.addView(tv(message, 12f, tokens.textSecondary).apply {
            setPadding(0, GlassUi.dp(context, 2), 0, 0)
        })
        card.addView(col)
        return card
    }

    private fun showThemedDialog(
        title: String,
        message: String,
        positiveText: String,
        negativeText: String? = null,
        icon: GlassIconType? = null,
        isWarning: Boolean = false,
        onPositive: (() -> Unit)? = null
    ) {
        if (isFinishing || isDestroyed) return
        activeDialog?.dismiss()
        activeDialog = GlassUi.showGlassDialog(
            context = this,
            tokens = tokens,
            title = title,
            message = message,
            positiveText = positiveText,
            negativeText = negativeText,
            icon = icon,
            isWarning = isWarning,
            onPositive = onPositive
        )
    }
}
