"""Build the Android library and export registrations for independent port APKs."""
from __future__ import annotations

import base64
import importlib.util
import io
import json
import os
import re
import shutil
import subprocess
import tempfile
import zipfile
from dataclasses import dataclass
from pathlib import Path

from porter import paths

SOURCE = paths.REPO / 'mobile-library'
ICON = 'res/drawable-nodpi-v4/icon.png'
IDENTITY = 'assets/nx2a-library.json'
PLAY = 'org.nx2a.action.PLAY_PORT'
BRIDGE = 'org.nx2a.library.bridge.PortStatusProvider'


@dataclass(frozen=True)
class Tools:
    java: Path
    javac: Path
    build_tools: Path
    platform: Path

    @classmethod
    def find(cls, sdk: Path | None, java_home: Path | None) -> Tools:
        sdk = sdk or os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
        java_home = java_home or os.environ.get('JAVA_HOME')
        suffix = '.exe' if os.name == 'nt' else ''
        lookup = str(Path(java_home) / 'bin') if java_home else None
        java = shutil.which('java' + suffix, path=lookup)
        javac = shutil.which('javac' + suffix, path=lookup)
        if not sdk or not java or not javac:
            raise ValueError('Set ANDROID_HOME and JAVA_HOME to an Android SDK and a JDK (17 or later).')
        sdk = Path(sdk)
        jars = []
        for jar in (sdk / 'platforms').glob('android-*/android.jar'):
            api = jar.parent.name.removeprefix('android-')
            if api.isdecimal() and int(api) >= 35:
                jars.append((int(api), jar))
        builds = []
        for tool in (sdk / 'build-tools').glob('*/aapt2' + suffix):
            version = tool.parent.name.split('.')
            if all(part.isdecimal() for part in version) and all(
                (tool.parent / 'lib' / name).is_file() for name in ('apksigner.jar', 'd8.jar')
            ):
                builds.append((tuple(map(int, version)), tool.parent))
        if not jars or not builds:
            raise ValueError('Install Android SDK Platform 35 or later and Android SDK Build Tools.')
        return cls(Path(java), Path(javac), max(builds)[1], max(jars)[1])

    def aapt(self, *args):
        exe = 'aapt2.exe' if os.name == 'nt' else 'aapt2'
        return _command(self.build_tools / exe, *args)

    def verify(self, apk):
        return _command(self.java, '-jar', self.build_tools / 'lib/apksigner.jar',
                        'verify', '--print-certs', apk)

    def compile_dex(self, sources, work):
        classes, output = work / 'classes', work / 'dex'
        classes.mkdir(parents=True)
        output.mkdir()
        _command(self.javac, '-encoding', 'UTF-8', '-source', '8', '-target', '8',
                 '-classpath', self.platform, '-d', classes, *sources)
        _command(self.java, '-cp', self.build_tools / 'lib/d8.jar', 'com.android.tools.r8.D8',
                 '--min-api', '29', '--lib', self.platform, '--output', output,
                 *sorted(classes.rglob('*.class')))
        return (output / 'classes.dex').read_bytes()


