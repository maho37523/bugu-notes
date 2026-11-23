"""Offline navigation wiring checks; complements, but does not replace touch tests."""
from pathlib import Path
import re
import sys
s = Path(sys.argv[1] if len(sys.argv) > 1 else 'android/app/src/main/java/com/dspro/android/ui/DshApp.kt').read_text()
checks = {
 'tag management remains reachable': 'WorkspaceSidebarItem.Chats, WorkspaceSidebarItem.Categories)' not in s,
 'creation restores previous mode': 'if (creationWasChat) openCreationChat() else openCreationEditor()' in s and 'creationWasChat = editingNoteId == null' in s,
 'system back uses connection origin': 'Screen.Api -> connectionBack' in s,
 'toolbar back uses connection origin': 'onBack = { screen = connectionBack }' in s,
 'save uses connection origin': 'screen = connectionBack\n                                    toast("连接设置已保存")' in s,
 'settings entry records origin': 'onApi = { connectionBack = Screen.Settings; screen = Screen.Api }' in s,
 'composer entry records origin': bool(re.search(r'onConfigure = \{ (?:workspaceChange \{ )?modelPickerConnections = null; connectionBack = Screen.Chat; screen = Screen.Api \}', s)),
}
for name, ok in checks.items(): print(('PASS ' if ok else 'FAIL ') + name)
raise SystemExit(0 if all(checks.values()) else 1)
