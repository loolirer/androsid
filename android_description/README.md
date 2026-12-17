# android_description

URDF description of the Android device and the sensor frames stamped by `android_bridge`.

---

## Overview

`android_description` is a CMake package (`ament_cmake`) installing the `android` xacro macro (`urdf/android_macro.xacro`) and a generic standalone description using it (`urdf/device.urdf.xacro`). Its frames follow the bridge's FLU convention: the device held in landscape, `x` out of the back (where the rear camera looks), `y` along the long side and `z` along the short side.

`android_link` sits at the device's geometric centre, and every sensor frame is placed relative to it. Sensor positions and the device dimensions default to zero, since they vary between devices. To model yours, write a xacro that includes the macro and fills its parameters (in metres, in `android_link` axes), and pass it to the bridge launch with `description:=<path>`.

---

## Public API

### Frames

```
android_link
├── imu_link
├── gps_link
├── battery_link
├── camera_rear_0_link
│   └── camera_rear_0_optical_frame
└── camera_front_0_link
    └── camera_front_0_optical_frame
```

Camera links are `x`-forward along each lens' view; optical frames are `z`-forward, `x`-right, `y`-down (REP-103). The front camera is yawed by π from the rear.

### Usage

`android_bridge.launch.py` publishes `device.urdf.xacro` through `robot_state_publisher` by default.

To mount the device on your own robot, include the macro in your description, attach `android_link` with your own joint, and launch the bridge with `publish_description:=false`:

```xml
<xacro:include filename="$(find android_description)/urdf/android_macro.xacro"/>
<xacro:android/>

<joint name="android_joint" type="fixed">
  <parent link="base_link"/>
  <child link="android_link"/>
  <origin xyz="0.1 0 0.2" rpy="0 0 0"/>
</joint>
```

| Parameter | Default | Description |
| :--- | :--- | :--- |
| `prefix` | `''` | Prepended to every link and joint name. Update the `frame_id`s in `android_out.yaml` to match. |
| `dimensions` | `0 0 0` | Device box dimensions in `x y z`. |
| `imu_xyz`, `gps_xyz`, `battery_xyz`, `camera_rear_0_xyz`, `camera_front_0_xyz` | `0 0 0` | Position of each sensor frame. |

---

## Build and Test

### Building

```bash
colcon build --symlink-install --packages-select android_description
```

### Running Tests

Run static analysis and linter checks (`ament_lint_common`):

```bash
colcon test --packages-select android_description
colcon test-result --verbose
```

---

## License

This package is licensed under the Apache License 2.0. See the [LICENSE](LICENSE) file for details.
