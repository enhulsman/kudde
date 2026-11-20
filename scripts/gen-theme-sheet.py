#!/usr/bin/env python3
"""Write the theme sign-off sheet, design/renders/themes.html, from design-tokens.json.

Usage: scripts/gen-theme-sheet.py [--check] [--root DIR]

Design D10 of the theme-pairs change: one panel per candidate theme, all
twenty, in the Theme screen's order (dark list, then light list). Every colour
on the sheet comes from design-tokens.json (colors.palettes, colors.themes,
colors.semantic, accessibility.checked); none is typed here. A palette the rule
refused is not recorded as a theme, so its failing pair is read from the
"Refused by the rule" paragraph of research/theme-pairs-palettes-licences.md.

The same run refreshes the Theme screen's swatch data in
design/renders/screens.html (between the theme-swatches markers), so the
render of task 4.2 draws its swatches from the tokens too.

--check writes nothing and exits 1, naming each stale file, when the sheet or
the swatch block differs from what the tokens give now (a sheet older than the
tokens). --root points the script at another checkout (the tests use it).
"""
import argparse
import hashlib
import html
import json
import re
import sys
from pathlib import Path

# The twenty candidates of design D3 and D9, in the Theme screen's order:
# the desk's themes first, then the second step's in the owner's order.
DARK = [
    "graphite", "ink", "moss", "atom-one-dark",
    "ghostty-default", "catppuccin-mocha", "tokyo-night", "dracula", "gruvbox-dark",
    "nord", "rose-pine", "kanagawa-wave", "solarized-dark",
]
LIGHT = [
    "paper",
    "catppuccin-latte", "github-light-default", "rose-pine-dawn", "solarized-light",
    "tokyo-night-day", "atom-one-light",
]
DESK = {"graphite", "ink", "moss", "atom-one-dark", "paper"}
# Signed off before this change (design D10: "already signed off and stay so").
SIGNED_BEFORE = {"graphite": "2026-11-01", "paper": "2026-11-01"}
REFUSED_LABELS = {"solarized-light": "Solarized Light"}

# accessibility.checked keys: (label, line or None when recorded only).
CHECKS = [
    ("fgOnChrome", "text on chrome", 4.5),
    ("fgOnCanvas", "text on canvas", 4.5),
    ("fgOnPopover", "text on popover", 4.5),
    ("fgOnRaised", "text on raised", 4.5),
    ("termFgOnBg", "terminal text on terminal", 4.5),
    ("solidFgOnSolid", "solid button text", 4.5),
    ("mutedOnChrome", "muted on chrome", 4.5),
    ("mutedOnPopover", "muted on popover", 4.5),
    ("blockedOnPopover", "needs-you on popover", 4.5),
    ("accentOnChrome", "accent on chrome", 3.0),
    ("accentOnPopover", "accent on popover", 3.0),
    ("workingOnChrome", "working on chrome", 3.0),
    ("workingOnPopover", "working on popover", 3.0),
    ("doneOnChrome", "done on chrome", 3.0),
    ("doneOnPopover", "done on popover", 3.0),
    ("connectedOnChrome", "connected on chrome", 3.0),
    ("connectedOnPopover", "connected on popover", 3.0),
    ("dimOnChrome", "dim on chrome", None),
    ("dimOnPopover", "dim on popover", None),
    ("blockedOnChrome", "needs-you header on chrome", None),
    ("selectionFgOnSelection", "selection text on selection", None),
]
# Design D9 step 2: what a raised colour is checked against, and its line.
RAISE_LINES = {
    "muted": (("chrome", "popover"), 4.5),
    "blocked": (("popover",), 4.5),
    "accent": (("chrome", "popover"), 3.0),
    "working": (("chrome", "popover"), 3.0),
    "done": (("chrome", "popover"), 3.0),
    "connected": (("chrome", "popover"), 3.0),
}
ROLE_NAMES = {
    "muted": "muted text", "blocked": "needs you", "accent": "accent",
    "working": "working", "done": "done", "connected": "connected",
}
SEMANTIC = ("working", "blocked", "done", "connected")

