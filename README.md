# androsid

A self-contained app that ships a ROS 2 development environment for Android with out-of-the-box sensor integration.

<p align="center">
  <img src="assets/androsid.png" alt="androsid logo" width="160">
  <br>
  <sub>Logo by <a href="https://www.behance.net/samyacastro">Samya Castro</a></sub>
</p>

## Building the app

The app ships with its ROS 2 environment (a rootfs built from `docker/Dockerfile`) bundled
inside the APK, so building it needs Docker with arm64 emulation. On an x86_64 machine, register
QEMU once:

```bash
docker run --privileged --rm tonistiigi/binfmt --install arm64
```

SSH into the environment is pubkey-only. Put the public key(s) you want authorized in
`docker/authorized_keys` (gitignored), e.g.:

```bash
cat ~/.ssh/id_ed25519.pub > docker/authorized_keys
```

Then open the `androsid/android` folder in Android Studio and hit `Run` with the phone connected
over USB debugging. Ensure your Android device has `Developer Options` unlocked and
USB debugging enabled there. Gradle builds the image and bundles it (see
[`docker/README.md`](docker/README.md)); this is only redone when the image sources change.

This will launch the app on your device. Once all permissions are granted, it sets up and starts
the environment, showing its status and connection info on screen.

## Accessing the ROS 2 environment

SSH to it:

```bash
ssh -p 8022 root@<phone-ip>
```

And launch the bridge:

```bash
ros2 launch android_bridge android_bridge.launch.py
```

## Usage

If everything is working correctly, there is one `android_out` lifecycle node per sensor publishing
its topic. See [`android_bridge`](android_bridge/README.md) for the full list of nodes and topics,
and for managing each node's lifecycle.

## Customization

To adjust usage to your preference, modify:

- **`android_bridge/config/android_out.yaml`** defines the nodes: one block per node, with its
  socket, frame and QoS profile. The launch file starts one node per block, and its `REMAPPINGS`
  dict sets each topic name.
- **`android_description/urdf/device.urdf.xacro`** is the generic device TF tree published by the
  bridge launch. Pass a model of your own device with `description:=<path>`.
- **`docker/entrypoint.sh`** runs on boot; by default it starts the bridge and `sshd`. Edit it to
  change what auto-starts.
- **`docker/ros2.sh`** (`/etc/profile.d/ros2.sh` in the rootfs) sources the ROS 2 workspace overlay
  for every login shell, and for `entrypoint.sh` itself.

Modifying them on the environment and re-starting the app is enough to apply the changes. Since all 
are baked into the image at build time, you may also edit them in the repo and re-run the app to have a
custom OotB image. Note that a changed image replaces the environment on the phone, discarding changes
made inside it.

---