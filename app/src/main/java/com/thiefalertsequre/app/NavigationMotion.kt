package com.thiefalertsequre.app

import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Switches page content synchronously, then animates the newly visible page in.
 * No animation or timer is allowed to delay the navigation action itself.
 */
object NavigationMotion {
    fun zoom(view: View, changePage: () -> Unit) {
        view.animate().cancel()
        changePage()
        view.scaleX = 0.88f
        view.scaleY = 0.88f
        view.alpha = 0.55f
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
            .setDuration(170L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .withLayer()
            .start()
    }
}
