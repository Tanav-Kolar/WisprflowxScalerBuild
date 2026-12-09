package app.showhow

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Read-only: this service never performs actions or gestures on the user's behalf. */
class ShowhowService : AccessibilityService() {
    companion object {
        /** Live connection state of the service (true while bound and running). */
        var isConnected by mutableStateOf(false)
            private set

        /** Debug-only screen-tree / click logcat toggle; kept in memory so it resets to off on restart. */
        var dumpTree by mutableStateOf(false)
    }

    private lateinit var bubble: Bubble
    private val volumeDown = VolumePressCounter()
    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            if (::bubble.isInitialized) bubble.show()
            openSheet()
        }
    }

    override fun onServiceConnected() {
        isConnected = true
        bubble = Bubble(
            this,
            onTap = ::openSheet,
            onHidden = { Toast.makeText(this, R.string.bubble_hidden_message, Toast.LENGTH_LONG).show() },
        )
        bubble.show()
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            volumeDown.onPress(event.eventTime)
        ) {
            if (::bubble.isInitialized) bubble.show() // no-op if already visible
            openSheet()
        }
        return false // never consume: the volume must still change
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (::bubble.isInitialized) bubble.reposition()
    }

    // NEEDS CLARIFICATION: tap logging (SHOWHOW_CLICK) is gated by the same debug switch as the tree dump.
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!BuildConfig.DEBUG || !dumpTree) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> TreeDump.tree(rootInActiveWindow)
            AccessibilityEvent.TYPE_VIEW_CLICKED -> TreeDump.click(event)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        if (::bubble.isInitialized) bubble.hide()
        super.onDestroy()
    }

    private fun openSheet() {
        startActivity(Intent(this, ListenSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