SWATCH_BEGIN = "// theme-swatches:begin"
SWATCH_END = "// theme-swatches:end"


def rgb(hex_colour):
    h = hex_colour.lstrip("#")[:6]
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def luminance(hex_colour):
    def lin(c):
        c /= 255
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = (lin(c) for c in rgb(hex_colour))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def ratio(a, b):
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def fmt(r):
    return f"{r:.2f}"


def e(text):
    return html.escape(text, quote=True)


def refused_pairs(research_text):
    """Each refused palette's failing pair, from the research record."""
    out = {}
    para = re.search(r"\*\*Refused by the rule \(step 3\):\*\*(.*?)\n\n", research_text, re.S)
    if not para:
        raise SystemExit("research/theme-pairs-palettes-licences.md: no 'Refused by the rule (step 3)' paragraph")
    text = " ".join(para.group(1).split())
    for token, label in REFUSED_LABELS.items():
        m = re.search(
            re.escape(label) + r"[^.]*?failing pair is terminal text `(#[0-9a-fA-F]{6})` on its background `(#[0-9a-fA-F]{6})`",
            text,
        )
        if not m:
            raise SystemExit(f"research/theme-pairs-palettes-licences.md: no failing pair for {label}")
        out[token] = {"label": label, "termFg": m.group(1).lower(), "bg": m.group(2).lower()}
    return out


def load(root):
    tokens = json.loads((root / "design-tokens.json").read_text(encoding="utf-8"))
    research = (root / "research/theme-pairs-palettes-licences.md").read_text(encoding="utf-8")
    themes = tokens["colors"]["themes"]
    candidates = DARK + LIGHT
    unknown = [n for n in themes if n not in candidates]
    if unknown:
        raise SystemExit(f"design-tokens.json: theme(s) outside the twenty candidates: {', '.join(unknown)}")
    refused = refused_pairs(research)
    for name in candidates:
        if name not in themes and name not in refused:
            raise SystemExit(f"design-tokens.json: candidate {name} is neither a theme nor listed as refused")
        if name in themes and name in refused:
            raise SystemExit(f"{name} is both a recorded theme and listed as refused")
    for name, theme in themes.items():
        if theme["mode"] != ("dark" if name in DARK else "light"):
            raise SystemExit(f"design-tokens.json: {name} is recorded as {theme['mode']}, but sits in the other list")
    return tokens, refused


def label_of(tokens, name):
    p = tokens["colors"]["palettes"].get(name, {})
    return p.get("label", name)


def state(tokens, key, name):
    return tokens["colors"]["semantic"][key][name]


def css_vars(tokens, name):
    t = tokens["colors"]["themes"][name]
    v = {
        "bg": t["bg"], "chrome": t["chrome"], "canvas": t["canvas"], "popover": t["popover"],
        "raised": t["raised"], "hover": t["hover"], "selected": t["selected"], "border": t["border"],
        "input": t["input"], "fg": t["fg"], "term-fg": t["termFg"], "muted": t["muted"],
        "dim": t["dim"], "idle": t["idle"], "ring": t["ring"], "accent": t["accent"],
        "solid": t["solid"], "solid-fg": t["solidFg"], "selection": t["selection"],
        "selection-fg": t["selectionFg"],
    }
    for key in SEMANTIC:
        v[key] = state(tokens, key, name)
    for i, a in enumerate(t["ansi"]):
        v[f"a{i}"] = a
    return ";".join(f"--{k}:{val}" for k, val in v.items())


def source_line(tokens, name):
    p = tokens["colors"]["palettes"][name]
    s = p["source"]
    if name in DESK:
        url = f"{s['repository']}/blob/{s['commit']}/{s['file']}"
        return (f'herdr desk app, <a href="{e(url)}">{e(s["file"])}</a> at {e(s["commit"][:7])}'
                " · desk theme")
    return (f'<a href="{e(s["url"])}">file</a> at {e(s["commit"][:7])}, licence {e(s["licence"])}'
            f' · upstream <a href="{e(s["upstream"])}">{e(s["upstream"].removeprefix("https://github.com/"))}</a>,'
            f" {e(s['upstreamLicence'])}")


