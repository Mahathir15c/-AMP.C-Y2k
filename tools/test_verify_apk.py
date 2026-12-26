#!/usr/bin/env python3
"""Checks verify_apk.py with real AArch64 ELF files made by clang + lld from empty stubs. These are not the app's libraries."""
import os, subprocess, sys, tempfile, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import verify_apk as v

root = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
w = tempfile.mkdtemp()


def build(name, symbols, extra=(), page=16384):
    open(w + '/s.c', 'w').write(''.join('void %s(void){}\n' % s for s in symbols) or 'int x;')
    subprocess.run(['clang', '--target=aarch64-linux-gnu', '-nostdlib', '-fuse-ld=lld', '-Wl,-z,max-page-size=%d' % page, *extra,
                    w + '/s.c', '-o', w + '/' + name], check=True)
    return w + '/' + name


def apk(skip=(), wrong_page=False, drop_symbol=False):
    p = w + '/t.apk'
    with zipfile.ZipFile(p, 'w') as z:
        for lib, cls in v.LIBS.items():
            if lib in skip:
                continue
            syms = sorted('Java_com_aura_player_%s_%s' % (cls, n) for n in v.declared(root, cls)) if cls else []
            if drop_symbol and lib == 'libampcff.so':
                syms = syms[1:]
            extra = ['-pie', '-Wl,--dynamic-linker=/system/bin/linker64', '-Wl,-e,0'] if lib == 'libampoadec.so' else ['-shared']
            z.write(build(lib, syms, extra, 4096 if wrong_page and lib == 'libaura_native.so' else 16384), 'lib/arm64-v8a/' + lib)
    return {n: ok for n, ok, _ in v.check(p, root)}


fails = 0
for what, result, bad in (('complete APK passes', apk(), []), ('missing decoder is caught', apk(skip=('libampoadec.so',)), ['libampoadec.so']),
                          ('4 KB alignment is caught', apk(wrong_page=True), ['libaura_native.so']),
                          ('missing JNI symbol is caught', apk(drop_symbol=True), ['libampcff.so'])):
    ok = sorted(n for n, r in result.items() if not r) == bad
    fails += not ok
    print(('PASS ' if ok else 'FAIL ') + what)
print('VERIFY_APK TESTS PASSED' if not fails else 'VERIFY_APK TESTS FAILED')
sys.exit(fails)
