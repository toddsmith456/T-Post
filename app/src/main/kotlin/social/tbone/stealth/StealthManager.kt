package social.tbone.stealth

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Toggles the launcher icon between T-Post and the Notepad disguise.
 *
 * Manifest defines two <activity-alias> entries:
 *  - <applicationId>.LauncherTPost (enabled by default, @mipmap/ic_launcher)
 *  - <applicationId>.LauncherNotepad (disabled by default, @mipmap/ic_notepad)
 * Both aliases target [social.tbone.MainActivity].
 *
 * We use [PackageManager.setComponentEnabledSetting] with DONT_KILL_APP so
 * the current process survives the swap. The new icon takes effect after the
 * launcher re-queries activities (usually immediate, worst-case next reboot).
 */
@Singleton
class StealthManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val packageName: String get() = context.packageName

    private fun component(suffix: String) = ComponentName(packageName, "${social.tbone.MainActivity::class.java.`package`!!.name}.$suffix")

    /** True if the Notepad alias is currently the enabled one. */
    fun isNotepadActive(): Boolean {
        val pm = context.packageManager
        val tPost = pm.getComponentEnabledSetting(component("LauncherTPost"))
        // Default (DEFAULT) means manifest value: T-Bone enabled, Notepad disabled.
        if (tPost == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) return true
        val notepad = pm.getComponentEnabledSetting(component("LauncherNotepad"))
        return notepad == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    /**
     * Switch launcher alias. [enableNotepad] true → show Notepad icon/label,
     * false → restore the T-Post icon/label.
     */
    fun setNotepadFront(enableNotepad: Boolean) {
        val pm = context.packageManager
        // Enable the destination first so an OEM failure never leaves the app
        // without a launcher. Alias class names use the manifest namespace,
        // which differs from the beta application ID.
        val enable = component(if (enableNotepad) "LauncherNotepad" else "LauncherTPost")
        val disable = component(if (enableNotepad) "LauncherTPost" else "LauncherNotepad")
        pm.setComponentEnabledSetting(enable, PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(disable, PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)
    }
}
