#!/usr/bin/env python3
"""Render the Veldar sound bank. Requires numpy and soundfile. No sampled sources."""
import json
import re
import zlib
from pathlib import Path

import numpy as np
import soundfile as sf

from gen_ether_heartbeat import RATE, bed, filtered_white, time

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/veldar"

# Bell partials are intentionally inharmonic. Each layer is a damped mode, a
# band of turbulent air or a small cluster of impacts, in seconds and Hz.
MODES = {
    "glass": [(1, 1), (2.007, .35), (3.52, .23), (5.12, .10)],
    "bronze": [(1, 1), (1.492, .67), (2.73, .43), (4.18, .26), (6.79, .19)],
    "wood": [(1, 1), (2.22, .33), (3.78, .15)],
    "horn": [(1, .64), (2, .86), (3, .53), (4, .21), (5, .13), (6, .09)],
    "reed": [(1, 1), (1.011, .54), (2, .18), (3, .12)],
}


class Mix:
    def __init__(self, seed):
        self.rng = np.random.default_rng(seed)
        self.track = np.zeros(4 * RATE)
        self.end = 0

    def add(self, at, signal):
        start = round(at * RATE)
        stop = start + len(signal)
        self.track[start:stop] += signal
        self.end = max(self.end, stop)

    def tone(self, at, hz, duration, gain, voice="glass", bend=0, attack=.003):
        t = time(duration)
        env = (1 - np.exp(-t / attack)) * (1 - t / duration) ** 2
        phase = 2 * np.pi * hz * (t + bend * .068 * (1 - np.exp(-t / .068)))
        if voice == "horn":
            phase += .13 * np.sin(32 * t)
        for ratio, amp in MODES[voice]:
            layer = np.sin(phase * ratio) * np.exp(-t * ratio / duration)
            self.add(at, gain * env * amp * layer)

    def air(self, at, band, duration, gain, peak=.12):
        t = time(duration) / duration
        wave = filtered_white(self.rng, duration, *band)
        env = np.where(t < peak, t / peak, (1 - t) / (1 - peak))
        self.add(at, gain * wave * np.sin(np.pi * env / 2) ** 2)

    def grit(self, at, span, count, hz, gain):
        for _ in range(count):
            offset = self.rng.random()
            f = hz * self.rng.uniform(.67, 1.6)
            self.air(at + offset * span, (f, f * 3.2), self.rng.uniform(.018, .078),
                     gain * (1 - .75 * offset), .08)

    def hit(self, at, hz, gain=1, tail=.24):
        self.tone(at, hz, tail, gain, "wood", .86, .0018)
        self.air(at, (hz * .84, hz * 4), tail * .66, .52 * gain, .05)
        self.air(at, (800, 4200), .04, .18 * gain, .055)

    def finish(self, target):
        clip = self.track[:self.end]
        # Sparse early reflections and a diffused tail. Keep mono for world panning.
        wet = np.zeros(len(clip) + round(.22 * RATE))
        for delay, gain in [(0, 1), (.021, .095), (.034, -.069), (.059, .08), (.092, .046), (.137, -.027), (.19, .015)]:
            i = round(delay * RATE)
            wet[i:i + len(clip)] += clip * gain
        wave = np.tanh(wet * 1.18)
        peak = np.max(np.abs(wave))
        rms = np.sqrt(np.mean(wave ** 2))
        return wave * min(.79 / peak, target / rms)


# A shared D / A sonority connects the hearth, lantern and rites.
# Entries are instrument, interval between attacks, duration of each note, pitches.
PHRASES = {
    "hearth.approach": ("reed", .16, 1.15, [147, 220, 294]),
    "hearth.arrive": ("glass", .085, 1.45, [294, 440, 587, 880]),
    "hearth.bind": ("bronze", .13, .96, [220, 440, 659]),
    "hearth.cancel": ("reed", .084, .42, [294, 196, 147]),
    "hearth.charge": ("glass", .088, .65, [220, 330]),
    "hearth.depart": ("reed", .065, .81, [587, 440, 220]),
    "hearth.flare": ("horn", .25, 1.32, [196, 294]),
    "memory.rise": ("glass", .12, 1.42, [330, 494, 740, 988]),
    "grave.candle": ("bronze", .12, 1.6, [392, 587]),
    "patrol.start": ("bronze", .033, 1.82, [174.6, 349]),
    "rite.start": ("glass", .15, 1.18, [196, 294, 392]),
    "rite.finish": ("bronze", .11, 2.27, [147, 220, 294, 440, 587]),
    "crucible.ignite": ("bronze", .068, .53, [165, 330]),
    "crucible.draw": ("reed", .15, 1.14, [165, 247, 330]),
    "crucible.offer": ("glass", .04, .39, [494, 740]),
    "crucible.focus": ("reed", .06, 1.54, [220, 221.5, 330]),
    "crucible.finish": ("glass", .057, 1.04, [330, 494, 659]),
    "crucible.fail": ("wood", .095, .49, [247, 196, 110]),
    "station.insert": ("bronze", .061, .43, [293, 440]),
    "station.charged": ("glass", .105, 1.31, [440, 659, 880]),
    "station.take": ("wood", .037, .22, [440, 294]),
    "ether.shard": ("glass", .032, .37, [659, 988]),
    "vein.note": ("glass", 0, .47, [392]),
    "vein.drop": ("bronze", .034, .32, [247, 494]),
    "star.bounce": ("glass", .053, .84, [523, 784]),
    "wind.waymarks": ("horn", .16, 1.36, [147, 220]),
    "recall.call": ("horn", .11, 1.22, [165, 110]),
    "bindweed.arrive": ("wood", .042, .43, [220, 330, 494]),
    "cue.done": ("glass", .064, .44, [440, 659]),
    "cue.refuse": ("wood", 0, .25, [196]),
    "cue.ack": ("wood", 0, .115, [740]),
    "cue.empty": ("wood", .083, .16, [247, 165]),
}

