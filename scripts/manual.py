"""Package the illustrated Markdown guide as a single offline HTML document (stdlib only)."""
import argparse
import base64
import hashlib
import html
from pathlib import Path
import re
import struct
import unicodedata

ROOT = Path(__file__).resolve().parents[1]
MANUAL = ROOT / "docs/manual.md"
PDF = ROOT / "docs/downloads/Resolution-Studio-manual.pdf"
PDF_RECORD = PDF.with_suffix(".sha256")
SECTION = re.compile(r'^<a id="([a-z][a-z-]*)"></a>\s*\n## (\d{2}) (.+)$', re.M)
FIGURE = re.compile(r'^!\[([^\]]+)\]\(images/manual/([a-z][a-z-]*)\.png\)$')
LINK = re.compile(r"\[([^\]\n]+)\]\(#([a-z-]+)\)")
TOKEN = re.compile(r"(\x60[^\x60]+\x60|\*\*[^*]+\*\*|\[[^\]\n]+\]\(#[a-z-]+\))")
ACTION = re.compile(
    r'(?:new (?:JButton|JMenuItem|JCheckBox|JMenu|JRadioButton|JToggleButton|Widgets\.FlatButton)'
    r'|Widgets\.(?:button|primary)|seg\.add|tabs\.addTab|menu\.add\(action)\(\s*"([^"]+)"'
)
SHORTCUT = re.compile(r'im\.put\(KeyStroke\.getKeyStroke\(KeyEvent.VK_([A-Z0-9]+),\s*([^)]+)\)')
# The same feature names route F1 and the offline search to the operating instructions,
# ahead of chapters that only mention the feature in passing.
TERMS = {
    "start": "示例|启动页|打开示例|示例项目",
    "workspace": "工具栏|工作区|主题|深色|浅色|外观|状态栏|标题栏|切换模式|帮助与外观",
    "raw": "打开图像|RAW|字节序|文件头偏移|Ctrl+O|TIFF|FITS|导入RAW",
    "frames": "全部帧平均|单帧|多帧|通道|调色板|颜色|DICOM|灰度|RGB|反转|查找表|检查灰度|sRGB|gamma|伽马",
    "tools": "选区|ROI|放大|撤销|重做|平移|缩放|放大选区|撤销与重做|浏览图像|F|Ctrl+Z|Ctrl+Y|Ctrl+Shift+Z",
    "pitch": "像素尺寸|像素间距|单位|非方形像素|DPI|核对单位|lp/mm|cycles/pixel|pixel pitch|um|µm",
    "ruler": "标定|校准|标尺|尺子|自动对齐|实际长度|半灰度|标定与数据|按长度标定",
    "edge": "刃边|MTF|框选刃边|读取交点|MTF20|MTF10|ESF|LSF|过采样|Hamming窗|导数校正|Ctrl+1",
    "quality": "质量详情|检查质量|奈奎斯特|旋转计算|采样不足|半高宽|对比噪声比|Nyquist|FWHM|CNR",
    "compare": "对比记录|加入对比|曲线对比|隐藏曲线|Ctrl+S|预采样|presampled MTF",
    "edge-export": "导出|打包全部对比记录|全部对比曲线|复制结果摘要|CSV|PNG|当前图表|数据与图表|MTF50",
    "repeat": "汇总重复测量|重复测量|帧内统计|帧间汇总|逐ROI汇总|样本标准差",
    "bars": "线对卡|线对卡CTF|线宽|直线|矩形|灰度剖面|绘制剖面|自动摆正|识别灵敏度|Ctrl+2",
    "groups": "标称值|标称频率|参照组|核对参照|手动分组|重新识别|反推|数据表",
    "ctf": "CTF|对比度|判定标准|阈值|Coltman|叠加刃边MTF",
    "basis": "判定依据|区间|下限|区分读数|估计交点|无达标组",
    "history": "测量历史|线对测量历史|记录详情|移除所选|导出对比图",
    "bars-export": "灰度剖面数据|线对分组结果|线对卡导出",
    "naming": "命名|命名设置|名称预览|样品|标签|取图像名|F2",
    "templates": "模板|字段|命名预设|预设|插入字段",
    "records": "管理|批量编辑|批量命名|查找替换|刃边对比记录|Ctrl+Shift+R",
    "project": "项目|保存项目|打开项目|项目另存为|核对报告|只读|冲突|未保存|保存项目副本|保存副本|另存|另存为|保存|项目与记录|保存与重开|rsproj|Ctrl+Shift+S|Ctrl+Shift+O",
    "batch": "批量|批量分析|检查输入|测量方案|准备方案|复核结果|ROI方案|rsroi|添加文件夹|Ctrl+Shift+B",
    "report": "报告|实验报告|报告与分享|HTML|打印|PDF|Ctrl+Shift+P",
    "share": "分享|分享项目副本|分享副本|分享包|显示完整路径|原始文件|来源清单",
    "imagej": "ImageJ|Fiji|插件|导入当前图像|发送到ImageJ",
    "keys": "F1|快捷键|帮助|使用指南|快捷操作|文件与测量|图文手册|Ctrl+F",
    "checks": "测量条件|实拍参考|采集|混叠|术语|PSF|点扩展函数",
    "validation": "模拟验证|验证范围|算法|理论值|ISO 12233|IEC|IEC 62220-1-1|中心差分",
    "files": "文件清单|安装|启动失败|Java|运行环境|排错|日志",
}


