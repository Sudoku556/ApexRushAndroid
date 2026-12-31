import sys, zipfile

base, dex, out = sys.argv[1:4]
src = zipfile.ZipFile(base)
zf = zipfile.ZipFile(out, 'w')

def add(name, data, stored):
    zi = zipfile.ZipInfo(name, date_time=(2020, 1, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
    if stored:
        off = zf.fp.tell() + 30 + len(name.encode('utf-8'))
        zi.extra = b'\x00' * ((-off) % 4)
    zf.writestr(zi, data)

for info in src.infolist():
    if info.filename.endswith('/'):
        continue
    add(info.filename, src.read(info.filename), info.compress_type == zipfile.ZIP_STORED)
add('classes.dex', open(dex, 'rb').read(), False)
zf.close()
print('packed', out)
