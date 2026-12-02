"""The build's UTF-8 output must survive a Windows code page 936 locale."""
import builtins
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from porter.upstream import nsp


class StageLogs(unittest.TestCase):
    def test_stage_log_and_progress_preserve_utf8_with_gbk_default(self):
        real_popen = subprocess.Popen

        def popen_with_locale(*args, **kwargs):
            kwargs.setdefault('encoding', 'cp936')
            return real_popen(*args, **kwargs)

        def open_with_locale(*args, **kwargs):
            kwargs.setdefault('encoding', 'cp936')
            return builtins.open(*args, **kwargs)

        message = '\u4e2d\u6587\u65e5\u5fd7'
        payload = message.encode('utf-8') + b'\xff\n'
        command = [sys.executable, '-c', f'import sys; sys.stdout.buffer.write({payload!r})']
        progress = []
        with tempfile.TemporaryDirectory() as work:
            log = Path(work) / 'stage.log'
            with mock.patch.object(nsp.subprocess, 'Popen', side_effect=popen_with_locale), \
                    mock.patch.object(nsp, 'open', open_with_locale, create=True):
                nsp.run(command, log, on_line=progress.append)
            self.assertEqual(log.read_text(encoding='utf-8'), message + '\ufffd\n')
            self.assertEqual(progress, [message + '\ufffd'])
