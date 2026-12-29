#!/usr/bin/env python3
import unittest

from version_code import version_code


class VersionCodeTest(unittest.TestCase):
    def test_channel_order_within_patch(self):
        nightly = version_code("1.2.8-nightly.9998")
        first_beta = version_code("1.2.8-beta.1")
        last_beta = version_code("1.2.8-beta.9998")
        stable = version_code("1.2.8")
        self.assertLess(nightly, first_beta)
        self.assertLess(first_beta, last_beta)
        self.assertLess(last_beta, stable)

    def test_next_patch_nightly_follows_previous_stable(self):
        self.assertLess(version_code("1.2.8"), version_code("1.2.9-nightly.1"))

    def test_rejects_out_of_range_or_malformed_versions(self):
        for value in ("1.2.8-beta.0", "1.2.8-nightly.9999", "1.2.8+1", "01.2.8", "1.33.0", "1.2.100"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                version_code(value)


if __name__ == "__main__":
    unittest.main()
