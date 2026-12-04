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
import os
import socket
import stat
import threading

from android_bridge.message import fill
from android_bridge.message import parse_type
from android_bridge.message import read_type
import rclpy
from rclpy.lifecycle import Node as LifecycleNode
from rclpy.lifecycle import TransitionCallbackReturn
from rclpy.qos import QoSPolicyKind
from rclpy.qos_overriding_options import QoSOverridingOptions
from rosidl_runtime_py.utilities import get_message


class AndroidSensor(LifecycleNode):

    def __init__(self):
        super().__init__('android_sensor')

        self.declare_parameter('socket_path', '')
        self.declare_parameter('frame_id', '')

        self._type_name = None
        self._msg_type = None
        self._has_header = False
        self._frame_id = ''
        self._pub = None

        self._stop = threading.Event()
        self._thread = None

        self._sock = None
        self._sock_address = None
        self._sock_lock = threading.Lock()

    def on_configure(self, state):
        self._sock_address = self.get_parameter('socket_path').value
        self._frame_id = self.get_parameter('frame_id').value

        if not self._sock_address:
            self.get_logger().error('Parameter "socket_path" is required')
            return TransitionCallbackReturn.FAILURE

        try:
            is_socket = stat.S_ISSOCK(os.stat(self._sock_address).st_mode)
        except OSError:
            is_socket = False
        if not is_socket:
            self.get_logger().error(f'Socket "{self._sock_address}" not found')
            return TransitionCallbackReturn.FAILURE

        try:
            self._type_name = read_type(self._sock_address)
        except (OSError, ValueError) as e:
            self.get_logger().error(f'Could not read the message type from the device: {e}')
            return TransitionCallbackReturn.FAILURE

        try:
            self._msg_type = get_message(self._type_name)
        except (ValueError, ImportError, AttributeError) as e:
            self.get_logger().error(f'"{self._type_name}" is not a ROS message type: {e}')
            return TransitionCallbackReturn.FAILURE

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

        return TransitionCallbackReturn.SUCCESS

    def on_activate(self, state):
        ret = super().on_activate(state)
        if ret != TransitionCallbackReturn.SUCCESS:
            return ret

        self._stop.clear()
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

        return TransitionCallbackReturn.SUCCESS

    def on_deactivate(self, state):
        self._stop_streaming()
        return super().on_deactivate(state)

    def on_cleanup(self, state):
        self._destroy_resources()
        return TransitionCallbackReturn.SUCCESS

    def on_shutdown(self, state):
        self._stop_streaming()
        self._destroy_resources()
        return TransitionCallbackReturn.SUCCESS

    def destroy_node(self):
        self._stop_streaming()
        self._destroy_resources()
        return super().destroy_node()

    def _stop_streaming(self):
        with self._sock_lock:
            self._stop.set()
            sock, self._sock = self._sock, None

        if sock is not None:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError as e:
                self.get_logger().debug(f'Could not shutdown socket: {e}')

        if self._thread is not None:
            self._thread.join()
            self._thread = None

    def _destroy_resources(self):
        if self._pub is not None:
            self.destroy_lifecycle_publisher(self._pub)
            self._pub = None
        self._type_name = None
        self._msg_type = None

    def _run(self):
        while not self._stop.is_set() and rclpy.ok():
            sock = None
            try:
                sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
                sock.connect(self._sock_address)
                with self._sock_lock:
                    if self._stop.is_set():
                        break
                    self._sock = sock
                self.get_logger().info('Bridge connected!')
                self._consume(sock)

            except OSError as e:
                if self._stop.is_set():
                    break
                self.get_logger().warn(
                    f'Socket error: {e}; retrying...', throttle_duration_sec=5.0
                )
                self._stop.wait(1.0)

            finally:
                with self._sock_lock:
                    if self._sock is sock:
                        self._sock = None
                if sock is not None:
                    sock.close()

    def _consume(self, sock):
        stream = sock.makefile('r', encoding='utf-8', newline='\n')

        line = stream.readline()
        if not line:
            raise ConnectionError('Stream closed')
        try:
            announced = parse_type(line)
        except ValueError as e:
            self._fatal(str(e))
            return
        if announced != self._type_name:
            self._fatal(
                f'Device announces "{announced}" but the node was configured '
                f'for "{self._type_name}"'
            )
            return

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

    def _fatal(self, reason):
        self.get_logger().fatal(reason)
        self._stop.set()
        self.executor.create_task(self.trigger_shutdown)


def main(args=None):
    rclpy.init(args=args)
    node = AndroidSensor()
    try:
        rclpy.spin(node)
    except KeyboardInterrupt:
        pass
    finally:
        node.destroy_node()
        if rclpy.ok():
            rclpy.shutdown()


if __name__ == '__main__':
    main()
