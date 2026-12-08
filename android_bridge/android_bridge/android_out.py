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

import json

from android_bridge.android_node import AndroidNode
from android_bridge.android_node import spin
from android_bridge.message import fill
from rclpy.qos import QoSPolicyKind
from rclpy.qos_overriding_options import QoSOverridingOptions
from rosidl_runtime_py.utilities import get_message


class AndroidOut(AndroidNode):
    """Publishes the device's messages on a topic."""

    def __init__(self):
        super().__init__('android_out')

        self.declare_parameter('frame_id', '')

        self._msg_type = None
        self._has_header = False
        self._frame_id = ''
        self._pub = None

    def _create_interface(self, type_name):
        self._frame_id = self.get_parameter('frame_id').value
        self._msg_type = get_message(type_name)
        self._has_header = 'header' in self._msg_type.get_fields_and_field_types()

        self._pub = self.create_lifecycle_publisher(
            self._msg_type,
            '~/out',
            10,
            qos_overriding_options=QoSOverridingOptions(
                policy_kinds=(
                    QoSPolicyKind.RELIABILITY,
                    QoSPolicyKind.DURABILITY,
                    QoSPolicyKind.HISTORY,
                    QoSPolicyKind.DEPTH,
                )
            ),
        )

    def _destroy_interface(self):
        if self._pub is not None:
            self.destroy_lifecycle_publisher(self._pub)
            self._pub = None
        self._msg_type = None

    def _on_connection(self, stream):
        while not self._stop.is_set():
            line = stream.readline()
            if not line:
                raise ConnectionError('Stream closed')
            line = line.strip()
            if not line:
                continue

            try:
                sample = json.loads(line)
            except ValueError as e:
                self.get_logger().warn(
                    f'Dropping malformed sample: {e}',
                    throttle_duration_sec=5.0,
                )
                continue

            try:
                msg = fill(self._msg_type(), sample)
            except ValueError as e:
                self._fatal(f'Message format mismatch for {self._type_name}: {e}')
                return

            if self._has_header:
                msg.header.frame_id = self._frame_id
            self._pub.publish(msg)


def main(args=None):
    spin(AndroidOut, args)


if __name__ == '__main__':
    main()
