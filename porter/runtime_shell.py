"""Package approved port hosts into one Android APK and export their data-only archives."""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import tempfile
import zipfile
from pathlib import Path
from xml.etree import ElementTree as ET

from porter import mobile_library as mobile, paths, toolchain

SOURCE = paths.REPO / 'mobile-library' / 'shell'
ANDROID = 'http://schemas.android.com/apk/res/android'
PREVIEW_PACKAGE = 'org.nx2a.shell.preview'
PREVIEW_APK = 'NS2Andriod-Preview.apk'
PREVIEW_VERSION = '0.18.0-preview.2'
PREVIEW_VERSION_CODE = 59
PREVIEW_ASSETS = ('Manrope.ttf', 'Manrope-OFL.txt', 'Swap2-Native-LICENSE.txt')
PREVIEW_MEDIA = frozenset({
    'drawable-nodpi/ns2_icon_foreground.png', 'drawable-nodpi/ns2_mark.png',
    'raw/s2_boot.wav', 'raw/s2_confirm.wav', 'raw/s2_focus.wav', 'raw/s2_panel_open.wav',
})
ABI = {'schema_version': 1, 'target': 'android-arm64', 'host_abi_version': 1,
       'shader_abi_version': 2, 'module_format': 'nx2a-patched-v1'}
NATIVE = 'lib/arm64-v8a/libdmhost.so'
DRIVER_HOOKS = ('libadrenotools.so', 'libhook_impl.so', 'libmain_hook.so',
                'libfile_redirect_hook.so', 'libgsl_alloc_hook.so')
EXTERNAL_KEYS = {
    'DM_SHARED_FONT_EXT': 'nintendo_ext.ttf', 'DM_SHARED_FONT': 'standard.ttf',
    'DM_AOC_DIR': 'aoc', 'DM_SYSDATA': 'sysdata', 'DM_FPS_LOCKS': 'fpslock.tsv',
}
PORT_TREES = {'RomFS', 'mods', 'aoc', 'sysdata'}
PORT_FILES = {'settings.txt', 'shaders.dmsv', 'nintendo_ext.ttf', 'standard.ttf', 'fpslock.tsv'}
BLOCKED_KEYS = frozenset({
    'DM_ROOT', 'DM_SAVE', 'DM_TEMP', 'DM_ROMFS', 'DM_VK_SHADERS',
    'DM_VK_DRIVER', 'DM_CTL', 'DM_VK_SHOT_DIR',
})
MAX_FILES = 50_000
MAX_BYTES = 64 * 2**30
CONFIG = ('mcc|mnc|locale|touchscreen|keyboard|keyboardHidden|navigation|orientation|'
          'screenLayout|uiMode|screenSize|smallestScreenSize|density|layoutDirection|colorMode|'
          'fontWeightAdjustment|fontScale')


