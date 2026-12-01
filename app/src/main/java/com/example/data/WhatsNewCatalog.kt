package com.example.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Immutable
import com.example.BuildConfig

@Immutable
data class WhatsNewFeatureItem(
    val id: String,
    val title: String,
    val description: String,
    val badgeText: String
)

object WhatsNewCatalog {

    val highlights: List<WhatsNewFeatureItem> = listOf(
        WhatsNewFeatureItem(
            id = "v136_proximity_share_overhaul",
            title = "v1.3.6 Stronger BLE & Real Transfer Engine",
            description = "Rebranded to Veylora (Drop Core) with stricter close-range BLE proximity, verified Camera & Gallery Share handshakes that require receiver Accept + Gallery save, and reliable in-app Aura Card & media transfers.",
            badgeText = "v1.3.6"
        ),
        WhatsNewFeatureItem(
            id = "v135_stability",
            title = "v1.3.5 Bug Fixes & Stability",
            description = "Strict two-phone proximity and receiver Accept verification before Sharing/Shared, in-overlay animation playback over other apps, and rock-solid Contact Card swap symmetry.",
            badgeText = "v1.3.5"
        ),
        WhatsNewFeatureItem(
            id = "v134_namedrop_share",
            title = "NameDrop Share & Gallery Save",
            description = "Stays ready in the background for Gallery Share -> NameDrop Share with fast local Wi-Fi socket transfer, BLE fallback, and automatic saving directly to your Gallery.",
            badgeText = "v1.3.4"
        ),
        WhatsNewFeatureItem(
            id = "camera_star_sweep",
            title = "Dolphin Orbit, Star Burst & Sweep",
            description = "Two luminous dolphins swim around the star and vanish, then the star shoots upward, bursts, comes back to life, rises into the camera cutout, and sweeps the screen edges inside the overlay.",
            badgeText = "Animation"
        ),
        WhatsNewFeatureItem(
            id = "gemini_watcher",
            title = "Gemini Intelligence Diagnostics",
            description = "Logs target peer discovery, RSSI signal checks, receiver Accept/Decline handshakes, and overlay attachment bounds with a one-tap AI Fix Prompt.",
            badgeText = "Watcher"
        )
    )

    fun buildInstallSignature(
        versionCode: Long,
        versionName: String,
        lastUpdateTimeMs: Long
    ): String {
        val cleanName = versionName.trim().ifEmpty { "1.0" }
        return "$versionCode|$cleanName|$lastUpdateTimeMs"
    }

    fun shouldShowWhatsNew(savedSignature: String, currentSignature: String): Boolean {
        if (currentSignature.isBlank()) return false
        return savedSignature.trim() != currentSignature.trim()
    }

    fun getCurrentInstallSignature(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val name = pkgInfo.versionName ?: BuildConfig.VERSION_NAME
            buildInstallSignature(
                versionCode = code,
                versionName = name,
                lastUpdateTimeMs = pkgInfo.lastUpdateTime
            )
        }.getOrElse {
            buildInstallSignature(
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                versionName = BuildConfig.VERSION_NAME,
                lastUpdateTimeMs = 0L
            )
        }
    }

    fun getVersionDisplayLabel(): String {
        return "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
    }
}
