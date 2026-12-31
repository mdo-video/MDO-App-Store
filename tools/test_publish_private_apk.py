import unittest
from publish_private_apk import match_asset, TARGETS

class PublishPrivateTests(unittest.TestCase):
    def test_exact_asset(self):
        release={"assets":[{"name":"MDO-AI.apk","size":50,"digest":"sha256:abc"}]}
        self.assertTrue(match_asset(release,"MDO-AI.apk",50,"sha256:abc"))
        self.assertFalse(match_asset(release,"MDO-App-Store.apk",50,"sha256:abc"))
        self.assertFalse(match_asset(release,"MDO-AI.apk",51,"sha256:abc"))
        self.assertFalse(match_asset(release,"MDO-AI.apk",50,"sha256:def"))
    def test_no_public_targets(self):
        self.assertEqual(TARGETS["mdo-video/MDO-App-Store"],("mdo-video/MDO-AI-Releases","MDO-AI.apk"))
        self.assertEqual(TARGETS["mdo-video/Rifornimento"],("mdo-video/Rifornimento-Releases","Rifornimento.apk"))
    def test_duplicate_rejected(self):
        asset={"name":"MDO-AI.apk","size":50,"digest":"sha256:abc"}
        self.assertFalse(match_asset({"assets":[asset,asset]},"MDO-AI.apk",50,"sha256:abc"))

if __name__=="__main__":unittest.main()
