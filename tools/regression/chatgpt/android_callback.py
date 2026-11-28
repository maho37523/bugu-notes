#!/usr/bin/env python3
"""Runs the framework-only instrumentation in an explicitly disposable emulator."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--avd', required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--workspace-data', action='store_true')
    mode.add_argument('--background-features', action='store_true')
    mode.add_argument('--editor-collaboration', action='store_true')
    parser.add_argument('--synthetic-tls', type=Path)
    mode.add_argument('--refinement-ui', action='store_true')
    mode.add_argument('--attachment-editor', choices=['baseline', 'candidate'])
    parser.add_argument('--expected-api', choices=['35','37'])
    parser.add_argument('--test-apk', required=True, type=Path)
    parser.add_argument('--report', required=True, type=Path)
    args = parser.parse_args()
    assert re.fullmatch(r'emulator-\d+', args.serial)
    assert re.fullmatch(r'BuguSmoke[A-Za-z0-9_-]+', args.avd)

    def adb(*command):
        result = subprocess.run([args.adb, '-s', args.serial, *command], capture_output=True,
                                text=True, timeout=180 if args.background_features or args.editor_collaboration else 90, check=True)
        return result.stdout.strip()

    assert adb('emu', 'avd', 'name').splitlines()[0] == args.avd
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'getprop', 'sys.boot_completed') == '1'
    actual_api = adb('shell', 'getprop', 'ro.build.version.sdk')
    assert args.expected_api is None or actual_api == args.expected_api, 'Actual Android API differs from requested system'
    installed = adb('shell', 'pm', 'path', 'com.dspro.android').splitlines()[0].removeprefix('package:')
    main_hash = adb('shell', 'sha256sum', installed).split()[0]
    args.report.mkdir(parents=True, exist_ok=False)
    adb('install', '-r', str(args.test_apk.resolve()))
    if args.background_features or args.editor_collaboration:
        assert args.synthetic_tls is not None and args.synthetic_tls.is_file()
        package = 'com.dspro.android'
        if args.background_features:
            adb('shell', 'pm', 'grant', package, 'android.permission.POST_NOTIFICATIONS')
            adb('shell', 'cmd', 'appops', 'set', package, 'SCHEDULE_EXACT_ALARM', 'allow')
        adb('shell', 'run-as', package, 'mkdir', '-p', 'cache')
        subprocess.run([args.adb, '-s', args.serial, 'shell', '-T',
                        f"run-as {package} sh -c 'cat > cache/background-fixture.p12'"],
                       input=args.synthetic_tls.read_bytes(), timeout=20, check=True)
        if args.editor_collaboration:
            flags, expected = ['-e', 'editor_collaboration', 'true'], 'PASS: Android editor collaboration'
        else:
            flags, expected = ['-e', 'background_features', 'true'], 'PASS: Android background features'
    elif args.attachment_editor:
        flags, expected = ['-e', 'attachment_editor', args.attachment_editor], 'PASS: Android attachment editor'
    elif args.refinement_ui:
        flags, expected = ['-e', 'refinement_ui', 'true'], 'PASS: v062 native continuous input'
    elif args.workspace_data:
        flags, expected = ['-e', 'workspace_data', 'true'], 'PASS: Android workspace attachment'
    else:
        flags, expected = [], 'PASS: Android loopback callback'
    result = adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'synthetic_avd', args.avd, *flags,
                 'com.dspro.android.test/com.dspro.android.testing.ChatGptInstrumentation')
    (args.report / 'instrumentation.txt').write_text(result + '\n')
    passed = expected in result and 'INSTRUMENTATION_CODE: -1' in result
    (args.report / 'summary.json').write_text(json.dumps({'status': 'passed' if passed else 'failed',
        'avd': args.avd, 'api': actual_api, 'apk_sha256': main_hash, 'test_apk_sha256': hashlib.sha256(args.test_apk.read_bytes()).hexdigest(), 'android': adb('shell', 'getprop', 'ro.build.version.release')}, indent=2) + '\n')
    assert passed, 'Instrumentation failed; inspect synthetic test report'
    print(expected)


if __name__ == '__main__':
    main()
