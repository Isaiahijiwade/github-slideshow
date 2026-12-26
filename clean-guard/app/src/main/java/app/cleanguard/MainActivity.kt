package app.cleanguard

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val store by lazy { Store.get(this) }
    private val clock = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { render(); clock.postDelayed(this, 1000) } }
    private var shownExtras: Pair<Set<String>, Boolean>? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(R.layout.main)

        step(R.id.step_vpn, R.string.step_vpn, R.string.step_vpn_why) {
            VpnService.prepare(this)?.let { startActivityForResult(it, 1) }
        }
        step(R.id.step_guard, R.string.step_guard, R.string.step_guard_why) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        step(R.id.step_battery, R.string.step_battery, R.string.step_battery_why) { askBattery() }
        step(R.id.step_notes, R.string.step_notes, R.string.step_notes_why) {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        findViewById<View>(R.id.app_info).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }

        findViewById<View>(R.id.main_button).setOnClickListener { onMainButton() }
        findViewById<View>(R.id.second_button).setOnClickListener { store.updateLock { relock(it) }; render() }

        findViewById<Switch>(R.id.strict).setOnClickListener {
            val s = it as Switch
            if (!s.isChecked && store.updateLock().isLocked) { s.isChecked = true; toast(R.string.locked_change) }
            else store.strict = s.isChecked
            ScreenGuardService.poke()
        }
        findViewById<View>(R.id.extra_add).setOnClickListener {
            val box = findViewById<EditText>(R.id.extra_text)
            val raw = box.text.toString().trim().lowercase()
            val item = if ('.' in raw && ' ' !in raw) SitePolicy.hostOf(raw)?.removePrefix("www.") else raw.takeIf { TextScorer.normalise(it).size in 1..5 }
            if (item == null || item.length < 3) toast(R.string.extra_bad)
            else { store.extras = store.extras + item; box.text.clear(); render() }
        }
    }

    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { super.onPause(); clock.removeCallbacks(tick) }

    @SuppressLint("BatteryLife") // Installed directly, not through Play; the filter has to survive the night.
    private fun askBattery() =
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)))

    private fun onMainButton() {
        when (store.updateLock().phase) {
            Lock.Phase.OFF -> {
                if (!vpnReady() || !guardReady()) { toast(R.string.finish_setup); return }
                store.updateLock { turnOn(it) }
                FilterVpnService.ensure(this)
            }
            Lock.Phase.LOCKED -> store.updateLock { requestOff(it) }
            Lock.Phase.WAITING -> store.updateLock { relock(it) }
            Lock.Phase.OPEN -> { store.updateLock { turnOff(it) }; FilterVpnService.refresh(this); Notices.clearProblem(this) }
        }
        ScreenGuardService.poke()
        render()
    }

    private fun vpnReady() = VpnService.prepare(this) == null
    private fun guardReady(): Boolean {
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(this, ScreenGuardService::class.java)
        return on.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
    private fun batteryReady() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    private fun notesReady() = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun step(id: Int, title: Int, why: Int, action: () -> Unit) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.step_title).setText(title)
        row.findViewById<TextView>(R.id.step_why).setText(why)
        row.findViewById<Button>(R.id.step_button).setOnClickListener { action() }
    }

    private fun mark(id: Int, done: Boolean) {
        val row = findViewById<View>(id)
        row.findViewById<View>(R.id.step_button).visibility = if (done) View.GONE else View.VISIBLE
        row.findViewById<View>(R.id.step_done).visibility = if (done) View.VISIBLE else View.GONE
    }

    private fun render() {
        val lock = store.updateLock()
        val vpn = vpnReady()
        val guard = guardReady()
        mark(R.id.step_vpn, vpn)
        mark(R.id.step_guard, guard)
        mark(R.id.step_battery, batteryReady())
        mark(R.id.step_notes, notesReady())
        findViewById<View>(R.id.restricted_help).visibility = if (!guard && Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
        findViewById<View>(R.id.setup).visibility =
            if (lock.on && vpn && guard && batteryReady() && notesReady()) View.GONE else View.VISIBLE

        val big = findViewById<TextView>(R.id.status)
        val detail = findViewById<TextView>(R.id.detail)
        val button = findViewById<Button>(R.id.main_button)
        val second = findViewById<Button>(R.id.second_button)
        second.visibility = View.GONE
        when (lock.phase) {
            Lock.Phase.OFF -> {
                big.setText(R.string.status_off); detail.setText(if (vpn && guard) R.string.detail_ready else R.string.detail_off); button.setText(R.string.turn_on)
            }
            Lock.Phase.LOCKED -> {
                val broken = when {
                    !vpn -> R.string.problem_vpn
                    !guard -> R.string.problem_guard
                    FilterVpnService.privateDnsBypass(this) -> R.string.problem_private_dns
                    else -> 0
                }
                big.setText(if (broken == 0) R.string.status_on else R.string.status_partly)
                detail.setText(if (broken == 0) R.string.detail_on else broken)
                button.setText(R.string.ask_off)
            }
            Lock.Phase.WAITING -> {
                big.text = mmss(lock.waitLeft); detail.setText(R.string.detail_waiting); button.setText(R.string.keep_on)
            }
            Lock.Phase.OPEN -> {
                big.text = mmss(lock.openLeft); detail.setText(R.string.detail_open); button.setText(R.string.turn_off)
                second.visibility = View.VISIBLE
            }
        }
        button.alpha = if (lock.phase == Lock.Phase.OFF && !(vpn && guard)) 0.45f else 1f
        findViewById<Switch>(R.id.strict).isChecked = store.strict
        renderExtras(lock.isLocked)
    }

    private fun renderExtras(locked: Boolean) {
        val now = store.extras to locked
        if (now == shownExtras) return
        shownExtras = now
        val list = findViewById<LinearLayout>(R.id.extra_list)
        list.removeAllViews()
        for (item in now.first.sorted()) {
            val row = layoutInflater.inflate(R.layout.extra, list, false) as ViewGroup
            row.findViewById<TextView>(R.id.extra_name).text = item
            row.findViewById<View>(R.id.extra_remove).setOnClickListener {
                if (store.updateLock().isLocked) toast(R.string.locked_change) else { store.extras = store.extras - item; render() }
            }
            row.findViewById<View>(R.id.extra_remove).alpha = if (locked) 0.4f else 1f
            list.addView(row)
        }
    }

    private fun mmss(ms: Long): String { val s = (ms + 999) / 1000; return "%d:%02d".format(s / 60, s % 60) }
    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()
}
