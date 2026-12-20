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
            Item("settings get secure android_id", "settings get secure android_id", optional = true),
            Item("serial properties", "getprop | grep -iE 'serial'", optional = true),
            Item("Google advertising ID (GMS adid_settings.xml)", "cat /data/data/com.google.android.gms/shared_prefs/adid_settings.xml", optional = true),
            reset = false
        )
        sections(
            "07_pii/identifier_props.txt",
            Item("identifier-like properties (unredacted)", "getprop | grep -iE 'serial|imei|meid|iccid|imsi|macaddr|macaddress|btaddr|bdaddr'", optional = true)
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
            Item("dumpsys isub", "dumpsys isub", optional = true),
            Item("telephony siminfo provider", "content query --uri content://telephony/siminfo", optional = true),
            Item("SIM properties", "getprop | grep -E 'gsm\\.(sim|operator)|persist\\.radio|ril\\.'", optional = true),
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
            Item("interface addresses", "for n in /sys/class/net/*; do echo \"\$(basename \$n) \$(cat \$n/address 2>/dev/null)\"; done"),
            Item("ip link", "ip link"),
            Item("bluetooth_address setting", "settings get secure bluetooth_address", optional = true),
            Item("bluetooth hci", "for n in /sys/class/bluetooth/*; do echo \"\$n: \$(cat \$n/address 2>/dev/null)\"; done", optional = true)
        )
        sections(
            "07_pii/hw_serials.txt",
            Item("SoC serial", "cat /sys/devices/soc0/serial_number", optional = true),
            Item("USB gadget serial", "cat /sys/class/android_usb/android0/iSerial /sys/devices/virtual/android_usb/android0/iSerial 2>&1", optional = true),
            Item("cpuinfo serial", "grep -i serial /proc/cpuinfo", optional = true),
            Item("storage serials", "cat /sys/block/mmcblk0/device/serial /sys/block/sda/device/serial 2>&1", optional = true),
            Item("serial properties", "getprop | grep -iE 'serialno|serialnumber'", optional = true)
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
        sections("07_pii/accounts.txt", Item("dumpsys account", "dumpsys account", optional = true), reset = false)
        sections(
            "07_pii/app_data_markers.txt",
            Item("/data/user/0 (apps with user data)", "ls -l /data/user/0", optional = true),
            Item("/data/user", "ls -l /data/user", optional = true)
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
            Item("location settings", "settings list secure | grep -i location", optional = true),
            Item("dumpsys location", "dumpsys location", optional = true, timeoutSec = 90),
            reset = false
        )
    },
    cat(
        "settings_secure", Section.PII, "Secure settings table",
        "The complete secure settings table.",
        "Reads: settings list secure (can include android_id, bluetooth address, accessibility/IME choices, location state).",
        pii = true, piiNote = "Secure settings can hold identifiers and personal configuration."
    ) {
        sections("07_pii/settings_secure.txt", Item("settings list secure", "settings list secure"))
    }
)
