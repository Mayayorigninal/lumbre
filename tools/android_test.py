"""Prueba la app en un emulador o teléfono Android conectado por adb (necesita una compilación con devtools).
python tools/android_test.py <apk> <carpeta de capturas>. No usar con un teléfono personal: borra los datos de Lumbre."""
import json, pathlib, re, subprocess, sys, time, urllib.request
from cdp import Cdp

APK, OUT = sys.argv[1], pathlib.Path(sys.argv[2])
OUT.mkdir(parents=True, exist_ok=True)
PKG, SAMPLES = 'io.github.mayayorigninal.lumbre', pathlib.Path(__file__).resolve().parent.parent / 'tests/samples'
results = []


def adb(*a, check=True):
    r = subprocess.run(['adb', *a], capture_output=True, text=True, errors='replace', timeout=120)
    if check and r.returncode:
        raise RuntimeError(f'adb {a}: {r.stdout}{r.stderr}')
    return r.stdout.strip()


sh = lambda c, **k: adb('shell', c, **k)


def ok(cond, what, detail=''):
    results.append(bool(cond))
    print('OK  ' if cond else 'MAL ', what, '' if cond else detail, flush=True)


def shot(name):
    (OUT / f'{name}.png').write_bytes(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)


def tap(text):
    """Toca un botón del sistema por su texto."""
    for _ in range(10):
        sh('uiautomator dump /sdcard/u.xml', check=False)
        if m := re.search(rf'text="{text}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh('cat /sdcard/u.xml', check=False)):
            x0, y0, x1, y1 = map(int, m.groups())
            sh(f'input tap {(x0 + x1) // 2} {(y0 + y1) // 2}')
            time.sleep(2)
            return True
        time.sleep(1)
    return False


class Page:
    """El WebView de la app, por el protocolo de DevTools."""
    def __init__(self):
        self.connect()

    def connect(self):
        def forward():
            pid = sh(f'pidof {PKG}', check=False)
            return pid and adb('forward', 'tcp:9444', f'localabstract:webview_devtools_remote_{pid.split()[0]}', check=False) is not None
        self.c = Cdp(9444, 'tauri.localhost', before=forward)  # al nacer, el WebView muestra una página en blanco

    def js(self, code):
        try:
            return self.c.run(code)
        except (EOFError, ConnectionError):  # el WebView cambia de página al arrancar y corta la conexión
            print('     reconecta', flush=True)
            self.connect()
            return self.c.run(code)


def content_uri(name):
    for _ in range(20):
        r = sh(f"content query --uri content://media/external/file --projection _id --where \"_display_name='{name}'\"", check=False)
        if m := re.search(r'_id=(\d+)', r):
            return f'content://media/external/file/{m[1]}'
        time.sleep(1)
    return None


def main():
    adb('uninstall', PKG, check=False)
    adb('install', APK)
    sh('mkdir -p /sdcard/Documents/Libros /sdcard/Download')
    for src, dst in [('quijote.epub', 'Download'), ('quijote.fb2', 'Documents/Libros'), ('doble.cbz', 'Documents/Libros'), ('quijote.mobi', 'Download')]:
        adb('push', str(SAMPLES / src), f'/sdcard/{dst}/{src}')
        sh(f'am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/{dst}/{src}', check=False)
    for mime in ['application/epub+zip', 'application/pdf', 'application/x-mobipocket-ebook', 'application/octet-stream', 'image/vnd.djvu']:
        ok(PKG in sh(f'cmd package query-activities --brief -a android.intent.action.VIEW -c android.intent.category.DEFAULT -t {mime} -d content://prueba/libro', check=False), f'aparece en «Abrir con» para {mime}')

    # 1. «Abrir con» con la app cerrada y sin permiso de almacenamiento
    uri = content_uri('quijote.mobi')
    print('uri', uri)
    print(sh(f'am start -W -a android.intent.action.VIEW -t application/x-mobipocket-ebook -d {uri} --grant-read-uri-permission -n {PKG}/.MainActivity', check=False))
    p = Page()
    t = p.js("const b=await until(()=>!$('#reader').hidden&&$('.rt strong')?.textContent);return b||$('.toast')?.textContent")
    ok(t == 'Quijote MOBI', '«Abrir con» abre el libro al arrancar', t)
    t = p.js("return await until(()=>{const v=document.querySelector('foliate-view');const c=v?.renderer?.getContents?.()[0]?.doc;const r=c?.createRange();if(!r||!c.body)return;r.selectNodeContents(c.body);const b=r.getBoundingClientRect();return c.body.innerText.trim().length>20&&b.width>50&&[c.body.innerText.trim().slice(0,30),v.getBoundingClientRect().height>300]})")
    ok(t and t[1], 'muestra el texto del libro', t)
    time.sleep(4); shot('1-abrir-con')
    f = p.js("const b=(await db.live('books'))[0];const v=b&&await db.get('files',b.id);return b&&[b.name,v instanceof Blob]")
    ok(f == ['quijote.mobi', True], 'conserva el nombre y guarda una copia', f)

    # 2. Primer arranque normal: ofrece buscar y lleva a los ajustes del sistema
    adb('shell', 'am', 'force-stop', PKG)
    sh(f'am start -W -n {PKG}/.MainActivity')
    p = Page()
    ok(p.js("return !!await until(()=>$('.wrap h2')?.textContent==='Encuentra tus libros')"), 'ofrece buscar libros')
    shot('2-permiso')
    p.js("press('Permitir y buscar');return 1")
    time.sleep(4)
    top = sh('dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -3', check=False)
    ok('settings' in top.lower(), 'abre la pantalla de permisos', top)
    shot('3-ajustes')
    sh(f'appops set {PKG} MANAGE_EXTERNAL_STORAGE allow', check=False)
    sh('input keyevent 4')
    t = p.js("return await until(()=>$('.wrap h2')?.textContent.includes('nuevo')&&$$('.pick:not(.head)').map(x=>x.textContent.split(' ')[0]))")
    ok(t and sorted(t) == ['doble.cbz', 'quijote.epub', 'quijote.fb2'], 'encuentra los libros y omite el que ya estaba', t)
    shot('4-encontrados')
    p.js("press('Añadir 3');return 1")
    n = p.js("await until(async()=>(await db.live('books')).length===4&&(await db.keys('files')).length===4);await w(1500);const o={};for(const b of await db.live('books')){const v=await db.get('files',b.id);o[b.name]=v.path??'copia'}return o")
    ok(n and n.get('quijote.epub') == '/storage/emulated/0/Download/quijote.epub' and len(n) == 4, 'los añade leyéndolos desde su carpeta', n)
    shot('5-biblioteca')
    t = p.js("const {openReader}=await import('/js/reader/reader.js');const b=(await db.live('books')).find(b=>b.name==='doble.cbz');await openReader(b.id);await w(1500);return $('.status span:last-child').textContent")
    ok(t and 'de 3' in t, 'abre un libro enlazado', t)
    p.js("history.back();await w(800);return 1")

    # Todos los formatos, también en un WebView antiguo
    names = ['quijote.pdf', 'quijote.docx', 'quijote.doc', 'quijote.odt', 'quijote.rtf', 'quijote.md', 'quijote.html', 'ayuda.chm', 'comic.cbr', 'comic.cb7', 'quijote.fb2.zip']
    names = [n for n in names if (SAMPLES / n).exists()]  # el .cb7 y el .chm dependen de 7-Zip y Free Pascal
    sh('mkdir -p /sdcard/Documents/Formatos')
    for n in names:
        adb('push', str(SAMPLES / n), f'/sdcard/Documents/Formatos/{n}')
    t = p.js("""const F=await import('/js/files.js'),B=await import('/js/library/books.js'),bad={};
        for(const n of """ + json.dumps(names) + """)try{const r=await B.importFile(new File([await F.device.read('/storage/emulated/0/Documents/Formatos/'+n)],n));if(/pdf|cb/.test(n)&&!r.book.hasCover)bad[n]='sin portada';await db.del('files',r.book.id);await db.del('books',r.book.id)}catch(e){bad[n]=String(e)}
        return [navigator.userAgent.match(/Chrome.(\\d+)/)[1],bad]""")
    print('     WebView', t[0])
    ok(t[1] == {}, 'abre los demás formatos', t)

    # 3. Descargas y organización de archivos
    t = p.js("$('.burger').click();await w(500);press('Descargas');return await until(()=>$$('.frow b').length&&$$('.frow b').map(x=>x.textContent))")
    ok(t and set(t) >= {'quijote.epub', 'quijote.mobi'}, 'muestra las descargas', t)
    shot('6-descargas')
    r = p.js("""const F=await import('/js/files.js'),d='/storage/emulated/0/Download',o={};
        const id=(await db.live('books')).find(b=>b.name==='quijote.epub').id;
        o.dir=await F.device.makeDir(d,'Clásicos');
        const a=await F.device.rename(d+'/quijote.epub','Don Quijote');await F.relocate(d+'/quijote.epub',a);
        const c=await F.device.move(a,o.dir);await F.relocate(a,c);
        o.path=(await db.get('files',id)).path;o.size=(await F.blobOf(id)).size;
        o.llena=await F.device.remove(o.dir).catch(String);o.fuera=await F.device.list('/data').catch(String);
        await F.device.remove(d+'/quijote.mobi');o.quedan=(await F.device.list(d)).map(x=>x.name).sort();return o""")
    ok(r.get('path') == '/storage/emulated/0/Download/Clásicos/Don Quijote.epub' and r['size'] > 1000, 'renombra y mueve sin perder el libro', r)
    ok('vacía' in str(r['llena']) and 'permitidas' in str(r['fuera']) and r['quedan'] == ['Clásicos'], 'solo borra libros y carpetas vacías, dentro del almacenamiento', r)

    # 4. «Abrir con» y «Compartir» con la app ya abierta
    uri = content_uri('quijote.fb2')
    sh(f'am start -W -a android.intent.action.VIEW -t application/x-fictionbook+xml -d {uri} --grant-read-uri-permission -n {PKG}/.MainActivity', check=False)
    t = p.js("return await until(()=>!$('#reader').hidden&&$('.rt strong')?.textContent)")
    ok(t == 'Quijote FB2', '«Abrir con» funciona con la app abierta', t)
    t = p.js("return await until(()=>{const v=$('foliate-view'),d=v?.renderer?.getContents?.()[0]?.doc,f=d?.defaultView.frameElement;return d?.body?.innerText.trim().length>20&&f.getBoundingClientRect().width>50&&[$('.status').textContent,getComputedStyle(v).opacity,Math.round(f.getBoundingClientRect().x),d.defaultView.getComputedStyle(d.body).color]})")
    time.sleep(3); shot('7-abierta')
    ok(t, 'muestra el texto del libro', t)
    print('     ', t)

    # 5. Manga: repositorio, extensión, búsqueda y lectura (la web de tools/manga_repo.py)
    adb('reverse', 'tcp:8099', 'tcp:8099')
    p.js("history.back();await w(800);return 1")
    r = p.js("""const {engine}=await import('/js/manga/engine.js');const e=await engine(),o={};
        o.motor=(await e.check()).name;o.vacio=(await e.repos()).length;
        await e.addRepo('http://127.0.0.1:8099/falso.json');await e.extensions(true);
        o.falsa=await e.install('eu.kanade.tachiyomi.extension.es.prueba').catch(String);
        o.sin=(await e.extensions()).filter(x=>x.installed).length;
        await e.removeRepo('http://127.0.0.1:8099/falso.json');return o""")
    ok(r['motor'] == 'Mihon' and r['vacio'] == 0, 'el motor de manga arranca sin repositorios', r)
    ok('firma' in str(r['falsa']) and r['sin'] == 0, 'rechaza una extensión con otra firma', r)
    p.js("$('.burger').click();await w(500);press('Manga');await w(500);press('Extensiones');await w(500);press('Añadir repositorio');await w(500);$('.wrap input').value='http://127.0.0.1:8099/index.json';press('Continuar');await until(()=>$('.wrap h2')?.textContent.startsWith('¿Conf'));return 1")
    shot('8-confianza')
    t = p.js("press('Añadir');await until(()=>$$('button').some(b=>b.textContent.trim()==='Instalar'));press('Instalar');return !!await until(()=>$('.mgroup')?.textContent==='Instaladas')")
    ok(t, 'instala una extensión del repositorio', t)
    shot('9-extensiones')
    t = p.js("press('Fuentes');await until(()=>$('.group b')?.textContent==='Fuente de prueba');$('.group').click();await until(()=>$$('.mcell').length===1&&$('.mcell img')?.complete);press('Cargar más');await until(()=>$$('.mcell').length===2&&$$('.mcell img').length===2);return $$('.mcell .t').map(x=>x.textContent)")
    ok(t == ['La espada de papel', 'Otra historia', 'Casos raros', 'Otros casos'], 'muestra los mangas de la fuente con portada', t)
    time.sleep(1); shot('10-fuente')
    r = p.js("""const {engine}=await import('/js/manga/engine.js');const e=await engine(),s=(await e.sources())[0],o={config:s.config};
        const f=await e.filters(s.id);o.tipos=f.map(x=>x.type);o.valores=[f[1].values,f[4].value,f[5].filters.length];
        o.con=(await e.browse(s.id,{type:'search',page:1,query:'',filters:[{at:[1],value:1},{at:[2],value:true},{at:[3],value:'Ana'},{at:[4],value:{index:1,ascending:false}},{at:[5,0],value:1},{at:[5,1],value:2}]})).items.map(x=>x.title);
        const p=await e.prefs(s.id);o.antes=p.map(x=>[x.type,x.title,x.value]);
        await e.setPref(s.id,p[0],true);await e.setPref(s.id,p[1],'«ñ');o.lado=(await e.setPref(s.id,p[2],'1'))[2];
        o.titulo=(await e.browse(s.id,{type:'latest',page:2})).items[0].title;
        await e.setPref(s.id,p[0],false);await e.setPref(s.id,p[1],'');await e.setPref(s.id,p[2],'');o.fin=(await e.browse(s.id,{type:'latest',page:2})).items[0].title;return o""")
    ok(r['tipos'] == ['header', 'select', 'check', 'text', 'sort', 'group'] and r['valores'] == [['Todos', 'Abierto'], {'index': 0, 'ascending': True}, 4] and r['con'] == ['Otra historia'], 'busca con los filtros de la fuente', r)
    ok(r['config'] and r['antes'] == [['check', 'Títulos en mayúsculas', False], ['text', 'Marca', ''], ['select', 'Lado', '']] and r['lado']['summary'] == 'Uno' and r['titulo'] == 'OTRA HISTORIA«ñ1' and r['fin'] == 'Otra historia', 'cambia los ajustes de la fuente', r)
    t = p.js("$('.mcell').click();await until(()=>$$('.mpage .frow b').length);press('Seguir');await until(()=>$$('button').some(b=>b.textContent.trim()==='Siguiendo'));return $$('.mpage .frow b').map(x=>x.textContent)")
    ok(t == ['Capítulo 3', 'Capítulo 2', 'Capítulo 1'], 'muestra la ficha y los capítulos', t)
    shot('11-ficha')
    # al seguir el primer manga, Android pregunta por las notificaciones y detiene la app hasta que se contesta
    ok(tap('Allow'), 'pide permiso para avisar')
    t = p.js("await until(()=>$$('button').some(b=>b.textContent.trim()==='Vigilar en el móvil'));press('Vigilar en el móvil');return [!!await until(()=>$$('button').some(b=>b.textContent.trim()==='Vigilado en el móvil')),(await db.live('mangas'))[0].auto]")
    ok(t == [True, True], 'se elige qué mangas busca el móvil', t)
    t = p.js("press('Empezar');if(!await until(()=>!$('#reader').hidden&&$('.status span:last-child')?.textContent))return [$('.toast')?.textContent];await w(1500);return [$('.rt strong').textContent,$('.status span:last-child').textContent]")
    shot('12-lectura')
    # entre un capítulo y otro el lector queda vacío un momento
    t += p.js("const end=()=>$('.rt strong')?.textContent.endsWith('2');for(let i=0;i<8&&!end();i++){dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowLeft'}));await w(2000)}await until(()=>end()&&$('.status span:last-child')?.textContent);await w(1500);return [$('.rt strong')?.textContent??'',(await db.live('mangas'))[0].read]")
    ok(t and len(t) > 1 and t[0] == 'La espada de papel · Capítulo 1' and t[1] == '1 de 3' and t[2].endswith('Capítulo 2') and t[3] == ['/manga/0/1'], 'lee un capítulo y sigue con el siguiente', t)
    shot('12-siguiente')

    # 6. Todo sigue ahí al volver a abrir la app
    adb('shell', 'am', 'force-stop', PKG)
    sh(f'am start -W -n {PKG}/.MainActivity')
    p = Page()
    r = p.js("await w(1500);const {engine}=await import('/js/manga/engine.js');const e=await engine();const s=await e.sources();const m=(await db.live('mangas'))[0];const d=await e.details(m.source,m);const b=await e.chapter(m.source,m,d.chapters[0]);return [s.map(x=>x.name),(await e.repos()).map(x=>x.name),d.chapters.length,b.size>500]")
    ok(r == [['Fuente de prueba'], ['Repo de prueba'], 3, True], 'conserva repositorios y extensiones al reiniciar', r)

    # 7. Con la app cerrada: Android la despierta al volver el wifi, encuentra un capítulo y avisa
    sh('svc wifi disable'); time.sleep(5)
    p.js("""const U=await import('/js/manga/update.js'),{saveLocal}=await import('/js/prefs.js'),{invoke}=await import('/js/platform.js');
        await invoke('manga_call',{method:'watch',args:JSON.stringify({items:[]})});
        await db.set('local','mangaChecks',{});await saveLocal({mangaWifi:true});U.watch();await w(4000);return 1""")
    urllib.request.urlopen('http://127.0.0.1:8099/nuevo').read()
    sh('input keyevent 3'); time.sleep(3); sh(f'am kill {PKG}'); time.sleep(3)
    ok(not sh(f'pidof {PKG}', check=False), 'la app queda cerrada')
    sh('svc wifi enable')
    note = ''
    for _ in range(40):
        time.sleep(4)
        note = sh(f"dumpsys notification --noredact | grep -A60 'pkg={PKG}' | grep -E 'android.(title|text)='", check=False)
        if 'Capítulo 4' in note:
            break
    ok('La espada de papel' in note and 'Capítulo 4' in note, 'avisa de un capítulo nuevo con la app cerrada', note or sh(f'dumpsys jobscheduler | grep -A25 {PKG} | head -60', check=False))
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('13-aviso'); sh('cmd statusbar collapse')
    sh(f'am start -W -n {PKG}/.MainActivity')
    p = Page()
    r = p.js("return await until(async()=>{const m=(await db.live('mangas'))[0];return m.fresh&&[m.fresh,m.chapters.length]},40000)")
    ok(r == [1, 4], 'al abrir la app, el capítulo nuevo ya está en la lista', r)

    # 8. Lo que encuentra el ordenador: el móvil no vigila nada, pero lo lee en la nube y avisa con la app cerrada
    adb('reverse', 'tcp:1521', 'tcp:1521')
    sh('svc wifi disable'); sh('svc data disable'); time.sleep(5)
    r = p.js("""const U=await import('/js/manga/update.js'),{saveLocal}=await import('/js/prefs.js'),{invoke}=await import('/js/platform.js');
        const m=(await db.live('mangas'))[0];await db.put('mangas',{...m,auto:false});await saveLocal({mangaWifi:false,autoSync:true});
        await invoke('manga_call',{method:'watch',args:JSON.stringify({items:[]})});
        await db.set('local','account',{type:'webdav',url:'http://127.0.0.1:1521',user:'prueba',pass:'prueba'});U.watch();await w(4000);
        return JSON.parse(await invoke('manga_call',{method:'watchState',args:'{}'})).items.length""")
    ok(r == 0, 'sin elegir ninguno, el móvil no consulta ninguna web', r)
    old, new = [{'id': 'x:/pc', 'url': u, 'title': t, 'name': n, 't': int(time.time() * 1000) - age * 86400000, 'hidden': h} for u, t, n, age, h in [('/viejo', 'Manga antiguo', 'Capítulo 1', 40, False)]], \
        [{'id': i, 'url': '/9', 'title': t, 'name': n, 't': int(time.time() * 1000), 'hidden': h} for i, t, n, h in [('x:/pc', 'Manga del ordenador', 'Capítulo 9', False), ('x:/zz', 'ZZSECRETO', 'Capítulo de ZZSECRETO', True)]]
    dav = urllib.request.Request('http://127.0.0.1:1521/Lumbre/state/novedades.txt', json.dumps({'items': new + old}).encode(), {'Authorization': 'Basic cHJ1ZWJhOnBydWViYQ=='}, method='PUT')
    urllib.request.urlopen(dav).read()
    sh('cmd notification cancel_all', check=False)
    sh('input keyevent 3'); time.sleep(3); sh(f'am kill {PKG}'); time.sleep(3)
    ok(not sh(f'pidof {PKG}', check=False), 'la app queda cerrada otra vez')
    sh('svc wifi enable')
    note = ''
    for _ in range(40):
        time.sleep(4)
        note = sh(f"dumpsys notification --noredact | grep -A60 'pkg={PKG}' | grep -E 'android.(title|text|textLines)|\\[[0-9]\\]'", check=False)
        if 'Manga del ordenador' in note:
            break
    ok('Manga del ordenador: Capítulo 9' in note, 'avisa de lo que encontró el ordenador con la app cerrada', note or sh(f'dumpsys jobscheduler | grep -A25 {PKG} | head -60', check=False))
    ok('Un manga de tu lista: 1 capítulo nuevo' in note and 'ZZSECRETO' not in note and 'antiguo' not in note, 'no dice cuál es el manga oculto ni repite lo antiguo', note)
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('14-aviso-pc'); sh('cmd statusbar collapse')


def killed():
    """Último cierre de la app, según Android."""
    return next((l.strip() for l in sh(f'dumpsys activity exit-info {PKG}', check=False).splitlines() if 'reason=' in l), '')


try:
    for left in (2, 1, 0):
        try:
            main()
            break
        except Exception:
            why = killed()
            print('     Android cerró la app:', why, flush=True)
            # Cuando fallan los servicios de Google del emulador, Android cierra también las apps que los usan. No es un fallo de
            # Lumbre: se empieza de nuevo. Con cualquier otro motivo (CRASH, ANR, SIGNALED…) la prueba falla.
            if not left or 'DEPENDENCY DIED' not in why:
                raise
            results.clear()
except Exception as e:
    ok(False, f'interrumpida: {e}')
    shot('error')
    print(adb('logcat', '-d', '-t', '300', check=False)[-12000:])
crash = '\n'.join(l for l in adb('logcat', '-b', 'crash', '-d', check=False).splitlines())
ok(PKG not in crash, 'la app no se ha cerrado sola', crash[-6000:])
if not all(results):
    print(adb('shell', f"logcat -d | grep -iE 'lumbre|WM-|chromium|Tauri' | tail -150", check=False)[-14000:])
print(f'{sum(results)} de {len(results)} correctas')
sys.exit(0 if all(results) else 1)
