"""Phase 04C: retired Dsh chrome must not reappear outside the theme bridge."""
from __future__ import annotations

from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'dspro' / 'android'

FORBIDDEN = {
    'DshTab': 'PaperUnderlineTab',
    'DshPill': 'PaperMetaChip',
    'DshSheetShape': 'PaperTokens.SheetShape',
}
ALLOW_FILES = {'Theme.kt'}

failures: list[str] = []
for path in sorted(UI.rglob('*.kt')):
    if path.name in ALLOW_FILES:
        continue
    text = path.read_text(encoding='utf-8')
    for token, replacement in FORBIDDEN.items():
        if token in text:
            rel = path.relative_to(ROOT)
            failures.append(f'{rel}: found {token}; use {replacement}')

if failures:
    for line in failures:
        print('FAIL ' + line)
    raise SystemExit(1)

print('PASS paper_experience_contract: no resurrected DshTab/DshPill/DshSheetShape in production UI')
raise SystemExit(0)