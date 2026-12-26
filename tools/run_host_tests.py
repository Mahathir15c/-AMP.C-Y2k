#!/usr/bin/env python3
"""Runs every host test of this repository and writes a PASS / FAIL / SKIP report. Exit code 1 if anything FAILS.
usage (project root): python3 tools/run_host_tests.py [report.md]
Needs: g++, gcc, a JDK 17+, node, ffmpeg, numpy, soundfile, org.json (apt: libandroid-json-org-java), an android.jar.
env: ANDROID_JAR (default $ANDROID_HOME/platforms/android-36), JSON_JAR, AMPC_OADEC (prebuilt host oadec),
     AMPC_FFMPEG_HOST (prebuilt host librempeg prefix). Without the last two they are built from the pinned commits.
This runs on the build machine only. It says nothing about behaviour on an Android device."""
import glob, os, re, shutil, subprocess, sys, tempfile, time, socket

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
W = tempfile.mkdtemp(prefix='ampc-tests-')
CPP = ROOT + '/app/src/main/cpp'
JAVA = ROOT + '/app/src/main/java'
NT = ROOT + '/tools/native-tests'
DT = ROOT + '/tools/desktop-tests'
JSON = os.environ.get('JSON_JAR', '/usr/share/java/json-android.jar')
SDK = os.environ.get('ANDROID_HOME', '')
AJAR = os.environ.get('ANDROID_JAR') or (SDK + '/platforms/android-36/android.jar')
if not os.path.exists(AJAR):
    AJAR = '/usr/lib/android-sdk/platforms/android-23/android.jar'
RESULTS = []


def run(cmd, cwd=W, timeout=900, env=None):
    e = dict(os.environ, **(env or {}))
    try:
        p = subprocess.run(cmd, cwd=cwd, env=e, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout, errors='replace', text=True)
    except FileNotFoundError as x:
        return 127, str(x)
    except subprocess.TimeoutExpired:
        return 124, 'timed out'
    return p.returncode, '\n'.join(l for l in p.stdout.splitlines() if not l.startswith('Picked up '))


def record(name, status, detail=''):
    RESULTS.append((name, status, detail))
    print('%-5s %-38s %s' % (status, name, detail[:150]), flush=True)


def judge(name, rc, out, must=None):
    ok = rc == 0 and (must is None or must in out)
    lines = [l for l in out.splitlines() if l.strip()]
    bad = [l for l in lines if re.search(r'FAIL|error:|Exception', l)]
    record(name, 'PASS' if ok else 'FAIL', (lines[-1] if lines else '') if ok else 'rc=%d %s' % (rc, ' / '.join((bad or lines)[:3])))
    if not ok:
        print(out[-2500:])
    return ok


def native(name, must, src=None, flags=(), args=()):
    exe = W + '/' + re.sub(r'\W', '_', name)
    rc, out = run(['g++', '-std=c++17', '-O2', *flags, '-I', CPP + '/aura', src or NT + '/' + name.split()[0] + '.cpp', '-o', exe, '-pthread'])
    if rc == 0:
        rc, out = run([exe, *args])
    judge(name, rc, out, must)


def java(name, sources, args=(), must=None, cp_extra=(), props=()):
    out_dir = W + '/j_' + name
    cp = ':'.join([JSON, AJAR, *cp_extra])
    rc, out = run(['javac', '-nowarn', '-proc:none', '-encoding', 'utf-8', '-d', out_dir, '-sourcepath', JAVA + ':' + DT, '-cp', cp, *sources])
    if rc:
        if 'android-23' in AJAR and re.search(r'(Engine|Main|Integ)\.java.*cannot find symbol', out):
            record(name, 'SKIP', 'needs android.jar API 34+ (only API 23 found); runs in Colab / CI')
        else:
            judge(name, rc, out)
        return None
    pkg = 'com.aura.player.' if os.path.exists(out_dir + '/com/aura/player/' + name + '.class') else ''
    rc, out = run(['java', *props, '-cp', out_dir + ':' + cp, pkg + name, *args])
    if must is not False:
        judge(name, rc, out, must)
    return rc, out


def src(*names):
    return [JAVA + '/com/aura/player/%s.java' % n for n in names]


