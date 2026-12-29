package io.github.xiaoyuto233.quotadeck.ui.account

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

enum class AntigravityBrowserError {
    EPHEMERAL_UNAVAILABLE,
    EPHEMERAL_LAUNCH_FAILED,
    BROWSER_UNAVAILABLE,
}

@Suppress("DEPRECATION") // The int PackageManager flags also work on API 26–32.
internal fun launchEphemeralAntigravityTab(context: Context, authUrl: String): AntigravityBrowserError? = try {
    val uri = Uri.parse(authUrl)
    val viewIntent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    val packageManager = context.packageManager
    val preferred = packageManager.resolveActivity(viewIntent, PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName
    val handlers = packageManager.queryIntentActivities(viewIntent, PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo.packageName }
    val provider = (listOfNotNull(preferred) + handlers).distinct()
        .firstOrNull { CustomTabsClient.isEphemeralBrowsingSupported(context, it) }
    if (provider == null) {
        AntigravityBrowserError.EPHEMERAL_UNAVAILABLE
    } else {
        val tab = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setEphemeralBrowsingEnabled(true)
            .build()
        tab.intent.setPackage(provider)
        tab.launchUrl(context, uri)
        null
    }
} catch (_: ActivityNotFoundException) {
    AntigravityBrowserError.EPHEMERAL_LAUNCH_FAILED
} catch (_: SecurityException) {
    AntigravityBrowserError.EPHEMERAL_LAUNCH_FAILED
}

internal fun launchRegularAntigravityTab(context: Context, authUrl: String): AntigravityBrowserError? {
    val uri = Uri.parse(authUrl)
    return runCatching {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    }.recoverCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }.exceptionOrNull()?.let { AntigravityBrowserError.BROWSER_UNAVAILABLE }
}
