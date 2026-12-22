package com.quietedge.app.ui

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.quietedge.app.R
import android.content.Intent
import com.quietedge.app.core.AppVolumeBooster
import com.quietedge.app.core.GuardState
import com.quietedge.app.core.PermissionHelper
import com.quietedge.app.core.SystemLocksManager
import com.quietedge.app.data.AppBoostRule
import com.quietedge.app.data.BrightnessCurve
import com.quietedge.app.data.BrightnessScale
import com.quietedge.app.data.GuardConfig
import com.quietedge.app.data.LspConfig
import com.quietedge.app.data.LspPrefs
import com.quietedge.app.data.TimeoutPreset
import com.quietedge.app.data.TopZoneMode
import com.quietedge.app.databinding.ActivityMainBinding
import com.quietedge.app.databinding.ItemAppBoostRuleBinding
import com.quietedge.app.service.GuardTileService
import com.quietedge.app.service.LockTileService
import com.quietedge.app.xposed.LspModuleStatus
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var lspPrefs: LspPrefs
    private var isBindingUi = false
    private var previewLandscape = true
    private var maxMediaVolume = 15
    private var lastRenderedRuleKeys: List<String> = emptyList()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshPermissions() }

    private val stateListener = GuardState.Listener { config ->
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                renderConfig(config)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        lspPrefs = LspPrefs(this)

        applyWindowInsets()
        val (_, maxVol) = SystemLocksManager.getCurrentMediaVolume(this)
        maxMediaVolume = maxVol.coerceAtLeast(1)
        binding.sliderVolume.valueTo = maxMediaVolume.toFloat()

        wireControls()
        wireLspControls()
        renderConfig(GuardState.getConfig(this))
        renderLspConfig(lspPrefs.load())
        refreshPermissions()
    }

    override fun onStart() {
        super.onStart()
        GuardState.addListener(stateListener)
    }

    override fun onResume() {
        super.onResume()
        renderConfig(GuardState.getConfig(this))
        renderLspConfig(lspPrefs.load())
        refreshPermissions()
        GuardState.requestTileRefresh(this)
    }

    override fun onStop() {
        GuardState.removeListener(stateListener)
        super.onStop()
    }

    private fun applyWindowInsets() {
        val baseTop = binding.contentContainer.paddingTop
        val baseBottom = binding.contentContainer.paddingBottom
        val baseLeft = binding.contentContainer.paddingLeft
        val baseRight = binding.contentContainer.paddingRight

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.contentContainer.updatePadding(
                left = baseLeft + bars.left,
                top = baseTop + bars.top,
                right = baseRight + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun wireControls() = with(binding) {
        // Preview orientation chip
        btnPreviewOrient.setOnClickListener {
            tick(it)
            previewLandscape = !previewLandscape
            btnPreviewOrient.text = getString(
                if (previewLandscape) R.string.preview_orient_land else R.string.preview_orient_port
            )
            screenPreview.setState(GuardState.getConfig(this@MainActivity), previewLandscape)
        }

        // Master Overlay switch
        switchMasterOverlay.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.canDrawOverlays(this@MainActivity)) {
                isBindingUi = true
                button.isChecked = false
                isBindingUi = false
                toast(getString(R.string.msg_need_overlay_perm))
                startActivity(PermissionHelper.overlaySettingsIntent(this@MainActivity))
                return@setOnCheckedChangeListener
            }
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(overlayEnabled = checked) }
        }

        // Quick Settings tile preview cards (toggle directly in-app too!)
        tilePreviewGuard.setOnClickListener {
            tick(it)
            val current = GuardState.getConfig(this@MainActivity)
            if (!current.overlayEnabled && !PermissionHelper.canDrawOverlays(this@MainActivity)) {
                toast(getString(R.string.msg_need_overlay_perm))
                startActivity(PermissionHelper.overlaySettingsIntent(this@MainActivity))
                return@setOnClickListener
            }
            GuardState.update(this@MainActivity) { cfg ->
                cfg.copy(overlayEnabled = !cfg.overlayEnabled)
            }
        }

        tilePreviewLock.setOnClickListener {
            tick(it)
            val current = GuardState.getConfig(this@MainActivity)
            if (current.anyLockEnabled) {
                GuardState.update(this@MainActivity) { cfg ->
                    cfg.copy(
                        brightnessLockEnabled = false,
                        volumeLockEnabled = false,
                        timeoutLockEnabled = false
                    )
                }
            } else {
                val canWrite = PermissionHelper.canWriteSettings(this@MainActivity)
                val b = SystemLocksManager.getCurrentSystemBrightness(this@MainActivity)
                val (v, _) = SystemLocksManager.getCurrentMediaVolume(this@MainActivity)
                GuardState.update(this@MainActivity) { cfg ->
                    cfg.copy(
                        brightnessLockEnabled = canWrite,
                        lockedBrightness = b,
                        volumeLockEnabled = true,
                        lockedVolume = v,
                        timeoutLockEnabled = canWrite && cfg.tileIncludeTimeout
                    )
                }
                if (!canWrite) {
                    toast(getString(R.string.msg_need_write_perm))
                }
            }
        }

        btnAddTiles.setOnClickListener {
            tick(it)
            showAddTilesPrompt()
        }

        // Top guard zone mode pills
        segCorners.setOnClickListener { selectZoneMode(it, TopZoneMode.CORNERS) }
        segFull.setOnClickListener { selectZoneMode(it, TopZoneMode.FULL_TOP) }
        segLeft.setOnClickListener { selectZoneMode(it, TopZoneMode.LEFT_ONLY) }
        segRight.setOnClickListener { selectZoneMode(it, TopZoneMode.RIGHT_ONLY) }

        // Top height & width sliders
        sliderTopHeight.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val dp = value.roundToInt()
            tvTopHeightVal.text = "$dp dp"
            GuardState.update(this@MainActivity) { it.copy(topHeightDp = dp) }
        }

        sliderTopWidth.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val pct = value.roundToInt()
            tvTopWidthVal.text = "$pct%"
            GuardState.update(this@MainActivity) { it.copy(topWidthPercent = pct) }
        }

        switchPreviewTint.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(showPreviewTint = checked) }
        }

        switchAutoExpand.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(autoExpandShade = checked) }
            if (checked && !PermissionHelper.isShadeAccessibilityEnabled(this@MainActivity)) {
                startActivity(PermissionHelper.accessibilitySettingsIntent())
            }
        }

        // Side edge shields
        switchSideShield.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(sideShieldEnabled = checked) }
        }

        sliderSideWidth.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val dp = value.roundToInt()
            tvSideWidthVal.text = "$dp dp"
            GuardState.update(this@MainActivity) { it.copy(sideWidthDp = dp) }
        }

        switchAvoidBack.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(avoidBackGesture = checked) }
        }

        // Brightness lock
        switchBrightnessLock.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.canWriteSettings(this@MainActivity)) {
                isBindingUi = true
                button.isChecked = false
                isBindingUi = false
                toast(getString(R.string.msg_need_write_perm))
                startActivity(PermissionHelper.writeSettingsIntent(this@MainActivity))
                return@setOnCheckedChangeListener
            }
            tick(button)
            val currentB = SystemLocksManager.getCurrentSystemBrightness(this@MainActivity)
            GuardState.update(this@MainActivity) { cfg ->
                if (checked) cfg.copy(brightnessLockEnabled = true, lockedBrightness = currentB)
                else cfg.copy(brightnessLockEnabled = false)
            }
        }

        sliderBrightness.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val pct = value.roundToInt().coerceIn(1, 100)
            val cfg = GuardState.getConfig(this@MainActivity)
            val range = BrightnessScale.detectRange(this@MainActivity)
            val raw = BrightnessScale.percentToRaw(pct, range, cfg.brightnessCurve)
            tvBrightnessVal.text = "$pct%"
            tvBrightnessRaw.text = "系统原始值：$raw / ${range.max}"
            GuardState.update(this@MainActivity) { it.copy(lockedBrightness = raw) }
        }

        btnCaptureBrightness.setOnClickListener {
            tick(it)
            val range = BrightnessScale.detectRange(this@MainActivity)
            val b = BrightnessScale.readCurrentRaw(this@MainActivity, range)
            val cfg = GuardState.update(this@MainActivity) { it.copy(lockedBrightness = b) }
            val pct = BrightnessScale.rawToPercent(b, range, cfg.brightnessCurve)
            toast("已锁定当前亮度 $pct% ($b/${range.max})")
        }

        segCurveLog.setOnClickListener {
            tick(it)
            GuardState.update(this@MainActivity) { it.copy(brightnessCurve = BrightnessCurve.AOSP_LOG) }
        }
        segCurveLinear.setOnClickListener {
            tick(it)
            GuardState.update(this@MainActivity) { it.copy(brightnessCurve = BrightnessCurve.LINEAR) }
        }

        // Anti-glare dim overlay (touch-through)
        switchDimOverlay.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.canDrawOverlays(this@MainActivity)) {
                isBindingUi = true
                button.isChecked = false
                isBindingUi = false
                toast(getString(R.string.msg_need_overlay_perm))
                startActivity(PermissionHelper.overlaySettingsIntent(this@MainActivity))
                return@setOnCheckedChangeListener
            }
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(dimOverlayEnabled = checked) }
        }

        sliderDimPercent.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val pct = value.roundToInt().coerceIn(GuardConfig.MIN_DIM_PERCENT, GuardConfig.MAX_DIM_PERCENT)
            tvDimPercentVal.text = "$pct%"
            GuardState.update(this@MainActivity) { it.copy(dimOverlayPercent = pct) }
        }

        // Volume lock
        switchVolumeLock.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            val (curVol, _) = SystemLocksManager.getCurrentMediaVolume(this@MainActivity)
            GuardState.update(this@MainActivity) { cfg ->
                if (checked) cfg.copy(volumeLockEnabled = true, lockedVolume = curVol)
                else cfg.copy(volumeLockEnabled = false)
            }
        }

        sliderVolume.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val vol = value.roundToInt().coerceIn(0, maxMediaVolume)
            tvVolumeVal.text = "$vol/$maxMediaVolume"
            GuardState.update(this@MainActivity) { it.copy(lockedVolume = vol) }
        }

        btnCaptureVolume.setOnClickListener {
            tick(it)
            val (curVol, _) = SystemLocksManager.getCurrentMediaVolume(this@MainActivity)
            GuardState.update(this@MainActivity) { it.copy(lockedVolume = curVol) }
            toast("已记录当前音量 $curVol/$maxMediaVolume")
        }

        // Screen timeout lock
        switchTimeoutLock.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.canWriteSettings(this@MainActivity)) {
                isBindingUi = true
                button.isChecked = false
                isBindingUi = false
                toast(getString(R.string.msg_need_write_perm))
                startActivity(PermissionHelper.writeSettingsIntent(this@MainActivity))
                return@setOnCheckedChangeListener
            }
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(timeoutLockEnabled = checked) }
        }

        segTimeout15.setOnClickListener { selectTimeoutPreset(it, TimeoutPreset.MIN_15) }
        segTimeout30.setOnClickListener { selectTimeoutPreset(it, TimeoutPreset.MIN_30) }
        segTimeoutAlways.setOnClickListener { selectTimeoutPreset(it, TimeoutPreset.ALWAYS_ON) }

        switchTileIncludeTimeout.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(tileIncludeTimeout = checked) }
        }

        // Per-app volume boost
        switchAppBoost.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            GuardState.update(this@MainActivity) { it.copy(appBoostEnabled = checked) }
            if (checked && !PermissionHelper.isShadeAccessibilityEnabled(this@MainActivity)) {
                toast(getString(R.string.app_boost_need_access))
                startActivity(PermissionHelper.accessibilitySettingsIntent())
            }
        }

        btnAddBoostApp.setOnClickListener {
            tick(it)
            showBoostAppPicker()
        }

        // Permission rows
        rowPermOverlay.setOnClickListener {
            startActivity(PermissionHelper.overlaySettingsIntent(this@MainActivity))
        }
        rowPermWriteSettings.setOnClickListener {
            startActivity(PermissionHelper.writeSettingsIntent(this@MainActivity))
        }
        rowPermAccessibility.setOnClickListener {
            startActivity(PermissionHelper.accessibilitySettingsIntent())
        }
        rowPermNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        rowPermBattery.setOnClickListener {
            try {
                startActivity(PermissionHelper.ignoreBatteryOptimizationIntent(this@MainActivity))
            } catch (_: Throwable) {
                toast("请在系统设置中将本应用设为不受限制")
            }
        }

        // Hide Notification permission row below Android 13
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            rowPermNotification.visibility = View.GONE
            divPermNotif.visibility = View.GONE
        }
    }

    private fun renderConfig(config: GuardConfig) = with(binding) {
        isBindingUi = true
        try {
            // Header badge
            val isRunning = config.anyFeatureEnabled
            tvHeroBadge.text = getString(
                if (isRunning) R.string.hero_badge_active else R.string.hero_badge_idle
            )
            tvHeroBadge.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isRunning) R.color.gg_emerald else R.color.gg_text_secondary
                )
            )
            tvHeroBadge.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isRunning) R.color.gg_emerald_soft else R.color.gg_surface_alt
                )
            )

            // Live device preview
            screenPreview.setState(config, previewLandscape)

            // Switches
            switchMasterOverlay.isChecked = config.overlayEnabled
            switchPreviewTint.isChecked = config.showPreviewTint
            switchAutoExpand.isChecked = config.autoExpandShade
            switchSideShield.isChecked = config.sideShieldEnabled
            switchAvoidBack.isChecked = config.avoidBackGesture
            switchBrightnessLock.isChecked = config.brightnessLockEnabled
            switchVolumeLock.isChecked = config.volumeLockEnabled
            switchTimeoutLock.isChecked = config.timeoutLockEnabled
            switchTileIncludeTimeout.isChecked = config.tileIncludeTimeout

            // Top zone mode segmented pills
            styleSegment(segCorners, config.topZoneMode == TopZoneMode.CORNERS)
            styleSegment(segFull, config.topZoneMode == TopZoneMode.FULL_TOP)
            styleSegment(segLeft, config.topZoneMode == TopZoneMode.LEFT_ONLY)
            styleSegment(segRight, config.topZoneMode == TopZoneMode.RIGHT_ONLY)

            // Top dimensions
            val snappedHeight = (config.topHeightDp / 2f).roundToInt() * 2
            sliderTopHeight.value = snappedHeight.coerceIn(24, 96).toFloat()
            tvTopHeightVal.text = "${config.topHeightDp} dp"

            val snappedWidth = (config.topWidthPercent / 2f).roundToInt() * 2
            sliderTopWidth.value = snappedWidth.coerceIn(20, 50).toFloat()
            tvTopWidthVal.text = "${config.topWidthPercent}%"
            layoutTopWidth.visibility =
                if (config.topZoneMode == TopZoneMode.FULL_TOP) View.GONE else View.VISIBLE

            // Side details visibility
            val snappedSide = (config.sideWidthDp / 2f).roundToInt() * 2
            sliderSideWidth.value = snappedSide.coerceIn(
                GuardConfig.MIN_SIDE_WIDTH_DP,
                GuardConfig.MAX_SIDE_WIDTH_DP
            ).toFloat()
            tvSideWidthVal.text = "${config.sideWidthDp} dp"
            layoutSideDetails.alpha = if (config.sideShieldEnabled) 1f else 0.45f

            // Auto-expand hint
            val accessOk = PermissionHelper.isShadeAccessibilityEnabled(this@MainActivity)
            tvAutoExpandHint.text = getString(
                if (config.autoExpandShade && !accessOk) R.string.label_auto_expand_need
                else R.string.label_auto_expand_desc
            )
            tvAutoExpandHint.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (config.autoExpandShade && !accessOk) R.color.gg_amber
                    else R.color.gg_text_secondary
                )
            )

            // Brightness slider (1..100% in selected curve, mapped to real OEM range)
            val bRange = BrightnessScale.detectRange(this@MainActivity)
            val clampedRaw = bRange.clamp(config.lockedBrightness)
            val bPct = BrightnessScale.rawToPercent(clampedRaw, bRange, config.brightnessCurve)
                .coerceIn(1, 100)
            sliderBrightness.value = bPct.toFloat()
            tvBrightnessVal.text = "$bPct%"
            tvBrightnessRaw.text = "系统原始值：$clampedRaw / ${bRange.max}"
            styleSegment(segCurveLog, config.brightnessCurve == BrightnessCurve.AOSP_LOG)
            styleSegment(segCurveLinear, config.brightnessCurve == BrightnessCurve.LINEAR)

            // Anti-glare dim overlay
            switchDimOverlay.isChecked = config.dimOverlayEnabled
            sliderDimPercent.value = config.dimOverlayPercent
                .coerceIn(GuardConfig.MIN_DIM_PERCENT, GuardConfig.MAX_DIM_PERCENT)
                .toFloat()
            tvDimPercentVal.text = "${config.dimOverlayPercent}%"
            layoutDimSlider.alpha = if (config.dimOverlayEnabled) 1f else 0.45f

            // Volume slider
            val effectiveVol = if (config.lockedVolume >= 0) {
                config.lockedVolume.coerceIn(0, maxMediaVolume)
            } else {
                SystemLocksManager.getCurrentMediaVolume(this@MainActivity).first
                    .coerceIn(0, maxMediaVolume)
            }
            sliderVolume.value = effectiveVol.toFloat()
            tvVolumeVal.text = "$effectiveVol/$maxMediaVolume"

            // Timeout preset pills
            styleSegment(segTimeout15, config.timeoutPreset == TimeoutPreset.MIN_15)
            styleSegment(segTimeout30, config.timeoutPreset == TimeoutPreset.MIN_30)
            styleSegment(segTimeoutAlways, config.timeoutPreset == TimeoutPreset.ALWAYS_ON)

            // Live Quick Settings Tile preview cards
            styleTileCard(
                card = tilePreviewGuard,
                icon = ivTileGuardIcon,
                title = tvTileGuardTitle,
                sub = tvTileGuardSub,
                active = config.overlayEnabled,
                subText = getString(
                    if (config.overlayEnabled) R.string.tile_subtitle_on else R.string.tile_subtitle_off
                )
            )

            val lockSub = if (config.anyLockEnabled) {
                val parts = ArrayList<String>(2)
                if (config.brightnessLockEnabled) parts.add("亮$bPct%")
                if (config.volumeLockEnabled) parts.add("音$effectiveVol")
                parts.joinToString(" · ").ifEmpty { getString(R.string.tile_subtitle_locked) }
            } else {
                getString(R.string.tile_subtitle_unlocked)
            }
            styleTileCard(
                card = tilePreviewLock,
                icon = ivTileLockIcon,
                title = tvTileLockTitle,
                sub = tvTileLockSub,
                active = config.anyLockEnabled,
                subText = lockSub
            )

            // Per-app volume boost card
            switchAppBoost.isChecked = config.appBoostEnabled
            tvAppBoostHint.text = getString(
                if (config.appBoostEnabled && !accessOk) R.string.app_boost_need_access
                else R.string.app_boost_desc
            )
            tvAppBoostHint.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (config.appBoostEnabled && !accessOk) R.color.gg_amber
                    else R.color.gg_text_secondary
                )
            )
            val gainSupport = AppVolumeBooster.probeGainSupport()
            tvGainSupportBadge.text = getString(
                if (gainSupport == AppVolumeBooster.GainSupport.SUPPORTED) R.string.app_boost_gain_ok
                else R.string.app_boost_gain_fallback
            )
            tvGainSupportBadge.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (gainSupport == AppVolumeBooster.GainSupport.SUPPORTED) R.color.gg_emerald
                    else R.color.gg_amber
                )
            )
            tvBoostEmpty.visibility = if (config.appBoostRules.isEmpty()) View.VISIBLE else View.GONE
            renderBoostRules(config.appBoostRules)
        } finally {
            isBindingUi = false
        }
    }

    private fun refreshPermissions() = with(binding) {
        stylePermBadge(tvPermOverlayStatus, PermissionHelper.canDrawOverlays(this@MainActivity), optional = false)
        stylePermBadge(tvPermWriteStatus, PermissionHelper.canWriteSettings(this@MainActivity), optional = false)
        stylePermBadge(tvPermAccessStatus, PermissionHelper.isShadeAccessibilityEnabled(this@MainActivity), optional = true)
        stylePermBadge(tvPermNotifStatus, PermissionHelper.hasNotificationPermission(this@MainActivity), optional = true)
        stylePermBadge(tvPermBatteryStatus, PermissionHelper.isIgnoringBatteryOptimizations(this@MainActivity), optional = true)
    }

    private fun stylePermBadge(view: TextView, granted: Boolean, optional: Boolean) {
        val textRes = when {
            granted -> R.string.status_granted
            optional -> R.string.status_optional
            else -> R.string.status_missing
        }
        val fgRes = when {
            granted -> R.color.gg_emerald
            optional -> R.color.gg_text_secondary
            else -> R.color.gg_amber
        }
        val bgRes = when {
            granted -> R.color.gg_emerald_soft
            optional -> R.color.gg_surface_alt
            else -> R.color.gg_amber_soft
        }
        view.text = getString(textRes)
        view.setTextColor(ContextCompat.getColor(this, fgRes))
        view.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
    }

    private fun styleSegment(view: TextView, selected: Boolean) {
        if (selected) {
            view.setBackgroundResource(R.drawable.bg_segment_active)
            view.setTextColor(ContextCompat.getColor(this, R.color.gg_accent_text))
        } else {
            view.background = null
            view.setTextColor(ContextCompat.getColor(this, R.color.gg_text_secondary))
        }
    }

    private fun styleTileCard(
        card: View,
        icon: android.widget.ImageView,
        title: TextView,
        sub: TextView,
        active: Boolean,
        subText: String
    ) {
        val density = resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (active) R.color.gg_tile_active_bg else R.color.gg_tile_inactive_bg
                )
            )
            if (!active) {
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    ContextCompat.getColor(this@MainActivity, R.color.gg_stroke)
                )
            }
        }
        card.background = bg
        val fg = ContextCompat.getColor(
            this,
            if (active) R.color.gg_tile_active_fg else R.color.gg_text_primary
        )
        val subFg = if (active) {
            (fg and 0x00FFFFFF) or 0xCC000000.toInt()
        } else {
            ContextCompat.getColor(this, R.color.gg_text_secondary)
        }
        icon.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (active) R.color.gg_tile_active_fg else R.color.gg_tile_inactive_fg
            )
        )
        title.setTextColor(fg)
        sub.setTextColor(subFg)
        sub.text = subText
    }

    private fun selectZoneMode(view: View, mode: TopZoneMode) {
        tick(view)
        GuardState.update(this) { it.copy(topZoneMode = mode) }
    }

    private fun selectTimeoutPreset(view: View, preset: TimeoutPreset) {
        tick(view)
        GuardState.update(this) { it.copy(timeoutPreset = preset) }
    }

    private fun showAddTilesPrompt() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.section_tiles)
                .setMessage(R.string.msg_tile_manual)
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        val items = arrayOf(
            getString(R.string.tile_guard_label),
            getString(R.string.tile_lock_label)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.btn_add_tile)
            .setItems(items) { _, which ->
                if (which == 0) {
                    requestAddTile(
                        GuardTileService::class.java,
                        R.string.tile_guard_label,
                        R.drawable.ic_tile_guard
                    )
                } else {
                    requestAddTile(
                        LockTileService::class.java,
                        R.string.tile_lock_label,
                        R.drawable.ic_tile_lock
                    )
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun requestAddTile(serviceClass: Class<*>, labelRes: Int, iconRes: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val sbm = getSystemService(StatusBarManager::class.java) ?: return
        sbm.requestAddTileService(
            ComponentName(this, serviceClass),
            getString(labelRes),
            Icon.createWithResource(this, iconRes),
            mainExecutor
        ) { resultCode ->
            when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    toast(getString(R.string.msg_tile_added))
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    toast(getString(R.string.msg_tile_exists))
                else -> Unit
            }
        }
    }

    private fun renderBoostRules(rules: List<AppBoostRule>) {
        val container = binding.containerBoostRules
        val keys = rules.map { it.packageName }
        if (keys == lastRenderedRuleKeys && container.childCount == rules.size) {
            // Update slider labels without recreating views mid-drag.
            rules.forEachIndexed { index, rule ->
                val child = container.getChildAt(index) ?: return@forEachIndexed
                val row = ItemAppBoostRuleBinding.bind(child)
                val targetLabel = if (rule.targetVolume < 0) "保持当前" else "${rule.targetVolume}/$maxMediaVolume"
                row.tvRuleVolVal.text = targetLabel
                row.tvRuleGainVal.text = "+${rule.loudnessGainMb / 100} dB"
            }
            return
        }

        lastRenderedRuleKeys = keys
        container.removeAllViews()

        for (rule in rules) {
            val row = ItemAppBoostRuleBinding.inflate(layoutInflater, container, false)
            row.tvRuleAppName.text = rule.label
            row.tvRulePackage.text = rule.packageName

            row.sliderRuleVol.valueFrom = -1f
            row.sliderRuleVol.valueTo = maxMediaVolume.toFloat()
            row.sliderRuleVol.value = rule.targetVolume.coerceIn(-1, maxMediaVolume).toFloat()
            row.tvRuleVolVal.text = if (rule.targetVolume < 0) "保持当前" else "${rule.targetVolume}/$maxMediaVolume"

            val gainDb = (rule.loudnessGainMb / 100).coerceIn(0, 12)
            row.sliderRuleGain.value = gainDb.toFloat()
            row.tvRuleGainVal.text = "+$gainDb dB"

            row.sliderRuleVol.addOnChangeListener { _, value, fromUser ->
                if (!fromUser || isBindingUi) return@addOnChangeListener
                val target = value.roundToInt().coerceIn(-1, maxMediaVolume)
                row.tvRuleVolVal.text = if (target < 0) "保持当前" else "$target/$maxMediaVolume"
                updateBoostRule(rule.packageName) { it.copy(targetVolume = target) }
            }

            row.sliderRuleGain.addOnChangeListener { _, value, fromUser ->
                if (!fromUser || isBindingUi) return@addOnChangeListener
                val db = value.roundToInt().coerceIn(0, 12)
                row.tvRuleGainVal.text = "+$db dB"
                updateBoostRule(rule.packageName) { it.copy(loudnessGainMb = db * 100) }
            }

            row.btnRemoveRule.setOnClickListener {
                tick(it)
                GuardState.update(this) { cfg ->
                    cfg.copy(appBoostRules = cfg.appBoostRules.filterNot { r -> r.packageName == rule.packageName })
                }
            }

            container.addView(row.root)
        }
    }

    private fun updateBoostRule(packageName: String, transform: (AppBoostRule) -> AppBoostRule) {
        GuardState.update(this) { cfg ->
            cfg.copy(
                appBoostRules = cfg.appBoostRules.map { rule ->
                    if (rule.packageName == packageName) transform(rule) else rule
                }
            )
        }
    }

    private fun showBoostAppPicker() {
        val existingPkgs = GuardState.getConfig(this).appBoostRules.map { it.packageName }.toSet()
        val pm = packageManager
        val selfPkg = packageName

        Thread {
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(launcherIntent, 0)
            val apps = resolved
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == selfPkg || pkg in existingPkgs) return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
                    pkg to label
                }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (apps.isEmpty()) {
                    toast("没有更多可添加的应用")
                    return@runOnUiThread
                }
                val labels = apps.map { "${it.second}\n${it.first}" }.toTypedArray()
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.btn_add_app)
                    .setItems(labels) { _, which ->
                        val (pkg, label) = apps[which]
                        val defaultTargetVol = (maxMediaVolume * 0.8f).roundToInt().coerceIn(0, maxMediaVolume)
                        val newRule = AppBoostRule(
                            packageName = pkg,
                            label = label,
                            targetVolume = defaultTargetVol,
                            loudnessGainMb = AppBoostRule.DEFAULT_GAIN_MB
                        )
                        GuardState.update(this) { cfg ->
                            cfg.copy(
                                appBoostEnabled = true,
                                appBoostRules = cfg.appBoostRules + newRule
                            )
                        }
                        if (!PermissionHelper.isShadeAccessibilityEnabled(this)) {
                            toast(getString(R.string.app_boost_need_access))
                        } else {
                            toast("已添加「$label」")
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }.start()
    }

    private fun wireLspControls() = with(binding) {
        switchLspBrightness.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            updateLspConfig { it.copy(blockWindowBrightness = checked) }
        }
        switchLspFocusMulti.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            updateLspConfig { it.copy(keepFocusInMultiWindow = checked) }
        }
        switchLspAutoPause.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            updateLspConfig { it.copy(blockAutoPause = checked) }
        }
        switchLspFocusAlways.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            updateLspConfig { it.copy(keepFocusAlways = checked) }
        }
        switchLspAudioFocus.setOnCheckedChangeListener { button, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            tick(button)
            updateLspConfig { it.copy(blockAudioFocusLoss = checked) }
        }
        sliderLspVolume.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val pct = value.roundToInt().coerceIn(
                LspConfig.MIN_VOLUME_PERCENT,
                LspConfig.MAX_VOLUME_PERCENT
            )
            tvLspVolumeVal.text = "$pct%"
            updateLspConfig { it.copy(audioVolumeBoostPercent = pct) }
        }
        sliderLspGain.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isBindingUi) return@addOnChangeListener
            val db = value.roundToInt().coerceIn(LspConfig.MIN_GAIN_DB, LspConfig.MAX_GAIN_DB)
            tvLspGainVal.text = "+$db dB"
            updateLspConfig { it.copy(audioGainDb = db) }
        }
    }

    private fun updateLspConfig(transform: (LspConfig) -> LspConfig) {
        val updated = lspPrefs.save(transform(lspPrefs.load()))
        renderLspConfig(updated)
    }

    private fun renderLspConfig(cfg: LspConfig) = with(binding) {
        val active = LspModuleStatus.isActivated()
        tvLspStatusBadge.text = getString(
            if (active) R.string.lsp_status_active else R.string.lsp_status_inactive
        )
        tvLspStatusBadge.setTextColor(
            ContextCompat.getColor(
                this@MainActivity,
                if (active) R.color.gg_emerald else R.color.gg_amber
            )
        )
        tvLspStatusBadge.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this@MainActivity,
                if (active) R.color.gg_emerald_soft else R.color.gg_amber_soft
            )
        )
        tvLspTip.text = getString(if (active) R.string.lsp_active_tip else R.string.lsp_inactive_tip)

        isBindingUi = true
        try {
            switchLspBrightness.isChecked = cfg.blockWindowBrightness
            switchLspFocusMulti.isChecked = cfg.keepFocusInMultiWindow
            switchLspAutoPause.isChecked = cfg.blockAutoPause
            switchLspFocusAlways.isChecked = cfg.keepFocusAlways
            switchLspAudioFocus.isChecked = cfg.blockAudioFocusLoss

            val snappedVol = ((cfg.audioVolumeBoostPercent / 10f).roundToInt() * 10)
                .coerceIn(LspConfig.MIN_VOLUME_PERCENT, LspConfig.MAX_VOLUME_PERCENT)
            sliderLspVolume.value = snappedVol.toFloat()
            tvLspVolumeVal.text = "${cfg.audioVolumeBoostPercent}%"

            sliderLspGain.value = cfg.audioGainDb
                .coerceIn(LspConfig.MIN_GAIN_DB, LspConfig.MAX_GAIN_DB)
                .toFloat()
            tvLspGainVal.text = "+${cfg.audioGainDb} dB"
        } finally {
            isBindingUi = false
        }
    }

    private fun tick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
