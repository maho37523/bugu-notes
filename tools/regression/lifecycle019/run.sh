set -eu
project_dir=$(cd "$(dirname "$0")/../../.." && pwd)
cd "$project_dir"
fixtures="$project_dir/tools/regression/lifecycle019"
run_dir=$(mktemp -d "${TMPDIR:-/tmp}/dspro-lifecycle-check.XXXXXX")
trap 'rm -rf "$run_dir"' EXIT
java_dir="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}/bin"
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
lookup() { find "$cache" -name "$1" | head -1; }
stdlib=$(lookup kotlin-stdlib-2.0.21.jar)
coroutines=$(lookup kotlinx-coroutines-core-jvm-1.9.0.jar)
gson=$(lookup gson-2.10.1.jar)
sqlite=$(lookup sqlite-jdbc-3.41.2.2.jar)
compiler="$(lookup kotlin-compiler-embeddable-2.0.21.jar):$stdlib:$(lookup trove4j-*.jar):$coroutines:$(lookup annotations-13.0.jar)"
source_dir=android/app/src/main/java/com/dspro/android/data/notes
python3 - "$run_dir/schema.sql" "$run_dir/ProductionMigrations.kt" <<'PY'
from pathlib import Path
import re,sys
source=Path('android/app/build/generated/ksp/debug/java/com/dspro/android/data/notes/NotesDatabase_Impl.java').read_text()
sqls=re.findall(r'db.execSQL\("(CREATE [^"]+)"\)',source)
if not any('temporary_chat_drafts' in s for s in sqls):
 migration=Path('android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt').read_text().split('val MIGRATION_6_7',1)[1].split('fun create',1)[0]
 sqls+=re.findall(r'db.execSQL\("([^"]+)"\)',migration)
Path(sys.argv[1]).write_text('\n'.join(sql+';' for sql in sqls))
# Execute the exact migration bodies in the JDBC harness using the same SQLite interface.
production = Path('android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt').read_text()
body = production.split('private val MIGRATION_1_2', 1)[1].split('        fun create(', 1)[0]
chain = ', '.join(f'MIGRATION_{i}_{i+1}' for i in range(1, 15))
Path(sys.argv[2]).write_text('''package com.dspro.android.data.notes
import androidx.sqlite.db.SupportSQLiteDatabase
private abstract class Migration(val start: Int, val end: Int) {
    abstract fun migrate(db: SupportSQLiteDatabase)
}
private val MIGRATION_1_2''' + body.replace('        val MIGRATION_', '        private val MIGRATION_') + f'''
internal fun migrateForRegression(db: SupportSQLiteDatabase, from: Int, to: Int) {{
    val chain = listOf({chain})
    for (version in from until to) chain.single {{ it.start == version && it.end == version + 1 }}.migrate(db)
}}
''')

PY
mkdir -p "$run_dir/classes"
"$java_dir/javac" -cp "$gson" -d "$run_dir/classes" "$fixtures/JSONObject.java" "$fixtures/JSONArray.java" "$source_dir/BackupZipCodec.java"
"$java_dir/java" -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -java-parameters -no-stdlib -no-reflect -classpath "$run_dir/classes:$stdlib:$coroutines:$gson:$sqlite" -d "$run_dir/classes" "$run_dir/ProductionMigrations.kt" "$fixtures"/*.kt "$source_dir/FolderScopeMigration.kt" "$source_dir/LegacyNoteCollaborations.kt" "$source_dir/NotesEntities.kt" "$source_dir/AttachmentDao.kt" "$source_dir/NotesDao.kt" "$source_dir/ChatDao.kt" "$source_dir/ProjectsDao.kt" "$source_dir/MemoryDao.kt" "$source_dir/MemoryRepository.kt" "$source_dir/NoteAttachmentMarkdown.kt" "$source_dir/NoteReminderSchedule.kt" "$source_dir/NotesRepository.kt" "$source_dir/BlackHoleCapture.kt" "$source_dir/NoteCardUiModel.kt" "$source_dir/../../distill/GeneratedNoteText.kt" "$source_dir/../../ai/ChaosDerived.kt" "$source_dir/../../ai/ChaosText.kt" "$source_dir/../../distill/UnifiedNotePayload.kt" "$source_dir/../../distill/NoteDistillTasks.kt" "$source_dir/ChatRepository.kt" "$source_dir/ProjectsRepository.kt" "$source_dir/WorkspaceSearchService.kt" "$source_dir/WorkspaceHarnessService.kt" android/app/src/main/java/com/dspro/android/data/WorkspaceHarnessProtocol.kt android/app/src/main/java/com/dspro/android/data/AgentToolStreamFilter.kt android/app/src/main/java/com/dspro/android/data/InspirationTitle.kt "$source_dir/ContextSnapshotService.kt" "$source_dir/BackupService.kt" "$source_dir/BackupPayload.kt" "$source_dir/AttachmentTransfer.kt" "$source_dir/AttachmentRecovery.kt" android/app/src/main/java/com/dspro/android/data/Models.kt android/app/src/main/java/com/dspro/android/data/ConversationSettings.kt
"$java_dir/java" -cp "$run_dir/classes:$stdlib:$coroutines:$gson:$sqlite" com.dspro.android.data.notes.TestKt "$run_dir/schema.sql"
