"""Compare production migration SQL with the fresh Room schema."""
from pathlib import Path
import json
import re
import sqlite3

ROOT = Path(__file__).resolve().parents[2]
base = ROOT / 'android/app/src/main/java/com/dspro/android/data/notes'
NOTES_DB_SOURCE = (base / 'NotesDatabase.kt').read_text()


def migration_exec_sqls(source: str, start: int, end: int) -> list[str]:
    """Extract production db.execSQL statements for one Migration object."""
    key = f'val MIGRATION_{start}_{end}'
    chunk = source.split(key, 1)[1]
    nxt = re.search(r'\n\s*val MIGRATION_\d+_\d+|\n\s*fun create\b', chunk)
    chunk = chunk[:nxt.start()] if nxt else chunk.split('fun create', 1)[0]
    sqls: list[str] = []
    pattern = re.compile(
        r'db\.execSQL\(\s*(?:"([^"]+)"|""([\s\S]*?)"""\s*(?:\.trimIndent\(\))?\s*,?\s*)\)',
    )
    for match in pattern.finditer(chunk):
        sql = match.group(1) or match.group(2).strip()
        sqls.append(sql)
    return sqls


generated = (ROOT / 'android/app/build/generated/ksp/debug/java/com/dspro/android/data/notes/NotesDatabase_Impl.java').read_text()
ddls = re.findall(r'db.execSQL\("(CREATE [^"]+)"\)', generated)
assert any('temporary_chat_drafts' in ddl for ddl in ddls), 'Build the current Room schema first'
schema_dir = ROOT / 'android/app/schemas/com.dspro.android.data.notes.NotesDatabase'
source = NOTES_DB_SOURCE


def room_schema(db, version):
    for entity in json.loads((schema_dir / f'{version}.json').read_text())['database']['entities']:
        for sql in [entity['createSql'], *(i['createSql'] for i in entity['indices'])]:
            db.execute(sql.replace('${TABLE_NAME}', entity['tableName']))

chaos_columns = ('isChaosEntry', 'mediaType', 'localMediaUri', 'distilledCollagePath', 'summary80',
                 'derivedJson', 'contentHash', 'distillStatus')

fresh, upgraded = sqlite3.connect(':memory:'), sqlite3.connect(':memory:')
for ddl in ddls:
    fresh.execute(ddl)
    if 'temporary_chat_drafts' in ddl or 'index_notes_archivedAt' in ddl or 'note_reminders' in ddl or 'index_chat_sessions_boundNoteId' in ddl:
        continue
    old = ddl.replace(', `boundNoteId` TEXT DEFAULT NULL', '')
    for field in ('generationSettings', 'protocolTarget', 'attemptId', 'failureReason'):
        old = old.replace(f', `{field}` TEXT', '')
    if 'CREATE TABLE' in ddl and '`notes`' in ddl:
        old = old.replace(', `archivedAt` INTEGER', '')
        for field in (*chaos_columns, 'distillError', 'isDeleted'):
            old = re.sub(rf', `{field}` [^,)]*', '', old)
    if 'CREATE TABLE' in ddl and '`chat_sessions`' in ddl:
        old = old.replace(', `folderId` TEXT', '').replace(', `deletedAt` INTEGER', '')
    if 'CREATE TABLE' in ddl and '`chat_messages`' in ddl:
        old = old.replace(", `sourcesJson` TEXT NOT NULL DEFAULT '[]'", '').replace(", `queriesJson` TEXT NOT NULL DEFAULT '[]'", '')
    if '`projects`' in old:
        old = old.replace(', `knowledgeFolderId` TEXT', '').replace(", `knowledgeExcludedIdsJson` TEXT NOT NULL DEFAULT '[]'", '')
    upgraded.execute(old)
upgraded.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES('n','标题','第一行\n第二行',0,1,2)")
upgraded.execute("INSERT INTO chat_sessions(id,title,createdAt,updatedAt,archivedAt,titleManuallySet) VALUES(8,'手动对话',1,2,3,1)")
upgraded.execute("INSERT INTO chat_messages(id,sessionId,role,text,status,time,createdAt,contextSnapshot) VALUES(9,8,'user','原始内容','done','12:00',1,'snapshot')")
upgraded.execute("INSERT INTO chat_drafts(sessionId,text,selectedNoteIdsJson,pendingAttachmentsJson,updatedAt) VALUES(8,'待发送','[\"n\"]','[]',4)")
source = (base / 'NotesDatabase.kt').read_text().split('val MIGRATION_6_7', 1)[1].split('fun create', 1)[0]
for sql in re.findall(r'db.execSQL\("([^"]+)"\)', source):
    upgraded.execute(sql)
