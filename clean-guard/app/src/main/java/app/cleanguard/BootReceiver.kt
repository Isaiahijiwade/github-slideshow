package app.cleanguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings the website filter back after a restart or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (Store.get(c).updateLock().on && !FilterVpnService.ensure(c)) Notices.problem(c, R.string.problem_vpn)
    }
}