def manual_index():
    """Small text resource for F1. Never load screenshots into the desktop search."""
    source = MANUAL.read_text(encoding="utf-8")
    matches = list(SECTION.finditer(source))
    rows = []
    for i, m in enumerate(matches):
        end = matches[i+1].start() if i+1 < len(matches) else len(source)
        lines = []
        for block in re.split(r"\n\s*\n", source[m.end():end].strip()):
            if block.startswith("|"):
                for key, value in table_rows(block)[1:]:
                    lines.append("**" + key + "**　" + value)
            elif not FIGURE.fullmatch(block):
                lines.extend(block.splitlines())
        lines = [LINK.sub(r"\1", s).replace("\t", " ").replace("\x60", "").strip() for s in lines]
        rows.append("\t".join((m[1], m[2], m[3], TERMS.get(m[1], ""), *lines)))
    return ("\n".join(rows) + "\n").encode("utf-8")


def verify_actions(body):
    """Catch renamed fixed UI labels and main-window shortcuts. Dynamic actions need a walkthrough."""
    ui = ROOT / "src/resstudio/ui"
    labels = set()
    for path in ui.glob("*.java"):
        for text in ACTION.findall(path.read_text(encoding="utf-8")):
            label = re.split(r"（| \(", text.strip(" ·…"), 1)[0].strip()
            if label and not label.startswith("<"):
                labels.add(label)
    keys = set()
    for key, mods in SHORTCUT.findall((ui / "MainFrame.java").read_text(encoding="utf-8")):
        keys.add(("Ctrl+" if "mod" in mods else "") + ("Shift+" if "SHIFT_DOWN_MASK" in mods else "") + key)
    text = re.sub(r"^!.*$", "", body, flags=re.M)
    missing = [x for x in labels if x not in text] + [x for x in keys if f"\x60{x}\x60" not in text]
    if missing or not labels or not keys:
        raise ValueError("Check manual controls and shortcuts: " + ", ".join(sorted(missing)))
    print("Manual check:", len(labels), "fixed UI labels,", len(keys), "main-window shortcuts")


def inline(text):
    """Render only the markup the manual uses. Treat all other content as text."""
    def span(s):
        if TOKEN.fullmatch(s):
            link = LINK.fullmatch(s)
            if link:
                return f'<a href="#{link[2]}">{html.escape(link[1])}</a>'
            if s.startswith("**"):
                return "<strong>" + html.escape(s[2:-2]) + "</strong>"
            return "<code>" + html.escape(s[1:-1]) + "</code>"
        return html.escape(s)
    return "".join(span(part) for part in TOKEN.split(text))


