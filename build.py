"""Build the standalone and plugin JARs from pinned sources, then test the packaged code."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import zipfile

from scripts.manual import PDF, PDF_RECORD, build_manual, manual_index, print_edition

ROOT = Path(__file__).resolve().parent
BUILD = Path(os.environ.get("RESSTUDIO_BUILD", ROOT / "_build")).resolve()
DIST = ROOT / "dist"
DEPS = {
    "imagej": ("imagej/ImageJ", "4c4975d6df7cf89334e7bc7bb56c48f7b204f244",
               "5496a828e578da6fe6fc0f21623b091302aba19f837203a92ab629ff996d6fb9"),
    "flatlaf": ("JFormDesigner/FlatLaf", "08af237ddcde176601013472fb26ad7822008872",
                "e06d7d0a0dd3a7b4bda254358f99ccd3175a114d6435b3eadbc766c5386b97d6"),
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def java_tool(name):
    home = os.environ.get("JAVA_HOME")
    exe = name + (".exe" if os.name == "nt" else "")
    return str(Path(home, "bin", exe)) if home else exe


def compile_java(sources, target, release=8, classpath=()):
    target.mkdir(parents=True, exist_ok=True)
    args = ["--release", str(release), "-encoding", "UTF-8", "-nowarn", "-d", str(target)]
    if classpath:
        args += ["-cp", os.pathsep.join(map(str, classpath))]
    args += [str(p) for p in sorted(sources)]
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=BUILD, delete=False) as file:
        for arg in args:
            file.write('"' + arg.replace("\\", "/").replace('"', '\\"') + '"\n')
    try:
        subprocess.run([java_tool("javac"), "-J-Dfile.encoding=UTF-8", "@" + file.name], check=True)
    finally:
        Path(file.name).unlink()


def upstream(name, work):
    repo, commit, checksum = DEPS[name]
    cache = Path(os.environ.get("RESSTUDIO_DEPS", BUILD / "downloads"))
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / (name + ".zip")
    if not archive.is_file() or digest(archive) != checksum:
        url = "https://codeload.github.com/{}/zip/{}".format(repo, commit)
        with tempfile.NamedTemporaryFile(dir=cache, delete=False) as part:
            part_path = Path(part.name)
        try:
            try:
                with urllib.request.urlopen(url, timeout=60) as response, part_path.open("wb") as out:
                    shutil.copyfileobj(response, out)
            except (urllib.error.URLError, TimeoutError):
                if not shutil.which("curl"):
                    raise
                subprocess.run(["curl","--fail","--location","--retry","2","--max-time","180",
                                "--output",str(part_path),url],check=True)
            if digest(part_path) != checksum:
                raise ValueError("Upstream checksum mismatch: " + name)
            part_path.replace(archive)
        finally:
            part_path.unlink(missing_ok=True)
    dest = work / name
    with zipfile.ZipFile(archive) as z:
        for item in z.infolist():
            parts = Path(item.filename).parts[1:]
            if item.is_dir() or not parts or ".." in parts: continue
            if name == "flatlaf" and parts[:3] != ("flatlaf-core", "src", "main"): continue
            target = dest.joinpath(*parts)
            target.parent.mkdir(parents=True, exist_ok=True)
            with z.open(item) as src, target.open("wb") as out:
                shutil.copyfileobj(src, out)
    return dest


def dependencies():
    # Each cache is tied to the compiler, the inputs and this recipe.
    compiler = subprocess.check_output([java_tool("javac"), "-version"], stderr=subprocess.STDOUT)
    key = hashlib.sha256(compiler + Path(__file__).read_bytes()).hexdigest()[:16]
    cache = BUILD / ("dependencies-" + key)
    if not cache.exists():
        with tempfile.TemporaryDirectory(dir=BUILD) as temp:
            work = Path(temp)
            ij = upstream("imagej", work)
            laf = upstream("flatlaf", work) / "flatlaf-core" / "src" / "main"
            result = work / "result"
            ijbin, lafbin = result / "ij", result / "laf"
            compile_java((ij / "ij").rglob("*.java"), ijbin)
            for name in ["IJ_Props.txt", "images/microscope.gif", "images/about.jpg"]:
                shutil.copy(ij / name, ijbin)
            for path in (ij / "plugins").glob("MacAdapter*.class"):
                shutil.copy(path, ijbin / "ij" / "plugin")
            shutil.copytree(ij / "macros", ijbin / "macros")
            for path in sorted(laf.rglob("*")):
                rel = path.relative_to(laf)
                if not path.is_file() or rel.parts[0] not in ("java", "java9", "resources"):
                    continue
                if path.suffix.lower() in (".dll", ".so", ".dylib"):
                    continue
                out = work / "shaded" / str(rel.as_posix()).replace("com/formdev/flatlaf", "resstudio/flatlaf")
                out.parent.mkdir(parents=True, exist_ok=True)
                data = path.read_bytes()
                if path.suffix in (".java", ".properties"):
                    data = data.replace(b"com.formdev.flatlaf", b"resstudio.flatlaf").replace(b"com/formdev/flatlaf", b"resstudio/flatlaf")
                out.write_bytes(data)
            shaded = work / "shaded"
            compile_java((shaded / "java").rglob("*.java"), lafbin)
            compile_java((shaded / "java9").rglob("*.java"), lafbin / "META-INF/versions/9", 9, [lafbin])
            shutil.copytree(shaded / "resources", lafbin, dirs_exist_ok=True)
            result.rename(cache)
    return cache / "ij", cache / "laf"


def write_zip(dest, entries):
    with zipfile.ZipFile(dest, "w") as z:
        for name, data in sorted(entries.items()):
            entry = zipfile.ZipInfo(name, (2000, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = (0o100644 << 16)
            z.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)


def files(folder):
    return {p.relative_to(folder).as_posix(): p.read_bytes() for p in folder.rglob("*") if p.is_file()}

def project_bytes(path):
    data = path.read_bytes()
    if path.suffix in {".java", ".py", ".html", ".sh", ".bat", ".yml", ".md", ".txt", ".cff", ".csv", ".rsproj"} or path.name in {".gitignore", ".gitattributes", "LICENSE"}:
        return data.replace(b"\r\n", b"\n")
    return data


def project_files(folder, suffixes):
    return {p.relative_to(folder).as_posix(): project_bytes(p) for p in folder.rglob("*")
            if p.is_file() and p.suffix in suffixes and "__pycache__" not in p.parts}


def portable_manual():
    """Keep the offline Notepad edition in sync with the online guide and history."""
    sections = [(ROOT / name).read_text(encoding="utf-8").strip()
                for name in ("docs/manual.md", "CHANGELOG.md")]
    guide = "\n\n".join(sections) + "\n"
    guide = re.sub(r"(?m)^!\[.*?\]\(.*?\)\n", "", guide)
    guide = re.sub(r'(?m)^<a id="[^"]+"></a>\n*', "", guide)
    guide = re.sub(r"(?m)^#{1,4} ", "", guide)
    guide = re.sub(r"(?m)^\| --- \| --- \|\n", "", guide)
    guide = re.sub(r"(?m)^\| ([^|\n]+) \| ([^|\n]+) \|$", r"\1　\2", guide)
    guide = re.sub(r"(?m)^> ", "", guide).replace("**", "")
    guide = guide.replace("Resolution Studio 使用手册\n", "Resolution Studio 使用手册\n\n图文版请打开同目录的「使用手册.html」。\n", 1)
    guide = re.sub(r"\n{3,}", "\n\n", guide)
    guide = re.sub(r"\[([^\]\n]+)\]\((https?://[^)\n]+)\)", r"\1 (\2)", guide)
    guide = re.sub(r"\[([^\]\n]+)\]\([^)]+\)", r"\1", guide)
    return guide.replace("`", "").replace("\n", "\r\n").encode("utf-8-sig")


def verify_release_docs(version):
    """Check release metadata on tag builds. Example readings keep their original version."""
    tag = "v" + version
    citation = (ROOT / "CITATION.cff").read_text(encoding="utf-8")
    fields = {k: v.strip().strip("\"'") for k, v in
              re.findall(r"^([a-z-]+):[ \t]*(.+)$", citation, re.MULTILINE)}
    if fields.get("version") != version or not fields.get("url", "").endswith("/releases/tag/" + tag):
        raise ValueError("Update CITATION.cff version and release URL for " + tag)
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", fields.get("date-released", "")):
        raise ValueError("Missing date-released in CITATION.cff")
    changes = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    if not re.search(r"^## " + re.escape(version) + r"(?:\s|$)", changes, re.MULTILINE):
        raise ValueError("Add a CHANGELOG.md section for " + version)
    manual = (ROOT / "docs/manual.md").read_text(encoding="utf-8")
    if not re.search(r"本手册对应\s*" + re.escape(version) + r"(?:。|\s|$)", manual):
        raise ValueError("Update the manual introduction for " + version)
    notes = (ROOT / "docs/releases" / (tag + ".md")).read_text(encoding="utf-8")
    if "## English summary" not in notes or version not in notes or not re.search(r"[一-鿿]", notes):
        raise ValueError("Provide Chinese and English release notes for " + tag)
    for name in ("README.md", "README.en.md"):
        readme = (ROOT / name).read_text(encoding="utf-8")
        for url in re.findall(r'(?:\]\(|\bsrc=")([^)"\s]+)', readme):
            path = url.split("#", 1)[0]
            if path and "://" not in path and not (ROOT / path).exists():
                raise ValueError("Broken link in " + name + ": " + url)


def package_jars(work, version):
    ij, laf = dependencies()
    app = work / "classes"
    compile_java((ROOT / "src").rglob("*.java"), app, classpath=[ij, laf])
    common = {**files(laf), **files(app), "resstudio/ui/manual-index.tsv": manual_index()}
    manifest = "Manifest-Version: 1.0\r\nMulti-Release: true\r\nImplementation-Version: " + version + "\r\n"
    plugin = work / "Resolution_Studio.jar"
    write_zip(plugin, {**common, "META-INF/MANIFEST.MF": (manifest + "\r\n").encode(),
                       "plugins.config": b'Plugins, "Resolution Studio", Resolution_Studio\n'})
    standalone = work / "Resolution-Studio.jar"
    common = {name: data for name, data in common.items() if not name.startswith("Resolution_Studio")}
    write_zip(standalone, {**files(ij), **common, "META-INF/MANIFEST.MF":
              (manifest + "Main-Class: resstudio.App\r\n\r\n").encode()})
    return standalone, plugin


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ui", action="store_true", help="also run Swing integration tests (needs a desktop or Xvfb)")
    args = parser.parse_args()
    version = re.search(r'VERSION = "([^"]+)"', (ROOT / "src/resstudio/ui/MainFrame.java").read_text(encoding="utf-8")).group(1)
    tag = os.environ.get("GITHUB_REF", "")
    if tag and tag.startswith("refs/tags/") and tag != "refs/tags/v" + version:
        raise ValueError("Tag and application version differ")
    if tag and tag.startswith("refs/tags/"):
        verify_release_docs(version)
    subprocess.run([sys.executable, str(ROOT / "scripts/examples.py")], check=True)
    BUILD.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD) as temp:
        work = Path(temp)
        manual = build_manual(version)
        print_data = print_edition(manual, required=tag.startswith("refs/tags/"))
        (work / "使用手册.html").write_bytes(manual)
        standalone, plugin = package_jars(work, version)
        tests = work / "tests"
        compile_java((ROOT / "test").rglob("*.java"), tests, classpath=[standalone, plugin])
        java = [java_tool("java"), "-Dfile.encoding=UTF-8", "-Dflatlaf.useNativeLibrary=false",
                "-Djava.io.tmpdir=" + temp, "-cp", os.pathsep.join(map(str, [tests, plugin, standalone]))]
        subprocess.run(java[:1] + ["-Djava.awt.headless=true"] + java[1:-1] + [os.pathsep.join(map(str, [tests, standalone])),
                       "Regression", str(ROOT / "samples")], check=True)
        if args.ui:
            # Match the installed location for sample discovery and read-only project checks.
            shutil.copytree(ROOT / "samples", work / "示例图像")
            ij, _ = dependencies()
            for mode, jars in [("standalone",[standalone]), ("plugin",[plugin,ij])]:
                subprocess.run(java[:-1] + [os.pathsep.join(map(str,[tests]+jars)), "resstudio.ui.ReleaseWorkflowTest",
                               str(ROOT / "samples"), temp, mode], check=True, timeout=180)
        prefix = "Resolution-Studio-" + version
        source = work / (prefix + "-source.zip")
        contents = {}
        samples = project_files(ROOT / "samples", {".tif", ".txt", ".md", ".rsproj", ".csv", ".png"})
        for directory, entries in [("src",project_files(ROOT / "src",{".java"})), ("test",project_files(ROOT / "test",{".java",".py"})),
                                   ("samples", samples), (".github", project_files(ROOT / ".github", {".yml", ".md"})),
                                   ("docs", project_files(ROOT / "docs", {".md", ".png", ".gif"})),
                                   ("scripts", project_files(ROOT / "scripts", {".py", ".html"})),
                                   ("licenses", project_files(ROOT / "licenses", {".txt"}))]:
            contents.update({directory + "/" + k: v for k, v in entries.items()})
        for name in ["README.md", "README.en.md", "CHANGELOG.md", "CITATION.cff", "LICENSE",
                     "使用说明.txt", "build.py", "build.sh", "launcher.bat", "to_gbk.py", ".gitattributes", ".gitignore"]:
            contents[name] = project_bytes(ROOT / name)
        archive_name = "docs/downloads/Resolution-Studio-examples.zip"
        contents[archive_name] = (ROOT / archive_name).read_bytes()
        if print_data:
            contents[PDF.relative_to(ROOT).as_posix()] = print_data
            contents[PDF_RECORD.relative_to(ROOT).as_posix()] = PDF_RECORD.read_text(encoding="utf-8").encode("utf-8")
        write_zip(source, {prefix + "-src/" + k: v for k, v in contents.items()})
        launcher = work / "launcher.bat"
        subprocess.run([sys.executable, str(ROOT / "to_gbk.py"), str(ROOT / "launcher.bat"), str(launcher)], check=True)
        release = work / (prefix + "-app.zip")
        bundle = {"Resolution-Studio.jar": standalone.read_bytes(), "插件版/Resolution_Studio.jar": plugin.read_bytes(),
                  "启动 Resolution Studio.bat": launcher.read_bytes(), "源码.zip": source.read_bytes(),
                  "使用手册.html": manual, "使用说明.txt": portable_manual(), "LICENSE": contents["LICENSE"],
                  "CITATION.cff": contents["CITATION.cff"]}
        bundle.update({name: data for name, data in contents.items() if name.startswith("licenses/")})
        bundle.update({"示例图像/" + k: v for k, v in samples.items()})
        write_zip(release, {prefix + "/" + k: v for k, v in bundle.items()})
        sums = work / "SHA256SUMS.txt"
        downloads = [release, source]
        if print_data:
            printout = work / (prefix + "-manual.pdf")
            printout.write_bytes(print_data)
            downloads.append(printout)
        sums.write_bytes("".join(digest(p) + "  " + p.name + "\n" for p in downloads).encode())
        notes = work / "RELEASE_NOTES.md"
        if "-preview." in version and not tag.startswith("refs/tags/"):
            # A local preview has no remote tag or downloadable release assets.
            shutil.copyfile(ROOT / "docs/releases" / ("v" + version + ".md"), notes)
        else:
            subprocess.run([sys.executable, str(ROOT / "scripts/release_notes.py"), "v" + version, str(sums),
                            "--output", str(notes)], check=True)
        DIST.mkdir(exist_ok=True)
        for path in [standalone, plugin, *downloads, sums, notes]:
            path.replace(DIST / path.name)
        print("Built and verified", prefix)


if __name__ == "__main__":
    main()
