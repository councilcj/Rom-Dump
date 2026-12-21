package com.romdev.infodumper.dump

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicInteger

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
        "Lists every running service and dumps each one into its own file, several at a time.",
        "Reads: dumpsys -l (or service list / cmd -l if that fails) and dumpsys <service> for each service. Services exposing identity/network/account/clipboard/notification data are skipped unless PII is enabled (then they go to 07_pii/dumpsys_pii/)."
    ) {
        val listText = text(
            "dumpsys -l", 30,
            alts = listOf(
                "service list | sed -n 's/^[0-9]*[[:space:]]*\\([^:]*\\):.*/\\1/p'",
                "cmd -l"
            )
        )
        writeText("04_dumpsys/_services_list.txt", listText + "\n")
        val services = listText.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains(' ') && !it.endsWith(":") }.distinct().toList()
        if (services.isEmpty()) fail("service list", "could not list services with dumpsys -l, service list or cmd -l")
        log("  ${services.size} services found")

        val used = HashSet<String>()
        val skippedPii = mutableListOf<String>()
        val jobsSpec = mutableListOf<Pair<String, String>>()
        for (s in services) {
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
            jobsSpec += s to "$dir/$name.txt"
        }
        val done = AtomicInteger()
        val per = settings.perServiceTimeoutSec
        coroutineScope {
            jobsSpec.map { (s, path) ->
                async {
                    shell(path, "dumpsys $s", per, optional = true, alts = listOf("dumpsys -t $per $s"))
                    val n = done.incrementAndGet()
                    progress(n.toFloat() / jobsSpec.size)
                    log("  [$n/${jobsSpec.size}] $s -> $path (${humanSize(file(path).length())})", LogLevel.OK)
                }
            }.awaitAll()
        }
        if (skippedPii.isNotEmpty()) {
            log("  skipped ${skippedPii.size} identity/network services (PII off): ${skippedPii.joinToString()}", LogLevel.WARN)
            writeText("04_dumpsys/_services_list.txt", "\n# skipped because PII is off: ${skippedPii.joinToString(", ")}\n", append = true)
        }
    },
    cat(
        "dumpsys_critical", Section.ROOT, "dumpsys --priority CRITICAL",
        "Critical-priority dumpsys sections in a single file.",
        "Reads: dumpsys --priority CRITICAL (falls back to dumpsys meminfo/cpuinfo/SurfaceFlinger/activity on older ROMs)."
    ) {
        sections(
            "04_dumpsys/_priority_critical.txt",
            fb(
                "dumpsys --priority CRITICAL", "dumpsys --priority CRITICAL",
                "dumpsys -t 60 --priority CRITICAL",
                "dumpsys meminfo; dumpsys cpuinfo; dumpsys activity activities",
                timeoutSec = 120
            )
        )
    },
    cat(
        "logcat", Section.ROOT, "Logcat & kernel log",
        "Full logcat for the main, system, crash, events and kernel buffers plus dmesg.",
        "Reads: logcat -d per buffer, logcat -g, dmesg (with /sys/fs/pstore and logcat -b kernel fallbacks). Logs can incidentally contain app activity; the radio buffer is not read."
    ) {
        val bufs = listOf("main", "system", "crash", "events", "kernel")
        for ((i, b) in bufs.withIndex()) {
            single(
                "05_logs/logcat_$b.txt", "logcat -d -b $b -v threadtime", 90, optional = b == "kernel",
                alts = listOf("logcat -d -b $b", "logcat -d -v threadtime", "logcat -d")
            )
            progress((i + 1f) / (bufs.size + 2))
        }
        single(
            "05_logs/dmesg.txt", "dmesg", 30, optional = true,
            alts = listOf("toybox dmesg", "logcat -d -b kernel", "cat /sys/fs/pstore/console-ramoops* /sys/fs/pstore/dmesg-ramoops* 2>/dev/null", "cat /proc/last_kmsg")
        )
        single("05_logs/logcat_buffer_sizes.txt", "logcat -g", 20, optional = true, alts = listOf("logcat -g -b all"))
    },
    cat(
        "dropbox", Section.ROOT, "DropBox, tombstones & ANRs",
        "System DropBox entries (crashes, ANRs, WTFs) and tombstone/ANR file listings.",
        "Reads: dumpsys dropbox (--print), ls -lZ /data/tombstones /data/anr /data/system/dropbox (and /data/vendor, /data/misc variants)."
    ) {
        sections(
            "05_logs/dropbox.txt",
            fb("dumpsys dropbox (entry list)", "dumpsys dropbox", "cmd dropbox list-entries"),
            fb("dumpsys dropbox --print", "dumpsys dropbox --print", "dumpsys dropbox --file", timeoutSec = 180),
            fb(
                "tombstones / ANR / dropbox files", "ls -lZ /data/tombstones /data/anr /data/system/dropbox 2>&1",
                "ls -l /data/tombstones /data/anr /data/system/dropbox 2>&1",
                "ls -l /data/vendor/tombstones /data/misc/logd /data/misc/tombstones 2>&1"
            )
        )
    },
    cat(
        "system_state", Section.ROOT, "packages.xml & global/system settings",
        "System package database and the global and system settings tables.",
        "Reads: /data/system/packages.xml (decoded if ABX), /data/system/packages.list, settings list global/system (or the settings XML files). Global settings may include the device name you chose."
    ) {
        sections(
            "06_system/packages_xml.txt",
            fb(
                "/data/system/packages.xml",
                "abx2xml /data/system/packages.xml - 2>/dev/null || cat /data/system/packages.xml",
                "cat /data/system/packages.xml", "cat /data/system/packages.list", "pm list packages -f -U",
                timeoutSec = 90
            )
        )
        sections("06_system/packages_list.txt", fb("/data/system/packages.list", "cat /data/system/packages.list", "pm list packages -f -U"))
        sections(
            "06_system/settings_global.txt",
            fb(
                "settings list global", "settings list global", "cmd settings list global",
                "content query --uri content://settings/global",
                "abx2xml /data/system/users/0/settings_global.xml - 2>/dev/null || cat /data/system/users/0/settings_global.xml",
                optional = false
            )
        )
        sections(
            "06_system/settings_system.txt",
            fb(
                "settings list system", "settings list system", "cmd settings list system",
                "content query --uri content://settings/system",
                "abx2xml /data/system/users/0/settings_system.xml - 2>/dev/null || cat /data/system/users/0/settings_system.xml",
                optional = false
            )
        )
    },
    cat(
        "system_server", Section.ROOT, "Services, cmd & processes",
        "Binder service list, cmd services and the process list with SELinux labels.",
        "Reads: service list, cmd -l, ps -A -Z (with ps / top fallbacks)."
    ) {
        sections("06_system/services.txt", fb("service list", "service list", "cmd -l", "dumpsys -l", optional = false))
        sections("06_system/cmd_services.txt", fb("cmd -l", "cmd -l", "service list"))
        sections(
            "06_system/processes.txt",
            fb("process list", "ps -A -Z", "ps -A", "ps -ef", "toybox ps -A", "ps", "top -b -n 1", optional = false)
        )
    },
    cat(
        "hal_input", Section.ROOT, "HALs, VINTF & input devices",
        "Registered HALs, VINTF manifests/matrices and the input device list.",
        "Reads: lshal, every vintf manifest/matrix found, getevent -i, /proc/bus/input/devices."
    ) {
        sections(
            "06_system/lshal.txt",
            fb("lshal", "lshal", "/system/bin/lshal", "lshal --types=b,c,l", "dumpsys manager", timeoutSec = 90),
            fb(
                "VINTF manifests",
                catAll(
                    "/vendor/etc/vintf/manifest.xml", "/vendor/manifest.xml", "/system/etc/vintf/manifest.xml", "/system/manifest.xml",
                    "/odm/etc/vintf/manifest.xml", "/odm/etc/manifest.xml", "/system_ext/etc/vintf/manifest.xml", "/product/etc/vintf/manifest.xml"
                ),
                "for f in \$(find /vendor /system /odm /product /system_ext -maxdepth 4 -name 'manifest*.xml' -path '*vintf*' 2>/dev/null); do echo \"### \$f\"; cat \$f; done"
            ),
            fb(
                "VINTF compatibility matrices",
                catAll("/vendor/etc/vintf/compatibility_matrix.xml", "/system/etc/vintf/compatibility_matrix.device.xml", "/vendor/compatibility_matrix.xml"),
                "ls -l /vendor/etc/vintf /system/etc/vintf"
            ),
            fb("vintf directories", "ls -lZ /vendor/etc/vintf /system/etc/vintf /odm/etc/vintf 2>&1", "ls -l /vendor/etc/vintf /system/etc/vintf /odm/etc/vintf 2>&1")
        )
        sections(
            "02_hardware/input_devices.txt",
            fb("getevent -i", "getevent -i", "/system/bin/getevent -i", "cat /proc/bus/input/devices", timeoutSec = 30),
            fb("/proc/bus/input/devices", "cat /proc/bus/input/devices", "ls -l /dev/input")
        )
    },
    cat(
        "selinux", Section.ROOT, "SELinux & file contexts",
        "SELinux mode, policy version/files and security contexts of key directories.",
        "Reads: getenforce, /sys/fs/selinux/*, sepolicy files in /system, /vendor, /odm, /product, /system_ext, ls -lZ of key directories."
    ) {
        sections(
            "06_system/selinux.txt",
            fb("getenforce", "getenforce", "/system/bin/getenforce", "cat /sys/fs/selinux/enforce", optional = false),
            fb("enforce / policyvers", "cat /sys/fs/selinux/enforce /sys/fs/selinux/policyvers 2>&1", "cat /sys/fs/selinux/policyvers"),
            fb("selinuxfs", "ls -lZ /sys/fs/selinux 2>&1", "ls -l /sys/fs/selinux"),
            fb(
                "policy files", "ls -lZ /vendor/etc/selinux /system/etc/selinux /odm/etc/selinux /system_ext/etc/selinux /product/etc/selinux 2>&1",
                "ls -l /vendor/etc/selinux /system/etc/selinux /odm/etc/selinux /system_ext/etc/selinux /product/etc/selinux 2>&1",
                "find /vendor /system /odm /product /system_ext -maxdepth 4 \\( -name '*sepolicy*' -o -name 'precompiled_sepolicy*' \\) 2>/dev/null"
            ),
            fb("sepolicy version files", "cat /vendor/etc/selinux/plat_sepolicy_vers.txt /vendor/etc/selinux/vendor_sepolicy_version 2>&1", "cat /system/etc/selinux/plat_sepolicy_vers.txt"),
            fb("selinux properties", "getprop | grep -i selinux"),
            fb("current context", "id -Z; cat /proc/self/attr/current", "cat /proc/self/attr/current"),
            fb("sestatus", "sestatus", "/system/bin/sestatus")
        )
        sections(
            "06_system/selinux_contexts.txt",
            *listOf("/", "/system", "/vendor", "/odm", "/product", "/system_ext", "/dev", "/data", "/mnt", "/metadata", "/apex")
                .map { fb("ls -lZ $it", "ls -lZ $it 2>&1", "ls -l $it 2>&1") }.toTypedArray()
        )
    },
    cat(
        "proc_snapshot", Section.ROOT, "Kernel /proc & /sys snapshots",
        "Kernel config, interrupts, memory map, devices, sysctl values, cgroups and sysfs class lists.",
        "Reads: /proc/config.gz (or other kernel config locations), /proc/interrupts, /proc/iomem, /proc/devices, /proc/misc, /proc/sys/kernel|vm, /proc/cgroups, /sys/class, /sys/bus."
    ) {
        val d = "06_system/proc_snapshot"
        single(
            "$d/kernel_config.txt", "zcat /proc/config.gz", 30, optional = true,
            alts = listOf("gzip -dc /proc/config.gz", "gunzip -c /proc/config.gz", "cat /proc/config", "cat /vendor/etc/kernel.config /system/etc/kernel.config", "ls /boot /vendor/etc | grep -i config")
        )
        single("$d/interrupts.txt", "cat /proc/interrupts /proc/softirqs", 30, optional = true, alts = listOf("cat /proc/interrupts"))
        single("$d/memory_map.txt", "cat /proc/iomem", 30, optional = true, alts = listOf("cat /proc/ioports", "cat /proc/self/maps"))
        single("$d/devices.txt", "cat /proc/devices /proc/misc", 30, optional = true, alts = listOf("cat /proc/devices"))
        single(
            "$d/sysctl_kernel.txt", "for f in /proc/sys/kernel/*; do [ -f \$f ] && [ -r \$f ] && echo \"\$f=\$(head -c 200 \$f 2>/dev/null | tr '\\n' ' ')\"; done", 60, optional = true,
            alts = listOf("sysctl -a 2>/dev/null | grep '^kernel'")
        )
        single("$d/cgroups.txt", "cat /proc/cgroups; echo; cat /proc/self/cgroup; echo; ls /sys/fs/cgroup", 30, optional = true, alts = listOf("cat /proc/cgroups", "mount | grep cgroup"))
        single("$d/sys_class.txt", "ls /sys/class; echo; ls /sys/bus; echo; ls /sys/kernel; echo; ls /sys/module | head -n 400", 30, optional = true, alts = listOf("ls /sys/class", "ls /sys"))
        single("$d/zoneinfo_buddyinfo.txt", "cat /proc/zoneinfo /proc/buddyinfo /proc/pagetypeinfo", 30, optional = true, alts = listOf("cat /proc/zoneinfo", "cat /proc/buddyinfo"))
    }
)
