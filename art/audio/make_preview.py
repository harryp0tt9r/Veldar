"""Render original Veldar sound sketches, a Minecraft resource pack and a listening example."""

import io
import json
import subprocess
import zipfile
from pathlib import Path

import numpy as np
import soundfile as sf


RATE = 44_100
OUT = Path(__file__).resolve().parent
RNG = np.random.default_rng(349)


def time(seconds):
    return np.arange(round(seconds * RATE)) / RATE


def modes(seconds, pitch, partials):
    t = time(seconds)
    result = np.zeros_like(t)
    for ratio, gain, decay in partials:
        result += gain * np.exp(-t / decay) * np.sin(2 * np.pi * pitch * ratio * t)
    return result


def texture(seconds, low, high, attack, decay):
    t = time(seconds)
    frequencies = np.fft.rfftfreq(len(t), 1 / RATE)
    band = (1 - np.exp(-(frequencies / low) ** 4)) * np.exp(-(frequencies / high) ** 4)
    spectrum = np.fft.rfft(RNG.standard_normal(len(t)))
    noise = np.fft.irfft(spectrum * band, n=len(t))
    return noise / np.std(noise) * (1 - np.exp(-t / attack)) * np.exp(-t / decay)


def mix(seconds, *layers):
    result = np.zeros(round(seconds * RATE))
    for offset, samples, gain in layers:
        start = round(offset * RATE)
        used = min(len(samples), len(result) - start)
        result[start:start + used] += samples[:used] * gain
    return result


def finish(samples, peak):
    samples = samples.copy()
    fade_in = round(0.004 * RATE)
    fade_out = round(0.035 * RATE)
    samples[:fade_in] *= np.linspace(0, 1, fade_in)
    samples[-fade_out:] *= np.linspace(1, 0, fade_out)
    return samples * (peak / np.max(np.abs(samples)))


def copper(pitch, seconds=0.4):
    return mix(
        seconds,
        (0, modes(seconds, pitch, ((1, 0.8, 0.14), (2.18, 0.29, 0.08), (3.97, 0.16, 0.04))), 1),
        (0, texture(0.06, 1100, 3600, 0.002, 0.018), 0.08),
    )


def bell(pitch, seconds):
    return modes(seconds, pitch, ((0.51, 0.38, 0.28), (1, 0.84, 0.44), (1.51, 0.16, 0.23),
                                  (2.04, 0.31, 0.20), (2.71, 0.18, 0.12), (4.11, 0.08, 0.09)))


def brush(seconds, low, high, pace):
    t = time(seconds)
    scrape = texture(seconds, low, high, 0.032, seconds / 2)
    return scrape * (0.32 + 0.68 * np.sin(np.pi * pace * t + 0.4) ** 2)


def ember(seconds, density):
    bed = texture(seconds, 190, 760, 0.09, seconds / 2)
    layers = [(0, bed, 0.08)]
    for offset in sorted(RNG.uniform(0.04, seconds - 0.10, density)):
        layers.append((offset, texture(0.085, 700, 3800, 0.0015, 0.015), RNG.uniform(0.04, 0.18)))
    return mix(seconds, *layers)


def whoosh(seconds, start_pitch, end_pitch):
    t = time(seconds)
    slope = (end_pitch - start_pitch) / seconds
    phase = 2 * np.pi * (start_pitch * t + slope * t ** 2 / 2)
    tone = np.sin(phase) + 0.24 * np.sin(2.07 * phase)
    arc = np.sin(np.pi * t / seconds) ** 1.6
    return (0.39 * tone + 0.28 * texture(seconds, 170, 1900, 0.07, seconds)) * arc


