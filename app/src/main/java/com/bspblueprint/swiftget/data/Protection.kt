package com.bspblueprint.swiftget.data

import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack

/** How torrents may use the network: what Settings asks for, and the VPN that is up right now. */
data class Protection(
    /** Torrents only go out through a VPN. */
    val vpnOnly: Boolean,
    /** Only encrypted connections to other peers. */
    val encrypted: Boolean,
    /** The VPN's own addresses on this phone. Empty when no VPN is connected. */
    val vpn: List<String>,
) {
    /** Torrents have to wait. */
    val blocked: Boolean get() = vpnOnly && vpn.isEmpty()

    /**
     * Writes this into the engine's settings. With VPN only, every connection is tied to the VPN's
     * address, so when the VPN drops they fail instead of carrying on over the normal network,
     * even in the moment before the app hears about it. Without a VPN they're tied to this phone
     * itself and reach nobody.
     */
    fun apply(pack: SettingsPack) {
        val addresses = if (vpnOnly) vpn.ifEmpty { listOf("127.0.0.1") } else emptyList()
        pack.listenInterfaces(
            if (vpnOnly) addresses.joinToString(",") { if (':' in it) "[$it]:$PORT" else "$it:$PORT" }
            else "0.0.0.0:$PORT,[::]:$PORT",
        )
        pack.setString(settings_pack.string_types.outgoing_interfaces.swigValue(), addresses.joinToString(","))
        // These talk to the router and the local network directly, around any VPN.
        pack.setEnableLsd(!vpnOnly)
        pack.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), !vpnOnly)
        pack.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), !vpnOnly)

        val policy = if (encrypted) settings_pack.enc_policy.pe_forced else settings_pack.enc_policy.pe_enabled
        val level = if (encrypted) settings_pack.enc_level.pe_rc4 else settings_pack.enc_level.pe_both
        pack.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), policy.swigValue())
        pack.setInteger(settings_pack.int_types.in_enc_policy.swigValue(), policy.swigValue())
        pack.setInteger(settings_pack.int_types.allowed_enc_level.swigValue(), level.swigValue())
    }

    private companion object {
        const val PORT = 6881
    }
}
