#!/usr/bin/env python3
"""Stage only the exact, signed paid APKs advertised by the public catalog.
Dry run validates sources and APKs without connecting to R2. Never deletes,
publishes, or changes payment configuration.
"""
import argparse
import hashlib
import json
import os
import pathlib
import re
import subprocess
import tempfile
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / "tools"))
from paid_release_sources import source_for, github, assert_private

OWNER = "mdo-video"
STORE = "MDO-App-Store"
BUCKET = "mdo-paid-apks-live"
MAX_BUCKET_BYTES = 8_000_000_000  # conservative storage ceiling; never auto-delete
DIGEST = re.compile(r"[0-9a-f]{64}")
PACKAGE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+")
ASSET = re.compile(r"[A-Za-z0-9._+-]+\.apk", re.I)


def require(ok, message):
    if not ok:
        raise ValueError(message)




def entries(policy, catalog, specs):
    require(policy.get("schema") == catalog.get("schema") == 1, "Invalid catalog schema")
    require(isinstance(policy.get("apps"), dict) and isinstance(catalog.get("apps"), list), "Invalid catalog")
    paid = {k: v for k, v in policy["apps"].items()
            if v.get("mode") == "paid" and v.get("visible") is True}
    by_repo = {s["repo"]: s for s in specs}
    result = []
    packages, found = set(), set()
    for a in catalog["apps"]:
        repo, name = a["repo"], a["name"]
        k = repo + "/" + name
        if k not in paid:
            require(a.get("commercialMode") != "paid", "Stale paid catalog: " + k)
            continue
        r = paid[k]
        require(a.get("commercialMode") == "paid" and type(r.get("priceCents")) is int
                and 0 < r["priceCents"] <= 1_000_000 and a.get("priceCents") == r["priceCents"], "Price mismatch: " + k)
        require(repo in by_repo and re.fullmatch(r"[A-Za-z0-9_.-]+", repo), "Unknown source repo")
        spec = by_repo[repo]
        require(name in spec.get("assets", {}).values() or name == spec.get("name"), "Unknown app: " + k)
        require(PACKAGE.fullmatch(a["package"]) and a["package"] not in packages, "Duplicate or invalid package")
        require(k not in found, "Duplicate paid app: " + k)
        require(DIGEST.fullmatch(a["sha256"]) and DIGEST.fullmatch(a["signer"]), "Invalid APK digest/signer")
        require(type(a["bytes"]) is int and 0 < a["bytes"] <= 500_000_000
                and type(a["code"]) is int and a["code"] > 0, "Invalid size/version")
        result.append((a, spec))
        packages.add(a["package"])
        found.add(k)
    require(found == set(paid) and bool(result), "Paid catalog incomplete: " + ", ".join(sorted(set(paid) - found)))
    return result


def locate_asset(a, spec, releases):
    repo, name = a["repo"], a["name"]
    for release in releases:
        if release.get("draft") or release.get("prerelease"):
            continue
        tag = release.get("tag_name", "")
        if not tag or tag.startswith("-") or (spec.get("tagPrefix") and not tag.startswith(spec["tagPrefix"])):
            continue
        for asset in release.get("assets", []):
            filename = asset.get("name", "")
            if not ASSET.fullmatch(filename):
                continue
            label = spec.get("assets", {}).get(filename)
            if not label and spec.get("pattern") and re.fullmatch(spec["pattern"], filename):
                label = spec["name"]
            if label == name and asset.get("digest") == "sha256:" + a["sha256"] and asset.get("size") == a["bytes"]:
                return tag, filename
    raise ValueError("No matching signed release asset: " + name)


def verify_apk(path, a, aapt, apksigner):
    require(path.is_file() and path.stat().st_size == a["bytes"], "APK size mismatch")
    with path.open("rb") as f:
        require(hashlib.file_digest(f, "sha256").hexdigest() == a["sha256"], "APK SHA-256 mismatch")
    badge = subprocess.check_output([aapt, "dump", "badging", str(path)], text=True)
    identity = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", badge)
    require(identity and identity[1] == a["package"] and int(identity[2]) == a["code"]
            and identity[3] == a["version"], "APK identity or version mismatch")
    signed = subprocess.check_output([apksigner, "verify", "--print-certs", str(path)], text=True)
    signers = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})", signed)
    require([s.lower() for s in signers] == [a["signer"]], "APK signer mismatch")


