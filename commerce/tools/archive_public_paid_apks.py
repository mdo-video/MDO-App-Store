#!/usr/bin/env python3
"""Copy (never delete) historical paid APKs into a verified private GitHub repo.

Run in the target private repository, with its built-in GITHUB_TOKEN. Public
sources are strictly allowlisted. Archives are idempotent and existing assets
must match SHA-256 and length before being skipped. No public release is edited.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
from urllib.parse import quote

OWNER = "mdo-video"
TARGETS = {
    "Rifornimento-Releases": ("Rifornimento", {
        "Rifornimento.apk": "", "Rifornimento-Fluid.apk": ""
    }),
    "MDO-AI-Releases": ("MDO-App-Store", {
        "MDO-AI.apk": "", "Conti.apk": "legacy-store-", "Trading.apk": "legacy-store-"
    }),
}
DIGEST = re.compile(r"sha256:[a-f0-9]{64}")


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def gh(*args):
    return subprocess.check_output(["gh", *args], text=True)


def api(path):
    return json.loads(gh("api", path))


def list_releases(repo):
    pages = json.loads(gh("api", "--paginate", "--slurp", f"repos/{OWNER}/{repo}/releases?per_page=100"))
    return [release for page in pages for release in page]


def groups(target, releases):
    require(target in TARGETS, "Unknown archive target")
    _, allowed = TARGETS[target]
    result = []
    for release in releases:
        if release.get("draft"):
            continue
        tag = release["tag_name"]
        require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,150}", tag), "Unexpected source release tag")
        by_prefix = {}
        for asset in release.get("assets", []):
            name = asset["name"]
            if name not in allowed:
                continue
            require(DIGEST.fullmatch(asset.get("digest") or "") and
                    type(asset.get("size")) is int and 0 < asset["size"] <= 500_000_000,
                    "Unverified public APK: " + name)
            by_prefix.setdefault(allowed[name], []).append(asset)
        for prefix, assets in by_prefix.items():
            dest_tag = prefix + tag
            require(not dest_tag.startswith("-"), "Invalid archive tag")
            result.append((release, dest_tag, prefix, assets))
    # Preserve the source's chronological ordering and choose source latest
    # stable paid release, not a legacy mixed-repo duplicate.
    result.sort(key=lambda row: (row[0].get("published_at") or "", row[1]))
    require(len({row[1] for row in result}) == len(result), "Archive tag collision")
    return result


def same_asset(existing, source):
    return (existing.get("name") == source["name"] and
            existing.get("size") == source["size"] and
            existing.get("digest") == source["digest"])


def check_asset(path, asset):
    require(path.is_file() and path.stat().st_size == asset["size"], "Downloaded APK length mismatch")
    with path.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    require("sha256:" + digest == asset["digest"], "Downloaded APK SHA-256 mismatch")


def release_at(repo, tag):
    return api(f"repos/{OWNER}/{repo}/releases/tags/{quote(tag, safe='')}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target", choices=sorted(TARGETS), required=True)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    target = args.target
    source, _ = TARGETS[target]
    require(os.environ.get("GITHUB_REPOSITORY") == OWNER + "/" + target,
            "Run in the exact private destination repository")
    info = api(f"repos/{OWNER}/{target}")
    require(info.get("private") is True, "Destination is not private")
    require(info.get("default_branch"), "Destination has no initial commit")
    rows = groups(target, list_releases(source))
    require(rows, "No paid APK assets found")
    latest = next((tag for rel, tag, prefix, assets in reversed(rows)
                   if not prefix and not rel["prerelease"]), None)
    require(latest, "No stable paid release")
    print(f"{sum(len(x[3]) for x in rows)} APKs, {sum(a['size'] for x in rows for a in x[3])} bytes; latest {latest}")
    existing = {r["tag_name"]: r for r in list_releases(target)}
    verified = 0
    for release, tag, prefix, assets in rows:
        prior = existing.get(tag)
        if prior:
            require(not prior.get("draft"), "Existing archive tag is draft: " + tag)
            require(bool(prior.get("prerelease")) == bool(release["prerelease"]), "Release status mismatch: " + tag)
        known = {a["name"]: a for a in (prior or {}).get("assets", [])}
        for asset in assets:
            if asset["name"] in known:
                require(same_asset(known[asset["name"]], asset), "Immutable archive conflict: " + tag + "/" + asset["name"])
        if not args.apply:
            continue
        if prior is None:
            require(api(f"repos/{OWNER}/{target}").get("private") is True, "Destination changed visibility")
            notes = "Verified paid APK archive. Original source: " + source + " / " + release["tag_name"] + "\nOriginal publication: " + (release.get("published_at") or "unknown")
            options = ["--prerelease"] if release["prerelease"] else []
            gh("release", "create", tag, "--repo", f"{OWNER}/{target}", "--target", info["default_branch"],
               "--title", f"Archive {release['tag_name']}", "--notes", notes, "--latest=false", *options)
        for asset in assets:
            name = asset["name"]
            if name not in known:
                with tempfile.TemporaryDirectory() as td:
                    gh("release", "download", release["tag_name"], "--repo", f"{OWNER}/{source}", "--pattern", name, "--dir", td)
                    path = Path(td) / name
                    check_asset(path, asset)
                    gh("release", "upload", tag, str(path), "--repo", f"{OWNER}/{target}")
                # GitHub's uploaded asset digest and length must match the verified source.
                remote = release_at(target, tag)
                match = next((a for a in remote["assets"] if a["name"] == name), None)
                require(match and same_asset(match, asset), "Uploaded APK verification failed")
            verified += 1
        print(f"Verified archive {tag}: {len(assets)} asset(s)", flush=True)
    if args.apply:
        gh("release", "edit", latest, "--repo", f"{OWNER}/{target}", "--latest")
        actual = api(f"repos/{OWNER}/{target}/releases/latest")
        require(actual["tag_name"] == latest, "Private latest release not configured")
        require(verified == sum(len(x[3]) for x in rows), "Archive incomplete")
        print(f"Verified {verified} private APK copies. No public data deleted.")
    else:
        print("Dry run: no repository changes.")


if __name__ == "__main__":
    main()
