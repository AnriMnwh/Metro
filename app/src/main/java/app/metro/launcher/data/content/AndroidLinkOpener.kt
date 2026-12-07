package app.metro.launcher.data.content

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.LinkOpener
import app.metro.launcher.core.OpenWith

/**
 * Opens feed items without androidx.browser: a Custom Tab is an ACTION_VIEW carrying the (null) session extra and a
 * black toolbar, which any Custom Tabs browser honours and any other browser ignores. Only http(s), `market` and
 * `obtainium` links are ever started, so a feed cannot launch `intent:` or `file:` URIs.
 */
class AndroidLinkOpener(private val context: Context) : LinkOpener {
    private val emuTable by lazy { loadEmuTable(context) }

    override fun open(item: ContentItem): Boolean {
        val link = webLink(item.link) ?: return false
        return when (item.open) {
            OpenWith.CUSTOM_TAB -> customTab(link)
            OpenWith.VIDEO_APP ->
                start(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)) || customTab(link)
            OpenWith.FDROID_APP -> {
                val pkg = item.packageName
                val market = pkg?.takeIf { installed(FDROID_PACKAGE) }?.let {
                    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Uri.encode(it))).setPackage(FDROID_PACKAGE)
                }
                (market != null && start(market)) || customTab(link)
            }
            OpenWith.OBTAINIUM -> {
                val source = item.packageName?.let { pkg -> emuTable.firstOrNull { it.pkg == pkg }?.obtainium }
                    ?: link
                startPinned(Uri.parse("obtainium://add/$source"), OBTAINIUM_PACKAGES) || customTab(link)
            }
        }
    }

    /** https/http → Custom Tab; `obtainium:`/`market:` → pinned store/Obtainium package when installed; else refused. */
    override fun openUrl(url: String): Boolean {
        webLink(url)?.let { return customTab(it) }
        val uri = Uri.parse(url)
        return when (uri.scheme?.lowercase()) {
            "obtainium" -> startPinned(uri, OBTAINIUM_PACKAGES)
            "market" -> startPinned(uri, MARKET_PACKAGES)
            else -> false
        }
    }

    private fun customTab(url: String): Boolean {
        val extras = Bundle().apply { putBinder(EXTRA_SESSION, null) }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .putExtras(extras)
            .putExtra(EXTRA_TOOLBAR_COLOR, TOOLBAR_BLACK)
        return start(intent)
    }

    private fun startPinned(uri: Uri, allowedPackages: List<String>): Boolean {
        val target = allowedPackages.firstOrNull(::installed) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(target)
        if (context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).isEmpty()) return false
        return start(intent)
    }

    private fun installed(pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val FDROID_PACKAGE = "org.fdroid.fdroid"
        val OBTAINIUM_PACKAGES = listOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")
        val MARKET_PACKAGES = listOf("com.android.vending", "org.fdroid.fdroid", "com.aurora.store")
        const val EXTRA_SESSION = "android.support.customtabs.extra.SESSION"
        const val EXTRA_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
        const val TOOLBAR_BLACK = 0xFF000000.toInt()
    }
}