def key_for(a):
    return f'{a["package"]}/{a["code"]}-{a["sha256"]}.apk'


def r2_client():
    import boto3
    from botocore.config import Config
    account = os.environ.get("MDO_R2_ACCOUNT_ID", "")
    require(re.fullmatch(r"[a-f0-9]{32}", account), "Missing or invalid R2 account")
    require(os.environ.get("AWS_ACCESS_KEY_ID") and os.environ.get("AWS_SECRET_ACCESS_KEY"), "Missing scoped R2 credentials")
    return boto3.client("s3", endpoint_url=f"https://{account}.eu.r2.cloudflarestorage.com",
                        region_name="auto", config=Config(signature_version="s3v4",
                        s3={"addressing_style": "path"},
                        request_checksum_calculation="when_required", response_checksum_validation="when_required"))


def existing_object(client, a):
    from botocore.exceptions import ClientError
    try:
        h = client.head_object(Bucket=BUCKET, Key=key_for(a))
    except ClientError as exc:
        if exc.response.get("ResponseMetadata", {}).get("HTTPStatusCode") == 404:
            return False
        raise
    require(h.get("ContentLength") == a["bytes"] and h.get("Metadata", {}).get("sha256") == a["sha256"],
            "Existing object mismatch; not overwriting immutable key: " + key_for(a))
    return True


def bucket_bytes(client):
    pages = client.get_paginator("list_objects_v2").paginate(Bucket=BUCKET)
    return sum(obj["Size"] for page in pages for obj in page.get("Contents", []))


def stage(client, a, path):
    with path.open("rb") as f:
        client.put_object(Bucket=BUCKET, Key=key_for(a), Body=f,
                          ContentType="application/vnd.android.package-archive",
                          Metadata={"sha256": a["sha256"]})
    require(existing_object(client, a), "R2 object missing after upload")
    result = client.get_object(Bucket=BUCKET, Key=key_for(a))
    h, size = hashlib.sha256(), 0
    body = result["Body"]
    try:
        for chunk in body.iter_chunks(chunk_size=1024 * 1024):
            h.update(chunk)
            size += len(chunk)
            require(size <= a["bytes"], "R2 verification size exceeded")
    finally:
        body.close()
    require(size == a["bytes"] and h.hexdigest() == a["sha256"], "R2 readback verification failed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Upload missing verified objects to the private EU production bucket")
    parser.add_argument("--catalog", type=pathlib.Path, required=True)
    args = parser.parse_args()
    root = pathlib.Path(__file__).resolve().parents[2]
    load = lambda path: json.loads(path.read_text())
    rows = entries(load(root / "tools/catalog_policy.json"), load(args.catalog), load(root / "tools/apps.json"))
    client = r2_client() if args.apply else None
    releases = {}
    checked_sources = set()
    verified, skipped = 0, 0
    stored_bytes = None
    with tempfile.TemporaryDirectory() as temp:
        for a, spec in rows:
            source, private = source_for(a["repo"], a["name"], True)
            if private and source not in checked_sources:
                assert_private(source)
                checked_sources.add(source)
            if client and existing_object(client, a):
                print("Verified existing object:", a["name"], a["version"], flush=True)
                skipped += 1
                continue
            if source not in releases:
                pages = json.loads(github("api", "--paginate", "--slurp", f"repos/{OWNER}/{source}/releases?per_page=100", private=private))
                releases[source] = [r for page in pages for r in page]
            tag, filename = locate_asset(a, spec, releases[source])
            with tempfile.TemporaryDirectory(dir=temp) as td:
                github("release", "download", tag, "--repo", f"{OWNER}/{source}", "--pattern", filename, "--dir", td, private=private)
                path = pathlib.Path(td) / filename
                verify_apk(path, a, os.environ["AAPT"], os.environ["APKSIGNER"])
                if client:
                    if stored_bytes is None:
                        stored_bytes = bucket_bytes(client)
                    require(stored_bytes + a["bytes"] <= MAX_BUCKET_BYTES, "Private bucket storage ceiling reached; no upload or deletion")
                    stage(client, a, path)
                    stored_bytes += a["bytes"]
                print(("Staged and readback verified:" if client else "Dry-run verified:"),
                      a["name"], a["version"], a["bytes"], flush=True)
                verified += 1
    print(f"{len(rows)} paid apps: {verified} verified, {skipped} already staged; apply={args.apply}")


if __name__ == "__main__":
    main()
