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

/** Prints small readable sysfs attributes of every directory matching [globs]. */
internal fun sysDump(globs: String, files: String) =
    "for d in $globs; do [ -e \$d ] || continue; echo \"== \$d\"; for f in $files; do [ -r \$d/\$f ] && echo \"\$f: \$(head -c 300 \$d/\$f 2>/dev/null)\"; done; done"

/** Prints every small readable regular file of every directory matching [glob]. */
internal fun sysDumpAll(glob: String) =
    "for d in $glob; do [ -e \$d ] || continue; echo \"== \$d\"; for f in \$d/*; do [ -f \$f ] && [ -r \$f ] && echo \"\$(basename \$f): \$(head -c 200 \$f 2>/dev/null | tr '\\n' ' ')\"; done; done"

internal val buildCategories: List<DumpCategory> = listOf(
    cat(
        "build_props", Section.BUILD, "Build properties",
        "Every build.prop file on the device plus the complete property table.",
        "Reads: /system, /system_ext, /vendor, /odm, /product build.prop and default.prop files; getprop (all ro.*, persist.*, sys.*, init.svc.* values). Serial/IMEI/MAC values are redacted."
    ) {
        val files = listOf(
            "/system/build.prop", "/system/system_ext/etc/build.prop", "/system_ext/etc/build.prop",
            "/vendor/build.prop", "/vendor/odm/etc/build.prop", "/odm/etc/build.prop", "/odm/build.prop",
            "/product/etc/build.prop", "/product/build.prop", "/system/product/etc/build.prop",
            "/vendor_dlkm/etc/build.prop", "/system_dlkm/etc/build.prop",
            "/vendor/default.prop", "/default.prop", "/system/etc/prop.default"
        )
        sections("01_build/build_props.txt", *files.map { Item(it, "cat $it", optional = it != "/system/build.prop") }.toTypedArray())
        sections("01_build/getprop.txt", Item("getprop (serial/IMEI/MAC values redacted)", "getprop | $REDACT_PROPS"))
        sections("01_build/ro_properties.txt", Item("ro.* properties", "getprop | $REDACT_PROPS | grep '^\\[ro\\.'"))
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
            Item("version / patch properties", "getprop | grep -E 'security_patch|build\\.version|vndk|first_api'", optional = true),
            reset = false
        )
    },
    cat(
        "kernel_boot", Section.BUILD, "Kernel, boot & SELinux",
        "Kernel version, boot command line, boot parameters and SELinux enforcement state.",
        "Reads: uname, /proc/version, /proc/cmdline and /proc/bootconfig (serial/MAC values redacted), ro.boot.* props, getenforce, /sys/fs/selinux/enforce."
    ) {
        sections("01_build/kernel.txt", Item("uname -a", "uname -a"), Item("/proc/version", "cat /proc/version"))
        sections(
            "01_build/cmdline.txt",
            Item("/proc/cmdline (one parameter per line)", "cat /proc/cmdline | $REDACT_CMDLINE | tr ' ' '\\n'"),
            Item("/proc/bootconfig", "cat /proc/bootconfig | $REDACT_CMDLINE", optional = true),
            Item("ro.boot.* properties", "getprop | $REDACT_PROPS | grep '^\\[ro\\.boot\\.'")
        )
        sections(
            "01_build/selinux_status.txt",
            Item("getenforce", "getenforce"),
            Item("/sys/fs/selinux/enforce", "cat /sys/fs/selinux/enforce"),
            Item("sestatus", "sestatus", optional = true)
        )
    },
    cat(
        "mounts_partitions", Section.BUILD, "Mounts & partition layout",
        "Mount table, filesystems, block devices, by-name partition map and dynamic (super) partition info.",
        "Reads: /proc/mounts, /proc/self/mountinfo, /proc/filesystems, /proc/partitions, /dev/block/*, lpdump, dmctl, df."
    ) {
        sections(
            "06_system/mounts.txt",
            Item("/proc/mounts", "cat /proc/mounts"),
            Item("/proc/self/mountinfo", "cat /proc/self/mountinfo"),
            Item("/proc/filesystems", "cat /proc/filesystems"),
            Item("mount", "mount", optional = true)
        )
        sections(
            "02_hardware/partitions.txt",
            Item("/proc/partitions", "cat /proc/partitions"),
            Item("/dev/block/by-name", "ls -l /dev/block/by-name", optional = true),
            Item("/dev/block/bootdevice/by-name", "ls -l /dev/block/bootdevice/by-name", optional = true),
            Item("/dev/block/mapper", "ls -l /dev/block/mapper", optional = true),
            Item("/dev/block", "ls -l /dev/block"),
            Item("lpdump (super partition metadata)", "lpdump", optional = true),
            Item("dmctl list devices", "dmctl list devices -v", optional = true),
            Item("slot / dynamic partition properties", "getprop | grep -E 'slot_suffix|dynamic_partitions|super|virtual_ab|ro.boot.slot'", optional = true),
            Item("blkid", "blkid", optional = true),
            Item("df -h", "df -h"),
            Item("/proc/diskstats", "cat /proc/diskstats")
        )
    },
    cat(
        "packages", Section.BUILD, "Packages, permissions & features",
        "Installed packages (with APK paths and UIDs), permissions, system features, shared libraries and overlays.",
        "Reads: pm list packages -f -U (all / disabled / system / third-party / apex), pm list permissions, features, libraries, cmd overlay list. Lists app package names only, not app data."
    ) {
        sections(
            "06_system/installed_packages.txt",
            Item("all packages (-f -U)", "pm list packages -f -U"),
            Item("disabled packages", "pm list packages -d", optional = true),
            Item("system packages", "pm list packages -s", optional = true),
            Item("third-party packages", "pm list packages -3", optional = true),
            Item("apex modules", "pm list packages --apex-only", optional = true),
            Item("overlays", "cmd overlay list", optional = true)
        )
        sections("06_system/permissions.txt", Item("permissions (grouped, with details)", "pm list permissions -g -f"), Item("permission groups", "pm list permission-groups", optional = true))
        sections("06_system/features.txt", Item("system features", "pm list features"), Item("shared libraries", "pm list libraries", optional = true))
    },
    cat(
        "modules_services", Section.BUILD, "Kernel modules & init services",
        "Loaded kernel modules, module directories, init service states and init .rc file listings.",
        "Reads: lsmod, /proc/modules, module dirs, getprop init.svc.*, ls -lZ of etc/init directories."
    ) {
        sections(
            "06_system/modules.txt",
            Item("lsmod", "lsmod", optional = true),
            Item("/proc/modules", "cat /proc/modules"),
            Item("module directories", "ls -l /vendor/lib/modules /vendor_dlkm/lib/modules /system/lib/modules /system_dlkm/lib/modules 2>&1", optional = true)
        )
        sections(
            "06_system/init_services.txt",
            Item("init.svc.* states", "getprop | grep '^\\[init\\.svc\\.'"),
            Item("boot timing", "getprop | grep -E 'ro.boottime|init.svc_debug_pid'", optional = true),
            Item("init rc files", "ls -lZ /system/etc/init /vendor/etc/init /odm/etc/init /product/etc/init /system_ext/etc/init 2>&1", optional = true)
        )
    }
)

