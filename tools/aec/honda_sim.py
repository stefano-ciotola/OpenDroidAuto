#!/usr/bin/env python3
"""What the Honda's microphone and JazzPlay's own playback could look like in a
call, for trying the echo canceller without the car.

Nothing here was recorded in the car: it is a model built from what is known of
the head unit (16 kHz capture, the call's voice played by JazzPlay through an
AudioTrack whose buffer and the ALSA buffers delay it by a few hundred ms, a
small speaker close to the microphone, road noise) with the unknowns swept:
the delay, how loud the echo is, the noise, the speaker's distortion, a jump of
the delay when the playback underruns.

  honda_sim.py make  OUT_DIR [--scenario NAME] [--seed N] [--speech FILE.raw]
  honda_sim.py score OUT_DIR          (after aec_sim wrote OUT_DIR/out.raw)
  honda_sim.py list

make writes, as 16 kHz mono 16-bit raw PCM, ref.raw (what JazzPlay played, on
the microphone's timeline as EchoCanceller hands it over), mic.raw (what the
microphone heard) and, for scoring, echo.raw, near.raw, noise.raw (the parts
the microphone signal is the sum of) plus meta.json.
"""
import json
import os
import sys

import numpy as np

FS = 16000


def rng_for(seed):
    return np.random.default_rng(seed)


def biquad_peak(x, f0, bw, fs=FS):
    """Two-pole resonator (a formant)."""
    r = np.exp(-np.pi * bw / fs)
    theta = 2 * np.pi * f0 / fs
    a1, a2 = -2 * r * np.cos(theta), r * r
    y = np.zeros_like(x)
    y1 = y2 = 0.0
    g = 1 - r
    for n in range(len(x)):
        v = g * x[n] - a1 * y1 - a2 * y2
        y2, y1 = y1, v
        y[n] = v
    return y


def lfilter_fir(x, h):
    return np.convolve(x, h)[: len(x)]


