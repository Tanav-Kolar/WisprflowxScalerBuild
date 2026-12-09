package app.showhow

import android.content.Context

// The only things stored on the device: the debug switch and (later) the bubble position.
object Prefs {
    private const val FILE = "showhow"
    const val KEY_DUMP_TREE = "dump_tree"
    const val KEY_BUBBLE_RIGHT = "bubble_right"
    const val KEY_BUBBLE_Y = "bubble_y"

    fun get(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