def figure(alt, name):
    data = (MANUAL.parent / "images/manual" / (name + ".png")).read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        raise ValueError("Invalid manual image: " + name)
    w, h = struct.unpack(">II", data[16:24])
    if not w or not h:
        raise ValueError("Empty manual image: " + name)
    encoded = base64.b64encode(data).decode("ascii")
    return (f'<figure data-figure="{name}"><button class="shot" type="button" aria-haspopup="dialog" '
            f'aria-label="放大插图 · {html.escape(alt)}"><img alt="{html.escape(alt)}" width="{w}" height="{h}" '
            f'src="data:image/png;base64,{encoded}"><span aria-hidden="true">放大</span></button></figure>')


def table_rows(block):
    """Two-column reference tables, shared by HTML and the plain-text F1 index."""
    rows = [[s.strip() for s in row[1:-1].split("|")] for row in block.splitlines()]
    if (len(rows) < 3 or any(not r.startswith("|") or not r.endswith("|") for r in block.splitlines())
            or any(len(r) != 2 or not all(r) for r in rows) or rows[1] != ["---", "---"]):
        raise ValueError("Invalid manual table: " + block[:70])
    return [rows[0], *rows[2:]]


def render_text(raw, images):
    blocks = []
    for para in re.split(r"\n\s*\n", raw.strip()):
        pic = FIGURE.fullmatch(para)
        if pic:
            alt, name = pic.groups()
            if name in images:
                raise ValueError("Duplicate illustration: " + name)
            images.add(name)
            blocks.append(figure(alt, name))
        elif para.startswith("|"):
            header, *rows = table_rows(para)
            head = "".join(f'<th scope="col">{inline(label)}</th>' for label in header)
            body = "".join(f'<tr><th scope="row">{inline(k)}</th><td>{inline(v)}</td></tr>' for k, v in rows)
            blocks.append(f'<table><thead><tr>{head}</tr></thead><tbody>{body}</tbody></table>')
        elif para.startswith("### "):
            blocks.append("<h3>" + inline(para[4:]) + "</h3>")
        elif para.startswith("> "):
            blocks.append('<aside class="note">' + inline(para[2:]) + "</aside>")
        elif para.startswith(("- ", "1. ")):
            ordered = para.startswith("1. ")
            tag = "ol" if ordered else "ul"
            items = []
            for i, line in enumerate(para.splitlines(), 1):
                key = f"{i}. " if ordered else "- "
                if not line.startswith(key):
                    raise ValueError("Unexpected list item: " + line)
                items.append("<li>" + inline(line[len(key):]) + "</li>")
            blocks.append(f"<{tag}>" + "".join(items) + f"</{tag}>")
        elif para.startswith(("#", "!", "<")) or "](" in LINK.sub("", para):
            raise ValueError("Unsupported block: " + para[:100])
        else:
            blocks.append("<p>" + inline(para) + "</p>")
    return "\n".join(blocks)


