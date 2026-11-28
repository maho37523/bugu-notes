#!/usr/bin/env python3
"""Offline engineering checks. No third-party Python packages or app startup."""
from __future__ import annotations

import argparse
from datetime import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import unicodedata
from urllib.parse import unquote, urlsplit
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parents[1]
EXCLUDED_PARTS = {'.git', '.engineering', '.aws', '.codex', '.agents',
                  'build', '.gradle', '.kotlin', '__pycache__'}
PRIVATE_SUFFIXES = {'.jks', '.keystore', '.p12', '.pem', '.key', '.db', '.sqlite', '.sqlite3'}
SUITES = [
    ('migration', ['python3', 'tools/regression/migration019.py']),
    ('lifecycle', ['bash', 'tools/regression/lifecycle019/run.sh']),
    ('editor', ['bash', 'tools/regression/editor018/run.sh']),
    ('network', ['bash', 'tools/regression/network021/run.sh']),
    ('zip', ['python3', 'android/tools/regression/test_backup_zip_codec.py']),
    ('legacy_migration', ['python3', 'android/tools/regression/test_room_migration_v6.py']),
    ('navigation_contract', ['python3', 'tools/regression/navigation_contract.py']),
    ('mobile_ui_contract', ['python3', 'tools/regression/mobile_ui_contract.py']),
    ('paper_experience_contract', ['python3', 'tools/regression/paper_experience_contract.py']),
]

BASELINE_PATH = ROOT / 'tools' / 'check_baseline.json'
MAIN_SOURCE = ROOT / 'android' / 'app' / 'src' / 'main'
GRADLE_APP = ROOT / 'android' / 'app' / 'build.gradle.kts'
NEW_FILE_LINE_HARD_CAP = 700
LEGACY_UI_TERMS = ('案头', '混沌', '转正', '提纯', '对外版', '平台通行证', '未分组')
UI_COLOR_LITERAL = re.compile(r'Color\s*\(\s*0x[0-9A-Fa-f]')
UI_PACKAGE = MAIN_SOURCE / 'java' / 'com' / 'dspro' / 'android' / 'ui'
PROD_DEP_PREFIXES = (
    'androidx.',
    'org.jetbrains.kotlin',
    'org.jetbrains.kotlinx',
    'com.google.android.material',
)
PROD_DEP_CONFIGS = ('implementation', 'api', 'compileOnly', 'runtimeOnly')
SENSITIVE_TRACKED_SUFFIXES = ('.keystore', '.jks')
CATCH_EMPTY = re.compile(r'catch\s*\([^)]*\)\s*\{([^}]*)\}', re.DOTALL)
KT_STRING = re.compile(r'"([^"\\]*(?:\\.[^"\\]*)*)"')
DEP_LINE = re.compile(
    r'^\s*(implementation|api|compileOnly|runtimeOnly)\s*\(\s*(.+?)\s*\)\s*$'
)


def git(root: Path, *args: str) -> bytes:
    result = subprocess.run(['git', '-C', str(root), *args], capture_output=True)
    if result.returncode:
        raise ValueError('Git command failed: ' + ' '.join(args))
    return result.stdout


def forbidden(name: str) -> bool:
    p = Path(name)
    skill_file = (len(p.parts) in (4, 5)
                  and p.parts[:2] == ('.agents', 'skills')
                  and p.parts[2] in {'intake', 'feature', 'bugfix', 'review', 'research'}
                  and p.parts[3:] in {('SKILL.md',), ('agents', 'openai.yaml')})
    excluded = EXCLUDED_PARTS - {'.agents'} if skill_file else EXCLUDED_PARTS
    return (p.is_absolute() or '..' in p.parts
            or bool(set(p.parts) & excluded)
            or p.name == 'local.properties' or p.name.startswith('.env')
            or p.suffix.lower() in PRIVATE_SUFFIXES
            or any(x in p.name.lower() for x in ('.db-', '.sqlite-', '.sqlite3-')))


