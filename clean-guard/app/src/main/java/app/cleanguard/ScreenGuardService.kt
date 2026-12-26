package app.cleanguard

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.util.concurrent.Executor

/**
 * Watches the app in front and covers it when the words or pictures are explicit.
 * Reading and decisions happen on [worker]; the picture model runs on [eyes], so a slow picture
 * check never delays the rest.
 */
class ScreenGuardService : AccessibilityService() {
    private lateinit var store: Store
    private lateinit var scorer: TextScorer
    private lateinit var cover: Cover
    private lateinit var worker: Handler
    private lateinit var eyes: Handler
    private val main by lazy { Handler(mainLooper) }
    private var model: ImageModel? = null // eyes thread only
    private var exempt = emptySet<String>()

    // Worker thread only.
    private var nextScanAt = Long.MAX_VALUE
    private var coveredApp: String? = null
    private var recheck = false
    private var lastShotAt = 0L
    private var shotRunningSince = 0L
    private var checking = false // one picture at a time, however slow the phone
    private var lastLook: IntArray? = null
    private var lastWatchdogAt = 0L
    private var lastBounceAt = 0L

    override fun onServiceConnected() {
        store = Store.get(this)
        scorer = assets.open("terms.txt").bufferedReader().useLines { TextScorer(it) }
        cover = Cover(this, ::onCoverAction)
        worker = Handler(HandlerThread("guard").apply { start() }.looper)
        eyes = Handler(HandlerThread("eyes").apply { start() }.looper)
        eyes.post {
            try { model = ImageModel(this) } catch (e: Throwable) {
                Log.e(TAG, "picture model failed to load", e)
                Notices.problem(this, R.string.problem_model)
            }
        }
        exempt = findExemptApps()
        connected = true
        instance = this
        schedule(0)
    }

    /** Apps that are never scanned: home screen, keyboards, phone, and this app. */
    private fun findExemptApps(): Set<String> {
        val out = hashSetOf(packageName, "com.android.systemui", "com.android.phone", "com.android.server.telecom")
        fun handlers(i: Intent) = packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
        out += handlers(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        out += handlers(Intent(Intent.ACTION_DIAL))
        getSystemService(InputMethodManager::class.java).enabledInputMethodList.forEach { out += it.packageName }
        return out
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!connected || !store.lock.on) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        val urgent = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || TamperGuard.isSystemPage(pkg)
        schedule(if (urgent) 0 else 250)
    }

    /** Ask for a scan within [delay] ms. An earlier one already waiting is kept. */
    private fun schedule(delay: Long) {
        worker.post {
            val at = SystemClock.uptimeMillis() + delay
            if (at < nextScanAt) {
                nextScanAt = at
                worker.removeCallbacks(scan)
                worker.postAtTime(scan, at)
            }
        }
    }

    private val scan = Runnable {
        nextScanAt = Long.MAX_VALUE
        try { look() } catch (e: Exception) { Log.e(TAG, "scan failed", e) }
        // Video doesn't announce changes, so keep looking while a scannable app is open.
        if (store.lock.on && awake()) schedule(POLL_MS)
    }

    private fun awake() = getSystemService(PowerManager::class.java).isInteractive

