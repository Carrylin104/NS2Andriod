import unittest

from porter import mobile_library as library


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
