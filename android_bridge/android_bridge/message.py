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

import array
import base64
import binascii
import json
import socket

from rosidl_parser.definition import AbstractGenericString
from rosidl_parser.definition import AbstractNestedType
from rosidl_parser.definition import Array
from rosidl_parser.definition import BasicType
from rosidl_parser.definition import BOOLEAN_TYPE
from rosidl_parser.definition import BoundedSequence
from rosidl_parser.definition import BoundedString
from rosidl_parser.definition import BoundedWString
from rosidl_parser.definition import CHARACTER_TYPES
from rosidl_parser.definition import FLOATING_POINT_TYPES
from rosidl_parser.definition import INTEGER_TYPES
from rosidl_parser.definition import NamespacedType
from rosidl_parser.definition import OCTET_TYPE
from rosidl_parser.definition import UNSIGNED_INTEGER_TYPES
from rosidl_runtime_py.utilities import get_message

# Generated setters only validate with ROS_PYTHON_CHECK_FIELDS=1, so ranges are checked here
_INTEGER_BITS = {
    'int8': 8, 'uint8': 8,
    'int16': 16, 'uint16': 16, 'short': 16, 'unsigned short': 16,
    'int32': 32, 'uint32': 32, 'long': 32, 'unsigned long': 32,
    'int64': 64, 'uint64': 64, 'long long': 64, 'unsigned long long': 64,
}


class FieldMismatch(ValueError):

    def __init__(self, path, reason):
        super().__init__(f'{path or "<message>"}: {reason}')


def read_type(sock_path, timeout=2.0):
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
        sock.settimeout(timeout)
        sock.connect(sock_path)
        with sock.makefile('r', encoding='utf-8', newline='\n') as stream:
            return parse_type(stream.readline())


def parse_type(line):
    try:
        announce = json.loads(line)
    except ValueError:
        announce = None
    if (
        not isinstance(announce, dict)
        or set(announce) != {'type'}
        or not isinstance(announce['type'], str)
    ):
        raise ValueError(f'Expected a type announce, got {line.strip()[:80]!r}')
    return announce['type']


def fill(msg, data, path=''):
    if not isinstance(data, dict):
        raise FieldMismatch(path, f'expected an object, got {_name(data)}')

    fields = msg.get_fields_and_field_types()
    for key in data:
        if key not in fields:
            raise FieldMismatch(_join(path, key), 'unknown field')

    for name, slot in zip(fields, msg.SLOT_TYPES):
        here = _join(path, name)
        if name not in data:
            raise FieldMismatch(here, 'missing field')

        if isinstance(slot, NamespacedType):
            fill(getattr(msg, name), data[name], here)
            continue

        value = _value(slot, data[name], here)
        try:
            setattr(msg, name, value)
        except (AssertionError, TypeError, ValueError) as e:
            raise FieldMismatch(here, str(e)) from None

    return msg


def _value(slot, value, path):
    if isinstance(slot, BasicType):
        return _scalar(slot.typename, value, path)

    if isinstance(slot, AbstractGenericString):
        if not isinstance(value, str):
            raise FieldMismatch(path, f'expected string, got {_name(value)}')
        if isinstance(slot, (BoundedString, BoundedWString)) and len(value) > slot.maximum_size:
            raise FieldMismatch(path, f'expected at most {slot.maximum_size} characters')
        return value

    if isinstance(slot, AbstractNestedType):
        item = slot.value_type
        is_bytes = isinstance(item, BasicType) and item.typename in ('uint8', OCTET_TYPE)

        if is_bytes and isinstance(value, str):
            try:
                raw = base64.b64decode(value, validate=True)
            except binascii.Error as e:
                raise FieldMismatch(path, f'invalid base64: {e}') from None
            _check_length(slot, len(raw), path)
            if item.typename == OCTET_TYPE:
                return [bytes([b]) for b in raw]
            return raw if isinstance(slot, Array) else array.array('B', raw)

        if not isinstance(value, list):
            raise FieldMismatch(path, f'expected an array, got {_name(value)}')
        _check_length(slot, len(value), path)

        if isinstance(item, NamespacedType):
            cls = get_message('/'.join([*item.namespaces, item.name]))
            return [fill(cls(), v, f'{path}[{i}]') for i, v in enumerate(value)]
        return [_value(item, v, f'{path}[{i}]') for i, v in enumerate(value)]

    raise FieldMismatch(path, f'unsupported field type {type(slot).__name__}')


def _scalar(typename, value, path):
    is_number = isinstance(value, (int, float)) and not isinstance(value, bool)

    if typename in FLOATING_POINT_TYPES and is_number:
        return float(value)
    if typename in INTEGER_TYPES and isinstance(value, int) and not isinstance(value, bool):
        bits = _INTEGER_BITS[typename]
        low, high = (0, 2 ** bits) if typename in UNSIGNED_INTEGER_TYPES \
            else (-2 ** (bits - 1), 2 ** (bits - 1))
        if not low <= value < high:
            raise FieldMismatch(path, f'{value} out of range for {typename}')
        return value
    if typename == BOOLEAN_TYPE and isinstance(value, bool):
        return value
    if typename == OCTET_TYPE and isinstance(value, int) and 0 <= value < 256:
        return bytes([value])
    if typename in CHARACTER_TYPES and isinstance(value, str) and len(value) == 1:
        return value

    raise FieldMismatch(path, f'expected {typename}, got {_name(value)}')


def _check_length(slot, length, path):
    if isinstance(slot, Array) and length != slot.size:
        raise FieldMismatch(path, f'expected {slot.size} elements, got {length}')
    if isinstance(slot, BoundedSequence) and length > slot.maximum_size:
        raise FieldMismatch(path, f'expected at most {slot.maximum_size} elements, got {length}')


def _join(path, name):
    return f'{path}.{name}' if path else name


def _name(value):
    return 'null' if value is None else type(value).__name__
