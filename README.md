# androsid

<p align="center">
  <a href="https://docs.ros.org/en/jazzy/"><img src="https://img.shields.io/badge/ROS_2-Jazzy-22314E?logo=ros&logoColor=white" alt="ROS 2 Jazzy"></a>
  <a href="https://developer.android.com/tools/releases/platforms#8.0"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-blue" alt="License: Apache 2.0"></a>
</p>

An Android app that ships a ROS 2 development environment with out-of-the-box sensor integration.

<p align="center">
  <img src="assets/androsid.png" alt="androsid logo" width="160">
  <br>
  <sub>Logo by <a href="https://www.behance.net/samyacastro">Samya Castro</a></sub>
</p>

Use it to:

- Turn your cellphone into a full ROS 2 sensor rig out-of-the-box.
- Make a fully functional autonomous robot with a spare phone.
- Use your cellphone as a haptic device.
- Launch, test and run your own ROS 2 code on real hardware.
- Record high quality data in the field, right on your device.
- Teach and learn ROS 2 with a device everyone already has.

Currently supported integration:

| Sensor Data | Message type |
| :--- | :--- |
| Accelerometer, Gyroscope and Fused Pose | `sensor_msgs/msg/Imu` |
| Magnetometer | `sensor_msgs/msg/MagneticField` |
| GPS | `sensor_msgs/msg/NavSatFix` |
| Battery and Temperature | `sensor_msgs/msg/BatteryState` |
| Cameras (one at a time) | `sensor_msgs/msg/CompressedImage` |
| Device TF tree | `tf2_msgs/msg/TFMessage` |

## Build and Install

Requirements:

- arm64 Android device running Android 8.0 (API 26) or later with developer mode. No root needed.
- Docker and Android Studio on your development computer.

The app ships with its ROS 2 Jazzy environment bundled inside the APK, so building it needs Docker 
with arm64 emulation. Register QEMU once:

```bash
docker run --privileged --rm tonistiigi/binfmt --install arm64
```

The environment is accessed via SSH with pubkey-only authentication. Add your authorized public key(s) 
to `docker/authorized_keys` (gitignored), e.g.:

```bash
cat ~/.ssh/id_ed25519.pub > docker/authorized_keys
```

Then open the `androsid/android` folder in Android Studio and hit `Run` with the phone connected
over USB debugging. Make sure `Developer Options` is activated on your device and USB debugging is
enabled. Gradle builds the image and bundles it (check out [`docker/README.md`](docker/README.md)).

This launches the app on your device. Once all permissions are granted, it sets up and starts
the environment, showing its status and connection info on screen.

## Usage

After setup, the app's main screen will display some useful runtime info:

<p align="center">
  <img src="assets/main_screen.jpeg" alt="androsid main screen showing IP, SSH port, ROS_DOMAIN_ID and RMW_IMPLEMENTATION" width="600">
</p>

The bridge starts automatically; check out
[`android_bridge`](android_bridge/README.md) for the full list of nodes and topics, and for
managing each node's lifecycle.

You may SSH into it:

```bash
ssh -p 8022 root@<device-ip>
```

And do whatever you want with it!

## License

Licensed under the [Apache License 2.0](LICENSE).
