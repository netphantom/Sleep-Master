#!/usr/bin/env python3
"""Release notes from the commits between two refs, grouped by Conventional Commit type.

    python3 scripts/release_notes.py [<previous-tag>] [<head>]

With no previous tag (the first release) every commit up to <head> is listed.
Output is Markdown on stdout.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys

# type -> section title, in the order the sections appear.
SECTIONS = {
    "feat": "New features",
    "fix": "Fixes",
    "perf": "Performance",
    "refactor": "Code improvements",
    "test": "Tests",
    "docs": "Documentation",
    "build": "Build and CI",
    "ci": "Build and CI",
}
OTHER = "Other changes"
SUBJECT = re.compile(r"^(?P<type>\w+)(?:\((?P<scope>[^)]*)\))?(?P<breaking>!)?:\s*(?P<text>.+)$")


def commits(previous: str | None, head: str) -> list[tuple[str, str]]:
    span = f"{previous}..{head}" if previous else head
    out = subprocess.run(
        ["git", "log", "--no-merges", "--format=%h%x09%s", span],
        check=True, capture_output=True, text=True,
    ).stdout
    return [tuple(line.split("\t", 1)) for line in out.splitlines() if "\t" in line]


def render(entries: list[tuple[str, str]], previous: str | None, head: str) -> str:
    groups: dict[str, list[str]] = {}
    breaking: list[str] = []
    for sha, subject in entries:
        match = SUBJECT.match(subject)
        if match:
            title = SECTIONS.get(match["type"].lower(), OTHER)
            scope = f"**{match['scope']}**: " if match["scope"] else ""
            line = f"- {scope}{match['text']} ({sha})"
            if match["breaking"]:
                breaking.append(line)
        else:
            title, line = OTHER, f"- {subject} ({sha})"
        groups.setdefault(title, []).append(line)

    counts = ", ".join(f"{len(groups[t])} {t.lower()}" for t in _ordered(groups))
    lines = [f"## Summary", "", f"{len(entries)} commit(s)" + (f": {counts}." if counts else "."), ""]
    if breaking:
        lines += ["## Breaking changes", "", *breaking, ""]
    for title in _ordered(groups):
        lines += [f"## {title}", "", *groups[title], ""]
    if previous:
        repo = os.environ.get("GITHUB_REPOSITORY")
        span = f"{previous}...{head}"
        lines.append(f"**Full changelog**: https://github.com/{repo}/compare/{span}" if repo else f"**Full changelog**: `{span}`")
    return "\n".join(lines).rstrip() + "\n"


def _ordered(groups: dict[str, list[str]]) -> list[str]:
    order = list(dict.fromkeys([*SECTIONS.values(), OTHER]))
    return [t for t in order if t in groups]


def main(argv: list[str]) -> int:
    previous = argv[1] if len(argv) > 1 and argv[1] else None
    head = argv[2] if len(argv) > 2 else "HEAD"
    sys.stdout.write(render(commits(previous, head), previous, head))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
