"""One-use TLS connection test. No command in this program sends keyboard input."""
import datetime
import hashlib
import hmac
import ipaddress
import json
import secrets
import socket
import ssl
import tempfile
import threading
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

MAX_LINE = 1024


def certificate(directory):
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'ExcelPilot Wi-Fi test')])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - datetime.timedelta(minutes=5))
            .not_valid_after(now + datetime.timedelta(days=1)).sign(key, hashes.SHA256()))
    root = Path(directory)
    cert_path, key_path = root / 'test-cert.pem', root / 'test-key.pem'
    cert_path.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    key_path.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    fingerprint = cert.fingerprint(hashes.SHA256()).hex().upper()
    return str(cert_path), str(key_path), fingerprint


def read_line(conn):
    data = bytearray()
    while len(data) < MAX_LINE:
        part = conn.recv(1)
        if not part:
            raise ValueError('Connection closed')
        if part == b'\n':
            return bytes(data)
        data.extend(part)
    raise ValueError('Message too large')


class ConnectionTest:
    """One connection and one authentication attempt, then close permanently."""
    def __init__(self, port=0):
        self.temp = tempfile.TemporaryDirectory(prefix='excelpilot-test-')
        cert, key, self.fingerprint = certificate(self.temp.name)
        self.code = secrets.token_hex(16).upper()
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.context.minimum_version = ssl.TLSVersion.TLSv1_2
        self.context.load_cert_chain(cert, key)
        self.listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.listener.bind(('0.0.0.0', port))
        self.listener.listen(1)
        self.listener.settimeout(120)
        self.port = self.listener.getsockname()[1]
        self.stopped = threading.Event()
        self.current = None

    def close(self):
        self.stopped.set()
        for sock in (self.current, self.listener):
            if sock is not None:
                try: sock.shutdown(socket.SHUT_RDWR)
                except OSError: pass
                try: sock.close()
                except OSError: pass

    def run(self):
        try:
            raw, address = self.listener.accept()
            self.current = raw
            if not ipaddress.ip_address(address[0]).is_private:
                raise ValueError('Only local-network clients are accepted')
            raw.settimeout(10)
            with self.context.wrap_socket(raw, server_side=True) as conn:
                self.current = conn
                obj = json.loads(read_line(conn).decode('utf-8'))
                if not isinstance(obj, dict) or set(obj) != {'type', 'code'} or obj.get('type') != 'test' or not isinstance(obj.get('code'), str):
                    raise ValueError('Invalid request')
                if not hmac.compare_digest(obj['code'], self.code):
                    raise ValueError('Pairing code did not match')
                conn.sendall(b'{"status":"ok","mode":"test-only"}\n')
                return 'Secure connection test succeeded. No typing was performed.'
        except (OSError, ValueError, ssl.SSLError, json.JSONDecodeError):
            return 'Connection test stopped or failed. Generate a new code and check both devices.'
        finally:
            self.close()
            self.temp.cleanup()
