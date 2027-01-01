import unittest
from release_version import parse

class ReleaseVersionTest(unittest.TestCase):
    def test_monotonic(self):
        versions = ["v0.1.0-beta.7", "v0.1.0-beta.8", "v0.1.0", "v0.1.1-beta.1", "v0.1.1", "v0.2.0-beta.1", "v1.0.0"]
        codes = [parse(ver)[1] for ver in versions]
        self.assertEqual(codes, sorted(set(codes)))
        self.assertEqual(parse("v0.1.0-beta.8"), ("0.1.0-beta.8", 100008))
    def test_reject_invalid(self):
        for tag in ["main", "v0.1.0-beta.0", "v0.1.0-beta.999", "v0.1.0-beta.xyz", "v0.01.0", "v0.100.0", "v999.1.0"]:
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                parse(tag)

if __name__ == "__main__":
    unittest.main()
