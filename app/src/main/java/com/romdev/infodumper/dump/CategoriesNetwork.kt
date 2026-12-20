package com.romdev.infodumper.dump

import android.bluetooth.BluetoothManager
import android.content.Context
import android.telephony.TelephonyManager

internal val networkCategories: List<DumpCategory> = listOf(
    cat(
        "net_interfaces", Section.NETWORK, "Interfaces, routes & DNS",
        "Network interfaces, addresses, routing tables, rules, neighbours and DNS configuration.",
        "Reads: ip addr / link / route / rule / neigh, ifconfig, /proc/net/dev, DNS/DHCP properties, dumpsys dnsresolver.",
        pii = true, piiNote = "Contains IP addresses, MAC addresses and the MACs/IPs of other devices on your LAN."
    ) {
        sections(
            "03_network/interfaces.txt",
            Item("ip addr", "ip addr"), Item("ip -s link", "ip -s link"),
            Item("ifconfig -a", "ifconfig -a", optional = true), Item("/proc/net/dev", "cat /proc/net/dev")
        )
        sections(
            "03_network/routes.txt",
            Item("ip route (all tables)", "ip route show table all"),
            Item("ip -6 route (all tables)", "ip -6 route show table all", optional = true),
            Item("ip rule", "ip rule show"), Item("ip neigh", "ip neigh show", optional = true)
        )
        sections(
            "03_network/dns.txt",
            Item("DNS / DHCP properties", "getprop | grep -iE 'dns|dhcp'", optional = true),
            Item("dumpsys dnsresolver", "dumpsys dnsresolver", optional = true),
            Item("/etc/resolv.conf", "cat /etc/resolv.conf", optional = true)
        )
    },
    cat(
        "wifi", Section.NETWORK, "Wi-Fi",
        "Wi-Fi service state, interface MAC and Wi-Fi properties.",
        "Reads: dumpsys wifi, wlan interface link info, Wi-Fi properties. Wi-Fi passwords / WifiConfigStore files are NOT read.",
        pii = true, piiNote = "Contains MAC addresses plus SSIDs/BSSIDs of current and remembered networks."
    ) {
        sections(
            "03_network/wifi.txt",
            Item("dumpsys wifi", "dumpsys wifi", timeoutSec = 90),
            Item("wlan interfaces", "ip link show 2>&1 | grep -iA1 wlan", optional = true),
            Item("Wi-Fi properties", "getprop | grep -iE 'wifi|wlan'", optional = true)
        )
    },
    cat(
        "bluetooth", Section.NETWORK, "Bluetooth",
        "Bluetooth adapter state, local address and bonded devices.",
        "Reads: BluetoothAdapter bonded devices (needs permission), dumpsys bluetooth_manager, bluetooth address setting. Pairing keys are NOT read.",
        pii = true, piiNote = "Contains your Bluetooth MAC and names/MACs of every paired device."
    ) {
        val sb = StringBuilder("# BluetoothAdapter\n")
        try {
            val ad = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (ad == null) sb.appendLine("No Bluetooth adapter") else {
                sb.appendLine("enabled=${ad.isEnabled} name=${ad.name}")
                ad.bondedDevices.forEach { d -> sb.appendLine("bonded: ${d.name} ${d.address} type=${d.type}") }
            }
        } catch (e: SecurityException) {
            sb.appendLine("BLUETOOTH_CONNECT permission not granted: ${e.message}")
        } catch (e: Exception) {
            sb.appendLine("error: ${e.javaClass.simpleName}: ${e.message}")
        }
        sb.appendLine()
        writeText("03_network/bluetooth.txt", sb.toString())
        sections(
            "03_network/bluetooth.txt",
            Item("dumpsys bluetooth_manager", "dumpsys bluetooth_manager", optional = true, timeoutSec = 90),
            Item("bluetooth_address setting", "settings get secure bluetooth_address", optional = true),
            Item("bluetooth properties", "getprop | grep -i bluetooth", optional = true),
            reset = false
        )
    },
    cat(
        "cellular", Section.NETWORK, "Cellular & telephony state",
        "Radio/baseband state, operator, SIM state and telephony registry. IMEI/ICCID are in the PII section.",
        "Reads: TelephonyManager state, dumpsys telephony.registry, radio/RIL properties (identifiers redacted).",
        pii = true, piiNote = "Contains operator, cell and subscription state."
    ) {
        val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val sb = StringBuilder("# TelephonyManager\n")
        sb.appendLine("phoneType=${runCatching { tm.phoneType }.getOrNull()}")
        sb.appendLine("networkOperatorName=${runCatching { tm.networkOperatorName }.getOrNull()} networkOperator=${runCatching { tm.networkOperator }.getOrNull()} country=${runCatching { tm.networkCountryIso }.getOrNull()}")
        sb.appendLine("simState=${runCatching { tm.simState }.getOrNull()} dataState=${runCatching { tm.dataState }.getOrNull()} roaming=${runCatching { tm.isNetworkRoaming }.getOrNull()}")
        sb.appendLine("networkType=${runCatching { tm.dataNetworkType }.getOrElse { "n/a (${it.javaClass.simpleName})" }}")
        sb.appendLine()
        writeText("03_network/telephony.txt", sb.toString())
        sections(
            "03_network/telephony.txt",
            Item("dumpsys telephony.registry", "dumpsys telephony.registry", optional = true),
            Item("radio / RIL properties", "getprop | $REDACT_PROPS | grep -E '^\\[(gsm|ril|persist\\.radio|persist\\.vendor\\.radio|vendor\\.ril|ro\\.telephony)'", optional = true),
            reset = false
        )
    },
    cat(
        "ports_vpn", Section.NETWORK, "Open ports & VPN",
        "Listening sockets, TCP/UDP tables and VPN state.",
        "Reads: netstat / ss, /proc/net/tcp|tcp6|udp|udp6, VPN info from dumpsys connectivity, tun interfaces. VPN credentials/profiles are NOT read.",
        pii = true, piiNote = "Contains local/remote IP addresses and ports of active connections."
    ) {
        sections(
            "03_network/netstat.txt",
            Item("netstat -tulnp", "netstat -tulnp", optional = true),
            Item("ss -tulnp", "ss -tulnp", optional = true),
            Item("/proc/net/tcp", "cat /proc/net/tcp /proc/net/tcp6"),
            Item("/proc/net/udp", "cat /proc/net/udp /proc/net/udp6")
        )
        sections(
            "03_network/vpn.txt",
            Item("VPN info (dumpsys connectivity)", "dumpsys connectivity | grep -i -B2 -A8 vpn", optional = true, timeoutSec = 90),
            Item("tun interfaces", "ip link show type tun 2>&1", optional = true),
            Item("always-on VPN setting", "settings get secure always_on_vpn_app", optional = true)
        )
    }
)
