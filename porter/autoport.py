"""Process game packages explicitly queued by NS2Andriod over USB."""
import contextlib
import errno
import hashlib
import json
import os
import re
import shlex
import shutil
import struct
import tempfile
import threading
import time
import traceback
from dataclasses import dataclass
from pathlib import Path

from porter import config, dumps, mobile_library, paths, pc_library, pipeline, runtime_shell, toolchain
from porter.adb import Adb, AdbError
from porter.cli import _with_progress
from porter.upstream import BuildError, PROG


JOB_ID = re.compile(r'[0-9a-f]{32}')
COMPUTER_KEY = 'autoport-signing-key.json'
FILES = ('host.nx2amodule', 'game.nx2agame')
LIMIT = 64 << 30
TITLE_ID = re.compile(r'01[0-9a-fA-F]{14}')
TERMINAL = {'ready', 'installed', 'bad_package', 'selection_mismatch', 'unsupported', 'failed', 'space',
            'import_failed', 'older', 'send_blocked', 'gpu_bc_required'}


@dataclass(frozen=True)
class Input:
    remote: str
    name: str
    size: int


@dataclass(frozen=True)
class Request:
    inputs: tuple = ()
    title: int = 0
    base_first: bool = False


def set_status(adb, job, state):
    adb.shell(f"printf '%s' {state} > {job}/.status && mv -f {job}/.status {job}/status", retries=1)


def show_progress(adb, job, state, **progress):
    encoded = shlex.quote(json.dumps(dict(state=state, **progress), ensure_ascii=False))
    try:
        adb.shell(f"printf '%s' {encoded} > {job}/.progress && mv -f {job}/.progress {job}/progress.json",
                  timeout=5, retries=1)
    except AdbError:
        return False  # Status is optional. The PC build continues while USB is disconnected.
    return True


