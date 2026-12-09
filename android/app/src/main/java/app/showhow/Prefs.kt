package app.showhow

import android.content.Context

// The only thing stored on the device: the bubble position.
object Prefs {
    private const val FILE = "showhow"
    const val KEY_BUBBLE_RIGHT = "bubble_right"
    const val KEY_BUBBLE_Y = "bubble_y"

    fun get(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
