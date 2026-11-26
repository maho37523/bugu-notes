"""Offline navigation wiring checks; complements, but does not replace touch tests."""
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[2]
app = root / 'android/app/src/main/java/com/dspro/android/ui'
dsh = (app / 'DshApp.kt').read_text()
nav_state = (app / 'DshNavState.kt').read_text()

checks = {
    'tag management remains reachable': 'WorkspaceSidebarItem.Chats, WorkspaceSidebarItem.Categories)' not in dsh,
    'creation restores previous mode': 'fun returnFromContent()' in dsh and 'restoreLocation(previous)' in dsh and 'sourceFrames' in dsh,
    'system back uses connection origin': 'Screen.Api -> connectionBack' in dsh and 'restoreSettingsDestination' in dsh,
    'toolbar back uses connection origin': 'restoreSettingsDestination(connectionBack)' in dsh,
    'save keeps connection return target': 'onSaved = {' in dsh and 'toast("连接设置已更新")' in dsh,
    'settings entry records origin': 'connectionBack = Screen.Settings; screen = Screen.Api' in dsh,
    'composer entry records origin': 'connectionBack = Screen.StandaloneChat; screen = Screen.Api' in dsh,
    'sidebar settings remembers prior screen': 'settingsBack = from' in nav_state and 'openSettings(from: Screen = screen)' in nav_state,
}
for name, ok in checks.items():
    print(('PASS ' if ok else 'FAIL ') + name)
raise SystemExit(0 if all(checks.values()) else 1)