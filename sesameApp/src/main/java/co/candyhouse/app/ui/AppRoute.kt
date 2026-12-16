package co.candyhouse.app.ui

import org.json.JSONObject

/** Current Biz route from home.route. Biz decides which routes are tabs and whether a page layer consumes back. */
data class AppRoute(val path: String, val tab: Boolean, val modal: Boolean) {
    /** System back finishes the Activity only on a tab page without an open Biz layer. */
    val exits get() = tab && !modal

    companion object {
        val HOME = AppRoute("/", tab = true, modal = false)

        // 系統連結與內嵌商店共用同一個入口。只交接一次性代碼，目的頁與權限由 Biz 判定。
        private val assistantLink = Regex("""https://biz\.candyhouse\.co(/assistant#[0-9a-f]{64})""")
        fun assistantPath(url: String?): String? = url?.let { assistantLink.matchEntire(it)?.groupValues?.get(1) }

        fun from(json: JSONObject) = AppRoute(json.optString("path"), json.optBoolean("tab"), json.optBoolean("modal"))
    }
}
