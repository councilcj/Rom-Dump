package com.romdev.infodumper.dump

import android.accounts.AccountManager
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** Parses the UTF-16 string out of `service call` Parcel text output. */
internal fun parseParcelString(out: String): String? {
    val words = Regex("0x[0-9a-fA-F]{8}:((?:\\s+[0-9a-fA-F]{8})+)").findAll(out)
        .flatMap { it.groupValues[1].trim().split(Regex("\\s+")).asSequence() }
        .map { it.toLong(16) }.toList()
    if (words.size < 3 || words[0] != 0L) return null
    val len = words[1].toInt()
    if (len <= 0 || len > 64) return null
    val sb = StringBuilder()
    var i = 2
    while (sb.length < len && i < words.size) {
        val w = words[i++]
        sb.append((w and 0xFFFF).toInt().toChar())
        if (sb.length < len) sb.append(((w shr 16) and 0xFFFF).toInt().toChar())
    }
    return sb.toString()
}

private suspend fun DumpContext.serviceCall(args: String): String? =
    parseParcelString(text("service call iphonesubinfo $args", 20))

private fun <T> tryGet(block: () -> T): String =
    try {
        block().toString()
    } catch (t: Throwable) {
        "unavailable (${t.javaClass.simpleName})"
    }

internal val piiCategories: List<DumpCategory> = listOf(
    cat(
        "device_ids", Section.PII, "Device identifiers",
        "IMEI(s), MEID, serial number, Android ID and advertising ID.",
        "Reads: Settings.Secure ANDROID_ID, TelephonyManager IMEI/MEID, Build.getSerial, iphonesubinfo via root, serial/IMEI properties, GMS adid_settings.xml.",
        pii = true, piiNote = "Uniquely identifies this device and can be tied to you. Never post this file publicly."
    ) {
        val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val sb = StringBuilder()
        sb.appendLine("Android ID (Settings.Secure): ${tryGet { Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID) }}")
        for (slot in 0..1) sb.appendLine("TelephonyManager.getImei($slot): ${tryGet { tm.getImei(slot) }}")
        sb.appendLine("TelephonyManager.getMeid(): ${tryGet { tm.meid }}")
        sb.appendLine("Build.getSerial(): ${tryGet { Build.getSerial() }}")
        sb.appendLine()
        sb.appendLine("# Root: service call iphonesubinfo (best effort, transaction numbers vary by Android version)")
        for (a in listOf("1 s16 com.android.shell", "1", "3 i32 0 s16 com.android.shell", "3 i32 1 s16 com.android.shell")) {
            sb.appendLine("service call iphonesubinfo $a => ${serviceCall(a) ?: "no value"}")
        }
        sb.appendLine()
        writeText("07_pii/device_ids.txt", sb.toString())
        sections(
            "07_pii/device_ids.txt",
            fb(
                "android_id (root)", "settings get secure android_id", "cmd settings get secure android_id",
                "content query --uri content://settings/secure --where \"name='android_id'\"",
                "grep -o 'name=\"android_id\"[^/]*' /data/system/users/0/settings_secure.xml"
            ),
            fb("serial properties", "getprop | grep -iE 'serial'", "cat /proc/cpuinfo | grep -i serial"),
            fb(
                "serial number (hardware / device-tree)",
                "cat /sys/devices/soc0/serial_number", "cat /proc/device-tree/serial-number", "cat /sys/firmware/devicetree/base/serial-number",
                "cat /sys/class/android_usb/android0/iSerial", "getprop ro.serialno"
            ),
            fb(
                "Google advertising ID (GMS adid_settings.xml)",
                "cat /data/data/com.google.android.gms/shared_prefs/adid_settings.xml",
                "cat /data/user/0/com.google.android.gms/shared_prefs/adid_settings.xml",
                "cat /data_mirror/data_ce/null/0/com.google.android.gms/shared_prefs/adid_settings.xml"
            ),
            reset = false
        )
        sections(
            "07_pii/identifier_props.txt",
            fb(
                "identifier-like properties (unredacted)",
                "getprop | grep -iE 'serial|imei|meid|iccid|imsi|macaddr|macaddress|btaddr|bdaddr'",
                "/system/bin/getprop | grep -iE 'serial|imei|meid|iccid|imsi|mac'"
            )
        )
    },
    cat(
        "sim_info", Section.PII, "SIM & subscriber info",
        "SIM state, ICCID, IMSI, phone number and subscription records.",
        "Reads: TelephonyManager, SubscriptionManager, dumpsys isub, content://telephony/siminfo, SIM properties.",
        pii = true, piiNote = "Contains your SIM serial, subscriber ID and possibly your phone number."
    ) {
        val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val sb = StringBuilder()
        sb.appendLine("simState=${tryGet { tm.simState }} simOperator=${tryGet { tm.simOperator }} simOperatorName=${tryGet { tm.simOperatorName }} simCountry=${tryGet { tm.simCountryIso }}")
        sb.appendLine("line1Number=${tryGet { tm.line1Number }}")
        sb.appendLine("subscriberId=${tryGet { tm.subscriberId }}")
        sb.appendLine("simSerialNumber=${tryGet { tm.simSerialNumber }}")
        try {
            val sm = app.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            sm.activeSubscriptionInfoList?.forEach { si ->
                sb.appendLine("sub ${si.subscriptionId} slot=${si.simSlotIndex} carrier=${si.carrierName} iccId=${si.iccId} number=${si.number} country=${si.countryIso} mcc/mnc=${si.mccString}/${si.mncString}")
            } ?: sb.appendLine("no active subscriptions visible")
        } catch (t: Throwable) {
            sb.appendLine("SubscriptionManager unavailable (${t.javaClass.simpleName})")
        }
        sb.appendLine()
        writeText("07_pii/sim_info.txt", sb.toString())
        sections(
            "07_pii/sim_info.txt",
            fb("dumpsys isub", "dumpsys isub", "dumpsys telephony.registry | grep -iE 'sub|iccid|slot'"),
            fb(
                "telephony siminfo provider", "content query --uri content://telephony/siminfo",
                "content query --uri content://telephony/siminfo/subId", "content query --uri content://telephony/carriers/preferapn"
            ),
            fb("SIM properties", "getprop | grep -E 'gsm\\.(sim|operator)|persist\\.radio|ril\\.'", "getprop | grep -iE 'sim|operator'"),
            reset = false
        )
    },
    cat(
        "mac_hw", Section.PII, "MAC addresses & hardware serials",
        "Wi-Fi / Bluetooth / interface MAC addresses and SoC, USB and storage serials.",
        "Reads: /sys/class/net/*/address, ip link, bluetooth_address setting, /sys/devices/soc0/serial_number, USB gadget serial, /proc/cpuinfo serial, eMMC/UFS serial attributes.",
        pii = true, piiNote = "Hardware addresses and serials are permanent device identifiers."
    ) {
        sections(
            "07_pii/mac_addresses.txt",
            fb(
                "interface addresses", "for n in /sys/class/net/*; do echo \"\$(basename \$n) \$(cat \$n/address 2>/dev/null)\"; done",
                "ip link", "ifconfig -a", "cat /proc/net/arp", optional = false
            ),
            fb("ip link", "ip link", "ip -o link", "ifconfig -a"),
            fb("bluetooth_address setting", "settings get secure bluetooth_address", "cmd settings get secure bluetooth_address"),
            fb(
                "bluetooth hci", "for n in /sys/class/bluetooth/*; do echo \"\$n: \$(cat \$n/address 2>/dev/null)\"; done",
                "cat /sys/class/bluetooth/hci0/address", "getprop | grep -iE 'bdaddr|btaddr|bt.*mac'"
            )
        )
        sections(
            "07_pii/hw_serials.txt",
            fb("SoC serial", "cat /sys/devices/soc0/serial_number", "cat /sys/devices/system/soc/soc0/serial_number", "cat /proc/device-tree/serial-number", "cat /sys/firmware/devicetree/base/serial-number"),
            fb("USB gadget serial", "cat /sys/class/android_usb/android0/iSerial /sys/devices/virtual/android_usb/android0/iSerial 2>&1", "cat /config/usb_gadget/g1/strings/0x409/serialnumber", "cat /sys/class/udc/*/device/serial"),
            fb("cpuinfo serial", "grep -i serial /proc/cpuinfo", "cat /proc/cpuinfo | grep -iE 'serial|hardware'"),
            fb("storage serials", "cat /sys/block/mmcblk0/device/serial /sys/block/sda/device/serial 2>&1", "cat /sys/block/sd*/device/serial /sys/block/mmcblk*/device/serial /sys/block/nvme*/device/serial 2>&1"),
            fb("serial properties", "getprop | grep -iE 'serialno|serialnumber'", "getprop ro.serialno; getprop ro.boot.serialno; getprop ro.vendor.serialno")
        )
    },
    cat(
        "accounts_apps", Section.PII, "Accounts & app data markers",
        "Accounts registered on the device and which apps have user-data directories.",
        "Reads: AccountManager, dumpsys account, ls -l /data/user/0 and /data/user (directory names only, never app contents).",
        pii = true, piiNote = "Contains your account e-mail addresses/usernames and a fingerprint of the apps you use."
    ) {
        val sb = StringBuilder("# AccountManager\n")
        try {
            val accounts = AccountManager.get(app).accounts
            if (accounts.isEmpty()) sb.appendLine("(none visible)")
            accounts.forEach { sb.appendLine("${it.type}: ${it.name}") }
        } catch (t: Throwable) {
            sb.appendLine("AccountManager unavailable (${t.javaClass.simpleName})")
        }
        sb.appendLine()
        writeText("07_pii/accounts.txt", sb.toString())
        sections(
            "07_pii/accounts.txt",
            fb("dumpsys account", "dumpsys account", "cmd account list", "ls -l /data/system_ce/0 /data/system_de/0 2>&1"),
            reset = false
        )
        sections(
            "07_pii/app_data_markers.txt",
            fb("/data/user/0 (apps with user data)", "ls -l /data/user/0", "ls -l /data/data", "ls -l /data/user_de/0", "ls -l /data_mirror/data_ce/null/0"),
            fb("/data/user", "ls -l /data/user", "ls -l /data/user_de", "ls /data")
        )
    },
    cat(
        "sms_contacts_counts", Section.PII, "SMS / contacts / call-log counts",
        "ONLY the number of rows in the SMS, MMS, contacts and call-log databases.",
        "Reads: row counts via content query (projection _id only). Message bodies, numbers, names and call details are never read.",
        pii = true, piiNote = "Counts only, but still reveals how much personal data lives on the device."
    ) {
        fun count(uri: String) = "n=\$(content query --uri $uri --projection _id 2>/dev/null | grep -c '^Row:'); echo \"rows: \$n\""
        sections(
            "07_pii/sms_contacts_counts.txt",
            Item("SMS", count("content://sms"), optional = true),
            Item("MMS", count("content://mms"), optional = true),
            Item("Contacts", count("content://com.android.contacts/contacts"), optional = true),
            Item("Call log", count("content://call_log/calls"), optional = true)
        )
    },
    cat(
        "location", Section.PII, "Location settings & providers",
        "Location mode, allowed providers and the location service state.",
        "Reads: LocationManager providers, secure location settings, dumpsys location (may include last known locations).",
        pii = true, piiNote = "dumpsys location can contain recent coordinates of where you have been."
    ) {
        val sb = StringBuilder("# LocationManager\n")
        try {
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            sb.appendLine("isLocationEnabled=${lm.isLocationEnabled} providers=${lm.allProviders.joinToString()}")
        } catch (t: Throwable) {
            sb.appendLine("LocationManager unavailable (${t.javaClass.simpleName})")
        }
        sb.appendLine()
        writeText("07_pii/location.txt", sb.toString())
        sections(
            "07_pii/location.txt",
            fb("location settings", "settings list secure | grep -i location", "cmd settings list secure | grep -i location", "grep -i location /data/system/users/0/settings_secure.xml"),
            fb("dumpsys location", "dumpsys location", "cmd location is-location-enabled", timeoutSec = 90),
            reset = false
        )
    },
    cat(
        "settings_secure", Section.PII, "Secure settings table",
        "The complete secure settings table.",
        "Reads: settings list secure (can include android_id, bluetooth address, accessibility/IME choices, location state).",
        pii = true, piiNote = "Secure settings can hold identifiers and personal configuration."
    ) {
        sections(
            "07_pii/settings_secure.txt",
            fb(
                "settings list secure", "settings list secure", "cmd settings list secure",
                "content query --uri content://settings/secure",
                "abx2xml /data/system/users/0/settings_secure.xml - 2>/dev/null || cat /data/system/users/0/settings_secure.xml",
                optional = false
            )
        )
    }
)