def sha256(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def encoded(obj):
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')


def artifacts_digest(rows):
    digest = hashlib.sha256()
    for row in rows:
        digest.update(f'{row["path"]}\n{row["size"]}\n{row["sha256"]}\n'.encode('utf-8'))
    return digest.hexdigest()


def archive_matches(path, identity):
    rows = json.loads(identity)['artifacts']
    try:
        with zipfile.ZipFile(path) as archive:
            if archive.namelist() != ['game.json', *(row['path'] for row in rows)] or archive.read('game.json') != identity:
                return False
            for row in rows:
                if archive.getinfo(row['path']).file_size != row['size']:
                    return False
                with archive.open(row['path']) as source:
                    if hashlib.file_digest(source, 'sha256').hexdigest() != row['sha256']:
                        return False
        return True
    except (OSError, zipfile.BadZipFile, ValueError, KeyError):
        return False


def safe_relative(path):
    return (0 < len(path.encode('utf-8')) <= 1024
            and not re.search(r'[\\:\x00-\x1f\x7f]', path)
            and all(part not in ('', '.', '..') and len(part.encode('utf-8')) <= 255 for part in path.split('/')))


def portable_env(data):
    lines = []
    for line in (data / 'env.txt').read_text(encoding='utf-8').splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        key, sep, value = line.partition('=')
        if not sep or not re.fullmatch(r'DM_[A-Z0-9_]+', key):
            raise ValueError('Unexpected entry in the port environment file.')
        if key in EXTERNAL_KEYS:
            expected = EXTERNAL_KEYS[key]
            if not value.endswith('/files/' + expected) or not (data / expected).exists():
                raise ValueError(f'{key} points outside its packaged asset.')
        elif key in BLOCKED_KEYS or value.startswith(('/', '\\')) or re.match(r'^[A-Za-z]:', value):
            raise ValueError(f'{key} overrides a path owned by the runtime shell.')
        else:
            lines.append(line)
    return ('\n'.join(lines) + '\n').encode('utf-8')


def _modules(data):
    result = {}
    for binary in sorted((data / 'mods').glob('*.patched.bin')):
        mod = binary.name.removesuffix('.patched.bin')
        receipt = data / 'mods' / (mod + '.cuts.tsv')
        match = re.search(r'^# BUILD_ID\s+([0-9a-fA-F]{32,64})$', receipt.read_text(encoding='utf-8'), re.M)
        if not match:
            raise ValueError(f'No module Build ID for {mod}.')
        result[mod] = match[1].lower()
    if 'main' not in result:
        raise ValueError('The pack does not contain a rewritten main module.')
    return result


def _cheat_data_range(data):
    fixups = data / 'mods' / 'main.fixups.tsv'
    if not fixups.is_file():
        return [0, 0]
    values = {key: int(value, 16) for key, value in re.findall(
        r'^# (DATA_OFF|KEY_PAGE_OFF|TEXT_END|IMAGE_SIZE|PATCH_OFF)\s+(-?0x[0-9a-fA-F]+)$',
        fixups.read_text(encoding='utf-8'), re.M)}
    if not {'DATA_OFF', 'KEY_PAGE_OFF', 'TEXT_END', 'PATCH_OFF'} <= values.keys():
        return [0, 0]
    lower = max(values['DATA_OFF'], (values['TEXT_END'] + 0x3FFF) & ~0x3FFF)
    upper = values['KEY_PAGE_OFF']
    if values['PATCH_OFF'] > 0:
        upper = min(upper, values['PATCH_OFF'] & ~0x3FFF)
    if values.get('IMAGE_SIZE', 0) > 0:
        upper = min(upper, values['IMAGE_SIZE'])
    return [lower, upper] if 0 < lower < upper else [0, 0]


def prepare(tools, apk, data, slot):
    from porter.upstream import android_profile

    manifest = json.loads((data / 'nx2a-data.json').read_text(encoding='utf-8'))
    requirements = manifest.get('requires', [])
    if requirements not in ([], ['bcn']):
        raise ValueError(f'Unsupported GPU requirements: {requirements!r}.')
    signer = tools.verify(apk)
    with zipfile.ZipFile(apk) as archive:
        if mobile.IDENTITY not in archive.namelist():
            raise ValueError('Build the source port with the game library bridge before using it in the shell.')
        identity = json.loads(archive.read(mobile.IDENTITY))
        reg = mobile.registration(manifest, identity, tools.aapt('dump', 'badging', apk), signer,
                                  tools.aapt('dump', 'xmltree', '--file', 'AndroidManifest.xml', apk))
        local_cert = json.loads(paths.signing_key().read_text(encoding='utf-8'))['cert']
        if reg['signer_sha256'] != hashlib.sha256(bytes.fromhex(local_cert)).hexdigest():
            raise ValueError('The source APK is not signed by this workstation’s port signing key.')
        libs = {name for name in archive.namelist() if name.startswith('lib/') and not name.endswith('/')}
        if libs != {NATIVE}:
            raise ValueError('The runtime shell accepts ports with the single built-in ARM64 host.')
        native = archive.read(NATIVE)
        if native[:6] != b'\x7fELF\x02\x01' or native[18:20] != b'\xb7\x00':
            raise ValueError('The game host must be a little-endian AArch64 ELF.')
        font = {key: archive.read(key) for key in archive.namelist()
                if key.startswith('assets/font/') and not key.endswith('/')}
        prefix = f'assets/runtime/{reg["title_id"]}/'
        themes = {prefix + key.removeprefix('assets/'): archive.read(key) for key in archive.namelist()
                  if key.startswith('assets/overlay/') and not key.endswith('/')}
        if mobile.ICON in archive.namelist() and archive.getinfo(mobile.ICON).file_size <= 2 * 1024 * 1024:
            themes[prefix + 'cover.png'] = archive.read(mobile.ICON)
    profile_dir = android_profile.game.find_dir(reg['title_id'])
    overlay = android_profile.load(reg['title_id']) if (profile_dir / 'android.tsv').is_file() else None
    themes[prefix + 'overlay/editor.json'] = encoded(
        overlay.overlay_table() if overlay else android_profile.default_layout())
    if identity['shaders']:
        with (data / 'shaders.dmsv').open('rb') as stream:
            if stream.read(8) != b'DMSV\x02\x00\x00\x00':
                raise ValueError('This runtime shell accepts Vulkan shader bundle ABI 2.')
    env = portable_env(data)
    files = {'env.txt': env}
    for file in sorted(data.rglob('*')):
        relative = file.relative_to(data).as_posix()
        if file.is_symlink():
            raise ValueError(f'Symbolic link in the data pack: {relative}')
        if not file.is_file() or relative in ('env.txt', 'nx2a-data.json'):
            continue
        if not safe_relative(relative):
            raise ValueError(f'Unsupported artifact path: {relative}')
        top, _, child = relative.partition('/')
        if (top not in PORT_TREES if child else top not in PORT_FILES):
            raise ValueError(f'Unexpected file in the runtime data pack: {relative}')
        files[relative] = file
    descriptors = []
    for name, item in files.items():
        size, digest = ((len(item), hashlib.sha256(item).hexdigest()) if isinstance(item, bytes)
                        else (item.stat().st_size, sha256(item)))
        descriptors.append({'path': name, 'size': size, 'sha256': digest})
    total = sum(entry['size'] for entry in descriptors)
    if len(descriptors) > MAX_FILES or total > MAX_BYTES:
        raise ValueError('The game exceeds this shell’s import limits.')
    lib_name = f'nxprofile{slot}'
    profile = {
        **ABI, 'title_id': reg['title_id'], 'name': reg['name'], 'game_version': reg['game_version'],
        'display': reg['display'], 'profile_digest': reg['profile_sha256'],
        'host_sha256': hashlib.sha256(native).hexdigest(), 'source_apk_sha256': sha256(apk),
        'rewriter_digest': sha256(data / 'mods' / 'build_src.sha256'),
        'module_build_ids': _modules(data),
        'gpu_features': (['vulkan'] if identity['shaders'] else []) + requirements,
    }
    package = encoded({**profile, 'bytes': total, 'artifacts': descriptors})
    entry = {**profile, 'activity': f'Port{slot}', 'manifest_sha256': hashlib.sha256(package).hexdigest(),
             'artifacts_sha256': artifacts_digest(descriptors), 'data_bytes': total, 'cheat_data_range': _cheat_data_range(data)}
    if identity['shaders'] and identity.get('fps_counter_options') is True:
        entry['fps_counter_options'] = True
    return entry, package, files, (f'lib/arm64-v8a/lib{lib_name}.so', native, 16384), {**font, **themes}


def _generate_manifest(entries, output, sources, test, preview=False):
    ET.register_namespace('android', ANDROID)
    manifest = ET.parse(SOURCE / 'AndroidManifest.xml')
    app = manifest.getroot().find('application')
    def attrs(**values):
        return {f'{{{ANDROID}}}{key}': value for key, value in values.items()}

    if preview:
        manifest.getroot().set('package', PREVIEW_PACKAGE)
        manifest.getroot().attrib.update(attrs(versionName=PREVIEW_VERSION, versionCode=str(PREVIEW_VERSION_CODE)))
        app.attrib.update(attrs(label='NS2Andriod Preview'))
    elif test:
        manifest.getroot().set('package', 'org.nx2a.shell.test')
        app.attrib.update(attrs(debuggable='true'))
        ET.SubElement(app, 'provider', attrs(
            name='org.nx2a.shell.ScanFixtureProvider', authorities='org.nx2a.shell.test.scan', exported='false',
        ))
        ET.SubElement(manifest.getroot(), 'instrumentation', attrs(
            name='org.nx2a.shell.ShellSmoke', targetPackage='org.nx2a.shell.test',
        ))
    game_affinity = manifest.getroot().get('package') + '.game'
    for index, entry in enumerate(entries):
        activity = ET.SubElement(app, 'activity', attrs(
            name='org.nx2a.shell.' + entry['activity'], process=':game', exported='false',
            configChanges=CONFIG, screenOrientation='sensorLandscape',
            taskAffinity=game_affinity, autoRemoveFromRecents='true', theme='@style/GameTheme',
        ))
        ET.SubElement(activity, 'meta-data', attrs(name='android.app.lib_name', value=f'nxprofile{index}'))
        path = sources / (entry['activity'] + '.java')
        path.write_text(f'package org.nx2a.shell;\npublic final class {entry["activity"]} extends GameActivity {{}}\n',
                        encoding='utf-8')
    hot = ET.SubElement(app, 'activity', attrs(
        name='org.nx2a.shell.HotPort', process=':game', exported='false',
        configChanges=CONFIG, screenOrientation='sensorLandscape',
        taskAffinity=game_affinity, autoRemoveFromRecents='true', theme='@style/GameTheme',
    ))
    ET.SubElement(hot, 'meta-data', attrs(name='android.app.lib_name', value='nx2ahot'))
    manifest.write(output, encoding='utf-8', xml_declaration=True)


def _hot_loader(work):
    ndk = os.environ.get('ANDROID_NDK_HOME') or toolchain.find_ndk()[0]
    if not ndk:
        raise ValueError('Set ANDROID_NDK_HOME to the NDK used to build the game host.')
    clang = next(Path(ndk).glob('toolchains/llvm/prebuilt/*/bin/clang' + ('.exe' if os.name == 'nt' else '')), None)
    if clang is None:
        raise ValueError('Could not find the Android NDK clang.')
    target = work / 'libnx2ahot.so'
    mobile._command(clang, '--target=aarch64-linux-android31', '-shared', '-fPIC',
                    '-Wl,-z,max-page-size=16384', '-Wl,--no-undefined',
                    SOURCE / 'native' / 'hot_loader.c', SOURCE / 'native' / 'gpu_probe.c',
                    '-ldl', '-landroid', '-llog', '-o', target)
    return target.read_bytes()


def _module(work, entry, native, assets, key_file):
    key = json.loads(key_file.read_text(encoding='utf-8'))
    assets = {name.split('/', 3)[-1]: data for name, data in assets.items()
              if name.startswith(f'assets/runtime/{entry["title_id"]}/')}
    assets['libdmhost.so'] = native
    manifest = encoded({
        **entry, 'activity': 'HotPort', 'hot_module_version': 1,
        'module_files': [{'path': name, 'size': len(data), 'sha256': hashlib.sha256(data).hexdigest()}
                         for name, data in sorted(assets.items())],
    })
    signature = mobile._signer().rsa_sign({name: int(value) for name, value in key.items() if name != 'cert'}, manifest)
    module = work / f'{entry["title_id"]}-{entry["game_version"]}.nx2amodule'
    with zipfile.ZipFile(module, 'w', compression=zipfile.ZIP_STORED) as archive:
        archive.writestr('module.json', manifest)
        archive.writestr('module.sig', signature)
        for name in sorted(assets):
            archive.writestr(name, assets[name])
    return module


def _write_game(path, identity, files):
    with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_STORED, allowZip64=True) as archive:
        archive.writestr('game.json', identity)
        for name, source in files.items():
            if isinstance(source, bytes):
                archive.writestr(name, source)
            else:
                archive.write(source, name)


