#!/usr/bin/env python3
"""Verify immutable private archives and remove only approved public duplicates."""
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
POLICY = {
    "MDO-App-Store": ("MDO-AI-Releases", {"MDO-AI.apk": "", "Conti.apk": "legacy-store-", "Trading.apk": "legacy-store-"}, 64),
    "Rifornimento": ("Rifornimento-Releases", {"Rifornimento.apk": "", "Rifornimento-Fluid.apk": ""}, 178),
}
ARTIFACT_NAMES = {"Rifornimento-prova", "Rifornimento-Fluid-Compose-experimental", "APK-Compilato"}
DIGEST = re.compile(r"sha256:[0-9a-f]{64}")

def require(ok, message):
    if not ok:
        raise RuntimeError(message)

def gh(token, *args, outfile=None):
    require(bool(token), "Missing scoped GH token")
    env = dict(os.environ, GH_TOKEN=token)
    if outfile is not None:
        with outfile.open("wb") as stream:
            subprocess.run(["gh", *args], env=env, stdout=stream, check=True)
        return None
    return subprocess.check_output(["gh", *args], env=env, text=True)

def api(token, path):
    return json.loads(gh(token, "api", path))

def releases(token, repo):
    pages = json.loads(gh(token, "api", "--paginate", "--slurp", f"repos/{OWNER}/{repo}/releases?per_page=100"))
    return [release for page in pages for release in page]

def vis(token, repo, private):
    actual = api(token, f"repos/{OWNER}/{repo}")
    require(actual.get("full_name") == f"{OWNER}/{repo}" and actual.get("private") is private,
            "Unexpected repository or visibility: " + repo)

def metadata_ok(a, entry):
    return (a.get("name") == entry["name"] and a.get("size") == entry["size"]
            and a.get("digest") == entry["digest"] and a.get("state") == "uploaded")

def validate_manifest(m):
    source = m["source"]
    require(source in POLICY, "Source not allowed")
    target, allowed, count = POLICY[source]
    require(m["target"] == target and len(m["entries"]) == count, "Wrong approved manifest")
    ids = set()
    for e in m["entries"]:
        require(type(e["id"]) is int and e["id"] > 0 and e["id"] not in ids, "Unexpected asset ID")
        ids.add(e["id"])
        require(e["name"] in allowed and e["archive_tag"] == allowed[e["name"]] + e["tag"], "Wrong archive mapping")
        require(bool(DIGEST.fullmatch(e["digest"])) and type(e["size"]) is int and e["size"] > 0, "Invalid source checksum or size")
    return source, target, allowed

def plan(m, source_releases, archived_releases):
    source, target, allowed = validate_manifest(m)
    expected = {e["id"]: e for e in m["entries"]}
    archive = {r["tag_name"]: r for r in archived_releases}
    seen = set()
    for e in m["entries"]:
        r = archive.get(e["archive_tag"])
        require(r is not None and not r["draft"], "Missing private release: " + e["archive_tag"])
        candidates = [a for a in r["assets"] if a["name"] == e["name"]]
        require(len(candidates) == 1 and metadata_ok(candidates[0], e), "Private archive mismatch: " + e["archive_tag"] + "/" + e["name"])
    for r in source_releases:
        for a in r["assets"]:
            if a["name"] not in allowed:
                continue
            e = expected.get(a["id"])
            require(e is not None and r["tag_name"] == e["tag"] and metadata_ok(a, e),
                    "Undocumented or changed public APK: " + r["tag_name"] + "/" + a["name"])
            require(a["id"] not in seen, "Duplicate source ID")
            seen.add(a["id"])
    return [expected[i] for i in sorted(seen)]

