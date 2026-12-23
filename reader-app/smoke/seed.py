"""시험용 책을 만들어 앱 저장 위치 모양의 tar 로 묶는다. 글은 여기서 지어낸 것이다."""
import io, json, tarfile, zipfile
from xml.sax.saxutils import escape

para = '아침 창가에 앉아 천천히 책장을 넘기면 하루가 조금 느긋해집니다. 이 문장은 화면을 시험하려고 적어 둔 글입니다. '
def ch(n):
    body = f'<h2 id="c{n}">{n}장. 시험 장 제목</h2>' + ''.join(f'<p>{i}번 문단. {para * 3}</p>' for i in range(1, 13))
    body += '<table border="1"><tr><th>항목</th><th>값</th></tr><tr><td>가</td><td>1</td></tr></table>'
    return f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>{n}</title></head><body>{body}</body></html>'
b = io.BytesIO()
with zipfile.ZipFile(b, 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('mimetype', 'application/epub+zip')
    z.writestr('META-INF/container.xml', '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="O/c.opf"/></rootfiles></container>')
    items = ''.join(f'<item id="c{n}" href="c{n}.xhtml" media-type="application/xhtml+xml"/>' for n in (1, 2, 3))
    refs = ''.join(f'<itemref idref="c{n}"/>' for n in (1, 2, 3))
    z.writestr('O/c.opf', f'<package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>시험 책</dc:title></metadata><manifest><item id="n" href="t.ncx" media-type="application/x-dtbncx+xml"/>{items}</manifest><spine toc="n">{refs}</spine></package>')
    pts = ''.join(f'<navPoint id="n{n}"><navLabel><text>{n}장. 시험 장 제목</text></navLabel><content src="c{n}.xhtml#c{n}"/></navPoint>' for n in (1, 2, 3))
    z.writestr('O/t.ncx', f'<?xml version="1.0"?><!DOCTYPE ncx PUBLIC "-//NISO//DTD ncx 2005-1//EN" "http://www.daisy.org/z3986/2005/ncx-2005-1.dtd"><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>{pts}</navMap></ncx>')
    for n in (1, 2, 3):
        z.writestr(f'O/c{n}.xhtml', ch(n))

objs = [b'<</Type/Catalog/Pages 2 0 R>>', b'<</Type/Pages/Count 2/Kids[3 0 R 4 0 R]>>']
objs += [b'<</Type/Page/Parent 2 0 R/MediaBox[0 0 400 600]/Contents 5 0 R/Resources<</Font<</F 6 0 R>>>>>>'] * 2
s = b'BT /F 40 Tf 60 400 Td (PDF TEST) Tj ET'
objs += [b'<</Length %d>>stream\n%s\nendstream' % (len(s), s), b'<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>']
pdf, pos = b'%PDF-1.4\n', []
for i, o in enumerate(objs, 1):
    pos.append(len(pdf)); pdf += b'%d 0 obj%s endobj\n' % (i, o)
x = len(pdf)
pdf += b'xref\n0 %d\n0000000000 65535 f \n' % (len(objs) + 1) + b''.join(b'%010d 00000 n \n' % p for p in pos)
pdf += b'trailer<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF' % (len(objs) + 1, x)

books = [dict(id='aaaa', key='1권_시험', title='시험 책', kind='epub', stamp='1'), dict(id='bbbb', key='2권_문서', title='시험 문서', kind='pdf', stamp='1')]
prefs = f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"books\">{escape(json.dumps(books, ensure_ascii=False), {chr(34): '&quot;'})}</string></map>"
with tarfile.open('seed.tar', 'w') as t:
    for name, data in (('files/books/aaaa.epub', b.getvalue()), ('files/books/bbbb.pdf', pdf), ('shared_prefs/reader.xml', prefs.encode())):
        i = tarfile.TarInfo(name); i.size = len(data); i.mode = 0o660; t.addfile(i, io.BytesIO(data))

# '폴더 고르기' 시험용
name = '시험 책'.encode()
open('pick.pdf', 'wb').write(pdf)
def titled(t):
    o = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(b.getvalue())) as i, zipfile.ZipFile(o, 'w', zipfile.ZIP_DEFLATED) as z:
        for n in i.namelist():
            z.writestr(n, i.read(n).replace(name, t.encode()))
    return o.getvalue()
open('pick.epub', 'wb').write(titled('둘다 책'))
with zipfile.ZipFile('pick.zip', 'w') as z:
    z.writestr('00_README.md', 'x')
    z.writestr('04_EPUB/묶음.epub', titled('묶음 책'))