def make_clips():
    return {
        "bindweed.start": [finish(mix(0.55, (0, copper(590), 1), (0.12, copper(742), 0.63)), 0.36)],
        "bindweed.wall": [finish(mix(0.50, (0, brush(0.17, 430, 1550, 19), 0.32),
                                     (0.045, copper(470), 0.9), (0.09, copper(692, 0.32), 0.23)), 0.34)],
        "bindweed.arrive": [finish(mix(0.58, (0, copper(660), 0.72), (0.085, copper(880), 1)), 0.38)],
        "adder.release": [finish(mix(0.43, (0, brush(0.39, 610, 4100, 12), 0.43),
                                     (0.05, texture(0.21, 240, 680, 0.01, 0.043), 0.31)), 0.36)],
        "adder.crawl": [finish(brush(seconds, low, high, pace), peak) for seconds, low, high, pace, peak in
                        ((0.49, 590, 3200, 9.0, 0.26), (0.54, 680, 3650, 8.0, 0.24), (0.45, 490, 3100, 10.4, 0.25))],
        "adder.bite": [finish(mix(0.31, (0, texture(0.19, 650, 5400, 0.002, 0.036), 0.55),
                                  (0.007, modes(0.19, 188, ((1, 0.64, 0.025), (1.72, 0.36, 0.035))), 0.8),
                                  (0.08, brush(0.19, 850, 3700, 15), 0.10)), 0.51)],
        "adder.timeout": [finish(brush(0.40, 440, 2500, 10), 0.22)],
        "patrol.start": [finish(mix(0.93, (0, bell(287, 0.92), 1), (0.13, bell(433, 0.76), 0.28)), 0.46)],
        "patrol.end": [finish(mix(0.55, (0, bell(430, 0.52), 0.38), (0.08, bell(285, 0.46), 0.5)), 0.24)],
        "hearth.charge": [finish(mix(0.68, (0, whoosh(0.67, 110, 178), 1), (0.20, copper(349), 0.17)), 0.34)],
        "hearth.approach": [finish(mix(1.81, (0, ember(1.81, 13), 1), (0.08, bell(355, 0.96), 0.34),
                                        (0.27, bell(533, 0.81), 0.14)), 0.47)],
        "hearth.depart": [finish(mix(0.63, (0, whoosh(0.52, 194, 107), 0.8),
                                      (0, texture(0.37, 220, 1300, 0.012, 0.10), 0.25)), 0.42)],
        "hearth.arrive": [finish(mix(0.76, (0, ember(0.54, 5), 0.56), (0, bell(411, 0.75), 0.72),
                                      (0.080, bell(554, 0.65), 0.31)), 0.50)],
        "hearth.cancel": [finish(mix(0.39, (0, whoosh(0.34, 171, 83), 0.52),
                                      (0.02, texture(0.35, 510, 2250, 0.014, 0.077), 0.33)), 0.30)],
    }


def audio_bytes(samples, container, subtype):
    with io.BytesIO() as data:
        sf.write(data, samples, RATE, format=container, subtype=subtype)
        return data.getvalue()


def write_pack(clips):
    metadata = {"pack": {"min_format": [97, 1], "max_format": [97, 1],
                         "description": "Veldar — звуковые эскизы"}}
    definitions = {}
    with zipfile.ZipFile(OUT / "Veldar-audio-preview.zip", "w", zipfile.ZIP_DEFLATED) as pack:
        pack.writestr("pack.mcmeta", json.dumps(metadata, ensure_ascii=False))
        for event, variants in clips.items():
            path = event.replace(".", "/")
            names = []
            for index, sample in enumerate(variants, start=1):
                variant = f"{path}_{index}" if len(variants) > 1 else path
                names.append(f"veldar_audio_preview:{variant}")
                pack.writestr(f"assets/veldar_audio_preview/sounds/{variant}.ogg",
                              audio_bytes(sample, "OGG", "VORBIS"))
            definitions[event] = {"sounds": names}
        pack.writestr("assets/veldar_audio_preview/sounds.json", json.dumps(definitions, indent=2))


def write_listening_example(clips):
    cues = {event: variants[0] for event, variants in clips.items()}
    tracks = [
        (0.00, cues["bindweed.start"]), (1.10, cues["bindweed.wall"]), (2.15, cues["bindweed.arrive"]),
        (4.00, cues["adder.release"]), (4.75, clips["adder.crawl"][0]), (5.70, clips["adder.crawl"][1]),
        (6.65, clips["adder.crawl"][2]), (7.50, cues["adder.bite"]), (8.50, cues["adder.timeout"]),
        (10.00, cues["patrol.start"]), (11.45, cues["patrol.end"]),
        (13.00, cues["hearth.charge"]), (13.50, cues["hearth.approach"]), (15.50, cues["hearth.arrive"]),
        (17.25, cues["hearth.depart"]), (18.35, cues["hearth.cancel"]),
    ]
    samples = mix(19.2, *((offset, sample, 0.93) for offset, sample in tracks))
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", "pipe:0",
                    "-c:a", "libmp3lame", "-q:a", "3", str(OUT / "Veldar-audio-preview.mp3")],
                   input=audio_bytes(samples, "WAV", "PCM_16"), check=True)


if __name__ == "__main__":
    clips = make_clips()
    write_pack(clips)
    write_listening_example(clips)