def project_files(root: Path) -> list[str]:
    names = git(root, 'ls-files', '--cached', '--others', '--exclude-standard', '-z')
    files = sorted(set(n.decode('utf-8') for n in names.split(b'\0') if n))
    for name in files:
        if forbidden(name):
            raise ValueError('Private/generated path in version scope: ' + name)
        p = root / name
        if p.is_symlink() or not p.resolve().is_relative_to(root.resolve()):
            raise ValueError('Symlink/outside project path: ' + name)
    return [n for n in files if (root / n).is_file()]


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def prose(content: str) -> str:
    lines, fence = [], None
    for line in content.splitlines():
        match = re.match(r'^\s*(`{3,}|~{3,})', line)
        if match:
            if fence is None:
                fence = match[1][0]
            elif fence == match[1][0]:
                fence = None
            continue
        if fence is None:
            lines.append(line)
    return '\n'.join(lines)


def anchors(content: str) -> set[str]:
    result, counts = set(), {}
    for line in prose(content).splitlines():
        match = re.match(r'^#{1,6}\s+(.+?)\s*#*$', line)
        if not match:
            continue
        title = match[1].replace('`', '').lower()
        slug = ''.join(c for c in title if c in '-_ ' or unicodedata.category(c)[0] in 'LNM')
        slug = slug.replace(' ', '-')
        count = counts.get(slug, 0)
        counts[slug] = count + 1
        result.add(slug if count == 0 else f'{slug}-{count}')
    return result


def check_links(root: Path, names: list[str]) -> int:
    count, errors = 0, []
    pattern = r'!?\[[^\]\n]*\]\((<[^>]+>|[^\s)]+)(?:\s+"[^"]*")?\)'
    for name in names:
        source = root / name
        for match in re.finditer(pattern, prose(source.read_text(encoding='utf-8'))):
            target = match[1].strip('<>')
            url = urlsplit(target)
            if url.scheme or url.netloc:
                continue
            count += 1
            path = unquote(url.path)
            dest = (source.parent / path).resolve() if path else source.resolve()
            if not dest.is_relative_to(root.resolve()) or not dest.exists():
                errors.append(f'{name}: missing/outside link {target}')
            elif url.fragment and dest.suffix == '.md':
                if unquote(url.fragment) not in anchors(dest.read_text(encoding='utf-8')):
                    errors.append(f'{name}: missing anchor {target}')
    if errors:
        raise ValueError('\n'.join(errors))
    return count


def check_whitespace(root: Path, names: list[str]) -> None:
    for name in names:
        data = (root / name).read_bytes()
        if not data.endswith(b'\n'):
            raise ValueError(f'{name}: missing final newline')
        for number, line in enumerate(data.decode('utf-8').splitlines(), 1):
            if line.rstrip(' \t') != line:
                raise ValueError(f'{name}:{number}: trailing whitespace')


def kt_paths_under_main(root: Path) -> list[Path]:
    base = root / 'android' / 'app' / 'src' / 'main'
    if not base.is_dir():
        return []
    return sorted(base.rglob('*.kt'))


def rel_repo(path: Path, root: Path) -> str:
    return str(path.relative_to(root)).replace('\\', '/')


def catch_is_empty(body: str) -> bool:
    lines = [line.strip() for line in body.splitlines()]
    return not [line for line in lines if line and not line.startswith('//')]


def legacy_term_hits_in_kt(text: str) -> int:
    total = 0
    for match in KT_STRING.finditer(text):
        literal = match.group(1)
        if not any('\u4e00' <= ch <= '\u9fff' for ch in literal):
            continue
        for term in LEGACY_UI_TERMS:
            total += literal.count(term)
    return total


def legacy_term_hits_in_strings_xml(text: str) -> int:
    return sum(text.count(term) for term in LEGACY_UI_TERMS)


