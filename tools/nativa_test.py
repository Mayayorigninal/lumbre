"""Prueba la app nativa instalándola encima de la 0.3 en un emulador, y compara lo que gasta cada una.
python tools/nativa_test.py <0.3 con devtools.apk> <nativa.apk> <carpeta de capturas> <parte>. Borra los datos de Lumbre: no usar con un teléfono personal."""
import hashlib, json, os, pathlib, re, sqlite3, subprocess, sys, time, traceback, urllib.request
from cdp import Cdp

OLD, NEW, OUT, PART = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3]), sys.argv[4]
OUT.mkdir(parents=True, exist_ok=True)
PKG, SAMPLES = 'io.github.mayayorigninal.lumbre', pathlib.Path(__file__).resolve().parent.parent / 'tests/samples'
# TABLETA=1: en un aparato de verdad, con «Lumbre (prueba)» (`:app:assembleDebug`), que se instala al lado de la buena. No toca la buena, ni guarda
# nada en el almacenamiento, ni cambia más ajustes que el giro y la red, que deja como estaban. Solo las partes enlinea, extensiones, fichas y comunes.
TAB = bool(os.environ.get('TABLETA'))
PKG += '.prueba' if TAB else ''
DATA = f'/data/data/{PKG}'
KX = KY = 1  # las pruebas piensan en una pantalla de 1080 × 2400
results, numbers = [], {}


def adb(*a, check=True, timeout=180):
    r = subprocess.run(['adb', *a], capture_output=True, text=True, errors='replace', timeout=timeout)
    if check and r.returncode:
        raise RuntimeError(f'adb {a}: {r.stdout}{r.stderr}')
    return r.stdout.strip()


def sh(c, **k):
    if TAB:
        c = c.replace(f'{PKG}/.MainActivity', f'{PKG}/io.github.mayayorigninal.lumbre.MainActivity')
        if DATA in c and 'am start' not in c:
            c = f"run-as {PKG} sh -c '{c}'"
        c = re.sub(r'input tap (\d+) (\d+)', lambda m: f'input tap {int(m[1]) * KX:.0f} {int(m[2]) * KY:.0f}', c)
        c = re.sub(r'input swipe (\d+) (\d+) (\d+) (\d+)', lambda m: f'input swipe {int(m[1]) * KX:.0f} {int(m[2]) * KY:.0f} {int(m[3]) * KX:.0f} {int(m[4]) * KY:.0f}', c)
    return adb('shell', c, **k)


def ok(cond, what, detail=''):
    results.append(bool(cond))
    print('OK  ' if cond else 'MAL ', what, '' if cond else detail, flush=True)
    return bool(cond)


def shot(name):
    (OUT / f'{name}.png').write_bytes(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)


# ---- Pantalla de la app nativa, por el árbol de accesibilidad ----

def screen():
    """[(texto o descripción, x, y)] de lo que se ve."""
    dump = '/data/local/tmp/u.xml' if TAB else '/sdcard/u.xml'
    sh(f'rm -f {dump}; uiautomator dump {dump}', check=False)
    out = []
    for n in re.findall(r'<node [^>]*>', sh(f'cat {dump}', check=False)):
        g = lambda k: (re.search(rf' {k}="([^"]*)"', n) or [0, ''])[1].replace('&amp;', '&').replace('&quot;', '"').replace('&#10;', '\n')
        b = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', n)
        for t in {g('text'), g('content-desc')} - {''}:
            x0, y0, x1, y1 = map(int, b.groups())
            out.append((t, round((x0 + x1) / 2 / KX), round((y0 + y1) / 2 / KY)))
    if any("isn't responding" in t for t, *_ in out) and not any('Lumbre' in t for t, *_ in out):  # el emulador, no la app
        x, y = next((x, y) for t, x, y in out if t == 'Wait')
        sh(f'input tap {x} {y}')
        time.sleep(2)
        return screen()
    return out


def see(text, wait=20, exact=False):
    """Espera a que se vea un texto y devuelve su sitio."""
    end = time.time() + wait
    while True:
        for t, x, y in screen():
            if t == text if exact else text in t:
                return x, y
        if time.time() > end:
            return None
        time.sleep(.5)


def tap(text, wait=20, exact=False):
    at = see(text, wait, exact)
    if not at:
        raise RuntimeError(f'no se ve «{text}»: {[t for t, *_ in screen()][:40]}')
    sh(f'input tap {at[0]} {at[1]}')
    time.sleep(1.2)


def last(text):
    """Toca el último de los que dicen lo mismo: el botón de un aviso está por encima del título de detrás."""
    at = [(x, y) for t, x, y in screen() if t == text]
    if not at:
        raise RuntimeError(f'no se ve «{text}»: {[t for t, *_ in screen()][:40]}')
    sh(f'input tap {at[-1][0]} {at[-1][1]}')
    time.sleep(1.2)


def back():
    sh('input keyevent 4')
    time.sleep(1.2)


def calm():
    """Quita el aviso de libros nuevos, que sale al arrancar."""
    if see('Los que desmarques', 3):
        tap('Cerrar', exact=True)


def opened(since):
    """Espera a que el último libro se vea. Devuelve lo que tardó según la app, o None."""
    def look():
        l = [x for x in sh("logcat -d -v brief -s Lumbre:I | grep -E 'abierto|leído|motor|vista'", check=False).splitlines()][since:]
        return l if any('abierto' in x for x in l) else None
    l = until(look, 40)
    return ' · '.join(re.sub(r'^.*?: ', '', x) for x in l) if l else None


def logged():
    return len(sh("logcat -d -v brief -s Lumbre:I | grep -E 'abierto|leído|motor|vista'", check=False).splitlines())


def section(name):
    calm()
    for _ in range(5):  # desde una ficha o el lector, primero se sale
        if see('Menú', 2, True): break
        back()
    tap('Menú', exact=True)
    for way in (0, 1, 1, -1, -1):  # el menú no cabe entero
        if way:
            sh(f'input swipe 300 {1700 if way > 0 else 700} 300 {500 if way > 0 else 1900} 300'); time.sleep(1)
        at = [(x, y) for t, x, y in screen() if t == name and y > 160]  # arriba está el título de la sección abierta
        if at: break
    if not at: raise RuntimeError(f'no está la sección «{name}»: {[t for t, *_ in screen()][:40]}')
    sh(f'input tap {at[0][0]} {at[0][1]}'); time.sleep(1.2)


def data():
    """Copia de la base de datos de la app."""
    for f in ('lumbre.db', 'lumbre.db-wal'):
        (OUT.parent / f).unlink(missing_ok=True)
        if TAB:
            b = subprocess.run(['adb', 'exec-out', 'run-as', PKG, 'cat', f'databases/{f}'], capture_output=True, timeout=60).stdout
            if b[:3] != b'cat':
                (OUT.parent / f).write_bytes(b)
        else:
            adb('pull', f'{DATA}/databases/{f}', str(OUT.parent / f), check=False)
    return sqlite3.connect(OUT.parent / 'lumbre.db')


def rec(table, where=lambda r: True):
    c = data()
    out = [r for r in (json.loads(x) for (x,) in c.execute('SELECT json FROM rec WHERE t = ? AND del = 0', (table,))) if where(r)]
    c.close()
    return out


