import json
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from protocol import ActionStream, ProtocolError, MAX_MESSAGE_BYTES


def msg(seq, kind, value):
    return json.dumps({'seq': seq, 'type': kind, 'value': value}).encode()


class ActionStreamTests(unittest.TestCase):
    def test_order_and_unicode(self):
        stream = ActionStream()
        self.assertEqual(stream.decode(msg(1, 'text', '😀')), ('text', '😀'))
        self.assertEqual(stream.decode(msg(2, 'key', 'ENTER')), ('key', 'ENTER'))
        self.assertEqual(stream.decode(msg(3, 'key', 'LEFT')), ('key', 'LEFT'))

    def test_replay_and_gap_fail_closed(self):
        for bad in [0, 2, True, '1']:
            stream = ActionStream()
            with self.assertRaises(ProtocolError): stream.decode(msg(bad, 'key', 'TAB'))
            with self.assertRaises(ProtocolError): stream.decode(msg(1, 'key', 'TAB'))

    def test_malformed_actions_fail_closed(self):
        for payload in [b'', b'x' * (MAX_MESSAGE_BYTES + 1), b'\xff', b'{}',
                        b'{"seq":1,"seq":1,"type":"key","value":"TAB"}',
                        msg(1, 'text', '\n'), msg(1, 'text', 'ab'), msg(1, 'text', '\ud800'),
                        msg(1, 'key', 'CTRL'), msg(1, 'execute', 'abc')]:
            stream = ActionStream()
            with self.assertRaises(ProtocolError): stream.decode(payload)
            self.assertTrue(stream.failed)


if __name__ == '__main__':
    unittest.main()
