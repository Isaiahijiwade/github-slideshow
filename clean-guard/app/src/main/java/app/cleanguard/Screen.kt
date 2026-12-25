package app.cleanguard

import android.view.accessibility.AccessibilityNodeInfo

/** The words on screen right now, as Android's accessibility service reports them. */
class Screen(val texts: List<String>, val url: String?, val typed: String?, val title: String?) {
    companion object {
        private const val MAX_NODES = 1500
        /** Address-bar ids: Chrome-family, Samsung, Firefox, Opera, DuckDuckGo, UC and others. */
        private val addressBars = setOf("url_bar", "location_bar_edit_text", "mozac_browser_toolbar_url_view",
            "mozac_browser_toolbar_edit_url_view", "ADDRESSBAR_URL_BOX", "url_field", "omnibarTextInput", "address_bar_edit_text",
            "search_box_text", "url", "addressbarEdit", "bro_omnibar_address_title_text", "enterUrl")

        fun read(root: AccessibilityNodeInfo): Screen {
            val texts = ArrayList<String>()
            var url: String? = null
            var typed: String? = null
            var title: String? = null
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue += root
            var seen = 0
            while (queue.isNotEmpty() && seen++ < MAX_NODES) {
                val n = queue.removeFirst()
                if (n.isVisibleToUser) {
                    val text = n.text?.toString()
                    val id = n.viewIdResourceName?.substringAfterLast('/')
                    if (!text.isNullOrBlank()) when {
                        id in addressBars -> if (n.isFocused) typed = text else url = text
                        // Your own typing in a chat isn't judged. A search box is.
                        n.isEditable -> if (n.isFocused && isSearch(n, id)) typed = text
                        else -> texts += text.take(2000)
                    }
                    if (id == "entity_header_title") title = text
                    n.contentDescription?.let { if (it.isNotBlank() && !n.isEditable) texts += it.toString().take(500) }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue += it }
            }
            return Screen(texts, url, typed, title)
        }

        private fun isSearch(n: AccessibilityNodeInfo, id: String?): Boolean =
            id?.contains("search", true) == true || n.hintText?.contains("search", true) == true ||
                n.className?.contains("AutoComplete") == true

        fun findScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue += root
            var best: AccessibilityNodeInfo? = null
            var bestArea = 0
            var seen = 0
            val r = android.graphics.Rect()
            while (queue.isNotEmpty() && seen++ < MAX_NODES) {
                val n = queue.removeFirst()
                if (n.isScrollable && n.isVisibleToUser && n.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)) {
                    n.getBoundsInScreen(r)
                    if (r.width() * r.height() > bestArea) { best = n; bestArea = r.width() * r.height() }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue += it }
            }
            return best
        }
    }
}