def native_tests():
    for name, mark in (('test_core', 'ALL NATIVE CORE TESTS PASSED'), ('test_amp360', 'ALL AMP360 TESTS PASSED'),
                       ('test_space', 'ALL SPACE TESTS PASSED'), ('test_dsp', 'ALL DSP TESTS PASSED'), ('test_fx', 'ALL FX TESTS PASSED'),
                       ('test_lab', 'ALL LAB TESTS PASSED'), ('test_reverb8d', 'ALL OK'), ('test_stage', 'ALL OK'),
                       ('test_uac', 'ALL UAC TESTS PASSED'), ('test_usb_ring', None), ('test_usb_dsp', None)):
        native(name, mark)
    for name, mark in (('test_dsp', 'ALL DSP TESTS PASSED'), ('test_fx', 'ALL FX TESTS PASSED'), ('test_lab', 'ALL LAB TESTS PASSED')):
        native(name + ' +ASan/UBSan', mark, flags=('-g', '-fsanitize=address,undefined'))


def sofa_test():
    m = CPP + '/mysofa'
    d = W + '/mysofa'
    os.makedirs(d, exist_ok=True)
    files = sorted(glob.glob(m + '/hrtf/*.c') + glob.glob(m + '/hdf/*.c') + glob.glob(m + '/resampler/*.c'))
    objs = []
    for f in files:   # C sources are compiled with the C compiler, with the same definitions as CMakeLists.txt
        o = '%s/%d.o' % (d, len(objs))
        rc, out = run(['gcc', '-O2', '-w', '-D_GNU_SOURCE', '-DOUTSIDE_SPEEX', '-DRANDOM_PREFIX=mysofa', '-DFLOATING_POINT',
                       '-I', m, '-I', m + '/hrtf', '-c', f, '-o', o])
        if rc:
            return judge('test_sofa', rc, out)
        objs.append(o)
    rc, out = run(['g++', '-std=c++17', '-O2', NT + '/test_sofa.cpp', *objs, '-lz', '-lm', '-o', W + '/test_sofa'])
    if rc == 0:
        rc, out = run([W + '/test_sofa', DT + '/fixtures/sofa/MIT_KEMAR_normal_pinna.sofa'])
    judge('test_sofa', rc, out, 'ALL SOFA TESTS PASSED')
    exe = W + '/render_amp360'
    rc, out = run(['g++', '-std=c++17', '-O2', '-I', CPP + '/aura', ROOT + '/tools/render_amp360.cpp', *objs, '-lz', '-lm', '-o', exe])
    if rc == 0:
        rc, out = run(['ffmpeg', '-v', 'error', '-y', '-f', 'lavfi', '-i', 'anoisesrc=d=3:r=48000:a=0.2', '-ac', '6', '-c:a', 'pcm_s24le', W + '/in51.wav'])
    if rc == 0:
        rc, out = run([exe, W + '/in51.wav', W + '/out.wav'])
    if rc == 0:
        rc, out = run([sys.executable, ROOT + '/tools/compare_renders.py', W + '/out.wav', W + '/out.wav', W + '/cmp.png'])
    judge('render_amp360 + compare_renders', rc, out, 'plot:')


def ffdec_test():
    prefix = os.environ.get('AMPC_FFMPEG_HOST')
    if not prefix:
        prefix = W + '/ffhost'
        rc, out = run(['bash', ROOT + '/tools/ffmpeg/build_ffmpeg.sh', prefix], timeout=2400, env={'FFMPEG_SRC': W + '/librempeg'})
        if rc:
            return judge('librempeg host build', rc, out)
    tone = 'sine=f=%d:r=48000:d=3'
    cmd = ['ffmpeg', '-v', 'error', '-y']
    for f in (300, 400, 500, 60, 700, 800):
        cmd += ['-f', 'lavfi', '-i', tone % f]
    cmd += ['-filter_complex', 'join=inputs=6:channel_layout=5.1(side):map=0.0-FL|1.0-FR|2.0-FC|3.0-LFE|4.0-SL|5.0-SR[a]', '-map', '[a]']
    files = []
    for name, enc in (('a.eac3', ['eac3']), ('a.ac3', ['ac3']), ('a.thd', ['truehd', '-strict', '-2']), ('b.m4a', ['eac3', '-f', 'mp4']), ('a.mka', ['eac3'])):
        rc, out = run([*cmd, '-c:a', *enc, W + '/' + name])
        if rc:
            return judge('test_ffdec', rc, out)
        files.append(W + '/' + name)
    libs = [prefix + '/lib/lib%s.a' % n for n in ('avformat', 'avcodec', 'avfilter', 'avutil')]
    rc, out = run(['g++', '-std=c++17', '-O2', '-I', CPP + '/ampcff', '-I', prefix + '/include', NT + '/test_ffdec.cpp', *libs,
                   '-lm', '-lz', '-pthread', '-o', W + '/test_ffdec'])
    if rc == 0:
        rc, out = run([W + '/test_ffdec', *files])
    judge('test_ffdec', rc, out, 'ALL FFDEC TESTS PASSED')
    record('AC-4 decoding', 'SKIP', 'no AC-4 test stream exists here: UNTESTED')


