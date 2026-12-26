package app.cleanguard

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TamperGuardTest {
    private val strings = File("src/main/res/values/strings.xml").readText()
    private fun string(name: String) = Regex("""name="$name"[^>]*>([^<]*)<""").find(strings)!!.groupValues[1]
    private val marker = string("marker")
    private val settings = "com.android.settings"

    private fun closes(pkg: String, vararg texts: String, title: String? = null) =
        TamperGuard.isShortcut(pkg, Screen(texts.toList(), null, null, title), "CleanGuard", marker)

    @Test fun markerIsInTheDescriptionAndroidShows() = assertTrue(marker in string("guard_description"))

    @Test fun closesWaysAroundTheLock() {
        assertTrue(closes(settings, "App info", "CleanGuard", "Uninstall", "Force stop"))
        assertTrue(closes(settings, "Infos zur App", "CleanGuard", title = "CleanGuard")) // any language
        assertTrue(closes(settings, "Accès", string("guard_description")))
        assertTrue(closes(settings, "CleanGuard", "Always-on VPN", "Forget VPN"))
        assertTrue(closes("com.google.android.packageinstaller", "CleanGuard", "Do you want to uninstall this app?"))
        assertTrue(closes(settings, "Select Private DNS Mode", "Automatic"))
        assertTrue(closes("com.android.vpndialogs", "CleanGuard", "Disconnect"))
    }

    @Test fun leavesOtherPagesAlone() {
        assertFalse(closes(settings, "Accessibility", "CleanGuard", "TalkBack", "Off"))
        assertFalse(closes(settings, "App info", "WhatsApp", "Uninstall", "Force stop", title = "WhatsApp"))
        assertFalse(closes(settings, "Network & internet", "Private DNS", "Automatic"))
        assertFalse(closes("com.android.vpndialogs", "CleanGuard wants to set up a VPN connection", "OK", "Cancel"))
        assertFalse(closes("com.google.android.packageinstaller", "CleanGuard", "Do you want to update this app?"))
        assertFalse(closes("com.whatsapp", "how do I uninstall CleanGuard"))
    }
}