def chip(colour):
    return f'<i class="chip" style="background:{colour}"></i><code>{colour}</code>'


def raised_rows(tokens, name):
    t = tokens["colors"]["themes"][name]
    rows = []
    for key, before in t.get("raisedFrom", {}).items():
        after = t[key] if key in t else state(tokens, key, name)
        surfaces, line = RAISE_LINES[key]
        worst_before = min(ratio(before, t[s]) for s in surfaces)
        worst_after = min(ratio(after, t[s]) for s in surfaces)
        where = " and ".join(surfaces)
        rows.append(
            f'<li class="raised"><b>{ROLE_NAMES[key]}</b> {chip(before)} {fmt(worst_before)}:1'
            f' <span class="arrow">to</span> {chip(after)} {fmt(worst_after)}:1'
            f' <span class="on">on {where}, line {line:g}:1</span></li>'
        )
    return rows


def contrast_table(tokens, name):
    checked = tokens["accessibility"]["checked"][name]
    t = tokens["colors"]["themes"][name]
    cells = []
    for key, label, line in CHECKS:
        value = checked[key]
        if line is None:
            mark = '<span class="rec">recorded</span>'
        elif value >= line:
            mark = f'<span class="ok">{line:g}</span>'
        else:
            mark = f'<span class="bad">under {line:g}</span>'
        cells.append(f"<tr><td>{label}</td><td>{fmt(value)}</td><td>{mark}</td></tr>")
    # The selection text figure is recomputed so a stale record shows up here.
    computed = ratio(t["selectionFg"], t["selection"])
    if abs(computed - checked["selectionFgOnSelection"]) > 0.011:
        raise SystemExit(f"{name}: selectionFgOnSelection recorded {checked['selectionFgOnSelection']},"
                         f" the colours give {fmt(computed)}")
    return '<table class="ratios">' + "".join(cells) + "</table>"


SPIN = ('<svg class="spin" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3.2"'
        ' stroke-linecap="round"><circle cx="12" cy="12" r="9.4" stroke-opacity="0.24"/>'
        '<path d="M12 2.6a9.4 9.4 0 0 1 9.4 9.4"/></svg>')


def swatch():
    return ('<span class="swatch"><span class="aa">Aa</span>'
            '<i style="background:var(--working)"></i><i style="background:var(--blocked)"></i>'
            '<i style="background:var(--done)"></i></span>')


def terminal_block():
    cells = [f'<span class="cell" style="color:var(--a{i})">{i:>2}</span>' for i in range(16)]
    blocks = "".join(f'<i style="background:var(--a{i})"></i>' for i in range(16))
    lines = [
        '<span style="color:var(--a2)">dev@workstation</span>:<span style="color:var(--a4)">~/src/website</span>$ git status --short',
        '<span style="color:var(--a1)"> M</span> src/components/DocsNav.astro',
        '<span style="color:var(--a2)">A </span> tests/docs-nav.test.ts',
        '<span class="sel">selected text in the terminal</span> and the rest',
    ]
    body = "".join(f'<div class="ln">{line}</div>' for line in lines)
    return (f'<div class="term">{body}'
            f'<div class="cells">{"".join(cells[:8])}</div>'
            f'<div class="cells">{"".join(cells[8:])}</div>'
            f'<div class="blocks">{blocks}</div>'
            '<div class="ln">$ <span class="cursor"> </span></div></div>')