def objstream_test():
    oadec = os.environ.get('AMPC_OADEC')
    if oadec:
        record('oadec host binary', 'INFO', 'prebuilt ' + oadec)
    else:
        oadec = W + '/oadec'
        rc, out = run(['bash', ROOT + '/tools/oadec/build_oadec.sh', oadec], timeout=2400, env={'OADEC_SRC': W + '/oadec-src'})
        if not judge('oadec host build (pinned Rust)', rc, out):
            return
    java('ObjStreamTest', [DT + '/ObjStreamTest.java', *src('ObjStream', 'Adm', 'Wav')], [oadec, DT + '/fixtures/atmos'],
         'ALL OBJECT STREAM TESTS PASSED')


def addon_test():
    music = W + '/music'
    os.makedirs(music + '/Album', exist_ok=True)
    for n in ('Test Artist - First Song', 'Test Artist - Second Tune'):
        shutil.copy(DT + '/fixtures/t16.flac', music + '/Album/%s.flac' % n)
    procs, urls = [], []
    for key in ('', 'SECRET'):
        s = socket.socket(); s.bind(('127.0.0.1', 0)); port = s.getsockname()[1]; s.close()
        procs.append(subprocess.Popen([sys.executable, ROOT + '/addon-sdk/reference_server.py', music, '--port', str(port), '--key', key],
                                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
        urls.append('http://127.0.0.1:%d' % port)
    time.sleep(1.5)
    try:
        java('AddonTest', [DT + '/AddonTest.java'], urls, 'ADD-ON TESTS PASSED', props=('-Dhttp.proxyHost=', '-Dhttps.proxyHost='))
    finally:
        for p in procs:
            p.terminate()


def file_tests():
    """Tests that write files which are then checked from Python."""
    import numpy as np, soundfile as sf
    d = W + '/files'
    os.makedirs(d, exist_ok=True)
    x = (np.random.default_rng(1).integers(-8000, 8000, (48000, 2)) / 32768.0).astype('float32')
    for name in ('t.wav', 'tag.wav'):
        sf.write(d + '/' + name, x, 48000, subtype='PCM_16')
    r = java('WavTest', [DT + '/WavTest.java', *src('Wav')], [d + '/t.wav'], False)
    if r:
        same = r[0] == 0 and np.array_equal(np.fromfile(d + '/t.wav.raw', '>f4').reshape(-1, 2), x)
        record('WavTest', 'PASS' if same else 'FAIL', 'decoded samples equal libsndfile' if same else r[1][-200:])
    r = java('TagTest', [DT + '/TagTest.java', *src('Wav')], [d + '/tag.wav'], False)
    if r:
        same = r[0] == 0 and np.array_equal(sf.read(d + '/tag.wav', dtype='float32')[0], x)
        record('TagTest', 'PASS' if same else 'FAIL', 'audio intact after three tag rewrites' if same else r[1][-200:])
    rc, out = run([sys.executable, DT + '/dsd_gen.py'], cwd=d)
    if rc:
        return judge('DsdTest', rc, out)
    r = java('DsdTest', [DT + '/DsdTest.java', *src('Dsd')], [d + '/t.dsf', d + '/t.dff'], False)
    if r:
        rc, out = run([sys.executable, DT + '/dsd_check.py'], cwd=d)
        judge('DsdTest', r[0] or rc or int('False' in out), r[1] + '\n' + out)


def java_tests():
    for n in ('AdmTest', 'AdvTest', 'AiPlanTest', 'AudioFileProbeTest', 'BtTest', 'LyrTest', 'Og67Test', 'Og68Test', 'ShufTest',
              'TidalJsonTest', 'TidalTest', 'Upd104Test', 'UpdTest', 'UsbDescPickTest', 'UsbDescTest', 'UsbProfileTest',
              'BpvTest', 'DriftTest', 'HeadMathTest'):
        extra = src('Adm', 'Downmix', 'Wav') if n == 'AdmTest' else src('HeadMath') if n == 'HeadMathTest' else []
        java(n, [DT + '/%s.java' % n, *extra])
    java('IntegTest', [DT + '/IntegTest.java'], [DT + '/fixtures'])
    r = java('SrcTest', [DT + '/SrcTest.java'], must=False)
    if r:
        record('SrcTest', 'INFO' if r[0] == 0 else 'FAIL', 'runs; prints levels, has no assertions')
    addon_test()
    file_tests()
    rc, out = run(['sh', DT + '/run_js_tests.sh'], env={'ANDROID_JAR': AJAR, 'JSON': JSON, 'OUT': W + '/js'})
    judge('run_js_tests.sh (JsTest, SubsonicTest)', rc, out, 'SUBSONIC TESTS PASSED')
    record('RealSflxTest', 'SKIP', 'needs real third-party .sflx packages, which are not in the repository')


def script_tests():
    for name, cmd in (('prelude.js syntax', ['node', '--check', ROOT + '/app/src/main/assets/ampc/prelude.js']),
                      ('og48_bridge_smoke.js', ['node', DT + '/og48_bridge_smoke.js']),
                      ('og48_bridge_smoke_v2.js', ['node', DT + '/og48_bridge_smoke_v2.js']),
                      ('slider_gesture_test.py', [sys.executable, DT + '/slider_gesture_test.py'])):
        rc, out = run(cmd, cwd=ROOT)
        judge(name, rc, out)


# Never yet run against a real android-36 stub jar, so a failure is reported as FAIL but does not stop a build.
NONBLOCKING = ('BpvTest', 'DriftTest', 'IntegTest', 'SrcTest')


def build_tests():
    env = dict(l.split('=', 1) for l in open(ROOT + '/tools/versions.env').read().split() if re.match(r'[A-Z_]+=', l))
    wf = open(ROOT + '/.github/workflows/build-apk.yml').read()
    gradle = open(ROOT + '/app/build.gradle').read()
    same = 'tools/versions.env' in wf and 'tools/versions.env' in gradle and env['ANDROID_NDK_VERSION'] not in wf + gradle and env['RUST_VERSION'] not in wf
    record('one source of pinned versions', 'PASS' if same else 'FAIL', 'RUST %s, NDK %s' % (env['RUST_VERSION'], env['ANDROID_NDK_VERSION']))
    if shutil.which('clang') and shutil.which('ld.lld'):
        rc, out = run([sys.executable, ROOT + '/tools/test_verify_apk.py'])
        judge('verify_apk.py', rc, out, 'VERIFY_APK TESTS PASSED')
    else:
        record('verify_apk.py', 'SKIP', 'needs clang and lld to make test ELF files')


def main():
    for f in (build_tests, native_tests, sofa_test, ffdec_test, objstream_test, java_tests, script_tests):
        try:
            f()
        except Exception as x:      # a broken step must show up as a failure, not end the report
            record(f.__name__, 'FAIL', repr(x))
    count = {k: sum(1 for r in RESULTS if r[1] == k) for k in ('PASS', 'FAIL', 'SKIP', 'INFO')}
    text = ['# Host test report', '', 'android.jar: ' + AJAR, ' '.join('%s=%d' % kv for kv in count.items()), '',
            '| Test | Result | Detail |', '|---|---|---|']
    text += ['| %s | %s | %s |' % (n, s, d.replace('|', '/')[:160]) for n, s, d in RESULTS]
    if len(sys.argv) > 1:
        open(sys.argv[1], 'w').write('\n'.join(text) + '\n')
    print('\n' + text[3])
    shutil.rmtree(W, ignore_errors=True)
    sys.exit(1 if any(s == 'FAIL' and n not in NONBLOCKING for n, s, _ in RESULTS) else 0)


if __name__ == '__main__':
    main()
