from copy import deepcopy
import unittest
from unittest.mock import patch
import migration

class PlanTests(unittest.TestCase):
    def setUp(self):
        self.p = patch.dict(migration.POLICY, {"Rifornimento": ("Rifornimento-Releases", {"Rifornimento.apk": ""}, 1)})
        self.p.start()
        self.addCleanup(self.p.stop)
        self.e = {"id": 123, "tag": "v1", "archive_tag": "v1", "name": "Rifornimento.apk", "size": 20, "digest": "sha256:"+"a"*64}
        self.m = {"source":"Rifornimento","target":"Rifornimento-Releases","entries":[self.e]}
        self.s = [{"tag_name":"v1","draft":False,"assets":[dict(self.e, state="uploaded"),{"id":999,"name":"catalogs.zip"}]}]
        self.a = [{"tag_name":"v1","draft":False,"assets":[dict(self.e, state="uploaded",id=456)]}]
    def test_exact(self):
        self.assertEqual(migration.plan(self.m, self.s, self.a),[self.e])
    def test_already_removed(self):
        self.s[0]["assets"].pop(0)
        self.assertEqual(migration.plan(self.m,self.s,self.a),[])
    def test_unknown_asset(self):
        self.s[0]["assets"].append(dict(self.e,id=345,state="uploaded"))
        with self.assertRaises(RuntimeError): migration.plan(self.m,self.s,self.a)
    def test_archive_missing(self):
        with self.assertRaises(RuntimeError): migration.plan(self.m,self.s,[])
    def test_archive_mismatch(self):
        self.a[0]["assets"][0]["digest"] = "sha256:"+"b"*64
        with self.assertRaises(RuntimeError): migration.plan(self.m,self.s,self.a)
    def test_public_mismatch(self):
        self.s[0]["assets"][0]["size"]=21
        with self.assertRaises(RuntimeError): migration.plan(self.m,self.s,self.a)
    def test_wrong_archive(self):
        self.m["target"]="public"
        with self.assertRaises(RuntimeError): migration.plan(self.m,self.s,self.a)
if __name__=="__main__": unittest.main()
