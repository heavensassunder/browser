"""Bounded, authenticated command validation for the planned Wi-Fi companion.

This module intentionally does not open sockets or send input. A network connection
must first be encrypted and authenticated; an untrusted caller cannot use this as
an authorization boundary on its own.
"""
import json

MAX_MESSAGE_BYTES = 4096
MAX_ACTIONS = 1_000_000
KEYS = frozenset(('TAB', 'ENTER', 'LEFT', 'RIGHT', 'UP', 'DOWN', 'BACKSPACE'))


class ProtocolError(ValueError):
    pass


class ActionStream:
    """Accept strictly numbered text/key actions. Fail permanently on any error."""
    def __init__(self):
        self.next_sequence = 1
        self.failed = False

    def decode(self, data):
        if self.failed:
            raise ProtocolError('Stream is closed')
        try:
            if not isinstance(data, bytes) or not data or len(data) > MAX_MESSAGE_BYTES:
                raise ProtocolError('Invalid message size')
            obj = json.loads(data.decode('utf-8'), object_pairs_hook=_unique_object)
            if not isinstance(obj, dict) or set(obj) != {'seq', 'type', 'value'}:
                raise ProtocolError('Invalid command fields')
            seq = obj['seq']
            if type(seq) is not int or seq != self.next_sequence or seq > MAX_ACTIONS:
                raise ProtocolError('Invalid sequence')
            kind, value = obj['type'], obj['value']
            if kind == 'text':
                # One Unicode code point, no surrogate or control characters.
                if not isinstance(value, str) or len(value) != 1 or ord(value) < 32 or 0x7f <= ord(value) <= 0x9f or 0xd800 <= ord(value) <= 0xdfff:
                    raise ProtocolError('Invalid text action')
            elif kind == 'key':
                if not isinstance(value, str) or value not in KEYS:
                    raise ProtocolError('Invalid key action')
            else:
                raise ProtocolError('Invalid action type')
            self.next_sequence += 1
            return kind, value
        except (ValueError, UnicodeError, TypeError) as exc:
            self.failed = True
            raise ProtocolError('Invalid command; stream stopped') from exc


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ProtocolError('Duplicate field')
        result[key] = value
    return result
