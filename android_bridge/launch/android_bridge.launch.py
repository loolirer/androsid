# Copyright 2026 Lorenzo Oliveira
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import os

from ament_index_python.packages import get_package_share_directory
from launch import LaunchDescription
from launch.actions import DeclareLaunchArgument
from launch.conditions import IfCondition
from launch.substitutions import Command
from launch.substitutions import LaunchConfiguration
from launch_ros.actions import LifecycleNode
from launch_ros.actions import LifecycleTransition
from launch_ros.actions import Node
from launch_ros.parameter_descriptions import ParameterValue
from lifecycle_msgs.msg import Transition
import yaml

NODES = {
    'android_imu': {
        'remappings': [('~/out', 'imu/data_raw')],
        'activate': True,
    },
    'android_mag': {
        'remappings': [('~/out', 'imu/mag')],
        'activate': True,
    },
    'android_gps': {
        'remappings': [('~/out', 'gps/fix')],
        'activate': True,
    },
    'android_battery': {
        'remappings': [('~/out', 'battery_state')],
        'activate': True,
    },
    'android_camera_front_0': {
        'remappings': [('~/out', 'camera/front_0/image_raw/compressed')],
        'activate': False,
    },
    'android_camera_rear_0': {
        'remappings': [('~/out', 'camera/rear_0/image_raw/compressed')],
        'activate': True,
    },
}


def _instances(executable, params_file):
    with open(params_file) as f:
        names = [key.lstrip('/') for key in yaml.safe_load(f)]

    for name in names:
        options = dict(NODES.get(name, {}))
        transitions = [Transition.TRANSITION_CONFIGURE]
        if options.pop('activate', False):
            transitions.append(Transition.TRANSITION_ACTIVATE)

        yield LifecycleNode(
            package='android_bridge',
            executable=executable,
            exec_name=name,
            name=name,
            namespace='',
            parameters=[params_file],
            **options,
        )
        yield LifecycleTransition(
            lifecycle_node_names=[f'/{name}'],
            transition_ids=transitions,
        )


def generate_launch_description():
    config_dir = os.path.join(get_package_share_directory('android_bridge'), 'config')
    urdf = os.path.join(
        get_package_share_directory('android_description'), 'urdf', 'device.urdf.xacro'
    )
    description = ParameterValue(
        Command(['xacro ', LaunchConfiguration('description')]), value_type=str
    )

    return LaunchDescription(
        [
            DeclareLaunchArgument(
                'publish_description',
                default_value='true',
                description='Publish the device description TF tree.',
            ),
            DeclareLaunchArgument(
                'description',
                default_value=urdf,
                description='Path to the device description xacro.',
            ),
            Node(
                package='robot_state_publisher',
                executable='robot_state_publisher',
                parameters=[{'robot_description': description}],
                condition=IfCondition(LaunchConfiguration('publish_description')),
            ),
            *_instances('android_out', os.path.join(config_dir, 'android_out.yaml')),
        ]
    )
