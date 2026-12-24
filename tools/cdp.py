"""Cliente mínimo del protocolo de DevTools, para manejar un navegador o un WebView desde las pruebas."""
import base64, json, os, re, socket, struct, time, urllib.request

PRE = "const w=ms=>new Promise(r=>setTimeout(r,ms)),$=s=>document.querySelector(s),$$=s=>[...document.querySelectorAll(s)];const db=await import('/js/db.js');const until=async(f,t=30000)=>{for(const e=Date.now()+t;Date.now()<e;await w(200)){const r=await f();if(r)return r}return null};const press=t=>[...$$('button')].findLast(b=>b.textContent.trim().startsWith(t))?.click();"


class Cdp:
    def __init__(self, port, match, tries=60, before=lambda: True):
        """`match` identifica la página por su dirección; `before` prepara cada intento y dice si vale la pena."""
        for _ in range(tries):
            time.sleep(1)
            if not before():
                continue
            try:
                t = [x for x in json.load(urllib.request.urlopen(f'http://127.0.0.1:{port}/json', timeout=5)) if x['type'] == 'page' and match in x['url']][0]
                break
            except Exception:
                pass
        else:
            raise RuntimeError('la app no arranca')
        self.s = socket.create_connection(('127.0.0.1', port))
        self.s.settimeout(90)
        path = re.sub(r'^ws://[^/]+', '', t['webSocketDebuggerUrl'])
        self.s.sendall(f'GET {path} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n'.encode())
        self.f, self.n = self.s.makefile('rb'), 0
        while self.f.readline() not in (b'\r\n', b''):
            pass

    def call(self, method, **params):
        self.n += 1
        d = json.dumps({'id': self.n, 'method': method, 'params': params}).encode()
        m, size = os.urandom(4), len(d)
        head = bytes([0x80 | size]) if size < 126 else b'\xfe' + struct.pack('>H', size)
        self.s.sendall(b'\x81' + head + m + bytes(c ^ m[k % 4] for k, c in enumerate(d)))
        buf = b''
        while True:
            h = self.f.read(2)
            if len(h) < 2:
                raise EOFError('la app cortó la conexión')
            n = h[1] & 127
            n = struct.unpack('>H', self.f.read(2))[0] if n == 126 else struct.unpack('>Q', self.f.read(8))[0] if n == 127 else n
            buf += self.f.read(n)
            if not h[0] & 128:
                continue
            r, buf = json.loads(buf), b''
            if r.get('id') == self.n:
                return r['result']

    def run(self, code, pre=PRE):
        """Ejecuta `code` como cuerpo de una función asíncrona de la página y devuelve su resultado."""
        for _ in range(20):
            r = self.call('Runtime.evaluate', expression='(async()=>{' + pre + code + '\n})()', awaitPromise=True, returnByValue=True)
            if 'exceptionDetails' not in r:
                return r['result'].get('value')
            error = str(r['exceptionDetails'].get('exception', {}).get('description', r))
            if 'Failed to resolve module specifier' not in error:
                break
            time.sleep(0.5)  # la página aún no ha cargado: esto falla en la primera línea, así que se puede repetir
        raise RuntimeError(error)
