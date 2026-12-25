package app.cleanguard

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams

/** The opaque screen that hides explicit content. Main thread only. */
class Cover(private val service: AccessibilityService, private val onAction: (Action) -> Unit) {
    enum class Action { HOME, BACK, SKIP }

    private val windows = service.getSystemService(WindowManager::class.java)
    private val audio = service.getSystemService(AudioManager::class.java)
    // A permanent audio-focus request makes players pause, and they stay paused after the cover lifts.
    private val hush = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {}.build()
    private var view: View? = null

    fun show() {
        if (view != null) return
        val v = LayoutInflater.from(ContextThemeWrapper(service, R.style.App)).inflate(R.layout.cover, null)
        v.findViewById<View>(R.id.cover_home).setOnClickListener { onAction(Action.HOME) }
        v.findViewById<View>(R.id.cover_back).setOnClickListener { onAction(Action.BACK) }
        v.findViewById<View>(R.id.cover_skip).setOnClickListener { onAction(Action.SKIP) }
        val p = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Not focusable: the app underneath stays "active", so it can be checked again.
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE)
        p.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        windows.addView(v, p)
        view = v
        audio.requestAudioFocus(hush)
    }

    fun hide() {
        val v = view ?: return
        view = null
        windows.removeView(v)
        audio.abandonAudioFocusRequest(hush)
    }
}
