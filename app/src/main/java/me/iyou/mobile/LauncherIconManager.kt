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

    const val CLASSIC_ALIAS = "me.iyou.mobile.MainActivityClassic"

    val COLOR_ALIAS_MAP: Map<EnclaveAccentColor, String> = mapOf(
        EnclaveAccentColor.VIOLET to "me.iyou.mobile.MainActivityViolet",
        EnclaveAccentColor.INDIGO to "me.iyou.mobile.MainActivityIndigo",
        EnclaveAccentColor.EMERALD to "me.iyou.mobile.MainActivityEmerald",
        EnclaveAccentColor.TEAL to "me.iyou.mobile.MainActivityTeal",
        EnclaveAccentColor.AMBER to "me.iyou.mobile.MainActivityAmber",
        EnclaveAccentColor.ROSE to "me.iyou.mobile.MainActivityRose"
    )

    val ALL_ALIASES: List<String> = listOf(CLASSIC_ALIAS) + COLOR_ALIAS_MAP.values.toList()

    fun updateLauncherIcon(
        context: Context,
        accentColor: EnclaveAccentColor,
        syncEnabled: Boolean
    ) {
        val targetAlias = if (syncEnabled) {
            COLOR_ALIAS_MAP[accentColor] ?: CLASSIC_ALIAS
        } else {
            CLASSIC_ALIAS
        }

        val pm = context.packageManager
        val packageName = context.packageName

        for (aliasName in ALL_ALIASES) {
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
