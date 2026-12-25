"""Repositorio de extensiones y web de manga de mentira para las pruebas, en http://127.0.0.1:8099.
python tools/manga_repo.py <prueba.apk> <SHA-256 del certificado que la firma>
Repositorio: /index.json. Con /falso.json la firma no coincide: la app debe negarse a instalar."""
import http.server, json, pathlib, re, struct, sys, time, urllib.parse, zlib

APK, KEY = pathlib.Path(sys.argv[1]).read_bytes(), sys.argv[2].lower()
NEXT = pathlib.Path(sys.argv[1]).with_name('prueba2.apk')  # la versión siguiente, si se ha compilado
BASE = 'http://127.0.0.1:8099'
TOTAL = {'n': 3}  # capítulos de cada manga; /nuevo publica otro
MANGA = ['La espada de papel', 'Otra historia', 'Casos raros', 'Otros casos']
# «Casos raros»: capítulos con lo que da problemas en webs de verdad. /control/<cosa>/<0 o 1> enciende y apaga los fallos
ODD = {1: 'Dobles', 2: 'Falla una', 3: 'Robot', 4: 'Lento', 5: 'Larga'}
PAGES = {1: 5, 2: 4, 3: 3, 4: 12, 5: 1}
# fallos que se repiten en las apps de este tipo. 7 y 8 tienen las mismas páginas; 9, ninguna
MORE = {6: 'Cortada', 7: 'Aviso uno', 8: 'Aviso dos', 9: 'Vacío'}
PAGES |= {6: 3, 7: 1, 8: 1, 9: 0}
CONTROL = {'cortada': False, 'tortuga': False, 'caracol': False, 'falla': False, 'robot': False, 'caida': False, 'version': False, 'retirada': False, 'nulo': False, 'roto': False}  # nulo: la extensión falla al leer la ficha; roto: y también los capítulos; version: ofrece la siguiente; retirada: el repositorio ya no la tiene
ASKED = []  # páginas pedidas, para saber qué se adelanta


def halves(w=900, h=600):
    """Doble página: la mitad izquierda roja y la derecha azul."""
    row = b'\0' + bytes((200, 30, 30)) * (w // 2) + bytes((30, 30, 200)) * (w - w // 2)
    chunk = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(row * h)) + chunk(b'IEND', b'')


def png(seed, w=300, h=450):
    """Página lisa, de un color distinto para cada una."""
    c = bytes((seed * 67 % 200 + 40, seed * 131 % 200 + 40, seed * 29 % 200 + 40))
    chunk = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress((b'\0' + c * w) * h)) + chunk(b'IEND', b'')


def store(key):
    v = 2 if CONTROL['version'] else 1
    name = 'otra' if CONTROL['retirada'] else 'prueba'
    return json.dumps({'name': 'Repo de prueba', 'badgeLabel': 'PRUEBA', 'signingKey': key, 'contact': {'website': BASE, 'discord': None}, 'iconUrl': None, 'extensionListUrl': None, 'extensionList': {'extensions': [{
        'name': name.capitalize(), 'packageName': 'eu.kanade.tachiyomi.extension.es.' + name, 'resources': {'apkUrl': f'{BASE}/prueba.apk', 'iconUrl': f'{BASE}/icono.png'},
        'extensionLib': '1.6', 'versionCode': v, 'versionName': f'1.6.{v}', 'contentWarning': 'CONTENT_WARNING_SAFE',
        'sources': [{'id': 1, 'name': 'Fuente de prueba', 'language': 'es', 'homeUrl': BASE, 'mirrorUrls': [], 'message': None}]}]}})


