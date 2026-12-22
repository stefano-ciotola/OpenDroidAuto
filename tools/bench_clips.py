#!/usr/bin/env python3
"""Reference clips for the bench (Video > "Banco prova con le clip di riferimento").

The same 800x480 test pattern in three 10 s clips, cut into Android Auto
messages like a recording: NAME.h264 (the messages one after the other) and
NAME.idx (arrival ms, bytes, timestamp us, keyframe). The first message is
SPS + PPS, as the codec configuration Android Auto sends.
  phone30  Constrained Baseline, level 3.1, 30 fps, like a phone
  box30    High, CABAC, level 1.0, 1 reference, no B frames, 30 fps: the
           SPS of the CarlinKit box (same x264 settings as in the analysis)
  box5     box30 at 5 fps, the box on a still screen
plus compare.png, the right half of the pattern, which the comparison screen
draws over the decoded right half. All at high quality: what looks wrong on
the screen does not come from the encoding.

Needs numpy, Pillow and ffmpeg with libx264:
  python3 tools/bench_clips.py app/src/debug/assets/bench
"""
import os
import subprocess
import sys

import numpy as np
from PIL import Image

W, H = 800, 480
HALF = W // 2
SECONDS = 10
SEGMENTS = {'0': 'abcdef', '1': 'bc', '2': 'abged', '3': 'abgcd', '4': 'fgbc',
            '5': 'afgcd', '6': 'afgedc', '7': 'abc', '8': 'abcdefg', '9': 'abcdfg'}
CLIPS = {
    'phone30': (30, ['-profile:v', 'baseline', '-level:v', '3.1',
                     '-x264-params', 'keyint=300:min-keyint=300:scenecut=0:threads=1']),
    'box30': (30, ['-profile:v', 'high', '-tune', 'zerolatency',
                   '-x264-params', 'bframes=0:ref=1:level=10:keyint=600:scenecut=0:threads=1']),
    'box5': (5, ['-profile:v', 'high', '-tune', 'zerolatency',
                 '-x264-params', 'bframes=0:ref=1:level=10:keyint=600:scenecut=0:threads=1']),
}


def digit(img, x, y, ch, w=18, h=32, t=4):
    s = SEGMENTS[ch]
    boxes = {'a': (x, y, x + w, y + t), 'b': (x + w - t, y, x + w, y + h // 2),
             'c': (x + w - t, y + h // 2, x + w, y + h), 'd': (x, y + h - t, x + w, y + h),
             'e': (x, y + h // 2, x + t, y + h), 'f': (x, y, x + t, y + h // 2),
             'g': (x, y + h // 2 - t // 2, x + w, y + h // 2 + t // 2)}
    for segment in s:
        x0, y0, x1, y1 = boxes[segment]
        img[y0:y1, x0:x1] = 255


def tile():
    """The static 400x400 half: ramps, fine detail, near-black and near-white steps."""
    p = np.full((400, HALF, 3), 48, np.uint8)
    ramp = np.linspace(0, 255, 360).round().astype(np.uint8)
    p[10:90, 20:380] = ramp[None, :, None]
    for row, channel in ((100, 0), (135, 1), (170, 2)):
        p[row:row + 30, 20:380] = 0
        p[row:row + 30, 20:380, channel] = ramp
    yy, xx = np.mgrid[0:80, 0:80]
    for x0, cells in ((20, (xx + yy) % 2), (110, xx % 2), (200, yy % 2), (290, (xx // 2 + yy // 2) % 2)):
        p[215:295, x0:x0 + 80] = (cells * 255).astype(np.uint8)[:, :, None]
    for i, value in enumerate(range(0, 32, 4)):
        p[310:350, 20 + i * 45:60 + i * 45] = value
    for i, value in enumerate(range(224, 256, 4)):
        p[355:395, 20 + i * 45:60 + i * 45] = value
    return p


def frame(index, fps, half):
    f = np.empty((H, W, 3), np.uint8)
    f[:400, :HALF] = half
    f[:400, HALF:] = half
    f[400:] = 24
    x = int(((index / fps) % 2.0) / 2.0 * (W - 40))  # one sweep every 2 s
    f[410:470, x:x + 40] = 255
    for k, ch in enumerate('%04d' % (index % 10000)):
        digit(f, 10 + k * 24, 424, ch)
    return f


def nal_units(stream):
    starts = []
    i = stream.find(b'\x00\x00\x01')
    while i >= 0:
        starts.append(i)
        i = stream.find(b'\x00\x00\x01', i + 3)
    units = []
    for k, s in enumerate(starts):
        begin = s - 1 if s > 0 and stream[s - 1] == 0 else s
        end = starts[k + 1] if k + 1 < len(starts) else len(stream)
        if k + 1 < len(starts) and stream[end - 1] == 0:
            end -= 1
        units.append((stream[s + 3] & 0x1f, stream[s + 3 + 1] if s + 4 < len(stream) else 0, stream[begin:end]))
    return units


def messages(stream):
    """[SPS+PPS], then one message per picture with what precedes its slices."""
    out, current, has_slice = [], b'', False
    config = b''.join(n for t, _, n in nal_units(stream) if t in (7, 8))
    out.append((config, False))
    key = False
    for t, first, n in nal_units(stream):
        if t in (7, 8):
            continue
        slice_ = t in (1, 5)
        starts_picture = (slice_ and (first & 0x80) and has_slice) or (not slice_ and has_slice)
        if starts_picture:
            out.append((current, key))
            current, has_slice, key = b'', False, False
        current += n
        has_slice = has_slice or slice_
        key = key or t == 5
    if current:
        out.append((current, key))
    return out


def main(folder):
    os.makedirs(folder, exist_ok=True)
    half = tile()
    reference = np.empty((H, HALF, 3), np.uint8)
    reference[:400] = half
    reference[400:] = 24
    Image.fromarray(reference).save(os.path.join(folder, 'compare.png'), optimize=True)
    for name, (fps, params) in CLIPS.items():
        frames = b''.join(frame(i, fps, half).tobytes() for i in range(SECONDS * fps))
        cmd = ['ffmpeg', '-hide_banner', '-loglevel', 'error', '-f', 'rawvideo', '-pix_fmt', 'rgb24',
               '-s', '%dx%d' % (W, H), '-r', str(fps), '-i', '-',
               '-vf', 'scale=out_color_matrix=bt601:out_range=tv', '-pix_fmt', 'yuv420p',
               '-c:v', 'libx264', '-preset', 'medium', '-crf', '16'] + params + ['-f', 'h264', '-']
        stream = subprocess.run(cmd, input=frames, capture_output=True, check=True).stdout
        with open(os.path.join(folder, name + '.h264'), 'wb') as video, \
                open(os.path.join(folder, name + '.idx'), 'w') as index:
            index.write('# arrival_ms,bytes,timestamp_us,key (%s, %d fps)\n' % (name, fps))
            for k, (data, key) in enumerate(messages(stream)):
                arrival = 0.0 if k == 0 else 50.0 + (k - 1) * 1000.0 / fps
                stamp = 0 if k == 0 else 1000000 + (k - 1) * 1000000 // fps
                video.write(data)
                index.write('%.1f,%d,%d,%d\n' % (arrival, len(data), stamp, 1 if key else 0))
        print('%-8s %3d messages %7d bytes' % (name, len(messages(stream)), len(stream)))


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'app/src/debug/assets/bench')
