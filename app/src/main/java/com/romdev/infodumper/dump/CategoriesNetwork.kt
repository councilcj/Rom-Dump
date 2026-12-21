package com.romdev.infodumper.dump

import android.bluetooth.BluetoothManager
import android.content.Context
import android.telephony.TelephonyManager

internal val networkCategories: List<DumpCategory> = listOf(
    cat(
        "net_interfaces", Section.NETWORK, "Interfaces, routes & DNS",
        "Network interfaces, addresses, routing tables, rules, neighbours and DNS configuration.",
        "Reads: ip addr / link / route / rule / neigh (with ifconfig and /proc/net fallbacks), DNS/DHCP properties, dumpsys dnsresolver.",
        pii = true, piiNote = "Contains IP addresses, MAC addresses and the MACs/IPs of other devices on your LAN."
    ) {
        sections(
            "03_network/interfaces.txt",
            fb("ip addr", "ip addr", "ip -o addr", "ifconfig -a", "toybox ifconfig -a", "for n in /sys/class/net/*; do echo \"\$(basename \$n) \$(cat \$n/address) \$(cat \$n/operstate)\"; done", optional = false),
            fb("ip -s link", "ip -s link", "ip link", "cat /proc/net/dev", optional = false),
            fb("ifconfig -a", "ifconfig -a", "toybox ifconfig -a", "/system/bin/ifconfig -a"),
            fb("/proc/net/dev", "cat /proc/net/dev", optional = false)
        )
        sections(
            "03_network/routes.txt",
            fb("ip route (all tables)", "ip route show table all", "ip route", "route -n", "cat /proc/net/route", optional = false),
            fb("ip -6 route (all tables)", "ip -6 route show table all", "ip -6 route", "cat /proc/net/ipv6_route"),
            fb("ip rule", "ip rule show", "ip rule", "ip -6 rule show"),
            fb("neighbours", "ip neigh show", "ip neighbor", "cat /proc/net/arp")
        )
        sections(
            "03_network/dns.txt",
            fb("DNS / DHCP properties", "getprop | grep -iE 'dns|dhcp'", "getprop | grep net\\."),
            fb("dumpsys dnsresolver", "dumpsys dnsresolver", "ndc resolver dump", "cmd connectivity dump"),
            fb("resolv.conf", "cat /etc/resolv.conf", "cat /system/etc/resolv.conf", "cat /data/misc/net/rt_tables")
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
            fb("dumpsys wifi", "dumpsys wifi", "cmd wifi status", "dumpsys wifiscanner", timeoutSec = 90, optional = false),
            fb("wlan interfaces", "ip link show 2>&1 | grep -iA1 wlan", "cat /sys/class/net/wlan0/address /sys/class/net/wlan0/operstate", "ifconfig wlan0"),
            fb("Wi-Fi properties", "getprop | grep -iE 'wifi|wlan'", "getprop | grep -i wcnss")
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
            fb("dumpsys bluetooth_manager", "dumpsys bluetooth_manager", "dumpsys bluetooth", "cmd bluetooth_manager get-state", timeoutSec = 90),
            fb("bluetooth_address setting", "settings get secure bluetooth_address", "cat /sys/class/bluetooth/hci0/address"),
            fb("bluetooth properties", "getprop | grep -i bluetooth", "getprop | grep -iE 'bt\\.|btfm'"),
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
            fb("dumpsys telephony.registry", "dumpsys telephony.registry", "dumpsys phone", "dumpsys telephony_ims"),
            fb(
                "radio / RIL properties",
                "getprop | $REDACT_PROPS | grep -E '^\\[(gsm|ril|persist\\.radio|persist\\.vendor\\.radio|vendor\\.ril|ro\\.telephony)'",
                "getprop | $REDACT_PROPS | grep -iE 'gsm|radio|ril|telephony'"
            ),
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
            fb("listening sockets", "netstat -tulnp", "netstat -tuln", "toybox netstat -tuln", "ss -tulnp", "ss -tuln", optional = false),
            fb("/proc/net/tcp", "cat /proc/net/tcp /proc/net/tcp6", optional = false),
            fb("/proc/net/udp", "cat /proc/net/udp /proc/net/udp6", optional = false)
        )
        sections(
            "03_network/vpn.txt",
            fb("VPN info (dumpsys connectivity)", "dumpsys connectivity | grep -i -B2 -A8 vpn", "dumpsys vpn_management", "cmd connectivity dump | grep -i -A8 vpn", timeoutSec = 90),
            fb("tun interfaces", "ip link show type tun 2>&1", "ls /sys/class/net | grep -iE 'tun|ppp|wg'"),
            fb("always-on VPN setting", "settings get secure always_on_vpn_app", "settings get global always_on_vpn_app")
        )
    }
)