def app_slice():
    return f"""<div class="app">
<div class="bar"><span class="title">Agents</span><span class="dotc" style="background:var(--connected)"></span><span class="mach">workstation</span></div>
<div class="list">
<div class="sec" style="color:var(--blocked)">Needs you <span class="n">1</span></div>
<div class="card"><div class="head"><div class="txt"><span class="nm">docs nav</span><span class="sub">website · workstation</span></div><span class="when">2m</span><span class="pill">Needs you</span></div>
<div class="ask"><span class="kind">Permission</span><span class="msg">Bash: git push origin main</span></div></div>
<div class="row"><span class="st" style="color:var(--working)">{SPIN}</span><span class="nm">pricing page</span><span class="when">&lt;1m</span></div>
<div class="row"><span class="st"><i class="done"></i></span><span class="nm">og tags</span><span class="when">4m</span></div>
<div class="row idle"><span class="st"><i class="idle"></i></span><span class="nm">readme</span><span class="when">12m</span></div>
</div></div>"""


def chat_block():
    return """<div class="chat">
<div class="me">fix the docs nav so the current page is marked</div>
<div class="tool">Read src/components/DocsNav.astro</div>
<div class="say">The nav gets <code>active</code> from the layout but never uses it. I added <code>aria-current</code>.</div>
<div class="code">&lt;a href="/guide" aria-current="page"&gt;</div>
<div class="compose"><span>Message</span><i class="send"></i></div>
</div>"""


def changes_block():
    return ('<div class="changes">'
            '<div class="dl del"><span class="g">−</span>  &lt;a href="/guide"&gt;Guide&lt;/a&gt;</div>'
            '<div class="dl add"><span class="g">+</span>  &lt;a href="/guide" aria-current="page"&gt;</div>'
            '</div>')


def panel(tokens, name):
    t = tokens["colors"]["themes"][name]
    label = label_of(tokens, name)
    signed = tokens["colors"].get("signedOff", {}).get(name) or SIGNED_BEFORE.get(name)
    status = (f'<span class="badge signed">signed off {signed}</span>' if signed
              else '<span class="badge wait">for sign-off</span>')
    notes = raised_rows(tokens, name)
    sel = tokens["accessibility"]["checked"][name]["selectionFgOnSelection"]
    selnote = ""
    if sel < 4.5:
        selnote = (f'<p class="selnote">Selection text stays under 4.5:1: {fmt(sel)}:1'
                   f" ({chip(t['selectionFg'])} on {chip(t['selection'])}). Terminal colours are"
                   " the palette's own and are never raised.</p>")
    raised = (f'<ul class="notes">{"".join(notes)}</ul>' if notes
              else '<p class="none">No colour raised by the contrast step.</p>')
    return f"""<section class="panel {t['mode']}" data-theme="{name}" style="{css_vars(tokens, name)}">
<header><div class="sw">{swatch()}</div><div class="hd"><h2>{e(label)}</h2><p class="meta">{t['mode']} · <code>{name}</code> {status}</p></div></header>
<p class="src">{source_line(tokens, name)}</p>
{app_slice()}
{chat_block()}
{terminal_block()}
{changes_block()}
<h3>Raised by the contrast step</h3>
{raised}
{selnote}
<h3>Contrast</h3>
{contrast_table(tokens, name)}
</section>"""


def refused_panel(name, r):
    ratio_text = fmt(ratio(r["termFg"], r["bg"]))
    if ratio(r["termFg"], r["bg"]) >= 4.5:
        raise SystemExit(f"{name}: listed as refused, but its pair measures {ratio_text}:1")
    mode = "light" if name in LIGHT else "dark"
    return f"""<section class="panel refused {mode}" data-theme="{name}">
<header><div class="hd"><h2>{e(r['label'])}</h2><p class="meta">{mode} · <code>{name}</code> <span class="badge out">refused</span></p></div></header>
<p class="why">Refused by the rule (design D9, step 3): its terminal text measures {ratio_text}:1 on its background, under the 4.5:1 line, and the rule never changes terminal colours. Not recorded as a theme and not offered (decision 8).</p>
<h3>The failing pair</h3>
<div class="pair" style="background:{r['bg']};color:{r['termFg']}"><span class="big">terminal text on its background</span><span>{chip(r['termFg'])} on {chip(r['bg'])} · {ratio_text}:1</span></div>
<p class="src">Source of the pair: research/theme-pairs-palettes-licences.md, "Refused by the rule".</p>
</section>"""


