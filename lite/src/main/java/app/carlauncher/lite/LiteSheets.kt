package app.carlauncher.lite

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/** Full-screen opaque container with title, optional extra action button, and close button. */
private fun buildSheetFrame(
    context: Context,
    title: String,
    u: UiScale,
    palette: LitePalette,
    extraButton: View? = null,
    onClose: () -> Unit,
    body: View,
): LinearLayout {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(palette.bg)
        setPadding(u.px(36), u.px(20), u.px(36), u.px(20))
        isClickable = true
        isFocusable = true
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, u.px(18))
    }

    val titleView = makeText(context, title, u.spPx(32f), palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    header.addView(titleView)

    if (extraButton != null) {
        header.addView(
            extraButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = u.px(14)
            },
        )
    }

    val closeSize = u.px(60)
    val closeBtn = ImageView(context).apply {
        setImageDrawable(LiteVectorDrawable(LiteIcons.CLOSE, false, palette.ink))
        setPadding(u.px(15), u.px(15), u.px(15), u.px(15))
        background = rippleRounded(palette.tile, palette.ripple, u.px(16).toFloat())
        contentDescription = context.getString(R.string.close)
        setOnClickListener { onClose() }
    }
    header.addView(closeBtn, LinearLayout.LayoutParams(closeSize, closeSize))

    root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    return root
}

/**
 * Memory-efficient App Drawer / Slot Picker using native GridView ViewHolder recycling
 * and lazy 72x72 icon loading via [LiteIconCache].
 */
fun buildLiteAppDrawerView(
    context: Context,
    title: String,
    hint: String?,
    apps: List<LiteAppEntry>,
    u: UiScale,
    palette: LitePalette,
    scope: CoroutineScope,
    extraLabel: String?,
    onExtra: (() -> Unit)?,
    onPick: (LiteAppEntry) -> Unit,
    onClose: () -> Unit,
): View {
    val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    if (!hint.isNullOrBlank()) {
        container.addView(
            makeText(context, hint, u.spPx(18f), palette.dim).apply {
                setPadding(0, 0, 0, u.px(14))
            },
        )
    }

    val iconSize = u.px(72)
    val grid = GridView(context).apply {
        numColumns = 6
        horizontalSpacing = u.px(12)
        verticalSpacing = u.px(16)
        clipToPadding = false
        setPadding(0, 0, 0, u.px(24))
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    }

    class Holder(val icon: ImageView, val label: TextView) {
        var component: String? = null
        var job: Job? = null
    }

    grid.adapter = object : BaseAdapter() {
        override fun getCount(): Int = apps.size
        override fun getItem(position: Int): LiteAppEntry = apps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val itemView: LinearLayout
            val holder: Holder
            if (convertView is LinearLayout && convertView.tag is Holder) {
                itemView = convertView
                holder = convertView.tag as Holder
            } else {
                val img = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    clipRounded(u.px(18).toFloat())
                }
                val lbl = makeText(context, "", u.spPx(17f), palette.ink).apply {
                    gravity = Gravity.CENTER
                    setPadding(u.px(4), u.px(8), u.px(4), 0)
                }
                itemView = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(u.px(8), u.px(14), u.px(8), u.px(14))
                    background = rippleRounded(Color.TRANSPARENT, palette.ripple, u.px(18).toFloat())
                    addView(img, LinearLayout.LayoutParams(iconSize, iconSize))
                    addView(lbl, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                holder = Holder(img, lbl)
                itemView.tag = holder
            }

            val entry = apps[position]
            holder.label.text = entry.label
            holder.component = entry.component
            holder.job?.cancel()

            val cached = LiteIconCache.get(entry.component)
            if (cached != null) {
                holder.icon.setImageBitmap(cached)
            } else {
                holder.icon.setImageDrawable(roundedDrawable(palette.tile, u.px(18).toFloat()))
                val targetComp = entry.component
                holder.job = scope.launch {
                    val bmp = LiteIconCache.load(context, targetComp, 72)
                    if (holder.component == targetComp && bmp != null) {
                        holder.icon.setImageBitmap(bmp)
                    }
                }
            }
            itemView.setOnClickListener { onPick(entry) }
            return itemView
        }
    }

    container.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val extraBtn = if (extraLabel != null && onExtra != null) {
        makePillButton(context, extraLabel, u, palette.tile, palette.ink, palette.ripple, onClick = onExtra)
    } else null

    return buildSheetFrame(context, title, u, palette, extraBtn, onClose, container)
}

