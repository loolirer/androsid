# How androsid runs its ROS 2 environment

The app doesn't understand Dockerfiles or talk to any registry, it only
extracts a plain rootfs tarball bundled in the APK and runs processes via
`proot` to trick them into being in a proper rooted system.

The tarball is built from `docker/Dockerfile`. If you want your own custom
environment (extra ROS packages, a different base, whatever), edit or replace
this Dockerfile and re-run the app.

## Building and exporting your custom image

The app's Gradle build runs `docker/build.sh` for you, which builds the
image for `linux/arm64` and exports it into the APK's assets. You can also
run it by hand, from the repo root:

```bash
docker/build.sh <output_dir>
```

It requires `docker/authorized_keys` (your SSH public keys) and, on an
x86_64 dev machine, QEMU registered for cross-arch builds:

```bash
docker run --privileged --rm tonistiigi/binfmt --install arm64
```

Exporting flattens every layer into one plain filesystem tree.

> VERY IMPORTANT: this step actually drops the image metadata (`ENTRYPOINT`, `WORKDIR`, ...)

As you can see in `Dockerfile`, the `/entrypoint.sh` file itself survives as 
ordinary rootfs content and that's exactly what the app execs via `proot`.

> VERY IMPORTANT: Android won't let an unprivileged app recreate a hardlink on 
> extraction, and this raises warnings on a .tar extraction. For the app to 
> recognize an extraction as valid, it needs to go 100% okay (exit code 0),
> and for that, we need hard dereferencing

`docker/build.sh` handles this by extracting to a real directory and
re-archiving with `--hard-dereference`, which turns each hardlink into an
independent file copy.

## Customizing your environment at runtime

The base tarball is meant to be minimal and work out of the box, but still
leave room to customize without touching the Dockerfile or rebuilding the
image. Two files serve as the customization surface:

- **`/entrypoint.sh`** runs on boot (app start). By default it starts the
  ROS 2 bridge and `sshd`.
- **`/etc/profile.d/ros2.sh`** sources the ROS 2 workspace overlay.
  `/etc/profile.d/*.sh` is sourced automatically by every login shell, 
  and it also can be used on `entrypoint.sh` for sourcing the workspace 
  for auto-run ROS 2 processes on the app start.

Both files are baked into the image at build time (`COPY`), not written at
runtime, so editing either is just editing a real file in the rootfs.

Editing them inside the environment and restarting the app is enough to apply
the changes. To make them part of the image, edit them in the repo and re-run
the app instead. Note that a changed image replaces the environment on the
phone, discarding any changes made inside it.