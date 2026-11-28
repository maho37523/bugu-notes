#!/usr/bin/env python3
"""v0.6.3 editor UI and Room checks on an explicitly disposable Android 15/17 AVD."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET
import zlib


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('adb', 'serial', 'avd', 'report'):
        parser.add_argument('--' + name, required=True)
    parser.add_argument("--feedback", action="store_true", help="Check the first Android feedback batch")
    args = parser.parse_args()
    assert re.fullmatch(r'emulator-\d+', args.serial) and re.fullmatch(r'BuguSmokeV062[A-Za-z0-9]+', args.avd)
    client = [args.adb, '-s', args.serial]
    package = 'com.dspro.android'

    def adb(*command, stdin=None):
        return subprocess.check_output(client + list(command), input=stdin, text=True, timeout=50).strip()

    assert adb('emu', 'avd', 'name').splitlines()[0] == args.avd
    assert adb('shell', 'getprop', 'ro.kernel.qemu') == '1'
    assert adb('shell', 'getprop', 'sys.boot_completed') == '1'
    assert 'versionName=0.6.3' in adb('shell', 'dumpsys', 'package', package)
    report = Path(args.report)
    report.mkdir(parents=True, exist_ok=False)
    installed = adb('shell', 'pm', 'path', package).splitlines()[0].removeprefix('package:')
    result = dict(status='failed', avd=args.avd, api=adb('shell', 'getprop', 'ro.build.version.sdk'),
                  apk_sha256=adb('shell', 'sha256sum', installed).split()[0],
                  ime=adb('shell', 'settings', 'get', 'secure', 'default_input_method'), steps=[])
    note = 'v063-ui-note'
    saved = '编辑😀\nNEXT'
    restored = '历史正文😀\n[历史附件](attachment:v063-history-file)'

    def sql(query):
        return adb('shell', 'run-as', package, 'sqlite3', 'databases/dsh_notes.db', stdin=query + '\n')

    def quote(value):
        return "'" + value.replace("'", "''") + "'"

    def source():
        return bytes.fromhex(sql(f"SELECT hex(content) FROM notes WHERE id='{note}'")).decode()

    def expect_source(expected):
        # The edit is committed by the 500 ms draft debounce.
        for _ in range(15):
            actual = source()
            if actual == expected:
                return
            time.sleep(.15)
        raise AssertionError(f'Expected source {expected!r}, got {actual!r}')

    def ui(name=None):
        adb('shell', 'uiautomator', 'dump', '/sdcard/v063-fixture.xml')
        xml = adb('shell', 'cat', '/sdcard/v063-fixture.xml')
        if name:
            (report / (name + '.xml')).write_text(xml)
            (report / (name + '.png')).write_bytes(subprocess.check_output(client + ['exec-out', 'screencap', '-p']))
        return ET.fromstring(xml)

    def nodes(root, label):
        return [n for n in root.iter('node') if label in (n.get('text'), n.get('content-desc')) and bounds(n)[2] > bounds(n)[0]]

    def bounds(node):
        return tuple(map(int, re.findall(r'\d+', node.get('bounds', ''))))

    def tap(root, label, index=0):
        candidates = nodes(root, label)
        assert len(candidates) > index, f'Missing target {label!r} ({index})'
        x, y, xx, yy = bounds(candidates[index])
        adb('shell', 'input', 'tap', str((x + xx) // 2), str((y + yy) // 2))
        time.sleep(.55)

    def back():
        adb('shell', 'input', 'keyevent', '4')
        time.sleep(.5)

    def key(*codes):
        adb('shell', 'input', 'keycombination', *map(str, codes))

    def swipe(x, y, xx, yy):
        adb('shell', 'input', 'swipe', str(x), str(y), str(xx), str(yy), '250')
        time.sleep(.4)

    def open_note(label):
        root = ui()
        if not nodes(root, label):
            if not args.feedback:
                tap(root, '打开侧边栏')
                root = ui()
            tap(root, '目录')
            root = ui()
            if nodes(root, '根目录'):
                tap(root, '根目录')
                root = ui()
        tap(root, label)
        return ui()

    def choose_file(name):
        def file_item(root):
            return next((n for n in root.iter('node') if n.get('text') == name
                         or n.get('content-desc', '').startswith(name + ', ')), None)

        root = ui()
        if file_item(root) is None:
            if not (nodes(root, 'Downloads') or nodes(root, '下载')):
                tap(root, 'Show roots' if nodes(root, 'Show roots') else 'Open navigation drawer')
                root = ui()
            tap(root, 'Downloads' if nodes(root, 'Downloads') else '下载')
            root = ui()
        item = file_item(root)
        assert item is not None, f'Missing chooser file {name!r}'
        x, y, xx, yy = bounds(item)
        adb('shell', 'input', 'tap', str(x + (xx - x) // 4), str((y + yy) // 2))
        time.sleep(1.2)

    try:
        adb('shell', 'am', 'force-stop', package)
        assert sql('PRAGMA user_version;') == '10'
        sql(f"""
          DELETE FROM attachments WHERE ownerId IN ('{note}','v063-auto');
          DELETE FROM note_revisions WHERE noteId IN ('{note}','v063-auto');
          INSERT OR REPLACE INTO notes VALUES
            ('{note}','v063 synthetic editor',{quote(saved)},NULL,NULL,1,2,2,NULL,NULL),
            ('v063-auto','v063 auto only','auto only',NULL,NULL,1,1,1,NULL,NULL);
          INSERT INTO note_revisions VALUES
            ('v063-v1','{note}',{quote(restored)},1,'manual','Early',1,'manual'),
            ('v063-v2','{note}','Second body',2,'manual','Later',2,'manual'),
            ('v063-v3','{note}','auto body',3,'auto','HiddenCheckpoint',3,'auto'),
            ('v063-av','v063-auto','auto body',3,'auto','OnlyCheckpoint',1,'auto');
          INSERT INTO attachments VALUES
            ('v063-history-file','note','{note}','历史附件.txt','text/plain','/synthetic/missing',1,NULL,1);
        """)
        for number in range(24):
            sql(f"INSERT INTO attachments VALUES ('v063-menu-{number}','note','v063-auto','fixture-{number:02d}.txt','text/plain','/synthetic/missing',1,NULL,{number});")
        adb('shell', 'wm', 'size', '960x2160')
        adb('shell', 'wm', 'density', '450')
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.25')
        adb('shell', 'am', 'start', '-W', '-n', package + '/.MainActivity')
        root = open_note('v063 synthetic editor')
        tap(root, '更多')
        root = ui()
        assert nodes(root, '版本历史（2）')
        tap(root, '版本历史（2）')
        root = ui('mixed-history')
        assert len(nodes(root, '重命名')) == len(nodes(root, '恢复')) == 2
        assert not any(nodes(root, name) for name in ('正式版本', '自动恢复', 'v3 · HiddenCheckpoint'))
        tap(root, 'v1 · Early')
        assert source() == saved
        tap(ui(), '重命名', index=1)
        root = ui()
        assert nodes(root, 'Early')
        tap(root, '取消')
        assert sql("SELECT name FROM note_revisions WHERE id='v063-v1'") == 'Early'
        tap(ui(), '重命名', index=1)
        tap(ui(), 'Early')
        key(113, 29)
        adb('shell', 'input', 'text', 'Renamed')
        sql("CREATE TRIGGER v063_fail_rename BEFORE UPDATE ON note_revisions WHEN NEW.id='v063-v1' BEGIN SELECT RAISE(ABORT,'synthetic'); END;")
        try:
            tap(ui(), '保存名称')
            root = ui('rename-failure')
            assert nodes(root, 'Renamed') and nodes(root, '名称保存失败，请重试')
        finally:
            sql('DROP TRIGGER IF EXISTS v063_fail_rename;')
        tap(ui(), '保存名称')
        assert sql(f"SELECT name FROM note_revisions WHERE noteId='{note}' AND kind='manual' ORDER BY version") == 'Renamed\nLater'

        sql("CREATE TRIGGER v063_fail_snapshot BEFORE INSERT ON note_revisions WHEN NEW.name='恢复前' BEGIN SELECT RAISE(ABORT,'synthetic'); END;")
        try:
            tap(ui(), '恢复', index=1)
            assert nodes(ui(), 'v1 · Renamed') and source() == saved
        finally:
            sql('DROP TRIGGER IF EXISTS v063_fail_snapshot;')
        sql(f"CREATE TRIGGER v063_fail_restore BEFORE INSERT ON notes WHEN NEW.id='{note}' AND NEW.content={quote(restored)} BEGIN SELECT RAISE(ABORT,'synthetic'); END;")
        try:
            tap(ui(), '恢复', index=1)
            assert source() == saved and nodes(ui('restore-failure'), '保存失败 · 重试')
        finally:
            sql('DROP TRIGGER IF EXISTS v063_fail_restore;')
        tap(ui(), '保存失败 · 重试')
        assert source() == restored
        assert sql(f"SELECT hex(content) FROM note_revisions WHERE noteId='{note}' AND name='恢复前'") == saved.encode().hex().upper()
        result['steps'].append('manual history and count, row-only restore, cancel and scoped rename, snapshot failure, body failure and retry')

        root = ui()
        tap(root, '笔记正文')
        key(113, 29)
        tap(ui(), '粗体')
        expect_source('\n'.join(f'**{line}**' for line in restored.splitlines()))
        tap(ui(), '撤销')
        expect_source(restored)
        root = ui()
        plus = bounds(nodes(root, '添加附件')[0])
        for _ in range(7):
            swipe(920, (plus[1] + plus[3]) // 2, plus[2] + 12, (plus[1] + plus[3]) // 2)
        root = ui('format-end')
        assert nodes(root, '在笔记中查找和替换') and nodes(root, '笔记正文')
        swipe(920, (plus[1] + plus[3]) // 2, plus[2] + 12, (plus[1] + plus[3]) // 2)
        assert nodes(ui(), '笔记正文')
        result['steps'].append('narrow tools, selected formatting, undo and end swipe stays in editor')

        for mode in ('file', 'photo'):
            root = ui()
            if mode == 'file':
                tap(root, '笔记正文')
                key(113, 122)  # Ctrl+Home, before the first UTF-16 code unit.
                root = ui()
            assert ('mInputShown=true' in adb('shell', 'dumpsys', 'input_method')) == (mode == 'file')
            anchor = bounds(nodes(root, '添加附件')[0])
            tap(root, '添加附件')
            root = ui('menu-' + mode)
            assert ('mInputShown=true' in adb('shell', 'dumpsys', 'input_method')) == (mode == 'file')
            menu = bounds(nodes(root, '附件菜单')[0])
            assert 0 <= anchor[1] - menu[3] < 60 and menu[0] <= anchor[0] <= menu[2], (menu, anchor)
            tap(root, '选择文件' if mode == 'file' else '选择照片')
            back()
            assert source() == restored
            if 'mInputShown=true' in adb('shell', 'dumpsys', 'input_method'):
                back()
        result['steps'].append('attached popup positions with keyboard open and closed, file and photo cancel')

        payload = report / 'v063-synthetic.txt'
        payload.write_bytes(b'v063 test fixture\n')
        adb('push', str(payload.resolve()), '/sdcard/Download/' + payload.name)
        tap(ui(), '笔记正文')
        key(113, 122)
        tap(ui(), '添加附件')
        tap(ui(), '选择文件')
        sql(f"CREATE TRIGGER v063_fail_insert_body BEFORE INSERT ON notes WHEN NEW.id='{note}' AND NEW.content LIKE '[v063-synthetic.txt]%' BEGIN SELECT RAISE(ABORT,'synthetic'); END;")
        try:
            choose_file(payload.name)
            assert source() == restored and nodes(ui('import-save-failure'), '保存失败 · 重试')
            rows = sql(f"SELECT id,localPath FROM attachments WHERE ownerId='{note}' AND name='{payload.name}'").splitlines()
            assert len(rows) == 1
        finally:
            sql('DROP TRIGGER IF EXISTS v063_fail_insert_body;')
        row, path = rows[0].split('|')
        tap(ui(), '保存失败 · 重试')
        with_attachment = f"[{payload.name}](attachment:{row})\n" + restored
        assert source() == with_attachment
        assert adb('shell', 'run-as', package, 'sha256sum', path).split()[0] == hashlib.sha256(payload.read_bytes()).hexdigest()
        tap(ui(), '撤销')
        expect_source(restored)
        tap(ui(), '重做')
        expect_source(with_attachment)
        result['steps'].append('real chooser, captured UTF-16 start, single private copy, failed save and retry, undo and redo')

        adb('shell', 'am', 'force-stop', package)
        adb('shell', 'am', 'start', '-W', '-n', package + '/.MainActivity')
        root = open_note('v063 auto only')
        tap(root, '版本历史')
        root = ui('auto-only')
        assert nodes(root, '还没有手动版本，可从更多菜单保存版本。') and not nodes(root, 'OnlyCheckpoint')
        assert source() == with_attachment
        back()
        root = ui()
        tap(root, '添加附件')
        root = ui()
        menu = bounds(nodes(root, '附件菜单')[0])
        assert not nodes(root, '导出 fixture-23.txt')
        for _ in range(8):
            if nodes(root, '导出 fixture-23.txt'):
                break
            swipe(menu[0] + 80, menu[3] - 30, menu[0] + 80, menu[1] + 30)
            root = ui()
        tap(root, '导出 fixture-23.txt')
        back()
        assert nodes(ui(), '笔记正文')
        assert sql("SELECT count(*) FROM attachments WHERE ownerId='v063-auto'") == '24'
        result['steps'].append('auto-only empty state, popup scrolls to final export, cancellation, source survives reopening')

        image = report / 'v063-synthetic.png'
        def chunk(kind, content):
            return struct.pack('!I', len(content)) + kind + content + struct.pack('!I', zlib.crc32(kind + content))
        image.write_bytes(b'\x89PNG\r\n\x1a\n'
                          + chunk(b'IHDR', struct.pack('!IIBBBBB', 2, 8, 8, 2, 0, 0, 0))
                          + chunk(b'IDAT', zlib.compress((b'\0' + b'\x10\x80\xD0' * 2) * 8))
                          + chunk(b'IEND', b''))
        adb('push', str(image.resolve()), '/sdcard/Download/' + image.name)
        tap(ui(), '笔记正文')
        key(113, 123)
        tap(ui(), '添加附件')
        tap(ui(), '选择照片')
        choose_file(image.name)
        image_row, image_path = sql(f"SELECT id,localPath FROM attachments WHERE ownerId='v063-auto' AND name='{image.name}'").split('|')
        image_source = f"auto only\n![{image.name}](attachment:{image_row})\n"
        assert sql("SELECT hex(content) FROM notes WHERE id='v063-auto'") == image_source.encode().hex().upper()
        assert adb('shell', 'run-as', package, 'sha256sum', image_path).split()[0] == hashlib.sha256(image.read_bytes()).hexdigest()
        result['steps'].append('real photo selection at document end, exact image reference and private bytes')

        draft_payload = report / f'{report.name}-draft.txt'
        draft_payload.write_bytes(b'fixture imported into a blank draft\n')
        adb('push', str(draft_payload.resolve()), '/sdcard/Download/' + draft_payload.name)
        tap(ui(), '新建')
        tap(ui(), '新建笔记')
        tap(ui(), '添加附件')
        tap(ui(), '选择文件')
        choose_file(draft_payload.name)
        draft_attachment_id, draft_raw = sql(f"""
            SELECT a.id,hex(n.content) FROM attachments a JOIN notes n ON n.id=a.ownerId
            WHERE a.name={quote(draft_payload.name)}
        """).split('|')
        assert draft_raw == f'[{draft_payload.name}](attachment:{draft_attachment_id})\n'.encode().hex().upper()
        result['steps'].append('blank draft is persisted with its first attachment and trailing insertion line')
        if args.feedback:
            tap(ui(), '新建')
            tap(ui(), '新建笔记')
            tap(ui(), '添加附件')
            tap(ui(), '选择照片')
            choose_file(image.name)
            pure_title, pure_source, pure_path = sql(f"""
                SELECT n.title,hex(n.content),a.localPath FROM attachments a JOIN notes n ON n.id=a.ownerId
                WHERE a.name={quote(image.name)} AND n.id != 'v063-auto'
            """).split('|')
            assert pure_title == '无标题笔记'
            assert bytes.fromhex(pure_source).decode().startswith('![')
            assert adb('shell', 'run-as', package, 'sha256sum', pure_path).split()[0] == hashlib.sha256(image.read_bytes()).hexdigest()
            root = ui('pure-image')
            assert not nodes(root, image.name)
            _, top, right, bottom = bounds(nodes(root, '笔记正文')[0])
            swipe(right - 80, bottom - 80, 90, bottom - 80)
            assert nodes(ui(), '笔记正文'), 'Body swipe changed page'
            tap(ui(), '目录')
            root = ui('directory-button')
            assert nodes(root, '主页面') and nodes(root, '搜索当前工作区') and not nodes(root, '新建')
            swipe(90, top + 400, right - 80, top + 400)
            assert nodes(ui(), '搜索当前工作区'), 'Directory swipe changed page'
            tap(ui(), '打开侧边栏')
            root = ui('sidebar-first-theme')
            assert nodes(root, '布谷笔记') and not any(nodes(root, name) for name in ('主页面', '目录', '分类管理'))
            tap(root, '切换主题')
            root = ui('sidebar-second-theme')
            if not nodes(root, '布谷笔记'):
                tap(root, '打开侧边栏')
                root = ui('sidebar-second-theme-open')
            assert nodes(root, '布谷笔记')
            back()

            adb('shell', 'am', 'force-stop', package)
            sql("""
                INSERT INTO folders(id,name,sort,parentId) VALUES
                    ('feedback-a','反馈甲',0,NULL), ('feedback-b','反馈乙',1,NULL),
                    ('feedback-a-child','重名目录',0,'feedback-a'), ('feedback-b-child','重名目录',0,'feedback-b');
                INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt)
                    VALUES ('feedback-move','待移动反馈笔记','synthetic',0,1,1);
            """)
            adb('shell', 'am', 'start', '-W', '-n', package + '/.MainActivity')
            tap(ui(), '目录')
            def folder_row(name):
                root = ui()
                return root, next(n for n in root.iter('node') if n.get('content-desc', '').startswith(name + '，层级'))
            def tap_node(node):
                x, y, xx, yy = bounds(node)
                adb('shell', 'input', 'tap', str(x + (xx - x) * 2 // 3), str((y + yy) // 2))
                time.sleep(.4)

            _, parent = folder_row('反馈甲')
            tap_node(parent)
            assert nodes(ui(), '重名目录')
            _, parent = folder_row('反馈甲')
            tap_node(parent)
            assert not nodes(ui(), '重名目录')
            tap(ui(), '主页面')
            assert nodes(ui(), '笔记正文')
            open_note('待移动反馈笔记')
            tap(ui(), '更多')
            tap(ui(), '移动位置')
            tap(ui(), '展开 反馈甲')
            tap(ui(), '重名目录')
            assert nodes(ui(), '目标：根目录 / 反馈甲 / 重名目录')
            tap(ui(), '取消')
            assert sql("SELECT coalesce(folderId,'root') FROM notes WHERE id='feedback-move'") == 'root'
            tap(ui(), '更多')
            tap(ui(), '移动位置')
            tap(ui(), '展开 反馈乙')
            tap(ui(), '重名目录')
            assert nodes(ui(), '目标：根目录 / 反馈乙 / 重名目录')
            sql("""
                CREATE TRIGGER feedback_fail_move BEFORE UPDATE OF folderId ON notes
                WHEN NEW.id='feedback-move' AND NEW.folderId='feedback-b-child'
                BEGIN SELECT RAISE(ABORT,'synthetic move failure'); END;
            """)
            try:
                tap(ui(), '确定')
                assert nodes(ui('move-retry'), '目标：根目录 / 反馈乙 / 重名目录')
                assert sql("SELECT coalesce(folderId,'root') FROM notes WHERE id='feedback-move'") == 'root'
            finally:
                sql('DROP TRIGGER IF EXISTS feedback_fail_move;')
            tap(ui(), '确定')
            assert sql("SELECT folderId FROM notes WHERE id='feedback-move'") == 'feedback-b-child'
            result['steps'].append('explicit page buttons, no page swipe, both sidebar themes, nested row expansion, cancel and retry of scoped movement, pure-image title and attachment hash')
        result['status'] = 'passed'
    except Exception:
        result['error'] = traceback.format_exc()
        try:
            ui('failure')
        except Exception:
            pass
        raise
    finally:
        (report / 'summary.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n')
        adb('shell', 'wm', 'size', 'reset')
        adb('shell', 'wm', 'density', 'reset')
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    print('PASS: v0.6.3 history, toolbar, popup and attachment save retry')


if __name__ == '__main__':
    main()
