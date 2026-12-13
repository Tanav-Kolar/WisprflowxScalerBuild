package app.showhow

import android.content.Context
import android.util.Log

/** Loads bundled guided flows from Android assets (sourced directly from `/flows`). */
object FlowAssets {
    private const val TAG = "SHOWHOW_FLOWS"

    fun loadAll(context: Context): List<Flow> {
        val assetManager = context.assets
        val names = assetManager.list("")
            ?.filter { it.endsWith(".json") && !it.endsWith(".schema.json") }
            ?.sorted()
            .orEmpty()

        return names.mapNotNull { fileName ->
            try {
                val raw = assetManager.open(fileName).bufferedReader().use { it.readText() }
                FlowParser.parse(raw)
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Failed to parse flow asset: $fileName", e)
                null
            }
        }
    }

    /** Regular user-facing offline guides (excludes internal practice-* flows). */
    fun loadUserFlows(context: Context): List<Flow> =
        loadAll(context).filterNot { it.id.startsWith("practice-") }

    fun loadPracticeFlow(context: Context, id: String): Flow? =
        loadAll(context).firstOrNull { it.id == id }
}
