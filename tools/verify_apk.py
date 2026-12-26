#!/usr/bin/env python3
"""Static check of the native libraries inside a built APK (no device, no NDK needed).
usage: python3 tools/verify_apk.py app.apk [report.md]
Checks for arm64-v8a: every required .so is present, is a 64-bit AArch64 ELF, has 16 KB aligned LOAD segments, exports the
JNI symbols that the Java classes declare, and libampoadec.so is an Android executable. PASS here does NOT mean it runs."""
import io, os, re, struct, sys, zipfile

ABI = 'arm64-v8a'
# library -> Java class whose native methods it must export (None: presence and format only)
LIBS = {'libaura_native.so': 'Nat', 'libampcff.so': 'FfDec', 'libampoadec.so': None, 'libampcjs.so': 'JsEngine',
        'libonnxruntime.so': None, 'libonnxruntime4j_jni.so': None}
OURS = ('libaura_native.so', 'libampcff.so', 'libampoadec.so', 'libampcjs.so')


def elf(b):
    """(machine, type, load alignments, interpreter, exported symbol names) of a little-endian ELF64."""
    if len(b) < 64 or b[:4] != b'\x7fELF' or b[4] != 2 or b[5] != 1:
        raise ValueError('not a 64-bit little-endian ELF')
    etype, machine = struct.unpack_from('<HH', b, 16)
    phoff, shoff = struct.unpack_from('<QQ', b, 32)
    phsize, phnum, shsize, shnum = struct.unpack_from('<HHHH', b, 54)
    aligns, interp = [], None
    for i in range(phnum):
        ptype, _, off, _, _, filesz, _, align = struct.unpack_from('<IIQQQQQQ', b, phoff + i * phsize)
        if ptype == 1:
            aligns.append(align)
        if ptype == 3:
            interp = b[off:off + filesz].rstrip(b'\0').decode()
    sec = [struct.unpack_from('<IIQQQQIIQQ', b, shoff + i * shsize) for i in range(shnum)]
    names = set()
    for s in sec:
        if s[1] == 11:   # SHT_DYNSYM
            strtab = sec[s[6]]
            for at in range(s[4], s[4] + s[5], 24):
                nm, info, _, shndx = struct.unpack_from('<IBBH', b, at)
                if shndx and info >> 4 in (1, 2):
                    p = strtab[4] + nm
                    names.add(b[p:b.index(b'\0', p)].decode())
    return machine, etype, aligns, interp, names


def declared(root, cls):
    s = open('%s/app/src/main/java/com/aura/player/%s.java' % (root, cls), encoding='utf-8').read()
    s = re.sub(r'//[^\n]*|/\*.*?\*/', '', s, flags=re.S)
    return set(re.findall(r'\bnative\s+[\w\[\].]+\s+(\w+)\s*\(', s))


def check(apk, root):
    z = zipfile.ZipFile(apk)
    res = []
    for lib, cls in LIBS.items():
        path = 'lib/%s/%s' % (ABI, lib)
        if path not in z.namelist():
            res.append((lib, False, 'missing from ' + ABI))
            continue
        try:
            machine, etype, aligns, interp, names = elf(z.read(path))
            bad = []
            if machine != 183:
                bad.append('not AArch64 (machine %d)' % machine)
            if lib in OURS and (not aligns or min(aligns) < 0x4000):
                bad.append('LOAD alignment below 16 KB: %s' % [hex(a) for a in aligns])
            if lib == 'libampoadec.so' and interp != '/system/bin/linker64':
                bad.append('not an Android executable (interpreter %s)' % interp)
            if cls:
                need = declared(root, cls)
                have = {m.group(1) for m in (re.match('Java_com_aura_player_%s_(\\w+)' % cls, n) for n in names) if m}
                if not need or need - have:
                    bad.append('missing JNI exports: %s' % (sorted(need - have) or 'no natives found in ' + cls))
            res.append((lib, not bad, '; '.join(bad) or '%d bytes' % z.getinfo(path).file_size))
        except Exception as x:
            res.append((lib, False, 'unreadable: %r' % x))
    return res


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    res = check(sys.argv[1], os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')))
    text = ['# APK native library check (%s)' % ABI, '', '| Library | Result | Detail |', '|---|---|---|']
    text += ['| %s | %s | %s |' % (n, 'PASS' if ok else 'FAIL', d) for n, ok, d in res]
    text += ['', 'Device behaviour (install, start, Atmos playback): NOT TESTED by this check.']
    print('\n'.join(text))
    if len(sys.argv) == 3:
        open(sys.argv[2], 'w').write('\n'.join(text) + '\n')
    sys.exit(0 if all(ok for _, ok, _ in res) else 1)


if __name__ == '__main__':
    main()
