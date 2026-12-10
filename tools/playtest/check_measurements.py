"""Recount the archived 39cce21 sample. These are observations, not balance targets."""

import argparse
import re
from collections import Counter
from zipfile import BadZipFile, ZipFile


def check(label, actual, expected):
    if actual != expected:
        raise ValueError(f"{label}: {actual} != {expected}")


def density(archive):
    groups = {"mountains": Counter(), "cold": Counter(), "cave": Counter()}
    cold = {"snowy_taiga", "snowy_plains", "ice_spikes", "grove", "snowy_slopes"}
    totals = Counter()
    for seed, size in [(8675309, 3772), (42043, 4048), (123456789, 3392)]:
        log = archive.read(f"build/balance/{seed}.log").decode()
        check(seed, re.findall(r"BAL SEED (\d+)", log), [str(seed)])
        check(seed, re.findall(r"CRYSTAL PROBE PASSED (\d+)", log), [str(size)])
        seen = set()
        for row in re.findall(r"BAL ROW (.+)", log):
            meta, values = row.split(" ", 1)
            dim, x, z, _, biome, _, _, mountain, _, _, _ = meta.split(",")
            seen.add((dim, int(x), int(z)))
            counts = Counter({k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", values)})
            totals.update(counts)
            if dim == "O":
                groups["cave"].update(chunks=1, **counts)
                if mountain == "true":
                    groups["mountains"].update(chunks=1, **counts)
                elif biome in cold:
                    groups["cold"].update(chunks=1, **counts)
        check(seed, (len(seen), log.count("BAL ROW ")), (size, size))
        print(seed, size, "chunks")

    # Count all sources once, including boulders. Geodes have their own g_ prefix.
    for prefix, expected in [("s", 3103), ("d", 13476)]:
        total = sum(v for k, v in totals.items()
                    if k.startswith(prefix + "_") and not k.startswith(prefix + "_g_"))
        check(prefix, total, expected)
        print(prefix, total)
    for zone, source, expected in [
        ("mountains", "high", (279, 118, 41, 168)),
        ("cold", "high", (838, 430, 58, 260)),
        ("cave", "cave", (8500, 817, 237, 1046)),
    ]:
        group = groups[zone]
        result = (group["chunks"], *(group[f"{p}_{source}"] for p in "asd"))
        check(zone, result, expected)
        print(zone, result, f"{100 * result[-1] / result[0]:.2f} druses/100 chunks")


def survival(archive):
    for route, expected in [
        ("8675309", ("343.36", "19", "57")),
        ("8675309-replay", ("367.59", "19", "57")),
        ("42043", ("438.57", "0", "0")),
        ("123456789", ("442.03", "0", "0")),
    ]:
        log = archive.read(f"build/crystal-survival/route-{route}.log").decode()
        check(route, re.findall(r"SURVIVAL START seed=(\d+)", log), [route.split("-")[0]])
        ends = re.findall(r"SURVIVAL END ticks=2400 distance=([\d.]+) .*?"
                          r"blocks=(\d+) shardsInInventory=(\d+)", log)
        check(route, ends, [expected])
        print(route, *ends[0], "(distance, druses, shards)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", help="balance-39cce21.zip")
    args = parser.parse_args()
    try:
        with ZipFile(args.archive) as data:
            density(data)
            survival(data)
    except (OSError, BadZipFile, KeyError, ValueError) as error:
        parser.error(str(error))
