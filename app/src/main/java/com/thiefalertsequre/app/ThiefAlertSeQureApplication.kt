package com.thiefalertsequre.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log

/**
 * Applies the owner's persisted palette to every Activity window after its view
 * hierarchy is created. ThemeActivity is excluded because it intentionally
 * renders an isolated, unapplied preview until the owner taps Apply.
 */
class ThiefAlertSeQureApplication : Application(), Application.ActivityLifecycleCallbacks {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is ThemeActivity || activity.isFinishing || activity.isDestroyed) return
        runCatching {
            ThemeRuntime.apply(activity, activity.window.decorView)
        }.onFailure {
            Log.e("ThiefAlertSeQure", "Could not apply the selected app theme", it)
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