def scan_main_kotlin(root: Path) -> dict[str, dict[str, int]]:
    metrics: dict[str, dict[str, int]] = {}
    main = root / 'android' / 'app' / 'src' / 'main'
    for path in kt_paths_under_main(root):
        name = rel_repo(path, root)
        text = path.read_text(encoding='utf-8')
        metrics[name] = {
            'lines': len(text.splitlines()),
            'empty_catch': sum(
                1 for m in CATCH_EMPTY.finditer(text) if catch_is_empty(m.group(1))
            ),
            'legacy_terms': legacy_term_hits_in_kt(text),
        }
    for path in sorted(main.rglob('strings.xml')):
        name = rel_repo(path, root)
        hits = legacy_term_hits_in_strings_xml(path.read_text(encoding='utf-8'))
        if hits:
            bucket = metrics.setdefault(name, {'lines': 0, 'empty_catch': 0, 'legacy_terms': 0})
            bucket['legacy_terms'] += hits
    return metrics


def dependency_atom(raw: str) -> str:
    raw = raw.strip()
    if raw.startswith('platform('):
        inner = raw[len('platform('):].rstrip(')').strip().strip('"')
        return inner
    if raw.startswith('files('):
        return raw
    return raw.strip('"')


def production_dependency_allowed(atom: str) -> bool:
    if atom.startswith('files('):
        return 'sherpa-onnx.aar' in atom
    if atom.startswith('androidx.') or any(atom.startswith(prefix) for prefix in PROD_DEP_PREFIXES):
        return True
    return False


def check_production_dependencies(root: Path) -> None:
    gradle = root / 'android' / 'app' / 'build.gradle.kts'
    if not gradle.is_file():
        raise ValueError(f'{gradle}: missing app Gradle file; restore android/app/build.gradle.kts')
    errors = []
    for number, line in enumerate(gradle.read_text(encoding='utf-8').splitlines(), 1):
        match = DEP_LINE.match(line)
        if not match:
            continue
        atom = dependency_atom(match.group(2))
        if production_dependency_allowed(atom):
            continue
        errors.append(
            f'{gradle.relative_to(root)}:{number}: unauthorized production dependency {atom!r}. '
            'Remove it or move it to test/debug configuration. '
            'Allowed: androidx.*, org.jetbrains.kotlin*, org.jetbrains.kotlinx*, '
            'com.google.android.material*, and files(libs/sherpa-onnx.aar) only.'
        )
    if errors:
        raise ValueError('\n'.join(errors))


def tracked_sensitive_paths(root: Path) -> list[str]:
    names: set[str] = set()
    for args in (('ls-files',), ('diff', '--cached', '--name-only')):
        try:
            blob = git(root, *args)
        except ValueError:
            continue
        for part in blob.split(b'\0'):
            if not part:
                continue
            names.add(part.decode('utf-8'))
    bad = []
    for name in sorted(names):
        if name.startswith('.engineering/') or name == 'local.properties' or name.endswith('local.properties'):
            bad.append(name)
            continue
        lower = name.lower()
        if lower.endswith(SENSITIVE_TRACKED_SUFFIXES):
            bad.append(name)
    return bad


def check_ui_hardcoded_colors(root: Path) -> None:
    if not UI_PACKAGE.is_dir():
        return
    errors: list[str] = []
    for path in sorted(UI_PACKAGE.rglob('*.kt')):
        if path.name == 'Theme.kt':
            continue
        rel = rel_repo(path, root)
        for index, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
            if UI_COLOR_LITERAL.search(line):
                errors.append(f'{rel}:{index}: hardcoded Color(0x...) is forbidden outside Theme.kt')
    if errors:
        raise ValueError('UI hardcoded color literals:\n' + '\n'.join(errors))


def check_database_redlines(root: Path) -> None:
    errors = []
    forbidden_api = 'fallbackToDestructiveMigration'
    for path in kt_paths_under_main(root):
        rel = rel_repo(path, root)
        for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
            if forbidden_api in line:
                errors.append(
                    f'{rel}:{number}: found {forbidden_api}. '
                    'Use explicit Room migrations and increment schema; never enable destructive fallback.'
                )
    for name in tracked_sensitive_paths(root):
        errors.append(
            f'Git tracks sensitive path {name!r}. '
            'Run git rm --cached on it, add the pattern to .gitignore, and rotate any leaked secrets.'
        )
    if errors:
        raise ValueError('\n'.join(errors))


