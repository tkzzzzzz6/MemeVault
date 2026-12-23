#!/usr/bin/env python3
"""
Builds ultra-lightweight 180px static WebP thumbnail packs (<pack_id>-thumbs.zip)
for every pack in registry/packs.json.

Filenames inside each zip match Android's exact deterministic cache key:
    sha256(f"{owner.lower()}/{repo.lower()}/{full_path.lstrip('/')}")[:20] + ".webp"
so MemeVault Android extracts 1 single ~300KB-1.2MB zip directly into
cacheDir/plaza_thumbs/ and instantly renders all 200+ thumbnails from local disk at 120Hz.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import io
import json
import os
import sys
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path
from typing import Any

from PIL import Image

IMAGE_EXTS = {"png", "gif", "webp", "jpg", "jpeg"}
SKIPPED_FILENAMES = {"preview.png", "preview.jpg", "hero.jpg", "cover.png", "teasing-preview.jpg"}
SKIPPED_DIRS = {"tools", "scripts", "docs", "previews"}
MAX_BROWSE_ITEMS = 600
MAX_FILE_BYTES = 25 * 1024 * 1024
THUMB_EDGE = 180
WEBP_QUALITY = 74


def canonical_remote_key(owner: str, repo: str, full_path: str) -> str:
    return f"{owner.strip().lower()}/{repo.strip().lower()}/{full_path.strip().lstrip('/')}"


def cache_filename(owner: str, repo: str, full_path: str) -> str:
    key = canonical_remote_key(owner, repo, full_path)
    digest = hashlib.sha256(key.encode("utf-8")).hexdigest()[:20]
    return f"{digest}.webp"


def encode_path(path: str) -> str:
    return "/".join(urllib.parse.quote(p, safe="") for p in path.strip("/").split("/") if p)


def http_get(url: str, token: str | None = None, timeout: int = 20) -> bytes:
    headers = {"User-Agent": "MemeVault-ThumbBuilder/1.0"}
    if token and "api.github.com" in url:
        headers["Authorization"] = f"Bearer {token}"
        headers["Accept"] = "application/vnd.github+json"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def list_pack_files(pack: dict[str, Any], token: str | None) -> list[tuple[str, int]]:
    owner = pack["owner"].strip()
    repo = pack["repo"].strip()
    branch = pack.get("branch", "main").strip() or "main"
    subpath = pack.get("subpath", "").strip().strip("/")
    prefix = f"{subpath}/" if subpath else ""

    ref = urllib.parse.quote(branch, safe="")
    data = json.loads(
        http_get(f"https://api.github.com/repos/{owner}/{repo}/git/trees/{ref}?recursive=1", token=token).decode("utf-8")
    )
    items: list[tuple[str, int]] = []
    for entry in data.get("tree", []):
        if entry.get("type") != "blob":
            continue
        full_path = str(entry.get("path", "")).lstrip("/")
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
        low = name.lower()
        ext = low.rsplit(".", 1)[-1] if "." in low else ""
        size = int(entry.get("size", 0))
        if ext in IMAGE_EXTS and not low.startswith("_") and low not in SKIPPED_FILENAMES and 0 < size <= MAX_FILE_BYTES:
            items.append((full_path, size))
            if len(items) >= MAX_BROWSE_ITEMS:
                break
    return items


def download_and_thumb(owner: str, repo: str, branch: str, full_path: str) -> tuple[str, bytes] | None:
    enc_branch = urllib.parse.quote(branch, safe="")
    enc_path = encode_path(full_path)
    raw_url = f"https://raw.githubusercontent.com/{owner}/{repo}/{enc_branch}/{enc_path}"
    try:
        raw_bytes = http_get(raw_url, timeout=25)
        with Image.open(io.BytesIO(raw_bytes)) as im:
            im.seek(0)
            if im.mode not in ("RGBA", "RGB"):
                im = im.convert("RGBA")
            im.thumbnail((THUMB_EDGE, THUMB_EDGE), Image.Resampling.LANCZOS)
            buf = io.BytesIO()
            im.save(buf, format="WEBP", quality=WEBP_QUALITY, method=4)
            return cache_filename(owner, repo, full_path), buf.getvalue()
    except Exception as e:
        print(f"  WARN skip {owner}/{repo}/{full_path}: {e}", file=sys.stderr)
        return None


def build_pack_zip(pack: dict[str, Any], out_dir: Path, token: str | None, workers: int) -> dict[str, Any]:
    pid = pack["id"]
    owner = pack["owner"].strip()
    repo = pack["repo"].strip()
    branch = pack.get("branch", "main").strip() or "main"

    files = list_pack_files(pack, token)
    print(f"[{pid}] Building thumbs for {len(files)} images from {owner}/{repo}@{branch} ...")

    results: list[tuple[str, bytes]] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        futs = [pool.submit(download_and_thumb, owner, repo, branch, fp) for fp, _ in files]
        for fut in concurrent.futures.as_completed(futs):
            res = fut.result()
            if res is not None:
                results.append(res)

    results.sort(key=lambda x: x[0])
    zip_name = f"{pid}-thumbs.zip"
    zip_path = out_dir / zip_name
    # WebP is already compressed; ZIP_STORED avoids wasted CPU on mobile extraction!
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
        for fname, data in results:
            zf.writestr(fname, data)

    zip_bytes = zip_path.stat().st_size
    print(f"[{pid}] Done: {len(results)}/{len(files)} thumbs -> {zip_name} ({zip_bytes / 1024:.1f} KB)")
    return {
        "id": pid,
        "zip": zip_name,
        "count": len(results),
        "bytes": zip_bytes,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Build pre-generated WebP thumbnail zips for MemeVault Plaza")
    parser.add_argument("--registry", default="registry/packs.json")
    parser.add_argument("--out-dir", default="dist-thumbs")
    parser.add_argument("--workers", type=int, default=12)
    args = parser.parse_args()

    reg = json.loads(Path(args.registry).read_text(encoding="utf-8"))
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")

    manifest_packs: dict[str, Any] = {}
    total_bytes = 0
    total_thumbs = 0
    for pack in reg.get("packs", []):
        if pack.get("safeForWork") is not True:
            continue
        meta = build_pack_zip(pack, out_dir, token, args.workers)
        manifest_packs[meta["id"]] = meta
        total_bytes += meta["bytes"]
        total_thumbs += meta["count"]

    manifest = {
        "schemaVersion": 1,
        "thumbEdge": THUMB_EDGE,
        "webpQuality": WEBP_QUALITY,
        "totalThumbs": total_thumbs,
        "totalBytes": total_bytes,
        "packs": manifest_packs,
    }
    (out_dir / "thumbs_manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"ALL DONE: {len(manifest_packs)} packs, {total_thumbs} thumbs, {total_bytes / (1024*1024):.2f} MB total")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