def synth_speech(seconds, rng, pitch=(95, 160), talk_ratio=0.6):
    """Speech-like signal: syllables of pitched pulses through three formants
    or of hissing noise, with pauses between words and sentences."""
    n = int(seconds * FS)
    out = np.zeros(n)
    t = int(rng.uniform(0.1, 0.5) * FS)
    while t < n:
        # a sentence: 4-12 syllables, then a pause
        f0 = rng.uniform(*pitch)
        for _ in range(int(rng.integers(4, 13))):
            dur = int(rng.uniform(0.08, 0.28) * FS)
            if t + dur >= n:
                break
            env = np.hanning(dur * 2)[:dur] ** 0.5
            env[: dur // 2] = np.hanning(dur)[: dur // 2] ** 0.5
            env = np.minimum(1.0, np.linspace(0, 6, dur)) * np.minimum(1.0, np.linspace(4, 0, dur))
            if rng.random() < 0.78:
                # voiced: pulse train with a little jitter and a falling pitch
                f = f0 * np.linspace(1.05, 0.9, dur) * (1 + 0.01 * rng.standard_normal(dur))
                phase = np.cumsum(f / FS)
                src = np.diff(np.floor(phase), prepend=0.0)
                src = src - np.mean(src) + 0.02 * rng.standard_normal(dur)
                f1, f2, f3 = rng.uniform(300, 800), rng.uniform(900, 2300), rng.uniform(2400, 3400)
                seg = (biquad_peak(src, f1, 90) + 0.6 * biquad_peak(src, f2, 120)
                       + 0.3 * biquad_peak(src, f3, 180))
            else:
                # unvoiced: shaped noise
                src = rng.standard_normal(dur)
                seg = 0.25 * biquad_peak(src, rng.uniform(2500, 5500), 1500)
            seg = seg / (np.max(np.abs(seg)) + 1e-9) * rng.uniform(0.5, 1.0)
            out[t:t + dur] += seg * env
            t += dur + int(rng.uniform(0.0, 0.07) * FS)
        gap = rng.uniform(0.3, 1.2) if rng.random() < talk_ratio else rng.uniform(1.5, 3.5)
        t += int(gap * FS)
    return out / (np.max(np.abs(out)) + 1e-9)


def load_speech(path, seconds, rng):
    """Real speech from a 16 kHz mono 16-bit raw file, looped from a random
    place, if one was given: more telling than the synthetic one."""
    data = np.fromfile(path, dtype="<i2").astype(np.float64)
    data /= np.max(np.abs(data)) + 1e-9
    n = int(seconds * FS)
    start = int(rng.integers(0, max(1, len(data))))
    reps = int(np.ceil((n + start) / len(data))) + 1
    return np.tile(data, reps)[start:start + n]


def cabin_ir(rng, rt60=0.07, direct_ms=2.5, length_ms=90):
    """Speaker to microphone in a car: the direct sound after a couple of
    metres at most, a few strong early reflections (glass), a short tail."""
    n = int(length_ms * FS / 1000)
    h = np.zeros(n)
    d = int(direct_ms * FS / 1000)
    h[d] = 1.0
    for _ in range(6):
        k = d + int(rng.uniform(0.5, 12) * FS / 1000)
        h[k] += rng.uniform(-0.6, 0.6)
    tail = rng.standard_normal(n) * np.exp(-6.9 * np.arange(n) / (rt60 * FS))
    tail[:d] = 0
    h += 0.35 * tail
    # a small speaker and a small microphone: nothing under ~200 Hz, less above 5 kHz
    hp = np.array([1.0, -0.93])
    h = np.convolve(h, hp)[:n]
    lp = np.hanning(9)
    lp /= lp.sum()
    h = np.convolve(h, lp)[:n]
    return h / np.sqrt(np.sum(h * h))


def road_noise(n, rng):
    """Engine and road: mostly low, a little hiss."""
    w = rng.standard_normal(n)
    low = np.zeros(n)
    acc = 0.0
    for i in range(n):
        acc = 0.995 * acc + w[i]
        low[i] = acc
    low /= np.std(low) + 1e-9
    hiss = rng.standard_normal(n)
    hum = np.sin(2 * np.pi * rng.uniform(80, 130) * np.arange(n) / FS + rng.uniform(0, 6))
    noise = low + 0.12 * hiss + 0.3 * hum
    return noise / (np.std(noise) + 1e-9)


def soft_clip(x, drive):
    """A loudspeaker pushed hard: memoryless compression, drive 0 = clean."""
    if drive <= 0:
        return x
    return np.tanh(drive * x) / np.tanh(drive)


def rms(x):
    return float(np.sqrt(np.mean(np.square(x)) + 1e-20))


def db(x):
    return 20 * np.log10(max(x, 1e-12))


SCENARIOS = {
    # delay_ms: from "JazzPlay wrote it to the AudioTrack" to "the microphone read
    # its echo", minus the 30 ms lead EchoCanceller reads the reference with.
    # echo_db: echo level at the microphone against the driver's own voice.
    # snr_db: the driver's voice against the noise. drive: speaker distortion.
    # jump: (at second, new delay) - an underrun moves the playback.
    "quiet": dict(delay_ms=350, echo_db=0, snr_db=40, drive=0.0, near=False, seconds=30),
    "typical": dict(delay_ms=380, echo_db=0, snr_db=18, drive=0.8, near=True, seconds=60),
    "loud-echo": dict(delay_ms=420, echo_db=8, snr_db=15, drive=1.5, near=True, seconds=60),
    "motorway": dict(delay_ms=300, echo_db=-3, snr_db=6, drive=0.8, near=True, seconds=60),
    "short-delay": dict(delay_ms=70, echo_db=0, snr_db=18, drive=0.8, near=True, seconds=45),
    "long-delay": dict(delay_ms=700, echo_db=0, snr_db=18, drive=0.8, near=True, seconds=45),
    "underrun": dict(delay_ms=390, echo_db=0, snr_db=18, drive=0.8, near=True, seconds=70, jump=(30, 170)),
    "no-far-end": dict(delay_ms=380, echo_db=-200, snr_db=18, drive=0.0, near=True, seconds=30, far=False),
    "music": dict(delay_ms=380, echo_db=3, snr_db=18, drive=0.8, near=True, seconds=45, music=True),
    # What the microphone hears is not what JazzPlay played (another source in
    # the car): the canceller must find no delay and leave the voice alone.
    "wrong-ref": dict(delay_ms=380, echo_db=0, snr_db=18, drive=0.8, near=True, seconds=60, wrong_ref=True),
}


def make(out_dir, name, seed, speech=None):
    p = SCENARIOS[name]
    rng = rng_for(seed)
    seconds = p["seconds"]
    n = seconds * FS

    def voice(pitch, ratio):
        if speech:
            return load_speech(speech, seconds, rng)
        return synth_speech(seconds, rng, pitch=pitch, talk_ratio=ratio)

    if p.get("far", True):
        if p.get("music"):
            # dense, no pauses: the worst case for telling the delay
            far = np.zeros(n)
            for f in (220, 277, 330, 440, 554, 660):
                far += np.sin(2 * np.pi * f * np.arange(n) / FS * (1 + 0.002 * np.sin(np.arange(n) / FS)))
            beat = (np.sin(2 * np.pi * 2.0 * np.arange(n) / FS) > 0.2) * 1.0
            far = far * (0.4 + 0.6 * beat) + 0.3 * rng.standard_normal(n) * beat
            far /= np.max(np.abs(far))
        else:
            far = voice((95, 150), 0.6)
    else:
        far = np.zeros(n)
    ref = 0.5 * far                                    # what JazzPlay writes, about -12 dBFS peaks
    heard = far                                        # what the car's speaker plays
    if p.get("wrong_ref"):
        heard = voice((95, 150), 0.6)                  # something JazzPlay did not play

    near = voice((150, 230), 0.45) if p["near"] else np.zeros(n)
    if p["near"]:
        near[: 8 * FS] = 0                              # the far end talks alone first
    near_level = 0.12                                   # about -18 dBFS rms while talking
    near = near / (rms(near[near != 0]) if np.any(near != 0) else 1.0) * near_level

    h = cabin_ir(rng)
    played = soft_clip(heard, p["drive"]) * 0.5
    echo_full = lfilter_fir(played, h)
    echo_full = echo_full / (rms(echo_full[np.abs(echo_full) > 1e-6]) if np.any(echo_full) else 1.0)
    echo_full *= near_level * 10 ** (p["echo_db"] / 20)

    def delayed(x, ms):
        d = int(ms * FS / 1000)
        y = np.zeros_like(x)
        y[d:] = x[: len(x) - d]
        return y

    echo = delayed(echo_full, p["delay_ms"])
    if "jump" in p:
        at, new_ms = p["jump"]
        second = delayed(echo_full, new_ms)
        echo[at * FS:] = second[at * FS:]

    noise = road_noise(n, rng) * near_level * 10 ** (-p["snr_db"] / 20)
    mic = echo + near + noise

    os.makedirs(out_dir, exist_ok=True)

    def save(name_, x):
        np.clip(np.round(x * 32767), -32768, 32767).astype("<i2").tofile(os.path.join(out_dir, name_))

    save("ref.raw", ref)
    save("mic.raw", mic)
    save("echo.raw", echo)
    save("near.raw", near)
    save("noise.raw", noise)
    meta = dict(p, scenario=name, seed=seed, speech=bool(speech))
    with open(os.path.join(out_dir, "meta.json"), "w") as f:
        json.dump(meta, f)
    return meta


def load(out_dir, name):
    return np.fromfile(os.path.join(out_dir, name), dtype="<i2").astype(np.float64) / 32767


def score(out_dir, out_name="out.raw", align=None):
    """How much of the echo is left and what happened to the driver's voice.

    The canceller is not linear, so the parts cannot be run through it one by
    one; instead the output is compared with them where each stands alone:
    - echo left: output level against the microphone's, where only the far end
      talks (the noise is taken off both, so a noisy car does not hide it);
    - the driver's voice: output level against the microphone's where only the
      driver talks, and during double talk how much of the voice is still
      there (projection of the output on the clean voice).
    """
    meta = json.load(open(os.path.join(out_dir, "meta.json")))
    mic, echo, near, noise = (load(out_dir, f) for f in ("mic.raw", "echo.raw", "near.raw", "noise.raw"))
    out = load(out_dir, out_name)
    n = min(len(out), len(mic))
    # the canceller's own delay (one 10 ms frame in the noise/echo post-filter)
    if align is None:
        best, align = -1, 0
        probe = slice(FS * 2, min(n, FS * 20))
        for lag in range(0, 480, 16):
            a = out[probe.start + lag: probe.stop + lag]
            b = mic[probe]
            m = min(len(a), len(b))
            c = abs(np.dot(a[:m], b[:m]))
            if c > best:
                best, align = c, lag
    out = np.concatenate([out[align:], np.zeros(align)])[:n]
    mic, echo, near, noise = mic[:n], echo[:n], near[:n], noise[:n]

    frame = FS // 50
    k = n // frame

    def frames(x):
        return np.sqrt(np.mean(np.square(x[: k * frame].reshape(k, frame)), axis=1) + 1e-20)

    fe, fn, fo, fm, fz = frames(echo), frames(near), frames(out), frames(mic), frames(noise)
    echo_on = fe > 0.05 * (np.max(fe) + 1e-12)
    near_on = fn > 0.05 * (np.max(fn) + 1e-12)
    t = np.arange(k) / 50.0
    result = dict(scenario=meta["scenario"], align_ms=align * 1000 // FS)

    def power(x, sel):
        return float(np.mean(np.square(x[sel]))) if np.any(sel) else 0.0

    def erle(sel):
        # echo-only frames: (mic - noise) / (out - noise floor after the canceller)
        if not np.any(sel):
            return None
        p_in = max(power(fm, sel) - power(fz, sel), 1e-12)
        # the output's own noise floor: where nobody talks
        quiet = (~echo_on) & (~near_on)
        floor = power(fo, quiet) if np.any(quiet) else 0.0
        p_out = max(power(fo, sel) - floor, 1e-12)
        return 10 * np.log10(p_in / p_out)

    far_only = echo_on & ~near_on
    result["erle_first_3s_db"] = erle(far_only & (t < 3))
    result["erle_3_8s_db"] = erle(far_only & (t >= 3) & (t < 8))
    result["erle_after_8s_db"] = erle(far_only & (t >= 8))
    if "jump" in meta:
        at = meta["jump"][0]
        result["erle_2s_after_jump_db"] = erle(far_only & (t >= at) & (t < at + 2))
        result["erle_2_6s_after_jump_db"] = erle(far_only & (t >= at + 2) & (t < at + 6))
        result["erle_later_after_jump_db"] = erle(far_only & (t >= at + 6))
    near_only = near_on & ~echo_on
    if np.any(near_only):
        result["near_alone_gain_db"] = 10 * np.log10(max(power(fo, near_only), 1e-12) / max(power(fm, near_only), 1e-12))
    double = near_on & echo_on & (t >= 8)
    if np.any(double):
        sel = np.repeat(double, frame)
        s, o = near[: k * frame][sel], out[: k * frame][sel]
        result["double_talk_voice_kept_db"] = 20 * np.log10(abs(np.dot(o, s)) / (np.dot(s, s) + 1e-12) + 1e-12)
        e = echo[: k * frame][sel]
        result["double_talk_echo_left_db"] = 20 * np.log10(abs(np.dot(o, e)) / (np.dot(e, e) + 1e-12) + 1e-12)
    quiet = (~echo_on) & (~near_on)
    if np.any(quiet):
        result["noise_change_db"] = 10 * np.log10(max(power(fo, quiet), 1e-12) / max(power(fm, quiet), 1e-12))
    return result


def main(argv):
    if len(argv) >= 2 and argv[1] == "list":
        for name, p in SCENARIOS.items():
            print(name, p)
        return 0
    if len(argv) >= 3 and argv[1] == "make":
        name, seed, speech = "typical", 1, None
        args = argv[3:]
        while args:
            if args[0] == "--scenario":
                name = args[1]
            elif args[0] == "--seed":
                seed = int(args[1])
            elif args[0] == "--speech":
                speech = args[1]
            args = args[2:]
        print(json.dumps(make(argv[2], name, seed, speech)))
        return 0
    if len(argv) >= 3 and argv[1] == "score":
        result = score(argv[2])
        print(json.dumps({k: (round(v, 1) if isinstance(v, float) else v) for k, v in result.items()}))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
