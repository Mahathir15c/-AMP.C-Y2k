#!/usr/bin/env python3
"""OG68 STEM Lab model builder. Downloads the pinned HTDemucs ONNX export and rewrites its graph; weights are not retrained.

  1. cut the dense-DFT STFT / iSTFT out (the app does them with an FFT)
  2. run attention in blocks of 336 query rows
  3. make the segment length dynamic (7.8 s and 3.9 s from one file)
  4. store large weights as float16

usage: build_model.py OUT.onnx [CACHE_DIR]      needs: onnx==1.24.0 numpy
"""
import hashlib, os, sys, tempfile, urllib.request
import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper as nh
from onnx.utils import extract_model

BASE = 'https://github.com/hi-ogawa/demucs-onnx/releases/download/models-2026-07-11/'
FILES = {'htdemucs.onnx': '3cd5e05e5a28096c946e762c3214981a0952fc9be6c16390b6938dbe128caeee',
         'dft.bin': '80473321a5e43a947397e877d25bb4f0f5a0d5d55a577cfe731f3fd8b225bc38'}
BLOCK = 336
F = TensorProto.FLOAT


def sha(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for b in iter(lambda: f.read(1 << 20), b''):
            h.update(b)
    return h.hexdigest()


def fetch(cache):
    os.makedirs(cache, exist_ok=True)
    for name, want in FILES.items():
        p = os.path.join(cache, name)
        if not (os.path.exists(p) and sha(p) == want):
            print('downloading', name, flush=True)
            urllib.request.urlretrieve(BASE + name, p)
        if sha(p) != want:
            sys.exit('checksum mismatch: ' + name)


def cut_dft(src, dst):
    extract_model(src, dst, ['input', '/Cast_2_output_0'], ['/Add_3_output_0', '/Add_7_output_0'], check_model=False)
    m = onnx.load(dst)
    ren = {'input': 'mix', '/Cast_2_output_0': 'spec', '/Add_3_output_0': 'spec_out', '/Add_7_output_0': 'wave_out'}
    for n in m.graph.node:
        for lst in (n.input, n.output):
            for i, v in enumerate(lst):
                if v in ren: lst[i] = ren[v]
    shapes = {'mix': [1, 2, 343980], 'spec': [1, 4, 2048, 336], 'spec_out': [1, 4, 4, 2048, 336], 'wave_out': [1, 4, 2, 343980]}
    F = onnx.TensorProto.FLOAT
    for field in (m.graph.input, m.graph.output):
        names = [ren.get(v.name, v.name) for v in field]; del field[:]
        field.extend(onnx.helper.make_tensor_value_info(n, F, shapes[n]) for n in names)
    del m.graph.value_info[:]
    onnx.save(m, dst)
    onnx.checker.check_model(dst)


def chunk_attention(src, dst):
    MAX_Q = {'layers.': 2688, 'layers_t.': 1344}   # token counts at 7.8 s; shorter input leaves later blocks empty
    m = onnx.load(src); g = m.graph
    prod = {o: n for n in g.node for o in n.output}
    cons = {}
    for n in g.node:
        for i in n.input: cons.setdefault(i, []).append(n)
    def const(name, vals):
        g.initializer.append(helper.make_tensor(name, TensorProto.INT64, [len(vals)], vals)); return name
    axis = const('ca_axis', [2])
    plan, skip = {}, set()
    for sm in [n for n in g.node if n.op_type == 'Softmax']:
        qk = prod[sm.input[0]]; users = cons[sm.output[0]]
        assert qk.op_type == 'MatMul' and len(users) == 1 and users[0].op_type == 'MatMul' and len(cons[qk.output[0]]) == 1
        av = users[0]
        q = MAX_Q['layers_t.' if '/layers_t.' in sm.name else 'layers.']
        new, parts = [], []
        for i in range(q // BLOCK):
            t = f'{sm.name}_b{i}'
            new += [helper.make_node('Slice', [qk.input[0], const(t+'s', [i*BLOCK]), const(t+'e', [(i+1)*BLOCK if (i+1)*BLOCK < q else 2**62]), axis], [t+'_q'], name=t+'_slice'),
                    helper.make_node('MatMul', [t+'_q', qk.input[1]], [t+'_qk'], name=t+'_qkm'),
                    helper.make_node('Softmax', [t+'_qk'], [t+'_p'], name=t+'_sm', axis=-1),
                    helper.make_node('MatMul', [t+'_p', av.input[1]], [t+'_y'], name=t+'_pv')]
            parts.append(t+'_y')
        new.append(helper.make_node('Concat', parts, list(av.output), name=sm.name+'_join', axis=2))
        plan[av.name] = new; skip |= {qk.name, sm.name}
    nodes = []
    for n in g.node:
        if n.name in plan: nodes += plan[n.name]
        elif n.name not in skip: nodes.append(n)
    del g.node[:]; g.node.extend(nodes)
    onnx.save(m, dst); onnx.checker.check_model(dst)
    assert len(plan) == 10, len(plan)


def dynamic_length(src, dst):
    m = onnx.load(src); g = m.graph
    done = {'tokens': 0, 'len': 0, 'slice': 0}
    extra = [helper.make_node('Shape', ['mix'], ['dyn_len'], start=2, end=3, name='dyn_shape'),
             helper.make_node('Add', ['dyn_len', 'dyn_two'], ['dyn_end'], name='dyn_add'),
             helper.make_node('Add', ['dyn_len', 'dyn_three'], ['dyn_l3'], name='dyn_a3'),
             helper.make_node('Div', ['dyn_l3', 'dyn_four'], ['dyn_l4'], name='dyn_div'),
             helper.make_node('Add', ['dyn_l4', 'dyn_two'], ['dyn_end4'], name='dyn_a4')]
    g.initializer.append(nh.from_array(np.array([2], np.int64), 'dyn_two'))
    g.initializer.append(nh.from_array(np.array([3], np.int64), 'dyn_three'))
    g.initializer.append(nh.from_array(np.array([4], np.int64), 'dyn_four'))
    for n in g.node:
        if n.op_type != 'Constant': continue
        a = nh.to_array(n.attribute[0].t)
        if a.dtype == np.int64 and a.shape == (1,) and a[0] in (2688, 1344):
            n.attribute[0].t.CopyFrom(nh.from_array(np.array([-1], np.int64)))
            done['tokens'] += 1
    for n in g.node:
        if n.name == '/Concat_20':
            assert len(n.input) == 4
            n.input[3] = 'dyn_len'; done['len'] += 1
        if n.name == '/tdecoder.2/Slice':          # end was the traced constant ceil(L/4)+2
            n.input[2] = 'dyn_end4'; done['slice'] += 1
        if n.name == '/tdecoder.3/Slice':
            n.input[2] = 'dyn_end'; done['slice'] += 1
    nodes = extra + list(g.node); del g.node[:]; g.node.extend(nodes)
    for v, dims in (('mix', [1, 2, 'samples']), ('spec', [1, 4, 2048, 'frames'])):
        io = next(i for i in g.input if i.name == v); io.CopyFrom(helper.make_tensor_value_info(v, TensorProto.FLOAT, dims))
    for v, dims in (('spec_out', [1, 4, 4, 2048, 'frames']), ('wave_out', [1, 4, 2, 'samples'])):
        io = next(i for i in g.output if i.name == v); io.CopyFrom(helper.make_tensor_value_info(v, TensorProto.FLOAT, dims))
    onnx.save(m, dst); onnx.checker.check_model(dst)
    assert done == {'tokens': 20, 'len': 1, 'slice': 2}, done


def fp16_weights(src, dst):
    m=onnx.load(src); g=m.graph; keep=[]; casts=[]
    for t in list(g.initializer):
        if t.data_type==TensorProto.FLOAT and int(np.prod(t.dims or [1]))>=1024:
            h=nh.from_array(nh.to_array(t).astype(np.float16), t.name+'_h')
            casts.append(helper.make_node('Cast',[h.name],[t.name],to=TensorProto.FLOAT,name=t.name+'_cast')); keep.append(h)
        else: keep.append(t)
    del g.initializer[:]; g.initializer.extend(keep)
    n=casts+list(g.node); del g.node[:]; g.node.extend(n)
    onnx.save(m,dst); onnx.checker.check_model(dst)


def main():
    out = os.path.abspath(sys.argv[1])
    cache = sys.argv[2] if len(sys.argv) > 2 else os.path.join(tempfile.gettempdir(), 'ampc-stem-cache')
    fetch(cache)
    p = lambda n: os.path.join(cache, n)
    cut_dft(p('htdemucs.onnx'), p('s1.onnx'))
    chunk_attention(p('s1.onnx'), p('s2.onnx'))
    dynamic_length(p('s2.onnx'), p('s3.onnx'))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    fp16_weights(p('s3.onnx'), out)
    for n in ('s1.onnx', 's2.onnx', 's3.onnx'):
        os.remove(p(n))
    print('model', out, os.path.getsize(out), 'sha256', sha(out))


if __name__ == '__main__':
    main()
