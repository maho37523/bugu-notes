"""Static UI branch checks; complements device interaction regression."""
from pathlib import Path
import sys
root = Path(sys.argv[1]) if len(sys.argv)>1 else Path('android/app/src/main/java/com/dspro/android/ui')
def read(name):
    p=root/name
    return (p if p.exists() else root/Path(name).name).read_text()
a=read('DshApp.kt'); l=read('LibraryScreen.kt'); e=read('notes/NoteEditorScreen.kt'); m=read('MarkdownParser.kt'); folders=read('WorkspaceFolderTree.kt')
checks={
 'F1 shared ancestor validation': 'MoveLocationDialog(' in e and 'path(folder.id)?.none { it.archivedAt != null' in folders and 'if (!visited.add(next)) return null' in folders,
 'F2 explicit folder argument': 'onFolderAction = onFolderAction, onNewFolder = onNewFolder' in l,
 'F3 trash click restores': l.count('if (section == LibrarySection.Trash) ContentAction.Restore else ContentAction.Unarchive')==2,
 'F4 resume validates note': 'note != null && note.projectId == project && note.deletedAt == null && note.archivedAt == null' in a,
 'F5 sidebar remembers mode': 'if (screen == Screen.Chat) creationWasChat = editingNoteId == null' in a,
 'F6 paragraph stops at rule': '!Regex("^ {0,3}(?:(?:' in m,
}
for name,ok in checks.items(): print(('PASS ' if ok else 'FAIL ')+name)
raise SystemExit(0 if all(checks.values()) else 1)
