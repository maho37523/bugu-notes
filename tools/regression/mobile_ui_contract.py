"""Static UI branch checks; complements device interaction regression."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
ui = root / 'android/app/src/main/java/com/dspro/android/ui'


def read(name: str) -> str:
    path = ui / name
    return path.read_text(encoding='utf-8')


dsh = read('DshApp.kt')
library = read('LibraryScreen.kt')
editor = read('notes/NoteEditorScreen.kt')
markdown = read('MarkdownParser.kt')
folders = read('WorkspaceFolderTree.kt')
notes_repo = (root / 'android/app/src/main/java/com/dspro/android/data/notes/NotesRepository.kt').read_text()

checks = {
    'F1 shared ancestor validation': 'MoveLocationDialog(' in editor and 'path(folder.id)?.none { it.archivedAt != null' in folders and 'if (!visited.add(next)) return null' in folders,
    'F2 explicit folder argument': 'onFolderAction = onFolderAction, onNewFolder = onNewFolder' in library,
    'F3 trash click restores': library.count('if (section == LibrarySection.Trash) ContentAction.Restore else ContentAction.Unarchive') == 2,
    'F4 resume validates note': 'reminderNoteActive' in notes_repo and 'reminderNoteActive(it.id)' in dsh,
    'F5 sidebar remembers mode': 'openSettings(from: Screen = screen)' in read('DshNavState.kt'),
    'F6 paragraph stops at rule': '!Regex("^ {0,3}(?:(?:' in markdown,
}
for name, ok in checks.items():
    print(('PASS ' if ok else 'FAIL ') + name)
raise SystemExit(0 if all(checks.values()) else 1)