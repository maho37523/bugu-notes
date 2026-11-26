#!/usr/bin/env python3
"""In-repo formal delivery checks; distinct from isolated tools/check.py baseline."""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'tools'))
from check import SUITES

ENGINEERING_SELF_TEST = (
    'engineering_checks',
    [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools', '-p', 'test_engineering_checks.py'],
)


@dataclass
class StepResult:
    name: str
    status: str
    exit_code: int
    command: list[str]


def resolve_java_home() -> Path:
    if os.environ.get('JAVA_HOME'):
        home = Path(os.environ['JAVA_HOME'])
        if (home / 'bin/java').is_file():
            return home
    for candidate in (
        subprocess.run(
            ['/usr/libexec/java_home', '-v', '21'],
            capture_output=True,
            text=True,
            check=False,
        ).stdout.strip(),
        '/opt/homebrew/opt/openjdk@21',
    ):
        if not candidate:
            continue
        home = Path(candidate)
        if (home / 'bin/java').is_file():
            return home
    raise RuntimeError('JDK 21 not found; set JAVA_HOME or install openjdk@21')


def run(name: str, command: list[str], *, cwd: Path, env: dict[str, str]) -> StepResult:
    print(f'RUN {name}: {" ".join(command)}', flush=True)
    result = subprocess.run(command, cwd=cwd, env=env)
    status = 'PASS' if result.returncode == 0 else 'FAIL'
    print(f'{status}: {name} (exit {result.returncode})', flush=True)
    return StepResult(name, status, result.returncode, command)


def deliver(*, offline: bool, quick_only: bool) -> int:
    if quick_only:
        result = subprocess.run([sys.executable, 'tools/check.py', 'quick'], cwd=ROOT)
        print('RESULT: QUICK ONLY — not a full delivery pass.', flush=True)
        return result.returncode

    steps: list[StepResult] = []
    env = os.environ.copy()
    env['JAVA_HOME'] = str(resolve_java_home())
    android = ROOT / 'android'
    gradle = ['./gradlew', '--no-daemon']
    if offline:
        gradle.append('--offline')
    steps.append(run('quick', [sys.executable, 'tools/check.py', 'quick'], cwd=ROOT, env=env))
    if steps[-1].exit_code != 0:
        return summarize(steps)

    steps.append(run('engineering_checks', list(ENGINEERING_SELF_TEST[1]), cwd=ROOT, env=env))
    build_cmd = gradle + [
        ':app:testDebugUnitTest',
        ':app:assembleDebug',
        ':app:lintDebug',
    ]
    steps.append(run('android_build', build_cmd, cwd=android, env=env))

    for name, command in SUITES:
        if steps[-1].exit_code != 0:
            steps.append(StepResult(name, 'NOT_RUN', -1, command))
            continue
        steps.append(run(name, command, cwd=ROOT, env=env))

    return summarize(steps)


def summarize(steps: list[StepResult]) -> int:
    failed = [step for step in steps if step.status == 'FAIL']
    not_run = [step for step in steps if step.status == 'NOT_RUN']
    print('--- delivery summary ---', flush=True)
    for step in steps:
        print(f'{step.status:8} {step.name}', flush=True)
    if failed:
        print('DELIVERY: FAIL', flush=True)
        return 1
    if not_run:
        print('DELIVERY: BLOCKED (prerequisite failed; see NOT_RUN steps)', flush=True)
        return 1
    print('DELIVERY: PASS (in-repo; runtime ADB/UI checks not included)', flush=True)
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--offline', action='store_true', help='Pass --offline to Gradle')
    parser.add_argument('--quick-only', action='store_true', help='Run tools/check.py quick only')
    args = parser.parse_args()
    try:
        return deliver(offline=args.offline, quick_only=args.quick_only)
    except RuntimeError as error:
        print(f'BLOCKED: {error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())