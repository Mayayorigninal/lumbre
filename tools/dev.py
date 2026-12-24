"""Servidor de desarrollo: la app en http://localhost:1420 con la misma CSP que la versión instalada,
y un WebDAV de pruebas en http://localhost:1421 (usuario y contraseña: prueba / prueba), en memoria.
Con otro puerto: python tools/dev.py 1520 (el WebDAV usa el siguiente)."""
import base64, functools, hashlib, http.server, json, pathlib, sys, threading
from xml.sax.saxutils import escape

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 1420
ROOT = pathlib.Path(__file__).resolve().parent.parent
CSP = json.loads((ROOT / 'src-tauri/tauri.conf.json').read_text('utf8'))['app']['security']['csp'].replace(
    "connect-src 'self'", f"connect-src 'self' http://localhost:{PORT + 1}")


class App(http.server.SimpleHTTPRequestHandler):
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript',
                      '.mjs': 'text/javascript', '.wasm': 'application/wasm', '.woff2': 'font/woff2'}

    def end_headers(self):
        self.send_header('Content-Security-Policy', CSP)
        self.send_header('Cache-Control', 'no-store')
        super().end_headers()

    def translate_path(self, path):  # /tests/ también se sirve, pero no forma parte de la app
        if path.startswith('/tests/'):
            self.directory = str(ROOT)
        return super().translate_path(path)

    def log_message(self, *a):
        pass


FILES, DIRS = {}, {'/'}
AUTH = 'Basic ' + base64.b64encode(b'prueba:prueba').decode()


class Dav(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def reply(self, code, body=b''):
        self.send_response(code)
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Headers', '*, Authorization, Content-Type, Depth')
        self.send_header('Access-Control-Allow-Methods', 'GET, PUT, DELETE, MKCOL, PROPFIND, OPTIONS')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def handle_dav(self):
        data = self.rfile.read(int(self.headers.get('Content-Length') or 0))
        p, m = self.path, self.command
        if m == 'OPTIONS':
            return self.reply(204)
        if self.headers.get('Authorization') != AUTH:
            return self.reply(401)
        if m == 'MKCOL':
            if p in DIRS:
                return self.reply(405)
            DIRS.add(p)
            return self.reply(201)
        if m == 'PROPFIND':
            if p not in DIRS:
                return self.reply(404)
            names = [p] + [f for f in FILES if f.startswith(p) and '/' not in f[len(p):]]
            rows = ''.join(
                f'<d:response><d:href>{escape(n)}</d:href><d:propstat><d:prop>'
                + ('<d:resourcetype><d:collection/></d:resourcetype>' if n in DIRS else
                   f'<d:getetag>"{hashlib.md5(FILES[n]).hexdigest()}"</d:getetag><d:getcontentlength>{len(FILES[n])}</d:getcontentlength><d:resourcetype/>')
                + '</d:prop></d:propstat></d:response>' for n in names)
            return self.reply(207, f'<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">{rows}</d:multistatus>'.encode())
        if m == 'PUT':
            FILES[p] = data
            return self.reply(201)
        if p not in FILES:
            return self.reply(404)
        if m == 'DELETE':
            del FILES[p]
            return self.reply(204)
        return self.reply(200, FILES[p])

    do_GET = do_PUT = do_DELETE = do_MKCOL = do_PROPFIND = do_OPTIONS = handle_dav

    def log_message(self, *a):
        pass


if __name__ == '__main__':
    S = http.server.ThreadingHTTPServer
    S.request_queue_size = 128  # con 5, varios navegadores a la vez se quedan esperando
    threading.Thread(target=S(('127.0.0.1', PORT + 1), Dav).serve_forever, daemon=True).start()
    S(('127.0.0.1', PORT), functools.partial(App, directory=str(ROOT / 'app'))).serve_forever()