def profile(what, seconds, act):
    """En qué se va el procesador mientras pasa algo: por hilos y por funciones (con los nombres de mapa-r8)."""
    rec = subprocess.Popen(['adb', 'shell', f'simpleperf record -a -e cpu-clock -f 1000 --duration {seconds} -o /data/local/tmp/p.data'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1)
    act()
    rec.wait(timeout=90)
    pid = sh(f'pidof {PKG}', check=False).split()[0]
    print(f'PERFIL {what}: procesos', flush=True)
    print(sh('simpleperf report -i /data/local/tmp/p.data --sort comm --percent-limit 1.5 | tail -n +5 | head -14', check=False))
    print(f'PERFIL {what}: hilos de Lumbre')
    print(sh(f'simpleperf report -i /data/local/tmp/p.data --pids {pid} --sort comm,dso --percent-limit 1 | tail -n +5 | head -30', check=False))
    print(f'PERFIL {what}: funciones')
    print(sh(f'simpleperf report -i /data/local/tmp/p.data --pids {pid} --sort comm,symbol --percent-limit .6 | tail -n +5 | head -60', check=False))


def profiles():
    sh('wm size 720x1520; wm density 280')
    sh(f'cmd package compile -m speed -f {PKG}', check=False)
    for _ in range(2):
        sh(f'am force-stop {PKG}')
        quiet()
        profile('arranque', 6, lambda: sh(f'am start -W -n {PKG}/.MainActivity'))
    print('     arranque por partes:', ' · '.join(re.sub(r'^.*arranque: ', '', x) for x in sh('logcat -d -v brief -s Lumbre:I | grep arranque: | tail -6', check=False).splitlines()))
    section('Libros')
    quiet()

    def slide():
        for _ in range(4):
            sh('input swipe 350 1200 350 400 250')
            time.sleep(.3)
        for _ in range(4):
            sh('input swipe 350 400 350 1200 250')
            time.sleep(.3)
    slide()
    profile('deslizar', 9, slide)


def until(f, wait=30):
    end = time.time() + wait
    while time.time() < end:
        r = f()
        if r:
            return r
        time.sleep(1)
    return None


# ---- Medidas ----

def pids():
    return [int(l.split()[1]) for l in sh('ps -A').splitlines() if PKG in l or 'webview' in l and 'sandboxed' in l or 'WebViewBrowser' in l and 'sandboxed' in l]


def cpu():
    """Tiempo de procesador gastado hasta ahora, en centésimas de segundo."""
    n = 0
    for p in pids():
        s = sh(f'cat /proc/{p}/stat', check=False).rsplit(') ', 1)
        if len(s) == 2:
            f = s[1].split()
            n += int(f[11]) + int(f[12])
    return n


def memory():
    """Memoria propia en MB, sumando los procesos del WebView."""
    n = 0
    for p in pids():
        m = re.search(r'TOTAL(?: PSS:)?\s+(\d+)', sh(f'dumpsys meminfo {p}', check=False))
        n += int(m[1]) if m else 0
    return round(n / 1024)


def quiet(limit=60):
    """Espera a que el emulador deje de trabajar por su cuenta; si no, se mediría a los servicios de Google."""
    end = time.time() + limit
    while time.time() < end:
        a = [int(x) for x in until(lambda: sh('head -1 /proc/stat', check=False), 20).split()[1:9]]
        time.sleep(4)
        b = [int(x) for x in until(lambda: sh('head -1 /proc/stat', check=False), 20).split()[1:9]]
        d = [y - x for x, y in zip(a, b)]
        if d[3] + d[4] > .85 * sum(d):
            return True
    print('     el emulador no se queda tranquilo', d)


def measure(name, activity):
    sh('cmd statusbar collapse', check=False)  # si la 0.3 se cerró, los deslizamientos fueron a la pantalla de inicio
    sh('wm size 720x1520; wm density 280')  # sin tarjeta gráfica, a tamaño completo solo se mediría el emulador
    sh(f'cmd package compile -m speed -f {PKG}', check=False)  # como queda tras la primera noche cargando
    quiet()
    starts = []
    for i in range(6):
        sh(f'am force-stop {PKG}')
        time.sleep(3)
        m = re.search(r'TotalTime: (\d+)', sh(f'am start -W -n {PKG}/{activity}', check=False))
        starts += [int(m[1])] if m and i else []  # el primero calienta
        time.sleep(3)
    time.sleep(8)
    quiet()
    sh(f'dumpsys gfxinfo {PKG} reset', check=False)
    a = cpu()
    time.sleep(20)
    idle = cpu() - a
    mem = memory()
    if name == 'nativa':
        print('     arranque por partes:', ' · '.join(re.sub(r'^.*arranque: ', '', x) for x in sh('logcat -d -v brief -s Lumbre:I | grep arranque: | tail -6', check=False).splitlines()))
        section('Libros')
        sh(f'dumpsys gfxinfo {PKG} reset', check=False)
    a, before = cpu(), pids()
    for _ in range(5):
        sh('input swipe 350 1200 350 400 250')
        time.sleep(.4)
        sh('input swipe 350 400 350 1200 250')
        time.sleep(.4)
    after = cpu()
    time.sleep(2)  # si se está cerrando, tarda un momento en desaparecer
    numbers[name] = {'arranque (ms)': sorted(starts)[len(starts) // 2], 'memoria (MB)': mem, 'CPU en reposo 20 s (cs)': idle, 'CPU al deslizar (cs)': after - a if pids() == before else 'se cerró'}
    print('MEDIDA', name, json.dumps(numbers[name], ensure_ascii=False), flush=True)
    shot(f'medida-{name}')
    print('MEDIDA fluidez', name, re.findall(r'(Total frames rendered|Janky frames|95th percentile|50th percentile|90th gpu percentile): ([^\n]+)', sh(f'dumpsys gfxinfo {PKG}', check=False))[:5])
    sh('wm size reset; wm density reset')
    time.sleep(3)


# ---- Motor web frente a CREngine ----

LX = 'io.gitlab.coolreader_ng.lxreader.fdroid'


def novel(path, chapters=40):
    """Una novela de tamaño corriente: unas 90.000 palabras."""
    import random, zipfile
    r = random.Random(7)
    words = 'en un lugar de la mancha cuyo nombre no quiero acordarme había mucho tiempo que vivía hidalgo los lanza astillero adarga antigua rocín flaco galgo corredor noche camino señor caballero aventura castillo ventero escudero batalla molinos viento verdad razón fortuna'.split()
    say = lambda: (' '.join(r.choice(words) for _ in range(r.randint(8, 22)))).capitalize() + '. '
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
        z.writestr('META-INF/container.xml', '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        n = range(1, chapters + 1)
        z.writestr('c.opf', '<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Novela</dc:title><dc:language>es</dc:language><dc:identifier id="i">novela-1</dc:identifier></metadata><manifest><item id="t" href="t.ncx" media-type="application/x-dtbncx+xml"/>' + ''.join(f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in n) + '</manifest><spine toc="t">' + ''.join(f'<itemref idref="c{i}"/>' for i in n) + '</spine></package>')
        z.writestr('t.ncx', '<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>Novela</text></docTitle><navMap>' + ''.join(f'<navPoint id="n{i}" playOrder="{i}"><navLabel><text>Capítulo {i}</text></navLabel><content src="c{i}.xhtml"/></navPoint>' for i in n) + '</navMap></ncx>')
        for i in n:
            z.writestr(f'c{i}.xhtml', f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{i}</title></head><body><h1>Capítulo {i}</h1>' + ''.join('<p>' + ''.join(say() for _ in range(5)) + '</p>' for _ in range(30)) + '</body></html>')


def procs(pkg):
    return [int(l.split()[1]) for l in sh('ps -A').splitlines() if pkg in l or pkg == PKG and 'sandboxed' in l and 'ebview' in l.lower()]


def spent(ps):
    """(código propio, llamadas al sistema) en ms. En el emulador, dibujar cuenta como sistema."""
    u = s = 0
    for p in ps:
        f = sh(f'cat /proc/{p}/stat', check=False).rsplit(') ', 1)
        if len(f) == 2:
            u += int(f[1].split()[11]) * 10; s += int(f[1].split()[12]) * 10
    return u, s


def ink():
    """Parte de la pantalla, por el centro, cubierta de letra oscura."""
    b = subprocess.run(['adb', 'exec-out', 'screencap'], capture_output=True, timeout=60).stdout
    w, h = int.from_bytes(b[:4], 'little'), int.from_bytes(b[4:8], 'little')
    head = len(b) - w * h * 4
    px = [b[head + (y * w + x) * 4 + 1] for y in range(h // 4, h * 3 // 4, 4) for x in range(w // 10, w * 9 // 10, 3)]
    light = sorted(px)[len(px) * 3 // 4]
    return sum(v < light - 90 for v in px) / len(px)


def engines():
    sh('wm size 720x1520; wm density 280')
    novel(OUT.parent / 'novela.epub')
    adb('push', str(OUT.parent / 'novela.epub'), '/sdcard/Download/novela.epub')
    sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Download/novela.epub'", check=False)
    adb('install', '-g', NEW, timeout=300)
    adb('install', '-g', 'lx.apk', timeout=300)
    for p in (PKG, LX):
        sh(f'appops set {p} MANAGE_EXTERNAL_STORAGE allow', check=False)
        sh(f'cmd package compile -m speed -f {p}', check=False)
        sh(f'monkey -p {p} -c android.intent.category.LAUNCHER 1', check=False)
        time.sleep(12)
        print('     primera pantalla', p, [t[:40] for t, *_ in screen()][:14])
        shot(f'motor-inicio-{p.split(".")[-1]}')
        if p == PKG:
            quiet()
            print('MEDIDA Lumbre en la biblioteca vacía:', sum(pss(x) for x in procs(p)), 'MB')
    for name, p, file in [('Lumbre EPUB', PKG, 'novela.epub'), ('CREngine EPUB', LX, 'novela.epub'), ('Lumbre PDF', PKG, 'quijote.pdf')]:
        m = re.search(r'_id=(\d+)', sh(f"content query --uri content://media/external/file --projection _id --where \"_display_name='{file}'\"", check=False))
        times = []
        for i in range(4):  # la primera vez se añade o se prepara; las demás son lo normal
            sh(f'am force-stop {p}')
            quiet(30)
            t = time.time()
            sh(f'am start -a android.intent.action.VIEW -t {"application/pdf" if file.endswith("pdf") else "application/epub+zip"} -d content://media/external/file/{m[1]} --grant-read-uri-permission -p {p}', check=False)
            seen = []
            while time.time() - t < 25:
                v = ink()
                seen.append((round(time.time() - t, 1), round(v, 3)))
                if len(seen) > 2 and seen[-1][1] > .02 and seen[-1][1] == seen[-2][1]:
                    break
            first = next((a for a, v in seen if v == seen[-1][1]), None)
            times.append(first)
            if i in (0, 3):
                print('     ', name, i, seen[:3], '…', seen[-3:])
                shot(f'motor-{name}-{i}')
        time.sleep(5)
        quiet(40)
        ps = procs(p)
        mem = {sh(f'cat /proc/{x}/cmdline', check=False).split(chr(0))[0][-40:]: pss(x) for x in ps}
        a = spent(ps); time.sleep(15); b = spent(ps)
        for _ in range(20):
            sh('input tap 660 800')
            time.sleep(.5)
        time.sleep(1)
        c = spent(ps)
        shot(f'motor-{name}-tras 20 páginas')
        print('MEDIDA', name, json.dumps({'abrir (s)': times, 'memoria (MB)': sum(mem.values()), 'procesos': mem, 'reposo 15 s (ms propio, sistema)': [b[0] - a[0], b[1] - a[1]], '20 páginas (ms propio, sistema)': [c[0] - b[0], c[1] - b[1]]}, ensure_ascii=False), flush=True)
        ok(all(times), f'mide {name}')


def pss(p):
    m = re.search(r'TOTAL(?: PSS:)?\s+(\d+)', sh(f'dumpsys meminfo {p}', check=False))
    return round(int(m[1]) / 1024) if m else 0


# ---- La 0.3 ----

class Page:
    def __init__(self):
        def forward():
            pid = sh(f'pidof {PKG}', check=False)
            return pid and adb('forward', 'tcp:9444', f'localabstract:webview_devtools_remote_{pid.split()[0]}', check=False) is not None
        self.forward = forward
        self.c = Cdp(9444, 'tauri.localhost', before=forward)

    def js(self, code):
        try:
            return self.c.run(code)
        except (EOFError, ConnectionError):
            self.c = Cdp(9444, 'tauri.localhost', before=self.forward)
            return self.c.run(code)


SEED = """
const F=await import('/js/files.js'),B=await import('/js/library/books.js'),{savePrefs,saveLocal}=await import('/js/prefs.js'),{engine}=await import('/js/manga/engine.js'),M=await import('/js/manga/update.js');
const D='/storage/emulated/0/Download/',ids={};
await saveLocal({askedFiles:true,autoSync:false,uploadAll:true});
for(const n of NAMES){const r=await B.importFile(new File([await F.device.read(D+n)],n));ids[n]=r.book.id}
// uno enlazado a su carpeta y otro grande, para que viaje en varios trozos
const link=(await F.device.list(D)).find(x=>x.name==='quijote.fb2');await db.set('files',ids['quijote.fb2'],{path:link.path,size:link.size});await F.remember(link,{id:ids['quijote.fb2']});
const big=crypto.getRandomValues(new Uint8Array(65536));const blob=new Blob(Array.from({length:180},()=>big));
const hash=[...new Uint8Array(await crypto.subtle.digest('SHA-256',await blob.arrayBuffer()))].map(x=>x.toString(16).padStart(2,'0')).join('');
await db.set('files',hash,blob);await db.put('books',{id:hash,title:'Libro grande',author:'',format:'pdf',name:'grande.pdf',size:blob.size,added:1,progress:0});
const e=ids['quijote.epub'];await db.put('books',{...await db.get('books',e),fav:true,cols:['Clásicos ñ'],progress:.42,opened:5,pu:7});
await db.put('annotations',{id:'cita1',book:e,type:'quote',cfi:'epubcfi(/6/4!/4/4,/1:0,/1:10)',index:1,text:'En un lugar de «la Mancha»',color:'yellow',note:'Ñandú 🙂',chapter:'I',created:3,fraction:.4});
await db.put('words',{id:'hidalgo',word:'hidalgo',def:'Persona noble',created:4});await db.tombstone('words','borrada');
savePrefs('app',{accent:'#7a3b2e'});savePrefs('reading',{size:23});
await db.set('fonts','Mi letra',new Blob([new Uint8Array([0,1,2,3])]));
for(let i=0;i<600;i++)await db.putRaw('books',{id:'x'+String(i).padStart(63,'0'),title:'Libro de relleno '+i,author:'Autor '+i%40,format:'epub',name:i+'.epub',size:1e6,added:i+10,progress:0,u:Date.now()});
const g=await engine();await g.addRepo('http://127.0.0.1:8099/index.json');await g.extensions(true);await g.install('eu.kanade.tachiyomi.extension.es.prueba');
const s=(await g.sources())[0],m=(await g.browse(s.id,{type:'popular',page:1})).items[0],d=await g.details(s.id,m);
const id=s.id+':'+m.url;await db.put('mangas',{...m,...d,id,source:s.id,sourceName:s.name,url:m.url,title:m.title,cats:['Seinen'],read:[d.chapters.at(-1).url],followed:Date.now()});
await db.set('covers','manga:'+id,new Blob([new Uint8Array(300)]));
await w(1500);const {SYNCED}=await import('/js/db.js'),o={};for(const t of SYNCED)o[t]=await db.all(t);
return {all:o,ids,big:hash,manga:id,device:await db.get('local','device')??null,files:(await db.keys('files')).length,covers:(await db.keys('covers')).length}"""


# muchos autores que comparten nombre o apellido, y uno escrito de las formas que se ven en los archivos
WRITERS = "(i>=590?['Dostoyevsky, Fyodor, 1821-1881','1866','Fiódor Dostoievski','Fedor Dostoevskij','Dostoevsky','Фёдор Достоевский','F. Dostoievski','Fyodor Dostoevsky, Fyodor','Fyodor Dostoyevsky','Dostojewski, Fjodor (1821-1881)'][i-590]:['Ana','Luis','Marta','Pedro','Elena','Hugo','Irene','Raúl','Sonia','Tomás','Vera','Óscar','Nadia','Bruno','Clara','Diego','Emma','Félix','Gloria','Iván'][i%20]+' '+['Abad','Bravo','Cano','Duarte','Espino','Ferrer','Galán','Huerta','Ibarra','Jurado','Lozano','Molina','Navas','Olmedo','Prieto','Quiroga','Rivas','Salas','Tejada','Urrutia','Valero','Zamora'][(i/20|0)%22])"

# mangas con ritmos distintos, contando hacia atrás desde hoy, para «Próximos»
RHYTHMS = """const day=864e5,noon=new Date().setHours(12,0,0,0),add=(k,title,ago,more={})=>db.put('mangas',{id:s.id+':'+k,source:s.id,sourceName:s.name,url:k,title,status:'En publicación',cats:[],read:[],followed:Date.now(),
  chapters:ago.map((a,i)=>({url:k+'/'+(ago.length-i),name:'Capítulo '+(ago.length-i),number:ago.length-i,date:noon-a*day})),...more});
const weeks=n=>[...Array(14)].map((_,i)=>n+i*7);
await add('/r1','Ritmo semanal',weeks(4),{cats:['Seinen']});await add('/manga/1','Ritmo atrasado',weeks(9));
await add('/r3','Ritmo irregular',[2,5,22,31,61,66,88,100,102,143,151,166,192]);await add('/r4','Ritmo parado',weeks(200));await add('/r5','Ritmo cerrado',weeks(20),{status:'Terminado'});await add('/r6','Ritmo anunciado',[-5,...weeks(3)]);
"""


def old_app(numbers_too, again=True):
    adb('install', '-g', OLD, timeout=300)
    sh(f'appops set {PKG} MANAGE_EXTERNAL_STORAGE allow', check=False)
    sh(f'am start -W -n {PKG}/.MainActivity')
    p = Page()
    names = [n for n in ['quijote.epub', 'quijote.fb2', 'quijote.pdf', 'comic.cbz', 'quijote.docx'] if (SAMPLES / n).exists()]
    try:
        seed = p.c.run('const NAMES=' + json.dumps(names) + ';' + (SEED.replace("'Autor '+i%40", WRITERS) if PART == 'autores' else SEED.replace('await w(1500);', RHYTHMS + 'await w(1500);') if PART == 'proximos' else SEED))
    except (EOFError, ConnectionError):  # al estrenar el emulador, Android reinicia los servicios de Google y cierra las apps que los usan
        sh(f'pm clear {PKG}')
        if again:
            return old_app(numbers_too, False)
        raise
    ok(seed['files'] == len(names) + 1, 'la 0.3 queda con libros, citas, manga y ajustes', seed['files'])
    if numbers_too:
        measure('0.3', '.MainActivity')
    shot('0-anterior')
    sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity')  # el emulador la cierra a veces al deslizar
    p = Page()
    seed['all'] = p.js("const {SYNCED}=await import('/js/db.js'),o={};for(const t of SYNCED)o[t]=await db.all(t);return o")
    sh(f'am force-stop {PKG}')
    return seed


def moved(seed, full):
    adb('logcat', '-b', 'crash', '-c', check=False)  # solo cuentan los cierres de la nativa
    adb('install', '-r', '-g', NEW, timeout=300)
    size = lambda f: round(pathlib.Path(f).stat().st_size / 1e6, 1)
    numbers['tamaño del APK (MB)'] = {'0.3': size(OLD), 'nativa': size(NEW)}
    t = time.time()
    sh(f'am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PKG}/.MainActivity')
    shot('1-traslado')
    ok(until(lambda: data().execute("SELECT 1 FROM local WHERE k = 'trasladado'").fetchall(), 120), 'trae los datos de la 0.3', [t for t, *_ in screen()])
    print(f'     en {time.time() - t:.0f} s')
    if see('Los que desmarques', 10):
        shot('1-nuevos')
        mine = [n for n in seed['ids'] if any(n == t for t, *_ in screen())]
        ok(not mine, 'solo propone libros que no están en la biblioteca', mine)
        tap('Cerrar', exact=True)
    if not full:
        return
    c = data()
    for t, want in seed['all'].items():
        got = {r['id']: r for r in (json.loads(x) for (x,) in c.execute('SELECT json FROM rec WHERE t = ?', (t,)))}
        bad = [(r['id'], {k: (v, got.get(r['id'], {}).get(k)) for k, v in r.items() if got.get(r['id'], {}).get(k) != v}) for r in want if {k: v for k, v in got.get(r['id'], {}).items() if k != 'pages' or k in r} != r]  # las páginas las cuenta la app nueva
        # al arrancar, la app nueva puede haber cambiado algo por su cuenta (portadas, ajustes)
        ok(not bad and len(got) >= len(want), f'{t}: {len(want)} registros iguales', str(bad)[:600])
    local = dict(c.execute('SELECT k, v FROM local'))
    ok(json.loads(local.get('device', 'null')) == seed['device'] or not seed['device'], 'sigue siendo el mismo dispositivo para la nube', local.get('device'))
    ok(json.loads(local['ui']).get('uploadAll') is True, 'conserva los ajustes de este dispositivo', local['ui'])
    links = c.execute('SELECT id, path FROM enlace').fetchall()
    ok(links == [(seed['ids']['quijote.fb2'], '/storage/emulated/0/Download/quijote.fb2')], 'el libro enlazado sigue en su carpeta', links)
    have = set(sh(f'ls {DATA}/files/libros').split())
    ok(have == set(seed['ids'].values()) - {links and links[0][0]} | {seed['big']}, 'están todos los archivos', have)
    sums = {l.split()[1].rsplit('/', 1)[1]: l.split()[0] for l in sh(f'sha256sum {DATA}/files/libros/*').splitlines()}
    ok(all(k == v for k, v in sums.items()), 'y llegan enteros', sums)
    ok(len(sh(f'ls {DATA}/files/portadas').split()) >= seed['covers'], 'conserva las portadas', sh(f'ls {DATA}/files/portadas'))
    ok(sh(f'ls {DATA}/files/letras').strip() == 'Mi+letra', 'conserva las letras propias', sh(f'ls {DATA}/files/letras'))
    ok(sh(f'ls {DATA}/files/temporal', check=False) == '', 'no deja restos', sh(f'ls {DATA}/files/temporal', check=False))
    print('     lo que queda de la base antigua:', sh(f'du -sk {DATA}/app_webview/Default/IndexedDB', check=False))


# ---- La nativa ----

def reading(seed):
    sh(f'am force-stop {PKG}')
    sh(f'am start -W -n {PKG}/.MainActivity')
    calm()
    ok(see('Leyendo ahora', 20), 'abre en «Leyendo ahora» con el libro a medias')
    time.sleep(1)
    shot('2-biblioteca')
    n = logged()
    tap('Quijote')
    took = opened(n)
    ok(took, f'abre el EPUB en frío ({took})', sh('logcat -d -v brief -s Lumbre:I | tail -25', check=False))
    ok(see('Mancha', 10), 'y se ve el texto', [t[:60] for t, *_ in screen()][:20])
    time.sleep(1)
    shot('3-epub')
    e = seed['ids']['quijote.epub']
    book = lambda i: rec('books', lambda r: r['id'] == i)[0]
    before = book(e).get('cfi')
    for _ in range(3):
        sh('input tap 1000 1200')
        time.sleep(1)
    back()
    time.sleep(1)
    ok(until(lambda: book(e).get('cfi') != before, 10), 'lee un EPUB, pasa páginas y guarda la posición', book(e))
    # barras, índice, miniaturas, aspecto y búsqueda dentro del libro
    n = logged()
    tap('Quijote')
    print('     y la segunda vez:', opened(n))
    sh('input tap 540 1200'); time.sleep(1.5); shot('3-barras')
    print('     en las barras:', [t for t, *_ in screen()])
    for name in ['Contenidos', 'Aspecto', 'Citas', 'Buscar en el libro']:
        if see(name, 3):
            tap(name); time.sleep(3); shot(f'3-{name}')
            if name == 'Contenidos':
                tap('Páginas'); time.sleep(5); shot('3-Páginas')
            back()
            if not see(name, 2):
                sh('input tap 540 1200'); time.sleep(1.5)
        else:
            ok(False, f'el lector tiene «{name}»')
    for _ in range(4):
        if see('Menú', 2, True):
            break
        back()
    tap('Menú', exact=True); time.sleep(1); shot('5-menu'); back()
    for name in ['Favoritos', 'Autores', 'Descargas', 'Citas y notas', 'Mi diccionario', 'Ajustes']:
        section(name); time.sleep(1.5); shot(f'5-{name}')


def formats(seed):
    """Todos los formatos con «Abrir con», también los que no estaban en la biblioteca."""
    for n in ['quijote.pdf', 'comic.cbz', 'comic.cbr', 'comic.cb7', 'quijote.fb2', 'quijote.mobi', 'quijote.docx', 'quijote.doc', 'quijote.odt', 'quijote.rtf', 'quijote.md', 'quijote.html', 'ayuda.chm', 'quijote.fb2.zip', 'libro.djvu']:
        if not (SAMPLES / n).exists():
            continue
        r = sh(f"content query --uri content://media/external/file --projection _id --where \"_display_name='{n}'\"", check=False)
        m = re.search(r'_id=(\d+)', r)
        if not m:
            ok(False, f'abre {n}', 'el emulador no lo ha catalogado')
            continue
        stamp, k = time.time() * 1000, logged()
        sh(f'am start -W -a android.intent.action.VIEW -t application/octet-stream -d content://media/external/file/{m[1]} --grant-read-uri-permission -n {PKG}/.MainActivity', check=False)
        took = opened(k)
        time.sleep(.7)
        shot(f'4-{n}')
        for _ in range(2):
            sh('input tap 1000 1200')
            time.sleep(1)
        back()
        time.sleep(1)
        b = until(lambda: [r for r in rec('books') if r.get('opened', 0) > stamp - 5000 and r.get('cfi')], 12)
        ok(b and took, f'abre {n} ({took})', [t for t, *_ in screen()][:12])


def manga(seed):
    adb('reverse', 'tcp:8099', 'tcp:8099')
    section('Manga')
    ok(see('La espada de papel', 20), 'la lista de manga trae el que se seguía')
    shot('6-manga')
    tap('La espada de papel')
    ok(see('Capítulo 3', 40), 'la extensión instalada en la 0.3 sigue funcionando', [t for t, *_ in screen()])
    shot('7-ficha')
    k = logged()
    tap('Continuar')
    print('     tiempos del capítulo:', opened(k))
    time.sleep(1)
    shot('8-capitulo')
    m = lambda: rec('mangas')[0]
    for _ in range(6):
        sh('input tap 80 1200')  # de derecha a izquierda: se avanza por la izquierda
        time.sleep(1.5)
    r = until(lambda: len(m()['read']) >= 2 and m()['read'], 15)
    ok(r, 'lee un capítulo, lo marca y sigue con el siguiente', m().get('read'))
    time.sleep(3); shot('9-siguiente')
    back()
    back()
    at = see('Próximos') or see('Actualizaciones')  # «Extensiones» queda fuera: la fila de pestañas se desliza
    sh(f'input swipe 950 {at[1]} 150 {at[1]} 300'); time.sleep(1)
    tap('Extensiones')
    ok(see('Instaladas', 30), 'enseña las extensiones')
    shot('10-extensiones')
    tap('Fuentes', exact=True)
    tap('Fuente de prueba')
    ok(see('Otra historia', 30), 'explora la fuente')
    shot('11-fuente')
    back()


def others():
    """Capítulos que dejarían Mihon y Kotatsu, antes de abrir Lumbre."""
    import zipfile
    root = OUT.parent / 'otras'
    def chapter(path, n, extra=()):
        path.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(SAMPLES / 'comic.cbz') as a, zipfile.ZipFile(path, 'w') as z:
            for e in a.namelist():
                z.writestr(e, a.read(e))
            z.writestr('capitulo.txt', str(n))  # cada uno, su huella
            for name, text in extra:
                z.writestr(name, text)
    m = root / 'Mihon/downloads'
    for n in (1, 2, 10):
        chapter(m / f'Fuente (ES)/La torre/Capítulo {n}.cbz', n)
    for i in range(12):  # bastantes para que las listas no quepan en la pantalla
        chapter(m / f'Fuente (ES)/Zeta {i}/Capítulo 1.cbz', f'z{i}')
    # el mismo manga que se sigue en la lista, con el nombre que le pone Mihon
    chapter(m / f"Fuente de prueba (ES)/La espada de papel/Capítulo 2_{hashlib.md5(b'/manga/0/2').hexdigest()[:6]}.cbz", 'u2')
    (m / '.nomedia').write_text('')
    k = root / 'Mangas/Luna'
    chapter(k / '0_Inicio.cbz', 'k1'); chapter(k / '1_Final.cbz', 'k2')
    (k / 'index.json').write_text(json.dumps({'id': 7, 'title': 'Luna', 'authors': ['Ana'], 'source': 'MANGADEX', 'url': '/m', 'app_id': 'org.koitharu.kotatsu',
        'chapters': {'1': {'number': 1, 'name': 'Inicio', 'file': '0_Inicio.cbz'}, '2': {'number': 2, 'name': 'Final', 'file': '1_Final.cbz'}}}), encoding='utf-8')
    for d in ('Mihon', 'Mangas'):
        adb('push', str(root / d), '/sdcard/')
    sh('mkdir -p /sdcard/Documents/Copias')


def fresh(seed):
    """Lo nuevo de la 0.5."""
    section('Libros')
    ok(not any('Capítulo 1' in t for t, *_ in screen()), 'los capítulos de otras apps no son libros')
    tap('Ver y ordenar'); shot('20-ordenar'); tap('Ordenar por título')
    sh('input swipe 500 1500 500 1100 200')
    at = None
    for _ in range(3):  # leer la pantalla puede tardar más de lo que la barra dura a la vista
        at = see('Barra rápida', 2)
        if at:
            break
        sh('input swipe 500 1500 500 1400 150')
    if ok(at, 'sale la barra al deslizar', [t for t, *_ in screen()][:20]):
        was = [t for t, *_ in screen() if 'relleno' in t][:1]
        # leer la pantalla tarda más de lo que la barra dura a la vista: se agarra justo después de deslizar
        p = subprocess.Popen(['adb', 'shell', f'input swipe 500 1500 500 1400 150; input swipe {at[0]} {at[1]} {at[0]} {at[1] + 700} 3000'])
        time.sleep(2.6); shot('21-barra'); p.wait()
        now = [t for t, *_ in screen() if 'relleno' in t][:1]
        ok(now and now != was, 'y lleva lejos de una vez', (was, now))
    section('Descargas')
    tap('Fecha', exact=True); tap('Tamaño'); time.sleep(1); shot('22-descargas')
    ok(see('Tamaño', 5, True), 'ordena las descargas')
    section('Manga'); tap('En este dispositivo')
    ok(see('La torre', 40), 'enseña lo descargado con Mihon', [t for t, *_ in screen()])
    ok(see('Luna', 5), 'y con Kotatsu'); time.sleep(3); shot('23-dispositivo')
    tap('La torre'); time.sleep(2); shot('24-serie'); k = logged()
    tap('Empezar a leer'); took = opened(k)
    ok(took, f'lee un capítulo de Mihon ({took})', [t for t, *_ in screen()][:12]); shot('25-capitulo'); back(); time.sleep(2)
    b = rec('books', lambda r: r.get('manga') == 'disp:Mihon/Fuente (ES)/La torre')
    ok(any(x['chapter'] == 'Capítulo 1.cbz' and x.get('opened') for x in b), 'y lo apunta en su serie', b)  # el 2 puede estar ya preparado
    copied = sh(f'ls {DATA}/files/libros', check=False)
    ok(not any(x['id'] in copied for x in b), 'sin copiarlo', copied)
    ok('Capítulo 1.cbz' in sh("ls '/sdcard/Mihon/downloads/Fuente (ES)/La torre'"), 'ni tocar el original')
    shot('26-leido'); back()
    ok(see('En tu lista', 10), 'reconoce un manga de la lista', [t for t, *_ in screen()])
    shot('30-en-tu-lista'); tab('Mi lista'); tap('La espada de papel'); time.sleep(3)
    ok(see('descargado en Mihon', 15), 'y sus capítulos descargados', [t for t, *_ in screen()]); shot('31-unido'); k = logged()
    tap('Capítulo 2', exact=True); took = opened(k)
    b = rec('books', lambda r: r.get('chapter') == '/manga/0/2')
    ok(took and len(b) == 1 and b[0]['id'] not in sh(f'ls {DATA}/files/libros', check=False), f'lo abre sin internet y sin copiarlo ({took})', b or [t for t, *_ in screen()][:12]); shot('32-abierto')
    back(); time.sleep(1); back(); tab('En este dispositivo'); tap('Luna'); tap('Unir con un manga de mi lista'); time.sleep(1); shot('33-unir')
    tap('La espada de papel'); ok(see('Unidos', 10), 'une a mano uno de Kotatsu', [t for t, *_ in screen()]); time.sleep(2)
    ok(see('descargado en Kotatsu', 10), 'y usa sus capítulos', [t for t, *_ in screen()]); shot('34-unido-a-mano')
    tap('Del dispositivo'); shot('35-del-dispositivo')
    ok(see('Separar', 5), 'se pueden separar'); back(); back()
    tap('En este dispositivo'); tap('Ocultar series'); tap('La torre'); time.sleep(1); shot('36-ocultar'); tap('Ocultar (1)'); ok(see('Proteger lo oculto', 5), 'ofrece poner un PIN'); tap('Ahora no', exact=True); time.sleep(1)
    ok(see('En este dispositivo', 5) and not see('La torre', 3), 'oculta una serie del dispositivo', [t for t, *_ in screen()]); shot('37-oculta')
    tab('Mi lista'); at = see('Todos (', 10); ok(at and not see('La torre', 2), 'tampoco sale en la lista')
    for _ in range(3):
        if see('Ocultas', 2, True):
            break
        sh(f'input swipe 950 {at[1]} 250 {at[1]} 300'); time.sleep(1)
    tap('Ocultas', exact=True); ok(see('La torre', 10), 'y se ve al abrir las ocultas', [t for t, *_ in screen()]); shot('38-ocultas')
    section('Sincronización y copias')
    for _ in range(4):
        if see('Cada cuánto', 2):
            break
        sh('input swipe 500 1700 500 900 300')
    sh('input swipe 500 1500 500 900 300'); time.sleep(1); shot('27-copias')
    tap('Cada cuánto'); tap('Cada semana')
    time.sleep(3); shot('28-carpeta')
    tap('Copias', 20, True); time.sleep(1)
    at = see('USE THIS FOLDER', 5) or see('Use this folder', 5)
    sh(f'input tap {at[0]} {at[1]}'); time.sleep(2)
    at = see('ALLOW', 5, True) or see('Allow', 5, True)
    sh(f'input tap {at[0]} {at[1]}')
    made = until(lambda: 'lumbre-auto-' in sh('ls /sdcard/Documents/Copias', check=False), 60)
    ok(made, 'hace la copia automática en la carpeta elegida', [t for t, *_ in screen()][:30])
    time.sleep(2); shot('29-copiada')


# ---- Pruebas duras: lo que más molesta si falla ----

def shut():
    """Cierra una hoja. «Atrás» no basta: desplegada del todo, primero la deja a medias."""
    tap('Cerrar', exact=True); time.sleep(1)


def tab(name):
    """Va a una pestaña de Manga; la fila se desliza."""
    section('Manga')
    for way in (0, 1, 1, -1, -1):
        at = next((a for a in (see(x, 1) for x in ('Próximos', 'Mi lista', 'Extensiones')) if a), None)
        if way and at:
            x0, x1 = (950, 250) if way > 0 else (250, 950)
            sh(f'input swipe {x0} {at[1]} {x1} {at[1]} 300'); time.sleep(1)
        if see(name, 1): break
    tap(name)


def turn(n):
    """Gira la pantalla: 0 de pie, 1 y 3 tumbada."""
    sh(f'settings put system user_rotation {n}')


def pixels():
    """(color del centro, parte de la pantalla del color más repetido)."""
    b = subprocess.run(['adb', 'exec-out', 'screencap'], capture_output=True, timeout=60).stdout
    w, h = int.from_bytes(b[:4], 'little'), int.from_bytes(b[4:8], 'little')
    head = len(b) - w * h * 4
    at = lambda x, y: tuple(b[head + (y * w + x) * 4:][:3])
    return at(w // 2, h // 2), at, w, h


def red(c):
    return c[0] > 150 and c[2] < 90


def blue(c):
    return c[2] > 150 and c[0] < 90


def page():
    """Página que dice el pie: «3 de 12»."""
    for _ in range(6):
        for t, *_ in screen():
            m = re.fullmatch(r'(\d+)(?: \(\d/2\))? de (\d+)', t)
            if m:
                return int(m[1])
        time.sleep(1)
    return None


def pid():
    return sh(f'pidof {PKG}', check=False)


def bars():
    w, h = map(int, re.findall(r'cur=(\d+)x(\d+)', sh('dumpsys window displays'))[0])
    sh(f'input tap {w / 2 / KX:.0f} {h / 2 / KY:.0f}')
    time.sleep(1.2)


def give(f):
    """Deja un archivo donde la app lo pueda abrir."""
    if TAB:  # dentro de la copia de pruebas, no en el almacenamiento de quien presta el aparato
        adb('push', str(f), '/data/local/tmp/lumbre.bin'); sh('chmod 644 /data/local/tmp/lumbre.bin')
        sh(f'mkdir -p {DATA}/files/dados; cp /data/local/tmp/lumbre.bin "{DATA}/files/dados/{f.name}"'); sh('rm /data/local/tmp/lumbre.bin')
    else:
        adb('push', str(f), '/sdcard/Download/' + f.name); sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Download/{f.name.replace(' ', '%20')}'", check=False)


def open_file(n, kind='application/octet-stream'):
    if TAB:
        if (SAMPLES / n).exists():
            give(SAMPLES / n)
        k = logged(); sh(f"am start -W -a android.intent.action.VIEW -t {kind} -d 'file://{DATA}/files/dados/{n.replace(' ', '%20')}' -n {PKG}/.MainActivity", check=False)
        return k
    m = re.search(r'_id=(\d+)', sh(f"content query --uri content://media/external/file --projection _id --where \"_display_name='{n}'\"", check=False))
    k = logged()
    if m:
        sh(f'am start -W -a android.intent.action.VIEW -t {kind} -d content://media/external/file/{m[1]} --grant-read-uri-permission -n {PKG}/.MainActivity', check=False)
    return k


def spin(what):
    """Gira muchas veces, también a medio girar, y comprueba que ni se cierra ni pierde la página."""
    was, p = pid(), page()
    for n in (1, 0, 3, 0, 1, 3, 0):
        turn(n); time.sleep(2)
    for n in (1, 0, 1, 0, 3, 0):
        turn(n); time.sleep(.35)
    time.sleep(2.5)
    now = page()
    return ok(pid() == was and was and now == p, f'{what}: aguanta los giros y sigue en la página {p}', (was, pid(), p, now, [t for t, *_ in screen()][:12]))


def turning(seed):
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0')
    for n in ['comic.cbz', 'quijote.pdf', 'quijote.epub']:
        k = open_file(n); opened(k); time.sleep(1)
        if n != 'quijote.epub':
            sh('input tap 1000 1200'); time.sleep(1.5); ok(page() == 2, f'{n}: basta un toque para pasar página', page())
            sh('input tap 1000 1200'); time.sleep(1.5); ok(page() == 3, f'{n}: y otro para la siguiente', page())
            spin(n); shot(f'50-{n}')
            turn(1); time.sleep(2); bars(); tap('Aspecto'); time.sleep(1)
            for _ in range(3):
                if see('Giradas', 1, True): break
                sh('input swipe 1200 800 1200 350 200'); time.sleep(.8)
            shot(f'51-aspecto-{n}')
            was = pid()
            for x in ('Una', 'Dos', 'Partidas', 'Giradas', 'Enteras'):
                if see(x, 2, True): tap(x, exact=True)
            turn(0); time.sleep(2)
            ok(pid() == was, f'{n}: cambiar las páginas dobles tumbada no la cierra')
            shut()
        else:
            was = pid()
            for x in (1, 0, 3, 0, 1, 0):
                turn(x); time.sleep(1.2)
            time.sleep(3)
            ok(pid() == was and see('Capítulo I', 15), 'quijote.epub: aguanta los giros', [t[:40] for t, *_ in screen()][:12])
        # el giro fijo
        if n == 'comic.cbz':
            bars(); tap('Giro libre'); tap('Siempre en vertical'); time.sleep(1); turn(1); time.sleep(2)
            _, _, w, h = pixels(); ok(h > w, 'con el giro fijo no se tumba', (w, h)); turn(0)
            bars(); tap('Giro fijo'); tap('Girar con la tableta'); time.sleep(1); turn(1); time.sleep(2)
            _, _, w, h = pixels(); ok(w > h, 'y al soltarlo vuelve a girar', (w, h)); turn(0); time.sleep(1.5)
            for name in ('Tira vertical (webtoon)', 'De derecha a izquierda (manga)', 'De izquierda a derecha'):
                bars(); tap('Sentido'); tap(name); time.sleep(1.5); shot(f'52-{name[:12]}')
                turn(1); time.sleep(1.5); turn(0); time.sleep(1.5)
            ok(page(), 'cambia el sentido de lectura sin salir', [t for t, *_ in screen()][:12])
        back(); time.sleep(1)
        for _ in range(3):
            if see('Menú', 2, True): break
            back()


CONTROL = lambda what, on: urllib.request.urlopen(f'http://127.0.0.1:8099/control/{what}/{int(on)}').read()
ASKED = lambda c: {x for x in urllib.request.urlopen('http://127.0.0.1:8099/pedidas').read().decode().split() if x.startswith(f'{c}/')}


def chapter(name):
    for _ in range(4):  # la lista puede quedar más abajo
        if see(name, 3, True): break
        sh('input swipe 540 1700 540 1000 250'); time.sleep(.8)
    k = logged(); tap(name, exact=True); return k


def online(seed):
    """Leer de la web sin descargar, con la web fallando."""
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0')
    adb('reverse', 'tcp:8099', 'tcp:8099')
    tab('Fuentes'); tap('Fuente de prueba'); tap('Casos raros')
    ok(see('Dobles', 30, True), 'la ficha del manga raro'); shot('60-ficha')
    files = lambda: set(sh(f'ls {DATA}/files/libros', check=False).split())
    had = files()
    # lento: se ve la primera página sin esperar a las otras once
    t = time.time(); k = chapter('Lento'); took = opened(k)
    first = until(lambda: page() == 1 and min(pixels()[0]) < 235 and time.time() - t, 20)
    ok(first and len(ASKED(4)) < 9, f'abre sin esperar al capítulo entero ({first and round(first, 1)} s, {len(ASKED(4))} de 12 páginas)', (took, ASKED(4))); shot('61-lento')
    for _ in range(3):
        sh('input tap 80 1200'); time.sleep(1)
    time.sleep(4); ok(page() == 4, 'pasa páginas mientras bajan', page())
    spin('capítulo de la web')
    # cerrada a la fuerza a media lectura
    sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3)
    section('Leyendo ahora'); time.sleep(1); shot('62-leyendo'); k = logged(); tap('Lento'); opened(k)
    ok(page() == 4, 'tras cerrarla a la fuerza, sigue por la página 4', (page(), [t for t, *_ in screen()][:12]))
    # Android la cierra en segundo plano: al volver está el libro, no la biblioteca
    sh('input keyevent 3'); time.sleep(3); sh(f'am kill {PKG}'); time.sleep(2); ok(not pid(), 'Android la cierra en segundo plano')
    sh(f'am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {PKG}/io.github.mayayorigninal.lumbre.MainActivity', check=False); time.sleep(5)
    ok(page() == 4, 'y al volver reabre el libro por la misma página', (page(), [t for t, *_ in screen()][:12])); shot('63-vuelve')
    back(); time.sleep(1)
    ok(files() == had, 'leer no descarga nada en la biblioteca', files() - had)
    # una página rota no impide leer las demás
    CONTROL('falla', True); CONTROL('robot', True)  # desde ya: al acabar un capítulo, Lumbre pide la lista de páginas del siguiente
    def go():
        section('Manga'); tap('Mi lista'); tap('Casos raros'); time.sleep(2)
    go(); chapter('Falla una'); time.sleep(3); sh('input tap 80 1200')
    ok(see('Reintentar', 25), 'una página que falla lo dice', [t for t, *_ in screen()][:14]); shot('64-falla')
    turn(1); time.sleep(2); turn(0); time.sleep(2); ok(see('Reintentar', 10), 'también después de girar')
    sh('input tap 80 1500'); time.sleep(3); ok(page() == 3, 'y se pueden leer las otras', page()); sh('input tap 1000 1500'); time.sleep(2)
    CONTROL('falla', False); time.sleep(3)
    if see('Reintentar', 2): tap('Reintentar'); time.sleep(4)  # al volver a la página ya lo intenta sola
    ok(not see('Reintentar', 2) and page() == 2, 'al reintentar, aparece', [t for t, *_ in screen()][:14]); shot('65-arreglada'); back()
    # la web pide demostrar que no eres un robot
    go(); chapter('Robot')
    ok(see('robot', 60), 'explica que la web bloquea', [t for t, *_ in screen()][:14]); shot('66-robot')
    CONTROL('robot', False); tap('Abrir la web'); time.sleep(3); shot('67-web'); tap('Volver a Lumbre')
    ok(until(lambda: page() == 1, 25), 'tras abrir la web, sigue solo', [t for t, *_ in screen()][:14]); back()
    # se cae la conexión a media lectura
    go(); chapter('Larga'); time.sleep(3); back()
    CONTROL('caida', True); go(); sh('svc wifi disable; svc data disable'); time.sleep(3); chapter('Dobles')
    ok(see('conexión', 60), 'sin conexión lo dice', [t for t, *_ in screen()][:14]); shot('68-sin-red')
    CONTROL('caida', False); sh('svc wifi enable; svc data enable'); time.sleep(6)
    if see('Reintentar', 2): tap('Reintentar')
    ok(until(lambda: page() == 1, 25), 'y al volver la red, se abre', [t for t, *_ in screen()][:14])
    # páginas dobles: la 3 tiene la mitad izquierda roja y la derecha azul
    sh('input tap 80 1200'); time.sleep(1); sh('input tap 80 1200'); time.sleep(2)
    _, at, w, h = pixels(); ok(red(at(w // 4, h // 2)) and blue(at(w * 3 // 4, h // 2)), 'la doble se ve entera', (at(w // 4, h // 2), at(w * 3 // 4, h // 2))); shot('70-doble')
    def wide(x):
        bars(); tap('Aspecto'); time.sleep(1)
        for _ in range(4):
            if see(x, 1, True): break
            sh('input swipe 540 1900 540 1200 250'); time.sleep(.8)
        tap(x); shut(); time.sleep(1.5)
    wide('Partidas'); c, *_ = pixels(); ok(blue(c), 'partida, en japonés sale antes la derecha', c); shot('71-partida')
    sh('input tap 80 1200'); time.sleep(2); c, *_ = pixels(); ok(red(c) and page() == 3, 'y después la izquierda', (c, page()))
    sh('input tap 1000 1200'); time.sleep(1.5); wide('Las mitades salen al revés'); c, *_ = pixels(); ok(red(c), 'se pueden invertir', c)
    wide('Las mitades salen al revés'); wide('Giradas'); _, at, w, h = pixels()
    ok(red(at(w // 2, h // 3)) and blue(at(w // 2, h * 2 // 3)), 'girada, llena la pantalla', (at(w // 2, h // 3), at(w // 2, h * 2 // 3))); shot('72-girada')
    turn(1); time.sleep(2.5); _, at, w, h = pixels(); ok(red(at(w * 2 // 5, h // 2)) and blue(at(w * 3 // 5, h // 2)), 'y al tumbar la tableta se endereza'); shot('73-tumbada'); turn(0); time.sleep(2)
    wide('Partidas'); bars(); tap('Sentido'); tap('Tira vertical (webtoon)'); time.sleep(2.5); shot('74-tira')
    sh('input swipe 540 1700 540 500 600'); time.sleep(2); ok(pid(), 'en tira, las mitades van una debajo de otra'); shot('75-tira')
    bars(); tap('Sentido'); tap('De derecha a izquierda (manga)'); time.sleep(1); wide('Enteras')
    sh('input tap 1030 200'); time.sleep(2); ok(len(rec('annotations', lambda r: r.get('type') == 'mark')) == 1, 'pone un señalador en un capítulo sin descargar', [t for t, *_ in screen()][:14]); shot('75-senalador'); back()
    # descargar y cancelar; sin las páginas ya leídas, que la harían terminar enseguida
    sh(f'rm -rf {DATA}/cache/capitulos'); CONTROL('tortuga', True)
    go(); sh('input swipe 540 1500 540 1000 200'); at = see('Lento', 5, True); sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1); shot('76-menu')
    was = files(); tap('Descargar', exact=True); ok(see('Cancelar', 10, True), 'enseña cuánto lleva la descarga', [t for t, *_ in screen()][:14]); shot('77-bajando'); tap('Cancelar', exact=True)
    ok(see('cancelada', 15) and files() == was, 'y se puede cancelar', files() - was)
    if not see('Dobles', 3, True): sh('input swipe 540 1700 540 1000 250'); time.sleep(.8)
    at = see('Dobles', 5, True); sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1); tap('Descargar', exact=True)
    ok(until(lambda: len(files()) == len(was) + 1, 40), 'descargado cuando se pide', files() - was)
    b = rec('books', lambda r: r.get('chapter') == '/manga/2/1'); ok(len(b) == 1 and not b[0].get('online') and b[0].get('cfi'), 'y conserva por dónde iba', b)
    k = rec('annotations', lambda r: r.get('type') == 'mark'); ok(len(k) == 1 and b and k[0]['book'] == b[0]['id'], 'y el señalador pasa al archivo', k)


def usual(seed):
    """Los fallos de los que más se quejan en Mihon, Kotatsu y otros lectores."""
    seen = lambda: [t for t, *_ in screen()][:16]
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0'); adb('reverse', 'tcp:8099', 'tcp:8099')
    tab('Fuentes'); tap('Fuente de prueba'); tap('Otros casos'); see('Vacío', 30, True); was = pid()
    chapter('Vacío'); ok(see('ninguna página', 30), 'un capítulo sin páginas lo explica', seen()); shot('120-vacio')
    # Android cierra el proceso de la web cuando falta memoria
    if not TAB:  # hace falta ser root
        tap('Abrir la web'); time.sleep(5); gone = sh("pkill -9 -f [s]andboxed_process; echo $?", check=False); time.sleep(3)
        ok(pid() == was, f'si se cae la web, Lumbre sigue ({gone})', seen()); shot('121-web-caida')
    for _ in range(4):
        if see('Vacío', 2, True): break
        back()
    CONTROL('cortada', True); chapter('Cortada'); time.sleep(3); sh('input tap 80 1200'); ok(see('dañada', 20) and see('Reintentar', 2), 'una imagen que llega dañada lo dice', seen()); shot('122-danada')
    CONTROL('cortada', False); tap('Reintentar'); time.sleep(4); ok(not see('dañada', 2) and page() == 2, 'y se puede pedir otra vez', seen())
    # pantalla apagada, modo oscuro, letra grande y pantalla partida, sin perder la página
    if not TAB: sh('input keyevent 223'); time.sleep(3); sh('input keyevent 224; wm dismiss-keyguard'); time.sleep(2); ok(page() == 2, 'sigue en su página al apagar y encender la pantalla', seen())
    for what, on, off in [('modo oscuro', 'cmd uimode night yes', 'cmd uimode night no'), ('letra grande', 'settings put system font_scale 1.3', 'settings put system font_scale 1.0'), ('ventana pequeña', 'wm size 1080x1100', 'wm size reset'), ('otra densidad', 'wm density 300', 'wm density reset')] if not TAB else []:
        sh(on); time.sleep(4); a = page(); sh(off); time.sleep(4); b = page(); ok(a == b == 2 and pid() == was, f'{what} a media lectura: ni se cierra ni pierde la página', (a, b, seen()))
    # toques muy seguidos y salir a mitad del paso de página
    sh('for i in 1 2 3 4 5 6; do input tap 80 1200; done; input keyevent 4'); time.sleep(4); ok(pid() == was, 'tocar muy rápido y salir no la cierra')
    for _ in range(4):
        if see('Menú', 2, True): break
        back()
    def go():
        tab('Mi lista'); tap('Otros casos'); time.sleep(2)
    go(); chapter('Cortada'); time.sleep(3)
    for _ in range(2):
        if page() != 3: sh('input tap 80 1200'); time.sleep(1.5)
    time.sleep(2); back(); time.sleep(1); chapter('Cortada'); time.sleep(3); ok(page() == 1, 'un capítulo ya leído empieza por el principio', (page(), seen())); back(); time.sleep(1)
    # dos capítulos con las mismas páginas son dos
    for name in ('Aviso uno', 'Aviso dos'):
        at = see(name, 5, True); sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1); tap('Descargar', exact=True); time.sleep(5)
    b = until(lambda: [x for x in rec('books', lambda r: str(r.get('chapter')).startswith('/manga/3/') and not r.get('online')) if x['chapter'][-1] in '78'], 20); ok(b and len(b) == 2, 'dos capítulos iguales no se pisan', b)
    # sin conexión se lee lo descargado, también después de cerrar
    sh('svc wifi disable; svc data disable'); sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(4); go(); shot('123-sin-red')
    chapter('Aviso uno'); ok(page() == 1 and not see('conexión', 2), 'sin conexión se lee lo descargado', seen()); back(); sh('svc wifi enable; svc data enable')


def damaged(seed):
    """Archivos rotos: se dice y se sigue."""
    import zipfile
    d = OUT.parent / 'rotos'; d.mkdir(exist_ok=True)
    cbz = (SAMPLES / 'comic.cbz').read_bytes(); pdf = (SAMPLES / 'quijote.pdf').read_bytes(); epub = (SAMPLES / 'quijote.epub').read_bytes()
    (d / 'medio.cbz').write_bytes(cbz[:len(cbz) // 2]); (d / 'medio.pdf').write_bytes(pdf[:len(pdf) // 2]); (d / 'medio.epub').write_bytes(epub[:len(epub) // 2]); (d / 'vacio.epub').write_bytes(b''); (d / 'texto.pdf').write_bytes(b'esto no es un pdf' * 50)
    with zipfile.ZipFile(SAMPLES / 'comic.cbz') as a, zipfile.ZipFile(d / 'pagina.cbz', 'w') as z:
        for i, e in enumerate(sorted(a.namelist())): z.writestr(e, b'rota' * 40 if i == 1 else a.read(e))
    with zipfile.ZipFile(d / 'sinfotos.cbz', 'w') as z: z.writestr('hola.txt', 'hola')
    for f in sorted(d.iterdir()):
        adb('push', str(f), '/sdcard/Download/' + f.name); sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Download/{f.name}'", check=False)
    time.sleep(3); was = pid()
    for f in sorted(d.iterdir()):
        open_file(f.name); time.sleep(5); shot(f'80-{f.name}'); l = [t[:70] for t, *_ in screen()][-6:]; print('    ', f.name, l)
        if f.name in ('medio.cbz', 'medio.epub'): ok(any('dañado' in t for t in l), f'{f.name}: lo explica', l)
        if f.name == 'pagina.cbz':
            sh('input tap 1000 1200'); time.sleep(2); shot('81-pagina-rota'); sh('input tap 1000 1200'); time.sleep(1.5); ok(page() == 3, 'una página dañada no impide seguir', page())
        ok(pid() == was, f'{f.name}: no se cierra')
        for _ in range(4):
            if see('Menú', 2, True): break
            back()
    # borrar el archivo de un libro mientras no se mira
    for i in rec('books', lambda r: r.get('name') == 'comic.cbz')[:1]:
        sh(f"rm {DATA}/files/libros/{i['id']}"); section('Libros'); time.sleep(1); open_book = see('comic', 5)
        if open_book: sh(f'input tap {open_book[0]} {open_book[1]}'); time.sleep(3); shot('82-sin-archivo'); ok(pid() == was, 'un libro sin su archivo no la cierra')


def extensions(seed):
    """Actualizar, comparar y cambiar de fuente, extensiones abandonadas y las que trae Mihon."""
    adb('reverse', 'tcp:8099', 'tcp:8099')
    ext = pathlib.Path(os.environ.get('EXTENSION', 'extension'))
    seen = lambda: [t for t, *_ in screen()][:24]
    tab('Extensiones'); ok(see('Instaladas', 30), 'enseña las extensiones', seen())
    CONTROL('version', True); tap('Actualizar lista')
    ok(see('Con actualización', 40), 'avisa de una versión nueva', seen()); ok(see('Extensiones (1)', 5), 'y la cuenta en la pestaña', seen()); shot('90-actualizar')
    ok(see('1.6.1', 3), 'sin instalarla sola'); tap('Actualizar', exact=True)
    ok(until(lambda: see('1.6.2', 1) and not see('Con actualización', 1), 60), 'y se actualiza cuando se pide', seen()); shot('91-actualizada')
    # comparar y cambiar de fuente
    tab('Mi lista'); tap('La espada de papel'); time.sleep(2); tap('Capítulo 1', exact=True); time.sleep(3); back(); time.sleep(1)
    tap('Cambiar de fuente'); at = see('Fuente segunda', 40); ok(at and see('Va 1 por delante', 5), 'compara las fuentes', seen()); shot('92-comparar')
    tap('Fuente segunda'); tap('Ver la misma página en las dos'); ok(until(lambda: len([t for t, *_ in screen() if 'Página 1 de 3' in t]) == 2, 30), 'la misma página en las dos', seen()); shot('93-pareja')
    tap('Página siguiente', exact=True); ok(until(lambda: len([t for t, *_ in screen() if 'Página 2 de 3' in t]) == 2, 20), 'y pasan a la vez', seen()); back()
    before = rec('mangas', lambda r: 'espada' in r['title'])[0]
    tap('Fuente segunda'); tap('Pasar a esta fuente'); time.sleep(2); shot('94-confirmar'); last('Cambiar de fuente')
    tap('Deshacer', 15, True); swords = lambda: rec('mangas', lambda r: 'espada' in r['title'])
    ok(until(lambda: len(swords()) == 1 and swords()[0]['id'] == before['id'], 15), 'se puede deshacer el cambio de fuente', swords()); same = {k: swords()[0].get(k) for k in ('read', 'cats', 'sourceName')}; ok(same == {k: before.get(k) for k in same}, 'y vuelve como estaba', same)
    if not see('Cambiar de fuente', 5): tab('Mi lista'); tap('La espada de papel')
    tap('Cambiar de fuente'); ok(see('Mismo título, mismo autor', 40), 'dice por qué cree que es el mismo', seen()); shot('94-motivo')
    tap('Fuente segunda'); tap('No es el mismo'); ok(until(lambda: swords()[0].get('nosame'), 10) and not see('Va 1 por delante', 1), 'recuerda que no es el mismo', seen()); tap('Deshacer', 10, True); ok(see('Fuente segunda', 10) and not swords()[0].get('nosame'), 'y se puede deshacer', seen())
    tap('Fuente segunda'); tap('Pasar a esta fuente'); time.sleep(2); last('Cambiar de fuente'); time.sleep(3); shot('94-pasada')
    l = rec('mangas', lambda r: 'espada' in r['title']); ok(len(l) == 1 and l[0]['sourceName'].startswith('Fuente segunda') and len(l[0]['read']) >= len(before['read']) and l[0].get('cats') == before.get('cats'), 'cambia de fuente sin perder lo leído', l)
    back(); ok(see('Mi lista', 5), 'atrás lleva a la lista', seen())
    # un capítulo que la otra fuente no tiene
    tap('La espada de papel'); hold('Capítulo 4'); tap('Descargar', exact=True); ok(until(lambda: rec('books', lambda b: (b.get('chapter') or '').endswith('/4') and not b.get('online')), 60), 'descarga uno que solo está aquí', seen()); back()
    # el repositorio la retira
    CONTROL('retirada', True); tab('Extensiones'); tap('Actualizar lista'); ok(see('Sin mantenimiento', 40), 'avisa de una abandonada', seen()); shot('95-abandonada')
    tab('Mi lista'); tap('La espada de papel'); ok(see('Nadie mantiene ya esta fuente', 15), 'y lo dice en la ficha', seen()); shot('96-ficha'); back()
    # varios a la vez: vuelve a la primera
    at = see('Avisos', 5)
    for _ in range(4):
        if see('Cambiar de fuente', 1, True): break
        sh(f'input swipe 950 {at[1]} 250 {at[1]} 300'); time.sleep(1)
    tap('Cambiar de fuente'); tap('Abandonadas'); tap('Todos ('); shot('97-varios'); tap('Buscar 1', exact=True)
    ok(see('→ Fuente de prueba', 40), 'busca varios a la vez', seen()); time.sleep(2); shot('98-resultado')
    ok(see('Pasar', 3, True), 'y no marca solo el que pierde capítulos', seen()); tap('La espada de papel'); tap('Pasar 1', exact=True); time.sleep(1); last('Pasar')
    ok(until(lambda: rec('mangas', lambda r: 'espada' in r['title'])[0]['sourceName'].startswith('Fuente de prueba'), 20), 'pasa los elegidos', seen()); back()
    tab('Mi lista'); tap('La espada de papel'); ok(see('Descargados de Fuente segunda', 15), 'lo descargado de la fuente anterior sigue a la vista', seen()); shot('98-resto')
    tap('Capítulo 4', exact=True); ok(see('1 de 3', 20), 'y se puede leer', seen()); shot('98-leido'); back(); back()
    # la que instaló Mihon en el sistema
    CONTROL('retirada', False); tab('Extensiones'); tap('Actualizar lista'); time.sleep(3); tap('Quitar', exact=True); time.sleep(1); shot('99-quitar')
    last('Quitar'); time.sleep(2)
    adb('install', '-r', str(ext / 'prueba.apk')); section('Libros'); tab('Extensiones')
    ok(see('de Mihon en este dispositivo', 20), 've la extensión de Mihon', seen()); shot('100-mihon'); tap('Traerlas'); time.sleep(1); shot('101-traer'); at = next(t for t, *_ in screen() if t.startswith('Traer (')); tap(at)
    ok(see('Traídas: ', 60) or see('Instaladas', 10), 'la trae', seen()); time.sleep(2); shot('102-traida')
    tab('Fuentes'); tap('Fuente de prueba'); ok(see('La espada de papel', 30), 'y funciona', seen()); back()
    adb('install', '-r', str(ext / 'prueba2.apk'))
    tab('Extensiones'); tap('Actualizar lista'); time.sleep(5); ok(see('1.6.2', 20), 'cuando Mihon la actualiza, aquí también', seen())
    adb('uninstall', 'eu.kanade.tachiyomi.extension.es.prueba'); tab('Fuentes'); ok(see('Fuente segunda', 20), 'y sigue aunque se quite de Mihon', seen()); shot('103-sin-mihon')


def records(seed):
    """Documentos aparte, carátulas, series y autores."""
    import zipfile
    seen = lambda: [t for t, *_ in screen()][:24]
    d = OUT.parent / 'fichas'; d.mkdir(exist_ok=True)
    def novela(file, title, author):
        with zipfile.ZipFile(SAMPLES / 'quijote.epub') as a, zipfile.ZipFile(d / file, 'w') as z:
            for e in a.infolist():
                b = a.read(e)
                if e.filename.endswith('.opf'):
                    t = b.decode(); t = re.sub(r'(<dc:title[^>]*>)[^<]*', lambda m: m[1] + title, t); t = re.sub(r'(<dc:creator[^>]*>)[^<]*', lambda m: m[1] + author, t); t = re.sub(r'<meta[^>]*(belongs-to-collection|collection-type|group-position|calibre:series)[^>]*?(/>|>[^<]*</meta>)', '', t); b = t.encode()
                z.writestr(e, b)
    novela('a.epub', 'Discworld 01 - El color de la magia', 'Pratchett, Terry'); novela('b.epub', 'Discworld 02 - La luz fantástica', 'Terry Pratchett'); novela('Fahrenheit 451 - Ray Bradbury.epub', 'Fahrenheit 451', 'Administrador')
    (d / 'Recibo de la luz.txt').write_text('Total: 30 euros\n' * 20, encoding='utf-8')
    for f in sorted(d.iterdir()):
        give(f)
    time.sleep(3)
    for f in sorted(d.iterdir()):
        k = logged(); open_file(f.name); opened(k); time.sleep(1); back(); time.sleep(1)
    by = {b['name']: b for b in rec('books')}
    ok(by['Fahrenheit 451 - Ray Bradbury.epub']['author'] == 'Ray Bradbury' and by['a.epub']['author'] == 'Terry Pratchett', 'autores de verdad', [(b['name'], b['author']) for b in by.values()])
    section('Documentos'); ok(see('Recibo de la luz', 10), 'el recibo está en Documentos', seen()); ok(not see('Discworld', 2), 'y los libros no'); shot('110-documentos')
    at = see('Recibo de la luz'); sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1); shot('111-menu'); pick_chip('Más'); tap('Es un libro'); time.sleep(2)
    section('Libros'); at = None
    for _ in range(5):
        if see('Recibo de la luz', 2): at = True; break
        sh('input swipe 500 1600 500 700 300'); time.sleep(1)
    ok(at, 'lo que se mueve a mano se queda', seen())
    section('Series'); ok(see('una serie más', 15), 'propone la serie', seen()); shot('112-series'); tap('Ver', exact=True); time.sleep(1); shot('113-propuesta')
    ok(see('Discworld', 5) and not see('Fahrenheit', 1), 'solo la que lo es', seen()); tap('Guardar 1'); time.sleep(3)
    b = rec('books', lambda r: r.get('series') == 'Discworld'); ok(sorted(x['seriesPos'] for x in b) == ['1', '2'], 'y la guarda con sus números', b); shot('114-serie')
    ok(not any('espada' in t for t in seen()), 'los mangas no salen en Series', seen()); section('Autores'); time.sleep(1); shot('115-autores')
    for _ in range(12):  # la lista es larga
        if see('Terry Pratchett', 1): break
        sh('input swipe 500 1900 500 600 250'); time.sleep(.7)
    ok(see('Terry Pratchett', 2), 'los autores se juntan', seen())
    # una página como carátula, y volver a la original
    open_file('comic.cbz'); time.sleep(4); sh('input tap 1000 1200'); time.sleep(2); i = rec('books', lambda r: r.get('name') == 'comic.cbz')[0]['id']
    cover = lambda: sh(f'md5sum {DATA}/files/portadas/{i}* 2>/dev/null || find {DATA}/files -name "{i}*" -path "*ortada*" -exec md5sum {{}} \\;', check=False)
    was = cover(); bars(); tap('Más'); time.sleep(1); shot('116-mas')
    for _ in range(4):
        if see('Usar esta página como carátula', 1): break
        sh('input swipe 540 1900 540 1200 250'); time.sleep(.8)
    tap('Usar esta página como carátula'); ok(until(lambda: rec('books', lambda r: r['id'] == i)[0].get('cov'), 10), 'usa la página como carátula', seen()); print('     ', was, '->', cover()); back(); time.sleep(1)
    section('Leyendo ahora'); at = see('comic', 10); sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1); pick_chip('Más'); shot('117-caratula'); tap('Carátula', exact=True); tap('Volver a la original'); time.sleep(2)
    ok(rec('books', lambda r: r['id'] == i)[0].get('cov') == 0, 'y vuelve a la original'); shot('118-original')


def cloud():
    adb('reverse', 'tcp:1521', 'tcp:1521')
    urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:1521/nativa/', headers={'Authorization': 'Basic cHJ1ZWJhOnBydWViYQ=='}, method='MKCOL')).read()
    section('Sincronización y copias')
    shot('12-sincronizar')
    tap('Otro WebDAV')
    for label, value in [('Dirección WebDAV', 'http://127.0.0.1:1521/nativa'), ('Usuario', 'prueba'), ('Contraseña de aplicación', 'prueba')]:
        tap(label)
        sh(f"input text '{value}'")
        time.sleep(1)
        if label.startswith('Dir') and not see(value, 2):  # el emulador a veces se come letras
            sh('input keyevent 123'); sh('input keyevent ' + ' '.join(['67'] * 60)); sh(f"input text '{value}'"); time.sleep(1)
    sh('input keyevent 111')  # esconde el teclado
    time.sleep(1)
    tap('Conectar', exact=True)
    tap('Continuar', 10)
    ok(see('Todo está sincronizado', 60) or see('Última vez', 30), 'sincroniza con un WebDAV', [t for t, *_ in screen()])
    shot('13-sincronizado')
    section('Dispositivo y nube')
    time.sleep(2)
    shot('14-lugares')


def closed_app():
    """Con la app cerrada, encuentra un capítulo y avisa."""
    section('Manga')
    tap('Mi lista')
    tap('Avisos')
    tap('Solo los que yo elija') if see('Solo los que yo elija', 5) else None
    shot('15-avisos')
    if see('Todos, cada día', 3):
        tap('Todos, cada día')
    back()
    back()
    urllib.request.urlopen('http://127.0.0.1:8099/nuevo').read()
    sh('input keyevent 3')
    time.sleep(4)
    sh(f'am kill {PKG}')
    time.sleep(3)
    ok(not sh(f'pidof {PKG}', check=False), 'la app queda cerrada')
    # dos días después: hoy ya lo ha mirado
    sh('settings put global auto_time 0')
    sh(f'date @{int(time.time()) + 2 * 86400}')
    note = ''
    for i in range(20):
        jobs = set(re.findall(rf'JOB #u0a\d+/(\d+):[^\n]*{re.escape(PKG)}', sh('dumpsys jobscheduler', check=False)))
        for x in jobs:
            sh(f'cmd jobscheduler run -f {PKG} {x}', check=False)
        time.sleep(5)
        note = sh(f"dumpsys notification --noredact | grep -A60 'pkg={PKG}' | grep -E 'android.(title|text)='", check=False)
        if 'Capítulo 4' in note:
            break
    ok('La espada de papel' in note and 'Capítulo 4' in note, 'avisa de un capítulo nuevo con la app cerrada', note or sh(f'dumpsys jobscheduler | grep -A25 {PKG} | head -60', check=False))
    sh(f'am start -W -n {PKG}/.MainActivity')


def choose(seed):
    """Seleccionar varios mangas y varios libros, y que nada desaparezca de la lista sin querer."""
    seen = lambda: [t for t, *_ in screen()][:40]
    mangas = lambda: {m['title']: m for m in rec('mangas')}
    adb('reverse', 'tcp:8099', 'tcp:8099')
    hidden = lambda: next((r['value'].get('hidden') or [] for r in rec('prefs') if r['id'] == 'manga'), [])
    section('Manga'); at = see('La espada de papel', 20); tap('La espada de papel'); see('Capítulo 3', 40); hide = see('Ocultar', 10, True); shot('130-ficha'); back(); time.sleep(1)
    # mantener pulsado, ver que no pasa nada y volver a tocar: el segundo toque caía en «Ocultar», ya en la ficha
    sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900; sleep .6; input tap {hide[0]} {hide[1]}'); time.sleep(2); shot('131-mantener')
    ok(not set(mangas()['La espada de papel'].get('cats') or []) & set(hidden()), 'mantener pulsado y volver a tocar no oculta el manga', (mangas()['La espada de papel'].get('cats'), seen()))
    for _ in range(3):
        if see('Menú', 2, True) and not see('seleccionado', 1): break
        back()
    sh(f'input tap {at[0]} {at[1]}; sleep .5; input tap {hide[0]} {hide[1]}'); time.sleep(2); shot('132-dos-toques')
    ok(not set(mangas()['La espada de papel'].get('cats') or []) & set(hidden()), 'ni tampoco dos toques seguidos', (mangas()['La espada de papel'].get('cats'), seen()))
    if see('Cancelar', 2, True): tap('Cancelar', exact=True)
    for _ in range(3):
        if see('Menú', 2, True): break
        back()
    # varios desde una fuente
    tab('Fuentes'); tap('Fuente de prueba'); see('Otra historia', 30); hold('Otra historia'); ok(see('1 seleccionado', 5), 'en una fuente se selecciona', seen())
    tap('Otros casos'); ok(see('2 seleccionados', 5), 'y se suman con un toque', seen()); shot('133-fuente'); pick_chip('Añadir a mi lista')
    ok(until(lambda: len(mangas()) == 3 and all(m.get('chapters') for m in mangas().values()), 40), 'se siguen a la vez y traen sus capítulos', {k: len(m.get('chapters') or []) for k, m in mangas().items()}); back()
    # categorías de varios
    tab('Mi lista'); hold('Otra historia'); ok(see('1 seleccionado', 5), 'en la lista se selecciona sin entrar', seen()); tap('Otros casos'); shot('134-lista'); pick_chip('Categorías'); tap('Nueva categoría'); sh("input text 'Pendientes'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(2); shot('135-categorias')
    ok(sorted(k for k, m in mangas().items() if m.get('cats') == ['Pendientes']) == ['Otra historia', 'Otros casos'], 'dos mangas a una categoría de una vez', {k: m.get('cats') for k, m in mangas().items()})
    tap('Cerrar', exact=True)
    if not see('seleccionado', 2): hold('Otra historia'); tap('Otros casos')
    # ocultar, deshacer, y encontrar lo oculto
    pick_chip('Ocultar'); ok(see('Proteger lo oculto', 5), 'al ocultar por primera vez ofrece un PIN', seen()); shot('135b-pin'); tap('Ahora no', exact=True); ok(see('Deshacer', 5), 'al ocultar se puede deshacer'); tap('Deshacer', exact=True); time.sleep(2)  # el aviso dura diez segundos: nada en medio
    ok(see('Otra historia', 5) and mangas()['Otra historia']['cats'] == ['Pendientes'], 'deshacer los devuelve como estaban', {k: m.get('cats') for k, m in mangas().items()})
    hold('Otra historia'); pick_chip('Ocultar'); time.sleep(1); shot('136-ocultos'); time.sleep(9); ok(not see('Otra historia', 1), 'y deja de verse', seen()); tap('Buscar', exact=True); sh("input text 'historia'"); time.sleep(2); shot('137-buscar')
    ok(see('Mirar también en las ocultas', 5), 'el buscador dice dónde puede estar', seen()); tap('Mirar también en las ocultas'); ok(see('Otra historia', 5), 'y lo encuentra', seen()); shot('138-encontrado')
    hold('Otra historia'); pick_chip('Dejar de ocultar'); time.sleep(2); ok(mangas()['Otra historia']['cats'] == ['Pendientes'], 'vuelve a la lista', mangas()['Otra historia']['cats'])
    # cerradas con PIN no se abren sin él
    for _ in range(3):
        if see('Menú', 2, True): break
        back()
    def chip(name):  # la fila de categorías se desliza
        for way in (1, 1, 1, -1, -1, -1, 0):
            all = screen(); at = [(x, y) for t, x, y in all if t == name and 0 < x < 1060]
            if at:
                sh(f'input tap {at[0][0]} {at[0][1]}'); time.sleep(1.2)
                return
            y = [y for t, _, y in all if t == 'Buscar capítulos nuevos'][0] + 148  # la fila de debajo
            if way: sh(f'input swipe {950 if way > 0 else 350} {y} {350 if way > 0 else 950} {y} 300'); time.sleep(1)
        raise RuntimeError(f'no está «{name}»: {seen()}')
    hold('Otra historia'); pick_chip('Ocultar'); time.sleep(1); chip('Cerrar ocultas'); ok(not see('Otra historia', 1), 'se cierran', seen()); chip('Ocultas'); ok(see('Otra historia', 5), 'sin PIN se abren', seen()); chip('Poner PIN')
    sh("input text '1234'"); time.sleep(1); tap('Seguir', exact=True); sh("input text '1234'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(1)
    chip('Cerrar ocultas'); time.sleep(1); shot('138b-cerradas'); ok(not see('Otra historia', 1), 'al cerrarlas dejan de verse', seen()); chip('Ocultas'); time.sleep(1); shot('138c-pide-pin')
    ok(see('Abrir', 5, True) and not see('Otra historia', 1), 'y para volver a entrar pide el PIN', seen()); sh("input text '9999'"); time.sleep(1); tap('Abrir', exact=True); ok(see('no es el PIN', 5) and not see('Otra historia', 1), 'uno equivocado no abre', seen())
    sh('input keyevent 123; for i in 1 2 3 4; do input keyevent 67; done'); sh("input text '1234'"); time.sleep(1); tap('Abrir', exact=True); ok(see('Otra historia', 5), 'y el bueno, sí', seen())
    chip('Cerrar ocultas')
    was = pid()
    for how in ('Última lectura', 'Con capítulos nuevos primero', 'Añadidos hace menos', 'Título'):
        tap('Ver, filtrar y ordenar', exact=True); tap('Ordenar', exact=True); tap(how, exact=True); tap('Cerrar', exact=True)
    ok(pid() == was and see('La espada de papel', 5, True), 'la lista se ordena de las cuatro formas', seen())
    # actualizaciones: lo que va saliendo, por días
    urllib.request.urlopen('http://127.0.0.1:8099/nuevo').read(); tab('Actualizaciones'); tap('Buscar capítulos nuevos', exact=True)
    ok(see('Capítulo 4', 30), 'el capítulo nuevo sale en Actualizaciones', seen()); time.sleep(5); shot('139a-actualizaciones'); ok(see('Última búsqueda', 3) and see('Sin leer', 2, True), 'dice cuándo se buscó y qué falta por leer', seen())
    tap('Ver La espada de papel', exact=True); ok(see('Seinen', 10), 'la carátula lleva a su ficha', seen()); back(); time.sleep(1)
    hold('Capítulo 4'); ok(see('1 seleccionado', 5), 'también se marcan', seen()); shot('139b-marcado'); pick_chip('Marcar como leídos'); time.sleep(2)
    ok(any(c['name'] == 'Capítulo 4' and c['url'] in mangas()['La espada de papel']['read'] for c in mangas()['La espada de papel']['chapters']), 'y se dan por leídos', mangas()['La espada de papel']['read'])
    sh(f"input tap {' '.join(str(v) for v in next((x, y) for t, x, y in screen() if t == 'Sin leer'))}"); time.sleep(1); ok(not see('Capítulo 4', 1), 'el filtro esconde lo leído', seen()); shot('139c-filtro')


def choose_books(seed):
    """Lo mismo con libros y series, y ordenar una serie arrastrando."""
    seen = lambda: [t for t, *_ in screen()][:40]
    by = lambda: {b['title']: b for b in rec('books', lambda b: not b.get('manga'))}
    section('Libros'); time.sleep(1); shot('139-libros'); known = by(); names = list(dict.fromkeys(t for t, *_ in screen() if t in known))[:2]; print('     ', names)
    hold(names[0]); tap(names[1], exact=True); ok(see('2 seleccionados', 5), 'los libros se seleccionan', seen()); shot('140-libros')
    pick_chip('Serie'); time.sleep(1); shot('141-serie'); tap('Serie nueva'); sh("input text 'Mi serie'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(2)
    ok(all(by()[n].get('series') == 'Mi serie' for n in names), 'dos libros a una serie nueva', [by()[n].get('series') for n in names])
    hold(names[0]); tap(names[1], exact=True); pick_chip('Autor'); time.sleep(1); sh('input keyevent 123; for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30; do input keyevent 67; done'); sh("input text 'Ana Soler'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(2)
    ok(all(by()[n].get('author') == 'Ana Soler' for n in names), 'el autor de los dos a la vez', [by()[n].get('author') for n in names])
    # ordenar la serie: mantener pulsado, arrastrar y soltar
    section('Series'); time.sleep(1); tap('Mi serie', exact=True); time.sleep(1); shot('141b-serie')
    in_order = lambda: list(dict.fromkeys(t for t, x, y in sorted(screen(), key=lambda e: (e[2], e[1])) if t in names))
    was = in_order(); a, b = see(was[0], 5, True), see(was[1], 5, True); ok(len(was) == 2, 'la serie enseña sus dos libros', seen())
    # pulsar de verdad un rato antes de mover: con el emulador lento, «draganddrop» se adelanta a la pulsación larga
    drop = lambda: sh('; '.join([f'input motionevent DOWN {a[0]} {a[1]}', 'sleep 1'] + [f'input motionevent MOVE {a[0]} {a[1] + (b[1] + 120 - a[1]) * i // 8}' for i in range(1, 9)] + [f'input motionevent UP {b[0]} {b[1] + 120}']))
    drop(); time.sleep(1); shot('141c-arrastrado'); tap('Deshacer', exact=True); time.sleep(2); ok(in_order() == was, 'arrastrar se puede deshacer', in_order())
    drop(); time.sleep(2); ok(in_order() == was[::-1], 'un libro se queda donde se suelta', (was, in_order())); pos = {n: by()[n].get('seriesPos') for n in names}; ok(all(pos.values()) and float(pos[was[1]]) < float(pos[was[0]]), 'y se guarda', pos)
    ok(not see('seleccionado', 1), 'sin quedar marcado', seen()); was = in_order()
    hold(was[0]); ok(see('1 seleccionado', 5) and in_order() == was, 'soltarlo sin moverlo lo marca', seen()); sh('input keyevent 4'); time.sleep(1); shot('141d-marcado')
    section('Series'); time.sleep(1); hold('Mi serie'); ok(see('2 seleccionados', 5), 'una serie entera se selecciona', seen()); shot('142-series'); pick_chip('Papelera'); time.sleep(1)
    tap('Deshacer', exact=True); time.sleep(2); ok(not any(by()[n].get('trash') for n in names) and see('Mi serie', 3), 'la papelera se deshace')
    hold('Mi serie'); pick_chip('Papelera'); time.sleep(1); ok(all(by()[n].get('trash') for n in names), 'a la papelera juntos'); section('Papelera'); hold(names[0]); tap(names[1], exact=True); pick_chip('Restaurar'); time.sleep(2); ok(not any(by()[n].get('trash') for n in names), 'y restaurados juntos'); section('Series'); time.sleep(1)
    hold('Mi serie'); sh('input keyevent 4'); time.sleep(1); ok(not see('seleccionado', 1) and see('Mi serie', 2), 'atrás quita la selección sin salir', seen())


def near(row, name):
    """El botón `name` que está a la altura del texto `row`."""
    all = screen(); y = next(y for t, _, y in all if t == row)
    at = min(((x, v) for t, x, v in all if t == name), key=lambda p: abs(p[1] - y)); sh(f'input tap {at[0]} {at[1]}'); time.sleep(1)


def looks(seed):
    """Cómo se ve la lista, filtros, incógnito, historial, estadísticas y almacenamiento."""
    seen = lambda: [t for t, *_ in screen()][:40]
    title = 'La espada de papel'; sheet = lambda name: (tap('Ver, filtrar y ordenar', exact=True), tap(name, exact=True))
    adb('reverse', 'tcp:8099', 'tcp:8099')
    m = lambda: next(m for m in rec('mangas') if m['title'] == title); left = lambda: len([c for c in m()['chapters'] if c['url'] not in m()['read']])
    tab('Mi lista'); ok(see(f'{left()} por leer', 20), 'la portada dice cuántos quedan por leer', (left(), seen())); shot('150-amplia')
    # incógnito: se lee y no queda nada
    before = (rec('books'), m()['read'], rec('mangas')); section('Modo incógnito'); ok(see('Modo incógnito: no se guarda', 5), 'el modo incógnito se ve siempre', seen())
    tab('Fuentes'); tap('Fuente de prueba'); tap('Casos raros'); see('Dobles', 30, True); k = chapter('Lento'); ok(opened(k), 'en incógnito se lee uno que no se sigue', seen()); time.sleep(3)
    for _ in range(2): sh('input tap 80 1200'); time.sleep(1.5)
    shot('151-incognito'); back(); time.sleep(3); after = (rec('books'), m()['read'], rec('mangas'))
    strip = lambda t: [{k: v for k, v in r.items() if k not in ('u', 'cu')} for r in sorted(t, key=lambda r: r['id'])]
    ok(strip(after[0]) == strip(before[0]) and after[1] == before[1] and len(after[2]) == len(before[2]), 'y no deja rastro en la biblioteca ni en la lista', [b.get('title') for b in after[0] if b not in before[0]])
    db = data(); ok(not db.execute('SELECT * FROM diario').fetchall(), 'ni tiempo de lectura'); db.close()
    tap('Salir', exact=True); ok(not see('Modo incógnito: no se guarda', 2), 'y se sale con un toque', seen())
    # leyendo de verdad queda en el historial y en el tiempo
    tab('Mi lista'); tap(title); see('Capítulo 3', 40); k = logged(); tap('Continuar'); opened(k); time.sleep(4); sh('input tap 80 1200'); time.sleep(3); back(); time.sleep(2)
    section('Historial'); ok(see('Hoy', 10, True) and see(title, 5, True), 'lo leído sale en el historial, por días', seen()); shot('152-historial')
    db = data(); ms = sum(x for (x,) in db.execute('SELECT ms FROM diario')); db.close(); ok(4000 < ms < 120000, f'y se mide el tiempo ({ms} ms)')
    n = len([b for b in rec('books') if b.get('opened')]); tap('Quitar del historial', exact=True); time.sleep(1); ok(not see(title, 2, True) and len([b for b in rec('books') if b.get('opened')]) == n, 'se quita de ahí sin olvidar por dónde se iba', seen())
    section('Estadísticas'); ok(see('Tiempo de lectura', 15) and see('Capítulos leídos', 5), 'las estadísticas cuentan', seen()); shot('153-estadisticas')
    # vistas
    tab('Mi lista'); was = pid()
    for name in ('Compacta', 'Solo portadas', 'Lista', 'Completa', 'Amplia'):
        sheet('Ver'); tap(name, exact=True)
        if name == 'Compacta': shot('154-hoja'); near('Botón para seguir leyendo', 'Botón para seguir leyendo'); near('Capítulos descargados', 'Capítulos descargados')
        tap('Cerrar', exact=True); time.sleep(1); shot(f'155-{name}'); ok(see(title, 5), f'vista {name}', seen())
    ok(pid() == was, 'sin cerrarse')
    k = logged(); tap(f'Seguir leyendo {title}', exact=True); ok(opened(k), 'el botón de la portada abre por donde se iba', seen()); back(); time.sleep(1)
    sheet('Ver'); at = see('Títulos por fila', 3, True)
    if not at: sh('input swipe 540 1900 540 1400 200'); time.sleep(1)
    at = [(x, y) for t, x, y in screen() if t == 'Títulos por fila'][-1]; sh(f'input tap 260 {at[1]}'); time.sleep(1); shot('156-por-fila'); ok(not see('Automático', 1, True), 'se elige cuántos por fila', seen()); tap('Cerrar', exact=True); shot('157-por-fila')
    # filtros: siempre a la vista y se quitan con un toque
    sheet('Filtrar'); near('Empezados', 'No'); shot('158-filtros'); tap('Cerrar', exact=True); ok(see('Filtrado: 0 de 1', 5) and not see(title, 1), 'un filtro esconde y lo dice', seen()); shot('159-filtrado')
    tap('Quitar los filtros', exact=True); ok(see(title, 5), 'y se quita', seen()); sheet('Filtrar'); near('Empezados', 'Sí'); near('Por leer', 'Sí'); tap('Cerrar', exact=True); ok(see('Filtrado: 1 de 1', 5) and see(title, 3), 'dos filtros a la vez', seen()); tap('Quitar los filtros', exact=True)
    for how in ('Capítulos restantes', 'Capítulo más reciente', 'Título'):
        sheet('Ordenar'); tap(how, exact=True); tap('Cerrar', exact=True)
    tap('Sorpréndeme', exact=True); ok(see('ninguno sin empezar', 3), '«Sorpréndeme» no propone lo empezado', seen())
    # almacenamiento: borrar lo leído
    tap(title); hold('Capítulo 1'); tap('Descargar', exact=True); files = lambda: sh(f'ls {DATA}/files/libros', check=False).split()
    b = until(lambda: next((b for b in rec('books', lambda b: b.get('chapter') == '/manga/0/1') if b['id'] in files()), None), 40); ok(b, 'descarga un capítulo'); hold('Capítulo 1')
    if see('Marcar como leído', 2, True): tap('Marcar como leído', exact=True)
    else: back()
    section('Almacenamiento'); ok(see(title, 15, True) and see('Borrar lo ya leído', 3), 'dice cuánto ocupa cada manga', seen()); shot('160-almacenamiento'); tap('Borrar lo ya leído'); tap('Borrar', exact=True); time.sleep(3)
    ok(b and b['id'] not in files() and '/manga/0/1' in m()['read'], 'y borra lo leído sin olvidar que se leyó', (files(), m()['read'])); shot('161-borrado')


def veiled(seed):
    """Lo oculto no asoma en ninguna sección: un manga, un libro y un documento."""
    import zipfile
    seen = lambda: [t for t, *_ in screen()][:40]
    adb('reverse', 'tcp:8099', 'tcp:8099'); d = OUT.parent / 'ocultos'; d.mkdir(exist_ok=True)
    with zipfile.ZipFile(SAMPLES / 'quijote.epub') as a, zipfile.ZipFile(d / 'zafiro.epub', 'w') as z:
        for e in a.infolist():
            b = a.read(e)
            if e.filename.endswith('.opf'):
                t = re.sub(r'(<dc:title[^>]*>)[^<]*', lambda m: m[1] + 'Zafiro azul', b.decode()); b = re.sub(r'(<dc:creator[^>]*>)[^<]*', lambda m: m[1] + 'Zafira Azul', t).encode()
            z.writestr(e, b)
    (d / 'Topacio.txt').write_text('Total: 30 euros\n' * 20, encoding='utf-8')
    for f in sorted(d.iterdir()): give(f)
    time.sleep(3)
    for f in sorted(d.iterdir()):
        k = logged(); open_file(f.name); opened(k); time.sleep(1); back(); time.sleep(1)
    b = rec('books', lambda b: b['title'] == 'Zafiro azul')[0]
    tab('Mi lista'); tap('La espada de papel'); see('Capítulo 3', 40); k = logged(); tap('Continuar'); opened(k); time.sleep(2); sh('input tap 80 1200'); time.sleep(2); back(); time.sleep(1)
    words = ('zafir', 'topacio', 'espada')
    def walk():
        out = {}
        for name in ('Leyendo ahora', 'Libros', 'Historial', 'Favoritos', 'Autores', 'Series', 'Formatos', 'Carpetas', 'Descargas', 'Almacenamiento', 'Estadísticas', 'Citas y notas', 'Mi diccionario', 'Manga'):
            section(name); time.sleep(1.5); l = [t for t, *_ in screen()]
            if name == 'Formatos': tap('CBZ', exact=True); time.sleep(1); l += [t for t, *_ in screen()]  # dentro del formato, los no ocultos
            if name == 'Autores':  # lo de prueba queda al final
                for _ in range(16): sh('input swipe 500 1900 500 400 160')  # más rápido, a veces cuenta como un toque
                time.sleep(1); l += [t for t, *_ in screen()]; shot('169-autores-final'); print('      final de Autores:', l[-14:])
            if name == 'Descargas': tap('Buscar', exact=True); sh("input text 'afiro'"); time.sleep(1.5); l += [t for t, *_ in screen()]; sh('input keyevent 4 4')
            if hit := {t for t in l if any(w in t.lower() for w in words)}: out[name] = sorted(hit)[:4]
        section('Libros'); tap('Buscar', exact=True); sh("input text 'afiro'"); time.sleep(1.5)
        if hit := [t for t, *_ in screen() if 'zafir' in t.lower()]: out['buscador'] = hit
        for _ in range(3):
            if see('Menú', 1, True): break
            back()
        return out
    was = walk(); print('     antes:', was); ok({'Leyendo ahora', 'Libros', 'Historial', 'Autores', 'Formatos', 'Descargas', 'buscador', 'Manga'} <= set(was), 'antes de ocultar se ven', was)
    # el libro, marcándolo; el documento, desde su menú; el manga, en su lista
    section('Leyendo ahora'); hold('Zafiro azul'); pick_chip('Ocultar'); ok(see('Proteger lo oculto', 5), 'también ofrece el PIN', seen()); tap('Ahora no', exact=True); at = see('Deshacer', 5, True); sh(f'input tap {at[0]} {at[1]}') if at else None; ok(at, 'el libro se oculta y se puede deshacer', seen()); time.sleep(1)  # el aviso dura 10 s y el emulador es lento: primero se pulsa
    ok(see('Zafiro azul', 5, True), 'y se puede deshacer', seen()); hold('Zafiro azul'); pick_chip('Ocultar'); time.sleep(11)
    section('Documentos'); hold('Topacio'); pick_chip('Más'); tap('Ocultar', exact=True); time.sleep(2)
    tab('Mi lista'); hold('La espada de papel'); pick_chip('Ocultar'); time.sleep(2)
    now = walk(); ok(not now, 'nada de lo oculto asoma en ninguna sección ni en el buscador', now); shot('171-sin-rastro')
    # y se encuentra donde toca, con PIN
    section('Ocultos'); ok(see('Abrir', 5, True) and not see('Zafiro', 1), 'la sección Ocultos está cerrada', seen()); shot('172-ocultos'); tap('Abrir', exact=True); ok(see('Zafiro azul', 5, True) and see('Topacio', 2, True), 'al abrirla están los dos', seen()); shot('173-abiertos')
    tap('Poner PIN', exact=True); sh("input text '1234'"); time.sleep(1); tap('Seguir', exact=True); sh("input text '1234'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(1)
    tap('Cerrar los ocultos', exact=True); time.sleep(1); ok(not see('Zafiro', 1), 'se cierra', seen()); tap('Abrir', exact=True); ok(see('PIN', 5, True) and not see('Zafiro', 1), 'y pide el PIN', seen()); sh("input text '1234'"); time.sleep(1); shot('174-pin'); at = [(x, y) for t, x, y in screen() if t == 'Abrir'][-1]; sh(f'input tap {at[0]} {at[1]}'); ok(see('Zafiro azul', 8, True), 'el bueno abre', seen())
    hold('Zafiro azul'); pick_chip('Dejar de ocultar'); time.sleep(2); ok(not rec('books', lambda x: x['id'] == b['id'])[0].get('priv'), 'y se devuelve a la biblioteca'); tap('Cerrar los ocultos', exact=True); section('Libros'); tap('Buscar', exact=True); sh("input text 'afiro'"); ok(see('Zafiro azul', 5, True), 'donde vuelve a verse', seen())


def tasks(seed):
    """Lo que tarda sigue con la app fuera de la vista, con su notificación, y se puede parar."""
    seen = lambda: [t for t, *_ in screen()][:40]
    adb('reverse', 'tcp:8099', 'tcp:8099'); files = lambda: set(sh(f'ls {DATA}/files/libros', check=False).split()); go = lambda: sh(f'am start -W -n {PKG}/.MainActivity')
    note = lambda: sh(f"dumpsys notification --noredact | grep -A60 'pkg={PKG}' | grep -E 'android.(title|text)='", check=False)
    tab('Fuentes'); tap('Fuente de prueba'); tap('Casos raros'); see('Dobles', 30, True); tap('Añadir a mi lista', exact=True); time.sleep(2)
    CONTROL('caracol', True); was = files()
    for _ in range(4):
        if see('Lento', 2, True): break
        sh('input swipe 540 1700 540 1000 250'); time.sleep(.8)
    hold('Lento'); tap('Descargar', exact=True); ok(see('Descargando', 10), 'dice por dónde va', seen()); section('Libros'); ok(see('Descargando', 5), 'también en otra sección', seen()); shot('180-franja')
    tap('Descargando'); ok(see('Pausar', 5, True) and see('Lento', 5, True), 'la cola se ve al tocarla', seen()); shot('181-cola'); tap('Pausar', exact=True); ok(see('En pausa', 5) and files() == was, 'se pone en pausa', seen()); shot('182-pausa'); tap('Seguir', exact=True); ok(see('Pausar', 5, True), 'y sigue', seen()); time.sleep(3)
    sh('input keyevent 3'); time.sleep(4); n = note(); ok('Descargando' in n, 'con la app fuera de la vista, una notificación lo cuenta', n); ok('espada' not in n and 'Casos raros' not in n, 'sin decir de qué manga', n)
    fg = sh(f'dumpsys activity services {PKG} | grep -E "isForeground=true|SystemForegroundService"', check=False); ok('isForeground=true' in fg, 'en primer plano, para que Android no la cierre', fg[:300])
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('183-notificacion'); sh('cmd statusbar collapse'); time.sleep(1)
    sh(f'am broadcast -n {PKG}/lumbre.app.Parar', check=False); time.sleep(4); n = note(); ok('Descargando' not in n and files() == was, '«Parar» la para y quita la notificación', n)
    CONTROL('caracol', False); go(); time.sleep(2); ok(see('sin descargar', 8), 'al volver, la cola sigue ahí', seen()); shot('184-vuelve'); at = [(x, y) for t, x, y in screen() if t == 'Seguir'][0]; sh(f'input tap {at[0]} {at[1]}'); time.sleep(1.8); sh('input keyevent 3')
    ok(until(lambda: len(files()) == len(was) + 1, 60), 'y termina en segundo plano', files() - was); ok(until(lambda: 'Descargados' in note(), 15), 'avisa al acabar', note())
    # cerrada a la fuerza a media descarga: al abrirla continúa
    CONTROL('caracol', True); sh(f"rm -f {DATA}/files/libros/{next(iter(files() - was))}"); sh(f'am force-stop {PKG}'); go(); time.sleep(3); tab('Mi lista'); tap('Casos raros'); time.sleep(3); sh(f'rm -rf {DATA}/cache/capitulos'); had = files()
    for _ in range(4):
        if see('Lento', 2, True): break
        sh('input swipe 540 1700 540 1000 250'); time.sleep(.8)
    hold('Lento'); tap('Descargar', exact=True); see('Descargando', 10); time.sleep(2); sh(f'am force-stop {PKG}'); CONTROL('caracol', False); go(); ok(until(lambda: len(files()) == len(had) + 1, 90), 'cortada a la fuerza, la descarga se retoma sola al abrir', (files() - had, seen())); shot('185-retomada')
    # buscar capítulos y salir
    time.sleep(2); urllib.request.urlopen('http://127.0.0.1:8099/nuevo').read(); tab('Mi lista'); tap('Buscar capítulos nuevos', exact=True); sh('input keyevent 3'); ok(until(lambda: any(len(m['chapters']) == 4 for m in rec('mangas', lambda m: 'espada' in m['title'])), 40), 'buscar capítulos también acaba fuera de la app'); go()


def marks(seed):
    """Símbolos, fotos y vistas de colecciones, series y autores."""
    seen = lambda: [t for t, *_ in screen()][:45]; was = pid()
    by = lambda: {b['title']: b for b in rec('books', lambda b: not b.get('manga'))}; mark = lambda kind, name: next((r for r in rec('prefs') if r['id'] == f'mark:{kind}:{name}'), {})
    clear = lambda: sh('input keyevent 123; for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30; do input keyevent 67; done')
    section('Libros'); time.sleep(1); known = by(); names = list(dict.fromkeys(t for t, *_ in screen() if t in known))[:2]
    # una colección nueva propone su símbolo
    hold(names[0]); tap(names[1], exact=True); pick_chip('Colecciones'); tap('Nueva colección'); sh("input text 'Quimica'"); time.sleep(1); tap('Crear', exact=True)
    ok(see('¿Este símbolo para', 8) and see('Átomo', 2, True), 'propone el átomo para «Quimica»', seen()); shot('190-propuesta'); tap('Usar', exact=True); time.sleep(1); ok(mark('cols', 'Quimica').get('icon') == 'atom', 'y lo pone', mark('cols', 'Quimica')); tap('Cerrar', exact=True)
    if see('seleccionado', 2): sh('input keyevent 4'); time.sleep(1)
    view = lambda: next((r['value'].get('view') for r in rec('prefs') if r['id'] == 'app'), None); books = view()
    for sec, name in (('Colecciones', 'Quimica'), ('Autores', 'Autor 1')):
        section(sec); time.sleep(1); shot(f'191-{sec}')
        for how in ('Completa', 'Miniaturas', 'Cuadrícula', 'Breve'):
            tap('Ver y ordenar', exact=True); tap(how, exact=True); time.sleep(1.5); shot(f'191-{sec}-{how}'); l = seen()
            count = any(re.match(r'\d+ libros?( ·|$)', t) for t in l); ok(see(name, 3, True) and count == (how in ('Completa', 'Miniaturas')), f'{sec}: vista {how}', l)
    ok(view() == books, 'sin cambiar la vista de los libros', (books, view()))
    section('Colecciones'); tap('Ver y ordenar', exact=True); tap('Ordenar por número de libros'); ok(see('Quimica', 5, True), 'se ordenan', seen()); tap('Ver y ordenar', exact=True); tap('Miniaturas', exact=True)
    # cambiar el símbolo, su color y buscar otro
    tap('Quimica', exact=True); time.sleep(1); tap('Símbolo o foto', exact=True); ok(see('Van con «Quimica»', 8) and see('Matraz', 2, True), 'sugiere los que van con el nombre', seen()); shot('192-simbolos')
    tap('Color 8', exact=True); time.sleep(1); ok(mark('cols', 'Quimica').get('color') and mark('cols', 'Quimica')['icon'] == 'atom', 'cambia el color', mark('cols', 'Quimica'))
    tap('Buscar un símbolo'); sh("input text 'casti'"); time.sleep(1.5); sh('input keyevent 111'); time.sleep(1); tap('Castillo', exact=True); time.sleep(1); shot('193-buscado'); ok(mark('cols', 'Quimica').get('icon') == 'castle', 'y el símbolo', mark('cols', 'Quimica'))
    # una foto propia
    import struct, zlib
    raw = b''.join(b'\0' + bytes(v for x in range(300) for v in (x * 255 // 300, y * 255 // 450, 160)) for y in range(450)); part = lambda k, d: struct.pack('>I', len(d)) + k + d + struct.pack('>I', zlib.crc32(k + d))
    f = OUT.parent / 'foto.png'; f.write_bytes(b'\x89PNG\r\n\x1a\n' + part(b'IHDR', struct.pack('>IIBBBBB', 300, 450, 8, 2, 0, 0, 0)) + part(b'IDAT', zlib.compress(raw)) + part(b'IEND', b'')); adb('push', str(f), '/sdcard/Pictures/foto.png'); sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Pictures/foto.png'", check=False); time.sleep(3)
    for _ in range(4):
        if see('Elegir una foto', 1, True): break
        sh('input swipe 540 1100 540 1900 200'); time.sleep(1)
    tap('Elegir una foto', exact=True); time.sleep(5); shot('194-selector'); at = next(((x, y) for t, x, y in screen() if re.search(r'(Photo|Foto|Media item) ?(taken|tomada|,)?', t) and 300 < y and t not in ('Photos', 'Fotos')), (180, 1150)); sh(f'input tap {at[0]} {at[1]}'); time.sleep(3)
    for t in ('Done', 'Add', 'Listo', 'Añadir'):
        if see(t, 1, True) and not see('Elegir una foto', 1, True): tap(t, exact=True); time.sleep(2)
    ok(until(lambda: mark('cols', 'Quimica').get('cov'), 10), 'una foto propia', (mark('cols', 'Quimica'), seen())); shot('195-foto'); tap('Listo', exact=True); back(); time.sleep(1); shot('196-coleccion-foto')
    # cambiar de nombre desde la barra de selección, con lo suyo
    hold('Quimica'); pick_chip('Cambiar el nombre'); clear(); sh("input text 'Ciencia'"); time.sleep(1); tap('Guardar', exact=True); ok(see('Ahora se llama', 5), 'cambia de nombre', seen()); time.sleep(1); ok(all(by()[n]['cols'].count('Ciencia') == 1 and 'Quimica' not in by()[n]['cols'] for n in names) and mark('cols', 'Ciencia').get('cov') and not mark('cols', 'Quimica'), 'y se lleva su foto', [by()[n]['cols'] for n in names]); shot('197-ciencia')
    # dos autores que son el mismo
    section('Libros'); hold(names[0]); pick_chip('Más'); tap('Editar datos', exact=True) if see('Editar datos', 2, True) else None; time.sleep(1)
    at = see(by()[names[0]]['author'] or 'Autor', 5, True); sh(f'input tap {at[0]} {at[1]}'); time.sleep(1); clear(); sh("input text 'Aurelio Prado'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(1)
    hold(names[1]); pick_chip('Editar datos'); time.sleep(1); at = see(by()[names[1]]['author'] or 'Autor', 5, True); sh(f'input tap {at[0]} {at[1]}'); time.sleep(1); clear(); sh("input text 'A. Prado'"); time.sleep(1); tap('Guardar', exact=True); time.sleep(1)
    ok([by()[n]['author'] for n in names] == ['Aurelio Prado', 'A. Prado'], 'dos escritos distinto', [by()[n]['author'] for n in names])
    section('Autores'); ok(see('escrito de varias formas', 15), 'avisa de que parecen el mismo', seen()); shot('198-autores'); tap('Ver', exact=True); time.sleep(1); shot('199-juntar'); tap('Juntar', exact=True); ok(until(lambda: [by()[n]['author'] for n in names] == ['Aurelio Prado'] * 2, 8), 'y los junta', [by()[n]['author'] for n in names])
    ok(pid() == was, 'sin cerrarse')


def writers(seed):
    """Autores: fechas, nombres partidos y muchas formas del mismo, con cientos de autores y sin gastar memoria."""
    import threading
    seen = lambda: [t for t, *_ in screen()][:45]; was = pid()
    who = lambda: {b['id'][-3:]: b.get('author') for b in rec('books', lambda b: b['id'].startswith('x') and b['id'][-3:] >= '590')}; peak = [0]; stop = threading.Event()
    def watch():
        while not stop.is_set():
            m = re.search(r'TOTAL(?: PSS:)?\s+(\d+)', sh(f'dumpsys meminfo {PKG}', check=False)); peak[0] = max(peak[0], int(m[1]) // 1024 if m else 0); time.sleep(1)
    t = threading.Thread(target=watch, daemon=True); t.start()
    ok(until(lambda: not any(ch.isdigit() for a in who().values() for ch in a), 60), 'las fechas dejan de ser autores', who()); now = who(); print('     ', now)
    ok(now['590'] == 'Fyodor Dostoyevsky' and now['597'] == 'Fyodor Dostoevsky' and now['599'] == 'Fjodor Dostojewski', 'y los nombres partidos por la coma se arreglan', now)
    section('Autores'); ok(see('escrito de varias formas', 30), 'reconoce al autor en todas sus formas', seen()); shot('200-autores'); ok(see('Volver a buscar', 2, True), 'hay un botón para volver a buscar', seen())
    tap('Ver', exact=True); time.sleep(2); shot('201-formas'); ok(sum('osto' in x or 'осто' in x for x in seen()) >= 6, 'van todas en un grupo', seen()); time.sleep(3)
    for _ in range(3):
        if see('Juntar', 1, True): break
        sh('input swipe 540 1900 540 900 300'); time.sleep(1)
    tap('Juntar', exact=True); ok(until(lambda: len(set(a for a in who().values() if a)) == 1, 20), 'se juntan de una vez', who()); time.sleep(4); shot('202-juntados')
    tap('Deshacer', exact=True); ok(until(lambda: who() == now, 15), 'y se deshace', who())
    tap('Cerrar', exact=True)
    section('Autores'); tap('Volver a buscar', exact=True); time.sleep(1); shot('203-volver'); ok(see('Por internet, en', 3) and see('Repasar los nombres', 2), 'deja elegir cómo', seen()); tap('Repasar los nombres'); time.sleep(6); shot('204-repasado')
    stop.set(); t.join(20); ok(0 < peak[0] < 600, 'sin gastar memoria de más', f'{peak[0]} MB'); print('      memoria máxima:', peak[0], 'MB'); ok(pid() == was, 'sin cerrarse')


def upcoming(seed):
    """«Próximos»: agenda, calendario, filtros y corregir el ritmo."""
    seen = lambda: [t for t, *_ in screen()][:40]
    def find(t, way=1):
        for _ in range(8):
            if see(t, 1): return True
            sh(f'input swipe 500 {1700 if way > 0 else 900} 500 {900 if way > 0 else 1700} 400'); time.sleep(1)
        return False
    def chip(name):  # la fila de botones se desliza
        find('Agenda', -1); y = next((y for t, _, y in screen() if t in ('Agenda', 'Calendario') or 'Mirar los' in t), None)
        for way in (0, 1, 1, -1, -1):
            if way and y: sh(f'input swipe {850 if way > 0 else 250} {y} {250 if way > 0 else 850} {y} 300'); time.sleep(1)
            at = see(name, 1)
            if at and 0 < at[0] < 1080: sh(f'input tap {at[0]} {at[1]}'); time.sleep(1.2); return
        raise RuntimeError(f'no está el botón «{name}»: {seen()}')
    tab('Próximos'); ok(see('Sin mirar desde que tocaba', 30) and see('Ritmo atrasado', 3), 'aparta los que tocaban y no se han mirado', seen()); shot('230-agenda')
    ok(find('Ritmo semanal'), 'el semanal tiene su día', seen()); ok(any('probable' in t for t in seen()), 'y dice que es probable', seen()); ok(find('Ritmo anunciado') and any('anunciado' in t for t in seen()), 'el que anuncia la fuente', seen())
    ok(find('Irregulares (1)') and any('suele tardar' in t for t in seen()), 'el irregular no lleva día', seen()); shot('231-irregular'); ok(find('En pausa (1)') and find('Terminados (1)'), 'los parados y los cerrados, plegados', seen()); ok(not see('Ritmo cerrado', 1), 'de fábrica no se despliegan'); tap('Terminados (1)'); ok(find('Ritmo cerrado'), 'y se despliegan', seen()); shot('232-final')
    find('Agenda', -1); tap('Calendario', exact=True); ok(see('probable', 10, True) and see('lun', 3), 'enseña el calendario', seen()); shot('233-mes')
    ok(any(re.match(r'\d+: \d+ mangas?|\d+: 1 manga', t) for t in seen()) or any('manga' in t for t in seen()), 'con los días que tienen algo', seen())
    ahead = time.localtime(time.time() + 5 * 86400); now = time.localtime()
    if ahead.tm_mon != now.tm_mon: tap('Mes siguiente', exact=True); time.sleep(1)
    at = see(f'{ahead.tm_mday}: ', 5); ok(at, 'el día anunciado está', seen())
    if at: sh(f'input tap {at[0]} {at[1]}'); time.sleep(1); ok(find('Ritmo anunciado'), 'y al tocarlo dice qué sale', seen()); shot('234-dia'); find('Agenda', -1)
    tap('Mes siguiente', exact=True); time.sleep(1); ok(not see('Ritmo irregular', 1), 'lo irregular no entra en el calendario'); shot('235-siguiente'); tap('Hoy', exact=True)
    chip('Agenda'); chip('Categorías'); tap('Seinen'); time.sleep(1); ok(find('Ritmo semanal') and not see('Ritmo irregular', 1), 'filtra por categoría', seen()); chip('Seinen'); tap('Todas', exact=True); time.sleep(1)
    find('Irregulares (1)'); tap('Opciones de Ritmo irregular'); tap('Corregir cuándo sale'); time.sleep(1); shot('236-corregir'); tap('Está en pausa'); tap('Guardar', exact=True)
    ok(until(lambda: (rec('mangas', lambda r: r['title'] == 'Ritmo irregular')[0].get('pace') or {}).get('off'), 10), 'guarda lo que dice el usuario'); ok(find('En pausa (2)'), 'y le hace caso', seen())
    chip('Mirar los atrasados'); ok(until(lambda: not see('Mirar los atrasados', 1) and not see('Sin mirar desde', 1), 60), 'mira los atrasados cuando se pide', seen()); shot('237-mirados')
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation 1'); time.sleep(4); shot('238-tumbado'); sh('settings put system user_rotation 0'); time.sleep(3)
    # con otra densidad, Android rehace la pantalla y se vuelve al inicio
    sh('wm size 1800x2880; wm density 340'); sh('settings put system user_rotation 1'); time.sleep(6); tab('Próximos'); time.sleep(3); shot('239-tablet'); ok(see('Mes siguiente', 10, True) and see('Son estimaciones', 3), 'en una tablet tumbada, agenda y calendario a la vez', seen())
    sh('wm size reset; wm density reset; settings put system user_rotation 0'); time.sleep(3)


def adding(seed):
    """Añadir desde una fuente sin haber leído, una extensión que falla, más del mismo autor, buscar con signos y que lo oculto desaparezca al momento."""
    seen = lambda: [t for t, *_ in screen()][:40]
    mangas = lambda: {m['title']: m for m in rec('mangas')}
    hidden = lambda: next((r['value'].get('hidden') or [] for r in rec('prefs') if r['id'] == 'manga'), [])
    off = lambda t: bool(set((mangas().get(t) or {}).get('cats') or []) & set(hidden()))
    adb('reverse', 'tcp:8099', 'tcp:8099')
    # la extensión falla del todo: aun así, la ficha y sus botones están
    CONTROL('roto', True); tab('Fuentes'); tap('Fuente de prueba'); see('Otra historia', 30); tap('Otra historia')
    ok(see('No se pudo cargar', 30) and see('Añadir a mi lista', 3, True) and see('Categorías', 2, True) and see('Ocultar', 2, True), 'sin capítulos, la ficha y sus botones están', seen()); shot('220-roto')
    ok(see('no ha entendido', 3) and not see('getClass', 1), 'y dice en español qué ha pasado', seen())
    CONTROL('roto', False); CONTROL('nulo', True); tap('Reintentar', exact=True); ok(see('Capítulo 3', 30, True), 'si solo falla la ficha, los capítulos se leen', seen()); shot('221-sin-ficha'); CONTROL('nulo', False); back()
    # otro, sin leerlo
    tap('Casos raros'); ok(see('Autora de prueba', 30, True) and 'Casos raros' not in mangas(), 'el autor se ve antes de añadirlo', seen()); shot('222-ficha')
    tap('Autora de prueba', exact=True); ok(see('Más de Autora de prueba', 8) and see('Buscar en todas las fuentes', 2), 'tocar al autor busca lo demás suyo', seen()); shot('223-autor')
    tap('Buscar en Fuente de prueba'); ok(see('Mangas de «Autora de prueba»', 30) and see('Otros casos', 5), 'con el filtro de autor de la fuente', seen()); shot('224-del-autor'); back()
    tap('Autora de prueba', exact=True); tap('Buscar en todas las fuentes'); ok(see('Otra historia', 30), 'y en todas', seen()); shot('225-todas'); back()
    tap('Ocultar', exact=True); ok(see('directamente como oculto', 5), 'se puede añadir ya oculto', seen()); last('Ocultar'); ok(see('Proteger lo oculto', 8), 'ofrece el PIN', seen()); tap('Ahora no', exact=True)
    ok(until(lambda: off('Casos raros'), 10), 'y va directo a lo oculto', mangas().get('Casos raros', {}).get('cats')); time.sleep(1)
    see('Otros casos', 20); tap('Otros casos'); see('Autora de prueba', 30); tap('Categorías', exact=True); ok(see('Ocultar: solo se verá', 8), 'desde Categorías se puede ocultar', seen()); shot('226-categorias'); tap('Ocultar: solo se verá')
    ok(until(lambda: off('Otros casos'), 10) and until(lambda: len(mangas()['Otros casos'].get('chapters') or []) > 0, 20), 'y también queda oculto, con sus capítulos', mangas().get('Otros casos', {}).get('cats')); time.sleep(1)
    # buscar con signos
    see('Buscar en Fuente', 10); tap('Buscar en Fuente'); sh("input text 'historia!!'"); sh('input keyevent 66'); ok(see('Se ha buscado', 30) and see('Otra historia', 5), 'con signos también lo encuentra, y lo dice', seen()); shot('227-signos')
    tab('Mi lista'); ok(see('La espada de papel', 10) and not see('Casos raros', 1) and not see('Otros casos', 1), 'nada de lo oculto está en la lista', seen())
    tap('Buscar', exact=True); sh("input text 'papel!%s-%sespada'"); time.sleep(1.5); ok(see('La espada de papel', 5, True), 'en la lista se busca sin que importen los signos ni el orden', seen()); shot('228-lista')
    for _ in range(3):
        if see('Menú', 1, True): break
        back()
    # lo oculto se va al momento y no asoma en «Leyendo», ni con lo oculto abierto
    tap('La espada de papel'); see('Capítulo 3', 40); k = logged(); tap('Capítulo 2', exact=True); opened(k); time.sleep(2); sh('input tap 80 1200'); time.sleep(2); back(); back()
    section('Leyendo ahora'); ok(see('La espada de papel', 8), 'lo que se lee está en Leyendo', seen())
    tab('Mi lista'); hold('La espada de papel'); pick_chip('Ocultar'); ok(until(lambda: not see('La espada de papel', 0), 6), 'al ocultarlo se va de la lista sin salir de ella', seen()); shot('229-al-momento'); ok(off('La espada de papel'), 'y está oculto')
    section('Leyendo ahora'); ok(not see('La espada de papel', 2), 'tampoco está en Leyendo', seen())
    tab('Mi lista'); at = see('Organizar', 5, True) or see('Todos (', 5)
    for _ in range(4):
        if see('Ocultas', 1, True): break
        sh(f'input swipe 900 {at[1]} 300 {at[1]} 300'); time.sleep(1)
    tap('Ocultas', exact=True); ok(see('La espada de papel', 10) and see('Casos raros', 3), 'en Ocultas están', seen()); shot('230-ocultas')
    section('Leyendo ahora'); ok(not see('La espada de papel', 2), 'y abiertas tampoco asoma en Leyendo', seen()); shot('231-leyendo')


def hold(name):
    at = see(name, 15, True)
    if not at:
        raise RuntimeError(f'no se ve «{name}»: {[t for t, *_ in screen()][:40]}')
    sh(f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} 900'); time.sleep(1.2)


def pick_chip(name):
    """Un botón de la barra de selección, que se desliza."""
    for _ in range(12):
        l = screen(); bar = [y for t, _, y in l if 'seleccionado' in t][-1:]  # los libros de la lista tienen botones que se llaman igual
        at = [(x, y) for t, x, y in l if t == name and 0 < x < 1080 and (not bar or y > bar[0])]
        if at:
            sh(f'input tap {at[-1][0]} {at[-1][1]}'); time.sleep(1.2)
            return
        y = [y for t, _, y in screen() if 'seleccionado' in t][-1] + 130
        sh(f'input swipe 900 {y} 300 {y} 300'); time.sleep(1)
    raise RuntimeError(f'no está el botón «{name}»: {[t for t, *_ in screen()][-20:]}')


def step(f, *a):
    try:
        return f(*a)
    except Exception as e:
        ok(False, f'{f.__name__}: interrumpida', f'{type(e).__name__}: {e}')
        shot(f'error-{f.__name__}')
        sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/.MainActivity', check=False); time.sleep(3)


def tablet():
    """La copia de pruebas, vacía, con la extensión de prueba y un manga seguido."""
    global KX, KY
    w, h = map(int, re.findall(r'Physical size: (\d+)x(\d+)', sh('wm size'))[0]); KX, KY = w / 1080, h / 2400
    adb('uninstall', PKG, check=False); print(adb('install', '-r', '-g', NEW, timeout=300)); adb('reverse', 'tcp:8099', 'tcp:8099')
    sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0'); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(6); shot('0-copia')
    for t in ('Ahora no', 'Cerrar'):
        if see(t, 2, True): tap(t, exact=True)
    tab('Extensiones'); tap('Añadir repositorio', exact=True); time.sleep(1); tap('Dirección del repositorio'); sh("input text 'http://127.0.0.1:8099/index.json'"); time.sleep(1); tap('Continuar', exact=True); time.sleep(1); last('Añadir')
    ok(see('Prueba', 30, True), 'añade un repositorio'); shot('0-repo'); tap('Instalar', exact=True); ok(until(lambda: see('Instaladas', 1), 40), 'e instala una extensión'); time.sleep(2)
    tab('Fuentes'); tap('Fuente de prueba'); tap('La espada de papel'); see('Capítulo 3', 30); tap('Añadir a mi lista', exact=True); time.sleep(2); back(); back()
    ok(len(rec('mangas')) == 1, 'y sigue un manga')


def main():
    if TAB:
        turn = sh('settings get system accelerometer_rotation; settings get system user_rotation').split(); wifi = sh('settings get global wifi_on').strip(); mobile = sh('settings get global mobile_data', check=False).strip()
        try:
            step(tablet)
            for x in PART.split(','):
                step({'enlinea': online, 'extensiones': extensions, 'fichas': records, 'comunes': usual}[x], {})
        finally:
            sh(f'settings put system user_rotation {turn[1]}; settings put system accelerometer_rotation {turn[0]}')
            sh('svc wifi ' + ('enable' if wifi != '0' else 'disable'), check=False); sh('svc data ' + ('enable' if mobile != '0' else 'disable'), check=False)
            sh('rm -f /data/local/tmp/u.xml'); adb('uninstall', 'eu.kanade.tachiyomi.extension.es.prueba', check=False); adb('reverse', '--remove', 'tcp:8099', check=False)
        return
    adb('root', check=False)
    time.sleep(4)
    adb('wait-for-device')
    adb('uninstall', PKG, check=False)
    sh('settings put secure immersive_mode_confirmations confirmed')  # el cartel de Android sobre la pantalla completa
    until(lambda: 'listo' in sh('mkdir -p /sdcard/Download && echo listo', check=False), 60)  # recién encendido, el emulador a veces aún no tiene la tarjeta
    for f in SAMPLES.iterdir():
        if f.stat().st_size < 30e6:
            adb('push', str(f), '/sdcard/Download/' + f.name)
            sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file:///sdcard/Download/{f.name}'", check=False)
    adb('reverse', 'tcp:8099', 'tcp:8099')
    sh('settings put global hide_error_dialogs 1')  # «la interfaz del sistema no responde» taparía la app
    quiet(200)  # recién arrancado, Android está ocupado y a veces reinicia los servicios de Google
    if PART == 'novedades':
        others()
    if PART == 'motores':
        step(engines)
    elif PART != 'antiguo':
        seed = old_app(PART == 'traslado')
        step(moved, seed, PART == 'traslado')
        if PART == 'traslado':
            step(measure, 'nativa', '.MainActivity')
        elif PART == 'perfil':
            step(profiles)
        elif PART == 'novedades':
            step(fresh, seed)
        elif PART == 'lectura':
            step(reading, seed)
        elif PART == 'formatos':
            step(formats, seed)
        elif PART == 'manga':
            step(manga, seed)
        elif PART == 'giros':
            step(turning, seed)
        elif PART == 'enlinea':
            step(online, seed)
        elif PART == 'rotos':
            step(damaged, seed)
        elif PART == 'comunes':
            step(usual, seed)
        elif PART == 'extensiones':
            step(extensions, seed)
        elif PART == 'seleccion':
            step(choose, seed)
        elif PART == 'lista':
            step(looks, seed)
        elif PART == 'oculto':
            step(veiled, seed)
        elif PART == 'simbolos':
            step(marks, seed)
        elif PART == 'autores':
            step(writers, seed)
        elif PART == 'proximos':
            step(upcoming, seed)
        elif PART == 'anadir':
            step(adding, seed)
        elif PART == 'tareas':
            step(tasks, seed)
        elif PART == 'series':
            step(choose_books, seed)
        elif PART == 'fichas':
            step(records, seed)
        else:
            step(cloud)
            step(closed_app)
    else:  # un WebView tan viejo no abre la 0.3: solo se comprueba lo que no depende de él
        adb('install', '-g', NEW, timeout=300)
        print(sh(f'am start -W -n {PKG}/.MainActivity'))
        time.sleep(5); shot('1-arranque')
        for n in ['quijote.pdf', 'comic.cbz', 'quijote.epub']:
            sh(f"am start -W -a android.intent.action.VIEW -t application/octet-stream -d 'file:///sdcard/Download/{n}' -n {PKG}/.MainActivity", check=False)
            time.sleep(6); shot(f'2-{n}'); back()
        ok(len(rec('books')) == 3, 'añade los tres libros', [b.get('name') for b in rec('books')])


try:
    main()
except Exception as e:
    traceback.print_exc()
    ok(False, f'interrumpida: {e}')
    shot('error')
print('MEDIDAS', json.dumps(numbers, ensure_ascii=False, indent=1))
crash = adb('logcat', '-b', 'crash', '-d', check=False)
ok(PKG not in crash, 'la app no se ha cerrado sola', crash[:7000])
if not all(results) and not TAB:
    print(adb('shell', "logcat -d | grep -iE 'lumbre|WM-WorkerWrapper|chromium' | tail -120", check=False)[-14000:])
if not TAB: print('REGISTRO', sh('getprop ro.build.version.sdk'), sh('logcat -d -v time -s Lumbre:I | tail -60', check=False)[-6000:])
print(f'{sum(results)} de {len(results)} correctas')
sys.exit(0 if all(results) else 1)
