"""Reject mismatched environment images before a CI build starts."""
import copy
import hashlib
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("environment_check", Path(__file__).with_name("check.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class EnvironmentTest(unittest.TestCase):
    def setUp(self):
        self.script = b"pinned setup"
        self.image = "ghcr.io/iwatman/boundless-paint/krita-build-arm64-v8a@sha256:" + "a" * 64
        self.manifest = {"schemaVersion": 1, "environments": {"arm64-v8a": {
            "abi": "arm64-v8a",
            "image": self.image,
            "prepareScriptSha256": hashlib.sha256(self.script).hexdigest(),
        }}}

    def test_exact_environment(self):
        self.assertEqual(self.image, module.image_for(self.manifest, "arm64-v8a", self.script))

    def test_changed_setup_is_rejected(self):
        with self.assertRaises(ValueError):
            module.image_for(self.manifest, "arm64-v8a", b"changed setup")

    def test_tag_wrong_registry_and_wrong_architecture_are_rejected(self):
        for image in (
            self.image.split("@")[0] + ":latest",
            self.image.replace("ghcr.io", "example.org"),
            self.image.replace("arm64-v8a", "x86_64"),
        ):
            manifest = copy.deepcopy(self.manifest)
            manifest["environments"]["arm64-v8a"]["image"] = image
            with self.assertRaises(ValueError):
                module.image_for(manifest, "arm64-v8a", self.script)


if __name__ == "__main__":
    unittest.main()
