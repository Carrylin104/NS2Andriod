import json
import shlex
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

from porter import autoport, mobile_library, pc_library, runtime_shell
from porter.adb import AdbError


TITLE = '0100000000010000'
UPDATE = '0100000000010800'
DLC = '0100000000011001'
JOB = '/device/0123456789abcdef0123456789abcdef'


def package(title):
    """Minimal PFS0 index carrying a title ticket, with no commercial game data."""
    name = (title + '0' * 16 + '.tik\0').encode('ascii') if title else b'fixture.nca\0'
    return (struct.pack('<4sIII', b'PFS0', 1, len(name), 0)
            + struct.pack('<QQII', 0, 0, 0, 0) + name)


class Phone:
    def __init__(self):
        self.files = {}
        self.pulls = []
        self.pushes = []
        self.disconnect = None

    def read_text(self, path):
        return self.files.get(path, b'').decode('utf-8')

    def shell(self, command, **kwargs):
        parts = shlex.split(command)
        if parts[0] == 'printf':
            self.files[parts[-1]] = parts[2].encode('utf-8')
        elif parts[:2] == ['rm', '-f']:
            for path in parts[2:]:
                self.files.pop(path, None)
        elif parts[:2] == ['mv', '-f']:
            self.files[parts[3]] = self.files.pop(parts[2])
        elif parts[0] == 'stat':
            path = parts[3]
            return str(len(self.files[path])) if path in self.files else ''
        else:
            raise AssertionError(command)
        return ''

    def run(self, command, *args, **kwargs):
        if command == 'pull':
            remote, local = args
            self.pulls.append(remote)
            local.write_bytes(self.files[remote])
        elif command == 'push':
            _, local, remote = args
            self.files[remote] = local.read_bytes()
        else:
            raise AssertionError(command)

    def push_file(self, local, remote, *, progress, reserve):
        self.pushes.append(remote)
        if remote == self.disconnect:
            self.disconnect = None
            raise AdbError('USB disconnected')
        self.files[remote] = local.read_bytes()
        progress(len(self.files[remote]), len(self.files[remote]), '')


def export_fixture(tools, bridge, source, output, *, module_key=None):
    output.mkdir()
    for name in autoport.FILES:
        (output / name).write_bytes(name.encode('ascii'))


