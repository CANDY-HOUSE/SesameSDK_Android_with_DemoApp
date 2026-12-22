package co.candyhouse.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.net.toUri
import co.candyhouse.app.util.openExternalUrl
import org.json.JSONObject

/** A separate, unprivileged https page above the Biz WebView, which keeps its document and bridge alive underneath. */
class ExternalPage(
    private val activity: Activity, private val container: FrameLayout, private val chrome: () -> WebChromeClient,
    private val started: () -> Unit, private val finished: () -> Unit, private val gone: () -> Unit,
    private val navigate: (String) -> Unit, private val shopFailed: () -> Unit
) {
    var view: WebView? = null
        private set
    private var shop: ShopAuth? = null
    private var storePage = false
    private val timeout = Runnable { checkDeadline() }

    fun openShop(store: String, visit: String, reply: (String?, String?) -> Unit) {
        check(view == null && activity.hasWindowFocus() && !activity.isFinishing)
        val request = ShopAuth(store, visit, SystemClock.elapsedRealtime(), reply)
        open(request.start, request)
        watchDeadline(request)
    }

    fun exchange(store: String, visit: String, id: String, path: String, handoff: String?): Boolean {
        val request = shop ?: return false
        val url = request.exchange(store, visit, id, path, handoff, SystemClock.elapsedRealtime()) ?: return false
        view?.loadUrl(url) ?: return false
        watchDeadline(request)
        return true
    }

    fun closeShop(visit: String? = null): Boolean {
        if (!storePage || visit != null && shop?.visit != visit) return false
        gone()
        return true
    }

    private fun watchDeadline(request: ShopAuth) {
        view?.removeCallbacks(timeout)
        view?.postDelayed(timeout, (request.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    fun checkDeadline() {
        val request = shop ?: return
        if (SystemClock.elapsedRealtime() < request.deadline) return
        abort("shop_timeout")
        gone()
    }

    private fun abort(error: String) {
        val request = shop ?: return
        val notify = request.exchanging
        request.cancel(error)
        if (notify) shopFailed()
    }

    @SuppressLint("SetJavaScriptEnabled")
    internal fun open(url: String, request: ShopAuth? = null) {
        val page = WebView(activity)
        view = page
        shop = request
        storePage = shop != null || ShopAuth.isStore(url.toUri().host)
        page.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = true
        }
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (view !== this@ExternalPage.view) return true
                val raw = request.url.toString()
                if (!request.isForMainFrame) return ShopAuth.reserved(raw)
                shop?.let {
                    if (it.receive(raw, view.url, request.method == "GET", SystemClock.elapsedRealtime())) {
                        watchDeadline(it)
                        return true
                    }
                    return !it.allows(raw)
                }
                if (ShopAuth.reserved(raw)) return true
                if (request.url.path == SystemAuth.PATH) return true
                AppRoute.assistantPath(request.url.toString())?.let { path ->
                    // 導覽會銷毀這個 WebView，等攔截回呼返回後再執行。
                    view.post { if (view === this@ExternalPage.view) navigate(path) }
                    return true
                }
                if (request.url.scheme == "https") return false
                if (request.url.scheme in setOf("http", "mailto", "tel")) {
                    runCatching { activity.openExternalUrl(request.url) }
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (view !== this@ExternalPage.view) return
                if (shop?.allows(url.orEmpty()) == false) {
                    view.stopLoading()
                    return failed(view)
                }
                if (ShopAuth.isStore(url?.toUri()?.host)) storePage = true
                started()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (view === this@ExternalPage.view && url != null) shop?.arrived(url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (view !== this@ExternalPage.view || url == null) return
                val current = view.url ?: return
                if (current != url && shop?.arrived(url) != true) return
                val code = shop?.finish(current, SystemClock.elapsedRealtime())
                if (code != null) {
                    shop = null
                    view.removeCallbacks(timeout)
                    view.clearHistory()
                    val signal = if (code.isEmpty()) "window.dispatchEvent(new Event('biz-shop:ready'))"
                        else "location.replace(location.href+'#assistant=$code')"
                    view.evaluateJavascript("if(location.href===${JSONObject.quote(current)})$signal", null)
                }
                if (shop == null) finished()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (view === this@ExternalPage.view && request.isForMainFrame) failed(view)
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (view === this@ExternalPage.view && request.isForMainFrame) failed(view)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === this@ExternalPage.view) {
                    abort("shop_failed")
                    gone()
                }
                return true
            }
        }
        page.webChromeClient = chrome()
        container.addView(page, FrameLayout.LayoutParams(-1, -1))
        started()
        page.loadUrl(url)
    }

    private fun failed(page: WebView) {
        if (shop == null) return finished()
        abort("shop_failed")
        page.post { if (view === page) gone() }
    }

    /** Goes back within the page; returns false when it has no history left. */
    fun back(): Boolean {
        val page = view ?: return false
        if (shop != null || !page.canGoBack()) return false
        page.goBack(); return true
    }

    /** Destroys the page; returns false when none was open. */
    fun close(): Boolean {
        val page = view ?: return false
        view = null
        page.removeCallbacks(timeout)
        shop?.cancel("shop_cancelled")
        shop = null
        storePage = false
        container.removeView(page)
        page.stopLoading()
        page.destroy()
        return true
    }
}
