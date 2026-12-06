"""Build the catalog and bundled packages, then stage the compiled loader."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
BUILDS = [357200, 358200, 358207]
PORTS = {
    "benjii.dev.theme.nocturne": "4cea4803d08e45017a6657f4d7f65199466d789f65e394bf15afb0b34d8540fd",
    "benjii.dev.theme.obsidian": "19001ab1f78310e618e7ed694d601e031bf0e9455f8818910feeaf1fef62eb12",
}
LIMIT = 32 << 20


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def stage(args):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:[-.][0-9A-Za-z.-]+)?", args.release):
        raise ValueError("Expected a version tag")
    args.bundle = args.bundle.resolve()
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    metadata = dict(format=1, release=args.release, sourceCommit=commit, phoenixBuilds=BUILDS)
    if args.module:
        data = args.module.read_bytes()
        with ZipFile(args.module) as loader, ZipFile(args.bundle) as bundle:
            if loader.read("assets/sabicord/bundled.zip") != args.bundle.read_bytes():
                raise ValueError("Loader does not contain the staged bundle")
            catalog = json.loads((args.site / "index.json").read_text(encoding="utf-8"))
            if set(bundle.namelist()) != {f'{item["kind"]}s/{item["id"]}.zip' for item in catalog["packages"]}:
                raise ValueError("Bundle and catalog differ")
        if len(data) > LIMIT or catalog["sourceCommit"] != commit or catalog["release"] != args.release:
            raise ValueError("Loader size or catalog provenance is invalid")
        digest = sha256(data)
        loaders = args.site / "loaders"
        loaders.mkdir(exist_ok=True)
        (loaders / (digest + ".apk")).write_bytes(data)
        write_json(args.site / "loader.json", dict(metadata, moduleSha256=digest, phoenixActivationBuilds=[358200]))
        return

    args.bundle.parent.mkdir(parents=True, exist_ok=True)
    packages = []
    ids = set()
    with ZipFile(args.bundle, "w") as bundled:
        for kind, directory in (("plugin", "plugins"), ("theme", "themes")):
            sources = []
            for manifest in sorted((ROOT / directory).glob("*/manifest.json")):
                output = args.bundle.parent / (kind + "-" + manifest.parent.name + ".zip")
                if kind == "plugin":
                    subprocess.run(["node", ROOT / "tools/build-plugin.mjs", manifest.parent, output], cwd=ROOT, check=True)
                else:
                    with ZipFile(output, "w") as theme:
                        for source in sorted(manifest.parent.rglob("*")):
                            if source.is_file():
                                theme.write(source, source.relative_to(manifest.parent).as_posix())
                sources.append(output)
            if kind == "theme":
                for package_id, expected in PORTS.items():
                    path = args.site / "packages" / kind / package_id / "1.1.7.zip"
                    if sha256(path.read_bytes()) != expected:
                        raise ValueError(f"Pinned theme checksum mismatch: {package_id}")
                    sources.append(path)
            for path in sources:
                data = path.read_bytes()
                with ZipFile(path) as package:
                    if len(data) > LIMIT or sum(file.file_size for file in package.infolist()) > LIMIT:
                        raise ValueError(f"Package too large: {path}")
                    manifest = json.loads(package.read("manifest.json"))
                package_id = manifest["id"]
                version = manifest.get("version", args.release)
                if package_id in ids or not re.fullmatch(r"[a-zA-Z0-9_.-]+", package_id) or package_id in {".", ".."}:
                    raise ValueError(f"Invalid or duplicate package ID: {package_id}")
                if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:[-.][0-9A-Za-z.-]+)?", version):
                    raise ValueError(f"Invalid package version: {package_id}")
                ids.add(package_id)
                digest = sha256(data)
                relative = f"packages/{kind}/{package_id}/{version}.zip"
                target = args.site / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
                entry = dict(kind=kind, id=package_id, version=version, path=relative, size=len(data), sha256=digest)
                if kind == "plugin":
                    entry["apiRange"] = manifest["dependencies"]["sabicord.api"]["version"]
                packages.append(entry)
                bundled.writestr(f"{kind}s/{package_id}.zip", data)
    write_json(args.site / "index.json", dict(metadata, packages=packages))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release")
    parser.add_argument("site", type=Path)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("--module", type=Path)
    stage(parser.parse_args())
