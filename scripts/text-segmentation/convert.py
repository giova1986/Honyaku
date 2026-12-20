"""
Converts the text segmentation model of Manga-Text-Segmentation to ONNX, without torch or fastai.

Model: https://github.com/juvian/Manga-Text-Segmentation (release v1.0, fold.0.-.final.refined.model.2.pkl)
Copyright (c) 2020 julian, MIT licence. Trained on masks of Manga109 pages.
The network is fastai v1's DynamicUnet on a ResNet-34, rebuilt here from fastai's layers
(https://github.com/fastai/fastai1, Copyright fast.ai, Apache-2.0).

Input "image": float32 [1, 3, H, W], RGB in 0..1, H and W multiples of 32.
Output "text": float32 [1, 1, H, W], the chance each pixel is lettering.
Weights are kept as float16 and widened when the session loads, halving the download.
"""
import collections
import pickle
import struct
import sys

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper


class Stub:
    def __init__(self, *args, **kwargs):
        pass

    def __setstate__(self, state):
        self.__dict__['_state'] = state


class _Tensor:
    def __init__(self, storage, offset, size, stride):
        self.storage, self.offset, self.size, self.stride = storage, offset, tuple(size), tuple(stride)


# Every class the pickle names becomes an empty stand-in, so loading it runs none of its code
class _Unpickler(pickle.Unpickler):
    def __init__(self, file, storages):
        super().__init__(file, encoding='latin1')
        self.storages = storages

    def find_class(self, module, name):
        if module == 'collections' and name == 'OrderedDict':
            return collections.OrderedDict
        if module == 'torch._utils' and name == '_rebuild_tensor_v2':
            return lambda storage, offset, size, stride, *rest: _Tensor(storage, offset, size, stride)
        if module == 'torch._utils' and name == '_rebuild_parameter':
            return lambda data, *rest: data
        return type(name, (Stub,), {'__module__': module})

    def persistent_load(self, pid):
        if pid[0] == 'module':
            return pid[1]
        _, storage_type, key, _, size, _ = pid
        self.storages[key] = (storage_type.__name__, size)
        return key


DTYPES = {'FloatStorage': np.float32, 'LongStorage': np.int64}


def load(path):
    """The learner's model as a tree of dicts: {'type', 'attrs', 'params', 'children'}."""
    storages = {}
    with open(path, 'rb') as f:
        for _ in range(3):
            pickle.load(f)
        learner = _Unpickler(f, storages).load()
        keys = pickle.load(f)
        data = {}
        for key in keys:
            count = struct.unpack('<q', f.read(8))[0]
            dtype = DTYPES[storages[key][0]]
            data[key] = np.frombuffer(f.read(count * np.dtype(dtype).itemsize), dtype=dtype)

    def tensor(t):
        flat = data[t.storage]
        return np.lib.stride_tricks.as_strided(
            flat[t.offset:], shape=t.size, strides=[s * flat.itemsize for s in t.stride],
        ).copy()

    def module(m):
        state = m.__dict__.get('_state', {})
        params = {k: tensor(v) for k, v in state.get('_parameters', {}).items() if v is not None}
        params.update({k: tensor(v) for k, v in state.get('_buffers', {}).items()
                       if isinstance(v, _Tensor) and v.size != ()})
        attrs = {k: v for k, v in state.items() if not k.startswith('_') and not isinstance(v, (Stub, _Tensor))}
        children = collections.OrderedDict((k, module(c)) for k, c in state.get('_modules', {}).items())
        return {'type': type(m).__name__, 'attrs': attrs, 'params': params, 'children': children}

    return module(learner['model'])

IMAGENET_MEAN = [0.485, 0.456, 0.406]
IMAGENET_STD = [0.229, 0.224, 0.225]


