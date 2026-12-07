"""Generate the second Veldar listening pack and matched before/after excerpts."""

import io
import json
import re
import subprocess
import wave
import zipfile
from pathlib import Path

import numpy as np
import soundfile as sf

RATE = 48_000
OUT = Path(__file__).resolve().parent
ORIGINAL = OUT.parent / "Veldar-audio-preview.mp3"
NAMESPACE = "veldar_audio_preview_v2"
RNG = np.random.default_rng(4317)


def seconds(duration):
    return np.arange(round(duration * RATE)) / RATE


def decay(duration, attack, release):
    t = seconds(duration)
    return (1 - np.exp(-t / attack)) * np.exp(-t / release)


def modes(duration, root, partials, attack=0.005):
    t = seconds(duration)
    tone = np.zeros_like(t)
    for ratio, gain, release in partials:
        tone += gain * decay(duration, attack, release) * np.sin(2 * np.pi * root * ratio * t)
    return tone


def dust(duration, low, high, attack, release):
    t = seconds(duration)
    frequency = np.fft.rfftfreq(len(t), 1 / RATE)
    band = (1 - np.exp(-(frequency / low) ** 4)) * np.exp(-(frequency / high) ** 4)
    signal = np.fft.irfft(np.fft.rfft(RNG.standard_normal(len(t))) * band, n=len(t))
    return signal * decay(duration, attack, release) / np.std(signal)


def mix(duration, *events):
    signal = np.zeros(round(duration * RATE))
    for at, sound, gain in events:
        start = round(at * RATE)
        count = min(len(sound), len(signal) - start)
        if count > 0:
            signal[start : start + count] += gain * sound[:count]
    return signal


def finish(signal, peak, tail=0.058):
    signal = signal.copy()
    signal[:96] *= np.linspace(0, 1, 96)
    count = round(tail * RATE)
    signal[-count:] *= np.linspace(1, 0, count)
    return signal * (peak / np.max(np.abs(signal)))


def copper(pitch):
    return mix(
        0.52,
        (0, modes(0.52, pitch, ((0.53, 0.24, 0.11), (1, 0.86, 0.17), (1.92, 0.24, 0.07), (2.76, 0.08, 0.045))), 1),
        (0, dust(0.075, 135, 1050, 0.002, 0.015), 0.10),
    )


def rock(pitch, release=0.075):
    return mix(
        0.24,
        (0, modes(0.24, pitch, ((1, 0.85, release), (1.57, 0.48, release * 0.77), (2.3, 0.13, 0.028))), 1),
        (0, dust(0.17, 146, 960, 0.002, 0.045), 0.22),
    )


def scale_scrape(low, high, width):
    return mix(
        0.31,
        (0, dust(0.16, low, high, 0.022, width), 0.52),
        (0.105, dust(0.17, low * 1.22, high * 0.86, 0.014, width * 0.63), 0.23),
        (0.01, modes(0.19, 103, ((1, 0.3, 0.08), (1.6, 0.18, 0.045)), 0.02), 0.5),
    )


def bell(root, duration):
    return modes(
        duration, root, ((0.51, 0.50, 0.31), (1, 0.88, 0.43), (1.49, 0.23, 0.19),
                         (2.08, 0.17, 0.19), (2.64, 0.09, 0.08), (3.4, 0.05, 0.055)),
    )


def embers():
    events = []
    for moment, tone, level in ((0.07, 203, .26), (0.26, 154, .22), (0.38, 218, .35), (0.62, 177, .2),
                                (0.86, 233, .26), (1.12, 150, .17), (1.37, 178, .12)):
        events.extend(((moment, rock(tone, .035), level), (moment, dust(.091, 350, 1640, .001, .011), level * .26)))
    return mix(1.59, *events)


def ebb(root, duration, attack):
    return modes(duration, root, ((1, 0.8, .21), (1.49, .21, .075), (1.97, .35, .15), (2.97, .08, .055)), attack)


