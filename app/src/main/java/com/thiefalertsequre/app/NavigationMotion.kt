package com.thiefalertsequre.app

import android.view.View

/**
 * Short, non-blocking zoom transition for page changes inside an existing Activity.
 * Activity window animations alone do not run when only child visibility changes.
 */
object NavigationMotion {
    fun zoom(view: View, changePage: () -> Unit) {
        view.animate().cancel()
        if (AppearanceStudioStore.reduceMotion(view.context)) {
            changePage()
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
            return
        }
        view.animate()
            .scaleX(0.965f)
            .scaleY(0.965f)
            .alpha(0.72f)
            .setDuration(65L)
            .withEndAction {
                changePage()
                view.scaleX = 0.965f
                view.scaleY = 0.965f
                view.alpha = 0.72f
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(105L)
                    .start()
            }
            .start()
    }
}
