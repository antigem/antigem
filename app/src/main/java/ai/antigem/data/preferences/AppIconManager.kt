package ai.antigem.data.preferences

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Manages selectable AntiGem home-screen launcher icons via Manifest `<activity-alias>` entries.
 * Mirrors [TerminalLauncherManager] by using Android's [PackageManager] as the source of truth
 * while keeping [ai.antigem.MainActivity] itself always enabled for deep links and file intents.
 */
object AppIconManager {
    const val STYLE_DEFAULT = "DEFAULT"
    const val STYLE_LIQUID_GLASS_LIGHT = "LIQUID_GLASS_LIGHT"
    const val STYLE_LIQUID_GLASS_DARK = "LIQUID_GLASS_DARK"

    private const val TAG = "AppIconManager"

    fun getDefaultComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.antigem.MainActivityDefaultAlias")

    fun getLiquidGlassLightComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.antigem.MainActivityLiquidGlassLightAlias")

    fun getLiquidGlassDarkComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.antigem.MainActivityLiquidGlassDarkAlias")

    /**
     * Inspects Android's PackageManager to determine which AntiGem launcher icon alias is active.
     */
    fun getIconStyle(context: Context): String {
        return try {
            val pm = context.packageManager
            when {
                pm.getComponentEnabledSetting(getLiquidGlassLightComponent(context)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> STYLE_LIQUID_GLASS_LIGHT
                pm.getComponentEnabledSetting(getLiquidGlassDarkComponent(context)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> STYLE_LIQUID_GLASS_DARK
                else -> STYLE_DEFAULT
            }
        } catch (_: Exception) {
            STYLE_DEFAULT
        }
    }

    /**
     * Switches the active launcher icon alias. Enables the target alias first before disabling
     * the others so the launcher always sees at least one active entry.
     */
    fun applyIconStyle(context: Context, style: String) {
        val pm = context.packageManager
        val defaultAlias = getDefaultComponent(context)
        val lightAlias = getLiquidGlassLightComponent(context)
        val darkAlias = getLiquidGlassDarkComponent(context)

        val target = when (style) {
            STYLE_LIQUID_GLASS_LIGHT -> lightAlias
            STYLE_LIQUID_GLASS_DARK -> darkAlias
            else -> defaultAlias
        }
        val others = listOf(defaultAlias, lightAlias, darkAlias).filter { it != target }

        try {
            setComponentSafe(pm, target, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            for (other in others) {
                setComponentSafe(pm, other, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            }
            Log.d(TAG, "Applied AntiGem launcher icon style: $style")
        } catch (e: Exception) {
            Log.e(TAG, "Error updating app icon style: ${e.message}", e)
        }
    }

    private fun setComponentSafe(pm: PackageManager, component: ComponentName, state: Int) {
        try {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        } catch (e: Exception) {
            Log.w(TAG, "Component ${component.shortClassName} update warning: ${e.message}")
        }
    }
}