def baseline_from_metrics(metrics: dict[str, dict[str, int]]) -> dict:
    lines = {name: data['lines'] for name, data in metrics.items()}
    empty_catch = {name: data['empty_catch'] for name, data in metrics.items() if data['empty_catch']}
    legacy = {name: data['legacy_terms'] for name, data in metrics.items() if data['legacy_terms']}
    return {
        'version': 1,
        'file_line_limits': lines,
        'empty_catch_by_file': empty_catch,
        'legacy_terms_by_file': legacy,
    }


def load_baseline(path: Path) -> dict | None:
    if not path.is_file():
        return None
    return json.loads(path.read_text(encoding='utf-8'))


def save_baseline(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2, sort_keys=True) + '\n')


def tighten_baseline(stored: dict, metrics: dict[str, dict[str, int]]) -> dict:
    updated = json.loads(json.dumps(stored))
    lines = updated.setdefault('file_line_limits', {})
    for name, data in metrics.items():
        current = data['lines']
        if name not in lines or current < lines[name]:
            lines[name] = current
    catches = updated.setdefault('empty_catch_by_file', {})
    for name, data in metrics.items():
        current = data['empty_catch']
        if current == 0:
            catches.pop(name, None)
        elif name not in catches or current < catches[name]:
            catches[name] = current
    legacy = updated.setdefault('legacy_terms_by_file', {})
    for name, data in metrics.items():
        current = data['legacy_terms']
        if current == 0:
            legacy.pop(name, None)
        elif name not in legacy or current < legacy[name]:
            legacy[name] = current
    return updated


def check_ratchet_metrics(root: Path, metrics: dict[str, dict[str, int]], stored: dict) -> list[str]:
    errors: list[str] = []
    hints: list[str] = []
    line_limits = stored.get('file_line_limits', {})
    for name, data in metrics.items():
        current = data['lines']
        if name in line_limits:
            ceiling = line_limits[name]
            if current > ceiling:
                errors.append(
                    f'{name}: {current} lines exceeds baseline cap {ceiling}. '
                    'Split responsibilities into smaller files instead of growing this module.'
                )
            elif current < ceiling:
                hints.append(
                    f'{name}: {current} lines is below baseline {ceiling}; run python3 tools/check.py quick --ratchet to tighten.'
                )
        elif current > NEW_FILE_LINE_HARD_CAP:
            errors.append(
                f'{name}: {current} lines exceeds new-file cap {NEW_FILE_LINE_HARD_CAP}. '
                'Split this file before merging; register only after it is under the cap.'
            )
    for name, data in metrics.items():
        current = data['empty_catch']
        ceiling = stored.get('empty_catch_by_file', {}).get(name, 0)
        if current > ceiling:
            errors.append(
                f'{name}: {current} empty catch blocks (baseline {ceiling}). '
                'Log, rethrow, or handle the failure; empty catches hide production defects.'
            )
        elif 0 < current < ceiling:
            hints.append(f'{name}: empty catch count {current} below baseline {ceiling}; --ratchet can tighten.')
    for name, data in metrics.items():
        current = data['legacy_terms']
        ceiling = stored.get('legacy_terms_by_file', {}).get(name, 0)
        if current > ceiling:
            errors.append(
                f'{name}: {current} legacy UI term hits (baseline {ceiling}). '
                f'Replace obsolete copy ({", ".join(LEGACY_UI_TERMS)}) in user-visible strings only.'
            )
        elif 0 < current < ceiling:
            hints.append(f'{name}: legacy terms {current} below baseline {ceiling}; --ratchet can tighten.')
    for hint in hints:
        print('HINT:', hint, flush=True)
    return errors


