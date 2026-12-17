"""Validate the exact upstream bootstrap APK, without redistributing it."""
import hashlib
import json
import os
import pathlib
import re
import subprocess
import tempfile
import urllib.request

root = pathlib.Path(__file__).resolve().parents[1]
spec = json.loads((root / "app/src/main/assets/shizuku-bootstrap.json").read_text())
assert spec["repo"] == "RikkaApps/Shizuku"
assert spec["package"] == "moe.shizuku.privileged.api"
assert spec["url"].startswith("https://github.com/RikkaApps/Shizuku/releases/download/")
assert spec["url"].endswith(".apk")
assert 0 < spec["bytes"] < 20_000_000
tool_dir = pathlib.Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"

with tempfile.TemporaryDirectory() as tmp:
    apk = pathlib.Path(tmp) / "shizuku.apk"
    req = urllib.request.Request(spec["url"], headers={"User-Agent": "MDO-App-Store-CI"})
    with urllib.request.urlopen(req, timeout=60) as response:
        payload = response.read(spec["bytes"] + 1)
    assert len(payload) == spec["bytes"], f"Unexpected APK size: {len(payload)}"
    digest = hashlib.sha256(payload).hexdigest()
    assert digest == spec["sha256"], f"Unexpected APK digest: {digest}"
    apk.write_bytes(payload)
    cert = subprocess.check_output([str(tool_dir / "apksigner"), "verify", "--print-certs", str(apk)], text=True)
    signers = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})", cert)
    assert [s.lower() for s in signers] == [spec["signer"]], f"Unexpected signer: {signers}"
    badge = subprocess.check_output([str(tool_dir / "aapt"), "dump", "badging", str(apk)], text=True)
    pkg = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", badge)
    assert pkg and pkg.groups() == (spec["package"], str(spec["code"]), spec["version"]), pkg.groups() if pkg else "No package"
    assert re.search(r"sdkVersion:'(\d+)'", badge).group(1) == str(spec["min"])
    assert re.search(r"targetSdkVersion:'(\d+)'", badge).group(1) == str(spec["target"])
print("Verified official bootstrap APK, package, version, SHA-256 and signing certificate")
