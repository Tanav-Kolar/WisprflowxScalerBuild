package app.showhow

import android.content.Context

// The only things stored on the device: the debug switch and (later) the bubble position.
object Prefs {
    private const val FILE = "showhow"
    const val KEY_DUMP_TREE = "dump_tree"

    fun get(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