def engineering_ratchet(root: Path, ratchet: bool) -> None:
    check_production_dependencies(root)
    check_database_redlines(root)
    check_ui_hardcoded_colors(root)
    metrics = scan_main_kotlin(root)
    stored = load_baseline(BASELINE_PATH)
    if stored is None:
        data = baseline_from_metrics(metrics)
        save_baseline(BASELINE_PATH, data)
        print(
            f'INIT baseline: {len(data["file_line_limits"])} Kotlin files, '
            f'{len(data["empty_catch_by_file"])} empty-catch files, '
            f'{len(data["legacy_terms_by_file"])} legacy-term files -> {BASELINE_PATH.relative_to(root)}',
            flush=True,
        )
        stored = data
    errors = check_ratchet_metrics(root, metrics, stored)
    if errors:
        raise ValueError('Ratchet checks failed:\n' + '\n'.join(errors))
    if ratchet:
        tightened = tighten_baseline(stored, metrics)
        save_baseline(BASELINE_PATH, tightened)
        print('RATCHET: baseline tightened.', flush=True)


def check_assets(root: Path) -> int:
    count = 0
    for line in (root / 'design/SHA256SUMS').read_text().splitlines():
        expected, name = line.split(maxsplit=1)
        name = name.lstrip('*')
        path = root / name
        if forbidden(name) or path.is_symlink() or not path.resolve().is_relative_to(root.resolve()):
            raise ValueError('Unsafe asset path: ' + name)
        if not path.is_file() or sha256(path) != expected:
            raise ValueError('Asset missing or modified: ' + name)
        count += 1
    if not count:
        raise ValueError('Asset manifest is empty')
    return count


def quick(root: Path, *, ratchet: bool = False) -> None:
    files = project_files(root)
    docs = [n for n in files if n.endswith('.md')]
    links = check_links(root, docs)
    changed = set(n.decode() for n in git(root, 'diff', '--name-only', '-z', 'HEAD').split(b'\0') if n)
    changed.update(n.decode() for n in git(root, 'ls-files', '--others', '--exclude-standard', '-z').split(b'\0') if n)
    check_whitespace(root, [n for n in docs if n in changed])
    for args in [('diff', '--check', 'HEAD'), ('diff', '--cached', '--check')]:
        result = subprocess.run(['git', '-C', str(root), *args], capture_output=True, text=True)
        if result.returncode:
            # Do not print added line contents from a whitespace diagnostic.
            summary = '\n'.join(line for line in result.stdout.splitlines() if not line.startswith('+'))
            raise ValueError('Git whitespace check failed:\n' + summary)
    assets = check_assets(root)
    engineering_ratchet(root, ratchet=ratchet)
    print(f'PASS quick: {len(docs)} documents, {links} local links, {assets} assets; version paths, ratchet gates and changed whitespace checked.', flush=True)


def environment() -> dict[str, str]:
    env = os.environ.copy()
    env.setdefault('JAVA_HOME', '/opt/homebrew/opt/openjdk@21')
    env.setdefault('ANDROID_HOME', env.get('ANDROID_SDK_ROOT', str(Path.home() / 'Library/Android/sdk')))
    cache = Path(env.get('GRADLE_USER_HOME') or Path.home() / '.gradle').expanduser().resolve()
    env['GRADLE_USER_HOME'] = str(cache)
    required = [Path(env['JAVA_HOME']) / 'bin/java', Path(env['JAVA_HOME']) / 'bin/javac',
                Path(env['ANDROID_HOME']) / 'platforms/android-35/android.jar',
                Path(env['ANDROID_HOME']) / 'build-tools/35.0.1',
                cache / 'caches/modules-2/files-2.1']
    for path in required:
        if not path.exists():
            raise ValueError('Environment missing (no installation attempted): ' + str(path))
    if not any((cache / 'wrapper/dists/gradle-8.9-bin').glob('*/gradle-8.9/lib/gradle-launcher-8.9.jar')):
        raise ValueError('Offline Gradle 8.9 distribution is missing; no download attempted')
    return env


