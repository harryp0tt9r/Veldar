#!/usr/bin/env python3
"""Build original Ether audio and a matched A/B audition.

Run from the checkout with NumPy, SoundFile, and FFmpeg. Pass a local output
directory for the MP3 files. Only the two chosen 48 kHz mono OGGs enter the mod.
"""

import io
import json
from pathlib import Path
import re
import subprocess
import sys
import wave

import numpy as np
import soundfile as sf

RATE = 48_000
LOOP_SECONDS = 14
GAME = Path(__file__).resolve().parents[1] / "src/main/resources/assets/veldar/sounds/ether"


def time(seconds):
    return np.arange(round(seconds * RATE)) / RATE


def filtered_white(rng, seconds, low, high):
    samples = rng.standard_normal(round(seconds * RATE))
    hz = np.fft.rfftfreq(samples.size, 1 / RATE)
    band = (1 - np.exp(-(hz / low) ** 4)) / (1 + (hz / high) ** 6)
    result = np.fft.irfft(np.fft.rfft(samples) * band, n=samples.size)
    return result / np.std(result)


def envelope(t, rise, decay):
    return (1 - np.exp(-(t / rise) ** 2)) * np.exp(-t / decay)


def thud(rng, low, high, length, weight):
    t = time(length)
    body = filtered_white(rng, length, low, high) * envelope(t, .008, .053)
    edge = filtered_white(rng, length, high, high * 2.45) * envelope(t, .004, .021)
    # The brief vibration and soft contact share one envelope-shaped impact.
    return (body + weight * edge) * np.minimum(1, (length - t) / .025)


def add(track, at, clip, gain):
    start = round(at * RATE)
    length = min(len(track) - start, len(clip))
    track[start:start + length] += clip[:length] * gain


def bed(rng, clearer):
    t = time(LOOP_SECONDS)
    hiss = filtered_white(rng, LOOP_SECONDS, 77, 447 if clearer else 318)
    near_seam = np.minimum(t, LOOP_SECONDS - t)
    track = hiss * (.0060 if clearer else .0036) * np.minimum(near_seam / .13, 1)
    first_hits = (.37, 1.63, 2.81, 4.12, 5.34, 6.63, 7.79, 9.05, 10.29, 11.59, 12.73)
    for index, at in enumerate(first_hits):
        spread = rng.uniform(.86, 1.13)
        low, high, edge = (53, 144, .17) if clearer else (44, 113, .095)
        strength = .115 * rng.uniform(.88, 1.10)
        add(track, at, thud(rng, low * spread, high * spread, .29, edge), strength)
        add(track, at + (.215 if index % 3 == 2 else .259),
            thud(rng, low * 1.19, high * 1.18, .24, edge), strength * rng.uniform(.46, .62))
    return track / np.max(np.abs(track)) * .34


def accent(rng, clearer):
    track = np.zeros(len(time(.96)))
    add(track, .01, thud(rng, 35, 108 if clearer else 86, .45, .08), .7)
    add(track, .258, thud(rng, 42, 139 if clearer else 102, .36, .12), .43)
    return track / np.max(np.abs(track)) * .38


def audition(loop, entry):
    t = time(10.3)
    ratio = np.interp(t, [0, 3.2, 5.5, 9.0, 10.3], [.92, .92, 1, 1.07, 1])
    read_head = np.cumsum(ratio) - ratio[0]
    gain = np.interp(t, [0, .6, 2.8, 3.5, 5.1, 6, 8.6, 9.45, 10.29],
                     [0, .21, .21, .37, .37, .64, .64, .31, 0])
    track = np.interp(read_head, np.arange(len(loop)), loop) * gain
    add(track, 5.5, entry, .68)
    return track


def pcm(samples):
    output = io.BytesIO()
    with wave.open(output, "wb") as stream:
        stream.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        stream.writeframes(np.round(np.clip(samples, -1, 1) * 32767).astype("<i2").tobytes())
    return output.getvalue()


def loudness(samples):
    proc = subprocess.run(
        ("ffmpeg", "-hide_banner", "-i", "pipe:0", "-af", "loudnorm=print_format=json", "-f", "null", "-"),
        input=pcm(samples), capture_output=True, check=True,
    )
    return float(json.loads(re.search(rb"\{[\s\S]*?\}", proc.stderr)[0])["input_i"])


def mp3(samples, path):
    subprocess.run(
        ("ffmpeg", "-v", "error", "-y", "-i", "pipe:0", "-c:a", "libmp3lame", "-q:a", "3", str(path)),
        input=pcm(samples), check=True,
    )


def main(output):
    output.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(1401)
    chosen = bed(rng, False), accent(rng, False)
    alternate = bed(rng, True), accent(rng, True)
    variants = [audition(*chosen), audition(*alternate)]
    levels = [loudness(sound) for sound in variants]
    ceiling = min(level + 20 * np.log10(.85 / np.max(np.abs(sound))) for level, sound in zip(levels, variants))
    target = min(-24, ceiling)
    print(f"Before matching: A {levels[0]:.1f}, B {levels[1]:.1f} LUFS")
    for index, sound in enumerate(variants):
        variants[index] = sound * 10 ** ((target - levels[index]) / 20)
        print(f"{'AB'[index]}: {loudness(variants[index]):.1f} LUFS")
    mp3(np.concatenate((variants[0], np.zeros(RATE), variants[1])), output / "ether-mixes-A-B.mp3")
    for name, sound in zip(("critical", "void_entry"), chosen):
        sf.write(GAME / f"{name}.ogg", sound, RATE, format="OGG", subtype="VORBIS")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
