package me.iyou.mobile

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import me.iyou.mobile.core.domain.models.EnclaveAccentColor

/**
 * Manages dynamic launcher icon switching via Android `<activity-alias>` and PackageManager.
 * Conforms to OMNI-ENCLAVE-UI-V1 dynamic icon specifications.
 */
object LauncherIconManager {

    val ALIAS_MAP: Map<EnclaveAccentColor, String> = mapOf(
        EnclaveAccentColor.VIOLET to "me.iyou.mobile.MainActivityViolet",
        EnclaveAccentColor.INDIGO to "me.iyou.mobile.MainActivityIndigo",
        EnclaveAccentColor.EMERALD to "me.iyou.mobile.MainActivityEmerald",
        EnclaveAccentColor.TEAL to "me.iyou.mobile.MainActivityTeal",
        EnclaveAccentColor.AMBER to "me.iyou.mobile.MainActivityAmber",
        EnclaveAccentColor.ROSE to "me.iyou.mobile.MainActivityRose"
    )

    fun updateLauncherIcon(
        context: Context,
        accentColor: EnclaveAccentColor,
        syncEnabled: Boolean
    ) {
        val targetAlias = if (syncEnabled) {
            ALIAS_MAP[accentColor] ?: "me.iyou.mobile.MainActivityViolet"
        } else {
            "me.iyou.mobile.MainActivityViolet"
        }

        val pm = context.packageManager
        val packageName = context.packageName

        for ((_, aliasName) in ALIAS_MAP) {
            val component = ComponentName(packageName, aliasName)
            val currentState = pm.getComponentEnabledSetting(component)
            val targetState = if (aliasName == targetAlias) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }

            if (currentState != targetState) {
                try {
                    pm.setComponentEnabledSetting(
                        component,
                        targetState,
                        PackageManager.DONT_KILL_APP
                    )
                } catch (_: Exception) {}
            }
        }
    }
}