def _command(*args):
    result = subprocess.run([str(arg) for arg in args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            encoding='utf-8', errors='replace', check=False, timeout=180)
    if result.returncode:
        raise ValueError(f'{Path(args[0]).name} failed with exit code {result.returncode}\n{result.stdout.strip()}')
    return result.stdout


def _signer():
    source = paths.DM / 'android/apk/apksign.py'
    spec = importlib.util.spec_from_file_location('nx2a_apksign', source)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _signing_key(key_file):
    if not key_file.exists():
        signer = _signer()
        key = signer.gen_key()
        cert = signer.cert(key)
        with tempfile.TemporaryDirectory(dir=key_file.parent) as working:
            candidate = Path(working) / key_file.name
            fd = os.open(candidate, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(fd, 'w', encoding='utf-8') as stream:
                json.dump({**{name: str(value) for name, value in key.items()}, 'cert': cert.hex()}, stream)
            try:
                if os.name == 'nt':
                    candidate.rename(key_file)
                else:
                    os.link(candidate, key_file)
            except FileExistsError:
                pass
    return json.loads(key_file.read_text(encoding='utf-8'))


def _sign(entries, key_file):
    key = _signing_key(key_file)
    cert = bytes.fromhex(key.pop('cert'))
    signer = _signer()
    zip_bytes, directory, end = signer.build_zip(entries)
    return signer.sign_v2(zip_bytes, directory, end, {name: int(value) for name, value in key.items()}, cert)


def compile_bridge(tools, work):
    sources = sorted((SOURCE / 'bridge').rglob('*.java')) + sorted((SOURCE / 'shared').rglob('*.java'))
    return tools.compile_dex(sources, work)


def build(tools, output):
    output = output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    library = output / 'NX2Apple-Game-Library.apk'
    bridge = output / 'library-status.dex'
    if not (SOURCE / 'AndroidManifest.xml').is_file():
        raise ValueError('Build the library from the nx2android source checkout.')
    with tempfile.TemporaryDirectory(dir=output) as working:
        work = Path(working)
        compiled, unsigned, java_src = work / 'resources.zip', work / 'unsigned.apk', work / 'java'
        java_src.mkdir()
        tools.aapt('compile', '--dir', SOURCE / 'res', '-o', compiled)
        tools.aapt('link', '-I', tools.platform, '--manifest', SOURCE / 'AndroidManifest.xml',
                   '--java', java_src, '-o', unsigned, compiled)
        launcher = tools.compile_dex(sorted((SOURCE / 'src').rglob('*.java')) + sorted(java_src.rglob('*.java')),
                                     work / 'launcher')
        callback = compile_bridge(tools, work / 'bridge')
        with zipfile.ZipFile(unsigned) as archive:
            entries = [(name, archive.read(name), 4) for name in archive.namelist() if not name.endswith('/')]
        entries.append(('classes.dex', launcher, 4))
        candidate, candidate_bridge = work / library.name, work / bridge.name
        candidate.write_bytes(_sign(entries, paths.user_dir() / 'library-signing-key.json'))
        tools.verify(candidate)
        candidate_bridge.write_bytes(callback)
        candidate.replace(library)
        candidate_bridge.replace(bridge)
    return library, bridge


def registration(manifest, identity, badging, cert_report, xml_tree):
    package = re.search(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging, re.M)
    signers = re.findall(r'(?m)^Signer #[0-9]+ certificate SHA-256 digest: ([A-Fa-f0-9]{64})$', cert_report)
    if not isinstance(manifest, dict) or not package or len(signers) != 1:
        raise ValueError('A game registration requires a valid data pack and a single-signer APK.')
    name, code, version = package.groups()
    if not all(value in xml_tree for value in (PLAY, BRIDGE, name + '.nx2a.status')):
        raise ValueError('The APK does not have the library status bridge. Build it with --library-status.')
    if name != manifest.get('package') or version != manifest.get('display'):
        raise ValueError('The APK package or version does not match the data pack.')
    if identity.get('schema') != 1 or any(
        identity.get(field) != manifest.get(field) for field in ('title_id', 'package', 'version', 'profile_h')
    ) or type(identity.get('shaders')) is not bool:
        raise ValueError('The data pack does not match the game profile and version in the signed APK.')
    record = {
        'schema': 1, 'title_id': manifest.get('title_id'), 'package': name,
        'game_version': manifest.get('version'), 'display': version, 'name': manifest.get('name'),
        'version_code': int(code), 'profile_sha256': manifest.get('profile_h'),
        'signer_sha256': signers[0].lower(), 'shaders': identity['shaders'],
    }
    for field, pattern in (
        ('title_id', r'[0-9A-F]{16}'), ('game_version', r'v[0-9]{1,10}'), ('profile_sha256', r'[0-9a-f]{64}'),
        ('package', r'[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+'),
        ('name', r'[^\x00-\x1f\x7f-\x9f]{1,128}'), ('display', r'[^\x00-\x1f\x7f-\x9f]{1,64}'),
    ):
        value = record[field]
        if not isinstance(value, str) or len(value) > 255 or re.fullmatch(pattern, value) is None:
            raise ValueError(f'Invalid {field} in the game build.')
    if not 0 < record['version_code'] <= 2100000000:
        raise ValueError('Invalid APK version code.')
    return record


def export(tools, data, apk, output):
    data = data.resolve()
    apk = apk.resolve() if apk else data.with_name(data.name.removesuffix('-data') + '.apk')
    output = output.resolve() if output else apk.with_suffix('.nx2a-game.json')
    marker = data / 'nx2a-data.json'
    if output in (marker, apk) or output.suffix.lower() != '.json':
        raise ValueError('Choose a separate registration JSON path.')
    manifest = json.loads(marker.read_text(encoding='utf-8'))
    cert_report = tools.verify(apk)
    with zipfile.ZipFile(apk) as archive:
        if IDENTITY not in archive.namelist() or archive.getinfo(IDENTITY).file_size > 4096:
            raise ValueError('The APK does not have a library registration identity. Build it with --library-status.')
        identity = json.loads(archive.read(IDENTITY))
        if not isinstance(identity, dict):
            raise ValueError('Invalid game identity in the APK.')
        record = registration(manifest, identity, tools.aapt('dump', 'badging', apk), cert_report,
                              tools.aapt('dump', 'xmltree', '--file', 'AndroidManifest.xml', apk))
        if record['shaders'] != (data / 'shaders.dmsv').is_file():
            raise ValueError('The game data does not match the APK shader configuration.')
        if ICON in archive.namelist() and archive.getinfo(ICON).file_size <= 2 * 1024 * 1024:
            if icon := registration_icon(archive.read(ICON)):
                record['icon_png'] = icon
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as working:
        candidate = Path(working) / output.name
        candidate.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        candidate.replace(output)
    return (output,)


def registration_icon(png):
    if len(png) > 72 * 1024:
        try:
            from PIL import Image
        except ImportError:
            return None
        with Image.open(io.BytesIO(png), formats=['PNG']) as image:
            if max(image.size) > 1024:
                return None
            image = image.convert('RGBA')
            image.thumbnail((96, 96), Image.Resampling.LANCZOS)
            contents = io.BytesIO()
            image.save(contents, format='PNG')
            png = contents.getvalue()
    return base64.b64encode(png).decode('ascii')


def run(args):
    tools = Tools.find(args.sdk, args.java_home)
    if args.library_action == 'build':
        return build(tools, args.out)
    return export(tools, args.data, args.apk, args.out)