METAL = {
    "iron.tocsin": (196, 2.65, 1), "iron.rescue": (293, 1.13, 2),
    "iron.surety": (247, .85, 2), "iron.absorb": (174, .37, 1),
    "iron.strike": (320, .39, 2), "iron.transfer": (220, .57, 3),
    "iron.raise": (277, .66, 4), "iron.exhaust": (140, .61, 3),
    "iron.snap": (392, .51, 4), "station.forge": (185, .76, 2),
    "gear.master": (263, .53, 3), "gear.veladium": (415, .33, 2),
}

# Low body, edge, number of grains, duration.
EARTH = {
    "trench.column": (86, 680, 8, .21), "trench.press": (64, 355, 24, .64),
    "star.land": (95, 740, 10, .34), "star.crash": (57, 580, 23, .69),
    "bindweed.start": (117, 1220, 7, .26), "bindweed.wall": (89, 1650, 14, .36),
    "recall.return": (61, 330, 29, 1.16), "chase.mark": (124, 436, 7, .25),
}

# Bandpass limits, length, position of the air peak, voiced resonance.
BREATH = {
    "adder.release": (830, 4920, .61, .27, 255), "adder.crawl": (740, 3350, .21, .46, 0),
    "adder.bite": (1350, 6180, .31, .11, 324), "adder.timeout": (560, 2840, .58, .23, 0),
    "chase.steer": (690, 3190, .35, .47, 0), "cue.interrupt": (275, 1720, .32, .17, 0),
    "drought.wheeze": (330, 1520, .86, .36, 198), "drought.census": (990, 4260, .43, .29, 0),
    "resin.sweep": (128, 1330, .47, .39, 99), "resin.roar": (70, 480, 1.28, .18, 78),
    "resin.release": (219, 1040, 1.42, .48, 165), "star.leap": (144, 1860, .65, .29, 293),
    "obelisk.drain": (240, 890, 1.08, .68, 185), "ether.void_entry": (61, 390, 1.7, .15, 73),
    "patrol.wicket": (150, 810, .75, .49, 233), "ether.drink": (230, 1170, .23, .23, 0),
}

MATERIALS = {"basalt": (115, 590), "bronze": (244, 1320), "crystal": (659, 2250),
             "wood": (186, 812), "herb": (0, 1580)}


