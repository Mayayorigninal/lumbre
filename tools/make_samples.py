"""Genera en tests/samples un libro pequeño de cada formato (texto de dominio público)."""
import base64, binascii, glob, io, pathlib, shutil, struct, subprocess, sys, tarfile, tempfile, zipfile, zlib

OUT = pathlib.Path(__file__).resolve().parent.parent / 'tests/samples'
OUT.mkdir(parents=True, exist_ok=True)
P = ['En un lugar de la Mancha, de cuyo nombre no quiero acordarme, no ha mucho tiempo que vivía un hidalgo de los de lanza en astillero, adarga antigua, rocín flaco y galgo corredor.',
     'Una olla de algo más vaca que carnero, salpicón las más noches, duelos y quebrantos los sábados, lantejas los viernes, algún palomino de añadidura los domingos, consumían las tres partes de su hacienda.',
     'Frisaba la edad de nuestro hidalgo con los cincuenta años; era de complexión recia, seco de carnes, enjuto de rostro, gran madrugador y amigo de la caza.']
CH = [('Capítulo I', P * 6), ('Capítulo II', P * 8), ('Capítulo III', P * 5)]


def png(w, h, n):
    rows = b''.join(b'\0' + bytes(c for x in range(w) for c in (
        (30 + n * 60) % 256, (x * 200 // w + n * 30) % 256, (y * 200 // h) % 256)) for y in range(h))
    ch = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d))
    return b'\x89PNG\r\n\x1a\n' + ch(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + ch(b'IDAT', zlib.compress(rows)) + ch(b'IEND', b'')


html = ''.join(f'<h1>{t}</h1>' + ''.join(f'<p>{p}</p>' for p in ps) for t, ps in CH)
page = f'<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><title>Quijote HTML</title><meta name="author" content="Miguel de Cervantes"></head><body>{html}<script>window.HACK=1</script><img src="x" onerror="parent.HACK=1"></body></html>'
(OUT / 'quijote.html').write_text(page, 'utf8')
(OUT / 'quijote.md').write_text('# Quijote MD\n\n' + '\n\n'.join(f'## {t}\n\n' + '\n\n'.join(ps) for t, ps in CH), 'utf8')
(OUT / 'Cervantes - Quijote TXT.txt').write_bytes('\r\n\r\n'.join(x for t, ps in CH for x in [t, *ps]).encode('cp1252'))

with zipfile.ZipFile(OUT / 'quijote.epub', 'w') as z:
    z.writestr('mimetype', 'application/epub+zip')
    z.writestr('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
    items = ''.join(f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(3))
    z.writestr('OEBPS/c.opf', f'<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">q1</dc:identifier><dc:title>Don Quijote EPUB</dc:title><dc:creator>Miguel de Cervantes</dc:creator><dc:language>es</dc:language><dc:description>El ingenioso hidalgo.</dc:description><meta property="belongs-to-collection" id="s">Clásicos</meta><meta refines="#s" property="collection-type">series</meta><meta refines="#s" property="group-position">1</meta></metadata><manifest>{items}<item id="cov" href="cover.png" media-type="image/png" properties="cover-image"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest><spine>{"".join(f"""<itemref idref="c{i}"/>""" for i in range(3))}</spine></package>')
    z.writestr('OEBPS/nav.xhtml', '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>' + ''.join(f'<li><a href="c{i}.xhtml">{t}</a></li>' for i, (t, _) in enumerate(CH)) + '</ol></nav></body></html>')
    z.writestr('OEBPS/cover.png', png(200, 300, 1))
    for i, (t, ps) in enumerate(CH):
        z.writestr(f'OEBPS/c{i}.xhtml', f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{t}</title></head><body><h1>{t}</h1>' + ''.join(f'<p>{p}</p>' for p in ps) + '<script>parent.HACK=1</script></body></html>')

fb2 = '<?xml version="1.0" encoding="utf-8"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink"><description><title-info><author><first-name>Miguel</first-name><last-name>de Cervantes</last-name></author><book-title>Quijote FB2</book-title><lang>es</lang></title-info></description><body>' + ''.join(f'<section><title><p>{t}</p></title>' + ''.join(f'<p>{p}</p>' for p in ps) + '</section>' for t, ps in CH) + '</body></FictionBook>'
(OUT / 'quijote.fb2').write_text(fb2, 'utf8')
with zipfile.ZipFile(OUT / 'quijote.fb2.zip', 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('quijote.fb2', fb2)

W = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
with zipfile.ZipFile(OUT / 'quijote.docx', 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('[Content_Types].xml', '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
    z.writestr('_rels/.rels', '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
    z.writestr('word/styles.xml', f'<w:styles {W}><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style></w:styles>')
    z.writestr('word/_rels/document.xml.rels', '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>')
    z.writestr('docProps/core.xml', '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Quijote DOCX</dc:title><dc:creator>Miguel de Cervantes</dc:creator></cp:coreProperties>')
    z.writestr('word/document.xml', f'<w:document {W}><w:body>' + ''.join(f'<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>{t}</w:t></w:r></w:p>' + ''.join(f'<w:p><w:r><w:t>{p}</w:t></w:r></w:p>' for p in ps) for t, ps in CH) + '</w:body></w:document>')

with zipfile.ZipFile(OUT / 'quijote.odt', 'w', zipfile.ZIP_DEFLATED) as z:
    ns = 'xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:meta="urn:oasis:names:tc:opendocument:xmlns:meta:1.0"'
    z.writestr('mimetype', 'application/vnd.oasis.opendocument.text')
    z.writestr('meta.xml', f'<office:document-meta {ns}><office:meta><dc:title>Quijote ODT</dc:title><meta:initial-creator>Miguel de Cervantes</meta:initial-creator></office:meta></office:document-meta>')
    z.writestr('content.xml', f'<office:document-content {ns}><office:automatic-styles><style:style style:name="T1" style:family="text"><style:text-properties fo:font-weight="bold"/></style:style></office:automatic-styles><office:body><office:text>' + ''.join(f'<text:h text:outline-level="1">{t}</text:h>' + ''.join(f'<text:p><text:span text:style-name="T1">{p[:9]}</text:span>{p[9:]}</text:p>' for p in ps) for t, ps in CH) + '</office:text></office:body></office:document-content>')

esc = lambda s: ''.join(c if ord(c) < 128 else f"\\'{c.encode('cp1252').hex()}" for c in s)
(OUT / 'quijote.rtf').write_text('{\\rtf1\\ansi\\ansicpg1252{\\fonttbl{\\f0 Arial;}}{\\info{\\title Quijote RTF}{\\author Miguel de Cervantes}}' + ''.join(f'\\pard\\outlinelevel0 {{\\b {esc(t)}}}\\par\n' + ''.join(f'\\pard {esc(p)}\\par\n' for p in ps) for t, ps in CH) + '\\u8212?fin\\par}', 'ascii')

pics = [(f'p{i}.PNG' if i == 2 else f'p{i}.png', png(240, 340, i)) for i in range(1, 6)]
with zipfile.ZipFile(OUT / 'comic.cbz', 'w') as z:
    [z.writestr(n, d) for n, d in pics]
with tarfile.open(OUT / 'comic.cbt', 'w') as t:
    for n, d in pics:
        i = tarfile.TarInfo(n); i.size = len(d); t.addfile(i, io.BytesIO(d))


# páginas dobles, como en un libro escaneado
with zipfile.ZipFile(OUT / 'doble.cbz', 'w') as z:
    for i in range(1, 4):
        z.writestr(f'd{i}.png', png(240 if i == 1 else 500, 340, i))


def rar4(files):  # RAR 4 sin comprimir
    def block(kind, flags, body, data=b''):
        h = struct.pack('<BHH', kind, flags, 7 + len(body)) + body
        return struct.pack('<H', binascii.crc32(h) & 0xffff) + h + data
    out = b'Rar!\x1a\x07\0' + block(0x73, 0, b'\0' * 6)
    for n, d in files:
        out += block(0x74, 0x8000, struct.pack('<IIBIIBBHI', len(d), len(d), 2, zlib.crc32(d), 0x5a000000, 20, 0x30, len(n), 0x20) + n.encode(), d)
    return out + block(0x7b, 0x4000, b'')


(OUT / 'comic.cbr').write_bytes(rar4(pics))

# MOBI 6 sin comprimir
text = ('<html><head></head><body>' + html.replace('<h1>', '<mbp:pagebreak/><h1>') + '</body></html>').encode()
recs = [text[i:i + 4096] for i in range(0, len(text), 4096)]
title = b'Quijote MOBI'
exth = b''.join(struct.pack('>II', k, 8 + len(v)) + v for k, v in [(100, b'Miguel de Cervantes'), (503, title)])
exth = b'EXTH' + struct.pack('>II', 12 + len(exth), 2) + exth
exth += b'\0' * (-len(exth) % 4)
mh = bytearray(232)
mh[0:4] = b'MOBI'
for off, v in [(4, 232), (8, 2), (12, 65001), (16, 1), (20, 6), (64, len(recs) + 1), (68, 16 + 232 + len(exth)), (72, len(title)), (76, 10), (88, 6), (92, len(recs) + 1), (112, 0x40), (228, 0xffffffff)]:
    struct.pack_into('>I', mh, off, v)
for off in range(24, 64, 4): struct.pack_into('>I', mh, off, 0xffffffff)
r0 = struct.pack('>HHIHHHH', 1, 0, len(text), len(recs), 4096, 0, 0) + bytes(mh) + exth + title + b'\0' * 8
allr = [r0, *recs]
off, idx = 78 + 8 * len(allr) + 2, b''
for i, r in enumerate(allr):
    idx += struct.pack('>II', off, i); off += len(r)
(OUT / 'quijote.mobi').write_bytes(struct.pack('>32sHHIIIIII4s4sIIH', b'quijote', 0, 0, 0, 0, 0, 0, 0, 0, b'BOOK', b'MOBI', 0, 0, len(allr)) + idx + b'\0\0' + b''.join(allr))

(OUT / 'doble.html').write_text('<meta charset=utf-8><title>Doble</title><style>@page{size:A4 landscape;margin:12mm}div{columns:2;column-gap:30mm;height:180mm;column-fill:auto;break-after:page;overflow:hidden;font:15px serif}</style>' + ''.join('<div>' + ''.join(f'<p>Hoja {n}, párrafo {i}. {P[i % 3]}</p>' for i in range(22)) + '</div>' for n in (1, 2, 3)), 'utf8')
# Opcionales: PDF con Edge o Chrome, y CB7 con 7-Zip
for exe in [r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe', shutil.which('google-chrome') or '', shutil.which('chromium') or '']:
    if exe and pathlib.Path(exe).exists():
        for name in ('quijote', 'doble'):
            subprocess.run([exe, '--headless', '--disable-gpu', f'--print-to-pdf={OUT / (name + ".pdf")}', '--no-pdf-header-footer', (OUT / f'{name}.html').as_uri()], check=False, capture_output=True, timeout=60)
        break
z7 = shutil.which('7z') or r'C:\Program Files\7-Zip\7z.exe'
if pathlib.Path(z7).exists():
    tmp = OUT / '_t'; tmp.mkdir(exist_ok=True)
    for n, d in pics: (tmp / n).write_bytes(d)
    (OUT / 'comic.cb7').unlink(missing_ok=True)
    subprocess.run([z7, 'a', str(OUT / 'comic.cb7'), str(tmp / '*')], capture_output=True)
    shutil.rmtree(tmp)
for extra in sys.argv[1:]:  # p. ej. un .djvu
    shutil.copy(extra, OUT)
print('\n'.join(f'{p.name} {p.stat().st_size}' for p in sorted(OUT.iterdir())))

# DOC hecho con Word: no hay forma sencilla de crear uno aquí
shutil.copy(pathlib.Path(__file__).resolve().parent.parent / 'tests/fixtures/quijote.doc', OUT / 'quijote.doc')

# CHM: con el compilador de Free Pascal, si está (en Ubuntu, paquete fp-utils)
chmcmd = next(iter(sorted(glob.glob('/usr/bin/chmcmd*') + glob.glob('/usr/lib/fpc/*/chmcmd'))), None)
if chmcmd:
    with tempfile.TemporaryDirectory() as t:
        t = pathlib.Path(t)
        page = lambda title, body: f'<html><head><meta http-equiv="Content-Type" content="text/html; charset=windows-1252"><title>{title}</title></head><body><h1>{title}</h1>{body}</body></html>'.encode('cp1252')
        (t / 'uno.htm').write_bytes(page('Inicio', '<p>En un lugar de la Mancha, salpicón las más noches</p><a href="Dos.htm#p2990">seguir</a>'))
        (t / 'dos.htm').write_bytes(page('Capítulo dos', '<img src="punto.png">' + ''.join(f'<p id="p{i}">Párrafo {i} con eñe</p>' for i in range(3000))))
        (t / 'tres.htm').write_bytes(page('Capítulo tres', '<p>Fin</p>'))
        (t / 'punto.png').write_bytes(base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='))
        item = lambda n, f: f'<LI> <OBJECT type="text/sitemap"><param name="Name" value="{n}"><param name="Local" value="{f}"></OBJECT>'
        (t / 'a.hhc').write_bytes(f'<HTML><BODY><UL>{item("Inicio", "uno.htm")}{item("Capítulo dos", "dos.htm")}<UL>{item("Capítulo tres", "tres.htm")}</UL></UL></BODY></HTML>'.encode('cp1252'))
        (t / 'a.hhp').write_text('[OPTIONS]\nCompiled file=ayuda.chm\nContents file=a.hhc\nDefault topic=uno.htm\nLanguage=0xc0a\nTitle=Ayuda de prueba\n\n[FILES]\nuno.htm\ndos.htm\ntres.htm\npunto.png\n')
        print(subprocess.run([chmcmd, 'a.hhp'], cwd=t, capture_output=True, text=True).stdout[-600:])
        shutil.copy(t / 'ayuda.chm', OUT / 'ayuda.chm')