    private fun look() {
        val lock = store.updateLock()
        if (!lock.on) { uncover(); return }
        watchdog()
        if (!awake() || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        val root = appRoot() ?: return
        val pkg = root.packageName?.toString() ?: return

        if (TamperGuard.isSystemPage(pkg)) {
            uncover()
            if (lock.isLocked && TamperGuard.isShortcut(pkg, Screen.read(root), getString(R.string.app_name), getString(R.string.marker))) bounce()
            return
        }
        if (pkg in exempt) { uncover(); return }
        if (coveredApp == pkg && !recheck) return
        if (coveredApp != null && coveredApp != pkg) uncover()

        if (isExplicit(Screen.read(root))) { coverUp(pkg); return }
        if (Build.VERSION.SDK_INT >= 30) takeLook(pkg, root) else uncover()
    }

    private fun isExplicit(s: Screen): Boolean {
        val words = store.extraWords
        s.url?.let { url ->
            val host = SitePolicy.hostOf(url)
            if (host != null && Store.domains(this).contains(host, store.extraSites)) return true
            if (scorer.isExplicitQuery(url, words)) return true
        }
        s.typed?.let { if (scorer.isExplicitQuery(it, words, TextScorer.TYPING_LIMIT)) return true }
        return scorer.score(s.texts, words) >= TextScorer.SCREEN_LIMIT
    }

    /** The app the user is in, ignoring our own cover, keyboards and system bars. */
    private fun appRoot(): AccessibilityNodeInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val front = apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused } ?: apps.firstOrNull()
        return front?.root ?: rootInActiveWindow
    }

    // --- Pictures ---------------------------------------------------------------------------

    @android.annotation.TargetApi(30)
    private fun takeLook(pkg: String, root: AccessibilityNodeInfo) {
        val now = SystemClock.uptimeMillis()
        if (checking || (shotRunningSince != 0L && now - shotRunningSince < 5000)) { schedule(300); return }
        val wait = lastShotAt + SHOT_GAP_MS - now
        if (wait > 0) { schedule(wait); return }
        val underCover = coveredApp != null
        lastShotAt = now
        shotRunningSince = now
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val bitmap = shot.hardwareBuffer.use { b ->
                    Bitmap.wrapHardwareBuffer(b, shot.colorSpace)?.let { hw -> hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() } }
                }
                if (bitmap == null) { shotRunningSince = 0; return }
                val look = thumbprint(bitmap)
                if (!underCover && sameLook(look, lastLook)) { bitmap.recycle(); shotRunningSince = 0; return }
                if (checking) { bitmap.recycle(); return }
                checking = true
                eyes.post {
                    val hit = try { model?.isExplicit(bitmap, store.strict) ?: false } catch (e: Exception) { Log.e(TAG, "picture check failed", e); false }
                    bitmap.recycle()
                    worker.post { onVerdict(pkg, hit, look) }
                }
            }

            override fun onFailure(code: Int) {
                shotRunningSince = 0
                if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) schedule(500)
                // Private windows (incognito, banking) refuse screenshots; there the words and sites checks still apply.
                else if (underCover) uncover()
            }
        }
        val executor = Executor { worker.post(it) }
        if (underCover && Build.VERSION.SDK_INT >= 34) takeScreenshotOfWindow(root.windowId, executor, callback)
        else takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback)
    }

    private fun onVerdict(pkg: String, hit: Boolean, look: IntArray) {
        shotRunningSince = 0
        checking = false
        lastLook = if (hit) null else look
        if (!store.lock.on || appRoot()?.packageName?.toString() != pkg) return
        if (hit) coverUp(pkg) else if (recheck || coveredApp == null) uncover()
    }

    private fun thumbprint(b: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(b, 32, 32, true)
        return IntArray(32 * 32).also { small.getPixels(it, 0, 32, 0, 0, 32, 32); small.recycle() }
    }

    private fun sameLook(a: IntArray, b: IntArray?): Boolean =
        b != null && a.indices.all { i ->
            val x = a[i]; val y = b[i]
            maxOf(kotlin.math.abs((x shr 16 and 0xff) - (y shr 16 and 0xff)), kotlin.math.abs((x shr 8 and 0xff) - (y shr 8 and 0xff)),
                kotlin.math.abs((x and 0xff) - (y and 0xff))) < 6
        }

    // --- The cover --------------------------------------------------------------------------

    private fun coverUp(pkg: String) {
        coveredApp = pkg
        recheck = false
        lastLook = null
        main.post { cover.show() }
    }

    private fun uncover() {
        recheck = false
        if (coveredApp == null) return
        coveredApp = null
        main.post { cover.hide() }
    }

    private fun onCoverAction(action: Cover.Action) {
        worker.post {
            when (action) {
                Cover.Action.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
                Cover.Action.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
                Cover.Action.SKIP -> appRoot()?.let { Screen.findScrollable(it) }
                    ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id)
            }
            worker.postDelayed({
                if (coveredApp == null) return@postDelayed
                // From Android 14 the app can be checked behind the cover. Before that the cover has to lift first.
                if (Build.VERSION.SDK_INT >= 34) recheck = true else uncover()
                lastShotAt = minOf(lastShotAt, SystemClock.uptimeMillis() - SHOT_GAP_MS + 200)
                schedule(100)
            }, 700)
        }
    }

    // --- Keeping the lock honest ------------------------------------------------------------

    private fun bounce() {
        val now = SystemClock.uptimeMillis()
        // Back leaves the page; if that wasn't enough, go home.
        performGlobalAction(if (now - lastBounceAt < 1200) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
        lastBounceAt = now
        main.post { Toast.makeText(this, R.string.locked_toast, Toast.LENGTH_LONG).show() }
        schedule(400)
    }

    private fun watchdog() {
        val now = SystemClock.uptimeMillis()
        if (now - lastWatchdogAt < 15_000) return
        lastWatchdogAt = now
        when {
            !FilterVpnService.ensure(this) -> Notices.problem(this, R.string.problem_vpn)
            FilterVpnService.privateDnsBypass(this) -> Notices.problem(this, R.string.problem_private_dns)
            else -> Notices.clearProblem(this)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        instance = null
        cover.hide()
        worker.looper.quitSafely()
        eyes.post { model?.close(); model = null }
        eyes.looper.quitSafely()
        if (store.updateLock().on) Notices.problem(this, R.string.problem_guard)
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "CleanGuard"
        private const val POLL_MS = 3000L
        private const val SHOT_GAP_MS = 1100L

        @Volatile var connected = false
            private set
        @Volatile private var instance: ScreenGuardService? = null

        /** Look again now, after the lock or settings changed. */
        fun poke() { instance?.apply { worker.post { lastLook = null }; schedule(0) } }
    }
}
