#!/usr/bin/env python3
"""Summary of ODA Fork recordings (Video > "Registra il flusso video ...").

Reads the rec folder copied from the USB stick (video-*.idx and .h264,
frames-*.csv, bench-*.txt) and prints, per session, what the overlay cannot
show: arrival fps second by second and the stalls, bitrate, keyframes,
upstream delay, latency percentiles, intervals between shown frames, and the
stream's SPS and slice QP when ffmpeg is installed. Standard library only.

  python3 tools/oda_diag.py /Volumes/USB/ODA-fork/rec
"""
import collections
import glob
import os
import re
import shutil
import subprocess
import sys


def percentile(values, p):
    if not values:
        return float('nan')
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, int(round(p / 100.0 * (len(ordered) - 1))))]


def read_csv(path, fields):
    rows = []
    with open(path, errors='replace') as f:
        for line in f:
            parts = line.strip().split(',')
            if len(parts) < fields or not parts[0] or parts[0][0] in '#f':
                continue
            try:
                rows.append([float(x) for x in parts[:fields]])
            except ValueError:
                pass  # a line cut off when the car was switched off
    return rows


def arrivals(idx):
    """idx rows: arrival_ms, bytes, timestamp_us, key."""
    out = []
    frames = [r for r in idx if r[2] > 0]
    if not frames:
        return ['  no frames']
    duration = idx[-1][0] / 1000.0
    out.append('  %d messages, %d frames, %.1f s, %.1f MB' % (len(idx), len(frames), duration,
                                                             sum(r[1] for r in idx) / 1048576.0))
    per_second = collections.Counter(int(r[0] // 1000) for r in frames)
    bytes_per_second = collections.Counter()
    for r in idx:
        bytes_per_second[int(r[0] // 1000)] += r[1]
    seconds = range(int(frames[0][0] // 1000), int(frames[-1][0] // 1000) + 1)
    fps = [per_second.get(s, 0) for s in seconds]
    kbps = [bytes_per_second.get(s, 0) * 8 / 1000.0 for s in seconds]
    out.append('  arrival fps per second: p10 %d  median %d  p90 %d | under 10 fps %d%% of the time, over 25 fps %d%%'
               % (percentile(fps, 10), percentile(fps, 50), percentile(fps, 90),
                  100 * sum(v < 10 for v in fps) // len(fps), 100 * sum(v > 25 for v in fps) // len(fps)))
    out.append('  bitrate: average %.0f kb/s, max %.0f kb/s per second' % (sum(kbps) / len(kbps), max(kbps)))
    gaps = [b[0] - a[0] for a, b in zip(frames, frames[1:])]
    if gaps:
        out.append('  gaps between frames: median %.0f ms, max %.0f ms, silences over 3 s: %d'
                   % (percentile(gaps, 50), max(gaps), sum(g > 3000 for g in gaps)))
    keys = [r for r in idx if r[3] >= 1]
    if keys:
        spacing = [(b[0] - a[0]) / 1000.0 for a, b in zip(keys, keys[1:])]
        out.append('  keyframes: %d, every %s, average %.1f KB' % (
            len(keys), ('%.1f s' % (sum(spacing) / len(spacing))) if spacing else '-',
            sum(r[1] for r in keys) / len(keys) / 1024.0))
    # Upstream delay: arrival minus timestamp against its minimum over the
    # last 30 s, when the timestamps run at the pace of the arrivals.
    stamped = [r for i, r in enumerate(frames) if i == 0 or r[2] > frames[i - 1][2]]
    span_ts = (stamped[-1][2] - stamped[0][2]) / 1000.0
    span_rx = stamped[-1][0] - stamped[0][0]
    if span_rx > 1000 and 0.8 < span_ts / span_rx < 1.25:
        window, ups = collections.deque(), []
        for r in stamped:
            offset = r[0] - r[2] / 1000.0
            while window and window[0][0] < r[0] - 30000:
                window.popleft()
            while window and window[-1][1] >= offset:
                window.pop()
            window.append((r[0], offset))
            ups.append(offset - window[0][1])
        out.append('  upstream delay (box/USB queue): average %.0f ms, p95 %.0f, max %.0f'
                   % (sum(ups) / len(ups), percentile(ups, 95), max(ups)))
    else:
        out.append('  upstream delay: timestamps not in real time, not measurable')
    return out


def shown(frames):
    """frames rows: frame, timestamp_us, arrival_ms, shown_ms, latency_ms."""
    if not frames:
        return ['  no frames shown']
    latency = [r[4] for r in frames]
    out = ['  shown %d frames | latency average %.0f ms, median %.0f, p95 %.0f, max %.0f'
           % (len(frames), sum(latency) / len(latency), percentile(latency, 50), percentile(latency, 95),
              max(latency))]
    intervals = [b[3] - a[3] for a, b in zip(frames, frames[1:])]
    if intervals:
        edges = [(12, '<12'), (25, '12-25'), (42, '25-42'), (83, '42-83'), (float('inf'), '>83')]
        counts = collections.Counter(next(name for edge, name in edges if v < edge) for v in intervals)
        out.append('  intervals between shown frames (ms): ' + '  '.join(
            '%s %d%%' % (name, 100 * counts.get(name, 0) // len(intervals)) for _, name in edges))
    return out


FIELD = re.compile(r'\]\s+\d+\s+(\w+)(?:\[\d+\])?\s+[01]+ = (-?\d+)')


def stream(h264):
    """SPS and slice QP from ffmpeg's trace_headers, if ffmpeg is there."""
    if not shutil.which('ffmpeg'):
        return ['  (install ffmpeg for the SPS and the QP)']
    trace = subprocess.run(['ffmpeg', '-hide_banner', '-i', h264, '-c', 'copy', '-bsf:v', 'trace_headers',
                            '-f', 'null', '-'], capture_output=True, text=True).stderr
    sps, pps_qp, qps = {}, {}, collections.defaultdict(list)
    header, current = None, {}

    def close():
        if header == 'slice' and 'delta' in current and current.get('pps') in pps_qp:
            kind = 'PBIPI'[current['type'] % 5]  # slice_type % 5: P B I SP SI
            qps[kind].append(pps_qp[current['pps']] + current['delta'])

    for line in trace.splitlines():
        for name, tag in (('Sequence Parameter Set', 'sps'), ('Picture Parameter Set', 'pps'),
                          ('Slice Header', 'slice')):
            if line.endswith(name):
                close()
                header, current = tag, {}
                break
        else:
            m = FIELD.search(line)
            if not m:
                continue
            key, value = m.group(1), int(m.group(2))
            if header == 'sps' and not sps.get('done') and key in (
                    'profile_idc', 'level_idc', 'pic_width_in_mbs_minus1', 'pic_height_in_map_units_minus1',
                    'max_num_ref_frames', 'pic_order_cnt_type', 'video_full_range_flag', 'max_num_reorder_frames'):
                sps[key] = value
            elif header == 'pps' and key == 'pic_parameter_set_id':
                current['id'] = value
            elif header == 'pps' and key == 'pic_init_qp_minus26':
                pps_qp[current.get('id', 0)] = 26 + value
            elif header == 'slice' and key in ('slice_type', 'pic_parameter_set_id', 'slice_qp_delta'):
                current[{'slice_type': 'type', 'pic_parameter_set_id': 'pps', 'slice_qp_delta': 'delta'}[key]] = value
        if header != 'sps' and sps:
            sps['done'] = True
    close()
    out = []
    if sps:
        out.append('  SPS: profile %s level %.1f, %dx%d MB, refs %s, poc %s%s%s' % (
            sps.get('profile_idc'), sps.get('level_idc', 0) / 10.0, sps.get('pic_width_in_mbs_minus1', -1) + 1,
            sps.get('pic_height_in_map_units_minus1', -1) + 1, sps.get('max_num_ref_frames'),
            sps.get('pic_order_cnt_type'),
            ', full range' if sps.get('video_full_range_flag') else '',
            (', reorder %d' % sps['max_num_reorder_frames']) if 'max_num_reorder_frames' in sps else ''))
    parts = ['%s %.0f (p90 %d)' % (k, sum(v) / len(v), percentile(v, 90)) for k, v in sorted(qps.items()) if v]
    if parts:
        out.append('  slice QP: ' + ', '.join(parts) + '  [under 28 clean, over 36 blocky, 45-51 very poor]')
    return out


def main(folder):
    sessions = sorted(glob.glob(os.path.join(folder, 'video-*.idx')))
    if not sessions:
        print('no video-*.idx in', folder)
    for idx_path in sessions:
        stamp = os.path.basename(idx_path)[len('video-'):-len('.idx')]
        print('== session', stamp)
        for line in arrivals(read_csv(idx_path, 4)):
            print(line)
        frames_path = os.path.join(folder, 'frames-%s.csv' % stamp)
        if os.path.exists(frames_path):
            for line in shown(read_csv(frames_path, 5)):
                print(line)
        h264 = idx_path[:-len('.idx')] + '.h264'
        if os.path.exists(h264):
            for line in stream(h264):
                print(line)
    for bench in sorted(glob.glob(os.path.join(folder, 'bench-*.txt'))):
        print('==', os.path.basename(bench))
        with open(bench, errors='replace') as f:
            print(f.read().rstrip())


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else '.')
