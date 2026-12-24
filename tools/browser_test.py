"""Pasa las pruebas y abre un libro de cada formato en un navegador concreto, por ejemplo uno antiguo.
python tools/browser_test.py <ejecutable de Chrome> <carpeta de capturas>. Necesita `python tools/dev.py` en marcha."""
import base64, pathlib, subprocess, sys, tempfile
from cdp import Cdp

OUT = pathlib.Path(sys.argv[2])
OUT.mkdir(parents=True, exist_ok=True)
SAMPLES = pathlib.Path(__file__).resolve().parent.parent / 'tests/samples'
bad = 0


def browser(port, url):
    return subprocess.Popen([sys.argv[1], '--headless=new', '--no-sandbox', '--disable-gpu', '--no-first-run', '--remote-allow-origins=*', f'--remote-debugging-port={port}',
                             f'--user-data-dir={tempfile.mkdtemp()}', '--window-size=412,900', url], stderr=subprocess.DEVNULL)


procs = [browser(9700 + i, f'http://localhost:1420/tests/index.html?parte={i}') for i in (1, 2, 3)]
for i, p in enumerate(procs, 1):
    c = Cdp(9700 + i, 'localhost')
    r = c.run("for(let i=0;i<400&&!window.finished;i++)await new Promise(r=>setTimeout(r,200));return [document.title,window.results.length,window.results.filter(r=>!r.ok).map(r=>r.t)]", pre='')
    print('OK  ' if r[0] == 'Todo bien' else 'MAL ', f'pruebas, parte {i}:', r[1], r[2], flush=True)
    bad += r[0] != 'Todo bien'
    p.terminate()

p = browser(9710, 'http://localhost:1420/')
c = Cdp(9710, 'localhost')
print('Versión', c.run("return navigator.userAgent.match(/Chrome.([\\d.]+)/)[1]"))
for name in ['quijote.epub', 'quijote.fb2', 'quijote.mobi', 'quijote.docx', 'quijote.pdf', 'comic.cbz', 'quijote.doc', 'ayuda.chm']:
    if not (SAMPLES / name).exists():
        continue
    try:
        r = c.run(f"""const B=await import('/js/library/books.js'),R=await import('/js/reader/reader.js');
            const {{book}}=await B.importFile(new File([await(await fetch('/tests/samples/{name}')).blob()],'{name}'));await R.openReader(book.id);await w(2500);
            const v=$('foliate-view'),c=v.renderer.getContents()[0],d=c.doc,b=d.body.getBoundingClientRect(),f=d.defaultView.frameElement?.getBoundingClientRect(),g=d.defaultView.getComputedStyle(d.body);
            return {{pos:$('.status').textContent,texto:d.body.innerText.trim().slice(0,30),cuerpo:[b.x,b.width,b.height],marco:f&&[f.x,f.y,f.width,f.height],color:g.color,op:g.opacity,vista:[v.clientWidth,v.clientHeight]}}""")
        fine = bool(r['texto'] or name.endswith(('pdf', 'cbz')))
    except Exception as e:
        r, fine = str(e), False
    png = base64.b64decode(c.call('Page.captureScreenshot', format='png')['data'])
    (OUT / f'{name}.png').write_bytes(png)
    fine = fine and (name == 'comic.cbz' or len(png) > 12000)  # una página en blanco ocupa unos 6 KB; el degradado del cómic, aún menos
    bad += not fine
    print('OK  ' if fine else 'MAL ', name, len(png), r, flush=True)
    c.run("if(!$('#reader').hidden){history.back();await w(700)}")
p.terminate()
sys.exit(bool(bad))
