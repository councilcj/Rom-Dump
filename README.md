# ROM Info Dumper

Root-only diagnostic app for Android ROM developers (`com.romdev.infodumper`). It dumps as much
device information as possible and packs it into one neatly organised ZIP. Kotlin, Jetpack Compose,
Material 3 Expressive (`material3:1.5.0-alpha18`), dynamic color (Material You) with a static fallback palette.

- **Min SDK 29 / target SDK 35**, no `INTERNET` permission: nothing ever leaves the device.
- **Root required.** Root is checked on launch (`su -c id`); dumping is blocked with a visible warning until granted.
- Every category lists exactly what it reads (**INFO EXPOSED**) and PII items carry a red **PII** badge.
- **PII gate:** tapping the PII box opens a dialog; the OK button only enables after typing
  `I KNOW THIS INFORMATION IS PRIVATE AND PERSONAL, EXPOSE AND DUMP ANYWAYS` exactly.
  Turning PII off is instant; turning it on again needs the phrase again. The Network categories
  (IP/MAC/SSID data) are locked behind the same gate.
- **Dump** button sits bottom-left and streams a live log with `[n/N]` progress.
- Output goes to `Android/data/com.romdev.infodumper/files/Documents/ROMInfoDump/` and can be
  shared (FileProvider) or saved anywhere with the system file picker.

## Build

CI builds on every push to `main` (see `.github/workflows/build.yml`) and publishes the debug APK as a
GitHub Release. Locally: open in Android Studio, or `gradle assembleDebug` (Gradle 8.11.1, JDK 17).

## ZIP layout

```
ROMInfoDump_<device>_<build id + incremental>_<timestamp>.zip
├── 00_INDEX.txt          device summary, what was collected / skipped, failures
├── 01_build/             build_props, getprop, ro_properties, build_fields, security_patch, kernel, cmdline, selinux_status
├── 02_hardware/          cpuinfo, cpu_sysfs, meminfo, partitions, storage, battery, sensors, display, gpu, gpu_surfaceflinger, camera, thermal, input_devices
├── 03_network/           interfaces, routes, dns, wifi, bluetooth, telephony, netstat, vpn      (PII only)
├── 04_dumpsys/           _services_list, _priority_critical, one file per service
├── 05_logs/              logcat_main|system|crash|events|kernel, dmesg, dropbox
├── 06_system/            mounts, installed_packages, permissions, features, modules, init_services, services,
│                         processes, packages_xml, settings_global|system, lshal, selinux*, proc_snapshot/
├── 07_pii/               device_ids, sim_info, mac_addresses, hw_serials, accounts, settings_secure, location, ...  (only if PII confirmed)
└── 99_failures.txt
```

## Notes

- Root commands run through a small built-in `su -c` runner (with per-command timeouts), not libsu.
- Serial/IMEI/MAC values are redacted from `getprop`, `/proc/cmdline` etc. in the non-PII files.
- Identity/network dumpsys services (account, wifi, location, clipboard, notification, ...) are skipped
  unless PII is on; then they go to `07_pii/dumpsys_pii/`.
- Never read: Wi-Fi passwords, Bluetooth link keys, VPN credentials, message/contact contents.
