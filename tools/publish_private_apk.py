#!/usr/bin/env python3
"""Publish a verified build exclusively to its designated private APK repository."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

TARGETS = {
    "mdo-video/MDO-App-Store": ("mdo-video/MDO-AI-Releases", "MDO-AI.apk"),
    "mdo-video/Rifornimento": ("mdo-video/Rifornimento-Releases", "Rifornimento.apk"),
}

def require(ok, message):
    if not ok:
        raise RuntimeError(message)

def gh(*args):
    return subprocess.check_output(["gh", *args], text=True)

def list_releases(repo):
    pages = json.loads(gh("api", "--paginate", "--slurp", f"repos/{repo}/releases?per_page=100"))
    return [release for page in pages for release in page]

def find_release(repo, tag):
    return next((r for r in list_releases(repo) if r["tag_name"] == tag), None)

def match_asset(release, name, size, digest):
    matches = [a for a in release.get("assets", []) if a.get("name") == name]
    return len(matches) == 1 and matches[0].get("size") == size and matches[0].get("digest") == digest

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--notes", type=Path)
    parser.add_argument("--prerelease", action="store_true")
    args = parser.parse_args()
    source = os.environ.get("GITHUB_REPOSITORY", "")
    require(source in TARGETS, "Unknown APK build repository")
    target, name = TARGETS[source]
    require(os.environ.get("GH_TOKEN"), "Scoped private publishing credential missing")
    require(args.apk.name == name and args.apk.is_file(), "Unexpected APK file")
    tag_pattern = r"dev-[0-9]+-[0-9]+" if args.prerelease else r"v[0-9]+(?:\.[0-9]+){1,5}"
    require(re.fullmatch(tag_pattern, args.tag), "Unexpected release tag")
    size = args.apk.stat().st_size
    require(0 < size <= 500_000_000, "Invalid APK size")
    with args.apk.open("rb") as f:
        digest = "sha256:" + hashlib.file_digest(f, "sha256").hexdigest()
    info = json.loads(gh("api", f"repos/{target}"))
    require(info.get("private") is True and info.get("default_branch"), "APK target is not a private initialized repository")
    release = find_release(target, args.tag)
    if release is not None:
        require(match_asset(release, name, size, digest), "Immutable release tag exists with a different or missing APK; never overwrite")
        require(bool(release["prerelease"]) == args.prerelease, "Release mode mismatch")
    else:
        notes = args.notes.read_text(encoding="utf-8")[:3000] if args.notes and args.notes.is_file() else f"Build verified from {source} ({os.environ.get('GITHUB_SHA','unknown')})"
        cmd = ["release","create",args.tag,str(args.apk),"--repo",target,"--target",info["default_branch"],
               "--title",f"{name.removesuffix('.apk')} {args.tag}","--notes",notes,"--latest=false","--draft"]
        if args.prerelease:
            cmd.append("--prerelease")
        gh(*cmd)
        release = find_release(target, args.tag)
        require(release is not None and match_asset(release,name,size,digest), "Private draft APK SHA-256/size verification failed")
    if release.get("draft"):
        gh("release","edit",args.tag,"--repo",target,"--draft=false",
           "--latest=false" if args.prerelease else "--latest")
    final = find_release(target, args.tag)
    require(final is not None and final.get("draft") is False and
            bool(final.get("prerelease")) == args.prerelease and
            match_asset(final,name,size,digest), "Published private APK verification failed")
    print(f"Verified private {'test' if args.prerelease else 'stable'} release: {name} {args.tag}")

if __name__ == "__main__":
    main()
