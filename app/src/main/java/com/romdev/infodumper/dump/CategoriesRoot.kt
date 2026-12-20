package com.romdev.infodumper.dump

/** dumpsys services that expose identity, accounts, network or content data; only dumped with PII enabled. */
internal val PII_SERVICES = setOf(
    "account", "iphonesubinfo", "isub", "telephony.registry", "phone", "wifi", "wifip2p", "wifiscanner", "wifirtt",
    "bluetooth_manager", "location", "notification", "clipboard", "content", "user", "device_identifiers", "netstats",
    "connectivity", "ethernet", "nsd", "network_management", "carrier_config", "telecom", "telephony_ims", "ims",
    "vcn_management", "vpn_management", "input_method", "usagestats", "contacts", "isms", "imms", "sip", "usb",
    "autofill", "backup", "media_session", "dnsresolver", "netpolicy", "ipsec", "voiceinteraction"
)

internal val rootCategories: List<DumpCategory> = listOf(
    cat(
        "dumpsys_all", Section.ROOT, "Full dumpsys (one file per service)",
        "Lists every running service with dumpsys -l and dumps each one into its own file.",
        "Reads: dumpsys -l and dumpsys <service> for each service. Services exposing identity/network/account/clipboard/notification data are skipped unless PII is enabled (then they go to 07_pii/dumpsys_pii/)."
    ) {
        val listText = text("dumpsys -l", 30)
        writeText("04_dumpsys/_services_list.txt", listText + "\n")
        val services = listText.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains(' ') && !it.endsWith(":") }.toList()
        log("  ${services.size} services found")
        val used = HashSet<String>()
        val skippedPii = mutableListOf<String>()
        for ((i, s) in services.withIndex()) {
            val isPii = s.lowercase() in PII_SERVICES
            if (isPii && !piiEnabled) {
                skippedPii += s
                continue
            }
            val dir = if (isPii) "07_pii/dumpsys_pii" else "04_dumpsys"
            val base = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "svc" }
            var name = base
            var k = 2
            while (!used.add("$dir/$name")) name = base + "_" + k++
            val path = "$dir/$name.txt"
            shell(path, "dumpsys $s", 60, optional = true)
            log("  [${i + 1}/${services.size}] $s -> $path (${humanSize(file(path).length())})", LogLevel.OK)
        }
        if (skippedPii.isNotEmpty()) {
            log("  skipped ${skippedPii.size} identity/network services (PII off): ${skippedPii.joinToString()}", LogLevel.WARN)
            writeText("04_dumpsys/_services_list.txt", "\n# skipped because PII is off: ${skippedPii.joinToString(", ")}\n", append = true)
        }
    },
    cat(
        "dumpsys_critical", Section.ROOT, "dumpsys --priority CRITICAL",
        "Critical-priority dumpsys sections in a single file.",
        "Reads: dumpsys --priority CRITICAL."
    ) {
        single("04_dumpsys/_priority_critical.txt", "dumpsys --priority CRITICAL", 120, optional = true)
    },
    cat(
        "logcat", Section.ROOT, "Logcat & kernel log",
        "Full logcat for the main, system, crash, events and kernel buffers plus dmesg.",
        "Reads: logcat -d per buffer, logcat -g, dmesg. Logs can incidentally contain app activity; the radio buffer is not read."
    ) {
        for (b in listOf("main", "system", "crash", "events", "kernel")) {
            single("05_logs/logcat_$b.txt", "logcat -d -b $b -v threadtime", 90, optional = b == "kernel")
        }
        single("05_logs/dmesg.txt", "dmesg", 30, optional = true)
        single("05_logs/logcat_buffer_sizes.txt", "logcat -g", 20, optional = true)
    },
    cat(
        "dropbox", Section.ROOT, "DropBox, tombstones & ANRs",
        "System DropBox entries (crashes, ANRs, WTFs) and tombstone/ANR file listings.",
        "Reads: dumpsys dropbox (--print), ls -lZ /data/tombstones /data/anr /data/system/dropbox."
    ) {
        sections(
            "05_logs/dropbox.txt",
            Item("dumpsys dropbox (entry list)", "dumpsys dropbox", optional = true),
            Item("dumpsys dropbox --print", "dumpsys dropbox --print", optional = true, timeoutSec = 180),
            Item("tombstones / ANR / dropbox files", "ls -lZ /data/tombstones /data/anr /data/system/dropbox 2>&1", optional = true)
        )
    },
    cat(
        "system_state", Section.ROOT, "packages.xml & global/system settings",
        "System package database and the global and system settings tables.",
        "Reads: /data/system/packages.xml (decoded if ABX), /data/system/packages.list, settings list global, settings list system. Global settings may include the device name you chose."
    ) {
        sections(
            "06_system/packages_xml.txt",
            Item("/data/system/packages.xml", "abx2xml /data/system/packages.xml - 2>/dev/null || cat /data/system/packages.xml", optional = true, timeoutSec = 90)
        )
        sections("06_system/packages_list.txt", Item("/data/system/packages.list", "cat /data/system/packages.list", optional = true))
        sections("06_system/settings_global.txt", Item("settings list global", "settings list global"))
        sections("06_system/settings_system.txt", Item("settings list system", "settings list system"))
    },
    cat(
        "system_server", Section.ROOT, "Services, cmd & processes",
        "Binder service list, cmd services and the process list with SELinux labels.",
        "Reads: service list, cmd -l, ps -A -Z."
    ) {
        sections("06_system/services.txt", Item("service list", "service list"))
        sections("06_system/cmd_services.txt", Item("cmd -l", "cmd -l", optional = true))
        sections("06_system/processes.txt", Item("ps -A -Z", "ps -A -Z 2>/dev/null || ps -A"))
    },
    cat(
        "hal_input", Section.ROOT, "HALs, VINTF & input devices",
        "Registered HALs, VINTF manifests/matrices and the input device list.",
        "Reads: lshal, /vendor|/system|/odm vintf manifests, getevent -i."
    ) {
        sections(
            "06_system/lshal.txt",
            Item("lshal", "lshal", optional = true, timeoutSec = 90),
            Item("/vendor/etc/vintf/manifest.xml", "cat /vendor/etc/vintf/manifest.xml", optional = true),
            Item("/system/etc/vintf/manifest.xml", "cat /system/etc/vintf/manifest.xml", optional = true),
            Item("/odm/etc/vintf/manifest.xml", "cat /odm/etc/vintf/manifest.xml", optional = true),
            Item("/vendor/etc/vintf/compatibility_matrix.xml", "cat /vendor/etc/vintf/compatibility_matrix.xml", optional = true),
            Item("vintf directories", "ls -lZ /vendor/etc/vintf /system/etc/vintf /odm/etc/vintf 2>&1", optional = true)
        )
        sections("02_hardware/input_devices.txt", Item("getevent -i", "getevent -i", optional = true, timeoutSec = 30))
    },
    cat(
        "selinux", Section.ROOT, "SELinux & file contexts",
        "SELinux mode, policy version/files and security contexts of key directories.",
        "Reads: getenforce, /sys/fs/selinux/*, sepolicy files in /system, /vendor, /odm, /product, /system_ext, ls -lZ of key directories."
    ) {
        sections(
            "06_system/selinux.txt",
            Item("getenforce", "getenforce"),
            Item("enforce / policyvers", "cat /sys/fs/selinux/enforce /sys/fs/selinux/policyvers 2>&1"),
            Item("selinuxfs", "ls -lZ /sys/fs/selinux 2>&1", optional = true),
            Item("policy files", "ls -lZ /vendor/etc/selinux /system/etc/selinux /odm/etc/selinux /system_ext/etc/selinux /product/etc/selinux 2>&1", optional = true),
            Item("sepolicy version files", "cat /vendor/etc/selinux/plat_sepolicy_vers.txt /vendor/etc/selinux/vendor_sepolicy_version 2>&1", optional = true),
            Item("selinux properties", "getprop | grep -i selinux", optional = true),
            Item("current context", "id -Z; cat /proc/self/attr/current", optional = true),
            Item("sestatus", "sestatus", optional = true)
        )
        sections(
            "06_system/selinux_contexts.txt",
            *listOf("/", "/system", "/vendor", "/odm", "/product", "/system_ext", "/dev", "/data", "/mnt", "/metadata", "/apex")
                .map { Item("ls -lZ $it", "ls -lZ $it 2>&1", optional = true) }.toTypedArray()
        )
    },
    cat(
        "proc_snapshot", Section.ROOT, "Kernel /proc & /sys snapshots",
        "Kernel config, interrupts, memory map, devices, sysctl values, cgroups and sysfs class lists.",
        "Reads: /proc/config.gz, /proc/interrupts, /proc/iomem, /proc/devices, /proc/misc, /proc/sys/kernel|vm, /proc/cgroups, /sys/class, /sys/bus."
    ) {
        val d = "06_system/proc_snapshot"
        single("$d/kernel_config.txt", "zcat /proc/config.gz", 30, optional = true)
        single("$d/interrupts.txt", "cat /proc/interrupts /proc/softirqs", 30, optional = true)
        single("$d/memory_map.txt", "cat /proc/iomem", 30, optional = true)
        single("$d/devices.txt", "cat /proc/devices /proc/misc", 30, optional = true)
        single("$d/sysctl_kernel.txt", "for f in /proc/sys/kernel/*; do [ -f \$f ] && [ -r \$f ] && echo \"\$f=\$(head -c 200 \$f 2>/dev/null | tr '\\n' ' ')\"; done", 60, optional = true)
        single("$d/cgroups.txt", "cat /proc/cgroups; echo; cat /proc/self/cgroup; echo; ls /sys/fs/cgroup", 30, optional = true)
        single("$d/sys_class.txt", "ls /sys/class; echo; ls /sys/bus; echo; ls /sys/kernel; echo; ls /sys/module | head -n 400", 30, optional = true)
        single("$d/zoneinfo_buddyinfo.txt", "cat /proc/zoneinfo /proc/buddyinfo /proc/pagetypeinfo", 30, optional = true)
    }
)
