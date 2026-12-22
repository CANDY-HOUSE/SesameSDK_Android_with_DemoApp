package co.candyhouse.app.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

// 系统回跳和原页面只在主线程交接一次。页面销毁或进程重建后不恢复请求。
internal object SystemAuth {
    const val PATH = "/auth/app/callback"
    const val CALLBACK = "https://biz.candyhouse.co$PATH"
    private const val ISSUER = "https://auth.candyhouse.co"
    private const val TIMEOUT = 300_000L
    private val random = Regex("[A-Za-z0-9_-]{16,128}")
    private val challenge = Regex("[A-Za-z0-9_-]{43}")
    private val code = Regex("[A-Za-z0-9_-]+")
    class Failure(message: String) : Exception(message)

    private class Request(val state: String) {
        val result = CompletableDeferred<JSONObject?>()
    }
    private var pending: Request? = null

    private fun parameters(url: String, endpoint: String, count: Int): Map<String, String>? {
        if (!url.startsWith("$endpoint?") || '#' in url) return null
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return null
        val parts = query.split('&', limit = count + 1)
        if (parts.size != count) return null
        val parameters = mutableMapOf<String, String>()
        for (part in parts) {
            val value = URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
            if (value.isEmpty() || parameters.put(part.substringBefore('='), value) != null) return null
        }
        return parameters
    }

    suspend fun open(url: String, state: String, now: () -> Long, launch: () -> Unit): JSONObject {
        check(pending == null)
        val query = requireNotNull(parameters(url, "$ISSUER/auth", 8))
        require(query["client_id"] == "app" && query["redirect_uri"] == CALLBACK &&
            query["response_type"] == "code" && query["scope"] == "openid email" &&
            query["state"] == state && random.matches(state) && random.matches(query["nonce"].orEmpty()) &&
            query["code_challenge_method"] == "S256" && challenge.matches(query["code_challenge"].orEmpty()))
        val request = Request(state)
        val deadline = now() + TIMEOUT
        pending = request
        try {
            launch()
            val response = withTimeoutOrNull(TIMEOUT) { request.result.await() }
            if (!request.result.isCompleted || now() >= deadline) throw Failure("auth_timeout")
            return response ?: throw Failure("auth_cancelled")
        } finally {
            pending = null
        }
    }

    fun cancel(state: String? = null): Boolean {
        val request = pending?.takeIf { state == null || it.state == state } ?: return false
        return request.result.complete(null)
    }

    fun receive(url: String): Boolean {
        val request = pending ?: return false
        val query = parameters(url, CALLBACK, 3) ?: return false
        val value = query["code"] ?: return false
        if (query["state"] != request.state || query["iss"] != ISSUER || !code.matches(value)) return false
        return request.result.complete(JSONObject().put("code", value).put("state", request.state).put("iss", ISSUER))
    }
}
