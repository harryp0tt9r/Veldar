"""Package the verified Gradle artifact for the local playtest."""

import argparse
import json
import os
import re
import subprocess
from hashlib import sha256
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[2]
PROPERTIES = Path("gradle.properties")
VERSION_CHECK = Path("src/main/java/dev/veldar/net/VersionCheck.java")
CHECKLIST = Path("docs/CHECKLIST.md")
GUIDES = tuple(Path("docs") / name for name in (
    "IZBORNIK_0.5.2.md", "IZBORNIK_0.5.3.md", "LOCAL_0.6.md", "UPGRADES_0.6.12.md",
))


def main():
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Use the JAR built in this checkout after switching to the verified revision. "
               "The JAR does not embed its source revision.",
    )
    parser.add_argument("--revision", required=True, help="Git revision used for the verified build")
    args = parser.parse_args()
    revision = subprocess.check_output(
        ["git", "rev-parse", "--verify", "--end-of-options", f"{args.revision}^{{commit}}"],
        cwd=ROOT, text=True,
    ).strip()
    checkout = Path(subprocess.check_output(
        ["git", "rev-parse", "--show-toplevel"], cwd=ROOT, text=True,
    ).strip()).resolve()
    if checkout != ROOT:
        parser.error("Run the packaging script from the repository checkout used for the build")
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    if revision != head:
        parser.error(f"Verified revision {revision} differs from checkout HEAD {head}")
    changed_inputs = subprocess.check_output(
        ["git", "status", "--porcelain=v1", "--", PROPERTIES, VERSION_CHECK, CHECKLIST, *GUIDES],
        cwd=ROOT, text=True,
    ).rstrip()
    if changed_inputs:
        parser.error(f"Packaging inputs differ from HEAD:\n{changed_inputs}")

    properties = dict(
        line.split("=", 1)
        for line in (ROOT / PROPERTIES).read_text().splitlines()
        if line.strip() and not line.lstrip().startswith("#")
    )
    version = properties["version"]
    minecraft = properties["minecraft_version"]
    loader = properties["loader_version"]
    fabric = properties["fabric_api_version"]
    version_check = (ROOT / VERSION_CHECK).read_text()
    protocol_match = re.search(r'Veldar\.version\(\) \+ "\+protocol\.(\d+)"', version_check)
    if protocol_match is None:
        parser.error("Could not read the network protocol from VersionCheck.java")
    protocol = f"{version}+protocol.{protocol_match.group(1)}"

    mod_name = f"veldar-{version}.jar"
    mod_path = ROOT / "build/libs" / mod_name
    if not mod_path.is_file():
        parser.error(f"Build the verified revision first. Missing {mod_path}")

    api_name = f"fabric-api-{fabric}.jar"
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    cache = gradle_home / "caches/modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api" / fabric
    api_paths = sorted(cache.glob(f"*/{api_name}"))
    if not api_paths:
        parser.error(f"Missing {api_name} in {cache}")

    mod_bytes = mod_path.read_bytes()
    api_bytes = api_paths[0].read_bytes()
    if any(path.read_bytes() != api_bytes for path in api_paths[1:]):
        parser.error(f"Conflicting cached copies of {api_name}")

    with ZipFile(mod_path) as artifact:
        mod = json.loads(artifact.read("fabric.mod.json"))
        archives = {entry["file"] for entry in mod.get("jars", [])}
        if (mod["id"], mod["version"]) != ("veldar", version) or not any(
            "/veldar-graves-" in name and name in artifact.namelist() for name in archives
        ):
            parser.error(f"{mod_path} must be the remapped Veldar JAR with the bundled obelisk mod")
    with ZipFile(api_paths[0]) as artifact:
        api = json.loads(artifact.read("fabric.mod.json"))
        if (api["id"], api["version"]) != ("fabric-api", fabric):
            parser.error(f"{api_paths[0]} has unexpected Fabric API metadata")

    readme = f"""# Veldar {version} · Свод и плейтест

Minecraft Java Edition {minecraft}, Java 25, Fabric Loader {loader}, Fabric API {fabric}.
Сетевой протокол `{protocol}`. Проверенная ревизия `{revision}`.

1. Установите Minecraft {minecraft} с Fabric Loader {loader} и выберите Java 25 на клиенте и выделенном сервере.
2. Скопируйте оба файла из `client/mods` в папку `mods` клиентского профиля. Для выделенного сервера используйте оба файла из `server/mods`. Уберите из этих папок старые версии Veldar и Fabric API. Мод обелисков уже вложен в Veldar.
3. Для одиночного прохождения запустите обычный мир. Для игры вместе запустите выделенный сервер и подключитесь к нему с клиентских профилей. Если обновляете мир, перед запуском остановите сервер и сохраните копию мира.
4. Откройте [CHECKLIST.md](CHECKLIST.md), выберите маршрут и запишите результат. Команды и условия стенда приведены в чек-листе.

На старте можно выдать одну подлинную вещь I каждому участнику. В этой сборке отсутствует игровая добыча Слезы. Подъём III и следующие этапы доступны для отдельного стендового прогона с выданной Слезой.

Хеши обеих копий указаны в `SHA256SUMS`. После распаковки их можно сверить из корня набора командой `shasum -a 256 -c SHA256SUMS`.
"""
    mods = {
        f"{side}/mods/{name}": content
        for side in ("client", "server")
        for name, content in ((mod_name, mod_bytes), (api_name, api_bytes))
    }
    checksums = "".join(f"{sha256(content).hexdigest()}  {name}\n" for name, content in mods.items())
    entries = {
        "README.md": readme.encode(),
        "CHECKLIST.md": (ROOT / CHECKLIST).read_bytes(),
        **{path.name: (ROOT / path).read_bytes() for path in GUIDES},
        "SHA256SUMS": checksums.encode(),
        **mods,
    }
    output = ROOT / "build/playtest" / f"veldar-{version}-playtest-{revision[:8]}.zip"
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".zip.tmp")
    try:
        with ZipFile(temporary, "w") as archive:
            for name, content in entries.items():
                archive.writestr(ZipInfo(name), content, compress_type=ZIP_DEFLATED)
        with ZipFile(temporary) as archive:
            if archive.testzip() or any(archive.read(name) != content for name, content in entries.items()):
                raise ValueError(f"ZIP verification failed for {temporary}")
        temporary.replace(output)
    finally:
        temporary.unlink(missing_ok=True)
    print(f"{output}\n{checksums}", end="")


if __name__ == "__main__":
    main()