class Graph:
    def __init__(self):
        self.nodes, self.inits, self.count = [], [], 0

    def name(self, hint):
        self.count += 1
        return f'{hint}_{self.count}'

    def const(self, array, hint='w'):
        name = self.name(hint)
        array = np.asarray(array)
        if array.dtype == np.float32 and array.ndim > 1:
            half = self.name(hint + '_f16')
            self.inits.append(numpy_helper.from_array(array.astype(np.float16), half))
            self.nodes.append(helper.make_node('Cast', [half], [name], to=TensorProto.FLOAT))
        else:
            self.inits.append(numpy_helper.from_array(array.astype(np.float32) if array.dtype == np.float32 else array, name))
        return name

    def op(self, op, inputs, hint=None, **attrs):
        out = self.name(hint or op.lower())
        self.nodes.append(helper.make_node(op, inputs, [out], **attrs))
        return out

    def conv(self, m, x):
        a, p = m['attrs'], m['params']
        inputs = [x, self.const(p['weight'])]
        if 'bias' in p:
            inputs.append(self.const(p['bias'], 'b'))
        k = list(a['kernel_size'])
        pad = list(a['padding'])
        return self.op('Conv', inputs, kernel_shape=k, strides=list(a['stride']), pads=pad + pad,
                       dilations=list(a['dilation']), group=a['groups'])

    def bn(self, m, x):
        p = m['params']
        return self.op('BatchNormalization', [x, self.const(p['weight'], 'g'), self.const(p['bias'], 'b'),
                                              self.const(p['running_mean'], 'm'), self.const(p['running_var'], 'v')],
                       epsilon=float(m['attrs']['eps']))

    def relu(self, x):
        return self.op('Relu', [x])

    def seq(self, m, x):
        """A Sequential of Conv2d, BatchNorm2d and ReLU."""
        for child in m['children'].values():
            t = child['type']
            if t == 'Conv2d':
                x = self.conv(child, x)
            elif t == 'BatchNorm2d':
                x = self.bn(child, x)
            elif t == 'ReLU':
                x = self.relu(x)
            else:
                raise ValueError(t)
        return x

    def basic_block(self, m, x):
        c = m['children']
        out = self.relu(self.bn(c['bn1'], self.conv(c['conv1'], x)))
        out = self.bn(c['bn2'], self.conv(c['conv2'], out))
        identity = self.seq(c['downsample'], x) if 'downsample' in c else x
        return self.relu(self.op('Add', [out, identity]))

    def pixel_shuffle_icnr(self, m, x):
        c = m['children']
        assert not m['attrs'].get('do_blur')
        x = self.relu(self.seq(c['conv'], x))
        return self.op('DepthToSpace', [x], blocksize=c['shuf']['attrs']['upscale_factor'], mode='CRD')

    def unet_block(self, m, up_in, skip):
        c = m['children']
        up_out = self.pixel_shuffle_icnr(c['shuf'], up_in)
        cat = self.relu(self.op('Concat', [up_out, self.bn(c['bn'], skip)], axis=1))
        return self.seq(c['conv2'], self.seq(c['conv1'], cat))


def build(model):
    g = Graph()
    layers = list(model['children']['layers']['children'].values())
    mean = g.const(np.array(IMAGENET_MEAN, np.float32).reshape(1, 3, 1, 1), 'mean')
    std = g.const(np.array(IMAGENET_STD, np.float32).reshape(1, 3, 1, 1), 'std')
    x = g.op('Div', [g.op('Sub', ['image', mean]), std], 'normalized')
    original = x

    encoder = list(layers[0]['children'].values())
    skips = {}
    h = x
    for i, part in enumerate(encoder):
        t = part['type']
        if t == 'Conv2d':
            h = g.conv(part, h)
        elif t == 'BatchNorm2d':
            h = g.bn(part, h)
        elif t == 'ReLU':
            h = g.relu(h)
        elif t == 'MaxPool2d':
            a = part['attrs']
            h = g.op('MaxPool', [h], kernel_shape=[a['kernel_size']] * 2, strides=[a['stride']] * 2,
                     pads=[a['padding']] * 4)
        elif t == 'Sequential':
            for block in part['children'].values():
                h = g.basic_block(block, h)
        else:
            raise ValueError(t)
        skips[i] = h

    h = g.relu(g.bn(layers[1], h))
    for middle in layers[3]['children'].values():
        h = g.seq(middle, h)
    # fastai hooks the encoder where the size changes, the deepest first
    for block, skip in zip(layers[4:8], [6, 5, 4, 2]):
        h = g.unet_block(block, h, skips[skip])
    h = g.pixel_shuffle_icnr(layers[8], h)
    assert layers[9]['type'] == 'MergeLayer' and layers[9]['attrs']['dense']
    h = g.op('Concat', [h, original], axis=1)
    res = layers[10]['children']['layers']['children']
    r = g.seq(res['1'], g.seq(res['0'], h))
    assert res['2']['type'] == 'MergeLayer' and not res['2']['attrs']['dense']
    h = g.op('Add', [r, h])
    logits = g.seq(layers[11], h)
    assert len(layers) == 12, len(layers)
    g.nodes.append(helper.make_node('Sigmoid', [logits], ['text']))

    graph = helper.make_graph(
        g.nodes, 'manga_text_segmentation',
        [helper.make_tensor_value_info('image', TensorProto.FLOAT, [1, 3, 'height', 'width'])],
        [helper.make_tensor_value_info('text', TensorProto.FLOAT, [1, 1, 'height', 'width'])],
        g.inits,
    )
    onnx_model = helper.make_model(graph, opset_imports=[helper.make_opsetid('', 17)])
    onnx_model.ir_version = 8
    onnx.checker.check_model(onnx_model)
    return onnx_model


if __name__ == '__main__':
    onnx.save(build(load(sys.argv[1])), sys.argv[2])
