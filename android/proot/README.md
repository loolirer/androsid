# PRoot binaries

androsid runs its ROS 2 environment through [PRoot](https://proot-me.github.io/). The app ships two
native files for that, named `lib*.so` so that Android unpacks them into the app's native library
directory, the only place an app is allowed to execute files from.

| File | What it is | License |
|---|---|---|
| `libproot.so` | PRoot ([Termux fork](https://github.com/termux/proot)), with [talloc](https://talloc.samba.org/) and [libandroid-shmem](https://github.com/termux/libandroid-shmem) linked in statically | GPL-2.0-or-later (PRoot), LGPL-3.0-or-later (talloc), BSD-3-Clause (libandroid-shmem) |
| `libproot_loader.so` | PRoot's loader | GPL-2.0-or-later |

They are not kept in git. Gradle's `buildProot` task (in `android/app/build.gradle.kts`) compiles them
from the sources pinned in [`build.sh`](build.sh) and packages them into the APK. It only runs again
when `build.sh` changes. You need:

- Linux (x86_64)
- Android NDK `29.0.14206865` (Android Studio: SDK Manager > SDK Tools > NDK, with "Show Package
  Details" on), matching `ndkVersion` in `android/app/build.gradle.kts`
- `git`, `curl`, `make`, `python3` and GNU awk (`gawk`)
- internet access on the first build

Sources and build trees go to `android/proot/work/` (git-ignored, kept across `gradle clean`).

## What is pinned

| | |
|---|---|
| PRoot | 5.1.107.92, commit `7266fb3`. |
| talloc | 2.5.0, from the tarball on samba.org, checked against a SHA-256. |
| libandroid-shmem | 0.7, commit `7f0bd7e`. |
| Toolchain | Android NDK r29, API level 24, arm64-v8a. The same target as the Termux builds these files used to come from. |

To update one of them, change its pin at the top of `build.sh`.

PRoot is built with `PROOT_UNBUNDLE_LOADER`, so the loader is a separate file instead of being
embedded in `libproot.so`; the app tells PRoot where it is through `PROOT_LOADER`. The 32-bit loader
is left out because the app is arm64-only.
