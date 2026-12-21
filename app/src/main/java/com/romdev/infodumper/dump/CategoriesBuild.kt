package com.romdev.infodumper.dump

import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build

/** Redacts serial / IMEI / MAC style property values (those go to 07_pii when PII is enabled). */
const val REDACT_PROPS =
    "sed -E 's/^(\\[[a-z0-9._-]*(serialno|serialnumber|imei|meid|iccid|imsi|macaddr|macaddress|btaddr|bdaddr)[a-z0-9._-]*\\]: )\\[.*\\]\$/\\1[REDACTED-PII]/'"
const val REDACT_CMDLINE =
    "sed -E 's/((serialno|macaddr|btaddr|bdaddr|imei)[a-z_]*=)[^ ]+/\\1[REDACTED-PII]/g'"

internal fun cat(
    id: String,
    section: Section,
    title: String,
    description: String,
    reads: String,
    pii: Boolean = false,
    piiNote: String? = null,
    run: suspend DumpContext.() -> Unit
) = DumpCategory(id, section, title, description, reads, pii, piiNote, run)

internal fun fmtValue(v: Any?): String = when (v) {
    null -> "null"
    is Array<*> -> v.joinToString(",")
    else -> v.toString()
}

/** Item with fallbacks: [cmds] are tried in order until one produces usable output. */
internal fun fb(title: String, vararg cmds: String, optional: Boolean = true, timeoutSec: Int = 60) =
    Item(title, cmds[0], optional, timeoutSec, cmds.drop(1))

/** `cat` the first readable file among [p] (same data in different locations on different devices). */
internal fun catFirst(vararg p: String) =
    "for f in ${p.joinToString(" ")}; do [ -r \$f ] && cat \$f && exit 0; done; exit 1"

/** `cat` every readable file among [p], each under a header. */
internal fun catAll(vararg p: String) =
    "for f in ${p.joinToString(" ")}; do [ -r \$f ] && { echo \"### \$f\"; cat \$f; echo; }; done"

/** Prints small readable sysfs attributes of every directory matching [globs]. */
internal fun sysDump(globs: String, files: String) =
    "for d in $globs; do [ -e \$d ] || continue; echo \"== \$d\"; for f in $files; do [ -r \$d/\$f ] && echo \"\$f: \$(head -c 300 \$d/\$f 2>/dev/null)\"; done; done"

/** Prints every small readable regular file of every directory matching [globs]. */
internal fun sysDumpAll(globs: String) =
    "for d in $globs; do [ -e \$d ] || continue; echo \"== \$d\"; for f in \$d/*; do [ -f \$f ] && [ -r \$f ] && echo \"\$(basename \$f): \$(head -c 200 \$f 2>/dev/null | tr '\\n' ' ')\"; done; done"

private const val OEM_PARTS =
    "/my_product /my_region /my_stock /my_heytap /my_carrier /my_company /my_engineering /my_bigball /my_manifest /my_preload /mi_ext /cust /optics /prism /odm_dlkm /vendor_dlkm /system_dlkm /system_ext /odm /product /vendor /system"

