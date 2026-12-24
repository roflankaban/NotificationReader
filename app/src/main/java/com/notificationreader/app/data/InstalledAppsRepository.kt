package com.notificationreader.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val icon: ImageBitmap?
)

class InstalledAppsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val ownPackage = appContext.packageName

        val applications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        applications
            .asSequence()
            .filter { it.packageName != ownPackage }
            .map { appInfo ->
                val isSystemFlag = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val hasLaunchIntent = pm.getLaunchIntentForPackage(appInfo.packageName) != null
                val isSystemOnly = isSystemFlag && !isUpdatedSystem && !hasLaunchIntent

                val label = runCatching {
                    pm.getApplicationLabel(appInfo).toString().trim()
                }.getOrDefault(appInfo.packageName).ifBlank { appInfo.packageName }

                val icon = iconCache[appInfo.packageName] ?: runCatching {
                    pm.getApplicationIcon(appInfo)
                        .toBitmap(width = ICON_SIZE_PX, height = ICON_SIZE_PX)
                        .asImageBitmap()
                }.getOrNull()?.also { bitmap ->
                    iconCache[appInfo.packageName] = bitmap
                }

                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    label = label,
                    isSystemApp = isSystemOnly,
                    icon = icon
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    companion object {
        private const val ICON_SIZE_PX = 96
    }
}
