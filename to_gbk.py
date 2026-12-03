import sys
src, dst = sys.argv[1], sys.argv[2]
text = open(src, encoding='utf-8').read().replace('\r\n', '\n')
data = text.replace('\n', '\r\n').encode('gbk')   # strict: fails on chars not in GBK
# DBCS trail bytes that would turn into cmd metacharacters if the console code page were not 936
bad = []
i = 0
while i < len(data):
    b = data[i]
    if b >= 0x81:
        t = data[i+1]
        if t in (0x5E, 0x7C):
            bad.append((i, data[i:i+2].decode('gbk')))
        i += 2
    else:
        i += 1
if bad:
    print('BAD trail bytes:', bad); sys.exit(1)
open(dst, 'wb').write(data)
print('ok', len(data), 'bytes; non-ascii lines:', sum(1 for l in text.split('\n') if any(ord(c) > 127 for c in l)))
