#!/usr/bin/env python3
"""Stage a signed APK into the private R2 bucket after matching verified catalog metadata.
Never publishes an APK or takes PayPal credentials.
"""
import argparse, hashlib, json, pathlib, re, subprocess, sys
p=argparse.ArgumentParser()
p.add_argument("--catalog", required=True, type=pathlib.Path)
p.add_argument("--sku", required=True)
p.add_argument("--apk", required=True, type=pathlib.Path)
p.add_argument("--bucket", required=True)
p.add_argument("--jurisdiction", choices=("eu", "fedramp"), help="R2 bucket jurisdiction; required for a jurisdiction-restricted bucket")
p.add_argument("--wrangler", default="wrangler")
p.add_argument("--sandbox", action="store_true")
a=p.parse_args()
if a.sandbox or a.bucket.endswith("-sandbox"):
    sys.exit("Never upload production APKs to a sandbox bucket.")
if not re.fullmatch(r"[a-z0-9][a-z0-9-]{2,62}",a.bucket):
    sys.exit("Invalid bucket.")
if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+",a.sku):
    sys.exit("Invalid package.")
doc=json.loads(a.catalog.read_text())
entries=[x for x in doc["apps"] if x.get("package")==a.sku and x.get("commercialMode")=="paid"]
if len(entries)!=1:
    sys.exit("Exactly one paid catalog entry is required.")
entry=entries[0]
if not isinstance(entry["code"],int) or entry["code"]<1 or not re.fullmatch(r"[a-f0-9]{64}",entry["sha256"]):
    sys.exit("Invalid metadata.")
with a.apk.open("rb") as f:
    digest=hashlib.file_digest(f,"sha256").hexdigest()
if digest!=entry["sha256"] or a.apk.stat().st_size!=entry["bytes"]:
    sys.exit("APK digest/size mismatch; upload blocked.")
key=f'{a.sku}/{entry["code"]}-{digest}.apk'
jurisdiction = a.jurisdiction or ("eu" if a.bucket == "mdo-paid-apks-live" else None)
if a.bucket == "mdo-paid-apks-live" and jurisdiction != "eu":
    sys.exit("The production MDO bucket is in the EU jurisdiction.")
command = [a.wrangler,"r2","object","put",f"{a.bucket}/{key}","--file",str(a.apk),"--content-type","application/vnd.android.package-archive","--remote"]
if jurisdiction:
    command += ["--jurisdiction",jurisdiction]
subprocess.run(command,check=True)
print("Verified private object staged:",key)
