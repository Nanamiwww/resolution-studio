"""Package the public sample projects or check the checked-in ZIP against their inputs."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
SAMPLES = ROOT / "samples"
ARCHIVE = ROOT / "docs" / "downloads" / "Resolution-Studio-examples.zip"
PREFIX = "Resolution-Studio-examples/"


def collect():
    members = {"README.md"}
    for name in ("MTF", "CTF", "Compare"):
        project = name + ".rsproj"
        members.add(project)
        data = json.loads((SAMPLES / project).read_text(encoding="utf-8"))
        sources = [data["image"]] + [r["source"] for r in data["edge"]["saved"]]
        for source in sources:
            rel = source["relative"]
            path = PurePosixPath(rel)
            if (source["path"] != rel or path.is_absolute() or ".." in path.parts
                    or ":" in rel or "\\" in rel or path.suffix != ".tif"):
                raise ValueError("Expected a portable image path in " + project)
            raw = (SAMPLES / rel).read_bytes()
            if len(raw) != source["size"] or hashlib.sha256(raw).hexdigest() != source["sha256"]:
                raise ValueError("Sample differs from the saved project: " + rel)
            members.add(rel)
    for result in ("MTF.csv", "MTF.png", "CTF.csv", "CTF.png",
                   "sigma-0.8.csv", "sigma-1.1.csv", "sigma-1.6.csv"):
        members.add("results/" + result)
    payload = {}
    for name in sorted(members):
        raw = (SAMPLES / name).read_bytes()
        if name.endswith((".md", ".csv", ".rsproj")):
            raw = raw.replace(b"\r\n", b"\n")
        payload[PREFIX + name] = raw
    return payload


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="regenerate the examples ZIP")
    args = parser.parse_args()
    files = collect()
    if args.write:
        ARCHIVE.parent.mkdir(parents=True, exist_ok=True)
        with ZipFile(ARCHIVE, "w") as archive:
            for name, data in files.items():
                info = ZipInfo(name, (2000, 1, 1, 0, 0, 0))
                info.create_system = 3
                info.external_attr = 0o100644 << 16
                archive.writestr(info, data, compress_type=ZIP_DEFLATED)
    with ZipFile(ARCHIVE) as archive:
        if sorted(archive.namelist()) != sorted(files) or any(
                archive.read(name) != data for name, data in files.items()):
            raise ValueError("Examples ZIP is stale. Run python scripts/examples.py --write")
    print("Verified sample projects and ZIP contents:", len(files), "files")


if __name__ == "__main__":
    main()
