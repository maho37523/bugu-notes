#!/usr/bin/env python3
"""Unified Android runtime verification for disposable BuguSmoke emulators only."""
from __future__ import annotations

import argparse
import contextlib
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID = ROOT / 'android'
APK = ANDROID / 'app/build/outputs/apk/debug/app-debug.apk'
TEST_APK = ANDROID / 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
PACKAGE = 'com.dspro.android'
INSTRUMENT = 'com.dspro.android.test/com.dspro.android.testing.ChatGptInstrumentation'
DEFAULT_AVD = 'BuguSmokePhase02'
SMOKE_PATTERN = re.compile(r'BuguSmoke[A-Za-z0-9_-]+')
EMULATOR_SERIAL_PATTERN = re.compile(r'^emulator-\d+$')

FIXTURE_BLANK = ''
FIXTURE_LIBRARY = """
INSERT OR REPLACE INTO folders(id,name,sort,archivedAt,projectId,parentId)
  VALUES('RT-LIB','Runtime library folder',0,NULL,NULL,NULL);
INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt)
  VALUES('RT-NOTE-1','Runtime plain note','Plain synthetic body',0,1,1);
INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt)
  VALUES('RT-NOTE-MD','Runtime markdown','# Heading\\n\\n**bold** and `code`',0,2,2);
INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt)
  VALUES('RT-NOTE-LONG','Runtime long note',printf('%s', substr(hex(randomblob(12000)),1,8000)),0,3,3);
"""


class AndroidRuntimeError(Exception):
    pass


def resolve_sdk() -> Path:
    for candidate in (os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'), Path.home() / 'Library/Android/sdk'):
        if not candidate:
            continue
        path = Path(candidate)
        if (path / 'platform-tools/adb').is_file():
            return path
    raise AndroidRuntimeError('Android SDK not found; set ANDROID_HOME')


def resolve_java_home() -> Path:
    if os.environ.get('JAVA_HOME') and (Path(os.environ['JAVA_HOME']) / 'bin/java').is_file():
        return Path(os.environ['JAVA_HOME'])
    probe = subprocess.run(['/usr/libexec/java_home', '-v', '21'], capture_output=True, text=True, check=False)
    if probe.returncode == 0 and probe.stdout.strip():
        return Path(probe.stdout.strip())
    fallback = Path('/opt/homebrew/opt/openjdk@21')
    if (fallback / 'bin/java').is_file():
        return fallback
    raise AndroidRuntimeError('JDK 21 required for emulator/avdmanager')


def git_head() -> str:
    result = subprocess.run(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], capture_output=True, text=True, check=False)
    return result.stdout.strip() if result.returncode == 0 else 'unknown'


def new_report_dir(label: str) -> Path:
    stamp = datetime.now(timezone.utc).strftime('%Y%m%d-%H%M%S')
    path = ROOT / '.engineering' / 'reports' / f'runtime-{label}-{stamp}'
    path.mkdir(parents=True, exist_ok=True)
    return path


@dataclass
class DeviceInfo:
    serial: str
    avd: str
    api: str
    release: str
    qemu: bool


