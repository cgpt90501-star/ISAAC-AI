import base64
import unittest

from exness_api.webcrypto_signing import _extract_ed25519_material


class WorkerEd25519MaterialTests(unittest.TestCase):
    # RFC 8032 Ed25519 test vector 1; public test data, never a credential.
    SEED = bytes.fromhex(
        "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"
    )
    PUBLIC = bytes.fromhex(
        "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
    )

    def test_exness_hex_key_splits_seed_and_public_half(self):
        seed, public = _extract_ed25519_material((self.SEED + self.PUBLIC).hex())
        self.assertEqual(seed, self.SEED)
        self.assertEqual(public, self.PUBLIC)

    def test_pkcs8_pem_extracts_seed(self):
        prefix = bytes.fromhex("302e020100300506032b657004220420")
        pem = (
            "-----BEGIN PRIVATE KEY-----\\n"
            + base64.b64encode(prefix + self.SEED).decode("ascii")
            + "\\n-----END PRIVATE KEY-----"
        )
        seed, public = _extract_ed25519_material(pem)
        self.assertEqual(seed, self.SEED)
        self.assertIsNone(public)

    def test_rejects_wrong_key_shape(self):
        with self.assertRaises(ValueError):
            _extract_ed25519_material("not-a-private-key")


if __name__ == "__main__":
    unittest.main()
