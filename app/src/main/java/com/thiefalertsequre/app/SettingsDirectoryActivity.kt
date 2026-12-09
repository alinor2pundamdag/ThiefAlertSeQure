package com.thiefalertsequre.app

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class SettingsDirectoryActivity : FragmentActivity() {
    private data class Destination(
        val title: String,
        val detail: String,
        val group: String,
        val target: String,
        val section: String? = null
    )

    private val destinations = listOf(
        Destination("Alarm display", "Lock-screen and full-screen behavior", "Protection", "settings", SettingsActivity.SECTION_ALARM_DISPLAY),
        Destination("Flash alert", "Flash enable, pattern and timing", "Protection", "settings", SettingsActivity.SECTION_FLASH),
        Destination("Main alarm audio", "Primary alarm tone and custom audio", "Protection", "settings", SettingsActivity.SECTION_SOUNDS),
        Destination("Secondary alert audio", "Secondary warning tone and theft alarm", "Protection", "settings", SettingsActivity.SECTION_SECONDARY_SOUND),
        Destination("Haptics", "Vibration and pattern controls", "Protection", "settings", SettingsActivity.SECTION_HAPTICS),
        Destination("Charger monitor", "Enable or pause background charger monitoring", "Protection", "settings", SettingsActivity.SECTION_MONITOR),
        Destination("Motion alert", "Independent motion trigger and sensitivity", "Protection", "settings", SettingsActivity.SECTION_MOTION),
        Destination("Battery alert", "Battery threshold notification and level", "Protection", "settings", SettingsActivity.SECTION_BATTERY),
        Destination("Bypass Charging", "Certified OEM support and state", "Protection", "settings", SettingsActivity.SECTION_BYPASS),
        Destination("Background reliability", "Battery, OEM and app-launch controls", "Protection", "settings", SettingsActivity.SECTION_BACKGROUND),
        Destination("Device readiness", "Verified setup and capability summary", "Device", "settings", SettingsActivity.SECTION_DEVICES),
        Destination("Bluetooth center", "Trusted accessories and controller", "Device", "bluetooth"),
        Destination("Device intelligence", "Android, hardware and compatibility", "Device", "intelligence"),
        Destination("Notifications & channels", "App permission and alarm notification channel", "Device", "settings", SettingsActivity.SECTION_NOTIFICATIONS),
        Destination("Alarm scheduling", "Exact alarm and full-screen system access", "Device", "settings", SettingsActivity.SECTION_ALARM_ACCESS),
        Destination("My Permissions", "Runtime permissions, special access and live status", "Device", "permissions"),
        Destination("Background & DND", "Battery restrictions and Do Not Disturb", "Device", "settings", SettingsActivity.SECTION_BACKGROUND_SYSTEM),
        Destination("Screen lock & admin", "Secure credential and optional device admin", "Device", "settings", SettingsActivity.SECTION_SECURITY),
        Destination("Alarm volume", "Android alarm stream and sound settings", "Device", "settings", SettingsActivity.SECTION_AUDIO),
        Destination("Official updates", "Manual release check and verification", "Device", "settings", SettingsActivity.SECTION_UPDATES),
        Destination("Appearance Studio", "Themes, icons and personalization", "Device", "themes"),
        Destination("About & legal", "Version, privacy and terms", "Device", "about"),
        Destination("Tamper history", "Authenticated local event records", "Privacy", "history"),
        Destination("Evidence vault", "Encrypted evidence and camera photos", "Privacy", "settings", SettingsActivity.SECTION_EVIDENCE),
        Destination("Backup & restore", "Encrypted evidence and configuration", "Privacy", "settings", SettingsActivity.SECTION_BACKUP),
        Destination("Location snapshots", "Owner-requested one-time location", "Privacy", "settings", SettingsActivity.SECTION_LOCATION),
        Destination("Privacy & data", "Local data handling and notice", "Privacy", "settings", SettingsActivity.SECTION_PRIVACY)
    )

    private val palette: ThemePalette get() = ThemeStore.get(this)
    private var selectedGroup = "Protection"
    private lateinit var search: EditText
    private lateinit var tabs: LinearLayout
    private lateinit var grid: GridLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::tabs.isInitialized) ThemeRuntime.apply(this, window.decorView)
    }

    private fun render() {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(10))
            setBackgroundColor(palette.background)
        }
        shell.addView(TextView(this).apply {
            text = "SETTINGS DIRECTORY"
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(palette.primary)
        })
        shell.addView(TextView(this).apply {
            text = "Find a setting"
            textSize = 28f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.text)
        }.markAsPageHeading())
        shell.addView(TextView(this).apply {
            text = "Each category opens its own focused screen."
            textSize = 13f
            setTextColor(palette.muted)
        })
        search = EditText(this).apply {
            hint = "Search settings"
            setSingleLine(true)
            textSize = 15f
            setTextColor(palette.text)
            setHintTextColor(palette.muted)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            contentDescription = "Search settings categories"
        }
        shell.addView(search, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        ).apply { topMargin = dp(12); bottomMargin = dp(10) })

        tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        shell.addView(tabs, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val scroll = ScrollView(this).apply { isFillViewport = true }
        grid = GridLayout(this).apply {
            columnCount = 2
            useDefaultMargins = false
            setPadding(0, dp(8), 0, dp(8))
        }
        scroll.addView(grid)
        shell.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        val navigationShell = DashboardNavigation.wrap(this, shell, DashboardNavigation.SETTINGS)
        setContentView(navigationShell)
        AndroidDeviceCompatibility.applySystemBarInsets(navigationShell)
        ThemeRuntime.apply(this, navigationShell)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderDestinations(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderTabs()
        renderDestinations("")
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        listOf("Protection", "Device", "Privacy").forEach { group ->
            val tab = MaterialButton(this).apply {
                text = group
                isAllCaps = false
                setTextSize(11f)
                minHeight = dp(42)
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                cornerRadius = dp(12)
                setPadding(dp(4), 0, dp(4), 0)
                val active = selectedGroup == group
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    if (active) palette.primary else palette.variant
                )
                setTextColor(if (active) palette.onPrimary else palette.text)
                setOnClickListener {
                    if (selectedGroup == group) return@setOnClickListener
                    NavigationMotion.zoom(grid) {
                        selectedGroup = group
                        renderTabs()
                        renderDestinations(search.text?.toString().orEmpty())
                    }
                }
            }
            tabs.addView(tab, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(4)
            })
        }
    }

    private fun renderDestinations(query: String) {
        grid.removeAllViews()
        val normalized = query.trim().lowercase()
        val entries = if (normalized.isEmpty()) {
            destinations.filter { it.group == selectedGroup }
        } else {
            destinations.filter {
                (it.title + " " + it.detail + " " + it.group).lowercase().contains(normalized)
            }
        }
        if (entries.isEmpty()) {
            grid.addView(TextView(this).apply {
                text = "No matching settings. Try another search."
                textSize = 14f
                setTextColor(palette.muted)
                setPadding(dp(12), dp(24), dp(12), dp(24))
            }, GridLayout.LayoutParams().apply {
                width = GridLayout.LayoutParams.MATCH_PARENT
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(0, 2)
            })
            return
        }
        entries.forEach { entry ->
            val card = MaterialCardView(this).apply {
                radius = dp(16).toFloat()
                minimumHeight = dp(96)
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = palette.variant
                setCardBackgroundColor(palette.surface)
                isClickable = true
                isFocusable = true
                setOnClickListener { openDestination(entry) }
            }
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            content.addView(TextView(this).apply {
                text = entry.title
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(palette.text)
            })
            content.addView(TextView(this).apply {
                text = entry.detail
                textSize = 12f
                setTextColor(palette.muted)
                setPadding(0, dp(5), 0, 0)
            })
            card.addView(content)
            grid.addView(card, GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                rowSpec = GridLayout.spec(GridLayout.UNDEFINED)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
    }

    private fun openDestination(entry: Destination) {
        val intent = when (entry.target) {
            "settings" -> Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_SECTION, entry.section)
            "permissions" -> Intent(this, MyPermissionsActivity::class.java)
            "bluetooth" -> Intent(this, BluetoothCenterActivity::class.java)
            "intelligence" -> Intent(this, DeviceIntelligenceActivity::class.java)
            "themes" -> Intent(this, ThemeActivity::class.java)
            "about" -> Intent(this, AboutActivity::class.java)
            "history" -> Intent(this, LocalTamperHistoryActivity::class.java)
            else -> return
        }
        startActivity(intent)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
