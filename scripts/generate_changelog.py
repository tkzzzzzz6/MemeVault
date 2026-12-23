#!/usr/bin/env python3
"""Generate categorized Release Notes from Conventional Commits since the previous v*.*.* tag."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

HEADER_RE = re.compile(
    r"^(?P<type>feat|fix|perf|refactor|docs|style|test|build|ci|chore|revert)"
    r"(?:\((?P<scope>[a-z0-9][a-z0-9._/-]*)\))?"
    r"(?P<breaking>!)?: "
    r"(?P<subject>.+)$"
)


def run_git(*args: str) -> str:
    res = subprocess.run(
        ["git", *args],
        check=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    return res.stdout.strip()


def find_previous_release_tag(current_tag: str) -> str | None:
    tags = run_git("tag", "--list", "v*.*.*", "--sort=-v:refname").splitlines()
    for tag in tags:
        tag = tag.strip()
        if not tag or tag == current_tag:
            continue
        check = subprocess.run(
            ["git", "merge-base", "--is-ancestor", tag, "HEAD"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if check.returncode == 0:
            return tag
    return None


def collect_commits(prev_tag: str | None) -> list[tuple[str, str, str, str]]:
    rev_range = f"{prev_tag}..HEAD" if prev_tag else "HEAD"
    raw = run_git(
        "log",
        "--no-merges",
        "-n",
        "100",
        "--format=%h%x1f%an%x1f%s%x1f%b%x1e",
        rev_range,
    )
    commits: list[tuple[str, str, str, str]] = []
    for record in raw.split("\x1e"):
        record = record.strip()
        if not record:
            continue
        parts = record.split("\x1f")
        if len(parts) < 3:
            continue
        sha = parts[0].strip()
        author = parts[1].strip()
        subject = parts[2].strip()
        body = parts[3].strip() if len(parts) > 3 else ""
        if "[bot]" in author:
            continue
        commits.append((sha, author, subject, body))
    return commits


def build_changelog_markdown(
    current_tag: str,
    repo: str,
    prev_tag: str | None,
    commits: list[tuple[str, str, str, str]],
) -> str:
    sections: dict[str, list[str]] = {
        "breaking": [],
        "feat": [],
        "registry": [],
        "perf": [],
        "fix": [],
        "other": [],
    }

    for sha, _author, subject, body in commits:
        m = HEADER_RE.match(subject)
        if not m:
            sections["other"].append(f"- {subject} (`{sha}`)")
            continue

        ctype = m.group("type")
        scope = m.group("scope")
        is_breaking = bool(m.group("breaking")) or ("BREAKING CHANGE:" in body)
        desc = m.group("subject").strip()
        prefix = f"**{scope}**: " if scope else ""
        line = f"- {prefix}{desc} (`{sha}`)"

        if is_breaking:
            sections["breaking"].append(line)

        if ctype == "feat" and scope == "registry":
            sections["registry"].append(line)
        elif ctype == "feat":
            sections["feat"].append(line)
        elif ctype == "perf":
            sections["perf"].append(line)
        elif ctype == "fix":
            sections["fix"].append(line)
        else:
            sections["other"].append(line)

    blocks: list[str] = []
    ordered = [
        ("breaking", "#### 💥 破坏性变更 Breaking Changes"),
        ("feat", "#### ✨ 新功能 Features"),
        ("registry", "#### 📦 表情包广场收录 Registry"),
        ("perf", "#### ⚡ 性能优化 Performance"),
        ("fix", "#### 🐛 问题修复 Bug Fixes"),
        ("other", "#### 🛠️ 工程化与文档 Docs, CI & Chore"),
    ]
    for key, title in ordered:
        items = sections[key]
        if items:
            blocks.append(title + "\n" + "\n".join(items))

    if not blocks:
        blocks.append("- 常规版本维护与构建发布。")

    if prev_tag and repo:
        blocks.append(
            f"**Full Changelog**: https://github.com/{repo}/compare/{prev_tag}...{current_tag}"
        )

    return "\n\n".join(blocks)


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate categorized Markdown changelog.")
    parser.add_argument("--tag", required=True, help="Release tag name, e.g. v1.1.0")
    parser.add_argument("--repo", default="", help="GitHub repository owner/name")
    parser.add_argument("--output", default="", help="Optional output markdown file path")
    args = parser.parse_args()

    prev_tag = find_previous_release_tag(args.tag)
    commits = collect_commits(prev_tag)
    md = build_changelog_markdown(args.tag, args.repo, prev_tag, commits)

    if args.output:
        Path(args.output).write_text(md + "\n", encoding="utf-8")
    else:
        sys.stdout.write(md + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
