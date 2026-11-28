#!/usr/bin/env python3
"""Exercise note versions, AI drawer, filing and draft paths on a disposable BuguSmoke AVD."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


PACKAGE = 'com.dspro.android'
CHAT = 11703001
NOTE = 'quality-w3-note-a'
LINKED = 'quality-w3-note-b'
CROSS = 'quality-w3-note-cross'


class Probe:
    def __init__(self, args):
        self.adb = [args.adb, '-s', args.serial]
        self.report = args.report

    def call(self, *command, stdin=None):
        return subprocess.check_output(self.adb + list(command), input=stdin, text=True, timeout=40).strip()

    def shell(self, *command):
        return self.call('shell', *command)

    def sql(self, query):
        return self.call('shell', 'run-as', PACKAGE, 'sqlite3', 'databases/dsh_notes.db', stdin=query + '\n')

    def ui(self, name=None, required=()):
        path = '/data/local/tmp/bugu-quality-closure.xml'
        for _ in range(4):
            output = self.shell('uiautomator', 'dump', path)
            if 'dumped to' not in output:
                time.sleep(.35)
                continue
            raw = self.shell('cat', path)
            nodes = list(ET.fromstring(raw).iter('node'))
            if name:
                (self.report / f'{name}.xml').write_text(raw)
                image = subprocess.check_output(self.adb + ['exec-out', 'screencap', '-p'], timeout=20)
                (self.report / f'{name}.png').write_bytes(image)
            if all(any(label in self.label(node) for node in nodes) for label in required):
                return nodes
        raise AssertionError(f'Fresh UI tree missing required labels: {name or required}')

    @staticmethod
    def label(node):
        return node.get('text') or node.get('content-desc') or ''

    @staticmethod
    def bounds(node):
        return tuple(map(int, re.findall(r'\d+', node.get('bounds', ''))))

    def tap_node(self, node, offset=None):
        left, top, right, bottom = self.bounds(node)
        assert left < right and top < bottom, f'Offscreen node: {self.label(node)}'
        position = ((left + right) // 2, (top + bottom) // 2) if offset is None else (left + offset[0], top + offset[1])
        self.shell('input', 'tap', *map(str, position))
        time.sleep(.45)

    def tap(self, label):
        self.tap_node(next(node for node in self.ui(required=(label,)) if self.label(node) == label))

    def open_versions(self):
        self.tap('更多')
        self.tap_node(next(node for node in self.ui(required=('版本历史',)) if self.label(node).startswith('版本历史')))

    def open(self, kind, identifier):
        self.shell('am', 'start', '-W', '-a', PACKAGE + '.OPEN_LOCAL_CONTENT', '-d', f'bugu://{kind}/{identifier}', '-n', PACKAGE + '/.MainActivity')
        time.sleep(.6)

    def launch(self):
        self.shell('am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER', '-n', PACKAGE + '/.MainActivity')

    def key(self, key):
        self.shell('input', 'keyevent', key)
        time.sleep(.55)

    def seed(self):
        self.launch()
        self.ui('cold-blank-editor', ('无标题笔记', '✦ AI 协作', '返回目录'))
        self.shell('am', 'force-stop', PACKAGE)
        assert self.sql('PRAGMA user_version;') == '11'
        self.sql(f"""
            BEGIN;
            DELETE FROM chat_messages WHERE sessionId={CHAT};
            INSERT OR REPLACE INTO chat_sessions(id,title,createdAt,updatedAt) VALUES({CHAT},'QUALITY W3 CHAT',1,1999999999999);
            INSERT OR REPLACE INTO chat_drafts(sessionId,text,updatedAt) VALUES({CHAT},'QUALITY_W3_DRAFT',1);
            INSERT OR REPLACE INTO projects(id,name,icon,color,instructions,memoryMode,createdAt,updatedAt)
                VALUES('quality-w3-cross','W3 OTHER PROJECT','folder',0,'','project_only',1,1);
            INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt,projectId)
                VALUES('{CROSS}','W3_NOTE_A','CROSS_PROJECT_SAME_TITLE',0,1,1,'quality-w3-cross');
            INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES
                ('{NOTE}','W3_NOTE_A','[[W3_NOTE_B]]',0,1,1),('{LINKED}','W3_NOTE_B','SECOND_SYNTHETIC_NOTE',0,1,1);
            WITH RECURSIVE sequence(number) AS (SELECT 1 UNION ALL SELECT number+1 FROM sequence WHERE number < 30)
                INSERT INTO chat_messages(id,sessionId,role,text,createdAt,time,status)
                SELECT 1170300200+number,{CHAT},'assistant',CASE WHEN number=2 THEN '[[W3_NOTE_A]]'||char(10)||'W3_ANCHOR'
                    ELSE printf('W3 message %02d',number) END,number,'12:00','done' FROM sequence;
            COMMIT;
        """)

    def navigation(self):
        self.open('chat', CHAT)
        self.ui('cold-chat', ('QUALITY W3 CHAT',))
        self.tap('返回目录')
        self.ui('cold-directory', ('搜索当前工作区', '新建笔记', '灵感对话'))
        self.tap('搜索当前工作区')
        self.tap_node(next(node for node in self.ui() if node.get('class') == 'android.widget.EditText'))
        self.shell('input', 'text', 'W3_ANCHOR')
        self.tap('对话')
        self.ui('search-results', ('消息', 'QUALITY W3 CHAT', 'W3_ANCHOR'))
        self.tap('QUALITY W3 CHAT')
        old = self.ui('search-hit', ('W3_ANCHOR', 'QUALITY_W3_DRAFT'))
        anchor = next(node for node in old if 'W3_ANCHOR' in self.label(node) and 'W3_NOTE_A' in self.label(node))
        self.tap_node(anchor, (40, 20))
        first = self.ui('note-from-chat', ('返回原对话', 'W3_NOTE_A'))
        assert not any(self.label(node) == '粗体' for node in first)
        self.tap('Aa 格式')
        first = self.ui('format-expanded', ('粗体', '1 级标题'))
        toolbar = next(node for node in first if self.label(node) == '粗体')
        _, top, _, bottom = self.bounds(toolbar)
        center_y = (top + bottom) // 2
        scroller = next(node for node in first if node.get('scrollable') == 'true'
                        and self.bounds(node)[1] <= center_y <= self.bounds(node)[3])
        left, _, right, _ = self.bounds(scroller)
        ai_button = next(node for node in first if self.label(node) == '✦ AI 协作')
        for _ in range(4):
            self.shell('input', 'swipe', str(right - 20), str(center_y), str(left + 20), str(center_y), '250')
        self.ui('format-scrolled', ('在笔记中查找和替换', '✦ AI 协作'))
        self.tap('＋ 插入')
        rows = self.ui('insert-expanded', ('添加附件', '打开笔记双链'))
        assert not any(self.label(node) == '粗体' for node in rows)
        pinned = next(node for node in rows if self.label(node) == '✦ AI 协作')
        assert self.bounds(pinned) == self.bounds(ai_button)
        self.tap('打开笔记双链')
        self.tap('打开《W3_NOTE_B》')
        self.ui('linked-note', ('返回原笔记', 'SECOND_SYNTHETIC_NOTE'))
        settings = [('system', 'accelerometer_rotation', '0'), ('system', 'user_rotation', '1'), ('global', 'always_finish_activities', '1')]
        previous = [(group, key, self.shell('settings', 'get', group, key)) for group, key, _ in settings]
        try:
            for group, key, value in settings[:2]:
                self.shell('settings', 'put', group, key, value)
            self.ui('rotated-note', ('返回原笔记', 'SECOND_SYNTHETIC_NOTE'))
            self.shell('settings', 'put', 'system', 'user_rotation', '0')
            self.shell('settings', 'put', *settings[2])
            self.key('KEYCODE_HOME')
            self.launch()
            self.ui('recreated-note', ('返回原笔记', 'SECOND_SYNTHETIC_NOTE'))
        finally:
            for group, key, value in previous:
                self.shell('settings', 'delete', group, key) if value == 'null' else self.shell('settings', 'put', group, key, value)
        self.sql(f"INSERT INTO chat_messages(id,sessionId,role,text,createdAt,time,status) VALUES(1170300301,{CHAT},'assistant','W3_BACKGROUND_APPEND',51,'12:01','done');")
        self.tap('返回原笔记')
        self.tap('返回原对话')
        returned = self.ui('returned-anchor', ('W3_ANCHOR', 'QUALITY_W3_DRAFT'))
        assert not any('W3_BACKGROUND_APPEND' in self.label(node) for node in returned)
        self.key('4')
        self.ui('returned-search', ('W3_ANCHOR',))
        self.open('note', CROSS)
        self.ui('cross-project-note', ('CROSS_PROJECT_SAME_TITLE',))
        self.tap('更多')
        self.tap('查看标题和位置')
        self.ui('cross-project-location', ('W3 OTHER PROJECT',))
        self.tap('关闭')
        self.tap('返回搜索')
        self.ui('returned-cross-project-search', ('W3_ANCHOR',))
        count = self.sql('SELECT COUNT(*) FROM notes;')
        self.open('note', 'quality-w3-missing-note')
        self.ui('missing-target', ('W3_ANCHOR',))
        assert self.sql('SELECT COUNT(*) FROM notes;') == count

    def collaboration(self):
        self.open('note', NOTE)
        self.ui(required=('W3_NOTE_A', '✦ AI 协作'))
        count = int(self.sql('SELECT COUNT(*) FROM chat_sessions;'))
        self.tap('✦ AI 协作')
        self.ui('collaboration-drawer', ('AI 协作', '已关联当前笔记全文', '发送'))
        self.key('4')
        self.ui('collaboration-dismissed', ('W3_NOTE_A', '✦ AI 协作'))
        assert int(self.sql('SELECT COUNT(*) FROM chat_sessions;')) == count

    def filing(self):
        self.open('chat', CHAT)
        count = int(self.sql('SELECT COUNT(*) FROM notes;'))
        self.tap('存为新笔记')
        self.ui('reply-note', ('返回原对话',))
        self.tap('返回原对话')
        self.ui('reply-return', ('QUALITY W3 CHAT', 'QUALITY_W3_DRAFT'))
        assert int(self.sql('SELECT COUNT(*) FROM notes;')) == count + 1

    def versions(self):
        identifier = 'quality-w8-version'
        trigger = 'quality_w8_version_failure'
        revision = f"FROM note_revisions WHERE noteId='{identifier}'"
        note = f"FROM notes WHERE id='{identifier}'"

        def inject(event, condition):
            self.sql(f"CREATE TRIGGER {trigger} BEFORE {event} ON note_revisions "
                     f"WHEN NEW.noteId='{identifier}' AND ({condition}) "
                     "BEGIN SELECT RAISE(ABORT,'Synthetic version write failure'); END;")

        def clear_injection():
            self.sql(f'DROP TRIGGER IF EXISTS {trigger};')

        def fill(value):
            self.tap_node(next(node for node in self.ui() if node.get('class') == 'android.widget.EditText'))
            self.shell('input', 'keycombination', '113', '29')
            self.shell('input', 'text', value)
            self.key('4')

        self.launch()
        self.ui()
        self.shell('am', 'force-stop', PACKAGE)
        self.sql(f"DROP TRIGGER IF EXISTS {trigger}; DELETE {revision}; "
                 f"INSERT OR REPLACE INTO notes(id,title,content,pinned,createdAt,updatedAt) "
                 f"VALUES('{identifier}','QUALITY VERSION NOTE','VERSION_ORIGINAL',0,1,1);")
        try:
            self.open('note', identifier)
            self.ui(required=('QUALITY VERSION NOTE', 'VERSION_ORIGINAL'))
            inject('INSERT', "NEW.kind='manual'")
            self.tap('更多')
            self.tap('保存版本…')
            fill('VERSION_NAME')
            self.tap('保存')
            self.ui('version-save-failure', ('版本保存失败，请重试', 'VERSION_NAME'))
            assert self.sql(f'SELECT COUNT(*) {revision};') == '0'
            assert self.sql(f'SELECT content {note};') == 'VERSION_ORIGINAL'
            clear_injection()
            self.tap('保存')
            self.open_versions()
            self.ui('version-save-success', ('VERSION_NAME',))
            assert self.sql(f"SELECT COUNT(*) {revision} AND kind='manual' AND content='VERSION_ORIGINAL';") == '1'

            inject('UPDATE OF name', "NEW.kind='manual'")
            self.tap('重命名')
            fill('VERSION_RENAMED')
            self.tap('保存名称')
            self.ui('version-rename-failure', ('名称保存失败，请重试', 'VERSION_RENAMED'))
            assert self.sql(f"SELECT name {revision} AND kind='manual';") == 'VERSION_NAME'
            clear_injection()
            self.tap('保存名称')
            self.ui('version-rename-success', ('VERSION_RENAMED', '恢复'))
            assert self.sql(f"SELECT name {revision} AND kind='manual';") == 'VERSION_RENAMED'

            self.shell('am', 'force-stop', PACKAGE)
            self.sql(f"UPDATE notes SET content='VERSION_WORKING_COPY' WHERE id='{identifier}';")
            self.open('note', identifier)
            self.ui(required=('QUALITY VERSION NOTE', 'VERSION_WORKING_COPY'))
            inject('INSERT', "NEW.kind='auto'")
            self.open_versions()
            self.tap('恢复')
            self.ui('version-restore-failure', ('VERSION_RENAMED', '恢复'))
            assert self.sql(f'SELECT content {note};') == 'VERSION_WORKING_COPY'
            assert self.sql(f"SELECT COUNT(*) {revision} AND kind='auto';") == '0'
            clear_injection()
            self.tap('恢复')
            self.ui('version-restore-success', ('QUALITY VERSION NOTE', 'VERSION_ORIGINAL'))
            assert self.sql(f'SELECT content {note};') == 'VERSION_ORIGINAL'
            assert self.sql(f"SELECT COUNT(*) {revision} AND kind='auto' AND content='VERSION_WORKING_COPY';") == '1'
        finally:
            clear_injection()

    def creation_prompt(self):
        labels = {self.label(node) for node in self.ui(required=('目录',))}
        if '搜索当前工作区' not in labels:
            if '目录' not in labels and '更多' in labels:
                self.tap('更多')
            self.tap('目录')
        self.tap('搜索当前工作区')
        self.tap_node(next(node for node in self.ui() if node.get('class') == 'android.widget.EditText'))
        self.shell('input', 'keycombination', '113', '29')
        self.shell('input', 'text', 'W6%sHERE%sFOLDER')
        results = self.ui(required=('文件夹', 'W6 HERE FOLDER'))
        self.tap_node(next(node for node in results if self.label(node) == 'W6 HERE FOLDER' and node.get('class') != 'android.widget.EditText'))
        self.ui('focused-creation-folder', ('W6 HERE FOLDER', '新建笔记', '灵感对话'))
        self.tap('灵感对话')
        self.ui('new-draft-location', ('W6 HERE FOLDER', '已有未发草稿'))

    def creation(self):
        self.shell('am', 'force-stop', PACKAGE)
        self.sql("INSERT OR REPLACE INTO folders(id,name,sort) VALUES('quality-w6-here','W6 HERE FOLDER',-99);")
        self.sql("INSERT OR REPLACE INTO temporary_chat_drafts(projectScope,text,updatedAt) VALUES('global','KEEP_W6_OLD_DRAFT',1);")
        count = int(self.sql("SELECT COUNT(*) FROM chat_drafts WHERE text='KEEP_W6_OLD_DRAFT';"))
        self.launch()
        self.creation_prompt()
        self.tap('继续原草稿')
        self.ui('continued-draft', ('KEEP_W6_OLD_DRAFT',))
        self.tap('资料 / 附件')
        self.tap('对话设置')
        fields = self.ui(required=('会话补充指令',))
        self.tap_node(next(node for node in fields if node.get('class') == 'android.widget.EditText'))
        self.shell('input', 'text', 'KEEP_W6_SETTINGS')
        self.key('4')
        self.tap('保存')
        self.ui(required=('KEEP_W6_OLD_DRAFT',))
        self.shell('am', 'force-stop', PACKAGE)
        self.launch()
        self.creation_prompt()
        self.tap('保留草稿并新建')
        fresh = self.ui('new-draft-empty', ('在布谷，接住一点灵感', '头脑风暴结构大纲', '自由灵感问答'))
        assert not any('KEEP_W6_OLD_DRAFT' in self.label(node) for node in fresh)
        assert self.sql("SELECT folderId FROM temporary_chat_drafts WHERE projectScope='global';") == 'quality-w6-here'
        assert int(self.sql("SELECT COUNT(*) FROM chat_drafts WHERE text='KEEP_W6_OLD_DRAFT';")) == count + 1
        identifier = int(self.sql("SELECT MAX(sessionId) FROM chat_drafts WHERE text='KEEP_W6_OLD_DRAFT';"))
        assert self.sql(f'SELECT COUNT(*) FROM chat_messages WHERE sessionId={identifier};') == '0'
        settings = json.loads(self.sql(f'SELECT generationSettings FROM chat_sessions WHERE id={identifier};'))
        assert settings['instructions'] == 'KEEP_W6_SETTINGS'

    def paper_first(self):
        self.tap('返回目录')
        self.ui('paper-directory', ('W6 HERE FOLDER', '新建笔记', '灵感对话'))
        self.tap('新建笔记')
        editor = self.ui('paper-new-note', ('无标题笔记', 'Aa 格式', '＋ 插入', '✦ AI 协作'))
        self.tap_node(next(node for node in editor if node.get('class') == 'android.widget.EditText'))
        self.shell('input', 'text', 'PAPER_FIRST_RESUME')
        self.key('4')
        self.tap('返回目录')
        self.ui('paper-recent-note', ('继续笔记 · PAPER_FIRST_RESUME',))
        assert self.sql("SELECT folderId FROM notes WHERE title='PAPER_FIRST_RESUME';") == 'quality-w6-here'
        self.tap('继续笔记 · PAPER_FIRST_RESUME')
        self.ui(required=('PAPER_FIRST_RESUME', '✦ AI 协作'))
        self.shell('am', 'force-stop', PACKAGE)
        self.launch()
        self.ui('paper-cold-resume', ('PAPER_FIRST_RESUME', '✦ AI 协作'))
        self.tap('返回目录')
        self.tap('灵感对话')
        chat = self.ui('paper-empty-chat', ('资料 / 附件', '梳理当前项目笔记', '新建对话', '选择模型'))
        assert not any(self.label(node) == '本次使用资料' for node in chat)
        self.tap('选择模型')
        self.ui(required=('模型与思考强度',))
        self.tap('取消')
        self.tap('资料 / 附件')
        self.ui(required=('引用笔记', '本地附件', '本次使用资料', '对话设置'))
        self.tap('引用笔记')
        self.ui('paper-reference-picker', ('加入草稿',))
        self.tap('W3_NOTE_A')
        self.tap('加入草稿')
        self.ui('paper-context-pill', ('W3_NOTE_A', '资料 / 附件'))
        self.tap('W3_NOTE_A')
        assert not any(self.label(node) == 'W3_NOTE_A' for node in self.ui())
        self.tap('头脑风暴结构大纲')
        self.ui('paper-suggestion-draft', ('和我一起头脑风暴',))
        self.shell('am', 'force-stop', PACKAGE)
        self.call('shell', 'run-as', PACKAGE, 'tee', 'shared_prefs/ds_creation.xml',
                  stdin='<map><boolean name="start_chat" value="true" /></map>\n')
        self.launch()
        self.ui('paper-cold-chat', ('灵感对话', '和我一起头脑风暴', '新建对话'))
        self.tap('返回目录')
        self.ui(required=('搜索当前工作区', '新建笔记'))

    def context_pills(self):
        self.shell('am', 'force-stop', PACKAGE)
        self.shell('run-as', PACKAGE, 'mkdir', '-p', 'files/attachments')
        text = 'synthetic attachment'
        self.call('shell', 'run-as', PACKAGE, 'tee', 'files/attachments/chat-paper-test.bin', stdin=text)
        attachments = json.dumps([dict(id='paper-attachment', name='ref.txt', mime='text/plain',
                                       localPath=f'/data/user/0/{PACKAGE}/files/attachments/chat-paper-test.bin',
                                       size=len(text), textContent=text)])
        self.sql(f"""UPDATE chat_drafts SET selectedNoteIdsJson='["{NOTE}"]',
                 pendingAttachmentsJson='{attachments}', quoteText='PAPER_QUOTE' WHERE sessionId={CHAT};""")
        self.open('chat', CHAT)
        labels = ('ref.txt', 'W3_NOTE_A', 'PAPER_QUOTE')
        nodes = self.ui('paper-context-strip', labels)
        positions = [self.bounds(next(node for node in nodes if self.label(node) == label)) for label in labels]
        assert len({(top + bottom) // 2 for _, top, _, bottom in positions}) == 1, positions
        self.tap('资料 / 附件')
        self.tap('本次使用资料')
        self.ui('paper-source-preview', ('本次使用资料', '刷新清单', '使用对话历史'))
        self.tap('关闭')
        self.tap('PAPER_QUOTE')
        self.tap('W3_NOTE_A')
        self.tap('ref.txt')
        remaining = self.ui('paper-cleared-context', ('资料 / 附件',))
        assert not any(self.label(node) in labels for node in remaining)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--avd', required=True)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--report', required=True, type=Path)
    parser.add_argument('--seed-synthetic', required=True, action='store_true')
    parser.add_argument('--versions-only', action='store_true')
    args = parser.parse_args()
    assert re.fullmatch(r'emulator-\d+', args.serial) and re.fullmatch(r'BuguSmoke[A-Za-z0-9_-]+', args.avd)
    probe = Probe(args)
    assert probe.call('emu', 'avd', 'name').splitlines()[0] == args.avd
    assert probe.shell('getprop', 'ro.kernel.qemu') == '1'
    assert probe.shell('getprop', 'sys.boot_completed') == '1'
    api = probe.shell('getprop', 'ro.build.version.sdk')
    assert api == '35', 'Probe is calibrated for the Android 15 phone fixture'
    args.report.mkdir(parents=True, exist_ok=False)
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    steps = []
    result = dict(status='failed', apk_sha256=digest, api=api, avd=args.avd, steps=steps)
    try:
        probe.shell('cmd', 'connectivity', 'airplane-mode', 'enable')
        probe.shell('svc', 'wifi', 'disable')
        probe.shell('svc', 'data', 'disable')
        probe.call('install', '-r', str(args.apk.resolve()))
        installed = probe.shell('pm', 'path', PACKAGE).removeprefix('package:')
        assert probe.shell('sha256sum', installed).split()[0] == digest
        cases = ('versions',) if args.versions_only else (
            'seed', 'navigation', 'collaboration', 'filing', 'creation', 'paper_first', 'context_pills', 'versions',
        )
        for name in cases:
            result['running'] = name
            getattr(probe, name)()
            steps.append(name)
            print(f'PASS: {name}', flush=True)
        result.pop('running')
        result['status'] = 'passed'
    finally:
        (args.report / 'summary.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')


if __name__ == '__main__':
    main()
