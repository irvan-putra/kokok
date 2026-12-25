"""Synthetic-only writer checks. No operational keys, endpoints or personal data."""
import argparse
import base64
import json
import pathlib
import tempfile
import unittest

import tink
from tink import cleartext_keyset_handle, hybrid, signature
import feed_write as w


class WriterTest(unittest.TestCase):
    def setUp(self):
        hybrid.register()
        signature.register()
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = pathlib.Path(self.temp.name)
        # Fresh synthetic ephemeral test material, destroyed with temp directory.
        self.sign = tink.new_keyset_handle(signature.signature_key_templates.ECDSA_P256)
        self.app = tink.new_keyset_handle(w.app_key_template())
        for name, handle in [('sign-private', self.sign), ('sign-public', self.sign.public_keyset_handle()),
                             ('app-private', self.app), ('app-public', self.app.public_keyset_handle())]:
            w.write_keyset(handle, self.root / (name + '.json'))

    def test_encrypt_carries_top_level_kid_and_roundtrips(self):
        plain = b'{"v":1,"rev":7,"alarms":[]}'
        (self.root / 'in.json').write_bytes(plain)
        w.cmd_encrypt(argparse.Namespace(input=self.root/'in.json', to=self.root/'app-public.json',
            sign=self.root/'sign-private.json', sign_public=self.root/'sign-public.json', out=self.root/'out.json'))
        env = json.loads((self.root/'out.json').read_text())
        expected = str(json.loads((self.root/'sign-public.json').read_text())['primaryKeyId'])
        self.assertEqual(expected, env['kid'])
        self.assertNotEqual('', env['kid'])
        self.sign.public_keyset_handle().primitive(signature.PublicKeyVerify).verify(
            base64.b64decode(env['sig']), env['enc'].encode())
        self.assertEqual(plain, self.app.primitive(hybrid.HybridDecrypt).decrypt(
            base64.b64decode(env['enc']), w.CONTEXT_INFO))

    def test_a_friends_feed_carries_all_three_kinds_unchanged(self):
        """A friend's own Instinct writes their own feed through this writer.

        The writer does not interpret reminders, so what has to be proven is that it does
        not damage them either: every field of every kind has to survive encrypt and
        decrypt unchanged, or a friend's check-in arrives as something else.
        """
        document = {
            "v": 1, "rev": 3, "updated": "2026-12-25T06:00:00Z", "tz": "Asia/Jakarta",
            "alarms": [{"id": "wake", "label": "wake", "atMillis": 1798179174000, "snooze": 9}],
            "reminders": [
                {"id": "voucher", "label": "Webnovel voucher", "time": "11:00", "kind": "timed"},
                {"id": "duo", "label": "Duolingo", "kind": "checkin"},
                {"id": "smile", "label": "Teeth", "kind": "checkin", "per_day": 6,
                 "min_gap_minutes": 240,
                 "slots": ["after waking", "after breakfast", "after lunch",
                           "after afternoon tea", "after dinner", "before sleep"]},
                {"id": "wing", "label": "Wingstop", "kind": "quota", "target": 6,
                 "window_start": "2026-12-01", "window_end": "2027-03-01"},
            ],
        }
        plain = json.dumps(document).encode()
        (self.root / 'in.json').write_bytes(plain)
        w.cmd_encrypt(argparse.Namespace(input=self.root/'in.json', to=self.root/'app-public.json',
            sign=self.root/'sign-private.json', sign_public=self.root/'sign-public.json',
            out=self.root/'out.json'))
        env = json.loads((self.root/'out.json').read_text())
        back = self.app.primitive(hybrid.HybridDecrypt).decrypt(
            base64.b64decode(env['enc']), w.CONTEXT_INFO)
        self.assertEqual(document, json.loads(back))
        reminders = {r["id"]: r for r in json.loads(back)["reminders"]}
        self.assertEqual(6, reminders["smile"]["per_day"])
        self.assertEqual("after waking", reminders["smile"]["slots"][0])
        self.assertEqual("2027-03-01", reminders["wing"]["window_end"])

    def test_encrypt_refuses_mismatched_signing_public_key(self):
        (self.root / 'in.json').write_bytes(b'{"v":1,"rev":1,"alarms":[]}')
        other = tink.new_keyset_handle(signature.signature_key_templates.ECDSA_P256)
        w.write_keyset(other.public_keyset_handle(), self.root / 'other-public.json')
        with self.assertRaises(tink.TinkError):
            w.cmd_encrypt(argparse.Namespace(input=self.root/'in.json', to=self.root/'app-public.json',
                sign=self.root/'sign-private.json', sign_public=self.root/'other-public.json', out=self.root/'out.json'))
        self.assertFalse((self.root / 'out.json').exists())

    def test_pair_accepts_public_config(self):
        w.cmd_pair(argparse.Namespace(url='https://example.org/alarms.json', verify=self.root/'sign-public.json', out=self.root/'pair.json'))
        config = json.loads((self.root/'pair.json').read_text())
        self.assertEqual('https://example.org/alarms.json', config['feedUrl'])
        self.assertTrue(all(k['keyData']['keyMaterialType'] == 'ASYMMETRIC_PUBLIC' for k in config['verifyKeyset']['key']))

    def test_pair_refuses_private_wrong_primitive_and_unsafe_url(self):
        for key in ['sign-private', 'app-public']:
            with self.assertRaises((ValueError, tink.TinkError)):
                w.cmd_pair(argparse.Namespace(url='https://example.org/f', verify=self.root/(key+'.json'), out=self.root/'pair.json'))
        for url in ['http://example.org/f', 'https:///bad', 'https://u:p@example.org/f', 'https://example.org/f#fragment']:
            with self.assertRaises(ValueError):
                w.cmd_pair(argparse.Namespace(url=url, verify=self.root/'sign-public.json', out=self.root/'pair.json'))


if __name__ == '__main__':
    unittest.main()
