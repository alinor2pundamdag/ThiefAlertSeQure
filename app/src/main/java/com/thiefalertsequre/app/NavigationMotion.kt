package com.thiefalertsequre.app

import android.view.View

/**
 * Switches page content synchronously, then animates the newly visible page in.
 * No animation or timer is allowed to delay the navigation action itself.
 */
object NavigationMotion {
    fun zoom(view: View, changePage: () -> Unit) {
        view.animate().cancel()
        changePage()
        view.scaleX = 0.965f
        view.scaleY = 0.965f
        view.alpha = 0.72f
        if (AppearanceStudioStore.reduceMotion(view.context)) {
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
            return
        }
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(90L)
            .start()
    }
}
