package co.candyhouse.app.ui

import java.net.URI

/** 一次交接只属于创建它的子页。身份域的 Cookie 始终由 WebView 自己管理。 */
internal class ShopAuth(
    private val store: String, val visit: String, now: Long, reply: (String?, String?) -> Unit
) {
    companion object {
        private const val AUTH = "https://auth.candyhouse.co"
        private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val stores = mapOf("global" to "candyhouse.co", "jp" to "jp.candyhouse.co")
        private val customers = mapOf("global" to "shopusa.candyhouse.co", "jp" to "shop.candyhouse.co")
        private val callbacks = setOf("/shop/start", "/shop/ready", "/shop/exchange")

        fun reserved(url: String): Boolean {
            val uri = runCatching { URI(url).normalize() }.getOrNull() ?: return false
            return uri.host.equals("auth.candyhouse.co", true) && uri.path in callbacks
        }

        fun isStore(host: String?) = host?.lowercase() in stores.values || host?.lowercase() in customers.values
    }

    init {
        require(store in stores && uuid.matches(visit))
    }

    val start = "$AUTH/shop/start?store=$store&visit=$visit"
    private val ready = "$AUTH/shop/ready?store=$store&visit=$visit&id="
    private var pending: ((String?, String?) -> Unit)? = reply
    private var id: String? = null
    private var target: String? = null
    private var themed: String? = null
    private var handoff: String? = null
    val exchanging get() = target != null
    var deadline = now + 60_000L
        private set

    fun receive(url: String, from: String?, mainFrame: Boolean, now: Long): Boolean {
        val reply = pending ?: return false
        if (!mainFrame || from != start || now >= deadline || !url.startsWith(ready)) return false
        val challenge = url.substring(ready.length)
        if (!uuid.matches(challenge)) return false
        id = challenge
        pending = null
        deadline = now + 30_000L
        reply(challenge, null)
        return true
    }

    fun exchange(store: String, visit: String, id: String, path: String, handoff: String?, now: Long): String? {
        if (now >= deadline || store != this.store || visit != this.visit || id != this.id || target != null) return null
        if (!path.startsWith("/") || path.startsWith("//") || '#' in path || '\\' in path) return null
        if (handoff != null && !Regex("[a-f0-9]{64}").matches(handoff)) return null
        target = "https://${stores.getValue(store)}$path"
        this.handoff = handoff
        deadline = now + 30_000L
        return "$AUTH/shop/exchange?store=$store&id=$id"
    }

    fun allows(url: String): Boolean {
        if (target == null) return pending != null && url == start
        if (url == "$AUTH/shop/exchange?store=$store&id=$id") return true
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme == "https" && (uri.rawAuthority == stores[store] || uri.rawAuthority == customers[store] ||
            uri.rawAuthority == "auth.candyhouse.co" && (uri.rawPath == "/auth" || uri.rawPath.startsWith("/auth/")))
    }

    fun arrived(url: String): Boolean {
        if (url != target) return false
        // 两店主题会在加载结束前用 replaceState 移除入口标记。
        val query = url.substringAfter('?', "").split('&').filterNot { it == "sesameApp=1" }.joinToString("&")
        themed = url.substringBefore('?') + if (query.isEmpty()) "" else "?$query"
        return true
    }

    fun finish(url: String, now: Long): String? {
        if (target == null || (url != target && url != themed) || now >= deadline) return null
        target = null
        id = null
        deadline = 0
        return handoff.orEmpty()
    }

    fun cancel(error: String) {
        target = null
        id = null
        deadline = 0
        val reply = pending
        pending = null
        reply?.invoke(null, error)
    }
}