@contextlib.contextmanager
def monitor_build(adb, job):
    stop = threading.Event()

    def monitor():
        last = None
        while not stop.wait(2):
            with PROG.lock:
                stage = PROG.cur
                if stage is None:
                    continue
                percent = min(99, stage.done * 100 // stage.total) if stage.done is not None and stage.total else -1
                current = (f'[{PROG.k}/{PROG.n}] {stage.name}', stage.step, percent)
            if current != last:
                name, step, percent = current
                if show_progress(adb, job, 'building', stage=name, step=step, percent=percent):
                    last = current

    thread = threading.Thread(target=monitor, daemon=True)
    thread.start()
    try:
        yield
    finally:
        stop.set()
        thread.join()


def remove_phone_packages(adb, job, task):
    staged = ' '.join(f'{job}/{entry.remote}' for entry in task.inputs)
    if staged:
        adb.shell(f'rm -f {staged}', retries=1)


def request(text):
    if not text or len(text.encode('utf-8')) > 32768:
        raise ValueError('Invalid request length')
    data = json.loads(text)
    if not isinstance(data, dict):
        raise ValueError('Unknown request format')
    version = data.get('version')
    if version == 2 and data.get('source') == 'pc':
        title = data.get('title_id')
        if not isinstance(title, str) or not TITLE_ID.fullmatch(title) or int(title, 16) & 0xfff:
            raise ValueError('Invalid game title ID')
        return Request(title=int(title, 16))
    if version == 1:
        files = [data]
    elif version == 2 and data.get('source') == 'phone':
        files = data.get('inputs')
    else:
        raise ValueError('Unknown request format')
    if not isinstance(files, list) or not 1 <= len(files) <= 64:
        raise ValueError('Invalid package count')
    inputs = []
    for index, entry in enumerate(files):
        if not isinstance(entry, dict):
            raise ValueError('Invalid package descriptor')
        extension, size, label = entry.get('extension'), entry.get('size'), entry.get('name', '')
        if (not isinstance(extension, str) or extension not in dumps.EXTS
                or type(size) is not int or not 0 < size <= LIMIT
                or not isinstance(label, str) or len(label) > 180):
            raise ValueError('Invalid package descriptor')
        remote = f'input.{extension}' if version == 1 else f'input-{index}.{extension}'
        tags = re.findall(r'\[(?:01[0-9a-f]{14}|v[0-9]{1,10})\]', label.lower())
        inputs.append(Input(remote, f'input-{index:02d} {"".join(tags)}.{extension}', size))
    if sum(entry.size for entry in inputs) > LIMIT:
        raise ValueError('Combined packages exceed the size limit')
    return Request(tuple(inputs), base_first=version == 2 and data.get('base_first') is True)


def copy_inputs(adb, job, source, entries):
    source.mkdir(exist_ok=True)
    for entry in entries:
        file = source / entry.name
        if file.is_file() and file.stat().st_size == entry.size:
            continue
        if shutil.disk_usage(source).free < entry.size + (1 << 30):
            raise JobFailure('space', 'Not enough PC storage to receive the game packages.')
        set_status(adb, job, 'receiving')
        temp = file.with_suffix('.partial')
        adb.run('pull', f'{job}/{entry.remote}', temp, timeout=3600, retries=1)
        if temp.stat().st_size != entry.size:
            raise JobFailure('bad_package', 'The copied game package has the wrong size.')
        temp.replace(file)


def link_packages(source, packages):
    source.mkdir(exist_ok=True)
    names = {f'{index:02d} {file.name}' for index, file in enumerate(packages)}
    for stale in source.iterdir():
        if stale.is_file() and stale.name not in names:
            stale.unlink()
    for index, file in enumerate(packages):
        dest = source / f'{index:02d} {file.name}'
        if dest.exists():
            if os.path.samefile(file, dest):
                continue
            dest.unlink()
        try:
            os.link(file, dest)
        except OSError:
            if shutil.disk_usage(source).free < file.stat().st_size + (1 << 30):
                raise JobFailure('space', 'Not enough PC storage to stage the game packages.')
            partial = dest.with_name(f'{index:02d}.partial')
            shutil.copy2(file, partial)
            partial.replace(dest)


class JobFailure(ValueError):
    def __init__(self, state, message):
        super().__init__(message)
        self.state = state


def export(tools, bridge, source, work, *, module_key=None):
    """Use the existing Android porter and export its signed shell artifacts."""
    options = pipeline.Options(source, out=work, library_status=bridge,
                               language='system', vulkan_driver='system')

    def build():
        result = pipeline.Port(options).run()
        runtime_shell.export_game(tools, work, Path(result['apk']), Path(result['data']), module_key=module_key)

    try:
        failed = _with_progress('lines', build)
    except Exception as error:
        traceback.print_exc()
        raise BuildError('The Android build stopped unexpectedly. See the preceding porter output.') from error
    if failed:
        raise BuildError('The Android build failed. See the preceding porter output.')


def process(adb, job, work, tools, bridge, cfg, task, packages, *, module_key=None):
    state = 'failed'
    stage = 'inspecting'
    try:
        source = work / 'sources'
        outputs = work / 'export'
        if not (outputs / 'complete').is_file():
            keys_ok, _, _ = toolchain.keys_check(cfg.get('keys'))
            if not keys_ok:
                if adb.read_text(f'{job}/status').strip() != 'missing_keys':
                    set_status(adb, job, 'missing_keys')
                return False
            stage = 'receiving'
            if task.inputs:
                copy_inputs(adb, job, source, task.inputs)
            elif packages:
                link_packages(source, packages)
            else:
                raise JobFailure('bad_package', 'This game is no longer available in the PC library.')
            stage = 'inspecting'
            set_status(adb, job, stage)
            try:
                for file in source.iterdir():
                    if file.suffix.lower()[1:] in dumps.EXTS:
                        with file.open('rb') as stream:
                            if not pc_library.nsp.dump_files(stream):
                                raise ValueError('One of the selected files is not a readable Switch package.')
                info = pipeline.inspect(source, cfg.get('keys'))
                if task.title and info['title_id'] != f'{task.title:016X}':
                    raise ValueError('The game found on disk differs from the selected game.')
            except (BuildError, ValueError, OSError, struct.error):
                state = 'bad_package'
                raise ValueError('Cannot identify the base game in the selected package.') from None
            if task.base_first:
                addons = {row['file'] for row in info['updates'] + info['dlc']}
                if info['base'] != task.inputs[0].name or any(entry.name not in addons for entry in task.inputs[1:]):
                    raise JobFailure('selection_mismatch', 'Check that the selected base, updates and DLC are in the correct slots.')
            if not info['supported']:
                state = 'unsupported'
                raise ValueError(info['reason'])
            stage = 'building'
            set_status(adb, job, stage)
            print(f'Porting {info["title_id"]} {info.get("name", "")}', flush=True)
            with monitor_build(adb, job):
                export(tools, bridge, source, outputs, module_key=module_key)
            (outputs / 'complete').touch()

        stage = 'sending'
        set_status(adb, job, stage)
        # The phone no longer needs the staged copy. The original selected file is outside this job.
        remove_phone_packages(adb, job, task)
        total = sum((outputs / name).stat().st_size for name in FILES)
        remaining = total
        for name in FILES:
            file = outputs / name
            dest = f'{job}/{name}'
            have = adb.shell(f'stat -c %s {dest} 2>/dev/null || true', retries=1).strip()
            if have != str(file.stat().st_size):
                last = 0

                def progress(done, size, note):
                    nonlocal last
                    now = time.monotonic()
                    if now - last >= 2:
                        show_progress(adb, job, 'sending', percent=min(99, (total - remaining + done) * 100 // total))
                        last = now

                adb.push_file(file, f'{dest}.partial', progress=progress, reserve=remaining - file.stat().st_size + (64 << 20))
                adb.shell(f'mv -f {dest}.partial {dest}', retries=1)
            remaining -= file.stat().st_size
        set_status(adb, job, 'ready')
    except (OSError, ValueError, BuildError) as error:
        print(f'Automatic port failed: {error}', flush=True)
        if stage == 'sending':
            show_progress(adb, job, 'send_blocked', failed_stage=stage)
            set_status(adb, job, 'send_blocked')
            return False
        remove_phone_packages(adb, job, task)
        if isinstance(error, JobFailure):
            state = error.state
        elif isinstance(error, OSError) and error.errno == errno.ENOSPC:
            state = 'space'
        show_progress(adb, job, state, failed_stage=stage)
        set_status(adb, job, state)
    return True


def work_directory(roots, name, size, compressed):
    candidates = [root / name for root in roots]
    for folder in candidates:
        if folder.resolve().parent != folder.parent or folder.is_symlink():
            raise ValueError('Invalid local automatic port work directory.')
        if folder.is_dir():
            return folder
    # One copy of the selected input, the build workspace, and the exported archives coexist.
    need = size * (6 if compressed else 4) + (1 << 30)
    spaces = [shutil.disk_usage(folder.parent).free for folder in candidates]
    folder = next((folder for folder, free in zip(candidates, spaces) if free >= need),
                  candidates[spaces.index(max(spaces))])
    folder.mkdir(parents=True, exist_ok=True)
    return folder


def publish_catalog(adb, remote, token, folder, keys):
    report = {'version': 1, 'request': token, 'state': 'not_configured'}
    if folder:
        try:
            games, skipped = pc_library.scan(folder, keys)
            report.update(pc_library.describe(games, skipped), state='ready')
        except (OSError, ValueError, BuildError) as error:
            print(f'Could not scan the PC library: {error}', flush=True)
            report['state'] = 'error'
    with tempfile.TemporaryDirectory() as temp:
        local = Path(temp) / 'catalog.json'
        local.write_text(json.dumps(report, ensure_ascii=False), encoding='utf-8')
        adb.run('push', '-Z', local, f'{remote}/.catalog.json', retries=1)
        adb.shell(f'mv -f {remote}/.catalog.json {remote}/catalog.json', retries=1)


def certificate_fingerprint(certificate):
    return hashlib.sha256(certificate).digest().hex(':').upper()


def pair(output):
    """Export the computer's public certificate. Its private key stays in the user directory."""
    certificate = bytes.fromhex(mobile_library._signing_key(paths.user_dir() / COMPUTER_KEY)['cert'])
    try:
        with output.open('xb') as stream:
            stream.write(certificate)
    except FileExistsError:
        if not output.is_file() or output.read_bytes() != certificate:
            raise ValueError('Choose a different output path for this computer certificate.') from None
    print(f'Public certificate: {output.resolve()}')
    print(f'SHA-256: {certificate_fingerprint(certificate)}')
    print('Copy the certificate to the phone. Select and verify it in Computer game directory.')


def check_pairing(adb, remote, fingerprint):
    paired = adb.read_text(f'{remote}/paired-pc.txt').strip()
    if not paired:
        raise AdbError('Pair this computer in NS2Andriod before processing its import queue.')
    if paired != fingerprint:
        raise AdbError('NS2Andriod is paired with a different certificate. Compare the SHA-256 fingerprint.')


def run(args):
    if args.pair is not None:
        pair(args.pair)
        return
    if args.bridge is None and args.package != runtime_shell.PREVIEW_PACKAGE:
        raise ValueError('The automatic port worker requires --bridge with a library-status.dex file.')
    tools = mobile_library.Tools.find(None, None)
    if args.bridge is not None:
        bridge = args.bridge.resolve()
        if not bridge.is_file():
            raise ValueError('The library status bridge DEX is missing.')
        run_worker(args, tools, bridge)
        return
    with tempfile.TemporaryDirectory() as scratch:
        bridge = Path(scratch) / 'library-status.dex'
        bridge.write_bytes(mobile_library.compile_bridge(tools, Path(scratch) / 'bridge'))
        run_worker(args, tools, bridge)


def run_worker(args, tools, bridge):
    home = paths.user_dir()
    module_key = None
    fingerprint = None
    cache = 'autoport'
    if args.package == runtime_shell.PREVIEW_PACKAGE:
        module_key = home / COMPUTER_KEY
        if not module_key.is_file():
            raise ValueError('Run autoport --pair to create this computer’s certificate first.')
        certificate = bytes.fromhex(json.loads(module_key.read_text(encoding='utf-8'))['cert'])
        fingerprint = certificate_fingerprint(certificate)
        cache = f'autoport-preview-{fingerprint.replace(":", "").lower()}'
    elif not (home / 'runtime-shell-signing-key.json').is_file():
        raise ValueError('The signing key for the installed NS2Andriod shell is missing.')
    cfg = config.load()
    adb = Adb(toolchain.find_adb(cfg), args.device or cfg.get('device'))
    roots = list(dict.fromkeys(((home / cache).resolve(),
                               (Path(tempfile.gettempdir()) / f'NS2Andriod-{cache}').resolve())))
    for root in roots:
        root.mkdir(parents=True, exist_ok=True)
    remote = f'/sdcard/Android/data/{args.package}/files/autoport'
    print('NS2Andriod USB automatic port worker. Leave this window open.', flush=True)
    last_error = ''
    published = {}
    while True:
        try:
            adb.pick()
            if fingerprint is not None:
                check_pairing(adb, remote, fingerprint)
            names = adb.shell(f'ls -1 {remote} 2>/dev/null || true', retries=1).splitlines()
            cfg = config.load()
            folder = args.library or cfg.get('library')
            if 'catalog.request' in names:
                token = adb.read_text(f'{remote}/catalog.request').strip()
                if JOB_ID.fullmatch(token) and published.get(adb.serial) != token:
                    with adb.hold(home, wait=False) or contextlib.nullcontext():
                        publish_catalog(adb, remote, token, folder, cfg.get('keys'))
                        published[adb.serial] = token
            for name in names:
                if not JOB_ID.fullmatch(name):
                    continue
                job = f'{remote}/{name}'
                if adb.read_text(f'{job}/status').strip() in TERMINAL:
                    continue
                descriptor = adb.read_text(f'{job}/request.json')
                if not descriptor:
                    continue
                with adb.hold(home, wait=False) or contextlib.nullcontext():
                    if adb.read_text(f'{job}/status').strip() in TERMINAL:
                        continue
                    try:
                        task = request(descriptor)
                    except ValueError:
                        set_status(adb, job, 'bad_package')
                        continue
                    packages = ()
                    if task.title and folder:
                        try:
                            games, _ = pc_library.scan(folder, cfg.get('keys'))
                            game = games.get(task.title)
                            if game and game.base:
                                packages = game.packages()
                        except (OSError, ValueError, BuildError) as error:
                            print(f'Could not read the selected PC game: {error}', flush=True)
                    try:
                        size = sum(entry.size for entry in task.inputs) + sum(file.stat().st_size for file in packages)
                        compressed = (any(Path(entry.name).suffix in ('.nsz', '.xcz') for entry in task.inputs)
                                      or any(dumps.compressed(file) for file in packages))
                    except OSError as error:
                        print(f'The selected PC package is no longer readable: {error}', flush=True)
                        set_status(adb, job, 'bad_package')
                        continue
                    work = work_directory(roots, name, size, compressed)
                    if process(adb, job, work, tools, bridge, cfg, task, packages, module_key=module_key):
                        try:
                            shutil.rmtree(work)
                        except OSError as error:
                            print(f'Could not clean local automatic port work: {error}', flush=True)
            last_error = ''
        except AdbError as error:
            if args.once:
                raise
            if str(error) != last_error:
                print(error, flush=True)
                last_error = str(error)
        if args.once:
            return
        time.sleep(3)