class AutoPort(unittest.TestCase):
    def test_catalog_reports_profile_bc_requirements(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for title, requires_bc in ((TITLE, False), ('01007EF00011E000', True)):
                with self.subTest(title=title):
                    base = root / f'Fixture [{title}][v0].nsp'
                    base.write_bytes(package(title))
                    game = pc_library.Game(int(title, 16), [base], [], [], [])
                    self.assertIs(game.describe()['requires_bc'], requires_bc)

    def test_preview_exports_its_public_certificate_and_signs_with_the_computer_key(self):
        with tempfile.TemporaryDirectory() as tmp, patch('builtins.print') as log:
            home = Path(tmp)
            certificate = home / 'computer.cer'
            with patch.object(autoport.paths, 'user_dir', return_value=home):
                autoport.pair(certificate)
                autoport.pair(certificate)
                entry = {'title_id': TITLE, 'game_version': 1}
                library = ('unused', b'fixture host', 0)
                with patch.object(runtime_shell, 'prepare', return_value=(entry, b'{}', {}, library, {})):
                    runtime_shell.export_game(None, home, None, None, module_key=home / autoport.COMPUTER_KEY)
            self.assertFalse((home / 'runtime-shell-signing-key.json').exists())
            key = json.loads((home / autoport.COMPUTER_KEY).read_text(encoding='utf-8'))
            self.assertEqual(certificate.read_bytes(), bytes.fromhex(key.pop('cert')))
            fingerprint = autoport.certificate_fingerprint(certificate.read_bytes())
            log.assert_any_call(f'SHA-256: {fingerprint}')
            with zipfile.ZipFile(home / 'host.nx2amodule') as archive:
                signature = mobile_library._signer().rsa_sign({name: int(value) for name, value in key.items()},
                                                               archive.read('module.json'))
                self.assertEqual(archive.read('module.sig'), signature)
                self.assertEqual(archive.namelist(), ['module.json', 'module.sig', 'libdmhost.so'])

    def test_preview_waits_for_the_same_computer(self):
        phone = Phone()
        fingerprint = autoport.certificate_fingerprint(b'example certificate')
        with self.assertRaisesRegex(AdbError, 'Pair this computer'):
            autoport.check_pairing(phone, '/device', fingerprint)
        phone.files['/device/paired-pc.txt'] = b'different fingerprint\n'
        with self.assertRaisesRegex(AdbError, 'different certificate'):
            autoport.check_pairing(phone, '/device', fingerprint)
        phone.files['/device/paired-pc.txt'] = (fingerprint + '\n').encode('ascii')
        autoport.check_pairing(phone, '/device', fingerprint)

    def test_catalog_matches_an_untagged_base_to_its_update(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base = root / 'Converted base.nsp'
            base.write_bytes(package(None))
            (root / 'Update [v65536].nsp').write_bytes(package(UPDATE))
            (root / 'Truncated.nsp').write_bytes(package(TITLE)[:-2])
            games, skipped = pc_library.scan(root)
            self.assertEqual(games[int(TITLE, 16)].base, base)
            self.assertEqual(skipped, [{'name': 'Truncated.nsp', 'support': 'unreadable'}])

    def test_version_one_and_invalid_version_two(self):
        old = autoport.request(json.dumps({'version': 1, 'extension': 'nsp', 'size': 42}))
        self.assertEqual(old.inputs[0].remote, 'input.nsp')
        for invalid in ('../other', TITLE + '/a', UPDATE, '0400000000010000'):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                autoport.request(json.dumps({'version': 2, 'source': 'pc', 'title_id': invalid}))
        with self.assertRaises(ValueError):
            autoport.request(json.dumps({'version': 2, 'source': 'phone', 'inputs': [
                {'extension': 'nsp', 'size': autoport.LIMIT}, {'extension': 'nsp', 'size': 1},
            ]}))

    def test_phone_set_survives_a_disconnect_during_return(self):
        phone = Phone()
        files = {TITLE: package(TITLE), UPDATE: package(UPDATE), DLC: package(DLC)}
        task = autoport.request(json.dumps({'version': 2, 'source': 'phone', 'base_first': True, 'inputs': [
            {'name': f'../[{title}][v{65536 if i else 0}].nsp', 'extension': 'nsp', 'size': len(data)}
            for i, (title, data) in enumerate(files.items())
        ]}))
        for entry, data in zip(task.inputs, files.values()):
            self.assertNotIn('/', entry.name)
            phone.files[f'{JOB}/{entry.remote}'] = data
        phone.disconnect = f'{JOB}/game.nx2agame.partial'
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(autoport.toolchain, 'keys_check', return_value=(True, [], '')), \
                patch.object(autoport, 'export', side_effect=export_fixture) as export:
            work = Path(tmp)
            with self.assertRaisesRegex(AdbError, 'USB disconnected'):
                autoport.process(phone, JOB, work, None, None, {}, task, ())
            self.assertEqual(phone.read_text(f'{JOB}/status'), 'sending')
            self.assertTrue(autoport.process(phone, JOB, work, None, None, {}, task, ()))
            self.assertEqual(export.call_count, 1)
        self.assertEqual(phone.read_text(f'{JOB}/status'), 'ready')
        self.assertEqual(len(phone.pulls), 3)
        self.assertEqual(phone.pushes.count(f'{JOB}/host.nx2amodule.partial'), 1)
        self.assertEqual(phone.pushes.count(f'{JOB}/game.nx2agame.partial'), 2)
        for name in autoport.FILES:
            self.assertEqual(phone.files[f'{JOB}/{name}'], name.encode('ascii'))
        for entry in task.inputs:
            self.assertNotIn(f'{JOB}/{entry.remote}', phone.files)

    def test_phone_wizard_rejects_a_base_selected_as_an_addon(self):
        phone = Phone()
        files = [package(UPDATE), package(TITLE)]
        task = autoport.request(json.dumps({'version': 2, 'source': 'phone', 'base_first': True, 'inputs': [
            {'extension': 'nsp', 'size': len(data)} for data in files
        ]}))
        for entry, data in zip(task.inputs, files):
            phone.files[f'{JOB}/{entry.remote}'] = data
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(autoport.toolchain, 'keys_check', return_value=(True, [], '')), \
                patch.object(autoport, 'export') as export:
            self.assertTrue(autoport.process(phone, JOB, Path(tmp), None, None, {}, task, ()))
            self.assertEqual(phone.read_text(f'{JOB}/status'), 'selection_mismatch')
            export.assert_not_called()

    def test_legacy_job_waits_for_keys_without_removing_input(self):
        phone = Phone()
        data = package(TITLE)
        remote = f'{JOB}/input.nsp'
        phone.files[remote] = data
        task = autoport.request(json.dumps({'version': 1, 'extension': 'nsp', 'size': len(data)}))
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(autoport.toolchain, 'keys_check', side_effect=[(False, [], ''), (True, [], '')]), \
                patch.object(autoport, 'export', side_effect=export_fixture):
            work = Path(tmp)
            self.assertFalse(autoport.process(phone, JOB, work, None, None, {}, task, ()))
            self.assertEqual(phone.read_text(f'{JOB}/status'), 'missing_keys')
            self.assertEqual(phone.files[remote], data)
            self.assertTrue(autoport.process(phone, JOB, work, None, None, {}, task, ()))
        self.assertEqual(phone.read_text(f'{JOB}/status'), 'ready')
        self.assertEqual(phone.pulls, [remote])
        self.assertNotIn(remote, phone.files)

    def test_retry_keeps_export_after_phone_storage_error(self):
        phone = Phone()
        data = package(TITLE)
        phone.files[f'{JOB}/input.nsp'] = data
        task = autoport.request(json.dumps({'version': 1, 'extension': 'nsp', 'size': len(data)}))
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(autoport.toolchain, 'keys_check', return_value=(True, [], '')), \
                patch.object(autoport, 'export', side_effect=export_fixture) as export:
            work = Path(tmp)
            with patch.object(phone, 'push_file', side_effect=OSError(28, 'No phone space')):
                self.assertFalse(autoport.process(phone, JOB, work, None, None, {}, task, ()))
            self.assertEqual(phone.read_text(f'{JOB}/status'), 'send_blocked')
            self.assertEqual(json.loads(phone.read_text(f'{JOB}/progress.json'))['failed_stage'], 'sending')
            self.assertTrue((work / 'export/complete').is_file())
            self.assertTrue(autoport.process(phone, JOB, work, None, None, {}, task, ()))
            self.assertEqual(export.call_count, 1)
        self.assertEqual(phone.read_text(f'{JOB}/status'), 'ready')

    def test_phone_set_rejects_mixed_games(self):
        phone = Phone()
        data = [package(TITLE), package('01007EF00011E000')]
        task = autoport.request(json.dumps({'version': 2, 'source': 'phone', 'inputs': [
            {'extension': 'nsp', 'size': len(item)} for item in data
        ]}))
        for entry, contents in zip(task.inputs, data):
            phone.files[f'{JOB}/{entry.remote}'] = contents
        with tempfile.TemporaryDirectory() as tmp, \
                patch.object(autoport.toolchain, 'keys_check', return_value=(True, [], '')), \
                patch.object(autoport, 'export') as export:
            self.assertTrue(autoport.process(phone, JOB, Path(tmp), None, None, {}, task, ()))
            export.assert_not_called()
        self.assertEqual(phone.read_text(f'{JOB}/status'), 'bad_package')
        self.assertFalse(phone.pushes)

    def test_pc_catalog_grouping_and_job_use_local_originals(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            library, work = root / 'library', root / 'work'
            library.mkdir()
            work.mkdir()
            mod = library / 'atmosphere' / 'contents' / TITLE / 'romfs'
            mod.mkdir(parents=True)
            sources = (
                library / 'Base.nsp',
                library / 'Update [v65536].nsp',
                library / 'DLC.nsp',
            )
            for path, title in zip(sources, (TITLE, UPDATE, DLC)):
                path.write_bytes(package(title))
            (library / 'Skipped.nup').touch()
            (library / 'Broken.nsp').write_bytes(b'broken')
            phone = Phone()
            autoport.publish_catalog(phone, '/device', 'a' * 32, library, None)
            report = json.loads(phone.read_text('/device/catalog.json'))
            self.assertEqual(report['request'], 'a' * 32)
            self.assertEqual(report['state'], 'ready')
            self.assertEqual(len(report['games']), 1)
            game = report['games'][0]
            self.assertEqual((game['id'], game['base'], game['updates'], game['dlc'], game['mods']),
                             (TITLE, True, 1, 1, 1))
            self.assertEqual({item['support'] for item in report['skipped']}, {'unsupported_format', 'unreadable'})
            task = autoport.request(json.dumps({'version': 2, 'source': 'pc', 'title_id': TITLE}))
            games, _ = pc_library.scan(library)
            packages = games[task.title].packages()
            self.assertEqual(set(packages), set(sources))
            with patch.object(autoport.toolchain, 'keys_check', return_value=(True, [], '')), \
                    patch.object(autoport, 'export', side_effect=export_fixture):
                self.assertTrue(autoport.process(phone, JOB, work, None, None, {}, task, packages))
            self.assertEqual(phone.read_text(f'{JOB}/status'), 'ready')
            self.assertFalse(phone.pulls)
            for path, title in zip(sources, (TITLE, UPDATE, DLC)):
                self.assertEqual(path.read_bytes(), package(title))