def release_action(m, src_token, dst_token, apply):
    source, target, allowed = validate_manifest(m)
    vis(src_token, source, False)
    vis(dst_token, target, True)
    candidates = plan(m, releases(src_token, source), releases(dst_token, target))
    print(f"Verified all {len(m['entries'])} private copies; {len(candidates)} public duplicates remain.", flush=True)
    if not apply:
        print("Read-only verification; nothing removed.")
        return
    for e in candidates:
        vis(dst_token, target, True)
        # Re-read the exact backup and original asset immediately before removal.
        r = api(dst_token, f"repos/{OWNER}/{target}/releases/tags/{quote(e['archive_tag'], safe='')}")
        require(not r["draft"] and any(metadata_ok(a, e) for a in r["assets"]), "Private backup changed")
        a = api(src_token, f"repos/{OWNER}/{source}/releases/assets/{e['id']}")
        require(a["id"] == e["id"] and metadata_ok(a, e), "Original asset changed")
        gh(src_token, "api", "--method", "DELETE", f"repos/{OWNER}/{source}/releases/assets/{e['id']}")
        print(f"Removed verified duplicate {e['id']} ({e['tag']}/{e['name']})", flush=True)
    require(not plan(m, releases(src_token, source), releases(dst_token, target)), "Public paid APKs remain")
    vis(dst_token, target, True)
    print("All approved public APK duplicates removed; private copies verified, public releases and unrelated assets intact.")

def artifact_archive(manifest, src_token, dst_token):
    source, target = "Rifornimento", "Rifornimento-Releases"
    require(len(manifest) == 9 and len({x["id"] for x in manifest}) == 9, "Wrong approved artifact manifest")
    vis(src_token, source, False)
    vis(dst_token, target, True)
    old = {r["tag_name"]: r for r in releases(dst_token, target)}
    for entry in manifest:
        i = entry["id"]
        require(type(i) is int and i > 0 and entry["name"] in ARTIFACT_NAMES and DIGEST.fullmatch(entry["digest"]), "Invalid artifact")
        a = api(src_token, f"repos/{OWNER}/{source}/actions/artifacts/{i}")
        require(not a["expired"] and a["id"] == i and a["name"] == entry["name"]
                and a["size_in_bytes"] == entry["size"] and a["digest"] == entry["digest"], "Artifact changed")
        tag = f"legacy-ci-artifact-{i}"
        name = f"{entry['name']}-{i}.zip"
        expected = dict(entry, name=name)
        prior = old.get(tag)
        if prior is not None:
            require(prior["prerelease"] and not prior["draft"], "Invalid artifact archive release")
            existing = [x for x in prior["assets"] if x["name"] == name]
            if existing:
                require(len(existing) == 1 and metadata_ok(existing[0], expected), "Existing artifact archive mismatch")
                print(f"Verified existing archive {i}", flush=True)
                continue
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / name
            gh(src_token, "api", f"repos/{OWNER}/{source}/actions/artifacts/{i}/zip", outfile=path)
            with path.open("rb") as f:
                digest = "sha256:" + hashlib.file_digest(f, "sha256").hexdigest()
            require(path.stat().st_size == entry["size"] and digest == entry["digest"], "Downloaded artifact bytes do not match")
            vis(dst_token, target, True)
            if prior is None:
                gh(dst_token, "release", "create", tag, "--repo", f"{OWNER}/{target}", "--title", f"Archived CI artifact {i}",
                   "--notes", f"Verified original CI artifact {entry['name']} ({i}) from {source}.", "--prerelease", "--latest=false")
            gh(dst_token, "release", "upload", tag, str(path), "--repo", f"{OWNER}/{target}")
        r = api(dst_token, f"repos/{OWNER}/{target}/releases/tags/{tag}")
        require(not r["draft"] and r["prerelease"] and any(metadata_ok(x, expected) for x in r["assets"]), "Uploaded artifact archive verification failed")
        print(f"Copied and verified artifact {i}", flush=True)
    print("All 9 CI artifact ZIPs verified in private archive. No CI artifacts removed.")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=["verify", "remove-public-releases", "archive-artifacts"], required=True)
    args = parser.parse_args()
    base = Path(__file__).parent
    m = json.loads((base / "release-manifest.json").read_text())
    source, _, _ = validate_manifest(m)
    require(os.environ.get("GITHUB_REPOSITORY") == f"{OWNER}/{source}", "Wrong source repository")
    src_token, dst_token = os.environ.get("SOURCE_TOKEN"), os.environ.get("ARCHIVE_TOKEN")
    if args.mode == "archive-artifacts":
        require(source == "Rifornimento", "Wrong source for artifacts")
        artifact_archive(json.loads((base / "artifact-manifest.json").read_text()), src_token, dst_token)
    else:
        release_action(m, src_token, dst_token, args.mode == "remove-public-releases")
if __name__ == "__main__":
    main()
