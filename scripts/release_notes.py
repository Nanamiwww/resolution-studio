"""Render GitHub release notes using the exact filenames in the verified build."""
import argparse
import os
from pathlib import Path
import re
from string import Template
import sys

ROOT = Path(__file__).resolve().parents[1]


def render(tag, repository, manifest):
    if not re.fullmatch(r"v[0-9][0-9A-Za-z.-]*", tag):
        raise ValueError("Expected a v-prefixed version tag")
    prefix = "Resolution-Studio-" + tag[1:]
    source = prefix + "-source.zip"
    files = set()
    for line in manifest.read_text(encoding="utf-8").splitlines():
        entry = re.fullmatch(r"[0-9A-Fa-f]{64}  ([^/\\]+)", line)
        if entry is None:
            raise ValueError("Invalid SHA256SUMS entry: " + line)
        files.add(entry.group(1))
    apps = files & {prefix + "-app.zip", prefix + ".zip"}
    if len(apps) != 1 or files != apps | {source}:
        raise ValueError("Expected one application bundle and one matching source archive")

    url = "https://github.com/" + repository
    highlights = ROOT / "docs" / "releases" / (tag + ".md")
    if highlights.is_file():
        notes = highlights.read_text(encoding="utf-8").strip()
    else:
        changes = url + "/blob/" + tag + "/CHANGELOG.md"
        notes = ("## 版本更新\n\n本版变更见[更新记录](" + changes + ")。\n\n"
                 "## English summary\n\nDownload the application bundle above for Windows or ImageJ/Fiji. "
                 "[Changes in " + tag + "](" + changes + ").")

    app = apps.pop()
    bundle = manifest.with_name(app)
    size = f" · {bundle.stat().st_size / (1024 ** 2):.1f} MiB" if bundle.is_file() else ""
    # Archived releases predate the examples and the project license on main.
    ref = "main" if app == prefix + ".zip" else tag
    template = (ROOT / ".github" / "release-template.md").read_text(encoding="utf-8")
    return Template(template).substitute(
        asset_root=url + "/releases/download/" + tag,
        app=app, source=source, size=size, notes=notes,
        docs=url + "/blob/" + ref,
        banner=f"https://raw.githubusercontent.com/{repository}/{ref}/docs/images/banner.png",
        examples=url + "/raw/" + ref + "/docs/downloads/Resolution-Studio-examples.zip")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "Nanamiwww/resolution-studio"))
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    content = render(args.tag, args.repo, args.manifest)
    if args.output:
        args.output.write_bytes(content.encode("utf-8"))
    else:
        sys.stdout.buffer.write(content.encode("utf-8"))