def export_game(tools, output, apk, data, *, module_key=None):
    """Export a port signed by the paired computer, or by the shell for pre-preview builds."""
    key = module_key if module_key is not None else paths.user_dir() / 'runtime-shell-signing-key.json'
    if not key.is_file():
        raise ValueError('The NS2Andriod game module signing key is missing.')
    entry, identity, files, library, assets = prepare(tools, apk, data, 0)
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output) as scratch:
        tmp = Path(scratch)
        module = _module(tmp, entry, library[1], assets, key)
        pack = tmp / 'game.nx2agame'
        _write_game(pack, identity, files)
        module.replace(output / 'host.nx2amodule')
        pack.replace(output / pack.name)


def _preview_resources(work):
    source = SOURCE / 'res'
    destination = work / 'preview-res'
    for file in sorted(source.rglob('*')):
        path = file.relative_to(source)
        if file.is_file() and (file.suffix == '.xml' or path.as_posix() in PREVIEW_MEDIA):
            target = destination / path
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(file, target)
    return destination


def _verify_preview(tools, apk):
    badging = tools.aapt('dump', 'badging', apk)
    if (f"package: name='{PREVIEW_PACKAGE}'" not in badging
            or f"versionCode='{PREVIEW_VERSION_CODE}' versionName='{PREVIEW_VERSION}'" not in badging
            or "launchable-activity: name='org.nx2a.shell.ShellActivity'" not in badging
            or 'application-debuggable' in badging):
        raise ValueError('The preview APK has an unexpected Android manifest.')
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        assets = {name for name in names if name.startswith(('lib/', 'assets/'))}
        expected = {'lib/arm64-v8a/libnx2ahot.so', 'assets/runtime.json', 'assets/nx2apple-license.txt',
                    *(f'assets/{name}' for name in PREVIEW_ASSETS)}
        if (assets != expected or any(Path(name).name.startswith('guide_') for name in names)
                or json.loads(archive.read('assets/runtime.json')) != {**ABI, 'games': []}):
            raise ValueError('The preview APK contains unexpected assets or bundled game profiles.')


