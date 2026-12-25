package com.saif.downloader

internal fun networkHost(input: String): String {
    val host = input.trim().lowercase()
    require(host.length in 3..253 && '.' in host && validDnsException(host) &&
        host.split('.').all { it.length in 1..63 } && host.substringAfterLast('.').any { it in 'a'..'z' }) {
        "Enter a full server hostname without a scheme, path or port."
    }
    return host
}

internal fun checkVpnLogin(identity: String, username: String, password: String) {
    require(listOf(identity, username, password).all { value ->
        value.isNotBlank() && value.length <= 512 && value.none { it.isISOControl() }
    }) { "Enter your IKE identity, username and password." }
}

internal enum class Route { CHECKING, OFFLINE, ONLINE, LIMITED, PORTAL, UNKNOWN }

internal data class NetworkStatus(
    val route: Route = Route.CHECKING,
    val vpn: Boolean = false,
    val privateDns: String? = null,
    val link: String? = null,
    val metered: Boolean? = null
) {
    val summary: String get() = when (route) {
        Route.CHECKING -> "Checking connection…"
        Route.OFFLINE -> "Offline"
        Route.UNKNOWN -> "Network details unavailable"
        else -> {
            val access = when (route) {
                Route.PORTAL -> "Sign-in required"
                Route.LIMITED -> "Internet unverified"
                else -> "Online"
            }
            val transport = if (vpn) "VPN detected" else "No VPN detected"
            "$access · $transport"
        }
    }

    val details: String? get() {
        val cost = when (metered) {
            true -> "Metered"
            false -> "Unmetered"
            null -> null
        }
        return listOfNotNull(link, cost).joinToString(" · ").takeIf { it.isNotBlank() }
    }

    // Describe configuration separately from observed transport. A configured
    // resolver cannot prove a particular lookup travelled over HTTPS.
    fun badge(level: String): String = when {
        route == Route.CHECKING -> "…"
        route == Route.OFFLINE -> "Offline"
        route == Route.UNKNOWN -> "Unknown"
        route == Route.PORTAL -> "Sign in"
        route == Route.LIMITED -> "Limited"
        vpn -> "VPN on"
        level == "Max" -> "DNS max"
        level == "Increased" -> "DNS first"
        level == "Default" -> "Auto"
        privateDns != null && privateDns != "Inactive" -> "Private DNS"
        else -> "System"
    }
}
