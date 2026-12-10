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

import socket
import threading

from android_bridge.message import read_type
import rclpy
from rclpy.impl.implementation_singleton import rclpy_implementation as _rclpy
from rclpy.lifecycle import Node as LifecycleNode
from rclpy.lifecycle import TransitionCallbackReturn


class AndroidNode(LifecycleNode):

    def __init__(self, node_name):
        super().__init__(node_name)

        self.declare_parameter('socket_path', '')

        self._type_name = None

        self._stop = threading.Event()
        self._thread = None

        self._sock = None
        self._sock_address = None
        self._sock_lock = threading.Lock()

    def on_configure(self, state):
        self._sock_address = self.get_parameter('socket_path').value

        if not self._sock_address:
            self.get_logger().error('Parameter "socket_path" is required')
            return TransitionCallbackReturn.FAILURE

        try:
            self._type_name = read_type(self._sock_address)
        except (OSError, ValueError) as e:
            self.get_logger().error(f'Could not read the device type: {e}')
            return TransitionCallbackReturn.FAILURE

        try:
            self._create_interface(self._type_name)
        except (ValueError, ImportError, AttributeError) as e:
            self.get_logger().error(f'Unsupported type "{self._type_name}": {e}')
            self._type_name = None
            return TransitionCallbackReturn.FAILURE

        return TransitionCallbackReturn.SUCCESS

    def on_activate(self, state):
        sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            sock.connect(self._sock_address)
        except OSError as e:
            sock.close()
            self.get_logger().error(f'Could not connect to the device: {e}')
            return TransitionCallbackReturn.FAILURE

        ret = super().on_activate(state)
        if ret != TransitionCallbackReturn.SUCCESS:
            sock.close()
            return ret

        self._stop.clear()
        self._sock = sock
        self._thread = threading.Thread(target=self._run, args=(sock,), daemon=True)
        self._thread.start()

        self.get_logger().info('Bridge connected!')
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
        self._destroy_interface()
        self._type_name = None

    def _run(self, sock):
        try:
            with sock.makefile('r', encoding='utf-8', newline='\n') as stream:
                self._on_connection(stream)
        except Exception as e:
            if not self._stop.is_set():
                self.get_logger().error(f'Connection to the device lost: {e}')
        finally:
            with self._sock_lock:
                lost = not self._stop.is_set()
                if self._sock is sock:
                    self._sock = None
            sock.close()

        if lost:
            self.executor.create_task(self._deactivate_on_loss)

    def _deactivate_on_loss(self):
        try:
            self.trigger_deactivate()
        except _rclpy.RCLError:
            pass

    def _fatal(self, reason):
        self.get_logger().fatal(reason)
        self._stop.set()
        self.executor.create_task(self.trigger_shutdown)


def spin(node_cls, args=None):
    rclpy.init(args=args)
    node = node_cls()
    try:
        rclpy.spin(node)
    except KeyboardInterrupt:
        pass
    finally:
        node.destroy_node()
        if rclpy.ok():
            rclpy.shutdown()
