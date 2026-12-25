package app.cleanguard

/**
 * While the lock is closed, these system pages are the shortcuts around the 30-minute wait: this
 * app's own App info, accessibility, VPN and uninstall pages. The normal way out always works.
 */
object TamperGuard {
    private val systemPages = listOf("settings", "packageinstaller", "permissioncontroller", "vpndialogs",
        "securitycenter", "safecenter", "samsung.accessibility", "devicecare", "phonemanager", "systemmanager")

    private val switchOff = listOf("uninstall", "force stop", "turn off", "disconnect", "forget vpn", "forget this vpn",
        "clear data", "clear storage", "always-on vpn", "delete vpn")

    fun isSystemPage(pkg: String) = systemPages.any { it in pkg }

    /**
     * [marker] is the text Android shows on this app's own accessibility page. We wrote it, so it is
     * the same in every phone language; the other checks use Android's ids first, then English words.
     */
    fun isShortcut(pkg: String, screen: Screen, appName: String, marker: String): Boolean {
        if (!isSystemPage(pkg)) return false
        val texts = screen.texts.map { it.lowercase() }
        if (texts.any { "private dns provider hostname" in it || "select private dns mode" in it }) return true
        if (screen.texts.any { marker in it }) return true
        val name = appName.lowercase()
        if (texts.none { name in it }) return false
        return screen.title == appName || texts.any { t -> switchOff.any { it in t } }
    }
}