internal val hardwareCategories: List<DumpCategory> = listOf(
    cat(
        "cpu", Section.HARDWARE, "CPU & SoC",
        "CPU model, cores, ABIs, frequencies, governors and cpufreq policies.",
        "Reads: /proc/cpuinfo, /sys/devices/system/cpu/*, cpufreq policies, SoC/ABI properties, Build.SUPPORTED_ABIS."
    ) {
        writeText(
            "02_hardware/cpuinfo.txt",
            "Runtime.availableProcessors=${Runtime.getRuntime().availableProcessors()}\nSUPPORTED_ABIS=${Build.SUPPORTED_ABIS.joinToString()}\nSUPPORTED_32_BIT_ABIS=${Build.SUPPORTED_32_BIT_ABIS.joinToString()}\nSUPPORTED_64_BIT_ABIS=${Build.SUPPORTED_64_BIT_ABIS.joinToString()}\nBoard=${Build.BOARD} Hardware=${Build.HARDWARE}\n\n"
        )
        sections(
            "02_hardware/cpuinfo.txt",
            Item("/proc/cpuinfo", "cat /proc/cpuinfo"),
            Item("SoC / platform properties", "getprop | grep -E 'ro.board.platform|ro.soc|ro.hardware|ro.product.cpu|ro.chipname|ro.boot.hardware'", optional = true),
            Item("online / present / possible", "for f in online present possible offline; do echo \"\$f: \$(cat /sys/devices/system/cpu/\$f 2>/dev/null)\"; done"),
            reset = false
        )
        sections(
            "02_hardware/cpu_sysfs.txt",
            Item("per-core sysfs", sysDump("/sys/devices/system/cpu/cpu[0-9]*", "online cpufreq/scaling_governor cpufreq/scaling_cur_freq cpufreq/scaling_min_freq cpufreq/scaling_max_freq cpufreq/cpuinfo_min_freq cpufreq/cpuinfo_max_freq cpufreq/scaling_available_governors cpufreq/related_cpus topology/physical_package_id topology/core_id")),
            Item("cpufreq policies", sysDump("/sys/devices/system/cpu/cpufreq/policy*", "scaling_governor scaling_cur_freq scaling_min_freq scaling_max_freq cpuinfo_min_freq cpuinfo_max_freq scaling_available_governors scaling_available_frequencies related_cpus"), optional = true),
            Item("cpuidle", "ls /sys/devices/system/cpu/cpuidle 2>&1; cat /sys/devices/system/cpu/cpuidle/current_governor 2>&1", optional = true)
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
            Item("/proc/meminfo", "cat /proc/meminfo"),
            Item("/proc/swaps", "cat /proc/swaps"),
            Item("zram devices", sysDump("/sys/block/zram*", "disksize comp_algorithm mm_stat orig_data_size compr_data_size"), optional = true),
            Item("vm tunables", "for f in swappiness min_free_kbytes vfs_cache_pressure overcommit_memory dirty_ratio dirty_background_ratio extra_free_kbytes watermark_scale_factor page-cluster; do [ -r /proc/sys/vm/\$f ] && echo \"\$f=\$(cat /proc/sys/vm/\$f)\"; done"),
            Item("memory-related properties", "getprop | grep -E 'lmk|low_ram|zram|swap|dalvik.vm.heap|ro.config.low_ram'", optional = true),
            Item("/proc/pressure/memory", "cat /proc/pressure/memory", optional = true),
            Item("/proc/vmstat", "cat /proc/vmstat"),
            reset = false
        )
    },
    cat(
        "storage", Section.HARDWARE, "Storage",
        "Filesystem usage, block device queues/schedulers and storage-related properties.",
        "Reads: df -h, stat -f, /proc/diskstats, /sys/block/*, storage/crypto/verified-boot properties."
    ) {
        sections(
            "02_hardware/storage.txt",
            Item("df -h", "df -h"),
            Item("stat -f (key mounts)", "stat -f /data /system /vendor /product /cache 2>&1", optional = true),
            Item("block devices", sysDump("/sys/block/*", "size queue/scheduler queue/rotational queue/read_ahead_kb removable")),
            Item("storage properties", "getprop | grep -E 'ro.boot.bootdevice|storage|vold|fuse|sdcardfs|ro.crypto|verifiedbootstate|flash.locked|ro.boot.vbmeta'", optional = true),
            Item("/proc/diskstats", "cat /proc/diskstats")
        )
    },
    cat(
        "battery", Section.HARDWARE, "Battery & power supply",
        "Battery health, cycle count, charge state and every power_supply attribute.",
        "Reads: dumpsys battery, /sys/class/power_supply/* (serial attributes are filtered out)."
    ) {
        sections(
            "02_hardware/battery.txt",
            Item("dumpsys battery", "dumpsys battery"),
            Item("power_supply sysfs", "( ${sysDumpAll("/sys/class/power_supply/*")} ) | grep -viE 'serial'")
        )
    },
    cat(
        "sensors", Section.HARDWARE, "Sensors",
        "Sensor list with vendors, ranges and power, plus the sensor service state.",
        "Reads: SensorManager sensor list, dumpsys sensorservice."
    ) {
        val sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sb = StringBuilder("# SensorManager list\n")
        sm.getSensorList(Sensor.TYPE_ALL).forEach { s ->
            sb.appendLine("${s.name} | vendor=${s.vendor} | type=${s.type} (${s.stringType}) | version=${s.version} | maxRange=${s.maximumRange} | res=${s.resolution} | power=${s.power}mA | minDelay=${s.minDelay}us | maxDelay=${s.maxDelay}us | fifo=${s.fifoMaxEventCount} | wakeUp=${s.isWakeUpSensor}")
        }
        sb.appendLine()
        writeText("02_hardware/sensors.txt", sb.toString())
        sections("02_hardware/sensors.txt", Item("dumpsys sensorservice", "dumpsys sensorservice", timeoutSec = 90), reset = false)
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
            Item("wm size", "wm size"),
            Item("wm density", "wm density"),
            Item("display properties", "getprop | grep -iE 'panel|lcd|display|refresh|surface_flinger|sf\\.|density|hbm|dsi'", optional = true),
            Item("dumpsys display", "dumpsys display", timeoutSec = 90),
            Item("drm connectors", "for c in /sys/class/drm/*; do [ -e \$c ] || continue; echo \"== \$c\"; for f in status modes enabled; do [ -r \$c/\$f ] && echo \"\$f: \$(head -c 400 \$c/\$f)\"; done; done", optional = true),
            Item("framebuffers", "for f in /sys/class/graphics/fb*; do [ -e \$f ] || continue; echo \"== \$f\"; cat \$f/name \$f/modes 2>/dev/null; done", optional = true),
            Item("backlight", sysDump("/sys/class/backlight/*", "brightness max_brightness actual_brightness"), optional = true),
            reset = false
        )
    },
    cat(
        "gpu", Section.HARDWARE, "GPU, EGL & Vulkan",
        "GPU model/driver data, EGL/Vulkan libraries, devfreq and the full SurfaceFlinger state.",
        "Reads: GPU/EGL/Vulkan properties, pm features, dumpsys gpu, cmd gpu vkjson, kgsl/mali/devfreq sysfs, dumpsys SurfaceFlinger."
    ) {
        sections(
            "02_hardware/gpu.txt",
            Item("GPU properties", "getprop | grep -iE 'egl|vulkan|opengl|gpu|hwui|renderer|angle|skia'", optional = true),
            Item("GL / Vulkan features", "pm list features | grep -iE 'opengl|vulkan|gles|hardware.gpu|egl'", optional = true),
            Item("EGL / Vulkan / gralloc libraries", "ls -l /vendor/lib64/egl /vendor/lib/egl /system/lib64/egl /system/lib/egl /vendor/lib64/hw 2>&1 | grep -iE 'egl|vulkan|gles|gralloc|^/'", optional = true),
            Item("dumpsys gpu", "dumpsys gpu", optional = true),
            Item("Vulkan JSON (cmd gpu vkjson)", "cmd gpu vkjson", optional = true),
            Item("kgsl / mali / devfreq", sysDump("/sys/class/kgsl/kgsl-3d0 /sys/class/misc/mali0/device /sys/class/devfreq/*", "gpu_model gpuclk max_gpuclk min_clock_mhz max_clock_mhz gpu_busy_percentage devfreq/cur_freq devfreq/governor devfreq/available_frequencies cur_freq min_freq max_freq governor available_frequencies utilization"), optional = true)
        )
        single("02_hardware/gpu_surfaceflinger.txt", "dumpsys SurfaceFlinger", timeoutSec = 120)
    },
    cat(
        "camera", Section.HARDWARE, "Cameras",
        "Camera service state, camera HAL libraries and video nodes.",
        "Reads: dumpsys media.camera, camera features/properties, /dev/video*, /sys/class/video4linux."
    ) {
        sections(
            "02_hardware/camera.txt",
            Item("dumpsys media.camera", "dumpsys media.camera", timeoutSec = 90),
            Item("camera features", "pm list features | grep -i camera", optional = true),
            Item("camera properties", "getprop | grep -iE 'camera|cam\\.'", optional = true),
            Item("video nodes", "ls -l /dev/video* 2>&1; for n in /sys/class/video4linux/*/name; do echo \"\$n: \$(cat \$n 2>/dev/null)\"; done", optional = true),
            Item("camera HAL libraries", "ls -l /vendor/lib64/hw 2>&1 | grep -i camera", optional = true)
        )
    },
    cat(
        "thermal", Section.HARDWARE, "Thermal zones",
        "Every thermal zone, cooling device and the thermal service state.",
        "Reads: /sys/class/thermal/*, dumpsys thermalservice."
    ) {
        sections(
            "02_hardware/thermal.txt",
            Item("thermal zones", "for z in /sys/class/thermal/thermal_zone*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) temp=\$(cat \$z/temp 2>/dev/null) policy=\$(cat \$z/policy 2>/dev/null) mode=\$(cat \$z/mode 2>/dev/null)\"; done"),
            Item("cooling devices", "for z in /sys/class/thermal/cooling_device*; do [ -e \$z ] || continue; echo \"\$(basename \$z): type=\$(cat \$z/type 2>/dev/null) cur=\$(cat \$z/cur_state 2>/dev/null) max=\$(cat \$z/max_state 2>/dev/null)\"; done", optional = true),
            Item("dumpsys thermalservice", "dumpsys thermalservice", optional = true)
        )
    }
)
