package com.saif.downloader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Ikev2VpnProfile
import android.net.VpnManager
import android.net.VpnProfileState
import android.os.Build
import androidx.annotation.RequiresApi

internal enum class Tunnel(val label: String) {
    IDLE("Disconnected"),
    STARTING("Connecting…"),
    UP("Connected"),
    ERROR("Connection failed. Check the server, identity, credentials and certificate."),
    UNKNOWN("Check the VPN status in Android settings.")
}

internal fun supportsVpn(context: Context) = Build.VERSION.SDK_INT >= 30 &&
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_IPSEC_TUNNELS) &&
    context.getSystemService(VpnManager::class.java) != null

// VpnManager owns one profile for this package. Velox stores only its display host.
// Never use TRANSPORT_VPN alone to attribute another app's tunnel to Velox.
@RequiresApi(30)
internal class PlatformVpn(context: Context, private val settings: AppSettings) {
    private val manager = requireNotNull(context.applicationContext.getSystemService(VpnManager::class.java))
    val host get() = settings.choice("ikeServer", "")

    fun provision(server: String, identity: String, username: String, password: String): Intent? {
        val target = networkHost(server)
        checkVpnLogin(identity, username, password)
        val profile = Ikev2VpnProfile.Builder(target, identity)
            .setAuthUsernamePassword(username, password, null)
            .setBypassable(false)
            .build()
        val consent = manager.provisionVpnProfile(profile)
        settings.choose("ikeServer", target)
        return consent
    }

    @Suppress("DEPRECATION")
    fun start() {
        if (Build.VERSION.SDK_INT >= 33) manager.startProvisionedVpnProfileSession()
        else manager.startProvisionedVpnProfile()
    }

    fun stop() = manager.stopProvisionedVpnProfile()

    fun forget() {
        manager.deleteProvisionedVpnProfile()
        settings.save("ikeServer", emptyList())
    }

    fun status(): Tunnel {
        if (Build.VERSION.SDK_INT < 33) return Tunnel.UNKNOWN
        return when (manager.provisionedVpnProfileState?.state) {
            VpnProfileState.STATE_CONNECTED -> Tunnel.UP
            VpnProfileState.STATE_CONNECTING -> Tunnel.STARTING
            VpnProfileState.STATE_DISCONNECTED, null -> Tunnel.IDLE
            VpnProfileState.STATE_FAILED -> Tunnel.ERROR
            else -> Tunnel.UNKNOWN
        }
    }
}