STYLE = """
*{box-sizing:border-box}
html,body{margin:0;background:#0b0c0e;color:#d6d7da;font-family:Geist,system-ui,sans-serif;-webkit-font-smoothing:antialiased}
code,.mono{font-family:"JetBrains Mono",monospace;font-variant-ligatures:none}
a{color:inherit}
.intro{padding:28px 32px 8px;max-width:1100px}
.intro h1{margin:0 0 8px;font-size:24px;font-weight:600;color:#eeeeef}
.intro p{margin:4px 0;font-size:14px;line-height:1.5;color:#a9abb0}
.grid{display:grid;grid-template-columns:repeat(5,420px);gap:20px;padding:20px 32px 40px;align-items:start}
.panel{background:var(--chrome);color:var(--fg);border-radius:16px;overflow:hidden;font-size:13px;border:1px solid #ffffff1a;padding-bottom:12px}
.panel h3{margin:12px 14px 6px;font-size:11.5px;font-weight:600;text-transform:uppercase;letter-spacing:.06em;color:var(--muted)}
.panel header{display:flex;gap:12px;align-items:center;padding:14px 14px 4px}
.panel h2{margin:0;font-size:19px;font-weight:600}
.meta{margin:2px 0 0;color:var(--muted);font-size:12.5px;display:flex;gap:6px;align-items:center;flex-wrap:wrap}
.badge{font-size:11px;font-weight:600;border-radius:5px;padding:1px 6px;border:1px solid var(--input)}
.badge.signed{color:var(--connected)}
.badge.wait{color:var(--muted)}
.src{margin:4px 14px 8px;color:var(--muted);font-size:11.5px;line-height:1.45}
.swatch{width:56px;height:32px;border-radius:8px;border:1px solid var(--border);background:var(--bg);display:flex;align-items:center;gap:2px;padding:0 4px;flex:none}
.swatch .aa{font-family:"JetBrains Mono",monospace;font-size:11px;color:var(--term-fg);margin-right:1px}
.swatch i{width:9px;height:9px;border-radius:50%;flex:none}
.app{margin:0 10px;border-radius:12px;overflow:hidden;border:1px solid var(--border)}
.bar{height:44px;display:flex;align-items:center;gap:7px;padding:0 14px;background:var(--chrome);border-bottom:1px solid var(--border)}
.bar .title{font-size:18px;font-weight:600;flex:1}
.bar .mach{color:var(--muted);font-size:12.5px}
.dotc{width:8px;height:8px;border-radius:50%}
.list{background:var(--chrome);padding:2px 8px 6px}
.sec{font-size:12.5px;font-weight:500;padding:8px 6px 4px}
.sec .n{color:var(--dim)}
.card{background:var(--popover);border:1px solid var(--border);border-left:3px solid var(--blocked);border-radius:12px;padding:9px 11px;display:flex;flex-direction:column;gap:7px}
.card .head{display:flex;align-items:center;gap:8px}
.card .txt{flex:1;display:flex;flex-direction:column;gap:2px}
.nm{font-size:14.5px}
.sub{font-size:12px;color:var(--muted)}
.when{font-size:12px;color:var(--dim)}
.pill{height:20px;padding:0 7px;border-radius:6px;font-size:11.5px;font-weight:600;display:flex;align-items:center;background:color-mix(in srgb,var(--blocked) 15%,transparent);color:var(--blocked)}
.ask{background:var(--canvas);border-radius:8px;padding:6px 9px;display:flex;flex-direction:column;gap:2px}
.kind{font-size:11px;font-weight:600;color:var(--blocked)}
.msg{font-family:"JetBrains Mono",monospace;font-size:12px;color:var(--term-fg)}
.row{display:flex;align-items:center;gap:10px;height:36px;padding:0 6px}
.row .nm{flex:1}
.row.idle .nm{color:var(--muted)}
.st{width:16px;display:flex;justify-content:center}
.st .spin{width:14px;height:14px}
.st .done{width:9px;height:9px;border-radius:50%;background:var(--done)}
.st .idle{width:9px;height:9px;border-radius:50%;border:1.5px solid var(--idle)}
.chat{margin:8px 10px 0;border-radius:12px;background:var(--bg);border:1px solid var(--border);padding:10px;display:flex;flex-direction:column;gap:7px}
.chat .me{align-self:flex-end;max-width:80%;background:var(--raised);border-radius:14px;padding:7px 11px;font-size:13px}
.chat .tool{color:var(--muted);font-size:12px}
.chat .say{font-size:13px;line-height:1.45}
.chat .say code{font-size:12px;color:var(--term-fg)}
.chat .code{background:var(--canvas);border-radius:8px;padding:7px 9px;font-family:"JetBrains Mono",monospace;font-size:11.5px;color:var(--term-fg)}
.chat .compose{display:flex;align-items:center;gap:8px;background:var(--raised);border-radius:18px;padding:4px 4px 4px 12px;color:var(--muted);font-size:12.5px}
.chat .compose span{flex:1}
.chat .send{width:26px;height:26px;border-radius:50%;background:var(--solid)}
.term{margin:8px 10px 0;border-radius:12px;background:var(--bg);color:var(--term-fg);border:1px solid var(--border);padding:8px 10px;font-family:"JetBrains Mono",monospace;font-variant-ligatures:none;font-size:11.5px;line-height:1.5}
.term .ln{white-space:pre}
.term .sel{background:var(--selection);color:var(--selection-fg)}
.term .cells{display:flex;gap:0}
.term .cell{width:2.6em;font-weight:700;white-space:pre}
.term .blocks{display:grid;grid-template-columns:repeat(16,1fr);gap:2px;margin:4px 0}
.term .blocks i{height:12px;border-radius:2px}
.term .cursor{background:var(--term-fg)}
.changes{margin:8px 10px 0;border-radius:12px;background:var(--bg);color:var(--term-fg);border:1px solid var(--border);overflow:hidden;font-family:"JetBrains Mono",monospace;font-size:11.5px;line-height:1.7}
.dl{white-space:pre}
.dl .g{display:inline-block;width:20px;text-align:center}
.dl.add{background:color-mix(in srgb,var(--a2) 16%,transparent)}.dl.add .g{color:var(--a2)}
.dl.del{background:color-mix(in srgb,var(--a1) 16%,transparent)}.dl.del .g{color:var(--a1)}
.notes{list-style:none;margin:0 14px;padding:0;display:flex;flex-direction:column;gap:5px}
.notes li{font-size:12px;display:flex;align-items:center;gap:5px;flex-wrap:wrap}
.notes .on{color:var(--muted)}
.chip{display:inline-block;width:12px;height:12px;border-radius:3px;border:1px solid var(--border);vertical-align:-2px}
.none{margin:0 14px;color:var(--muted);font-size:12px}
.selnote{margin:8px 14px 0;padding:7px 9px;border-radius:8px;background:var(--popover);border:1px solid var(--border);font-size:12px;line-height:1.45}
.ratios{margin:0 14px;border-collapse:collapse;width:calc(100% - 28px);font-size:11.5px}
.ratios td{padding:1.5px 0;border-bottom:1px solid var(--border)}
.ratios td:nth-child(2){font-family:"JetBrains Mono",monospace;text-align:right;padding-right:10px}
.ratios td:nth-child(3){width:70px}
.ok{color:var(--muted)}.rec{color:var(--dim)}.bad{color:var(--blocked);font-weight:600}
.refused{background:#141518;color:#d6d7da;border:1px dashed #f0705f}
.refused .meta,.refused .src{color:#a9abb0}
.refused h3{color:#a9abb0}
.badge.out{color:#f0705f;border-color:#f0705f}
.why{margin:6px 14px;font-size:13px;line-height:1.5}
.pair{margin:0 14px;border-radius:12px;padding:14px;display:flex;flex-direction:column;gap:6px;font-family:"JetBrains Mono",monospace;font-size:12.5px}
.pair .big{font-size:16px}
.pair .chip{border-color:#0002}
"""


