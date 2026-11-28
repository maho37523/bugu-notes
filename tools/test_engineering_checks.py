"""Negative checks for the engineering guardrails; only temporary synthetic files."""
import hashlib
import contextlib
import io
import json
from pathlib import Path
import subprocess
import shutil
import tempfile
import unittest
from unittest.mock import call, patch

import check
import delivery
import android_runtime


class Guardrails(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name).resolve()

    def write(self, name, content):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        return path

    def test_links_accept_chinese_anchors_and_ignore_code_and_web(self):
        self.write('docs/a.md', '[章节](b.md#r01来源)\n[图](../image.png)\n[外链](https://example.invalid)\n```md\n[示例](absent.md)\n```\n')
        self.write('docs/b.md', '# R01：来源\n')
        self.write('image.png', 'synthetic')
        self.assertEqual(check.check_links(self.root, ['docs/a.md']), 2)

    def test_broken_link_and_anchor_fail(self):
        for content in ['[错误](missing.md)\n', '[错误](a.md#missing)\n']:
            self.write('a.md', content)
            with self.assertRaises(ValueError):
                check.check_links(self.root, ['a.md'])

    def test_outside_link_is_rejected(self):
        self.write('a.md', '[外部](../outside.md)\n')
        with self.assertRaises(ValueError):
            check.check_links(self.root, ['a.md'])

    def test_duplicate_heading_anchors(self):
        self.assertEqual(check.anchors('# 标题\n## 标题\n'), {'标题', '标题-1'})

    def test_modified_and_empty_asset_manifest_fail(self):
        content = self.write('asset.png', 'original')
        digest = hashlib.sha256(content.read_bytes()).hexdigest()
        self.write('design/SHA256SUMS', f'{digest}  asset.png\n')
        self.assertEqual(check.check_assets(self.root), 1)
        content.write_text('modified')
        with self.assertRaises(ValueError):
            check.check_assets(self.root)
        self.write('design/SHA256SUMS', '')
        with self.assertRaises(ValueError):
            check.check_assets(self.root)

    def test_whitespace_and_missing_newline_fail(self):
        for content in ['hello \n', 'hello']:
            self.write('a.md', content)
            with self.assertRaises(ValueError):
                check.check_whitespace(self.root, ['a.md'])

    def test_private_and_generated_paths(self):
        for name in ['.env', 'android/local.properties', 'x.jks', 'user.db-wal',
                     'android/app/build/a', '.engineering/private', '../outside']:
            self.assertTrue(check.forbidden(name), name)
        self.assertFalse(check.forbidden('android/Bugu-Notes-v0.2.1-debug.apk'))
        self.assertFalse(check.forbidden('android/app/src/main/java/ApiConfig.kt'))

    def test_tracked_private_file_is_rejected_before_reading(self):
        with patch('check.git', return_value=b'.env\0'):
            with self.assertRaisesRegex(ValueError, 'Private/generated'):
                check.project_files(self.root)

    def test_only_project_skill_instructions_and_metadata_are_allowed(self):
        for skill in ['intake', 'feature', 'bugfix', 'review', 'research']:
            for leaf in ['SKILL.md', 'agents/openai.yaml']:
                name = f'.agents/skills/{skill}/{leaf}'
                self.write(name, 'synthetic\n')
                with patch('check.git', return_value=name.encode() + b'\0'):
                    self.assertEqual(check.project_files(self.root), [name])
        for name in ['.agents/private', '.agents/skills/other/SKILL.md',
                     '.agents/skills/research/.env', '.agents/skills/research/user.db',
                     '.agents/skills/research/agents/secrets.yaml',
                     '.agents/skills/intake/.env', '.agents/skills/intake/user.db',
                     '.agents/skills/intake/agents/secrets.yaml',
                     '.agents/skills/intake/references/SKILL.md',
                     'nested/.agents/skills/intake/SKILL.md',
                     '.agents/skills/intake/../feature/SKILL.md',
                     '.codex/skills/intake/SKILL.md']:
            with patch('check.git', return_value=name.encode() + b'\0'):
                with self.assertRaisesRegex(ValueError, 'Private/generated'):
                    check.project_files(self.root)
        link = self.root / '.agents/skills/intake/SKILL.md'
        link.unlink()
        link.symlink_to(self.write('outside.md', 'synthetic\n'))
        with patch('check.git', return_value=b'.agents/skills/intake/SKILL.md\0'):
            with self.assertRaisesRegex(ValueError, 'Symlink/outside'):
                check.project_files(self.root)

    def test_unauthorized_production_dependency_fails(self):
        gradle = self.write(
            'android/app/build.gradle.kts',
            'dependencies {\n    implementation("com.evil:lib:1.0")\n}\n',
        )
        with self.assertRaisesRegex(ValueError, 'unauthorized production dependency'):
            check.check_production_dependencies(self.root)

    def test_fallback_migration_api_fails(self):
        kt = self.write(
            'android/app/src/main/java/Demo.kt',
            'fun x() { fallbackToDestructiveMigration() }\n',
        )
        with self.assertRaisesRegex(ValueError, 'fallbackToDestructiveMigration'):
            check.check_database_redlines(self.root)

    def test_new_oversized_file_fails_without_baseline_entry(self):
        metrics = {
            'android/app/src/main/java/Big.kt': {'lines': 701, 'empty_catch': 0, 'legacy_terms': 0},
        }
        stored = {'file_line_limits': {}, 'empty_catch_by_file': {}, 'legacy_terms_by_file': {}}
        errors = check.check_ratchet_metrics(self.root, metrics, stored)
        self.assertTrue(any('701 lines exceeds new-file cap' in item for item in errors))

    def test_missing_offline_distribution_cannot_pass(self):
        for name in ['jdk/bin/java', 'jdk/bin/javac', 'sdk/platforms/android-35/android.jar']:
            self.write(name, 'synthetic')
        (self.root / 'sdk/build-tools/35.0.1').mkdir(parents=True)
        (self.root / '.gradle/caches/modules-2/files-2.1').mkdir(parents=True)
        with patch('check.Path.home', return_value=self.root):
            with patch.dict('os.environ', {'JAVA_HOME': str(self.root / 'jdk'), 'ANDROID_HOME': str(self.root / 'sdk')}, clear=True):
                with self.assertRaisesRegex(ValueError, 'Offline Gradle'):
                    check.environment()

    def test_failed_build_skips_dependent_suites_and_returns_failure(self):
        self.write('a.md', '# Synthetic\n')
        calls = []
        def fake_run(command, **kwargs):
            calls.append(command)
            return subprocess.CompletedProcess(command, 1 if './gradlew' in command else 0)
        def fake_git(root, *args):
            return b'synthetic-source\n' if args == ('rev-parse', 'HEAD') else b''
        with contextlib.redirect_stdout(io.StringIO()), patch('check.quick'), patch('check.environment', return_value={'JAVA_HOME': 'synthetic', 'ANDROID_HOME': 'synthetic'}), patch('check.project_files', return_value=['a.md']), patch('check.git', side_effect=fake_git), patch('check.subprocess.run', side_effect=fake_run):
            self.assertEqual(check.baseline(self.root), 1)
        self.assertEqual(len(calls), 2)
        summary = json.loads(next((self.root / '.engineering/reports').glob('*/summary.json')).read_text())
        self.assertEqual(summary['status'], 'failed')
        self.assertTrue(all(s['status'] == 'not_run' for s in summary['steps'][2:]))
        # This synthetic isolated directory contains only a.md; clean the fixture.
        shutil.rmtree(summary['isolated_directory'])

    def test_delivery_blocks_when_gradle_fails(self):
        calls = []

        def fake_run(command, **kwargs):
            calls.append(command)
            if command and command[0].endswith('gradlew'):
                return subprocess.CompletedProcess(command, 1)
            return subprocess.CompletedProcess(command, 0)

        with patch.object(delivery, 'resolve_java_home', return_value=Path('/tmp/synthetic-jdk21')):
            with patch('delivery.subprocess.run', side_effect=fake_run):
                self.assertEqual(delivery.deliver(offline=True, quick_only=False, runtime=False), 1)
        joined = [' '.join(c) for c in calls]
        self.assertFalse(any('migration019' in cmd for cmd in joined))

    def test_quick_only_does_not_run_regressions(self):
        calls = []

        def fake_run(command, **kwargs):
            calls.append(command)
            return subprocess.CompletedProcess(command, 0)

        with patch('delivery.subprocess.run', side_effect=fake_run):
            delivery.deliver(offline=False, quick_only=True, runtime=False)
        self.assertEqual(len(calls), 1)
        self.assertIn('quick', calls[0])

    def test_runtime_failure_keeps_deterministic_pass(self):
        def fake_run(command, **kwargs):
            return subprocess.CompletedProcess(command, int(command[-2:] == ['verify', 'core']))

        output = io.StringIO()
        with (
            contextlib.redirect_stdout(output),
            patch.object(delivery, 'resolve_java_home', return_value=self.root),
            patch('delivery.subprocess.run', side_effect=fake_run),
        ):
            self.assertEqual(delivery.deliver(offline=True, quick_only=False, runtime=True), 1)
        self.assertIn('DELIVERY: PASS (deterministic only)', output.getvalue())
        self.assertIn('RUNTIME: FAIL', output.getvalue())

    def test_runtime_wrapper_forwards_subcommand(self):
        result = subprocess.run(
            ['bash', 'tools/dev_verify.sh', 'runtime', 'observe', 'logcat', '--help'],
            cwd=delivery.ROOT, capture_output=True, text=True, check=True,
        )
        self.assertIn('--output', result.stdout)

    def test_runtime_logcat_uses_requested_output(self):
        output = self.root / 'logcat.txt'
        with (
            contextlib.redirect_stdout(io.StringIO()),
            patch.object(android_runtime, 'resolve_sdk', return_value=self.root),
            patch.object(android_runtime, 'connect_session') as connect,
        ):
            self.assertEqual(android_runtime.main(['observe', 'logcat', '--output', str(output)]), 0)
        self.assertEqual(
            connect.return_value.method_calls,
            [call.verify_smoke_identity(), call.logcat_dump(output)],
        )

    def test_offline_device_is_not_smoke_serial(self):
        with patch.object(android_runtime, 'adb_devices', return_value={'10.0.0.5:5555': 'offline'}):
            self.assertIsNone(android_runtime.pick_smoke_serial(Path('/tmp/synthetic-adb'), android_runtime.DEFAULT_AVD))

    def test_runtime_refuses_non_bugusmoke_avd_name(self):
        with self.assertRaises(android_runtime.AndroidRuntimeError):
            android_runtime.ensure_avd(Path('/tmp/synthetic-sdk'), 'DshPhone34')


if __name__ == '__main__':
    unittest.main()
