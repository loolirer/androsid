# android_bridge

ROS 2 bridge package for streaming Android sensor telemetry and handling hardware commands.

---

## Overview

`android_bridge` is an `ament_python` package that interfaces ROS 2 with Android devices running the sensor streamer. It ships two generic lifecycle nodes, and the launch file starts one instance per channel: `android_sensor` publishes one topic from one socket, and `android_actuator` serves one service that writes to one socket. Each instance has its own lifecycle, so channels can be started, stopped and fail independently.

---

## Package Architecture & Core Files

The core logic is partitioned across the following modules:

* **`android_bridge/message.py`**:
  Generic, strict conversion from ROS-shaped JSON to a ROS message, driven by the message definition installed in the environment. Every field must be present, unknown fields are rejected, and fixed array lengths and integer ranges are checked. `uint8[]` fields are carried as Base64 strings. Errors name the offending field (`angular_velocity.z: missing field`).

* **`android_bridge/android_sensor.py`**:
  Generic lifecycle node (`AndroidSensor`). On configure it checks the socket exists, reads the message type the device announces, and creates the publisher for it on `~/out`. On activate it connects and publishes every line as that type, overwriting `header.frame_id` with its parameter; on deactivate it disconnects. The device only encodes a channel while a client is connected, so an inactive node stops that work on the phone. A line that does not match the definition is fatal and shuts the node down.

* **`android_bridge/android_actuator.py`**:
  Generic lifecycle node (`AndroidActuator`). On configure it reads the service type the device announces and serves it on `~/in`. Requests are forwarded as ROS-shaped JSON, and only while active.

* **`launch/android_bridge.launch.py`**:
  Starts one node instance per top-level block in the YAML configs, configures and activates each one, and supports modular bringup via boolean launch arguments (`launch_sensors` and `launch_actuators`).

* **`config/`** *(Configuration and Layout Presets)*:
  Contains node parameter definitions and visualization configurations.

---

## Public API

### Managed Nodes

Instances started by `android_bridge.launch.py`, configured in `config/android_sensors.yaml` and `config/android_actuators.yaml`:

| Node | Type | Socket | Frame ID | Interface |
| :--- | :--- | :--- | :--- | :--- |
| `android_imu` | `sensor_msgs/msg/Imu` | `imu.sock` | `imu_link` | `/imu/data_raw` |
| `android_mag` | `sensor_msgs/msg/MagneticField` | `mag.sock` | `imu_link` | `/imu/mag` |
| `android_gps` | `sensor_msgs/msg/NavSatFix` | `gps.sock` | `gps_link` | `/gps/fix` |
| `android_battery` | `sensor_msgs/msg/BatteryState` | `battery.sock` | `battery_link` | `/battery_state` |
| `android_camera_front_0` | `sensor_msgs/msg/CompressedImage` | `camera_front_0.sock` | `camera_front_0_optical_frame` | `/camera/front_0/image_raw/compressed` |
| `android_camera_rear_0` | `sensor_msgs/msg/CompressedImage` | `camera_rear_0.sock` | `camera_rear_0_optical_frame` | `/camera/rear_0/image_raw/compressed` |
| `android_torch` | `android_interfaces/srv/SetTorch` | `torch.sock` | *N/A* | `/set_torch` |

Sockets live under `/run/androsid/`. The type is announced by the device; the interface name comes from the remappings in the launch file.

### Wire Protocol

Each socket carries newline-delimited JSON. The device writes the type first, then one message per line, shaped exactly like the ROS definition:

```
{"type":"sensor_msgs/msg/Imu"}
{"header":{"stamp":{"sec":1732150000,"nanosec":12345},"frame_id":""},"orientation":{...},...}
```

Actuator sockets announce their service type the same way, then receive one request per line (`{"data":true}`).

### Parameters (`android_sensor`)

| Parameter | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `socket_path` | `string` | *required* | UNIX socket the device streams this channel on. Configure fails if it does not exist. |
| `frame_id` | `string` | `''` | Frame ID stamped in message headers. |

### Parameters (`android_actuator`)

| Parameter | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `socket_path` | `string` | *required* | UNIX socket the device listens for commands on. Configure fails if it does not exist. |

### Adding a channel

1. Add the Kotlin `Sensor` (or `Actuator`) on the device, with its own socket, passing its ROS type and filling every field of the message.
2. Add a parameter block to the YAML config. The launch file starts one node per top-level block.
3. Add its remapping (`~/out` or `~/in`) to `REMAPPINGS` in the launch file.

---

## Build and Execution

### Building

```bash
colcon build --symlink-install --packages-select android_bridge
```

### Running

Bring up both sensor streaming and actuators by default:

```bash
ros2 launch android_bridge android_bridge.launch.py
```

Or launch them individually using conditional arguments:

```bash
ros2 launch android_bridge android_bridge.launch.py launch_actuators:=false launch_sensors:=true
```

### Lifecycle Control

Each instance is managed independently through the ROS 2 lifecycle CLI:

```bash
ros2 lifecycle set /android_camera_rear_0 deactivate

ros2 lifecycle set /android_camera_rear_0 activate
```

A single instance can also be run on its own:

```bash
ros2 run android_bridge android_sensor --ros-args \
  -r __node:=android_imu \
  -r '~/out:=imu/data_raw' \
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