def ability_clips():
    return {
        "bindweed.start": [finish(mix(.69, (0, copper(305), .88), (.136, copper(382), .62)), .38)],
        "bindweed.wall": [finish(mix(.34, (0, rock(136), 1), (.097, rock(111, .049), .25)), .38)],
        "bindweed.arrive": [finish(mix(.62, (0, copper(364), .72), (.09, copper(454), .82)), .40)],
        "adder.release": [finish(mix(.39, (0, scale_scrape(110, 620, .063), .57), (.012, rock(107, .042), .48)), .32)],
        "adder.crawl": [finish(scale_scrape(lo, hi, width), peak) for lo, hi, width, peak in
                       ((99, 500, .055, .20), (123, 624, .071, .18), (110, 555, .059, .19))],
        "adder.bite": [finish(mix(.29, (0, dust(.075, 390, 1880, .0009, .017), .62),
                                  (.004, rock(177, .055), .87), (.039, rock(116, .042), .37)), .54)],
        "adder.timeout": [finish(mix(.37, (0, scale_scrape(89, 408, .073), .22), (.03, ebb(83, .3, .035), .46)), .16)],
        "patrol.start": [finish(bell(179, 1.15), .42)],
        "hearth.charge": [finish(mix(.72, (0, ebb(90, .70, .085), .91),
                                     (.18, ebb(118, .51, .063), .32), (.30, rock(83, .08), .08)), .36)],
        "hearth.approach": [finish(embers(), .43)],
        "hearth.arrive": [finish(mix(.86, (0, bell(359, .81), .67),
                                     (.057, copper(472), .35), (.013, rock(120, .043), .25)), .50)],
        "hearth.depart": [finish(mix(.49, (0, ebb(115, .45, .012), .6), (.075, ebb(83, .35, .029), .35)), .27)],
        "hearth.cancel": [finish(mix(.38, (0, rock(92, .075), .43), (.014, ebb(73, .36, .053), .62)), .24)],
    }


def critical():
    duration = 14.0
    t = seconds(duration)
    swell = .57 + .30 * np.cos(2 * np.pi * t / duration) + .13 * np.sin(4 * np.pi * t / duration)
    bed = swell * (.026 * np.sin(2 * np.pi * 53 * t) + .032 * np.sin(2 * np.pi * 106 * t)
                   + .023 * np.sin(2 * np.pi * 159 * t) + .008 * np.sin(2 * np.pi * 213 * t))
    events = []
    for moment, pitch, amount in ((.42, 72, .6), (3.89, 61, .38), (8.19, 65, .56), (11.54, 54, .38)):
        pulse = modes(1.70, pitch, ((1, .53, .26), (1.99, .42, .22), (2.99, .16, .15), (3.98, .07, .08)), .048)
        events.append((moment, pulse, amount))
    return finish(bed + mix(duration, *events), .35, .10)


def void_entry():
    duration = 1.64
    t = seconds(duration)
    # A descending resonant body, followed by a softer answer on the same pitch family.
    phase = 2 * np.pi * (55 * t + 5.4 * (1 - np.exp(-6 * t)))
    descent = (.86 * np.sin(phase) + .52 * np.sin(2 * phase) + .25 * np.sin(3 * phase)
               + .10 * np.sin(4.02 * phase)) * decay(duration, .055, .27)
    answer = modes(1.19, 57, ((1, .55, .28), (1.99, .42, .21), (3.01, .17, .14)), .044)
    overtone = modes(1.27, 154, ((1, .68, .25), (1.48, .15, .16), (2, .07, .12)), .11)
    return finish(mix(duration, (0, descent, .92), (.28, answer, .74), (.14, overtone, .21)), .40, .09)


def pcm(data):
    with io.BytesIO() as raw:
        with wave.open(raw, "wb") as stream:
            stream.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
            stream.writeframes(np.round(np.clip(data, -1, 1) * 32767).astype("<i2").tobytes())
        return raw.getvalue()


def encode(data, destination, codec, quality):
    subprocess.run(
        ("ffmpeg", "-v", "error", "-y", "-i", "pipe:0", "-map_metadata", "-1", "-c:a", codec, "-q:a", quality, str(destination)),
        input=pcm(data), check=True,
    )