def build(tools, output, ports, test=False, driver_hooks=None, *, preview=False, signing_key=None):
    if preview:
        if ports or test or driver_hooks is not None:
            raise ValueError('The preview does not accept source ports, test fixtures or driver hooks.')
        if signing_key is not None:
            signing_key = signing_key.resolve()
            if signing_key.is_relative_to(paths.REPO) or not signing_key.is_file():
                raise ValueError('Choose an existing preview signing key file outside the source checkout.')
    elif signing_key is not None:
        raise ValueError('An explicit signing key can only be used for the preview.')
    elif not 1 <= len(ports) <= 16:
        raise ValueError('Choose between 1 and 16 source ports.')
    out = output.resolve()
    out.mkdir(parents=True, exist_ok=True)
    prepared = []
    for index, (apk, data) in enumerate(ports):
        print(f'Preparing {apk.name}', flush=True)
        prepared.append(prepare(tools, apk.resolve(), data.resolve(), index))
    registry = [item[0] for item in prepared]
    if len({item['title_id'] for item in registry}) != len(registry):
        raise ValueError('Only one game version per title ID may be bundled in a shell build.')

    with tempfile.TemporaryDirectory(dir=out) as scratch:
        tmp = Path(scratch)
        sources = tmp / 'java'
        sources.mkdir()
        manifest, resources, unsigned = (tmp / name for name in ('manifest.xml', 'resources.zip', 'unsigned.apk'))
        _generate_manifest(registry, manifest, sources, test, preview)
        res = _preview_resources(tmp) if preview else SOURCE / 'res'
        tools.aapt('compile', '--dir', res, '-o', resources)
        tools.aapt('link', '-I', tools.platform, '--manifest', manifest, '--java', sources,
                   '--custom-package', 'org.nx2a.shell', '-o', unsigned, resources)
        java = (sorted((SOURCE / 'src').rglob('*.java')) + sorted((mobile.SOURCE / 'shared').rglob('*.java'))
                + sorted(sources.rglob('*.java')))
        if test:
            java += sorted((SOURCE / 'test').rglob('*.java'))
        dex = tools.compile_dex(java, tmp / 'classes')
        with zipfile.ZipFile(unsigned) as archive:
            contents = [(name, archive.read(name), 4) for name in archive.namelist() if not name.endswith('/')]
        contents += [('classes.dex', dex, 4), ('assets/runtime.json', encoded({'games': registry, **ABI}), 4)]
        if not preview:
            port_certificate = bytes.fromhex(json.loads(paths.signing_key().read_text(encoding='utf-8'))['cert'])
            contents.append(('assets/port-signer.txt', hashlib.sha256(port_certificate).hexdigest().encode('ascii'), 4))
        contents.append(('assets/nx2apple-license.txt', (SOURCE / 'NX2Apple-LICENSE.md').read_bytes(), 4))
        asset_root = SOURCE / 'assets'
        asset_files = [asset_root / name for name in PREVIEW_ASSETS] if preview else sorted(asset_root.iterdir())
        contents.extend((f'assets/{asset.name}', asset.read_bytes(), 4) for asset in asset_files)
        contents += [item[3] for item in prepared]
        contents.append(('lib/arm64-v8a/libnx2ahot.so', _hot_loader(tmp), 16384))
        if driver_hooks is not None:
            for name in DRIVER_HOOKS:
                binary = (driver_hooks / name).read_bytes()
                if binary[:6] != b'\x7fELF\x02\x01' or binary[18:20] != b'\xb7\x00':
                    raise ValueError(f'Invalid ARM64 driver hook: {name}')
                contents.append((f'lib/arm64-v8a/{name}', binary, 16384))
            license_path = paths.REPO / 'nxnative/dm/third_party/libadrenotools/LICENSE'
            contents.append(('assets/libadrenotools-LICENSE.txt', license_path.read_bytes(), 4))
        assets = {}
        for item in prepared:
            assets.update(item[4])
        contents += [(name, value, 4) for name, value in assets.items()]
        apk = tmp / (PREVIEW_APK if preview else 'NX2Apple-Runtime-Shell.apk')
        outputs = [apk]
        bundles = []
        for entry, identity, files, _, _ in prepared:
            bundle = tmp / f'{entry["title_id"]}-{entry["game_version"]}.nx2agame'
            bundles.append(out / bundle.name)
            if not test and archive_matches(bundles[-1], identity):
                print(f'Reusing verified {bundle.name}', flush=True)
                continue
            print(f'Writing {bundle.name}', flush=True)
            _write_game(bundle, identity, files)
            outputs.append(bundle)
            if test and bundle.stat().st_size < 1024 * 1024:
                contents.append((f'assets/test/{bundle.name}', bundle.read_bytes(), 4))
        if preview:
            key = signing_key or (tmp / 'disposable-preview-signing-key.json')
        else:
            key = paths.user_dir() / 'runtime-shell-signing-key.json'
        apk.write_bytes(mobile._sign(contents, key))
        tools.verify(apk)
        if preview:
            _verify_preview(tools, apk)
        modules = [_module(tmp, entry, lib[1], assets, key) for entry, _, _, lib, assets in prepared]
        outputs += modules
        for file in outputs:
            file.replace(out / file.name)
    return [out / apk.name, *bundles, *(out / module.name for module in modules)]


def run(args):
    tools = mobile.Tools.find(args.sdk, args.java_home)
    return build(tools, args.out, args.port or (), test=args.test, preview=args.preview, signing_key=args.signing_key)