def baseline(root: Path, *, ratchet: bool = False) -> int:
    quick(root, ratchet=ratchet)
    stamp = datetime.now(ZoneInfo('Asia/Shanghai')).strftime('%Y%m%d-%H%M%S-%f')
    report = root / '.engineering/reports' / stamp
    report.mkdir(parents=True)
    summary = {'source_commit': git(root, 'rev-parse', 'HEAD').decode().strip(),
               'python_version': sys.version.split()[0],
               'report': str(report), 'steps': [], 'status': 'running'}
    try:
        env = environment()
        isolated = Path(tempfile.mkdtemp(prefix='bugu-baseline-'))
        summary.update(isolated_directory=str(isolated), java_home=env['JAVA_HOME'], android_home=env['ANDROID_HOME'],
                       gradle_user_home=env.get('GRADLE_USER_HOME'))
        names = [n for n in project_files(root) if not n.endswith('.apk')]
        fingerprint = {n: sha256(root / n) for n in names}
        (report / 'inputs.json').write_text(json.dumps(fingerprint, ensure_ascii=False, indent=2) + '\n')
        for name in names:
            target = isolated / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(root / name, target)
            if sha256(target) != fingerprint[name]:
                raise ValueError('Source changed during copy: ' + name)
        commands = [('check_tools', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools', '-p', 'test_engineering_checks.py']),
                    ('build', ['./gradlew', '--offline', '--no-daemon', ':app:testDebugUnitTest', ':app:assembleDebug', ':app:assembleDebugAndroidTest', ':app:lintDebug']), *SUITES]
        build_ok = True
        for name, command in commands:
            if not build_ok:
                summary['steps'].append({'name': name, 'status': 'not_run', 'reason': 'prerequisite failed'})
                continue
            cwd = isolated / 'android' if name == 'build' else isolated
            started = time.monotonic()
            log = report / (name + '.log')
            with log.open('w') as stream:
                result = subprocess.run(command, cwd=cwd, env=env, stdout=stream, stderr=subprocess.STDOUT)
            status = 'passed' if result.returncode == 0 else 'failed'
            summary['steps'].append({'name': name, 'command': command, 'cwd': str(cwd), 'status': status,
                                     'exit': result.returncode, 'seconds': round(time.monotonic() - started, 2), 'log': str(log)})
            print(f'{status.upper()}: {name}; log: {log}', flush=True)
            if name in {'build', 'check_tools'} and result.returncode:
                build_ok = False
        schema_root = 'android/app/schemas/com.dspro.android.data.notes.NotesDatabase/'
        schema_path = max(
            (name for name in fingerprint if name.startswith(schema_root) and Path(name).stem.isdecimal()),
            key=lambda name: int(Path(name).stem),
            default=None,
        )
        if schema_path in fingerprint and build_ok:
            if sha256(isolated / schema_path) != fingerprint[schema_path]:
                raise ValueError('The generated Room schema differs from the project export')
        if [n for n in project_files(root) if not n.endswith('.apk')] != names or any(sha256(root / n) != digest for n, digest in fingerprint.items()):
            raise ValueError('Project inputs changed during verification; rerun the affected checks')
        apk = isolated / 'android/app/build/outputs/apk/debug/app-debug.apk'
        if apk.is_file():
            summary['apk_sha256'] = sha256(apk)
        test_apk = isolated / 'android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
        if test_apk.is_file():
            summary['test_apk_sha256'] = sha256(test_apk)
        summary['status'] = 'passed' if all(s['status'] == 'passed' for s in summary['steps']) else 'failed'
    except (ValueError, OSError) as error:
        summary.update(status='blocked', reason=str(error))
        print('BLOCKED:', error, flush=True)
    finally:
        (report / 'summary.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2) + '\n')
        print('Report:', report / 'summary.json', flush=True)
    return 0 if summary['status'] == 'passed' else 1


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['quick', 'baseline'])
    parser.add_argument(
        '--ratchet',
        action='store_true',
        help='Tighten tools/check_baseline.json when current metrics are below stored ceilings',
    )
    args = parser.parse_args()
    try:
        if args.mode == 'quick':
            quick(ROOT, ratchet=args.ratchet)
            return 0
        return baseline(ROOT, ratchet=args.ratchet)
    except (ValueError, OSError) as error:
        print('FAILED:', error, file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