internal val buildCategories: List<DumpCategory> = listOf(
    cat(
        "build_props", Section.BUILD, "Build properties",
        "Every build.prop file on the device (including OEM partitions) plus the complete property table.",
        "Reads: /system, /system_ext, /vendor, /odm, /product and OEM-partition (my_*, mi_ext, cust...) build.prop and default.prop files; getprop (all ro.*, persist.*, sys.*, init.svc.* values). Serial/IMEI/MAC values are redacted."
    ) {
        val files = listOf(
            "/system/build.prop", "/system/system_ext/etc/build.prop", "/system_ext/etc/build.prop",
            "/vendor/build.prop", "/vendor/odm/etc/build.prop", "/odm/etc/build.prop", "/odm/build.prop",
            "/product/etc/build.prop", "/product/build.prop", "/system/product/etc/build.prop",
            "/vendor_dlkm/etc/build.prop", "/system_dlkm/etc/build.prop", "/odm_dlkm/etc/build.prop",
            "/vendor/default.prop", "/default.prop", "/system/etc/prop.default", "/vendor/etc/prop.default"
        )
        val known = files.map { Item(it, "cat $it", optional = it != "/system/build.prop") }.toTypedArray()
        sections(
            "01_build/build_props.txt",
            *known,
            fb(
                "OEM / extra partition *.prop files (discovered with find)",
                "for f in \$(find /my_product /my_region /my_stock /my_heytap /my_carrier /my_company /my_engineering /my_bigball /my_manifest /my_preload /mi_ext /cust /optics /prism -maxdepth 4 -name '*.prop' 2>/dev/null); do echo \"### \$f\"; cat \$f; done",
                "for f in \$(find / -maxdepth 4 -name 'build.prop' 2>/dev/null); do echo \"### \$f\"; done"
            ),
            fb(
                "locations of every build.prop / prop.default found",
                "find $OEM_PARTS -maxdepth 4 \\( -name 'build.prop' -o -name 'prop.default' -o -name 'default.prop' \\) 2>/dev/null",
                "find / -maxdepth 4 -name 'build.prop' 2>/dev/null"
            )
        )
        sections(
            "01_build/getprop.txt",
            fb(
                "getprop (serial/IMEI/MAC values redacted)",
                "getprop | $REDACT_PROPS", "/system/bin/getprop | $REDACT_PROPS", "toolbox getprop | $REDACT_PROPS", "toybox getprop | $REDACT_PROPS",
                optional = false
            )
        )
        sections(
            "01_build/ro_properties.txt",
            fb("ro.* properties", "getprop | $REDACT_PROPS | grep '^\\[ro\\.'", "/system/bin/getprop | $REDACT_PROPS | grep '^\\[ro\\.'", "cat /system/build.prop /vendor/build.prop | grep '^ro\\.'")
        )
    },
    cat(
        "build_fields", Section.BUILD, "Build fields & versions",
        "android.os.Build fields (FINGERPRINT, TYPE, TAGS, HOST, USER...), Android version and security patch level.",
        "Reads: android.os.Build.*, Build.VERSION.*, version and security-patch properties."
    ) {
        val sb = StringBuilder("# android.os.Build\n")
        for (f in Build::class.java.fields.sortedBy { it.name }) {
            if (f.name == "SERIAL") continue
            sb.append(f.name).append('=').append(fmtValue(runCatching { f.get(null) }.getOrNull())).append('\n')
        }
        sb.append("\n# android.os.Build.VERSION\n")
        for (f in Build.VERSION::class.java.fields.sortedBy { it.name }) {
            sb.append(f.name).append('=').append(fmtValue(runCatching { f.get(null) }.getOrNull())).append('\n')
        }
        sb.append("\nRadio version=").append(runCatching { Build.getRadioVersion() }.getOrNull()).append('\n')
        writeText("01_build/build_fields.txt", sb.toString())
        logWrote("01_build/build_fields.txt")
        writeText(
            "01_build/security_patch.txt",
            "Build.VERSION.SECURITY_PATCH=${Build.VERSION.SECURITY_PATCH}\n" +
                "Build.VERSION.RELEASE=${Build.VERSION.RELEASE}\nBuild.VERSION.SDK_INT=${Build.VERSION.SDK_INT}\n" +
                "Build.VERSION.INCREMENTAL=${Build.VERSION.INCREMENTAL}\nBuild.VERSION.CODENAME=${Build.VERSION.CODENAME}\n" +
                "os.version=${System.getProperty("os.version")}\n\n"
        )
        sections(
            "01_build/security_patch.txt",
            fb(
                "version / patch properties",
                "getprop | grep -E 'security_patch|build\\.version|vndk|first_api'",
                "grep -hE 'security_patch|build\\.version|vndk|first_api' /system/build.prop /vendor/build.prop /product/build.prop /system_ext/build.prop /odm/build.prop"
            ),
            reset = false
        )
    },
    cat(
        "kernel_boot", Section.BUILD, "Kernel, boot & SELinux",
        "Kernel version, boot command line, boot parameters and SELinux enforcement state.",
        "Reads: uname, /proc/version, /proc/cmdline and /proc/bootconfig (serial/MAC values redacted), ro.boot.* props, getenforce, /sys/fs/selinux/enforce."
    ) {
        sections(
            "01_build/kernel.txt",
            fb("uname -a", "uname -a", "toybox uname -a", "cat /proc/version", optional = false),
            fb("/proc/version", "cat /proc/version", "cat /proc/sys/kernel/osrelease /proc/sys/kernel/version", optional = false)
        )
        sections(
            "01_build/cmdline.txt",
            fb("/proc/cmdline (one parameter per line)", "cat /proc/cmdline | $REDACT_CMDLINE | tr ' ' '\\n'", "cat /proc/bootconfig | $REDACT_CMDLINE", "getprop | $REDACT_PROPS | grep ro.boot"),
            fb("/proc/bootconfig", "cat /proc/bootconfig | $REDACT_CMDLINE", "cat /sys/kernel/bootconfig 2>&1 | $REDACT_CMDLINE"),
            fb("ro.boot.* properties", "getprop | $REDACT_PROPS | grep '^\\[ro\\.boot\\.'", "/system/bin/getprop | $REDACT_PROPS | grep 'ro.boot'")
        )
        sections(
            "01_build/selinux_status.txt",
            fb("getenforce", "getenforce", "/system/bin/getenforce", "cat /sys/fs/selinux/enforce", "cat /sys/fs/selinux/policyvers", optional = false),
            fb("/sys/fs/selinux/enforce", "cat /sys/fs/selinux/enforce", "getenforce"),
            fb("sestatus", "sestatus", "/system/bin/sestatus", "ls -ldZ /sys/fs/selinux")
        )
    },
    cat(
        "mounts_partitions", Section.BUILD, "Mounts & partition layout",
        "Mount table, filesystems, block devices, by-name partition map and dynamic (super) partition info.",
        "Reads: /proc/mounts, /proc/self/mountinfo, /proc/filesystems, /proc/partitions, /dev/block/* (by-name in any of its platform locations), lpdump, dmctl, df."
    ) {
        sections(
            "06_system/mounts.txt",
            fb("/proc/mounts", "cat /proc/mounts", "cat /proc/self/mounts", "cat /proc/1/mounts", "mount", optional = false),
            fb("/proc/self/mountinfo", "cat /proc/self/mountinfo", "cat /proc/1/mountinfo", "cat /proc/mounts", optional = false),
            fb("/proc/filesystems", "cat /proc/filesystems"),
            fb("mount", "mount", "/system/bin/mount", "toybox mount")
        )
        sections(
            "02_hardware/partitions.txt",
            fb(
                "/proc/partitions", "cat /proc/partitions",
                "for b in /sys/block/*; do echo \"\$(basename \$b) \$(cat \$b/size)\"; done",
                "cat /proc/diskstats", optional = false
            ),
            fb(
                "partition name map (by-name)",
                "ls -l /dev/block/by-name",
                "ls -l /dev/block/bootdevice/by-name",
                "ls -l /dev/block/platform/*/by-name",
                "ls -l /dev/block/platform/*/*/by-name",
                "d=\$(find /dev/block -maxdepth 4 -name by-name 2>/dev/null | head -n1); [ -n \"\$d\" ] && ls -l \$d",
                "ls -l /dev/block/mapper",
                "for p in /sys/class/block/*; do echo \"\$(basename \$p) \$(cat \$p/uevent 2>/dev/null | grep PARTNAME)\"; done"
            ),
            fb("/dev/block/bootdevice/by-name", "ls -l /dev/block/bootdevice/by-name", "ls -l /dev/block/platform/*/by-name"),
            fb("/dev/block/mapper (dynamic partitions)", "ls -l /dev/block/mapper", "ls -l /dev/mapper", "for d in /sys/block/dm-*; do echo \"\$(basename \$d): \$(cat \$d/dm/name)\"; done"),
            fb("/dev/block", "ls -l /dev/block", "ls /dev/block", optional = false),
            fb(
                "super partition (lpdump)", "lpdump", "/system/bin/lpdump", "lpdump -s 0", "dmctl list devices -v",
                "ls -l /dev/block/by-name/super /dev/block/bootdevice/by-name/super /dev/block/mapper/super"
            ),
            fb("dmctl list devices", "dmctl list devices -v", "dmctl list devices", "cat /sys/block/dm-*/dm/name"),
            fb("slot / dynamic partition properties", "getprop | grep -E 'slot_suffix|dynamic_partitions|super|virtual_ab|ro.boot.slot'", "getprop ro.boot.slot_suffix"),
            fb("blkid", "blkid", "/system/bin/blkid", "toybox blkid"),
            fb("df -h", "df -h", "toybox df -h", "df", "cat /proc/mounts", optional = false),
            fb("/proc/diskstats", "cat /proc/diskstats", optional = false)
        )
    },
    cat(
        "packages", Section.BUILD, "Packages, permissions & features",
        "Installed packages (with APK paths and UIDs), permissions, system features, shared libraries and overlays.",
        "Reads: pm list packages -f -U (all / disabled / system / third-party / apex), pm list permissions, features, libraries, cmd overlay list, /data/system/packages.list. Lists app package names only, not app data."
    ) {
        sections(
            "06_system/installed_packages.txt",
            fb(
                "all packages (-f -U)", "pm list packages -f -U", "cmd package list packages -f -U", "pm list packages -f", "cmd package list packages -f",
                "cat /data/system/packages.list", optional = false
            ),
            fb("disabled packages", "pm list packages -d", "cmd package list packages -d"),
            fb("system packages", "pm list packages -s", "cmd package list packages -s"),
            fb("third-party packages", "pm list packages -3", "cmd package list packages -3"),
            fb("apex modules", "pm list packages --apex-only", "cmd package list packages --apex-only", "ls /apex"),
            fb("overlays", "cmd overlay list", "dumpsys overlay")
        )
        sections(
            "06_system/permissions.txt",
            fb("permissions (grouped, with details)", "pm list permissions -g -f", "cmd package list permissions -g -f", "pm list permissions -f", "pm list permissions", optional = false),
            fb("permission groups", "pm list permission-groups", "cmd package list permission-groups")
        )
        sections(
            "06_system/features.txt",
            fb(
                "system features", "pm list features", "cmd package list features",
                "cat /system/etc/permissions/*.xml /vendor/etc/permissions/*.xml 2>/dev/null | grep -i feature", optional = false
            ),
            fb("shared libraries", "pm list libraries", "cmd package list libraries", "ls /system/etc/permissions /vendor/etc/permissions")
        )
    },
    cat(
        "modules_services", Section.BUILD, "Kernel modules & init services",
        "Loaded kernel modules, module directories, init service states and init .rc file listings.",
        "Reads: lsmod, /proc/modules, module dirs (found with find if not in the usual place), getprop init.svc.*, init .rc files."
    ) {
        sections(
            "06_system/modules.txt",
            fb("lsmod", "lsmod", "toybox lsmod", "cat /proc/modules", "ls /sys/module | head -n 300"),
            fb("/proc/modules", "cat /proc/modules", "ls /sys/module"),
            fb(
                "module directories", "ls -l /vendor/lib/modules /vendor_dlkm/lib/modules /system/lib/modules /system_dlkm/lib/modules 2>&1",
                "find /vendor /system /vendor_dlkm /system_dlkm /odm /lib -maxdepth 5 -name '*.ko' 2>/dev/null | head -n 600"
            )
        )
        sections(
            "06_system/init_services.txt",
            fb("init.svc.* states", "getprop | grep '^\\[init\\.svc\\.'", "/system/bin/getprop | grep init.svc", optional = false),
            fb("boot timing", "getprop | grep -E 'ro.boottime|init.svc_debug_pid'"),
            fb(
                "init rc files", "ls -lZ /system/etc/init /vendor/etc/init /odm/etc/init /product/etc/init /system_ext/etc/init 2>&1",
                "ls -l /system/etc/init /vendor/etc/init /odm/etc/init /product/etc/init /system_ext/etc/init 2>&1",
                "find /system /vendor /odm /product /system_ext -maxdepth 4 -name '*.rc' 2>/dev/null"
            )
        )
    }
)