def render(tokens, refused):
    digest = hashlib.sha256(json.dumps(tokens, sort_keys=True, ensure_ascii=False).encode()).hexdigest()[:12]
    panels = []
    for name in DARK + LIGHT:
        panels.append(refused_panel(name, refused[name]) if name in refused else panel(tokens, name))
    raised_count = sum(1 for n in DARK + LIGHT if n not in refused and tokens["colors"]["themes"][n].get("raisedFrom"))
    return f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Kudde theme sheet</title>
<!-- Generated by scripts/gen-theme-sheet.py from design-tokens.json (sha256 {digest}). Do not edit:
     change the tokens, run the script; scripts/gen-theme-sheet.py --check fails when this file is stale. -->
<link rel="preconnect" href="https://fonts.googleapis.com">
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Geist:wght@400;500;600&family=JetBrains+Mono:wght@400;500;700&display=swap">
<style>{STYLE}</style>
</head>
<body>
<div class="intro">
<h1>Themes for sign-off</h1>
<p>All twenty candidate themes, in the Theme screen's order: the dark list ({len(DARK)}), then the light list ({len(LIGHT)}). Each panel is drawn in its own theme from design-tokens.json: the swatch, a slice of the agent list with the four state marks and the Needs you pill, a chat exchange, the terminal with its 16 colours and a selection, an added and a removed Changes row, and the contrast figures.</p>
<p>A colour raised by the contrast step (design D9, step 2) is shown after the palette's own value, with its worst ratio before and after ({raised_count} themes have one). Selection text is the palette's own and is never raised; where it stays under 4.5:1 the panel says so. A refused palette is marked and shows its failing pair.</p>
<p>A panel marked signed off carries the owner's date from colors.signedOff in design-tokens.json. Every theme without that mark needs the owner's sign-off before it is offered.</p>
<p class="mono" style="font-size:12px">tokens sha256 {digest}</p>
</div>
<div class="grid">
{chr(10).join(panels)}
</div>
</body>
</html>
"""


def swatch_block(tokens, refused):
    themes = tokens["colors"]["themes"]
    lines = [SWATCH_BEGIN + " (scripts/gen-theme-sheet.py writes this block from design-tokens.json; do not edit)",
             "const SWATCHES = ["]
    for name in DARK + LIGHT:
        if name in refused:
            continue
        t = themes[name]
        entry = {
            "id": name, "name": label_of(tokens, name), "mode": t["mode"], "bg": t["bg"], "fg": t["termFg"],
            "w": state(tokens, "working", name), "b": state(tokens, "blocked", name), "d": state(tokens, "done", name),
        }
        lines.append("  " + json.dumps(entry, ensure_ascii=False) + ",")
    lines.append("];")
    lines.append(SWATCH_END)
    return "\n".join(lines)


def with_swatches(screens, block):
    start = screens.find(SWATCH_BEGIN)
    end = screens.find(SWATCH_END)
    if start < 0 or end < start:
        raise SystemExit("design/renders/screens.html: no theme-swatches markers")
    return screens[:start] + block + screens[end + len(SWATCH_END):]


def main():
    parser = argparse.ArgumentParser(usage=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    args = parser.parse_args()
    root = args.root
    tokens, refused = load(root)
    sheet_path = root / "design/renders/themes.html"
    screens_path = root / "design/renders/screens.html"
    sheet = render(tokens, refused)
    screens_now = screens_path.read_text(encoding="utf-8")
    screens = with_swatches(screens_now, swatch_block(tokens, refused))
    if args.check:
        stale = []
        if not sheet_path.exists() or sheet_path.read_text(encoding="utf-8") != sheet:
            stale.append("design/renders/themes.html")
        if screens != screens_now:
            stale.append("design/renders/screens.html")
        for path in stale:
            print(f"{path} is stale: run scripts/gen-theme-sheet.py", file=sys.stderr)
        sys.exit(1 if stale else 0)
    sheet_path.write_text(sheet, encoding="utf-8")
    if screens != screens_now:
        screens_path.write_text(screens, encoding="utf-8")


if __name__ == "__main__":
    main()
