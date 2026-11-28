# GadgetFS - Android USB Gadget Manager

<a href="https://github.com/iodn/gadgetfs/releases">
<img src="assets/images/logo.png" width="160" alt="GadgetFS icon" align="left" style="border: solid 1px #ddd;"/>
</a>
<div>
<h3 style="font-size: 2.2rem; letter-spacing: 1px;">GadgetFS - Android USB Gadget Manager</h3>
<p style="font-size: 1.15rem; font-weight: 500;"><strong>Open-source ConfigFS USB gadget manager for rooted Android devices</strong><br><strong>GadgetFS</strong> lets you create, configure, activate, and tear down USB HID gadget roles from Android. It provides profile-based Keyboard, Mouse, and Composite configurations, descriptor editing, UDC binding control, quick HID tests, diagnostics, and native logs for low-level USB gadget workflows.</p>

<div align="center">

  [![GitHub License](https://img.shields.io/github/license/iodn/gadgetfs)](LICENSE)
  [![Issues](https://img.shields.io/github/issues/iodn/gadgetfs.svg)](https://github.com/iodn/gadgetfs/issues)
  [![Pull Requests](https://img.shields.io/github/issues-pr/iodn/gadgetfs.svg)](https://github.com/iodn/gadgetfs/pulls)
  [![Android Version](https://img.shields.io/badge/Android-Rooted%20device-green.svg)](https://www.android.com)
  [![Root Required](https://img.shields.io/badge/Root-Required-red.svg)](#requirements)

  <div style="display:flex; align-items:center; gap:12px; flex-wrap:wrap; justify-content:center;">
    <a href="https://github.com/iodn/gadgetfs/releases" style="display:inline-flex; align-items:center;">
      <img src="assets/images/get-it-on-github.png" alt="GitHub Releases" style="display:block; height:100px; width:auto;">
    </a>
  </div>
</div>

## Overview

- ConfigFS gadget provisioning:
  - Creates USB gadget directories, string descriptors, configurations, and HID functions through privileged shell scripts.
- Built-in HID roles:
  - Mouse, Keyboard, and Composite Keyboard + Mouse profiles.
- Descriptor control:
  - Configure VID/PID, manufacturer, product, serial number, and activation behavior per profile.
- Deterministic lifecycle:
  - Enable, disable, and retry failed cleanup with live status updates.
- Diagnostics-first design:
  - Inspect root state, ConfigFS paths, UDCs, active gadget state, HID device nodes, and backend logs.

Note: GadgetFS requires root and a physical Android device whose kernel supports USB gadget mode through ConfigFS. Emulators cannot validate USB gadget behavior.

## Features

- Profile Management
  - Create, edit, duplicate, and delete gadget profiles.
  - Choose Mouse, Keyboard, or Composite role.
  - Persist profiles on-device.
  - Optional Activate on Open behavior for repeat workflows.

- USB Descriptors
  - Configure vendor ID, product ID, manufacturer, product, and serial number.
  - Use an embedded `usb.ids` database to look up known vendors and products.
  - Keep role-specific descriptor settings separate across profiles.

- Gadget Lifecycle
  - Bind and unbind a selected profile to an available UDC.
  - Clean up ConfigFS artifacts during deactivation.
  - Disable verifies Android's saved USB baseline; failed recovery remains retryable.
  - Cleanup never unbinds another application's gadgets.
  - Foreground service keeps the active gadget alive while the app is backgrounded.

- Quick HID Tests
  - Send literal text separately from named keys, preserving quotes, pipes, and whitespace.
  - Select a host keyboard layout per profile using TapDucky's 19-layout mapper.
  - Compose supported accents and terminate literal dead keys correctly.
  - Reject unsupported text before sending any of it instead of silently skipping characters.
  - Use the mouse touchpad, drag toggle, click buttons, nudges, and wheel controls.
  - Send Ctrl+Alt+Del for validation.
  - Test controls adapt to the active role.

- Diagnostics & Logs
  - Root availability, ConfigFS support, UDC list, active state, bound gadgets, and HID writer readiness.
  - Native log stream with timestamps for provisioning, binding, cleanup, and report writes.
  - Device info screen for hardware, OS, runtime, and GadgetFS status.

## Requirements

- Rooted Android device with a working `su` implementation.
- Linux USB Gadget and ConfigFS support in the device kernel.
- A UDC exposed under `/sys/class/udc`.
- ConfigFS mounted under `/sys/kernel/config/usb_gadget` or `/config/usb_gadget`.
- HID gadget support that can create device nodes such as `/dev/hidg*`.
- A physical USB data connection to the host. Charge-only cables will not work.

## Installation

1. Download the latest APK from Releases:

  <a href="https://github.com/iodn/gadgetfs/releases" style="display:inline-flex;">
    <img src="assets/images/get-it-on-github.png" alt="GitHub Releases" style="display:block; height:28px; width:auto;">
  </a>

2. Install the application:
   - Enable installation from unknown sources if needed.
   - Grant root when prompted by your root manager.

3. Launch and configure:
   - Open GadgetFS.
   - Confirm root and USB gadget readiness on the dashboard.
   - Create or select a profile.
   - Activate the profile and verify enumeration on the connected host.

## Usage

### Activating a Gadget Profile

1. Connect the Android device to the host with a data-capable USB cable.
2. Open GadgetFS and confirm root, ConfigFS, and UDC readiness.
3. Select a Mouse, Keyboard, or Composite profile.
4. Review the VID/PID and USB strings.
5. Tap Enable.
6. Use the keyboard or mouse controls to confirm output on the host. For text, choose the
   same keyboard layout as the host, enter the text, and tap Send text.
   Clear only clears the local draft; it does not erase text on the host.

### Editing Profiles

1. Open Profiles.
2. Add or edit a profile.
3. Set the name and USB role. USB identity/database lookup and automation are optional,
   collapsible sections.
4. Save the profile.
5. Enable it from the dashboard when needed.

### Diagnostics and Recovery

1. Open Diagnostics or Logs when a gadget does not enumerate.
2. Check root, UDC, ConfigFS path, bound gadget, and HID node details.
3. Use Disable for normal cleanup.
4. Use Retry disable if recovery failed. Its saved baseline is retained until restoration
   is verified; inspect diagnostics rather than unbinding unrelated gadgets.

## Profiles and Descriptors

- Mouse:
  - Creates a relative HID mouse function.
  - Sends 4-byte mouse reports for movement, wheel, and button tests.
- Keyboard:
  - Creates a boot keyboard HID function.
  - Sends 8-byte keyboard reports for key and combo tests.
- Composite:
  - Creates keyboard and mouse functions under one gadget configuration.
  - Useful when the host should enumerate both input devices at once.

Configurable USB fields:

- `idVendor`
- `idProduct`
- Manufacturer string
- Product string
- Serial number
- Activate on Open behavior

## Screenshots

  <img width="180" height="400" alt="GadgetFS app screenshot 1" src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 2" src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 3" src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 4" src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 5" src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 6" src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 7" src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 8" src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" />
  <img width="180" height="400" alt="GadgetFS app screenshot 9" src="fastlane/metadata/android/en-US/images/phoneScreenshots/9.png" />

## Build and Run

Prerequisites:

- Flutter 3.50.1, pinned to commit `ae9b586f34a8443573f82ef57c3bf914a908cbf7`
- Android SDK configured for Flutter
- A rooted physical Android device for runtime validation

Steps:

```bash
flutter pub get --enforce-lockfile
python3 tools/build_usbids_db.py
flutter run
```

Release builds:

- Current release: **1.0.3+3**, Git tag `v1.0.3`.
- Builds and GitHub uploads are performed locally. The GitHub workflow is manual-only and checks metadata without compiling APKs; pushes and tags do not start CI.
- Use `flutter build apk --release --split-per-abi --no-tree-shake-icons` with the pinned SDK and committed lockfile.
- Keep the same version code on every ABI split, verify each APK's embedded version and signing certificate, then publish the existing ABI-specific asset names with SHA-256 checksums.
- The historical GitHub releases use an Android Debug-named signing certificate (SHA-256 `bb1475ed0f2c4610df81d60d7c09f6afb1e229252fa95273b81e56386a53d892`). Preserve that identity for existing installations; do not generate a new signing key during a release. Moving to a dedicated release key needs a separate migration plan.
- The Flutter pin remains in `.github/workflows/release.yml` for source-build tooling. F-Droid builds from Git tags and uses its own signing identity; publishing a GitHub release does not guarantee F-Droid acceptance or publication.

## Troubleshooting

- Root check fails:
  - Verify Magisk/SU policy and grant root to GadgetFS.
- No UDC found:
  - Confirm `/sys/class/udc` contains a controller and the device supports USB device mode.
- Host does not enumerate the gadget:
  - Use a data cable, try another USB port, and validate VID/PID and role descriptors.
- HID devices are missing:
  - The kernel or ROM may not include the required HID gadget functions.
- Gadget remains bound after a crash:
  - Open GadgetFS and retry disabling its saved session; inspect diagnostics if recovery fails.

## Security Notes

- GadgetFS changes how the Android device presents itself over USB while active.
- Root access and ConfigFS writes can affect ADB, charging behavior, and other USB gadget functions.
- Use it only on systems you own or are authorized to test.

## Contributing

Contributions are welcome. If you add roles, descriptors, lifecycle behavior, or diagnostics, please include matching UI validation and focused tests where practical.

## License

This project is licensed under the GNU GPLv3 License. See [LICENSE](LICENSE).

## Adaptive USB Sessions

Activation selects a strategy from the actual USB controller and kernel capabilities,
not the phone's brand. This follows TapDucky's Qualcomm `msm_hsusb`, MediaTek
shared-gadget, and capability-verified Exynos/DWC3 paths.

- Save Android's USB baseline durably before changing ConfigFS.
- Validate HID descriptor bytes and discover device nodes from each function's allocation.
- Preserve Android's stock functions and USB identity on shared-gadget controllers.
- Restore and verify the baseline before reporting a session disabled.
- Keep failed recovery metadata for retry; never replay a previous boot's bindings.
- Refuse ambiguous controller ownership instead of unbinding another app's gadget.

Each enable operation captures the current Android USB configuration, not a fixed
default. Disable verifies that saved configuration, including stock function links,
USB descriptors, power settings, and controller binding. Recovery failures retain
the same snapshot for retry rather than replacing it with the modified session.

Kernel gadget support, root permissions, available endpoints, and vendor USB HAL
behavior still determine compatibility. This does not guarantee every rooted phone.
On shared controllers, custom VID/PID settings do not replace Android's stock identity.
Disable older builds before upgrading. An active legacy session without a recovery
journal is not automatically rewritten; restore Android USB or reboot first.
Empty and bidirectional CTAP profiles require the separate-gadget path.

Native regression tests: run `./gradlew :app:testDebugUnitTest` from `android/`.
These checks do not replace physical host-side keyboard/mouse testing.

## App Updates

Open **Settings > App updates** to check this app's stable GitHub releases and
download the APK matching your device. Downloads are checked against GitHub's
SHA-256 digest, package name, version, and installed signing certificate before
Android asks you to confirm installation. Stop the USB session before updating.

Update notifications are optional and off by default. Enabling them schedules
network-connected checks approximately once a day; tapping a notification opens
App updates. Android may defer background checks, and notifications must also be
allowed in Android settings.

F-Droid installations should be updated through F-Droid. GitHub APKs signed with
a different key are rejected; the updater never uninstalls the app or bypasses
Android's installation confirmation.

Release assets must retain the existing `gadgetfs-<ABI>-release.apk` names
for `arm64-v8a`, `armeabi-v7a`, and `x86_64`, and include GitHub's SHA-256 digest.

## Support

If you encounter issues or have device compatibility notes, open an issue on the GitHub repository.

## More Apps by KaijinLab

| App                                                               | What it does                                                                 |
| ----------------------------------------------------------------- | ---------------------------------------------------------------------------- |
| **[IR Blaster](https://github.com/iodn/android-ir-blaster)**      | Control and test infrared functionality for compatible devices.              |
| **[USBDevInfo](https://github.com/iodn/android-usb-device-info)** | Inspect USB device details and behavior to understand what's connected.      |
| **[GadgetFS](https://github.com/iodn/gadgetfs)**                  | Manage rooted Android USB gadget roles with ConfigFS.                        |
| **[TapDucky](https://github.com/iodn/tap-ducky)**                 | Run controlled DuckyScript HID workflows on supported rooted devices.        |
| **[HIDWiggle](https://github.com/iodn/hid-wiggle)**               | Keep a connected host awake with Android-powered USB HID mouse movement.     |
| **[AKTune](https://github.com/iodn/android-kernel-tweaker)**      | Adaptive Android kernel auto-tuner for CPU/GPU/scheduler/memory/I/O.         |
