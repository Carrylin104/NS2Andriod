import hashlib
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch

from porter import mobile_library as library
from porter import runtime_shell


class RegistrationTests(unittest.TestCase):
    def setUp(self):
        self.manifest = {
            'title_id': '0100000000000000', 'name': 'Fixture', 'display': '1.0',
            'package': 'org.test.fixture', 'version': 'v0', 'profile_h': 'a' * 64,
        }
        self.identity = {
            **{key: self.manifest[key] for key in ('title_id', 'package', 'version', 'profile_h')},
            'schema': 1, 'shaders': True,
        }
        self.badging = "package: name='org.test.fixture' versionCode='1' versionName='1.0'"
        self.signer = 'Signer #1 certificate SHA-256 digest: ' + 'B' * 64
        self.xml = f'{library.PLAY}\n{library.BRIDGE}\norg.test.fixture.nx2a.status'

    def register(self, **changes):
        args = dict(manifest=self.manifest, identity=self.identity, badging=self.badging,
                    cert_report=self.signer, xml_tree=self.xml)
        return library.registration(**(args | changes))

    def test_record_keeps_game_and_signer_identity(self):
        record = self.register()
        self.assertEqual(record['title_id'], self.manifest['title_id'])
        self.assertEqual(record['game_version'], 'v0')
        self.assertEqual(record['version_code'], 1)
        self.assertEqual(record['signer_sha256'], 'b' * 64)
        self.assertTrue(record['shaders'])

    def test_pack_with_same_display_but_different_profile_or_update_is_rejected(self):
        for field, other in [('profile_h', 'c' * 64), ('version', 'v65536'), ('title_id', '0100000000010000')]:
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, 'game profile and version'):
                self.register(manifest={**self.manifest, field: other})

    def test_apk_without_status_provider_or_with_different_package_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'status bridge'):
            self.register(xml_tree=self.xml.replace(library.BRIDGE, ''))
        with self.assertRaisesRegex(ValueError, 'package or version'):
            self.register(badging=self.badging.replace("versionName='1.0'", "versionName='2.0'"))

    def test_multiple_signers_are_rejected(self):
        with self.assertRaisesRegex(ValueError, 'single-signer'):
            self.register(cert_report=self.signer + '\n' + self.signer.replace('#1', '#2'))

    def test_export_keeps_declared_native_bc_requirement(self):
        from porter.upstream import android_profile

        cert = b'synthetic port certificate'
        tools = Mock()
        tools.verify.return_value = f'Signer #1 certificate SHA-256 digest: {hashlib.sha256(cert).hexdigest()}'
        tools.aapt.side_effect = lambda _, command, *args: self.badging if command == 'badging' else self.xml
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            data = root / 'data'
            mods = data / 'mods'
            mods.mkdir(parents=True)
            (mods / 'main.patched.bin').write_bytes(b'synthetic main')
            (mods / 'main.cuts.tsv').write_text('# BUILD_ID ' + 'a' * 32, encoding='utf-8')
            (mods / 'build_src.sha256').write_text('synthetic rewrite', encoding='utf-8')
            (data / 'shaders.dmsv').write_bytes(b'DMSV\x02\x00\x00\x00')
            (data / 'env.txt').write_text('', encoding='utf-8')
            key = root / 'signer.json'
            key.write_text(json.dumps({'cert': cert.hex()}), encoding='utf-8')
            apk = root / 'fixture.apk'
            native = b'\x7fELF\x02\x01' + bytes(12) + b'\xb7\x00'
            with zipfile.ZipFile(apk, 'w') as archive:
                archive.writestr(library.IDENTITY, json.dumps(self.identity))
                archive.writestr(runtime_shell.NATIVE, native)
            with patch.object(runtime_shell.paths, 'signing_key', return_value=key), \
                    patch.object(android_profile.game, 'find_dir', return_value=root):
                manifest = data / 'nx2a-data.json'
                for declared, expected in (([], ['vulkan']), (['bcn'], ['vulkan', 'bcn'])):
                    with self.subTest(declared=declared):
                        manifest.write_text(json.dumps({**self.manifest, 'requires': declared}), encoding='utf-8')
                        entry, package, *_ = runtime_shell.prepare(tools, apk, data, 0)
                        self.assertEqual(entry['gpu_features'], expected)
                        self.assertEqual(json.loads(package)['gpu_features'], expected)
                manifest.write_text(json.dumps({**self.manifest, 'requires': ['unknown']}), encoding='utf-8')
                with self.assertRaisesRegex(ValueError, 'Unsupported GPU requirements'):
                    runtime_shell.prepare(tools, apk, data, 0)
