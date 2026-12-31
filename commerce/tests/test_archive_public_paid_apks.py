import hashlib
from pathlib import Path
import sys
import tempfile
import unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
import archive_public_paid_apks as archive

def asset(name, payload=b"apk"):
    return {"name": name, "size": len(payload), "digest": "sha256:"+hashlib.sha256(payload).hexdigest()}

def release(tag, names, date="2026-01-01", pre=False):
    return {"tag_name": tag, "published_at": date, "draft": False, "prerelease": pre,
            "assets":[asset(name) for name in names]}

class ArchiveTests(unittest.TestCase):
    def test_preserves_public_free_assets(self):
        rows=archive.groups("MDO-AI-Releases", [release("v1",["MDO-AI.apk","MDO-App-Store.apk","Conti.apk","Trading.apk","Accantona.apk","Jarvis.apk"])])
        self.assertEqual(len(rows),2)
        self.assertEqual({a["name"] for r in rows for a in r[3]}, {"MDO-AI.apk","Conti.apk","Trading.apk"})
        self.assertEqual({r[1] for r in rows},{"v1","legacy-store-v1"})

    def test_rifornimento_history(self):
        rows=archive.groups("Rifornimento-Releases",[release("v2",["Rifornimento.apk"]),release("v1",["Rifornimento-Fluid.apk"],"2025-01-01")])
        self.assertEqual([r[1] for r in rows],["v1","v2"])

    def test_verify_asset_digest(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td)/"test.apk";p.write_bytes(b"apk")
            archive.check_asset(p,asset("test.apk"))
            with self.assertRaises(RuntimeError):archive.check_asset(p,asset("test.apk",b"xyz"))

    def test_reject_bad_digest(self):
        r=release("v1",["MDO-AI.apk"]);r["assets"][0]["digest"]=""
        with self.assertRaises(RuntimeError):archive.groups("MDO-AI-Releases",[r])

    def test_immutable_conflict(self):
        self.assertFalse(archive.same_asset(asset("MDO-AI.apk",b"x"),asset("MDO-AI.apk",b"y")))
        self.assertTrue(archive.same_asset(asset("MDO-AI.apk"),asset("MDO-AI.apk")))

if __name__=="__main__":unittest.main()