class H(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def do_GET(self):
        p, _, args = self.path.partition('?')
        p, more = urllib.parse.unquote(p), False
        chosen = urllib.parse.parse_qs(args, keep_blank_values=True).get('f', [''])[0]
        second = p.startswith('/b/')  # «Fuente segunda»
        p = p[2:] if second else p
        line = lambda i: f'/manga/{i}|{MANGA[i]}'
        if CONTROL['caida'] and p.startswith('/manga/'):
            self.close_connection = True
            return self.connection.close()
        if m := re.fullmatch(r'/control/(\w+)/(\d)', p):
            CONTROL[m[1]] = m[2] == '1'
            body = 'ok'
        elif p == '/pedidas':
            body = '\n'.join(ASKED)
        elif m := re.fullmatch(r'/manga/2/(\d)/(\d+)\.png', p):
            c, n = int(m[1]), int(m[2])
            ASKED.append(f'{c}/{n}')
            if c == 4:
                time.sleep(20 if CONTROL['caracol'] else 8 if CONTROL['tortuga'] else 1.5)
            if c == 2 and n == 2 and CONTROL['falla']:
                return self.send_error(500)
            body = halves() if c == 1 and n == 3 else png(c * 7 + n, 300, 9000) if c == 5 else png(c * 7 + n)
        elif m := re.fullmatch(r'/manga/3/(\d)/(\d+)\.png', p):
            c, n = int(m[1]), int(m[2])
            body = b'\x89PNG\r\n\x1a\n' + b'rota' * 60 if c == 6 and n == 2 and CONTROL['cortada'] else png(77) if c in (7, 8) else png(c * 7 + n)
        elif p == '/manga/3':
            body = '\n'.join(f'{p}/{c}|{MORE[c]}' for c in sorted(MORE, reverse=True))
        elif m := re.fullmatch(r'/manga/3/(\d)', p):
            body = '\n'.join(f'{p}/{n}.png' for n in range(1, PAGES[int(m[1])] + 1))
        elif p == '/manga/2':
            body = '\n'.join(f'{p}/{c}|{ODD[c]}' for c in [5, *sorted(ODD, reverse=True)])  # el 5, repetido: hay webs que lo hacen
        elif m := re.fullmatch(r'/manga/2/(\d)', p):
            if m[1] == '3' and CONTROL['robot']:
                return self.send_error(403)
            body = '\n'.join(f'{p}/{n}.png' for n in range(1, PAGES[int(m[1])] + 1))
        elif p == '/index.json':
            body = store(KEY)
        elif p == '/falso.json':
            body = store('0' * 64)
        elif p == '/prueba.apk':
            body = NEXT.read_bytes() if CONTROL['version'] else APK
        elif p.endswith('.png'):
            body = png(sum(map(int, re.findall(r'\d+', p))) + len(p))
        elif m := re.fullmatch(r'/lista/(\d)', p):
            body, more = line(0) if m[1] == '1' else line(1) + '\n' + line(2) + '\n' + line(3), m[1] == '1'
        elif p.startswith('/busca/'):
            found = [i for i, t in enumerate(MANGA) if p[7:].lower() in t.lower()]
            if chosen not in ('', '0,0,false,,0true,0000'):  # los filtros de la extensión de prueba, si no son los de fábrica
                found = [1] if chosen == '0,1,true,Ana,1false,1200' else [0, 1, 2, 3] if chosen == '0,0,false,Autora de prueba,0true,0000' else []
            body = '\n'.join(line(i) for i in found if i == 0 or not second)
        elif p == '/nuevo':
            TOTAL['n'] += 1
            body = str(TOTAL['n'])
        elif re.fullmatch(r'/manga/\d', p):
            body = '\n'.join(f'{p}/{c}|Capítulo {c}' for c in range(TOTAL['n'] + second, 0, -1))
        elif re.fullmatch(r'/manga/\d/\d', p):
            body = '\n'.join(f'{p}/{n}.png' for n in range(1, 4))
        else:
            return self.send_error(404)
        body = body.encode() if isinstance(body, str) else body
        self.send_response(200)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('X-Mas', '1' if more else '0')
        if re.fullmatch(r'/manga/\d', p) and (CONTROL['nulo'] or CONTROL['roto']):
            self.send_header('X-Nulo', '2' if CONTROL['roto'] else '1')
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


http.server.ThreadingHTTPServer(('127.0.0.1', 8099), H).serve_forever()