def render(key, variant):
    mix = Mix(zlib.crc32(key.encode()) + variant)
    group, action = key.split(".")
    target = .093
    if key == "ether.critical":
        pulse = bed(mix.rng, True)
        t = np.arange(len(pulse)) / RATE
        # Integer cycles across the loop, with a gentle rising undertone between beats.
        wind = filtered_white(mix.rng, t[-1] + 1/RATE, 115, 620)
        mask = np.minimum(1, np.minimum(t, 14 - t) / .25)
        return pulse + mask * (.009 * wind + .018 * np.sin(2*np.pi*73*t) * np.sin(np.pi*t/2)**2)
    if key == "station.weave":
        # Tool dragged across oak, two dry mallet strikes and a short fastening click.
        spread = mix.rng.uniform(.89, 1.12)
        mix.air(0, (340, 2480), .137, .21, .29)
        mix.grit(0, .108, 15, 950, .126)
        for at, hz, weight in [(.092, 176, .73), (.092 + .129 * spread, 132, 1)]:
            mix.hit(at, hz * spread, weight, .121)
            mix.tone(at, 377 * spread, .075, .41 * weight, "wood", .065, .001)
            mix.air(at + .004, (1260, 4560), .034, .32 * weight, .07)
        latch = .092 + .129 * spread + .068
        mix.hit(latch, 413, .38, .053)
        mix.grit(latch, .024, 5, 1750, .156)
        target = .079
    elif key in PHRASES:
        voice, interval, tail, notes = PHRASES[key]
        for i, hz in enumerate(notes):
            at = i * interval
            mix.tone(at, hz, tail, .48 / (1 + i*.17), voice, -.032,
                     {"horn": .084, "reed": .054}.get(voice, .003))
        if group in ("hearth", "rite", "crucible", "wind", "recall"):
            mix.air(0, (165, 1280), tail, .095, .54 if action in ("charge", "draw", "depart") else .18)
        if group in ("station", "cue", "vein", "bindweed"):
            mix.hit(0, 185, .41, .105)
        if action in ("finish", "arrive", "charged", "rise"):
            mix.grit(.04, .37, 12, 2270, .078)
        if group == "cue" or key in ("vein.note", "ether.shard", "crucible.offer"):
            target = .051
    elif key in METAL:
        hz, tail, count = METAL[key]
        mix.hit(0, hz * .43, .83)
        for i in range(count):
            at = i * .059
            ratio = (.79 if action in ("exhaust", "snap") else 1.19) ** i
            mix.tone(at, hz * ratio, tail, .48/(i+1), "bronze")
            mix.grit(at, .032, 4, hz*5, .19)
        if action == "tocsin":
            mix.tone(.002, hz * 1.006, 2.54, .32, "bronze")
            target = .12
    elif key in EARTH:
        hz, edge, grains, tail = EARTH[key]
        mix.hit(0, hz, 1, tail)
        mix.grit(.015, tail*.79, grains, edge, .24)
        mix.air(0, (hz, hz*3.5), tail, .37)
        if group in ("star", "recall"):
            mix.tone(.028, 294, tail*1.24, .17, "bronze")
        if action == "column":
            target = .046
    elif key in BREATH:
        low, high, tail, peak, hz = BREATH[key]
        mix.air(0, (low, high), tail, .3, peak)
        mix.air(.034, (low * 2, high * 1.4), tail*.7, .12, .65)
        if hz:
            mix.tone(.015, hz, tail*1.1, .33, "horn" if action == "roar" else "reed",
                     -.58 if action in ("leap", "release", "wicket") else .83, tail*.15)
        if group in ("adder", "drought", "patrol"):
            mix.grit(.012, tail*.79, 11, low*1.8, .21)
        if action in ("bite", "void_entry", "roar", "drain"):
            mix.hit(tail*peak, 76 if action != "drain" else 161, 1, .39)
        if action == "drink":
            for i in range(4):
                mix.tone(i*.047, mix.rng.uniform(245, 492), .09, .46, "reed", -.67)
        if action in ("crawl", "steer", "drink"):
            target = .048
    else:
        hz, grit = MATERIALS[group]
        tail, grains, target = {"tap": (.095, 3, .044), "step": (.13, 6, .047),
                                "break": (.36, 16, .098), "place": (.22, 6, .075)}[action]
        if hz:
            mix.hit(0, hz*.67, .68, tail)
            if group in ("crystal", "bronze"):
                mix.tone(0, hz, tail*1.7, .37, "glass" if group == "crystal" else "bronze")
        mix.grit(0, tail*.74, grains, grit, .22)
        mix.air(0, (grit*.29, grit*1.65), tail, .15)
    return mix.finish(target)


def main():
    source = ROOT / "src/main/java/dev/veldar/fx/VeldarSound.java"
    bank = {}
    for key in re.findall(r'^\s*[A-Z_]+\("([a-z_.]+)"\)', source.read_text(), re.M):
        sounds = []
        variants = 3 if key in ("adder.crawl", "trench.column", "iron.absorb", "iron.strike",
                                 "ether.drink", "station.weave") or key.split(".")[0] in MATERIALS else 1
        for i in range(variants):
            name = key.replace(".", "/") + (f"_{i + 1}" if variants > 1 else "")
            dest = ASSETS / f"sounds/{name}.ogg"
            dest.parent.mkdir(parents=True, exist_ok=True)
            # Reduce the waveform level, preserving packet volume and thus audibility radius.
            samples = render(key, i)
            samples *= min(.63, .29 / np.max(np.abs(samples)))
            sf.write(dest, samples, RATE, format="OGG", subtype="VORBIS")
            clip, rate = sf.read(dest)
            assert clip.ndim == 1 and rate == RATE and .05 < np.max(np.abs(clip)) < .35, dest
            resource = f"veldar:{name}"
            sounds.append({"name": resource, "stream": True} if key == "ether.critical" else resource)
        bank[key] = {"sounds": sounds}
    (ASSETS / "sounds.json").write_text(json.dumps(bank, indent="\t") + "\n")
    print(len(bank), "events,", sum(len(v["sounds"]) for v in bank.values()), "clips")


if __name__ == "__main__":
    main()
