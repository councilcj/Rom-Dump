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
- **Dump** button sits bottom-left and streams a live log with `[n/N]` progress, elapsed time and a
  time estimate (learned from your previous run). While a dump runs the button becomes **Cancel**;
  cancelling kills running root commands and (optionally) still writes a `_partial` ZIP.
- **Fast:** release/R8 build, a pool of persistent root shells instead of one `su` per command, and
  categories plus the per-service dumpsys calls run in parallel (see Settings).
- **Fallbacks:** if a command fails or returns nothing, alternatives are tried automatically: other tools
  (`cmd`, `toybox`, `/system/bin/...`), other file/partition locations (by-name paths, OEM `my_*`/`mi_ext`
  partitions, vintf manifests, settings XML), and `find`-based discovery. Fallbacks used are listed in `00_INDEX.txt`.
- **Settings:** parallel shells, timeouts, fallbacks on/off, partial ZIP on cancel, ZIP compression,
  auto-share, keep-screen-on, theme and dynamic color, delete saved dumps.
- Output goes to `Android/data/com.romdev.infodumper/files/Documents/ROMInfoDump/` and can be
  shared (FileProvider) or saved anywhere with the system file picker.

## Build

CI builds a **release-signed, R8-minified** APK on every push to `main` (see `.github/workflows/build.yml`)
and publishes it as a GitHub Release. The signing key lives in the repo's Actions secrets
(`KEYSTORE_B64`, `KEYSTORE_PASSWORD`), so every build is signed with the same key and updates install over each other. Locally: open in Android Studio, or `gradle assembleDebug` (Gradle 8.11.1, JDK 17).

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

- Root commands run through a built-in runner (persistent `su` shells with per-command timeouts, one-shot
  `su -c` as automatic fallback), not libsu. All fallback commands are read-only.
- Serial/IMEI/MAC values are redacted from `getprop`, `/proc/cmdline` etc. in the non-PII files.
- Identity/network dumpsys services (account, wifi, location, clipboard, notification, ...) are skipped
  unless PII is on; then they go to `07_pii/dumpsys_pii/`.
- Never read: Wi-Fi passwords, Bluetooth link keys, VPN credentials, message/contact contents.
