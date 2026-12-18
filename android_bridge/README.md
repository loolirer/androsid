# android_bridge

ROS 2 bridge package relaying data from an Android device into ROS 2.

---

## Overview

`android_bridge` is an `ament_python` package that interfaces ROS 2 with Android devices running the sensor streamer. It ships a generic lifecycle node, `android_out`, and the launch file starts one instance per channel, each relaying one Unix Domain Socket (UDS) from the device into ROS as a topic. Each instance has its own lifecycle, so channels can be started, stopped and fail independently.

---

## Package Architecture & Core Files

The core logic is partitioned across the following modules:

* **`android_bridge/message.py`**:
  Generic, strict conversion from ROS-shaped JSON to a ROS message, driven by the message definition installed in the environment. Every field must be present, unknown fields are rejected, and fixed array lengths and integer ranges are checked. `uint8[]` fields are carried as Base64 strings. Errors name the offending field (`angular_velocity.z: missing field`).

* **`android_bridge/android_node.py`**:
  Base lifecycle node (`AndroidNode`) for the relays. On configure it reads the type the device declares for the socket and creates the ROS interface for it. On activate it connects, failing the transition if the device is unreachable, and hands the stream to the relay; on deactivate it disconnects. Active means connected: if the connection is lost, the node deactivates itself instead of retrying, and it is reactivated through its lifecycle. The device only encodes a channel while a client is connected, so an inactive node stops that work on the phone.

* **`android_bridge/android_out.py`**:
  Device to ROS relay (`AndroidOut`). Publishes every line as the declared message type on `~/out`, overwriting `header.frame_id` with its parameter. A line that does not match the definition is fatal and shuts the node down.

* **`launch/android_bridge.launch.py`**:
  Starts one node instance per top-level block in the YAML config. Every node is configured on launch; `activate` in the launch file's `NODES` decides whether it is also activated. By default every node is activated except `android_camera_front_0`.

* **`config/`** *(Configuration and Layout Presets)*:
  Contains node parameter definitions and visualization configurations.

---

## Public API

### Managed Nodes

Instances started by `android_bridge.launch.py`, configured in `config/android_out.yaml`:

| Node | Type | Socket | Frame ID | Topic |
| :--- | :--- | :--- | :--- | :--- |
| `android_imu` | `sensor_msgs/msg/Imu` | `imu.sock` | `imu_link` | `/imu/data` |
| `android_mag` | `sensor_msgs/msg/MagneticField` | `mag.sock` | `imu_link` | `/imu/mag` |
| `android_gps` | `sensor_msgs/msg/NavSatFix` | `gps.sock` | `gps_link` | `/gps/fix` |
| `android_battery` | `sensor_msgs/msg/BatteryState` | `battery.sock` | `battery_link` | `/battery_state` |
| `android_camera_front_0` | `sensor_msgs/msg/CompressedImage` | `camera_front_0.sock` | `camera_front_0_optical_frame` | `/camera/front_0/image_raw/compressed` |
| `android_camera_rear_0` | `sensor_msgs/msg/CompressedImage` | `camera_rear_0.sock` | `camera_rear_0_optical_frame` | `/camera/rear_0/image_raw/compressed` |

Sockets live under `/run/androsid/`. The type is declared by the device; the topic name comes from the remappings in the launch file.

### TF

The launch file also starts `robot_state_publisher` with [`android_description`](../android_description/README.md)'s generic `device.urdf.xacro`, connecting every frame above to `android_link`. To publish a model of your device instead, pass its xacro:

```bash
ros2 launch android_bridge android_bridge.launch.py description:=/path/to/your.urdf.xacro
```

If the device is part of your robot's description, launch with `publish_description:=false` and publish it from there.

### Cameras

The device exposes one socket per camera (`camera_<facing>_<index>.sock`, with facing `front`, `rear` or `external`), but only one camera streams at a time. Activating a camera node takes the camera: the device drops the previous camera's connection and that node deactivates itself. To switch from the rear to the front camera:

```bash
ros2 lifecycle set /android_camera_front_0 activate
```

Deactivating the active camera node turns the camera off. Cameras beyond `front_0` and `rear_0` need their own block in `android_out.yaml`, plus a `NODES` entry in the launch file with its remapping and `activate: False`. Activate at most one camera node on launch, otherwise they would race for the camera (and the last one wins).

### Wire Protocol

The device declares each socket's type in a file beside it, `<socket>.type`, which exists exactly as long as the socket is listening:

```
{"type":"sensor_msgs/msg/Imu"}
```

The socket carries newline-delimited JSON, one message per line, shaped exactly like the ROS definition:

```
{"header":{"stamp":{"sec":1732150000,"nanosec":12345},"frame_id":""},"orientation":{...},...}
```

### Parameters (`android_out`)

| Parameter | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `socket_path` | `string` | *required* | UNIX socket the device streams this channel on. Configure fails if its type file does not exist. |
| `frame_id` | `string` | `''` | Frame ID stamped in message headers. |

### Adding a channel

1. Add the Kotlin `TopicOut` on the device, with its own socket, passing its ROS type and filling every field of the message.
2. Add a parameter block to `android_out.yaml`. The launch file starts one node per top-level block.
3. Add its entry to `NODES` in the launch file: its `~/out` remapping and `activate`.

---

## Build and Execution

### Building

```bash
colcon build --symlink-install --packages-select android_bridge
```

### Running

Bring up every instance listed in the YAML configs:

```bash
ros2 launch android_bridge android_bridge.launch.py
```

### Lifecycle Control

Each instance is managed independently through the ROS 2 lifecycle CLI:

```bash
ros2 lifecycle set /android_camera_rear_0 deactivate

ros2 lifecycle set /android_camera_rear_0 activate
```

A single instance can also be run on its own:

```bash
ros2 run android_bridge android_out --ros-args \
  -r __node:=android_imu \
  -r '~/out:=imu/data' \
  -p socket_path:=/run/androsid/imu.sock \
  -p frame_id:=imu_link
```

### Testing

Run linter compliance and static analysis checks (`ament_lint_common`):

```bash
colcon test --packages-select android_bridge
colcon test-result --verbose
```

---

## License

This package is licensed under the Apache License 2.0. See the [LICENSE](LICENSE) file for details.