package com.aiduo.app

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import android.text.TextUtils

internal data class InstalledAppCheck(
    val label: String,
    val packageName: String,
    val versionName: String?,
    val canLaunch: Boolean
)

internal data class AppAccessCheck(
    val notificationAccess: Boolean,
    val usageAccess: Boolean,
    val writeSettings: Boolean,
    val batteryOptimizationExempt: Boolean
)

internal class AppDiagnostics(private val context: Context) {
    fun scanLaunchableApps(): List<InstalledAppCheck> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                val packageName = activity.packageName
                val appInfo = try {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(packageName, 0)
                    }
                } catch (_: Exception) { return@mapNotNull null }
                InstalledAppCheck(
                    label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: packageName,
                    packageName = packageName,
                    versionName = appInfo.versionName,
                    canLaunch = pm.getLaunchIntentForPackage(packageName) != null
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun accessStatus(): AppAccessCheck {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val notificationAccess = !TextUtils.isEmpty(enabledListeners) &&
            enabledListeners.split(':').any { it.contains(context.packageName) }

        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val usageAccess = try {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) { false }

        return AppAccessCheck(
            notificationAccess = notificationAccess,
            usageAccess = usageAccess,
            writeSettings = Settings.System.canWrite(context),
            batteryOptimizationExempt = if (android.os.Build.VERSION.SDK_INT >= 23) {
                val power = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                power.isIgnoringBatteryOptimizations(context.packageName)
            } else true
        )
    }

    fun openApp(packageName: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (_: Exception) { false }
    }

    fun openAppSettings(packageName: String): Boolean {
        return try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (_: Exception) { false }
    }

    fun openSpecialAccessSettings(action: String) {
        val intent = when (action) {
            "notifications" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "usage" -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            "write" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(android.net.Uri.parse("package:${context.packageName}"))
            "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