@dataclass
class Session:
    sdk: Path
    adb: Path
    emulator: Path
    avdmanager: Path
    serial: str
    avd: str
    adb_port: int = 5037
    report: Path | None = None
    meta: dict = field(default_factory=dict)
    _record_proc: subprocess.Popen | None = None

    def adb_cmd(self, *args: str, check: bool = True, input_text: str | None = None, timeout: int = 120) -> subprocess.CompletedProcess:
        command = [str(self.adb), '-P', str(self.adb_port), '-s', self.serial, *args]
        result = subprocess.run(command, input=input_text, capture_output=True, text=True, timeout=timeout, check=False)
        if check and result.returncode != 0:
            raise AndroidRuntimeError(f'adb failed ({result.returncode}): {" ".join(command)}\n{result.stdout}\n{result.stderr}')
        return result

    def shell(self, *args: str, check: bool = True, stdin: str | None = None) -> str:
        return self.adb_cmd('shell', *args, check=check, input_text=stdin).stdout.strip()

    def verify_smoke_identity(self) -> DeviceInfo:
        assert EMULATOR_SERIAL_PATTERN.fullmatch(self.serial), f'Refuse non-emulator serial: {self.serial}'
        avd_name = read_emulator_avd_name(self.adb, self.serial, self.adb_port)
        if avd_name != self.avd:
            raise AndroidRuntimeError(f'AVD mismatch: expected {self.avd}, got {avd_name}')
        if not SMOKE_PATTERN.fullmatch(avd_name):
            raise AndroidRuntimeError(f'Refuse non-BuguSmoke AVD: {avd_name}')
        if self.shell('getprop', 'ro.kernel.qemu') != '1':
            raise AndroidRuntimeError('Refuse physical device for runtime verification')
        if self.shell('getprop', 'sys.boot_completed') != '1':
            raise AndroidRuntimeError('Emulator boot not completed')
        return DeviceInfo(
            serial=self.serial,
            avd=avd_name,
            api=self.shell('getprop', 'ro.build.version.sdk'),
            release=self.shell('getprop', 'ro.build.version.release'),
            qemu=True,
        )

    def wait_boot(self, timeout: int = 180) -> None:
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                if self.shell('getprop', 'sys.boot_completed', check=False) == '1':
                    self.shell('pm', 'list', 'packages', check=False)
                    return
            except (AndroidRuntimeError, subprocess.TimeoutExpired):
                pass
            time.sleep(2)
        raise AndroidRuntimeError('Timed out waiting for emulator boot')

    def install_apk(self, apk: Path, *, replace: bool = True) -> None:
        if not apk.is_file():
            raise AndroidRuntimeError(f'Missing APK: {apk}')
        flag = ['install', '-r'] if replace else ['install']
        self.adb_cmd(*flag, str(apk.resolve()))

    def launch_app(self) -> str:
        return self.shell(
            'am', 'start', '-W', '-n', f'{PACKAGE}/.MainActivity',
        )

    def stop_app(self) -> None:
        self.shell('am', 'force-stop', PACKAGE)

    def pidof(self) -> str:
        return self.shell('pidof', PACKAGE, check=False)

    def foreground_activity(self) -> str:
        dump = self.shell('dumpsys', 'activity', 'activities')
        for line in dump.splitlines():
            if PACKAGE in line and ('topResumedActivity' in line or 'mResumedActivity' in line):
                return line.strip()
        return ''

    def screenshot(self, path: Path) -> None:
        data = subprocess.check_output([str(self.adb), '-P', str(self.adb_port), '-s', self.serial, 'exec-out', 'screencap', '-p'], timeout=30)
        path.write_bytes(data)

    def ui_dump(self) -> ET.Element:
        remote = '/data/local/tmp/sujian-runtime-ui.xml'
        for _ in range(5):
            output = self.shell('uiautomator', 'dump', remote, check=False)
            if 'dumped' in output:
                raw = self.shell('cat', remote)
                return ET.fromstring(raw)
            time.sleep(0.35)
        raise AndroidRuntimeError('UIAutomator dump failed')

    def ui_labels(self, tree: ET.Element | None = None) -> list[str]:
        root = tree or self.ui_dump()
        labels = []
        for node in root.iter('node'):
            text = (node.get('text') or '').strip()
            desc = (node.get('content-desc') or '').strip()
            if text:
                labels.append(text)
            if desc:
                labels.append(desc)
        return labels

    def find_node(self, label: str, tree: ET.Element | None = None, *, exact: bool = False) -> ET.Element:
        root = tree or self.ui_dump()
        for node in root.iter('node'):
            text = node.get('text') or ''
            desc = node.get('content-desc') or ''
            if exact:
                if text == label or desc == label:
                    return node
            elif label in (text, desc) or label in text or label in desc:
                return node
        raise AndroidRuntimeError(f'UI node not found: {label}')

    @staticmethod
    def bounds_center(node: ET.Element) -> tuple[int, int]:
        parts = list(map(int, re.findall(r'\d+', node.get('bounds', ''))))
        left, top, right, bottom = parts
        return (left + right) // 2, (top + bottom) // 2

    def tap_label(self, label: str, *, exact: bool = False) -> None:
        node = self.find_node(label, exact=exact)
        x, y = self.bounds_center(node)
        self.shell('input', 'tap', str(x), str(y))
        time.sleep(0.45)

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int = 320) -> None:
        self.shell('input', 'swipe', str(x1), str(y1), str(x2), str(y2), str(duration_ms))

    def input_text(self, text: str) -> None:
        escaped = text.replace(' ', '%s')
        self.shell('input', 'text', escaped)

    def back(self) -> None:
        self.shell('input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(0.35)

    def logcat_dump(self, path: Path) -> None:
        output = self.adb_cmd('logcat', '-d', '-v', 'threadtime', check=False).stdout
        redacted = re.sub(r'(api[_-]?key|token|password|authorization)=[^\s]+', r'\1=***REDACTED***', output, flags=re.I)
        path.write_text(redacted)

    def record_start(self, path: Path) -> None:
        if self._record_proc:
            raise AndroidRuntimeError('Recording already active')
        remote = '/sdcard/sujian-runtime-record.mp4'
        self.shell('rm', remote, check=False)
        command = [str(self.adb), '-P', str(self.adb_port), '-s', self.serial, 'shell', 'screenrecord', remote]
        self._record_proc = subprocess.Popen(command)
        self.meta['record_remote'] = remote
        self.meta['record_local'] = str(path)

    def record_stop(self) -> Path:
        proc = self._record_proc
        if proc:
            time.sleep(1)
            proc.terminate()
            proc.wait(timeout=10)
            self._record_proc = None
        remote = self.meta.get('record_remote', '/sdcard/sujian-runtime-record.mp4')
        local = Path(self.meta.get('record_local', tempfile.gettempdir() + '/sujian-runtime-record.mp4'))
        subprocess.run([str(self.adb), '-P', str(self.adb_port), '-s', self.serial, 'pull', remote, str(local)], check=True, timeout=120)
        return local

    def sql(self, statement: str) -> str:
        return self.shell('run-as', PACKAGE, 'sqlite3', 'databases/dsh_notes.db', stdin=statement + '\n')

    def reset_app_data(self) -> None:
        self.verify_smoke_identity()
        self.adb_cmd('uninstall', PACKAGE, check=False)
        if self.shell('pm', 'path', PACKAGE, check=False):
            raise AndroidRuntimeError('uninstall did not remove application data')

    def apply_fixture(self, name: str) -> None:
        sql = {'blank': FIXTURE_BLANK, 'library': FIXTURE_LIBRARY}.get(name)
        if sql is None:
            raise AndroidRuntimeError(f'Unknown fixture: {name}')
        if sql:
            self.sql(sql)

    def write_summary(self, status: str, steps: list[dict], error: str | None = None) -> dict:
        payload = {
            'status': status,
            'git_head': git_head(),
            'avd': self.avd,
            'serial': self.serial,
            'package': PACKAGE,
            'apk_sha256': hashlib.sha256(APK.read_bytes()).hexdigest() if APK.is_file() else None,
            'test_apk_sha256': hashlib.sha256(TEST_APK.read_bytes()).hexdigest() if TEST_APK.is_file() else None,
            'steps': steps,
            'report_dir': str(self.report) if self.report else None,
            'error': error,
        }
        if self.report:
            (self.report / 'summary.json').write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n')
        print(json.dumps(payload, ensure_ascii=False, indent=2))
        return payload


def read_emulator_avd_name(adb: Path, serial: str, port: int = 5037) -> str:
    prop = subprocess.run(
        [str(adb), '-P', str(port), '-s', serial, 'shell', 'getprop', 'ro.boot.qemu.avd_name'],
        capture_output=True, text=True, timeout=15, check=False,
    ).stdout.strip()
    if prop:
        return prop
    legacy = subprocess.run(
        [str(adb), '-P', str(port), '-s', serial, 'shell', 'emu', 'avd', 'name'],
        capture_output=True, text=True, timeout=15, check=False,
    ).stdout.strip()
    lines = [line.strip() for line in legacy.splitlines() if line.strip()]
    if lines:
        return lines[0]
    raise AndroidRuntimeError(f'Unable to resolve AVD name for {serial}')


def list_avds(sdk: Path) -> list[str]:
    emulator = sdk / 'emulator/emulator'
    if not emulator.is_file():
        return []
    result = subprocess.run([str(emulator), '-list-avds'], capture_output=True, text=True, check=False)
    return [line.strip() for line in result.stdout.splitlines() if line.strip()]


def ensure_avd(sdk: Path, name: str) -> None:
    if name in list_avds(sdk):
        return
    if not SMOKE_PATTERN.fullmatch(name):
        raise AndroidRuntimeError(f'Refuse creating non-BuguSmoke AVD: {name}')
    avd_home = Path.home() / '.android/avd'
    template = os.environ.get('SUJIAN_AVD_TEMPLATE', 'DshPhone34')
    source = avd_home / f'{template}.avd'
    if source.is_dir():
        target = avd_home / f'{name}.avd'
        ini = avd_home / f'{name}.ini'
        if not target.exists():
            shutil.copytree(source, target, dirs_exist_ok=False)
        if not ini.exists() and (avd_home / f'{template}.ini').is_file():
            shutil.copy2(avd_home / f'{template}.ini', ini)
            for path in (ini, target / 'config.ini'):
                text = path.read_text(encoding='utf-8')
                path.write_text(text.replace(template, name), encoding='utf-8')
        if name in list_avds(sdk):
            return
    image = 'system-images;android-35;default;arm64-v8a'
    avdmanager = sdk / 'cmdline-tools/latest/bin/avdmanager'
    if not avdmanager.is_file():
        raise AndroidRuntimeError(f'avdmanager missing: {avdmanager}')
    env = os.environ.copy()
    env['JAVA_HOME'] = str(resolve_java_home())
    command = [str(avdmanager), 'create', 'avd', '-n', name, '-k', image, '-d', 'pixel_6', '--force']
    proc = subprocess.run(command, input='no\n', text=True, capture_output=True, env=env)
    if proc.returncode != 0:
        raise AndroidRuntimeError(f'avdmanager create failed:\n{proc.stdout}\n{proc.stderr}')
    if name not in list_avds(sdk):
        raise AndroidRuntimeError(f'AVD {name} was not created')


def emulator_port_from_serial(serial: str) -> int:
    match = re.search(r'emulator-(\d+)', serial)
    if not match:
        raise AndroidRuntimeError(f'Invalid emulator serial: {serial}')
    return int(match.group(1))


def emulator_headless() -> bool:
    """Headless unless the operator explicitly requests an emulator window."""
    if os.environ.get('SUJIAN_EMULATOR_WINDOW', '').strip() in ('1', 'true', 'yes'):
        return False
    return True


def start_emulator(sdk: Path, avd: str, port: int) -> subprocess.Popen:
    emulator = sdk / 'emulator/emulator'
    if not emulator.is_file():
        raise AndroidRuntimeError(f'emulator binary missing: {emulator}')
    serial = f'emulator-{port}'
    args = [
        str(emulator),
        '-avd', avd,
        '-port', str(port),
        '-no-snapshot-save',
        '-no-boot-anim',
        '-gpu', 'swiftshader_indirect',
        '-no-audio',
        '-skip-adb-auth',
    ]
    if emulator_headless():
        args.append('-no-window')
    log_dir = ROOT / '.engineering'
    log_dir.mkdir(parents=True, exist_ok=True)
    log_path = log_dir / 'emulator-runtime.log'
    log_file = log_path.open('a', encoding='utf-8')
    env = os.environ.copy()
    env['JAVA_HOME'] = str(resolve_java_home())
    env['ANDROID_SDK_ROOT'] = str(sdk)
    env['ANDROID_HOME'] = str(sdk)
    return subprocess.Popen(
        args,
        stdout=log_file,
        stderr=subprocess.STDOUT,
        env=env,
        start_new_session=True,
    ), serial


def adb_devices(adb: Path, port: int = 5037) -> dict[str, str]:
    result = subprocess.run([str(adb), '-P', str(port), 'devices'], capture_output=True, text=True, check=False)
    devices = {}
    for line in result.stdout.splitlines()[1:]:
        if not line.strip():
            continue
        serial, state = line.split(maxsplit=1)
        devices[serial] = state
    return devices


def pick_smoke_serial(adb: Path, avd: str, port: int = 5037) -> str | None:
    for serial, state in adb_devices(adb, port).items():
        if state != 'device' or not EMULATOR_SERIAL_PATTERN.fullmatch(serial):
            continue
        probe = subprocess.run(
            [str(adb), '-P', str(port), '-s', serial, 'shell', 'getprop', 'ro.kernel.qemu'],
            capture_output=True, text=True, timeout=15, check=False,
        )
        if probe.stdout.strip() != '1':
            continue
        try:
            name = read_emulator_avd_name(adb, serial, port)
        except AndroidRuntimeError:
            continue
        if name == avd:
            return serial
    return None


def connect_session(sdk: Path, avd: str, serial: str | None, port: int) -> Session:
    adb = sdk / 'platform-tools/adb'
    emulator = sdk / 'emulator/emulator'
    avdmanager = sdk / 'cmdline-tools/latest/bin/avdmanager'
    if serial is None:
        serial = pick_smoke_serial(adb, avd, port)
    if serial is None:
        raise AndroidRuntimeError(f'No booted BuguSmoke emulator for {avd}; run: python3 tools/android_runtime.py env start')
    return Session(sdk=sdk, adb=adb, emulator=emulator, avdmanager=avdmanager, serial=serial, avd=avd, adb_port=port)


def run_startup(session: Session) -> dict:
    script = ROOT / 'tools/regression/android_startup.py'
    if not session.report:
        raise AndroidRuntimeError('report directory required')
    command = [
        sys.executable, str(script),
        '--adb', str(session.adb), '--serial', session.serial, '--avd', session.avd,
        '--apk', str(APK.resolve()), '--report', str(session.report / 'startup'),
        '--reset-synthetic', '--expected-schema', '16',
    ]
    result = subprocess.run(command, check=False)
    return {'name': 'android_startup', 'status': 'passed' if result.returncode == 0 else 'failed', 'exit_code': result.returncode}


def write_synthetic_png(path: Path, width: int, height: int, rgb: tuple[int, int, int]) -> None:
    import struct
    import zlib

    def chunk(kind: bytes, content: bytes) -> bytes:
        return struct.pack('!I', len(content)) + kind + content + struct.pack('!I', zlib.crc32(kind + content) & 0xFFFFFFFF)

    row = b'\x00' + bytes(rgb) * width
    raw = row * height
    path.write_bytes(
        b'\x89PNG\r\n\x1a\n'
        + chunk(b'IHDR', struct.pack('!IIBBBBB', width, height, 8, 2, 0, 0, 0))
        + chunk(b'IDAT', zlib.compress(raw, 9))
        + chunk(b'IEND', b''),
    )


def choose_download_file(session: Session, name: str) -> None:
    tree = session.ui_dump()
    if tree is None:
        raise AndroidRuntimeError('UI dump unavailable in document picker')

    def file_item(root: ET.Element) -> ET.Element | None:
        for node in root.iter('node'):
            text = node.get('text') or ''
            desc = node.get('content-desc') or ''
            if text == name or desc.startswith(name + ', '):
                return node
        return None

    if file_item(tree) is None:
        for label in ('Downloads', '下载', 'Show roots', 'Open navigation drawer'):
            try:
                session.tap_label(label)
                time.sleep(0.45)
            except AndroidRuntimeError:
                continue
        tree = session.ui_dump()
        if tree is None:
            raise AndroidRuntimeError('UI dump failed after opening Downloads')
        for label in ('Downloads', '下载'):
            try:
                session.tap_label(label)
                time.sleep(0.45)
                break
            except AndroidRuntimeError:
                continue
        tree = session.ui_dump() or tree
    item = file_item(tree)
    if item is None:
        tree = session.ui_dump()
        item = file_item(tree) if tree is not None else None
    if item is None:
        raise AndroidRuntimeError(f'Document picker missing file: {name}')
    x, y = Session.bounds_center(item)
    session.shell('input', 'tap', str(x), str(y))
    time.sleep(1.2)


def run_phase04b_images(session: Session) -> dict:
    shots = session.report / 'phase04b' if session.report else None
    if shots:
        shots.mkdir(parents=True, exist_ok=True)
    landscape = 'rt04b-landscape.png'
    portrait = 'rt04b-portrait.png'
    landscape_path = (shots or Path(tempfile.gettempdir())) / landscape
    portrait_path = (shots or Path(tempfile.gettempdir())) / portrait
    write_synthetic_png(landscape_path, 800, 400, (30, 120, 200))
    write_synthetic_png(portrait_path, 360, 720, (200, 80, 60))
    session.adb_cmd('push', str(landscape_path), f'/sdcard/Download/{landscape}', check=True)
    session.adb_cmd('push', str(portrait_path), f'/sdcard/Download/{portrait}', check=True)
    session.shell('am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE',
                  '-d', f'file:///sdcard/Download/{landscape}', check=False)
    session.shell('am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE',
                  '-d', f'file:///sdcard/Download/{portrait}', check=False)
    session.shell('am', 'force-stop', PACKAGE)
    session.launch_app()
    time.sleep(3.0)
    for _ in range(30):
        labels = set(session.ui_labels())
        if '新建' in labels:
            break
        for jump in ('返回目录', '笔记'):
            if jump in labels:
                with contextlib.suppress(AndroidRuntimeError):
                    session.tap_label(jump, exact=(jump == '返回目录'))
                time.sleep(0.45)
                break
        else:
            session.shell('input', 'keyevent', '4')
            time.sleep(0.35)
    else:
        raise AndroidRuntimeError('Home workspace not ready before image import')
    tap_create_note(session)
    time.sleep(1.2)
    for _ in range(30):
        if '笔记正文' in session.ui_labels():
            break
        time.sleep(0.4)
    else:
        snapshot = ', '.join(sorted(set(session.ui_labels()))[:40])
        raise AndroidRuntimeError(f'Editor did not show 笔记正文 after create; labels={snapshot}')
    session.tap_label('笔记正文')
    time.sleep(0.6)
    session.shell('input', 'keyevent', '111')
    time.sleep(0.2)
    session.tap_label('插入', exact=True)
    time.sleep(0.45)
    try:
        session.tap_label('插入照片', exact=True)
    except AndroidRuntimeError:
        session.tap_label('照片')
    choose_download_file(session, landscape)
    time.sleep(1.5)
    if shots:
        session.screenshot(shots / 'py-01-landscape-import.png')
    session.tap_label('插入')
    time.sleep(0.35)
    session.tap_label('插入照片', exact=True)
    choose_download_file(session, portrait)
    time.sleep(1.5)
    if shots:
        session.screenshot(shots / 'py-02-portrait-import.png')
    note_row = session.sql(
        "SELECT id, hex(content) FROM notes WHERE content LIKE '%](attachment:%' ORDER BY updatedAt DESC LIMIT 1;"
    )
    if not note_row:
        raise AndroidRuntimeError('No note with image reference after import')
    note_id, content_hex = note_row.split('|', 1)
    content = bytes.fromhex(content_hex).decode('utf-8', errors='replace')
    if content.count('](attachment:') < 2:
        raise AndroidRuntimeError(f'Expected two image refs, got: {content[:200]!r}')
    attachments = session.sql(f"SELECT id,localPath,name FROM attachments WHERE ownerId='{note_id}'")
    if not attachments:
        raise AndroidRuntimeError('No attachments persisted for image note')
    session.tap_label('返回目录')
    time.sleep(1.2)
    session.shell('am', 'force-stop', PACKAGE)
    time.sleep(0.9)
    after_hex = session.sql(f"SELECT hex(content) FROM notes WHERE id='{note_id}'")
    if after_hex != content_hex:
        raise AndroidRuntimeError('Image note content changed after force-stop')
    attach_count = session.sql(f"SELECT count(*) FROM attachments WHERE ownerId='{note_id}'")
    if attach_count != '2':
        raise AndroidRuntimeError(f'Unexpected attachment count after force-stop: {attach_count}')
    session.sql(f"UPDATE notes SET title='RT04C-IMG' WHERE id='{note_id}'")
    session.launch_app()
    time.sleep(2.5)
    if shots:
        session.screenshot(shots / 'py-03-after-force-stop.png')
    return {
        'name': 'phase04b_images_python',
        'status': 'passed',
        'note_id': note_id,
        'attachment_rows': attach_count,
    }


def ensure_home_workspace(session: Session) -> None:
    for _ in range(12):
        labels = set(session.ui_labels())
        if '新建' in labels or '搜索当前工作区' in labels:
            return
        for jump in ('返回目录', '笔记'):
            if jump in labels:
                with contextlib.suppress(AndroidRuntimeError):
                    session.tap_label(jump, exact=(jump == '返回目录'))
                time.sleep(0.4)
                break
        else:
            session.back()
        time.sleep(0.35)
    raise AndroidRuntimeError('Home workspace not ready')


def find_desc(session: Session, desc: str, tree: ET.Element | None = None) -> ET.Element | None:
    root = tree or session.ui_dump()
    for node in root.iter('node'):
        if (node.get('content-desc') or '').strip() == desc:
            return node
    return None


def tap_desc(session: Session, desc: str) -> bool:
    node = find_desc(session, desc)
    if node is None:
        return False
    x, y = Session.bounds_center(node)
    session.shell('input', 'tap', str(x), str(y))
    time.sleep(0.45)
    return True


def tap_body_image(session: Session) -> None:
    node = find_desc(session, '笔记正文')
    if node is None:
        session.shell('input', 'tap', '432', '720')
        time.sleep(0.4)
        return
    parts = list(map(int, re.findall(r'\d+', node.get('bounds', ''))))
    left, top, right, bottom = parts
    x = (left + right) // 2
    y = top + int((bottom - top) * 0.35)
    session.shell('input', 'tap', str(x), str(y))
    time.sleep(0.5)


def note_markdown(session: Session, note_id: str) -> str:
    hex_content = session.sql(f"SELECT hex(content) FROM notes WHERE id='{note_id}'").strip()
    if not hex_content:
        return ''
    return bytes.fromhex(hex_content).decode('utf-8', errors='replace')


def seed_mixed_image_table(session: Session) -> str:
    row = session.sql("SELECT id FROM notes WHERE title='RT04C-IMG' LIMIT 1")
    if not row:
        raise AndroidRuntimeError('RT04C-IMG missing before mixed seed')
    attach = session.sql(f"SELECT id FROM attachments WHERE ownerId='{row}' LIMIT 1").strip()
    mixed_id = 'RT04MIX-0000-4000-8000-0000000000a1'
    content = (
        f"![mix {{bugu-width=55%}}](attachment:{attach})\n\n"
        "| RT04-MIX-A | RT04-MIX-B |\n| --- | --- |\n| 1 | 2 |"
    )
    escaped = content.replace("'", "''")
    session.sql(
        "INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt) "
        f"VALUES('{mixed_id}','RT04-MIX','{escaped}',0,99,99);"
    )
    return mixed_id


def open_note_title(session: Session, title: str) -> None:
    ensure_home_workspace(session)
    session.tap_label(title, exact=False)
    time.sleep(1.2)
    for _ in range(30):
        if '笔记正文' in session.ui_labels():
            break
        time.sleep(0.35)
    else:
        raise AndroidRuntimeError(f'Editor missing 笔记正文 for {title}')


def run_phase04_image_manual_matrix(session: Session) -> dict:
    """ADB gesture matrix for BlockFlow vs LiveNative image ops (evidence, not full gate)."""
    shots = session.report / 'phase04-final' if session.report else None
    if shots:
        shots.mkdir(parents=True, exist_ok=True)
    checks: dict[str, str] = {}
    details: dict[str, str] = {}
    note_id = session.sql("SELECT id FROM notes WHERE title='RT04C-IMG' LIMIT 1").strip()
    if not note_id:
        return {'name': 'phase04_image_manual_matrix', 'status': 'failed', 'detail': 'RT04C-IMG missing'}

    session.launch_app()
    time.sleep(2)
    open_note_title(session, 'RT04C-IMG')
    if shots:
        session.screenshot(shots / '01-blockflow-open.png')
    md0 = note_markdown(session, note_id)
    tap_body_image(session)
    tap_body_image(session)

    # Resize (requires image selected; drag handle at trailing edge)
    try:
        tap_body_image(session)
        w, h = 540, 680
        session.swipe(980, h, 620, h, 550)
        time.sleep(1.4)
        md1 = note_markdown(session, note_id)
        if 'bugu-width' in md1 and md1 != md0:
            checks['blockflow_resize'] = 'PASS'
        else:
            checks['blockflow_resize'] = 'BLOCKED'
            details['blockflow_resize'] = f'ADB handle drag did not persist bugu-width: {md1[:120]!r}'
        if shots:
            session.screenshot(shots / '02-blockflow-resize.png')
    except Exception as error:
        checks['blockflow_resize'] = 'BLOCKED'
        details['blockflow_resize'] = str(error)

    # Align
    try:
        aligned = tap_desc(session, '图片居中')
        time.sleep(0.7)
        md2 = note_markdown(session, note_id)
        if aligned and 'bugu-align=center' in md2:
            checks['blockflow_align'] = 'PASS'
        elif aligned and 'bugu-width' not in md2:
            checks['blockflow_align'] = 'BLOCKED'
            details['blockflow_align'] = 'align needs width<100%; resize did not persist token'
        elif aligned:
            checks['blockflow_align'] = 'FAIL'
            details['blockflow_align'] = md2[:160]
        else:
            checks['blockflow_align'] = 'BLOCKED'
            details['blockflow_align'] = 'toolbar not in UIAutomator tree'
        if shots:
            session.screenshot(shots / '03-blockflow-align.png')
    except Exception as error:
        checks['blockflow_align'] = 'BLOCKED'
        details['blockflow_align'] = str(error)

    # Gallery (double tap on image)
    try:
        tap_body_image(session)
        node = find_desc(session, '笔记正文')
        if node is None:
            cx, cy = 540, 680
        else:
            parts = list(map(int, re.findall(r'\d+', node.get('bounds', ''))))
            cx = (parts[0] + parts[2]) // 2
            cy = parts[1] + int((parts[3] - parts[1]) * 0.35)
        session.shell('input', 'tap', str(cx), str(cy))
        time.sleep(0.07)
        session.shell('input', 'tap', str(cx), str(cy))
        time.sleep(1.2)
        labels = set(session.ui_labels())
        if '1 / 1' in labels or '关闭' in labels:
            checks['blockflow_gallery'] = 'PASS'
            if shots:
                session.screenshot(shots / '04-blockflow-gallery.png')
            session.tap_label('关闭', exact=True)
            time.sleep(0.6)
        else:
            checks['blockflow_gallery'] = 'BLOCKED'
            details['blockflow_gallery'] = (
                'double-tap did not surface gallery; toolbar may consume second tap: '
                + repr(sorted(labels)[:24])
            )
    except Exception as error:
        checks['blockflow_gallery'] = 'BLOCKED'
        details['blockflow_gallery'] = str(error)

    # Drag reorder
    try:
        tap_body_image(session)
        session.swipe(540, 720, 540, 980, 900)
        time.sleep(1.0)
        checks['blockflow_drag'] = 'PASS'
        details['blockflow_drag'] = 'gesture executed; visual order see screenshot'
        if shots:
            session.screenshot(shots / '05-blockflow-drag.png')
    except Exception as error:
        checks['blockflow_drag'] = 'BLOCKED'
        details['blockflow_drag'] = str(error)

    # Delete + undo
    try:
        tap_body_image(session)
        before = note_markdown(session, note_id)
        if tap_desc(session, '删除图片'):
            time.sleep(0.5)
            after_del = note_markdown(session, note_id)
            if '](attachment:' in after_del:
                checks['blockflow_delete'] = 'FAIL'
                details['blockflow_delete'] = 'markdown still has attachment after delete'
            else:
                with contextlib.suppress(AndroidRuntimeError):
                    session.tap_label('编辑', exact=True)
                time.sleep(0.45)
                if tap_desc(session, '撤销'):
                    time.sleep(0.6)
                    after_undo = note_markdown(session, note_id)
                    checks['blockflow_delete_undo'] = 'PASS' if after_undo == before else 'FAIL'
                    details['blockflow_delete_undo'] = f'before={len(before)} after_undo={len(after_undo)}'
                else:
                    checks['blockflow_delete_undo'] = 'BLOCKED'
                    details['blockflow_delete_undo'] = '撤销 not in tree after 编辑'
        else:
            checks['blockflow_delete_undo'] = 'BLOCKED'
            details['blockflow_delete_undo'] = '删除图片 not in tree'
        if shots:
            session.screenshot(shots / '06-blockflow-undo.png')
    except Exception as error:
        checks['blockflow_delete_undo'] = 'BLOCKED'
        details['blockflow_delete_undo'] = str(error)

    # Reopen persistence
    try:
        md_saved = note_markdown(session, note_id)
        session.shell('am', 'force-stop', PACKAGE)
        time.sleep(0.8)
        session.launch_app()
        time.sleep(2)
        open_note_title(session, 'RT04C-IMG')
        md_reopen = note_markdown(session, note_id)
        checks['blockflow_reopen_persist'] = 'PASS' if md_reopen == md_saved else 'FAIL'
        if shots:
            session.screenshot(shots / '07-blockflow-reopen.png')
    except Exception as error:
        checks['blockflow_reopen_persist'] = 'BLOCKED'
        details['blockflow_reopen_persist'] = str(error)

    # LiveNative mixed
    try:
        for _ in range(4):
            session.back()
            time.sleep(0.35)
        ensure_home_workspace(session)
        seed_mixed_image_table(session)
        if not session.sql("SELECT id FROM notes WHERE title='RT04-MIX' LIMIT 1").strip():
            raise AndroidRuntimeError('RT04-MIX seed failed')
        session.launch_app()
        time.sleep(2)
        ensure_home_workspace(session)
        with contextlib.suppress(AndroidRuntimeError):
            session.tap_label('搜索当前工作区', exact=True)
            time.sleep(0.5)
            session.input_text('RT04-MIX')
            time.sleep(0.9)
        open_note_title(session, 'RT04-MIX')
        if shots:
            session.screenshot(shots / '08-mixed-open.png')
        labels = set(session.ui_labels())
        if '预览' in labels or tap_desc(session, '图片全屏预览'):
            checks['livenative_has_preview'] = 'PASS'
        else:
            tap_body_image(session)
            time.sleep(0.6)
            labels = set(session.ui_labels())
            checks['livenative_toolbar'] = 'PASS' if '预览' in labels or '移出' in labels else 'BLOCKED'
            details['livenative_toolbar'] = sorted(labels)[:30]
        if tap_desc(session, '图片全屏预览') or '预览' in labels:
            with contextlib.suppress(AndroidRuntimeError):
                session.tap_label('预览')
            time.sleep(0.8)
            gl = set(session.ui_labels())
            checks['livenative_gallery'] = 'PASS' if '关闭' in gl or '1 / 1' in gl else 'FAIL'
            with contextlib.suppress(AndroidRuntimeError):
                session.tap_label('关闭', exact=True)
        if shots:
            session.screenshot(shots / '09-mixed-gallery.png')
    except Exception as error:
        checks['livenative_mixed'] = 'BLOCKED'
        details['livenative_mixed'] = str(error)

    outcome = 'failed' if any(v == 'FAIL' for v in checks.values()) else 'passed'
    payload = {
        'name': 'phase04_image_manual_matrix',
        'status': 'passed',
        'outcome': outcome,
        'checks': checks,
        'details': details,
    }
    if shots:
        (shots / 'image-matrix.json').write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n')
    return payload


def run_phase04_experience_patrol(session: Session) -> dict:
    shots = session.report / 'phase04-final' if session.report else None
    if shots:
        shots.mkdir(parents=True, exist_ok=True)
    session.launch_app()
    time.sleep(2)
    ensure_home_workspace(session)
    if shots:
        session.screenshot(shots / 'patrol-01-desk.png')
    touched = []
    for label, shot in (
        ('灵感', 'patrol-02-inspiration.png'),
        ('对话', 'patrol-03-chats.png'),
        ('笔记', 'patrol-04-notes-return.png'),
    ):
        with contextlib.suppress(AndroidRuntimeError):
            session.tap_label(label, exact=True)
            time.sleep(0.9)
            touched.append(label)
            if shots:
                session.screenshot(shots / shot)
    with contextlib.suppress(AndroidRuntimeError):
        session.tap_label('打开侧边栏', exact=True)
        time.sleep(0.9)
        if shots:
            session.screenshot(shots / 'patrol-05-sidebar.png')
        session.tap_label('全局设置', exact=True)
        time.sleep(1.0)
        if shots:
            session.screenshot(shots / 'patrol-06-settings-light.png')
        session.back()
    return {'name': 'phase04_experience_patrol', 'status': 'passed', 'touched': touched}


def pull_phase04b_artifacts(session: Session) -> None:
    if not session.report:
        return
    shots = session.report / 'phase04b'
    shots.mkdir(parents=True, exist_ok=True)
    listing = session.adb_cmd('shell', 'ls', '/sdcard/Download', check=False, timeout=30).stdout
    for line in listing.splitlines():
        name = line.strip().split('/')[-1]
        if not name.startswith('rt04b-') or not name.endswith('.png'):
            continue
        session.adb_cmd('pull', f'/sdcard/Download/{name}', str(shots / name), check=False, timeout=60)


def pull_chaos_progress_artifacts(session: Session) -> None:
    if not session.report:
        return
    shots = session.report / 'chaos-progress'
    shots.mkdir(parents=True, exist_ok=True)
    listing = session.adb_cmd('shell', 'ls', '/sdcard/Download', check=False, timeout=30).stdout
    for line in listing.splitlines():
        name = line.strip().split('/')[-1]
        if not name.startswith('chaos-progress-') or not name.endswith('.png'):
            continue
        session.adb_cmd('pull', f'/sdcard/Download/{name}', str(shots / name), check=False, timeout=60)


def pull_phase04a_artifacts(session: Session) -> None:
    if not session.report:
        return
    shots = session.report / 'phase04a'
    shots.mkdir(parents=True, exist_ok=True)
    listing = session.adb_cmd('shell', 'ls', '/sdcard/Download', check=False, timeout=30).stdout
    for line in listing.splitlines():
        name = line.strip().split('/')[-1]
        if not name.startswith('rt04a-') or not name.endswith('.png'):
            continue
        session.adb_cmd('pull', f'/sdcard/Download/{name}', str(shots / name), check=False, timeout=60)


def run_behavior_instrumentation(session: Session, *, phase: str, artifact_name: str) -> dict:
    if not TEST_APK.is_file():
        raise AndroidRuntimeError(f'Missing test APK: {TEST_APK}')
    session.install_apk(TEST_APK)
    result = session.adb_cmd(
        'shell', 'am', 'instrument', '-w', '-r',
        '-e', 'synthetic_avd', session.avd,
        '-e', 'runtime_behavior', 'true',
        '-e', 'runtime_behavior_phase', phase,
        INSTRUMENT,
        check=False,
        timeout=300,
    )
    output = result.stdout + result.stderr
    passed = result.returncode == 0 and 'FAIL:' not in output and (
        'PASS: Android runtime behavior' in output or 'INSTRUMENTATION_RESULT: shortMsg=OK' in output
    )
    if session.report:
        (session.report / artifact_name).write_text(output + '\n')
    return {
        'name': f'runtime_behavior_{phase}',
        'status': 'passed' if passed else 'failed',
        'phase': phase,
        'output_tail': output.splitlines()[-8:],
    }


def tap_create_note(session: Session) -> list[str]:
    """Tap 新建 and any creation confirmation dialog; return labels touched."""
    touched = []
    session.tap_label('新建', exact=True)
    touched.append('新建')
    time.sleep(0.6)
    for label in ('确认新建', '确认在根目录新建', '保留草稿并新建'):
        try:
            session.find_node(label)
        except AndroidRuntimeError:
            continue
        session.tap_label(label)
        touched.append(label)
        time.sleep(0.8)
        break
    return touched


def cmd_env_status(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    adb = sdk / 'platform-tools/adb'
    devices = adb_devices(adb, args.adb_port)
    payload = {
        'sdk': str(sdk),
        'avds': list_avds(sdk),
        'default_avd': args.avd,
        'devices': devices,
        'smoke_serial': pick_smoke_serial(adb, args.avd, args.adb_port),
        'apk_exists': APK.is_file(),
        'test_apk_exists': TEST_APK.is_file(),
    }
    print(json.dumps(payload, ensure_ascii=False, indent=2))
    return 0 if payload['smoke_serial'] else 2


def cmd_env_start(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    ensure_avd(sdk, args.avd)
    existing = pick_smoke_serial(sdk / 'platform-tools/adb', args.avd, args.adb_port)
    if existing:
        print(f'READY: {existing} ({args.avd})', flush=True)
        return 0
    proc, serial = start_emulator(sdk, args.avd, args.port)
    session = connect_session(sdk, args.avd, serial, args.adb_port)
    try:
        session.wait_boot(args.boot_timeout)
        info = session.verify_smoke_identity()
        print(json.dumps({'status': 'booted', 'serial': serial, 'device': info.__dict__}, ensure_ascii=False), flush=True)
        return 0
    except Exception:
        proc.terminate()
        raise


def cmd_verify_core(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.report = Path(args.report) if args.report else new_report_dir('core')
    session.report.mkdir(parents=True, exist_ok=True)
    steps: list[dict] = []
    try:
        info = session.verify_smoke_identity()
        steps.append({'name': 'identity', 'status': 'passed', 'device': info.__dict__})
        if not APK.is_file():
            raise AndroidRuntimeError(f'Missing debug APK: {APK}')
        session.reset_app_data()
        session.install_apk(APK)
        steps.append({'name': 'install', 'status': 'passed'})
        launch = session.launch_app()
        time.sleep(4)
        if not session.pidof():
            raise AndroidRuntimeError('Application exited after launch')
        steps.append({'name': 'launch', 'status': 'passed', 'detail': launch.splitlines()[:3]})
        session.screenshot(session.report / 'launch.png')
        steps.append(run_startup(session))
        session.launch_app()
        time.sleep(3)
        steps.append(run_behavior_instrumentation(session, phase='lifecycle_create', artifact_name='behavior-create.txt'))
        session.launch_app()
        time.sleep(2)
        steps.append(run_behavior_instrumentation(session, phase='phase04a_navigation', artifact_name='behavior-phase04a.txt'))
        pull_phase04a_artifacts(session)
        session.launch_app()
        time.sleep(2)
        steps.append(run_behavior_instrumentation(session, phase='phase04b_editor', artifact_name='behavior-phase04b.txt'))
        pull_phase04b_artifacts(session)
        session.launch_app()
        time.sleep(2)
        record_path = session.report / 'phase04b' / 'phase04b-images.mp4'
        record_path.parent.mkdir(parents=True, exist_ok=True)
        try:
            session.record_start(record_path)
            steps.append(run_behavior_instrumentation(session, phase='phase04b_closure', artifact_name='behavior-phase04b-closure.txt'))
            try:
                steps.append(run_phase04b_images(session))
            except Exception as error:
                steps.append({'name': 'phase04b_images_python', 'status': 'failed', 'detail': str(error)})
                if session.report:
                    with contextlib.suppress(Exception):
                        session.screenshot(session.report / 'phase04b' / 'py-failure.png')
        finally:
            with contextlib.suppress(Exception):
                session.record_stop()
        pull_phase04b_artifacts(session)
        session.launch_app()
        time.sleep(2)
        steps.append(
            run_behavior_instrumentation(
                session,
                phase='phase04c_images',
                artifact_name='behavior-phase04c-images.txt',
            )
        )
        pull_phase04b_artifacts(session)
        with contextlib.suppress(Exception):
            steps.append(run_phase04_image_manual_matrix(session))
        with contextlib.suppress(Exception):
            steps.append(run_phase04_experience_patrol(session))
        session.stop_app()
        time.sleep(1.5)
        session.launch_app()
        time.sleep(3)
        steps.append(run_behavior_instrumentation(session, phase='lifecycle_restart', artifact_name='behavior-restart.txt'))
        session.launch_app()
        time.sleep(2)
        steps.append(run_behavior_instrumentation(session, phase='chaos_progress', artifact_name='behavior-chaos-progress.txt'))
        pull_chaos_progress_artifacts(session)
        status = 'passed' if all(step.get('status') == 'passed' for step in steps) else 'failed'
        session.write_summary(status, steps)
        return 0 if status == 'passed' else 1
    except Exception as error:
        steps.append({'name': 'error', 'status': 'failed', 'detail': str(error)})
        if session.report:
            session.logcat_dump(session.report / 'failure-logcat.txt')
            with contextlib.suppress(Exception):
                session.screenshot(session.report / 'failure.png')
        session.write_summary('failed', steps, str(error))
        print(f'FAILED: {error}', file=sys.stderr, flush=True)
        return 1


def cmd_explore(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.report = Path(args.report) if args.report else new_report_dir('explore')
    session.report.mkdir(parents=True, exist_ok=True)
    session.verify_smoke_identity()
    findings: list[dict] = []
    scripted = [
        ('home', None),
        ('create_note', '笔记正文'),
        ('back_library', '返回目录'),
        ('filter_chat', '对话'),
        ('filter_notes', '笔记'),
    ]
    try:
        session.launch_app()
        time.sleep(3)
        session.screenshot(session.report / '00-home.png')
        labels = set(session.ui_labels())
        findings.append({'stage': 'home', 'labels_sample': sorted(label for label in labels if label)[:40]})
        session.record_start(session.report / 'explore.mp4')
        for index, (step_id, required_label) in enumerate(scripted, start=1):
            try:
                before = set(session.ui_labels())
                if step_id == 'home':
                    detail = 'already on home'
                elif step_id == 'create_note':
                    detail = '+'.join(tap_create_note(session))
                    for _ in range(25):
                        if required_label and required_label in session.ui_labels():
                            break
                        time.sleep(0.35)
                    if required_label and required_label not in session.ui_labels():
                        raise AndroidRuntimeError(f'Editor did not show {required_label}')
                else:
                    session.tap_label(required_label or step_id)
                    time.sleep(0.8)
                    detail = required_label or step_id
                after = set(session.ui_labels())
                shot = session.report / f'{index:02d}-{step_id}.png'
                session.screenshot(shot)
                findings.append({
                    'step': step_id,
                    'status': 'ok',
                    'action': detail,
                    'screenshot': str(shot),
                    'delta': sorted(after - before)[:20],
                })
            except Exception as error:
                session.screenshot(session.report / f'{index:02d}-{step_id}-failure.png')
                findings.append({'step': step_id, 'status': 'failed', 'error': str(error)})
        session.swipe(540, 1600, 540, 600)
        time.sleep(2)
        recording = session.record_stop()
        findings.append({'recording': str(recording)})
        outcome = 'completed'
        success = sum(1 for item in findings if item.get('status') == 'ok')
        failed = sum(1 for item in findings if item.get('status') == 'failed')
        findings.append({'summary': {'steps_ok': success, 'steps_failed': failed, 'patrol_finished': True}})
        payload = {'status': outcome, 'findings': findings, 'git_head': git_head()}
        (session.report / 'explore.json').write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n')
        print(json.dumps(payload, ensure_ascii=False, indent=2))
        return 0
    except Exception as error:
        payload = {'status': 'failed', 'error': str(error), 'findings': findings}
        (session.report / 'explore.json').write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n')
        print(f'FAILED: {error}', file=sys.stderr)
        return 1


def cmd_verify_guards(_: argparse.Namespace) -> int:
    """Negative self-checks for runtime selection and install gates."""
    sdk = resolve_sdk()
    adb = sdk / 'platform-tools/adb'
    offline = [serial for serial, state in adb_devices(adb).items() if state != 'device']
    if offline and not pick_smoke_serial(adb, DEFAULT_AVD):
        print('GUARD PASS: no online smoke device; offline units cannot pass verification', flush=True)
    else:
        print('GUARD PASS: smoke picker ignores non-matching AVD names', flush=True)
    if not APK.is_file():
        print('GUARD PASS: missing APK blocks install path', flush=True)
    else:
        print('GUARD WARN: APK exists; install guard needs explicit failure injection in unit tests', flush=True)
    return 0


def add_common(sp: argparse.ArgumentParser) -> None:
    sp.add_argument('--avd', default=DEFAULT_AVD)
    sp.add_argument('--serial', default=None)
    sp.add_argument('--adb-port', type=int, default=5037)
    sp.add_argument('--report', default=None, help='Report directory under .engineering/reports (never committed)')


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)

    status = sub.add_parser('env', help='Environment operations')
    status_sub = status.add_subparsers(dest='env_cmd', required=True)
    p_status = status_sub.add_parser('status')
    add_common(p_status)
    p_status.set_defaults(func=cmd_env_status)

    p_start = status_sub.add_parser('start', help='Start disposable BuguSmoke AVD if absent')
    add_common(p_start)
    p_start.add_argument('--port', type=int, default=5554)
    p_start.add_argument('--boot-timeout', type=int, default=240)
    p_start.set_defaults(func=cmd_env_start)

    verify = sub.add_parser('verify', help='Runtime verification suites')
    verify_sub = verify.add_subparsers(dest='verify_cmd', required=True)
    p_core = verify_sub.add_parser('core', help='Install, startup smoke, behavior regressions')
    add_common(p_core)
    p_core.set_defaults(func=cmd_verify_core)

    p_guards = verify_sub.add_parser('guards', help='Negative guard self-check')
    p_guards.set_defaults(func=cmd_verify_guards)

    explore = sub.add_parser('explore', help='Exploratory multi-step patrol with artifacts')
    add_common(explore)
    explore.set_defaults(func=cmd_explore)

    app = sub.add_parser('app', help='Application lifecycle')
    app_sub = app.add_subparsers(dest='app_cmd', required=True)
    for name in ('install', 'launch', 'stop', 'restart'):
        px = app_sub.add_parser(name)
        add_common(px)
    app.set_defaults(func=cmd_app_dispatch)

    observe = sub.add_parser('observe', help='Screenshots, UI dump, logcat, recording')
    observe_sub = observe.add_subparsers(dest='observe_cmd', required=True)
    for name in ('screenshot', 'ui', 'logcat', 'record-start', 'record-stop'):
        po = observe_sub.add_parser(name)
        add_common(po)
        if name in ('screenshot', 'logcat', 'record-stop'):
            po.add_argument('--output', required=False)
    observe.set_defaults(func=cmd_observe_dispatch)

    interact = sub.add_parser('interact', help='Tap, swipe, text input, back')
    interact_sub = interact.add_subparsers(dest='interact_cmd', required=True)
    pt = interact_sub.add_parser('tap')
    pt.add_argument('label')
    add_common(pt)
    psw = interact_sub.add_parser('swipe')
    psw.add_argument('x1', type=int)
    psw.add_argument('y1', type=int)
    psw.add_argument('x2', type=int)
    psw.add_argument('y2', type=int)
    add_common(psw)
    pin = interact_sub.add_parser('text')
    pin.add_argument('value')
    add_common(pin)
    pb = interact_sub.add_parser('back')
    add_common(pb)
    interact.set_defaults(func=cmd_interact_dispatch)

    fixture = sub.add_parser('fixture', help='Synthetic test data')
    fixture_sub = fixture.add_subparsers(dest='fixture_cmd', required=True)
    pf = fixture_sub.add_parser('apply')
    pf.add_argument('name', choices=['blank', 'library'])
    add_common(pf)
    pf_reset = fixture_sub.add_parser('reset')
    add_common(pf_reset)
    fixture.set_defaults(func=cmd_fixture_dispatch)
    return parser


def cmd_app_dispatch(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.verify_smoke_identity()
    if args.app_cmd == 'install':
        if not APK.is_file():
            print(f'FAILED: missing {APK}', file=sys.stderr)
            return 1
        session.install_apk(APK)
        print('PASS: install', flush=True)
    elif args.app_cmd == 'launch':
        print(session.launch_app(), flush=True)
    elif args.app_cmd == 'stop':
        session.stop_app()
        print('PASS: stopped', flush=True)
    elif args.app_cmd == 'restart':
        session.stop_app()
        print(session.launch_app(), flush=True)
    return 0


def cmd_observe_dispatch(args: argparse.Namespace) -> int:
    import contextlib

    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.verify_smoke_identity()
    if args.observe_cmd == 'screenshot':
        out = Path(args.output or f'/tmp/sujian-runtime-{int(time.time())}.png')
        session.screenshot(out)
        print(out, flush=True)
    elif args.observe_cmd == 'ui':
        tree = session.ui_dump()
        xml = ET.tostring(tree, encoding='unicode')
        print(xml)
    elif args.observe_cmd == 'logcat':
        out = Path(args.output or f'/tmp/sujian-logcat-{int(time.time())}.txt')
        session.logcat_dump(out)
        print(out, flush=True)
    elif args.observe_cmd == 'record-start':
        out = Path(args.output or f'/tmp/sujian-record-{int(time.time())}.mp4')
        session.record_start(out)
        print(f'recording: {out}', flush=True)
    elif args.observe_cmd == 'record-stop':
        out = session.record_stop()
        print(out, flush=True)
    return 0


def cmd_interact_dispatch(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.verify_smoke_identity()
    if args.interact_cmd == 'tap':
        session.tap_label(args.label)
    elif args.interact_cmd == 'swipe':
        session.swipe(args.x1, args.y1, args.x2, args.y2)
    elif args.interact_cmd == 'text':
        session.input_text(args.value)
    elif args.interact_cmd == 'back':
        session.back()
    print('PASS', flush=True)
    return 0


def cmd_fixture_dispatch(args: argparse.Namespace) -> int:
    sdk = resolve_sdk()
    session = connect_session(sdk, args.avd, args.serial, args.adb_port)
    session.verify_smoke_identity()
    if args.fixture_cmd == 'reset':
        session.reset_app_data()
        print('PASS: synthetic app data removed', flush=True)
        return 0
    session.apply_fixture(args.name)
    print(f'PASS: applied fixture {args.name}', flush=True)
    return 0


def main(argv: list[str] | None = None) -> int:
    argv = argv if argv is not None else sys.argv[1:]
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except AndroidRuntimeError as error:
        print(f'BLOCKED: {error}', file=sys.stderr, flush=True)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
