import hashlib
import json
import pathlib
import socket
import ssl
import sys
import threading
import unittest
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from wifi_test import ConnectionTest, read_line


class ConnectionTests(unittest.TestCase):
    def setUp(self):
        self.test = ConnectionTest()
        self.result = []
        self.thread = threading.Thread(target=lambda: self.result.append(self.test.run()))
        self.thread.start()

    def tearDown(self):
        self.test.close()
        self.thread.join(3)
        self.assertFalse(self.thread.is_alive())

    def connect(self):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        raw = socket.create_connection(('127.0.0.1', self.test.port), timeout=3)
        conn = context.wrap_socket(raw, server_hostname='test')
        conn.settimeout(3)
        fingerprint = hashlib.sha256(conn.getpeercert(binary_form=True)).hexdigest().upper()
        self.assertEqual(fingerprint, self.test.fingerprint)
        return conn

    def test_authenticated_test_only_reply(self):
        with self.connect() as conn:
            conn.sendall((json.dumps({'type': 'test', 'code': self.test.code}) + '\n').encode())
            self.assertEqual(json.loads(read_line(conn)), {'status': 'ok', 'mode': 'test-only'})
        self.thread.join(3)
        self.assertIn('succeeded', self.result[0])

    def test_wrong_code_closes_without_success(self):
        with self.connect() as conn:
            conn.sendall((json.dumps({'type': 'test', 'code': '0' * 32}) + '\n').encode())
            self.assertEqual(conn.recv(1024), b'')
        self.thread.join(3)
        self.assertIn('failed', self.result[0])

    def test_key_command_never_accepted(self):
        with self.connect() as conn:
            conn.sendall((json.dumps({'type': 'key', 'code': self.test.code, 'value': 'ENTER'}) + '\n').encode())
            self.assertEqual(conn.recv(1024), b'')
        self.thread.join(3)
        self.assertIn('failed', self.result[0])

    def test_malformed_and_oversized_message_fails(self):
        with self.connect() as conn:
            conn.sendall(b'x' * 1100 + b'\n')
            try:
                self.assertEqual(conn.recv(1024), b'')
            except (ConnectionResetError, ssl.SSLError):
                pass
        self.thread.join(3)
        self.assertIn('failed', self.result[0])

if __name__ == '__main__': unittest.main()
