"""Exercise two scheduled backups against a temporary, authenticated HTTPS WebDAV server."""
import base64
import gzip
from io import BytesIO
from pathlib import Path
import re
import secrets
import ssl
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread
from wsgiref.simple_server import make_server

from wsgidav.wsgidav_app import WsgiDAVApp


TEST = 'com.aninya.data.tracker.ScheduledWebDavTest'
RUNNER = 'com.aninya.data.tracker.test/androidx.test.runner.AndroidJUnitRunner'


def adb_instrument(port, *args):
    endpoint = f'tcp:{port}'
    subprocess.run(['adb', 'reverse', '--no-rebind', endpoint, endpoint], check=True)
    try:
        return subprocess.check_output(['adb', 'shell', 'am', 'instrument', '-w', *args],
                                       text=True, timeout=100)
    finally:
        subprocess.run(['adb', 'reverse', '--remove', endpoint], check=True)


def check(instrument=adb_instrument):
    with TemporaryDirectory(prefix='aninya-dav-') as tmp:
        root = Path(tmp)
        share = root / 'dav'
        share.mkdir(mode=0o700)
        key, cert = root / 'key.pem', root / 'ssl.pem'
        subprocess.run([
            'openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
            '-subj', '/CN=127.0.0.1', '-addext', 'subjectAltName=IP:127.0.0.1',
            '-keyout', key, '-out', cert,
        ], check=True, stderr=subprocess.PIPE)
        public = base64.urlsafe_b64encode(ssl.PEM_cert_to_DER_cert(cert.read_text())).decode()
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        password = secrets.token_hex(16)
        dav = WsgiDAVApp({
            'provider_mapping': {'/dav': str(share)},
            'http_authenticator': {'accept_basic': True, 'accept_digest': False, 'default_to_digest': False},
            'simple_dc': {'user_mapping': {'*': {'fixture': {'password': password}}}},
            'verbose': 0,
        })
        calls = []

        def app(env, start_response):
            env['wsgi.url_scheme'] = 'https'
            # wsgiref exposes the socket itself. Stop at Content-Length so the DAV
            # provider can read to EOF without waiting for the client to disconnect.
            length = int(env.get('CONTENT_LENGTH') or 0)
            if not 0 <= length <= 1024 * 1024:
                start_response('413 Content Too Large', [])
                return [b'']
            env['wsgi.input'] = BytesIO(env['wsgi.input'].read(length))
            calls.append((env['REQUEST_METHOD'], env['PATH_INFO']))
            return dav(env, start_response)

        with make_server('127.0.0.1', 0, app) as server:
            server.socket = tls.wrap_socket(server.socket, server_side=True)
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            port = server.server_port
            try:
                report = instrument(port, '-e', 'class', TEST, '-e', 'davPort', str(port),
                                    '-e', 'davPassword', password, '-e', 'davCertificate', public, RUNNER)
            finally:
                server.shutdown()
                thread.join()
        if not re.search(r'^OK \(1 test\)$', report, re.M):
            raise RuntimeError(report.replace(password, '[redacted]'))
        files = list(share.iterdir())
        if len(files) != 1 or not re.fullmatch(r'aninya-automatic_[a-f0-9-]+\.anibackup\.json\.gz', files[0].name):
            raise RuntimeError('Expected exactly one profile-specific automatic backup')
        path = '/dav/' + files[0].name
        if calls != [(method, path) for method in ('PUT', 'PUT', 'GET')]:
            raise RuntimeError(f'Unexpected requests: {calls}')
        payload = gzip.decompress(files[0].read_bytes())
        if not payload or password.encode() in payload:
            raise RuntimeError('Backup is empty or includes the temporary password')
        print('Two scheduled HTTPS uploads, one file, restore and credential exclusion OK')


if __name__ == '__main__':
    check()
