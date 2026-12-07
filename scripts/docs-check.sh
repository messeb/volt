#!/usr/bin/env bash
# Checks the documentation structure described in CLAUDE.md:
#
#   1. Every relative link in README.md and docs/**/*.md points at a file that
#      exists, and every #anchor into a Markdown file names a real heading.
#   2. Every guide in docs/*.md starts with the "[Docs](README.md) › **...**"
#      breadcrumb, ends with a navigation line that links the docs index, and is
#      listed in both docs/README.md and the README.md documentation table.
#
# Needs only bash and python3. Run from anywhere: scripts/docs-check.sh
set -euo pipefail

cd "$(dirname "$0")/.."

python3 - <<'PY'
import pathlib
import re
import sys
import unicodedata

root = pathlib.Path(".")
files = [root / "README.md"] + sorted((root / "docs").rglob("*.md"))
errors = []

link = re.compile(r"(?<!\!)\[[^\]]*\]\(([^)\s]+)\)|<a\s+href=\"([^\"]+)\"|<img\s+src=\"([^\"]+)\"")
heading = re.compile(r"^(#{1,6})\s+(.*?)\s*#*\s*$")
fence = re.compile(r"^\s*(```|~~~)")


def slug(text):
    """GitHub's heading anchor: lower case, punctuation and emoji dropped, spaces to hyphens."""
    text = re.sub(r"`([^`]*)`", r"\1", text)
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = text.strip().lower()
    kept = []
    for char in text:
        category = unicodedata.category(char)
        if char in " -_" or category[0] in "LN":
            kept.append(char)
    return "".join(kept).replace(" ", "-")


def anchors(path):
    seen = {}
    result = set()
    inside = False
    for line in path.read_text(encoding="utf-8").splitlines():
        if fence.match(line):
            inside = not inside
            continue
        match = None if inside else heading.match(line)
        if match:
            base = slug(match.group(2))
            count = seen.get(base, 0)
            seen[base] = count + 1
            result.add(base if count == 0 else f"{base}-{count}")
    return result


def links(path):
    inside = False
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if fence.match(line):
            inside = not inside
            continue
        if inside:
            continue
        for match in link.finditer(line):
            target = next(group for group in match.groups() if group)
            yield number, target


for path in files:
    for number, target in links(path):
        if re.match(r"^[a-z][a-z0-9+.-]*:", target):
            continue  # http:, https:, mailto:
        file_part, _, anchor = target.partition("#")
        resolved = (path.parent / file_part).resolve() if file_part else path.resolve()
        where = f"{path}:{number}: {target}"
        if not resolved.exists():
            errors.append(f"{where}: no such file")
            continue
        if anchor and resolved.suffix == ".md" and anchor not in anchors(resolved):
            errors.append(f"{where}: no heading for #{anchor}")

index = (root / "docs" / "README.md").read_text(encoding="utf-8")
readme = (root / "README.md").read_text(encoding="utf-8")
for guide in sorted((root / "docs").glob("*.md")):
    if guide.name == "README.md":
        continue
    lines = [line for line in guide.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(lines) < 2 or not lines[1].startswith("[Docs](README.md) › **"):
        errors.append(f"{guide}: second line must be the breadcrumb '[Docs](README.md) › **Title**'")
    if "[Docs index](README.md)" not in lines[-1]:
        errors.append(f"{guide}: last line must be the navigation line with '[Docs index](README.md)'")
    if f"]({guide.name})" not in index:
        errors.append(f"{guide}: not listed in docs/README.md")
    if f"](docs/{guide.name})" not in readme:
        errors.append(f"{guide}: not linked from the README.md documentation table")

if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"docs check passed: {len(files)} files")
PY
