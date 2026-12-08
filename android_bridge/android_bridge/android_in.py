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
from rosidl_runtime_py.convert import message_to_ordereddict
from rosidl_runtime_py.utilities import get_service


class AndroidIn(AndroidNode):
    """Serves a service whose requests are forwarded to the device."""

    def __init__(self):
        super().__init__('android_in')

        self._srv = None

    def _create_interface(self, type_name):
        self._srv = self.create_service(get_service(type_name), '~/in', self._on_request)

    def _destroy_interface(self):
        if self._srv is not None:
            self.destroy_service(self._srv)
            self._srv = None

    def _on_connection(self, stream):
        stream.read()
        raise ConnectionError('Stream closed')

    def _on_request(self, request, response):
        line = (json.dumps(message_to_ordereddict(request)) + '\n').encode('utf-8')
        response.success = False

        with self._sock_lock:
            if self._sock is None:
                self.get_logger().warn(f'Cannot call "{self._srv.srv_name}": socket not connected')
                return response
            try:
                self._sock.sendall(line)
                response.success = True
            except OSError as e:
                self.get_logger().error(f'Failed to send "{self._srv.srv_name}" request: {e}')

        return response


def main(args=None):
    spin(AndroidIn, args)


if __name__ == '__main__':
    main()
