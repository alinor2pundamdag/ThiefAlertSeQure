package com.thiefalertsequre.app

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton

/** Shared five-destination navigation for normal application screens. */
object DashboardNavigation {
    const val HOME = "home"
    const val PROTECT = "protect"
    const val DEVICES = "devices"
    const val RECORDS = "records"
    const val SETTINGS = "settings"
    const val EXTRA_PAGE = "dashboard_navigation_page"

    private const val PREFS = "dashboard_navigation_v2"
    private const val KEY_SELECTED = "selected_tab"
    private const val KEY_MAIN_PAGE = "main_page"

    fun mainPage(activity: FragmentActivity): String =
        SafePreferences.string(activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE), KEY_MAIN_PAGE, HOME)
            ?.takeIf { it == HOME || it == PROTECT } ?: HOME

    fun selectMainPage(activity: FragmentActivity, page: String) {
        if (page != HOME && page != PROTECT) return
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MAIN_PAGE, page)
            .putString(KEY_SELECTED, page)
            .apply()
    }

    private fun saveSelected(activity: FragmentActivity, key: String) {
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, key)
            .apply()
    }

    fun createBar(
        activity: FragmentActivity,
        selectedKey: String,
        onSelect: (String) -> Unit
    ): LinearLayout {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 4))
            setBackgroundColor(activity.getColor(R.color.tas_surface))
            contentDescription = "Primary app navigation"
        }
        listOf(
            HOME to "Home",
            PROTECT to "Protect",
            DEVICES to "Devices",
            RECORDS to "Records",
            SETTINGS to "Settings"
        ).forEach { (key, title) ->
            val button = MaterialButton(activity).apply {
                tag = key
                text = title
                isAllCaps = false
                setTextSize(11f)
                minHeight = dp(activity, 48)
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                cornerRadius = dp(activity, 10)
                setPadding(dp(activity, 2), 0, dp(activity, 2), 0)
                setOnClickListener { onSelect(key) }
            }
            bar.addView(button, LinearLayout.LayoutParams(0, dp(activity, 50), 1f).apply {
                marginStart = dp(activity, 2)
                marginEnd = dp(activity, 2)
            })
        }
        updateSelection(bar, selectedKey)
        return bar
    }

    fun updateSelection(bar: View, selectedKey: String) {
        if (bar !is LinearLayout) return
        val palette = ThemeStore.get(bar.context)
        for (index in 0 until bar.childCount) {
            val button = bar.getChildAt(index) as? MaterialButton ?: continue
            val active = button.tag == selectedKey
            button.isSelected = active
            button.contentDescription = button.text.toString() + if (active) ", selected" else ", not selected"
            button.strokeWidth = dp(bar.context, if (active) 2 else 1)
            button.strokeColor = android.content.res.ColorStateList.valueOf(palette.primary)
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (active) palette.primary else palette.variant
            )
            button.setTextColor(if (active) palette.onPrimary else palette.text)
        }
    }

    fun navigate(activity: FragmentActivity, key: String) {
        if (key !in setOf(HOME, PROTECT, DEVICES, RECORDS, SETTINGS)) return
        if (key == HOME || key == PROTECT) selectMainPage(activity, key) else saveSelected(activity, key)
        val destination = when (key) {
            HOME, PROTECT -> Intent(activity, MainActivity::class.java).putExtra(EXTRA_PAGE, key)
            DEVICES -> Intent(activity, DeviceIntelligenceActivity::class.java)
            RECORDS -> Intent(activity, LocalTamperHistoryActivity::class.java)
            SETTINGS -> Intent(activity, SettingsDirectoryActivity::class.java)
            else -> return
        }
        destination.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        activity.startActivity(destination)
        // Explicitly apply the zoom transition to tab launches; do not rely only on theme defaults.
        activity.overridePendingTransition(R.anim.activity_zoom_open_enter, R.anim.activity_zoom_open_exit)
    }

    private fun isRootDestination(activity: FragmentActivity, key: String): Boolean = when (key) {
        DEVICES -> activity is DeviceIntelligenceActivity
        RECORDS -> activity is LocalTamperHistoryActivity
        SETTINGS -> activity is SettingsDirectoryActivity
        else -> false
    }

    fun wrap(activity: FragmentActivity, content: View, selectedKey: String): LinearLayout {
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(activity.getColor(R.color.tas_background))
        }
        shell.addView(content, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        shell.addView(createBar(activity, selectedKey) { key ->
            if (key != selectedKey || !isRootDestination(activity, key)) {
                navigate(activity, key)
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return shell
    }

    private fun dp(context: Context, value: Int) =
        (value * context.resources.displayMetrics.density).toInt()
}