internal val hardwareCategories: List<DumpCategory> = listOf(
    cat(
        "cpu", Section.HARDWARE, "CPU & SoC",
        "CPU model, cores, ABIs, frequencies, governors, cpufreq policies and SoC/device-tree identity.",
        "Reads: /proc/cpuinfo, /sys/devices/system/cpu/*, cpufreq policies, /sys/devices/soc*, device-tree model, SoC/ABI properties, Build.SUPPORTED_ABIS."
    ) {
        writeText(
            "02_hardware/cpuinfo.txt",
            "Runtime.availableProcessors=${Runtime.getRuntime().availableProcessors()}\nSUPPORTED_ABIS=${Build.SUPPORTED_ABIS.joinToString()}\nSUPPORTED_32_BIT_ABIS=${Build.SUPPORTED_32_BIT_ABIS.joinToString()}\nSUPPORTED_64_BIT_ABIS=${Build.SUPPORTED_64_BIT_ABIS.joinToString()}\nBoard=${Build.BOARD} Hardware=${Build.HARDWARE}\n\n"
        )
        sections(
            "02_hardware/cpuinfo.txt",
            fb("/proc/cpuinfo", "cat /proc/cpuinfo", "lscpu", "toybox cat /proc/cpuinfo", optional = false),
            fb("SoC / platform properties", "getprop | grep -E 'ro.board.platform|ro.soc|ro.hardware|ro.product.cpu|ro.chipname|ro.boot.hardware'", "getprop ro.hardware"),
            fb(
                "SoC sysfs", sysDump("/sys/devices/soc0 /sys/devices/soc* /sys/devices/system/soc/soc*", "machine family soc_id revision vendor soc_name hw_platform platform_version"),
                "ls /sys/devices/soc0 /sys/devices/system/soc 2>&1"
            ),
            fb(
                "device-tree model / compatible",
                "cat /proc/device-tree/model; echo; cat /proc/device-tree/compatible | tr '\\0' ' '",
                "cat /sys/firmware/devicetree/base/model; echo; cat /sys/firmware/devicetree/base/compatible | tr '\\0' ' '"
            ),
            fb("online / present / possible", "for f in online present possible offline; do echo \"\$f: \$(cat /sys/devices/system/cpu/\$f 2>/dev/null)\"; done", "nproc", optional = false),
            reset = false
        )
        sections(
            "02_hardware/cpu_sysfs.txt",
            fb(
                "per-core sysfs",
                sysDump("/sys/devices/system/cpu/cpu[0-9]*", "online cpufreq/scaling_governor cpufreq/scaling_cur_freq cpufreq/scaling_min_freq cpufreq/scaling_max_freq cpufreq/cpuinfo_min_freq cpufreq/cpuinfo_max_freq cpufreq/scaling_available_governors cpufreq/related_cpus topology/physical_package_id topology/core_id"),
                "ls -l /sys/devices/system/cpu", optional = false
            ),
            fb(
                "cpufreq policies",
                sysDump("/sys/devices/system/cpu/cpufreq/policy*", "scaling_governor scaling_cur_freq scaling_min_freq scaling_max_freq cpuinfo_min_freq cpuinfo_max_freq scaling_available_governors scaling_available_frequencies related_cpus"),
                sysDump("/sys/devices/system/cpu/cpufreq/*", "scaling_governor scaling_cur_freq scaling_min_freq scaling_max_freq scaling_available_frequencies"),
                "ls /sys/devices/system/cpu/cpufreq 2>&1"
            ),
            fb("cpuidle", "ls /sys/devices/system/cpu/cpuidle 2>&1; cat /sys/devices/system/cpu/cpuidle/current_governor 2>&1", "cat /sys/devices/system/cpu/cpu0/cpuidle/state*/name")
        )
    },
    cat(
        "memory", Section.HARDWARE, "Memory, ZRAM & swap",
        "RAM size, meminfo, swap/ZRAM configuration and VM tunables.",
        "Reads: /proc/meminfo, /proc/swaps, /proc/vmstat, /sys/block/zram*, /proc/sys/vm/*, ActivityManager memory info, lmk/zram properties."
    ) {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        writeText(
            "02_hardware/meminfo.txt",
            "ActivityManager: totalMem=${mi.totalMem} availMem=${mi.availMem} threshold=${mi.threshold} lowMemory=${mi.lowMemory}\nisLowRamDevice=${am.isLowRamDevice} memoryClass=${am.memoryClass}MB largeMemoryClass=${am.largeMemoryClass}MB\n\n"
        )
        sections(
            "02_hardware/meminfo.txt",
            fb("/proc/meminfo", "cat /proc/meminfo", "free -k", "toybox free -k", "dumpsys meminfo --short", optional = false),
            fb("/proc/swaps", "cat /proc/swaps", "cat /proc/meminfo | grep -i swap", "free -k"),
            fb("zram devices", sysDump("/sys/block/zram*", "disksize comp_algorithm mm_stat orig_data_size compr_data_size"), "ls /sys/block | grep zram", "cat /proc/swaps"),
            fb("vm tunables", "for f in swappiness min_free_kbytes vfs_cache_pressure overcommit_memory dirty_ratio dirty_background_ratio extra_free_kbytes watermark_scale_factor page-cluster; do [ -r /proc/sys/vm/\$f ] && echo \"\$f=\$(cat /proc/sys/vm/\$f)\"; done", "sysctl vm", optional = false),
            fb("memory-related properties", "getprop | grep -E 'lmk|low_ram|zram|swap|dalvik.vm.heap|ro.config.low_ram'"),
            fb("/proc/pressure/memory", "cat /proc/pressure/memory", "cat /sys/fs/cgroup/memory.pressure"),
            fb("/proc/vmstat", "cat /proc/vmstat", optional = false),
            reset = false
        )
    },
    cat(
        "storage", Section.HARDWARE, "Storage",
        "Filesystem usage, flash chip model/revision, block device queues/schedulers and storage-related properties.",
        "Reads: df -h, stat -f, /proc/diskstats, /sys/block/*, UFS/eMMC/NVMe model attributes (no serial numbers), storage/crypto/verified-boot properties."
    ) {
        sections(
            "02_hardware/storage.txt",
            fb("df -h", "df -h", "toybox df -h", "df", "cat /proc/mounts", optional = false),
            fb("stat -f (key mounts)", "stat -f /data /system /vendor /product /cache 2>&1", "df -k /data /system /vendor"),
            fb(
                "flash chip (UFS / eMMC / NVMe, no serials)",
                sysDump("/sys/block/sd* /sys/block/mmcblk* /sys/block/nvme*", "device/model device/vendor device/rev device/name device/type device/hwrev device/life_time device/pre_eol_info device/fwrev"),
                "ls /sys/block"
            ),
            fb("block devices", sysDump("/sys/block/*", "size queue/scheduler queue/rotational queue/read_ahead_kb removable"), "cat /proc/partitions", optional = false),
            fb("storage properties", "getprop | grep -E 'ro.boot.bootdevice|storage|vold|fuse|sdcardfs|ro.crypto|verifiedbootstate|flash.locked|ro.boot.vbmeta'"),
            fb("/proc/diskstats", "cat /proc/diskstats", optional = false)
        )
    },
    cat(
        "battery", Section.HARDWARE, "Battery & power supply",
        "Battery health, cycle count, charge state and every power_supply attribute.",
        "Reads: dumpsys battery, /sys/class/power_supply/* and other power_supply locations (serial attributes are filtered out)."
    ) {
        sections(
            "02_hardware/battery.txt",
            fb("dumpsys battery", "dumpsys battery", "cmd battery get ac; cmd battery get usb; cmd battery get level", "cat /sys/class/power_supply/battery/uevent", optional = false),
            fb(
                "power_supply sysfs",
                "( ${sysDumpAll("/sys/class/power_supply/*")} ) | grep -viE 'serial'",
                "( ${sysDumpAll("/sys/devices/platform/*/power_supply/* /sys/devices/virtual/power_supply/* /sys/devices/platform/soc/*/power_supply/*")} ) | grep -viE 'serial'",
                "cat /sys/class/power_supply/*/uevent | grep -viE 'serial'",
                optional = false
            )
        )
    },
    cat(
        "sensors", Section.HARDWARE, "Sensors",
        "Sensor list with vendors, ranges and power, plus the sensor service state.",
        "Reads: SensorManager sensor list, dumpsys sensorservice, IIO devices."
    ) {
        val sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sb = StringBuilder("# SensorManager list\n")
        sm.getSensorList(Sensor.TYPE_ALL).forEach { s ->
            sb.appendLine("${s.name} | vendor=${s.vendor} | type=${s.type} (${s.stringType}) | version=${s.version} | maxRange=${s.maximumRange} | res=${s.resolution} | power=${s.power}mA | minDelay=${s.minDelay}us | maxDelay=${s.maxDelay}us | fifo=${s.fifoMaxEventCount} | wakeUp=${s.isWakeUpSensor}")
        }
        sb.appendLine()
        writeText("02_hardware/sensors.txt", sb.toString())
        sections(
            "02_hardware/sensors.txt",
            fb("dumpsys sensorservice", "dumpsys sensorservice", "dumpsys sensors", "ls -l /vendor/lib64/hw | grep -i sensor", timeoutSec = 90),
            fb("IIO devices", "for d in /sys/bus/iio/devices/*; do echo \"\$d: \$(cat \$d/name 2>/dev/null)\"; done", "ls /sys/class/sensors /sys/class/input"),
            reset = false
        )
    },
    cat(
        "display", Section.HARDWARE, "Display",
        "Resolution, density, refresh rates, HDR, panel/driver nodes and backlight.",
        "Reads: DisplayManager modes, wm size/density, dumpsys display, /sys/class/drm, /sys/class/graphics, /sys/class/backlight."
    ) {
        val dm = app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val sb = StringBuilder()
        for (d in dm.displays) {
            sb.appendLine("Display ${d.displayId}: ${d.name} state=${d.state} refresh=${d.refreshRate}Hz wideColor=${d.isWideColorGamut}")
            d.supportedModes.forEach { m -> sb.appendLine("  mode ${m.modeId}: ${m.physicalWidth}x${m.physicalHeight} @ ${m.refreshRate}Hz") }
        }
        val dmx = app.resources.displayMetrics
        sb.appendLine("DisplayMetrics: ${dmx.widthPixels}x${dmx.heightPixels} density=${dmx.density} dpi=${dmx.densityDpi} xdpi=${dmx.xdpi} ydpi=${dmx.ydpi}")
        sb.appendLine()
        writeText("02_hardware/display.txt", sb.toString())
        sections(
            "02_hardware/display.txt",
            fb("wm size", "wm size", "cmd window size", "dumpsys window displays | grep -iE 'init=|cur='", "cat /sys/class/graphics/fb0/virtual_size", optional = false),
            fb("wm density", "wm density", "cmd window density", "getprop ro.sf.lcd_density", "getprop qemu.sf.lcd_density", optional = false),
            fb("display properties", "getprop | grep -iE 'panel|lcd|display|refresh|surface_flinger|sf\\.|density|hbm|dsi'", "getprop | grep -iE 'ro.sf|persist.sys.sf'"),
            fb("dumpsys display", "dumpsys display", "dumpsys window displays", "dumpsys SurfaceFlinger --displays", timeoutSec = 90, optional = false),
            fb(
                "drm connectors",
                "for c in /sys/class/drm/*; do [ -e \$c ] || continue; echo \"== \$c\"; for f in status modes enabled; do [ -r \$c/\$f ] && echo \"\$f: \$(head -c 400 \$c/\$f)\"; done; done",
                "ls /sys/class/drm /sys/class/graphics 2>&1"
            ),
            fb(
                "framebuffers",
                "for f in /sys/class/graphics/fb*; do [ -e \$f ] || continue; echo \"== \$f\"; cat \$f/name \$f/modes 2>/dev/null; done",
                "cat /proc/fb"
            ),
            fb("backlight", sysDump("/sys/class/backlight/* /sys/class/leds/lcd-backlight /sys/class/leds/wled", "brightness max_brightness actual_brightness"), "ls /sys/class/backlight /sys/class/leds"),
            reset = false
        )
    },
    cat(
        "gpu", Section.HARDWARE, "GPU, EGL & Vulkan",
        "GPU model/driver data, EGL/Vulkan libraries, devfreq and the full SurfaceFlinger state.",
        "Reads: GPU/EGL/Vulkan properties, pm features, dumpsys gpu, cmd gpu vkjson, kgsl/mali/powervr/devfreq sysfs, dumpsys SurfaceFlinger."
    ) {
        sections(
            "02_hardware/gpu.txt",
            fb("GPU properties", "getprop | grep -iE 'egl|vulkan|opengl|gpu|hwui|renderer|angle|skia'", "getprop ro.hardware.egl; getprop ro.hardware.vulkan; getprop ro.opengles.version"),
            fb("GL / Vulkan features", "pm list features | grep -iE 'opengl|vulkan|gles|hardware.gpu|egl'", "cmd package list features | grep -iE 'opengl|vulkan|gles|egl'"),
            fb(
                "EGL / Vulkan / gralloc libraries",
                "ls -l /vendor/lib64/egl /vendor/lib/egl /system/lib64/egl /system/lib/egl /vendor/lib64/hw 2>&1 | grep -iE 'egl|vulkan|gles|gralloc|^/'",
                "find /vendor /system -maxdepth 4 \\( -name '*egl*' -o -name 'vulkan*' -o -name 'libGLES*' \\) 2>/dev/null | head -n 100"
            ),
            fb("dumpsys gpu", "dumpsys gpu", "cmd gpu help"),
            fb("Vulkan JSON (cmd gpu vkjson)", "cmd gpu vkjson", "dumpsys gpu --vkjson"),
            fb(
                "kgsl / mali / powervr / devfreq",
                sysDump("/sys/class/kgsl/kgsl-3d0 /sys/class/kgsl/kgsl /sys/class/misc/mali0/device /sys/devices/platform/*mali* /sys/devices/platform/soc/*.gpu /sys/class/devfreq/*", "gpu_model gpuclk max_gpuclk min_clock_mhz max_clock_mhz gpu_busy_percentage devfreq/cur_freq devfreq/governor devfreq/available_frequencies cur_freq min_freq max_freq governor available_frequencies utilization"),
                "ls /sys/class/kgsl /sys/class/misc /sys/class/devfreq /sys/kernel/gpu 2>&1"
            )
        )
        single("02_hardware/gpu_surfaceflinger.txt", "dumpsys SurfaceFlinger", 120, alts = listOf("dumpsys surfaceflinger", "dumpsys SurfaceFlinger --list", "dumpsys window displays"))
    },
    cat(
        "camera", Section.HARDWARE, "Cameras",
        "Camera service state, camera HAL libraries and video nodes.",
        "Reads: dumpsys media.camera, camera features/properties, /dev/video*, /sys/class/video4linux."
    ) {
        sections(
            "02_hardware/camera.txt",
            fb("dumpsys media.camera", "dumpsys media.camera", "dumpsys camera", "dumpsys cameraserver", timeoutSec = 90, optional = false),
            fb("camera features", "pm list features | grep -i camera", "cmd package list features | grep -i camera"),
            fb("camera properties", "getprop | grep -iE 'camera|cam\\.'"),
            fb("video nodes", "ls -l /dev/video* 2>&1; for n in /sys/class/video4linux/*/name; do echo \"\$n: \$(cat \$n 2>/dev/null)\"; done", "ls /dev | grep -i video"),
            fb("camera HAL libraries", "ls -l /vendor/lib64/hw 2>&1 | grep -i camera", "find /vendor /system -maxdepth 4 -name '*camera*' -name '*.so' 2>/dev/null | head -n 60")
        )
    },
    cat(
        "thermal", Section.HARDWARE, "Thermal zones",
        "Every thermal zone, cooling device and the thermal service state.",
        "Reads: /sys/class/thermal/*, dumpsys thermalservice."
    ) {
        sections(
            "02_hardware/thermal.txt",
            fb(
                "thermal zones",
                "for z in /sys/class/thermal/thermal_zone*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) temp=\$(cat \$z/temp 2>/dev/null) policy=\$(cat \$z/policy 2>/dev/null) mode=\$(cat \$z/mode 2>/dev/null)\"; done",
                "for z in /sys/devices/virtual/thermal/thermal_zone*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) temp=\$(cat \$z/temp 2>/dev/null)\"; done",
                "cat /sys/class/hwmon/hwmon*/temp*_input",
                optional = false
            ),
            fb(
                "cooling devices",
                "for z in /sys/class/thermal/cooling_device*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) cur=\$(cat \$z/cur_state 2>/dev/null) max=\$(cat \$z/max_state 2>/dev/null)\"; done",
                "for z in /sys/devices/virtual/thermal/cooling_device*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) cur=\$(cat \$z/cur_state 2>/dev/null)\"; done"
            ),
            fb("dumpsys thermalservice", "dumpsys thermalservice", "dumpsys hardware_properties", "cat /sys/class/thermal/thermal_zone*/type")
        )
    }
)
