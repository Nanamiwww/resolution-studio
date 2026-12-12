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
    manual = prefix + "-manual.pdf"
    files = set()
    for line in manifest.read_text(encoding="utf-8").splitlines():
        entry = re.fullmatch(r"[0-9A-Fa-f]{64}  ([^/\\]+)", line)
        if entry is None or entry.group(1) in files:
            raise ValueError("Invalid SHA256SUMS entry: " + line)
        files.add(entry.group(1))
    apps = files & {prefix + "-app.zip", prefix + ".zip"}
    if len(apps) != 1 or files - {manual} != apps | {source}:
        raise ValueError("Expected a matching application, source archive and optional PDF manual")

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
    asset_root = url + "/releases/download/" + tag
    pdf_link = (f" · [PDF 手册 · Manual (中文)]({asset_root}/{manual})" if manual in files else "")
    template = (ROOT / ".github" / "release-template.md").read_text(encoding="utf-8")
    return Template(template).substitute(
        asset_root=asset_root, pdf_link=pdf_link,
        checksum_names=f"`{app}`、`{source}` 和 `{manual}`" if manual in files else f"`{app}` 和 `{source}`",
        app=app, source=source, size=size, notes=notes,
        docs=url + "/blob/" + ref,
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
