set -eu
project_dir=$(cd "$(dirname "$0")/../../.." && pwd)
cd "$project_dir"
# shellcheck source=tools/regression/ensure_java21.sh
source "$project_dir/tools/regression/ensure_java21.sh"
ensure_java21
java_dir="$JAVA_HOME/bin"

fixtures="$project_dir/tools/regression/lifecycle019"
run_dir=$(mktemp -d "${TMPDIR:-/tmp}/dspro-lifecycle-check.XXXXXX")
trap 'rm -rf "$run_dir"' EXIT
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
lookup() { find "$cache" -name "$1" | head -1; }
stdlib=$(lookup kotlin-stdlib-2.0.21.jar)
coroutines=$(lookup kotlinx-coroutines-core-jvm-1.9.0.jar)
gson=$(lookup gson-2.10.1.jar)
sqlite=$(lookup sqlite-jdbc-3.41.2.2.jar)
compiler="$(lookup kotlin-compiler-embeddable-2.0.21.jar):$stdlib:$(lookup trove4j-*.jar):$coroutines:$(lookup annotations-13.0.jar)"

if [[ ! -f android/app/build/generated/ksp/debug/java/com/dspro/android/data/notes/NotesDatabase_Impl.java ]]; then
  (cd android && ./gradlew --offline --no-daemon :app:kspDebugKotlin) \
    || (cd android && ./gradlew --no-daemon :app:kspDebugKotlin)
fi

python3 - "$run_dir/schema.sql" "$run_dir/ProductionMigrations.kt" "$run_dir/src" <<'PY'
from pathlib import Path
import re
import sys

root = Path('.')
schema_out, migration_out, src_out = (Path(p) for p in sys.argv[1:4])
src_out.mkdir(parents=True, exist_ok=True)
manifest = Path('tools/regression/lifecycle019/harness_sources.txt').read_text().splitlines()

source = Path('android/app/build/generated/ksp/debug/java/com/dspro/android/data/notes/NotesDatabase_Impl.java').read_text()
sqls = re.findall(r'db.execSQL\("(CREATE [^"]+)"\)', source)
if not any('temporary_chat_drafts' in s for s in sqls):
    migration = Path('android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt').read_text()
    chunk = migration.split('val MIGRATION_6_7', 1)[1].split('fun create', 1)[0]
    sqls += re.findall(r'db\.execSQL\("([^"]+)"\)', chunk)
schema_out.write_text('\n'.join(sql + ';' for sql in sqls))

production = Path('android/app/src/main/java/com/dspro/android/data/notes/NotesDatabase.kt').read_text()
schema = int(re.search(r'const val SCHEMA_VERSION = (\d+)', production).group(1))
body = production.split('private val MIGRATION_1_2', 1)[1].split('        fun create(', 1)[0]
chain = ', '.join(f'MIGRATION_{i}_{i + 1}' for i in range(1, schema))
migration_out.write_text('''package com.dspro.android.data.notes
import androidx.sqlite.db.SupportSQLiteDatabase
private abstract class Migration(val start: Int, val end: Int) {
    abstract fun migrate(db: SupportSQLiteDatabase)
}
private val MIGRATION_1_2''' + body.replace('        val MIGRATION_', '        private val MIGRATION_') + f'''
internal fun migrateForRegression(db: SupportSQLiteDatabase, from: Int, to: Int) {{
    val chain = listOf({chain})
    for (version in from until to) chain.single {{ it.start == version && it.end == version + 1 }}.migrate(db)
}}
internal val REGRESSION_SCHEMA_VERSION = {schema}
''')

for line in manifest:
    line = line.strip()
    if not line or line.startswith('#'):
        continue
    path = root / line
    if not path.is_file():
        raise SystemExit(f'harness source missing: {line}')
    rel = path.relative_to(root / 'android/app/src/main/java')
    dest = src_out / rel
    dest.parent.mkdir(parents=True, exist_ok=True)
    text = path.read_text(encoding='utf-8')
    text = text.replace('NotesDatabase.SCHEMA_VERSION', 'REGRESSION_SCHEMA_VERSION')
    dest.write_text(text, encoding='utf-8')
PY

mkdir -p "$run_dir/classes"
harness_sources=()
while IFS= read -r file; do
  harness_sources+=("$file")
done < <(find "$run_dir/src" -name '*.kt' | sort)
"$java_dir/javac" -cp "$gson" -d "$run_dir/classes" \
  "$fixtures/JSONObject.java" "$fixtures/JSONArray.java" \
  android/app/src/main/java/com/dspro/android/data/notes/BackupZipCodec.java
# Kotlin Android stubs compile with fixture sources below.
compile_cp="$run_dir/classes:$stdlib:$coroutines:$gson:$sqlite"
"$java_dir/java" -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -java-parameters \
  -no-stdlib -no-reflect -classpath "$compile_cp" -d "$run_dir/classes" \
  "$run_dir/ProductionMigrations.kt" "${harness_sources[@]}" "$fixtures"/*.kt
"$java_dir/java" -cp "$compile_cp:$run_dir/classes" com.dspro.android.data.notes.TestKt "$run_dir/schema.sql"