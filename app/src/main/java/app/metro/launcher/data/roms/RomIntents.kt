package app.metro.launcher.data.roms

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Process
import app.metro.launcher.core.LaunchFlag
import app.metro.launcher.core.LaunchPlan

/**
 * Turns a [LaunchPlan] into the emulator's intent and starts it. Every granted URI rides in ClipData next to
 * `FLAG_GRANT_READ_URI_PERMISSION`, which covers the intent's data URI and every ClipData URI. The front door is
 * [LauncherApps.startMainActivity] of the emulator's own launcher activity, which brings a running game's task forward
 * without re-sending a ROM intent (Eden would swap and lose the game).
 */
object RomIntents {
    fun intent(plan: LaunchPlan): Intent? {
        val data = plan.data?.let { raw ->
            val parsed = Uri.parse(raw)
            val scheme = parsed.scheme?.lowercase()
            when {
                scheme == "content" -> parsed
                scheme == null && raw.startsWith("/storage/") && !raw.split('/').any { it == ".." || it == "." } ->
                    Uri.Builder().path(raw).build()
                else -> return null
            }
        }
        val intent = Intent()
        intent.setClassName(plan.packageName, plan.activity)
        plan.action?.let { intent.action = it }
        for (category in plan.categories) intent.addCategory(category)
        val type = plan.type
        when {
            data != null && type != null -> intent.setDataAndType(data, type)
            data != null -> intent.data = data
            type != null -> intent.type = type
        }
        for ((name, value) in plan.strings) intent.putExtra(name, value)
        for ((name, value) in plan.stringArrays) intent.putExtra(name, value.toTypedArray())
        for ((name, value) in plan.booleans) intent.putExtra(name, value)
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK
        if (LaunchFlag.CLEAR_TASK in plan.flags) flags = flags or Intent.FLAG_ACTIVITY_CLEAR_TASK
        if (LaunchFlag.CLEAR_TOP in plan.flags) flags = flags or Intent.FLAG_ACTIVITY_CLEAR_TOP
        intent.addFlags(flags)
        if (plan.grantUris.isNotEmpty()) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            var clip: ClipData? = null
            for (uri in plan.grantUris) {
                val parsed = Uri.parse(uri)
                if (!parsed.scheme.equals("content", ignoreCase = true)) return null
                clip = if (clip == null) ClipData.newRawUri(null, parsed) else clip.apply { addItem(ClipData.Item(parsed)) }
            }
            intent.clipData = clip
        }
        return intent
    }

    fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    /** Starts [packageName]'s launcher activity, returning to its existing task; false when it cannot be resolved. */
    fun frontDoor(context: Context, packageName: String): Boolean {
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return false
        val user = Process.myUserHandle()
        val main = launcherApps.getActivityList(packageName, user).firstOrNull() ?: return false
        return try {
            launcherApps.startMainActivity(main.componentName, user, null, null)
            true
        } catch (_: Exception) {
            false
        }
    }
}
