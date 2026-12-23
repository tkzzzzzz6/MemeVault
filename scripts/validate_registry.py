#!/usr/bin/env python3
"""
MemeVault Registry Validator & PR Visual Review Generator (stdlib-only Python 3).

Validates registry/packs.json schema, checks upstream public GitHub repositories,
enforces tiered image size policy:
  - <= 5 MB  : Optimal (fast CDN + great chat-app compatibility)
  - 5-20 MB  : Allowed with soft warning (note: WeChat custom sticker limit is 1 MB)
  - 20-25 MB : Allowed with CDN bypass notice (exceeds jsDelivr 20 MB cap -> direct Raw)
  - > 25 MB  : Hard rejection (prevents repo bloat / OOM)

Generates a Markdown review summary with sampled sticker thumbnails for fast maintainer review.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

IMAGE_EXTS = {"png", "gif", "webp", "jpg", "jpeg"}
SKIPPED_FILENAMES = {"preview.png", "preview.jpg", "hero.jpg", "cover.png", "teasing-preview.jpg"}
SKIPPED_DIRS = {"tools", "scripts", "docs", "previews"}

RECOMMENDED_MAX_BYTES = 5 * 1024 * 1024
CDN_DIRECT_MAX_BYTES = 20 * 1024 * 1024
HARD_MAX_BYTES = 25 * 1024 * 1024

ID_REGEX = re.compile(r"^[a-z0-9][a-z0-9-]{1,48}$")
SLUG_PART_REGEX = re.compile(r"^[A-Za-z0-9_.-]+$")
BAD_LICENSES = {"", "none", "tbd", "todo", "unknown", "无"}


@dataclass
class RemoteAudit:
    pack_id: str
    title: str
    repo_slug: str
    branch: str
    subpath: str
    license_text: str
    image_count: int = 0
    animated_count: int = 0
    max_size_bytes: int = 0
    soft_large_files: list[tuple[str, int]] = field(default_factory=list)   # 5-20 MB
    cdn_bypass_files: list[tuple[str, int]] = field(default_factory=list)   # 20-25 MB
    oversized_files: list[tuple[str, int]] = field(default_factory=list)    # > 25 MB
    sample_urls: list[tuple[str, str]] = field(default_factory=list)        # (label, url)
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)


def encode_path(path: str) -> str:
    parts = [p for p in path.strip("/").split("/") if p]
    return "/".join(urllib.parse.quote(p, safe="") for p in parts)


def make_preview_url(owner: str, repo: str, branch: str, full_path: str, size_bytes: int) -> str:
    enc = encode_path(full_path)
    if 0 < size_bytes <= CDN_DIRECT_MAX_BYTES:
        return f"https://cdn.jsdelivr.net/gh/{owner}/{repo}@{urllib.parse.quote(branch, safe='')}/{enc}"
    return f"https://raw.githubusercontent.com/{owner}/{repo}/{urllib.parse.quote(branch, safe='')}/{enc}"


def github_get_json(url: str, token: str | None) -> Any:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "MemeVault-Registry-Validator/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def fetch_dir_entries(owner: str, repo: str, subpath: str, branch: str, token: str | None) -> list[dict[str, Any]]:
    enc = encode_path(subpath)
    path_part = f"/{enc}" if enc else ""
    ref_part = f"?ref={urllib.parse.quote(branch, safe='')}" if branch else ""
    url = f"https://api.github.com/repos/{owner}/{repo}/contents{path_part}{ref_part}"
    data = github_get_json(url, token)
    if not isinstance(data, list):
        raise ValueError(f"Expected directory listing at {subpath or '/'}, got single object")
    return data


def validate_schema(data: Any) -> tuple[list[dict[str, Any]], list[str]]:
    errors: list[str] = []
    if not isinstance(data, dict):
        return [], ["Root JSON must be an object"]

    if data.get("schemaVersion") != 1:
        errors.append(f"Unsupported schemaVersion: {data.get('schemaVersion')!r} (expected 1)")

    packs = data.get("packs")
    if not isinstance(packs, list) or not packs:
        return [], errors + ["'packs' must be a non-empty array"]

    seen_ids: set[str] = set()
    seen_targets: set[tuple[str, str, str]] = set()

    for idx, pack in enumerate(packs):
        ctx = f"packs[{idx}]"
        if not isinstance(pack, dict):
            errors.append(f"{ctx}: must be an object")
            continue

        pid = str(pack.get("id", "")).strip()
        if not ID_REGEX.match(pid):
            errors.append(f"{ctx}: invalid id {pid!r} (must match ^[a-z0-9][a-z0-9-]{{1,48}}$)")
        elif pid in seen_ids:
            errors.append(f"{ctx}: duplicate id {pid!r}")
        seen_ids.add(pid)

        for req_str in ("title", "owner", "repo", "branch", "description", "author", "license"):
            val = pack.get(req_str)
            if not isinstance(val, str) or not val.strip():
                errors.append(f"{ctx} ({pid}): missing or empty '{req_str}'")

        owner = str(pack.get("owner", "")).strip()
        repo = str(pack.get("repo", "")).strip()
        subpath = str(pack.get("subpath", "")).strip().strip("/")
        if owner and not SLUG_PART_REGEX.match(owner):
            errors.append(f"{ctx} ({pid}): invalid owner {owner!r}")
        if repo and not SLUG_PART_REGEX.match(repo):
            errors.append(f"{ctx} ({pid}): invalid repo {repo!r}")

        target_key = (owner.lower(), repo.lower(), subpath.lower())
        if target_key in seen_targets:
            errors.append(f"{ctx} ({pid}): duplicate repo/subpath {owner}/{repo}/{subpath}")
        seen_targets.add(target_key)

        lic = str(pack.get("license", "")).strip()
        if lic.lower() in BAD_LICENSES:
            errors.append(f"{ctx} ({pid}): license must specify an open license or artist permission")

        tags = pack.get("tags")
        if not isinstance(tags, list) or not tags or not all(isinstance(t, str) and t.strip() for t in tags):
            errors.append(f"{ctx} ({pid}): 'tags' must be a non-empty list of strings")

        previews = pack.get("previews", [])
        if not isinstance(previews, list) or len(previews) > 6 or not all(isinstance(p, str) and p.strip() for p in previews):
            errors.append(f"{ctx} ({pid}): 'previews' must be a list of up to 6 relative file paths")

        if pack.get("safeForWork") is not True:
            errors.append(f"{ctx} ({pid}): 'safeForWork' must explicitly be true")

    return packs, errors


def fetch_tree_images(owner: str, repo: str, subpath: str, branch: str, token: str | None) -> list[dict[str, Any]]:
    """Lists all sticker blobs under subpath in 1 single GitHub Recursive Tree API call."""
    ref = urllib.parse.quote(branch or "main", safe="")
    url = f"https://api.github.com/repos/{owner}/{repo}/git/trees/{ref}?recursive=1"
    data = github_get_json(url, token)
    if not isinstance(data, dict) or not isinstance(data.get("tree"), list):
        raise ValueError("Unexpected GitHub Git Trees response")
    if data.get("truncated"):
        raise ValueError("Git tree truncated; fallback to directory API")

    clean_sub = subpath.strip("/")
    prefix = f"{clean_sub}/" if clean_sub else ""
    out: list[dict[str, Any]] = []
    for item in data["tree"]:
        if item.get("type") != "blob":
            continue
        full_path = str(item.get("path", "")).lstrip("/")
        if prefix and not full_path.startswith(prefix):
            continue
        rel = full_path[len(prefix):] if prefix else full_path
        segs = [s for s in rel.split("/") if s]
        if not segs or len(segs) > 3:
            continue
        if any(s.startswith(".") for s in segs):
            continue
        if len(segs) > 1 and any(s.lower() in SKIPPED_DIRS for s in segs[:-1]):
            continue
        name = segs[-1]
        lower = name.lower()
        ext = lower.rsplit(".", 1)[-1] if "." in lower else ""
        if ext in IMAGE_EXTS and not lower.startswith("_") and lower not in SKIPPED_FILENAMES:
            out.append({
                "type": "file",
                "name": name,
                "path": full_path,
                "size": int(item.get("size", 0)),
            })
    return out


def audit_remote_pack(pack: dict[str, Any], token: str | None) -> RemoteAudit:
    pid = pack["id"]
    owner = pack["owner"].strip()
    repo = pack["repo"].strip()
    branch = pack.get("branch", "main").strip() or "main"
    subpath = pack.get("subpath", "").strip().strip("/")
    audit = RemoteAudit(
        pack_id=pid,
        title=pack.get("title", pid),
        repo_slug=f"{owner}/{repo}",
        branch=branch,
        subpath=subpath,
        license_text=pack.get("license", ""),
    )

    image_entries: list[dict[str, Any]] = []
    try:
        image_entries = fetch_tree_images(owner, repo, subpath, branch, token)
    except Exception:
        # Fallback to directory Contents API (supports repos with truncated git trees)
        try:
            top_entries = fetch_dir_entries(owner, repo, subpath, branch, token)
        except urllib.error.HTTPError as e:
            audit.errors.append(f"GitHub API HTTP {e.code} when reading {owner}/{repo}/{subpath}@{branch}")
            return audit
        except Exception as e:
            audit.errors.append(f"Failed to read {owner}/{repo}/{subpath}: {e}")
            return audit

        subdirs: list[str] = []
        for entry in top_entries:
            etype = entry.get("type")
            name = str(entry.get("name", ""))
            lower = name.lower()
            if etype == "file":
                ext = lower.rsplit(".", 1)[-1] if "." in lower else ""
                if ext in IMAGE_EXTS and not lower.startswith("_") and lower not in SKIPPED_FILENAMES:
                    image_entries.append(entry)
            elif etype == "dir" and not name.startswith(".") and lower not in SKIPPED_DIRS:
                subdirs.append(str(entry.get("path", "")))

        if subdirs and len(image_entries) < 20:
            for dpath in subdirs[:40]:
                try:
                    nested = fetch_dir_entries(owner, repo, dpath, branch, token)
                except Exception as e:
                    audit.warnings.append(f"Skipped subfolder `{dpath}`: {e}")
                    continue
                for entry in nested:
                    if entry.get("type") != "file":
                        continue
                    name = str(entry.get("name", ""))
                    lower = name.lower()
                    ext = lower.rsplit(".", 1)[-1] if "." in lower else ""
                    if ext in IMAGE_EXTS and not lower.startswith("_") and lower not in SKIPPED_FILENAMES:
                        image_entries.append(entry)

    if not image_entries:
        audit.errors.append("No valid PNG/GIF/WebP/JPG sticker images found in target directory")
        return audit

    by_rel_path: dict[str, dict[str, Any]] = {}
    prefix = f"{subpath}/" if subpath else ""

    for entry in image_entries:
        size = int(entry.get("size", 0))
        full_path = str(entry.get("path", ""))
        rel_path = full_path[len(prefix):] if prefix and full_path.startswith(prefix) else full_path
        by_rel_path[rel_path] = entry
        name = str(entry.get("name", ""))
        ext = name.lower().rsplit(".", 1)[-1] if "." in name else ""

        audit.image_count += 1
        if ext == "gif":
            audit.animated_count += 1
        if size > audit.max_size_bytes:
            audit.max_size_bytes = size

        if size > HARD_MAX_BYTES:
            audit.oversized_files.append((rel_path, size))
        elif size > CDN_DIRECT_MAX_BYTES:
            audit.cdn_bypass_files.append((rel_path, size))
        elif size > RECOMMENDED_MAX_BYTES:
            audit.soft_large_files.append((rel_path, size))

    if audit.oversized_files:
        formatted = ", ".join(f"`{p}` ({s / (1024*1024):.1f} MB)" for p, s in audit.oversized_files[:5])
        audit.errors.append(f"Found {len(audit.oversized_files)} file(s) exceeding 25 MB hard limit: {formatted}")

    if audit.cdn_bypass_files:
        formatted = ", ".join(f"`{p}` ({s / (1024*1024):.1f} MB)" for p, s in audit.cdn_bypass_files[:5])
        audit.warnings.append(
            f"{len(audit.cdn_bypass_files)} file(s) are 20-25 MB (exceeds jsDelivr 20 MB cap; client auto-falls back to raw.githubusercontent.com): {formatted}"
        )

    if audit.soft_large_files:
        audit.warnings.append(
            f"{len(audit.soft_large_files)} file(s) are 5-20 MB (allowed; note WeChat custom sticker cap is 1 MB)."
        )

    # Validate explicit previews or auto-sample up to 6
    declared_previews: list[str] = [p.strip().lstrip("/") for p in pack.get("previews", [])]
    chosen_entries: list[dict[str, Any]] = []
    for rel in declared_previews:
        if rel in by_rel_path:
            chosen_entries.append(by_rel_path[rel])
        else:
            audit.errors.append(f"Declared preview `{rel}` was not found under `{subpath or '/'}`")

    if not chosen_entries:
        chosen_entries = image_entries[:6]

    for entry in chosen_entries[:6]:
        full_path = str(entry.get("path", ""))
        size = int(entry.get("size", 0))
        url = make_preview_url(owner, repo, branch, full_path, size)
        audit.sample_urls.append((str(entry.get("name", full_path)), url))

    return audit


def fmt_mb(size_bytes: int) -> str:
    if size_bytes >= 1024 * 1024:
        return f"{size_bytes / (1024 * 1024):.2f} MB"
    return f"{max(size_bytes / 1024.0, 0.1):.1f} KB"


def render_markdown(schema_errors: list[str], audits: list[RemoteAudit]) -> str:
    has_errors = bool(schema_errors) or any(a.errors for a in audits)
    badge = "❌ 校验未通过" if has_errors else "✅ 校验通过，可进行人工视觉审核"

    lines = [
        "<!-- memevault-registry-audit -->",
        f"## MemeVault 表情包广场索引自动审核报告 — {badge}",
        "",
        "> 体积分级策略：🟢 ≤ 5 MB 最佳 · 🟡 5~20 MB 友好提醒 · 🟠 20~25 MB 绕过 jsDelivr 走直连 Raw · 🔴 > 25 MB 硬拦截",
        "",
    ]

    if schema_errors:
        lines.append("### ❌ JSON Schema 错误")
        for err in schema_errors:
            lines.append(f"- {err}")
        lines.append("")

    if audits:
        lines.append("### 📦 仓库检测总览")
        lines.append("")
        lines.append("| Pack ID | 仓库 | 图片数 | 最大单图 | 协议 / 署名 | 状态 |")
        lines.append("| :--- | :--- | :---: | :---: | :--- | :---: |")
        for a in audits:
            status = "❌ 失败" if a.errors else ("⚠️ 通过（有提示）" if a.warnings else "✅ 完美")
            slug = f"`{a.repo_slug}`" + (f" (`/{a.subpath}`)" if a.subpath else "")
            lines.append(
                f"| `{a.pack_id}` | {slug} | {a.image_count} (GIF {a.animated_count}) | {fmt_mb(a.max_size_bytes)} | {a.license_text} | {status} |"
            )
        lines.append("")

        for a in audits:
            lines.append(f"#### {a.title} (`{a.pack_id}`)")
            for err in a.errors:
                lines.append(f"- ❌ {err}")
            for warn in a.warnings:
                lines.append(f"- ⚠️ {warn}")
            if a.sample_urls:
                lines.append("")
                cols = a.sample_urls[:6]
                lines.append("<table><tr>")
                for label, url in cols:
                    safe_label = label.replace("|", "\\|")
                    lines.append(
                        f'  <td align="center"><img src="{url}" width="96" alt="{safe_label}" /><br /><sub>{safe_label[:18]}</sub></td>'
                    )
                lines.append("</tr></table>")
                lines.append("")

    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Validate MemeVault registry/packs.json")
    parser.add_argument("--registry", default="registry/packs.json", help="Path to packs.json")
    parser.add_argument("--check-remote", action="store_true", help="Query GitHub API to verify remote repos & sizes")
    parser.add_argument("--markdown-out", default="", help="Optional path to write Markdown review report")
    args = parser.parse_args()

    reg_path = Path(args.registry)
    if not reg_path.is_file():
        print(f"ERROR: Registry file not found: {reg_path}", file=sys.stderr)
        return 1

    try:
        raw = json.loads(reg_path.read_text(encoding="utf-8"))
    except Exception as e:
        print(f"ERROR: Invalid JSON in {reg_path}: {e}", file=sys.stderr)
        return 1

    packs, schema_errors = validate_schema(raw)
    audits: list[RemoteAudit] = []

    if args.check_remote and not schema_errors:
        token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
        for pack in packs:
            audits.append(audit_remote_pack(pack, token))

    md = render_markdown(schema_errors, audits)
    if args.markdown_out:
        out_path = Path(args.markdown_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(md, encoding="utf-8")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write(md)

    print(md)
    failed = bool(schema_errors) or any(a.errors for a in audits)
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
