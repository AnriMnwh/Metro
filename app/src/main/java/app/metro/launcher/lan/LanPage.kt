package app.metro.launcher.lan

import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.MAX_SOURCES
import app.metro.launcher.core.SourceKind

/**
 * The one HTML page the phone sees: no scripts, no external resources, inline style only (the CSP allows nothing
 * else). The stored SteamGridDB key is never written into it; only whether one is saved.
 */
object LanPage {

    /**
     * [keySaved] null hides the key section (game art off); [sources] null hides the feed list (online content off).
     * [errors] are shown above the form after a rejected save.
     */
    fun form(
        keySaved: Boolean?,
        sources: List<ContentSource>?,
        accentArgb: Int,
        errors: List<String> = emptyList(),
    ): String = page(accentArgb) {
        append("<h1>Metro setup</h1>")
        append(CAVEAT)
        errors.forEach { append("<p class=e>").append(escape(it)).append("</p>") }
        append("<form method=post action=save autocomplete=off>")
        if (keySaved != null) {
            append("<h2>SteamGridDB key</h2>")
            append("<p>Key saved: ").append(if (keySaved) "yes" else "no").append("</p>")
            append("<p>Get one at steamgriddb.com under Preferences, API. Leave blank to keep the saved key.</p>")
            append("<input type=password name=key maxlength=64 spellcheck=false>")
            if (keySaved) append("<label><input type=checkbox name=forget value=1> Forget the saved key</label>")
        }
        if (sources != null) {
            append("<h2>Feeds</h2><p>Addresses must start with https:// (YouTube @handles and channel links work too).</p>")
            sources.forEachIndexed { i, s -> row(i, s) }
            if (sources.size < MAX_SOURCES) row(sources.size, null)
        }
        append("<p><button type=submit>Save to Metro</button></p></form>")
    }

    /** After a successful save; the server has stopped by the time the phone renders it. */
    fun done(keySaved: Boolean, sourcesSaved: Boolean, accentArgb: Int): String = page(accentArgb) {
        append("<h1>Saved</h1><p>")
        append(
            when {
                keySaved && sourcesSaved -> "Your key and feeds are on Metro."
                keySaved -> "Your key is on Metro."
                sourcesSaved -> "Your feeds are on Metro."
                else -> "Nothing changed."
            },
        )
        append("</p><p>This page has closed. You can close this tab.</p>")
    }

    private fun StringBuilder.row(i: Int, s: ContentSource?) {
        append("<fieldset><legend>").append(if (s == null) "Add a feed" else escape(s.title)).append("</legend>")
        append("<input type=hidden name=id$i value=\"").append(escape(s?.id.orEmpty())).append("\">")
        append("<label>Title<input name=title$i maxlength=80 value=\"").append(escape(s?.title.orEmpty())).append("\"></label>")
        append("<label>Address<input type=text name=url$i maxlength=2048 value=\"").append(escape(s?.url.orEmpty())).append("\"></label>")
        append("<label>Kind<select name=kind$i>")
        val selected = s?.kind ?: SourceKind.RSS
        SourceKind.entries.forEach { k ->
            append("<option value=").append(k.name).append(if (k == selected) " selected>" else ">")
            append(kindName(k)).append("</option>")
        }
        append("</select></label>")
        append("<label><input type=checkbox name=on$i value=1").append(if (s == null || s.on) " checked" else "").append("> On</label>")
        if (s != null) append(" <label><input type=checkbox name=remove$i value=1> Remove</label>")
        append("</fieldset>")
    }

    private fun kindName(k: SourceKind) = when (k) {
        SourceKind.FDROID -> "F-Droid repo (Store)"
        SourceKind.IZZY -> "IzzyOnDroid repo (Store)"
        SourceKind.ITCH -> "itch.io feed (Store)"
        SourceKind.EMU_UPDATES -> "Emulator updates (Store)"
        SourceKind.RSS -> "News feed (What's on)"
        SourceKind.YOUTUBE -> "YouTube channel feed (What's on)"
    }

    /** [accentArgb] is the user's accent (the button colour); only its RGB is written, as `#rrggbb`. */
    private inline fun page(accentArgb: Int, body: StringBuilder.() -> Unit): String = buildString {
        append("<!doctype html><html lang=en><head><meta charset=utf-8>")
        append("<meta name=viewport content=\"width=device-width,initial-scale=1\">")
        append("<meta name=referrer content=no-referrer><title>Metro setup</title><style>")
        append(STYLE)
        append("button{font:inherit;padding:12px 24px;border:0;color:")
        append(if (lightAccent(accentArgb)) "#000" else "#fff")
        append(";background:#").append("%06x".format(accentArgb and 0xFFFFFF)).append('}')
        append("</style></head><body>")
        body()
        append("</body></html>")
    }

    /** Same rule as the app's `contentOnAccent`: WCAG relative luminance above 0.30 takes dark text. */
    private fun lightAccent(argb: Int): Boolean {
        fun lin(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        val l = 0.2126 * lin(argb shr 16 and 0xFF) + 0.7152 * lin(argb shr 8 and 0xFF) + 0.0722 * lin(argb and 0xFF)
        return l > 0.30
    }

    internal fun escape(s: String): String {
        val out = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private const val CAVEAT =
        "<p class=w>This page uses plain HTTP on your Wi-Fi. The link is secret and the page closes after 5 minutes, " +
            "after one save, or when you leave it on Metro, but someone watching this Wi-Fi network could read what " +
            "you send. Use it only on a network you trust.</p>"

    private const val STYLE =
        "body{font:16px sans-serif;background:#000;color:#fff;margin:0 auto;padding:16px;max-width:640px}" +
            "h1{font-weight:300}h2{font-weight:400;margin-top:32px}p.w{color:#ffb900}p.e{color:#ff6b6b}" +
            "fieldset{border:1px solid #444;margin:12px 0;padding:8px}label{display:block;margin:6px 0}" +
            "input:not([type=checkbox]),select{display:block;width:100%;box-sizing:border-box;padding:8px;" +
            "font:inherit;background:#222;color:#fff;border:1px solid #666}"
}