tables = [row[0] for row in fresh.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'room_master_table'")]
def columns(db, table):
    return {row[1]: row[2:6] for row in db.execute(f'PRAGMA table_info(`{table}`)')}

def indexes(db, table):
    return {row[1]: (row[2], tuple(r[2] for r in db.execute(f'PRAGMA index_info(`{row[1]}`)'))) for row in db.execute(f'PRAGMA index_list(`{table}`)')}

for table in tables:
    assert columns(fresh, table) == columns(upgraded, table), table
    assert indexes(fresh, table) == indexes(upgraded, table), table
assert upgraded.execute('SELECT title,content,archivedAt FROM notes').fetchone() == ('标题', '第一行\n第二行', None)
assert upgraded.execute('SELECT title,titleManuallySet,archivedAt,folderId,deletedAt FROM chat_sessions').fetchone() == ('手动对话',1,3,None,None)
assert upgraded.execute('SELECT text,contextSnapshot FROM chat_messages').fetchone() == ('原始内容','snapshot')
assert upgraded.execute('SELECT sourcesJson,queriesJson FROM chat_messages').fetchone() == ('[]','[]')
assert upgraded.execute('SELECT text,selectedNoteIdsJson FROM chat_drafts').fetchone() == ('待发送','["n"]')
assert upgraded.execute('SELECT COUNT(*) FROM temporary_chat_drafts').fetchone() == (0,)
print('PASS: actual additive SQL from synthetic v6/current-folder DDL matches fresh schema15, preserves records and initializes source/knowledge metadata')

# Explicit additive schema-9→10 check, independent of synthetic legacy folder shape.
v9 = sqlite3.connect(':memory:')
for ddl in ddls:
    v9.execute(ddl.replace(', `knowledgeFolderId` TEXT', '').replace(", `knowledgeExcludedIdsJson` TEXT NOT NULL DEFAULT '[]'", ''))
v9.execute("INSERT INTO projects(id,name,icon,color,instructions,memoryMode,createdAt,updatedAt) VALUES('p','kept','folder',7,'rules','project_only',1,2)")
v9.execute("INSERT INTO notes(id,title,content,projectId,pinned,createdAt,updatedAt) VALUES('n','kept','raw\ncharacters','p',0,1,2)")
v9.execute("INSERT INTO note_revisions(id,noteId,content,createdAt,reason,name,version,kind) VALUES('r','n','old body',1,'manual','formal',1,'manual')")
v9.execute("INSERT INTO attachments(id,ownerType,ownerId,name,mime,localPath,size,createdAt) VALUES('a','note','n','kept.bin','application/octet-stream','synthetic/path',4,1)")
protected = {table: v9.execute(f'SELECT * FROM `{table}`').fetchall() for table in ('notes','note_revisions','attachments')}
project_before = v9.execute('SELECT id,name,icon,color,instructions,memoryMode,createdAt,updatedAt FROM projects').fetchall()
v9_source = (base/'NotesDatabase.kt').read_text().split('val MIGRATION_9_10',1)[1].split('fun create',1)[0]
for sql in re.findall(r'db.execSQL\("([^"]+)"\)', v9_source.split('val MIGRATION_11_12', 1)[0]):
    v9.execute(sql)
assert v9.execute('SELECT knowledgeFolderId,knowledgeExcludedIdsJson FROM projects').fetchone() == (None,'[]')
assert v9.execute('SELECT id,name,icon,color,instructions,memoryMode,createdAt,updatedAt FROM projects').fetchall() == project_before
for table, records in protected.items():
    assert v9.execute(f'SELECT * FROM `{table}`').fetchall() == records
assert {row[1]:row[2:6] for row in v9.execute('PRAGMA table_info(projects)')} == {row[1]:row[2:6] for row in fresh.execute('PRAGMA table_info(projects)')}
print('PASS: actual additive schema9→10 SQL preserves project/note/revision/attachment records and matches fresh project schema with null/[] defaults')

v10 = sqlite3.connect(':memory:')
for ddl in ddls:
    if 'note_reminders' in ddl or 'index_chat_sessions_boundNoteId' in ddl:
        continue
    ddl = ddl.replace(', `boundNoteId` TEXT DEFAULT NULL', '')
    for field in ('generationSettings', 'protocolTarget', 'attemptId', 'failureReason'):
        ddl = ddl.replace(f', `{field}` TEXT', '')
    v10.execute(ddl)
v10.execute("INSERT INTO chat_sessions(id,title,createdAt,updatedAt) VALUES(7,'old',1,1)")
v10.execute("INSERT INTO chat_messages(id,sessionId,role,text,reasoning,status,time,createdAt) VALUES(9,7,'assistant','kept','legacy','done','09:00',2)")
source_11 = (base/'NotesDatabase.kt').read_text().split('val MIGRATION_10_11',1)[1].split('val MIGRATION_9_10',1)[0]
for sql in re.findall(r'db.execSQL\("([^"]+)"\)', source_11):
    v10.execute(sql)
assert v10.execute('SELECT generationSettings FROM chat_sessions').fetchone() == (None,)
assert v10.execute('SELECT text,reasoning,protocolTarget,attemptId,failureReason FROM chat_messages').fetchone() == ('kept','legacy',None,None,None)
assert v10.execute('SELECT COUNT(*) FROM note_reminders').fetchone() == (0,)
for table in ('chat_sessions', 'chat_messages', 'note_reminders'):
    assert {k: v for k, v in columns(fresh, table).items() if k != 'boundNoteId'} == columns(v10, table)
    assert {k: v for k, v in indexes(fresh, table).items() if k != 'index_chat_sessions_boundNoteId'} == indexes(v10, table)
print('PASS: actual schema10→11 SQL preserves legacy replies, defaults metadata, and adds an empty reminders table')

# Use the real prior Room export and the exact production DDL, including the declared default.

v11 = sqlite3.connect(':memory:')
room_schema(v11, 11)
fresh12 = sqlite3.connect(':memory:')
room_schema(fresh12, 12)
v11.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES('n','existing','body',0,1,2)")
v11.execute("INSERT INTO chat_sessions(id,title,createdAt,updatedAt) VALUES(1,'independent',1,2)")
v11.execute("INSERT INTO chat_messages(id,sessionId,role,text,status,time,createdAt) VALUES(2,1,'user','kept','done','09:00',3)")
before = {table: v11.execute(f'SELECT * FROM {table}').fetchall() for table in ('notes','chat_sessions','chat_messages')}
source_12 = (base / 'NotesDatabase.kt').read_text().split('val MIGRATION_11_12', 1)[1].split('val MIGRATION_12_13', 1)[0]
for sql in re.findall(r'db.execSQL\("([^"]+)"\)', source_12):
    v11.execute(sql)
for table, rows in before.items():
    assert columns(fresh12, table) == columns(v11, table)
    assert indexes(fresh12, table) == indexes(v11, table)
    if table == 'chat_sessions':
        rows = [row + (None,) for row in rows]
    assert v11.execute(f'SELECT * FROM {table}').fetchall() == rows
print('PASS: exported schema 11 upgrades to the exact Room schema 12 column and index, retaining notes, independent sessions and messages')

v12 = sqlite3.connect(':memory:')
room_schema(v12, 12)
v12.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES('old','kept','body',0,3,4)")
v12.execute("INSERT INTO chat_sessions(id,title,createdAt,updatedAt,boundNoteId) VALUES(5,'collaboration',1,2,'old')")
fresh13 = sqlite3.connect(':memory:')
room_schema(fresh13, 13)
for sql in migration_exec_sqls(source, 12, 13):
    v12.execute(sql)
for table in tables:
    assert columns(v12, table) == columns(fresh13, table), table
    assert indexes(v12, table) == indexes(fresh13, table), table
assert v12.execute('SELECT id, title, content, updatedAt, isChaosEntry, mediaType, distillStatus FROM notes').fetchone() == (
    'old', 'kept', 'body', 4, 0, 'TEXT', 'NONE'
)
assert v12.execute('SELECT id, boundNoteId FROM chat_sessions').fetchone() == (5, 'old')
print('PASS: exported schema 12 upgrades to exact Room schema 13 with draft/old note defaults and collaboration binding preserved')

fresh14 = sqlite3.connect(':memory:')
room_schema(fresh14, 14)
for sql in migration_exec_sqls(source, 13, 14):
    v12.execute(sql)
for table in tables:
    assert columns(v12, table) == columns(fresh14, table), table
    assert indexes(v12, table) == indexes(fresh14, table), table
assert v12.execute('SELECT content, distillError FROM notes').fetchone() == ('body', None)
assert v12.execute('SELECT id, boundNoteId FROM chat_sessions').fetchone() == (5, 'old')
print('PASS: production 13→14 SQL matches Room schema 14 columns and indices and preserves notes and collaboration')

v14 = sqlite3.connect(':memory:')
room_schema(v14, 14)
v14.execute("""INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,projectId,folderId,deletedAt,isChaosEntry,localMediaUri)
    VALUES ('kept','kept','body',1,2,3,'desk','group',NULL,0,NULL),
           ('trashed','original','media',0,4,5,NULL,NULL,6,1,'file:///synthetic/image.jpg')""")
v14.execute("INSERT INTO attachments(id,ownerType,ownerId,name,mime,localPath,size,createdAt) VALUES('photo','note','trashed','p.jpg','image/jpeg','synthetic/p.jpg',3,2)")
v14.execute("INSERT INTO chat_sessions(id,title,createdAt,updatedAt,boundNoteId) VALUES(6,'collaboration',1,2,'kept')")
original_notes = v14.execute('SELECT * FROM notes ORDER BY id').fetchall()
original_attachments = v14.execute('SELECT * FROM attachments').fetchall()
fresh15 = sqlite3.connect(':memory:')
room_schema(fresh15, 15)
for sql in migration_exec_sqls(source, 14, 15):
    v14.execute(sql)
schema15_tables = [row[0] for row in fresh15.execute(
    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'room_master_table'"
)]
for table in schema15_tables:
    assert columns(v14, table) == columns(fresh15, table), table
    assert indexes(v14, table) == indexes(fresh15, table), table
assert v14.execute('SELECT * FROM notes ORDER BY id').fetchall() == [original_notes[0] + (0,), original_notes[1] + (1,)]
assert v14.execute('SELECT * FROM attachments').fetchall() == original_attachments
assert v14.execute('SELECT id, boundNoteId FROM chat_sessions').fetchone() == (6, 'kept')
print('PASS: production 14→15 SQL backfills trash flags and preserves note origin, media, attachments and collaboration')

v15 = sqlite3.connect(':memory:')
room_schema(v15, 15)
v15.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,isDeleted) VALUES('tx','笔记','正文',0,1,2,0)")
transcript_entity = next(
    entity
    for entity in json.loads((schema_dir / '16.json').read_text())['database']['entities']
    if entity['tableName'] == 'note_transcripts'
)
exported_15_16 = [transcript_entity['createSql'].replace('${TABLE_NAME}', 'note_transcripts')]
exported_15_16.extend(
    index['createSql'].replace('${TABLE_NAME}', 'note_transcripts')
    for index in transcript_entity.get('indices', [])
)
for sql in exported_15_16:
    v15.execute(sql)
schema16_tables = [row[0] for row in fresh.execute(
    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'room_master_table'"
)]
for table in schema16_tables:
    assert columns(v15, table) == columns(fresh, table), table
    assert indexes(v15, table) == indexes(fresh, table), table
assert v15.execute('SELECT title, isDeleted FROM notes WHERE id=\"tx\"').fetchone() == ('笔记', 0)
v15.execute(
    "INSERT INTO note_transcripts(noteId,rawText,sourceType,durationMs,charCount,createdAt,updatedAt) "
    "VALUES('tx','逐字稿','ASR_LOCAL',1000,3,3,4)"
)
assert v15.execute('SELECT rawText FROM note_transcripts WHERE noteId=\"tx\"').fetchone() == ('逐字稿',)
print('PASS: production 15→16 SQL matches Room schema 16 and supports note_transcripts')