def build_manual(version):
    source = MANUAL.read_text(encoding="utf-8")
    if f"本手册对应 {version}。" not in source:
        raise ValueError("Update docs/manual.md to match " + version)
    matches = list(SECTION.finditer(source))
    if not matches:
        raise ValueError("Missing numbered manual sections")
    verify_actions(source[matches[0].start():])
    intro = source[:matches[0].start()]
    # Use the Markdown index itself to define the navigation groups.
    index = []
    for group, links in re.findall(r"^- \*\*(.+?)\*\*　(.+)$", intro, re.M):
        for name, anchor in re.findall(r"\[([^\]]+)\]\(#([a-z-]+)\)", links):
            index.append((group, name, anchor))
    ids = [m[1] for m in matches]
    for caption, anchor in LINK.findall(source[matches[0].start():]):
        if anchor not in ids:
            raise ValueError("Unknown cross-reference: " + caption + " → " + anchor)
    if len(set(ids)) != len(matches) or ids != [x[2] for x in index]:
        raise ValueError("Manual index and section order differ")
    help_source = (ROOT / "src/resstudio/ui/Guide.java").read_text(encoding="utf-8")
    help_anchors = re.search(r"SECTIONS\s*=\s*\{([^}]+)\}", help_source)
    if not help_anchors or not set(re.findall(r'"([a-z-]+)"', help_anchors[1])).issubset(ids):
        raise ValueError("The F1 help points to a missing section")
    if set(TERMS) - set(ids):
        raise ValueError("Unknown manual search target: " + ", ".join(sorted(set(TERMS) - set(ids))))
    # F1 and HTML both put an exact alias or section heading first. An earlier
    # duplicate would silently send users to a different operation.
    targets = {}
    for m in matches:
        for term in (m[3], *TERMS.get(m[1], "").split("|")):
            key = re.sub(r"\s+", "", unicodedata.normalize("NFKC", term).lower())
            if not key or targets.setdefault(key, m[1]) != m[1]:
                raise ValueError(f"Missing or ambiguous manual search term in {m[1]}: {term}")
    pages, nav, images = [], [], set()
    previous = None
    for i, (m, item) in enumerate(zip(matches, index)):
        group, name, anchor = item
        name = html.escape(name)
        group = html.escape(group)
        if m[3] != item[1] or int(m[2]) != i + 1:
            raise ValueError("Manual title or number mismatch: " + m[0])
        if group != previous:
            if previous:
                nav.append("</div>")
            nav.append(f'<div class="group"><h3>{group}</h3>')
            previous = group
        nav.append(f'<a href="#{anchor}"><span>{m[2]}</span>{name}</a>')
        end = matches[i+1].start() if i+1 < len(matches) else len(source)
        content = render_text(source[m.end():end], images)
        keywords = html.escape(TERMS.get(anchor, ""))
        pages.append(f'<article class="paper" id="{anchor}" aria-labelledby="title-{anchor}" data-terms="{keywords}">'
                     f'<header><div class="topic"><b>{m[2]}</b>{group}</div>'
                     f'<h2 id="title-{anchor}">{name}</h2></header>\n{content}\n'
                     f'<footer><a href="#contents">Resolution Studio · 使用手册</a>'
                     f'<span>{html.escape(version)}　 /　 {m[2]}　 /　 {len(matches)}</span></footer></article>')
    nav.append("</div>")
    if images != {p.stem for p in (MANUAL.parent / "images/manual").glob("*.png")}:
        raise ValueError("Unreferenced manual illustration")
    template = (Path(__file__).with_name("manual.html")).read_text(encoding="utf-8")
    document = (template.replace("@@VERSION@@", html.escape(version)).replace("@@TOC@@", "\n".join(nav))
                .replace("@@SECTIONS@@", "\n".join(pages)))
    if document.count("<article ") != len(matches) or document.count("data:image/png;base64,") != len(images):
        raise ValueError("Incomplete manual template")
    print("Offline manual:", len(pages), "sections,", len(images), "illustrations")
    return document.encode("utf-8")


def pdf_record(document, pdf):
    """Pair the reviewed printout with its exact portable HTML, including all images."""
    if not pdf.startswith(b"%PDF-") or not pdf.rstrip().endswith(b"%%EOF"):
        raise ValueError("Not a complete manual PDF")
    return (hashlib.sha256(document).hexdigest() + "  使用手册.html\n" +
            hashlib.sha256(pdf).hexdigest() + "  " + PDF.name + "\n")


def print_edition(document, required=False):
    if PDF.is_file() and PDF_RECORD.is_file():
        data = PDF.read_bytes()
        if PDF_RECORD.read_text(encoding="utf-8") == pdf_record(document, data):
            return data
    if required:
        raise ValueError("Check the print edition against the current illustrated manual. See docs/build.md")
    print("Skipping missing or outdated print edition")
    return None


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--record-pdf", action="store_true",
                        help="record the reviewed PDF and the HTML from which it was printed")
    args = parser.parse_args()
    main = (ROOT / "src/resstudio/ui/MainFrame.java").read_text(encoding="utf-8")
    version = re.search(r'VERSION\s*=\s*"([^"]+)"', main)[1]
    document = build_manual(version)
    if args.record_pdf:
        if args.output.read_bytes() != document:
            raise ValueError("Regenerate the HTML and review the new printout before recording it")
        PDF_RECORD.write_bytes(pdf_record(document, PDF.read_bytes()).encode("utf-8"))
    else:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_bytes(document)