data class LiteSettingsCallbacks(
    val onAccent: (LiteAccent) -> Unit,
    val onThemeMode: (LiteThemeMode) -> Unit,
    val onCameraAlerts: (Boolean) -> Unit,
    val onCameraDist: (Int) -> Unit,
    val onCameraSound: (LiteCameraSound) -> Unit,
    val onTestCamera: () -> Unit,
    val onLanguage: (String) -> Unit,
    val onHideBar: (Boolean) -> Unit,
    val onAllowLocation: () -> Unit,
    val onAllowMusic: () -> Unit,
    val onSetHome: (Boolean) -> Unit,
    val onAutoOpen: () -> Unit,
    val onUnitSettings: () -> Unit,
    val onClearCache: () -> Unit,
    val onClose: () -> Unit,
)

fun buildLiteSettingsView(
    context: Context,
    prefs: LitePrefs,
    u: UiScale,
    palette: LitePalette,
    locationReady: Boolean,
    musicReady: Boolean,
    isHome: Boolean,
    opensItself: Boolean,
    cameraCount: Int,
    cameraLoading: Boolean,
    cb: LiteSettingsCallbacks,
): View {
    val accent = prefs.accent
    val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = true }
    val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, u.px(28))
    }

    fun addRow(labelRes: Int, buildControls: (LinearLayout) -> Unit) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(
                palette.card,
                u.px(18).toFloat(),
                if (palette.dark) 0 else 2,
                palette.border,
            )
            setPadding(u.px(22), u.px(16), u.px(22), u.px(16))
        }
        val title = makeText(context, context.getString(labelRes), u.spPx(20f), palette.ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val controlsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        buildControls(controls)
        controlsScroll.addView(controls)
        card.addView(title)
        card.addView(
            controlsScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = u.px(16)
            },
        )
        list.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = u.px(12)
            },
        )
    }

    fun addChoice(parent: LinearLayout, label: String, selected: Boolean, onClick: () -> Unit) {
        val btn = makePillButton(
            context,
            label,
            u,
            fillColor = if (selected) accent.color else palette.tile,
            textColor = if (selected) accent.on else palette.ink,
            rippleColor = palette.ripple,
            onClick = onClick,
        )
        parent.addView(
            btn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = u.px(8)
            },
        )
    }

    // 1. Accent presets
    addRow(R.string.accent) { row ->
        for ((name, preset) in LITE_PRESETS) {
            val selected = preset.color == accent.color
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(u.px(16), u.px(10), u.px(16), u.px(10))
                background = rippleRounded(
                    palette.tile,
                    palette.ripple,
                    u.px(14).toFloat(),
                    if (selected) u.px(3) else 0,
                    if (selected) palette.ink else Color.TRANSPARENT,
                )
                setOnClickListener { cb.onAccent(preset) }
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset.color)
                }
            }
            chip.addView(dot, LinearLayout.LayoutParams(u.px(20), u.px(20)).apply { marginEnd = u.px(10) })
            chip.addView(makeText(context, name, u.spPx(18f), palette.ink, bold = selected))
            row.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = u.px(8)
                },
            )
        }
    }

    // 2. Custom accent color hue bar
    addRow(R.string.custom_color) { row ->
        val bar = LiteHueBar(context, u) { color -> cb.onAccent(LiteAccent(color)) }
        row.addView(bar, LinearLayout.LayoutParams(u.px(340), u.px(44)))
    }

    // 3. Theme mode (Auto / Light / Dark)
    addRow(R.string.theme_mode) { row ->
        addChoice(row, context.getString(R.string.theme_auto), prefs.themeMode == LiteThemeMode.AUTO) { cb.onThemeMode(LiteThemeMode.AUTO) }
        addChoice(row, context.getString(R.string.theme_light), prefs.themeMode == LiteThemeMode.LIGHT) { cb.onThemeMode(LiteThemeMode.LIGHT) }
        addChoice(row, context.getString(R.string.theme_dark), prefs.themeMode == LiteThemeMode.DARK) { cb.onThemeMode(LiteThemeMode.DARK) }
    }

    // 4. Speed camera alerts
    addRow(R.string.camera_alerts) { row ->
        addChoice(row, context.getString(R.string.on), prefs.cameraAlerts) { cb.onCameraAlerts(true) }
        addChoice(row, context.getString(R.string.off), !prefs.cameraAlerts) { cb.onCameraAlerts(false) }
    }

    if (prefs.cameraAlerts) {
        addRow(R.string.camera_alert_dist) { row ->
            addChoice(row, context.getString(R.string.camera_dist_500), prefs.cameraAlertDist == 500) { cb.onCameraDist(500) }
            addChoice(row, context.getString(R.string.camera_dist_800), prefs.cameraAlertDist == 800) { cb.onCameraDist(800) }
            addChoice(row, context.getString(R.string.camera_dist_1200), prefs.cameraAlertDist == 1200) { cb.onCameraDist(1200) }
        }
        addRow(R.string.camera_sound_mode) { row ->
            addChoice(row, context.getString(R.string.camera_sound_beep), prefs.cameraSound == LiteCameraSound.BEEP_ONLY) { cb.onCameraSound(LiteCameraSound.BEEP_ONLY) }
            addChoice(row, context.getString(R.string.camera_sound_voice_beep), prefs.cameraSound == LiteCameraSound.VOICE_AND_BEEP) { cb.onCameraSound(LiteCameraSound.VOICE_AND_BEEP) }
            addChoice(row, context.getString(R.string.camera_sound_silent), prefs.cameraSound == LiteCameraSound.SILENT) { cb.onCameraSound(LiteCameraSound.SILENT) }
        }
        addRow(R.string.camera_test_row) { row ->
            val info = if (cameraLoading) context.getString(R.string.camera_loading) else context.getString(R.string.camera_loaded_count, cameraCount)
            row.addView(makeText(context, info, u.spPx(16f), palette.dim).apply { setPadding(0, 0, u.px(12), 0) })
            addChoice(row, context.getString(R.string.camera_test_btn), true) { cb.onTestCamera() }
        }
    }

    // 5. Language
    addRow(R.string.language) { row ->
        addChoice(row, "ไทย", prefs.language == "th") { cb.onLanguage("th") }
        addChoice(row, "English", prefs.language == "en") { cb.onLanguage("en") }
    }

    // 6. Top bar visibility
    addRow(R.string.top_bar) { row ->
        addChoice(row, context.getString(R.string.hide), prefs.hideBar) { cb.onHideBar(true) }
        addChoice(row, context.getString(R.string.show), !prefs.hideBar) { cb.onHideBar(false) }
    }

    // 7. Permissions
    addRow(R.string.perm_gps) { row ->
        addChoice(row, context.getString(if (locationReady) R.string.on else R.string.turn_on), locationReady) { cb.onAllowLocation() }
    }
    addRow(R.string.perm_music) { row ->
        addChoice(row, context.getString(if (musicReady) R.string.on else R.string.turn_on), musicReady) { cb.onAllowMusic() }
    }

    // 8. Home screen & Auto-open
    addRow(R.string.home_screen) { row ->
        addChoice(
            row,
            context.getString(if (isHome) R.string.stop_home else R.string.use_as_home),
            isHome,
        ) { cb.onSetHome(!isHome) }
        addChoice(row, context.getString(R.string.unit_settings), false) { cb.onUnitSettings() }
    }
    if (isHome) {
        addRow(R.string.auto_home) { row ->
            addChoice(row, context.getString(if (opensItself) R.string.on else R.string.turn_on), opensItself) { cb.onAutoOpen() }
        }
    }

    // 9. Live RAM Usage & Map Cache Manager
    addRow(R.string.ram_status_row) { row ->
        val ramMb = estimateAppRamMb(context)
        val cacheBytes = LiteTileStore.diskCacheBytes(context)
        val cacheStr = String.format(Locale.US, "%.1f MB", cacheBytes / (1024.0 * 1024.0))
        row.addView(
            makeText(context, context.getString(R.string.ram_usage_info, ramMb, cacheStr), u.spPx(16f), palette.dim).apply {
                setPadding(0, 0, u.px(12), 0)
            },
        )
        addChoice(row, context.getString(R.string.clear_cache_btn), false) { cb.onClearCache() }
    }

    // Credits & version footer
    list.addView(
        makeText(
            context,
            "${context.getString(R.string.credits)} · v${BuildConfig.VERSION_NAME}",
            u.spPx(15f),
            palette.dim,
            maxLines = 2,
        ).apply {
            setPadding(u.px(6), u.px(10), u.px(6), u.px(8))
        },
    )

    scroll.addView(list)
    return buildSheetFrame(context, context.getString(R.string.settings), u, palette, null, cb.onClose, scroll)
}

private fun estimateAppRamMb(context: Context): Int = runCatching {
    val am = context.getSystemService(ActivityManager::class.java)
    val info = am?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))?.firstOrNull()
    val pssKb = info?.totalPss ?: 0
    if (pssKb > 0) (pssKb / 1024).coerceAtLeast(1)
    else {
        val rt = Runtime.getRuntime()
        ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt().coerceAtLeast(1)
    }
}.getOrDefault(20)