def assemble(clips):
    timecode = (
        (0, "bindweed.start", 0), (1.10, "bindweed.wall", 0), (2.15, "bindweed.arrive", 0),
        (4, "adder.release", 0), (5.24, "adder.crawl", 0), (6.59, "adder.crawl", 1),
        (7.51, "adder.bite", 0), (8.49, "adder.timeout", 0), (10, "patrol.start", 0),
        (13, "hearth.charge", 0), (13.73, "hearth.approach", 0), (15.52, "hearth.arrive", 0),
        (17.24, "hearth.depart", 0), (18.35, "hearth.cancel", 0),
    )
    return mix(19.2, *((at, clips[event][variant], .93) for at, event, variant in timecode))


def loudness(samples):
    result = subprocess.run(
        ("ffmpeg", "-hide_banner", "-i", "pipe:0", "-af", "loudnorm=print_format=json", "-f", "null", "-"),
        input=pcm(samples), capture_output=True, check=True,
    )
    parsed = json.loads(re.search(rb"\{[\s\S]*?\}", result.stderr)[0])
    return float(parsed["input_i"])


def write_comparison(after):
    before = np.frombuffer(subprocess.run(
        ("ffmpeg", "-v", "error", "-i", str(ORIGINAL), "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-"),
        capture_output=True, check=True,
    ).stdout, dtype="<f4")
    # Match integrated loudness per pair. Keep original rests inside the samples.
    groups = ((0, 2.85), (4, 9.02), (10, 12.08), (13, 18.95))
    parts = []
    start = 0.15
    for a, b in groups:
        pair = [source[round(a * RATE) : round(b * RATE)] for source in (before, after)]
        levels = [loudness(item) for item in pair]
        ceiling = min(level + 20 * np.log10(.82 / np.max(np.abs(item))) for level, item in zip(levels, pair))
        target = min(-22, ceiling)
        gains = [10 ** ((target - level) / 20) for level in levels]
        print(f"A/B {a:.2f}–{b:.2f}, starts {start:.2f}/{start + b - a + .30:.2f}, "
              f"LUFS {loudness(pair[0] * gains[0]):.1f}/{loudness(pair[1] * gains[1]):.1f}")
        for item, gain in zip(pair, gains):
            parts.append((start, item, gain))
            start += b - a + .30
        start += .48
    encode(mix(start, *parts), OUT / "Veldar-audio-A-B.mp3", "libmp3lame", "3")


def main():
    clips = ability_clips()
    after = assemble(clips)
    encode(after, OUT / "Veldar-audio-preview-v2.mp3", "libmp3lame", "3")
    write_comparison(after)
    clips["ether.critical"] = [critical()]
    clips["ether.void_entry"] = [void_entry()]
    definitions = {}
    folder = OUT / "ogg"
    with zipfile.ZipFile(OUT / "Veldar-audio-preview-v2.zip", "w", zipfile.ZIP_DEFLATED) as pack:
        pack.writestr("pack.mcmeta", json.dumps({
            "pack": {"min_format": [97, 1], "max_format": [97, 1], "description": "Veldar — звуковая проба 2"},
        }, ensure_ascii=False))
        for event, sounds in clips.items():
            stem = event.replace(".", "/")
            variants = []
            for index, signal in enumerate(sounds, 1):
                name = stem if len(sounds) == 1 else f"{stem}_{index}"
                file = folder / (name + ".ogg")
                file.parent.mkdir(parents=True, exist_ok=True)
                sf.write(file, signal, RATE, format="OGG", subtype="VORBIS")
                pack.write(file, f"assets/{NAMESPACE}/sounds/{name}.ogg")
                variants.append(f"{NAMESPACE}:{name}")
            definitions[event] = {"sounds": variants}
        pack.writestr(f"assets/{NAMESPACE}/sounds.json", json.dumps(definitions, indent=2))
    print("Critical loop", loudness(clips["ether.critical"][0]), "LUFS, before the game's ambient volume")


if __name__ == "__main__":
    main()
