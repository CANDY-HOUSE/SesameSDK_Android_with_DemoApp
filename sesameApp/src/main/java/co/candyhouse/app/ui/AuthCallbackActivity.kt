package co.candyhouse.app.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsClient
import androidx.core.net.toUri
import co.candyhouse.app.BuildConfig

private fun Activity.hasAuthLink(): Boolean = runCatching {
    val uri = SystemAuth.CALLBACK.toUri()
    val link = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    if (link.resolveActivity(packageManager) != android.content.ComponentName(this, AuthCallbackActivity::class.java)) return false
    if (Build.VERSION.SDK_INT < 31) return !BuildConfig.DEBUG
    val state = getSystemService(DomainVerificationManager::class.java).getDomainVerificationUserState(packageName)
    state?.isLinkHandlingAllowed == true && state.hostToStateMap[uri.host] == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
}.getOrDefault(false)

internal fun Activity.authBrowser(): String? =
    if (hasAuthLink()) CustomTabsClient.getPackageName(this, null) else null

class AuthCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val callback = intent.dataString
        intent.data = null
        if (savedInstanceState == null && intent.action == Intent.ACTION_VIEW && callback != null &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 && hasAuthLink()) {
            SystemAuth.receive(callback)
        }
        finish()
    }
}
