package com.peekremote.mobile.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build

data class TailscaleStatus(
    val installed: Boolean,
    val vpnActive: Boolean,
)

object TailscaleHelper {
    private const val TAILSCALE_PKG = "com.tailscale.ipn"
    private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=$TAILSCALE_PKG"

    fun check(context: Context): TailscaleStatus {
        val installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    TAILSCALE_PKG,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(TAILSCALE_PKG, 0)
            }
            true
        } catch (_: Exception) {
            false
        }

        val vpnActive = try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm?.allNetworks?.any { network ->
                cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            } ?: false
        } catch (_: SecurityException) {
            false
        }

        return TailscaleStatus(installed = installed, vpnActive = vpnActive)
    }

    fun openTailscaleOrStore(context: Context): Boolean = try {
        val intent = context.packageManager.getLaunchIntentForPackage(TAILSCALE_PKG)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(PLAY_STORE_URL))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
