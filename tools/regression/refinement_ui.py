#!/usr/bin/env python3
"""v062 synthetic UI checks; only explicitly disposable BuguSmoke emulators."""
import argparse, json, re, subprocess, time, xml.etree.ElementTree as ET
from pathlib import Path
p=argparse.ArgumentParser()
for key in ('adb','serial','avd','report'):p.add_argument('--'+key,required=True)
p.add_argument('--seed-synthetic',action='store_true')
p.add_argument('--resume-search',action='store_true')
p.add_argument('--expected-api',choices=['35','37'])
a=p.parse_args();r=Path(a.report);r.mkdir(parents=True,exist_ok=False)
assert re.fullmatch(r'emulator-\d+',a.serial) and re.fullmatch(r'BuguSmokeV062[A-Za-z0-9_-]*',a.avd)
package='com.dspro.android'
def adb(*cmd, data=None):
 return subprocess.check_output([a.adb,'-s',a.serial,*cmd],input=data,text=True,timeout=45).strip()
assert adb('emu','avd','name').splitlines()[0]==a.avd
assert adb('shell','getprop','ro.kernel.qemu')=='1'
assert adb('shell','getprop','sys.boot_completed')=='1'
actual_api=adb('shell','getprop','ro.build.version.sdk')
assert a.expected_api is None or actual_api==a.expected_api, 'Actual system API mismatch'
def sql(query):return adb('shell','run-as',package,'sqlite3','databases/dsh_notes.db',data=query+'\n')
def dump(name=None):
 adb('shell','uiautomator','dump','/sdcard/v062-fixture.xml')
 xml=adb('shell','cat','/sdcard/v062-fixture.xml')
 if name:(r/(name+'.xml')).write_text(xml)
 return xml,ET.fromstring(xml)
def find(label,attr=None):
 _,root=dump()
 for n in root.iter('node'):
  if (n.get(attr)==label) if attr else (n.get('text')==label or n.get('content-desc')==label):
   b=list(map(int,re.findall(r'\d+',n.get('bounds',''))))
   if len(b)==4 and b[2]>b[0] and b[3]>b[1]:return b
 raise AssertionError('Missing UI: '+label)
def tap(label,attr=None):
 x,y,xx,yy=find(label,attr);adb('shell','input','tap',str((x+xx)//2),str((y+yy)//2));time.sleep(.45)
def back():adb('shell','input','keyevent','4');time.sleep(.4)
def shot(name):
 dump(name);(r/(name+'.png')).write_bytes(subprocess.check_output([a.adb,'-s',a.serial,'exec-out','screencap','-p'],timeout=30))
def swipe(x,y,xx,yy):adb('shell','input','swipe',str(x),str(y),str(xx),str(yy),'240');time.sleep(.7)
def editor():tap('打开侧边栏');tap('主页面')
def directory():
 if '搜索当前工作区' in dump()[0]:return
 tap('打开侧边栏');tap('目录')
def quote(s):return "'"+s.replace("'","''")+"'"
installed=adb('shell','pm','path',package).splitlines()[0].removeprefix('package:')
apk_hash=adb('shell','sha256sum',installed).split()[0]
steps=[];result={'status':'failed','steps':steps,'apk_sha256':apk_hash,'api':actual_api,'avd':a.avd}
raw='# Heading 中文😀\n\nFirst **bold** paragraph.\n\nSecond paragraph with [link](https://example.com).\n\n| A | B |\n| --- | ---: |\n| one | two |\n\n```\n**raw code**\n```\n\nLast paragraph'
try:
 if a.seed_synthetic:
  adb('shell','am','force-stop',package)
  assert sql('PRAGMA user_version;')=='10'
  sql("INSERT OR IGNORE INTO folders(id,name,sort,archivedAt,projectId,parentId) VALUES('v062-parent','Folder parent',0,NULL,NULL,NULL),('v062-child','Folder target',0,NULL,NULL,'v062-parent'),('v062-twin','Folder target',0,NULL,NULL,NULL);")
  sql("INSERT OR REPLACE INTO notes(id,title,content,folderId,projectId,pinned,createdAt,updatedAt,deletedAt,archivedAt) VALUES('v062-note','v062 synthetic',"+quote(raw)+",NULL,NULL,0,1,1,NULL,NULL);")
  sql("INSERT OR REPLACE INTO tags VALUES('v062-tag','test-tag',0,NULL); INSERT OR REPLACE INTO note_tags VALUES('v062-note','v062-tag');")
  sql("INSERT OR REPLACE INTO chat_sessions(id,projectId,title,createdAt,updatedAt,folderId) VALUES(6201,NULL,'2026-11-08 06:02:00',1,1,NULL);")
  sql("INSERT OR REPLACE INTO chat_messages(id,sessionId,role,text,status,time,sourcesJson,queriesJson,createdAt) VALUES(62011,6201,'user','你好','done','06:02','[]','[]',1);")
 adb('shell','am','start','-W','-n',package+'/.MainActivity');time.sleep(1)
 if not a.resume_search:
  directory();tap('v062 synthetic');time.sleep(.8)
  xml,_=dump();assert all(x not in xml for x in ('全文源码','正文预览','完成本段','位置与附件'))
  assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  shot('continuous-markdown')
  tap('笔记正文','content-desc');adb('shell','input','keycombination','113','29');adb('shell','input','text','REPLACEMENT');time.sleep(.8)
  assert sql("SELECT content FROM notes WHERE id='v062-note';")=='REPLACEMENT'
  tap('撤销');time.sleep(.8)
  assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  back()
  steps.append('full native replacement and toolbar undo preserve exact original Unicode Markdown in Room')
  sql("CREATE TRIGGER v062_fail_save BEFORE INSERT ON notes WHEN NEW.id='v062-note' BEGIN SELECT RAISE(ABORT,'synthetic-save-failure'); END;")
  try:
   tap('笔记正文');adb('shell','input','keycombination','113','29');adb('shell','input','text','GUARD_PENDING');time.sleep(.7)
   for _ in range(3):
    if 'mInputShown=true' not in adb('shell','dumpsys','input_method'):break
    back()
   swipe(1000,1800,160,1800)
   assert '笔记正文' in dump()[0] and '保存失败' in dump()[0]
   assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  finally:sql('DROP TRIGGER IF EXISTS v062_fail_save;')
  swipe(1000,1800,160,1800);assert '搜索当前工作区' in dump()[0]
  assert sql("SELECT content FROM notes WHERE id='v062-note';")=='GUARD_PENDING'
  swipe(180,1800,930,1800);tap('撤销');time.sleep(.8)
  assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  steps.append('forced save failure blocks page navigation; retry saves pending source and undo remains available')
  tap('标签');xml,_=dump();assert '#test-tag' in xml and '更改项目' not in xml and '新建分类' not in xml
  tap('#test-tag');time.sleep(.5);assert sql("SELECT count(*) FROM note_tags WHERE noteId='v062-note';")=='0'
  tap('#test-tag');time.sleep(.5);back()
  assert sql("SELECT count(*) FROM note_tags WHERE noteId='v062-note';")=='1'
  steps.append('label-only panel saves toggle and restores tag without changing ownership')
  tap('＋');tap('选择文件');back()
  assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  tap('＋');tap('选择照片');back()
  assert sql("SELECT content FROM notes WHERE id='v062-note';")==raw
  steps.append('file and photo picker cancellation preserves source')
  # Picker return may restore native editor focus; explicitly hide IME before body gestures.
  adb('shell','input','tap','120','850')  # End undo-restored selection with an explicit text tap.
  time.sleep(.4)
  for _ in range(3):
   if 'mInputShown=true' not in adb('shell','dumpsys','input_method'):break
   back()
  assert 'mInputShown=true' not in adb('shell','dumpsys','input_method')
  # Actual page gestures in body space, outside text/selection and horizontal tools.
  swipe(1000,1800,160,1800)
  assert '搜索当前工作区' in dump()[0]
  swipe(180,1800,930,1800)
  assert '笔记正文' in dump()[0] and 'v062 synthetic' in dump()[0]
  assert sql("SELECT count(*) FROM note_tags WHERE noteId='v062-note';")=='1'
  steps.append('body left/right swipes return to the same note and retain stored tags')
  tap('展开格式工具 ▾')
  bx,by,bxx,byy=find('粗体')
  tool_y=(by+byy)//2
  for _ in range(4):swipe(960,tool_y,470,tool_y)
  assert '笔记正文' in dump()[0]
  find('在笔记中查找和替换')
  shot('horizontal-tools')
 # Directory search opens a stable folder identity and expands its complete ancestry.
 directory();tap('搜索当前工作区')
 _,tree=dump();entry=next(n for n in tree.iter('node') if n.get('class')=='android.widget.EditText')
 b=list(map(int,re.findall(r'\d+',entry.get('bounds'))));adb('shell','input','tap',str((b[0]+b[2])//2),str((b[1]+b[3])//2));adb('shell','input','text','Folder');time.sleep(.8)
 shot('folder-search-query')
 target='未分类 / Folder parent / Folder target'
 xml,tree=dump();assert '全部文件夹' not in xml
 # The keyboard leaves different viewport heights on the two Android images.
 if target not in xml:
  result_list=next(n for n in tree.iter('node') if n.get('scrollable')=='true' and n.get('class')!='android.widget.HorizontalScrollView')
  left,top,right,bottom=map(int,re.findall(r'\d+',result_list.get('bounds')))
  x=(left+right)//2
  swipe(x,bottom-(bottom-top)//5,x,top+(bottom-top)//5)
 shot('folder-search');tap(target)
 assert 'Folder target，层级 2，当前位置' in dump()[0]
 steps.append('folder search shows full path and opens correct same-name nested folder')
 tap('根目录');tap('2026-11-08 06:02:00');xml,_=dump()
 assert '保存于：' not in xml and '记忆：' not in xml and '2026-11-08 06:02:00' not in xml
 assert '你好' in xml
 shot('chat-bubble')
 _,tree=dump();inputs=[n for n in tree.iter('node') if n.get('class')=='android.widget.EditText']
 b=list(map(int,re.findall(r'\d+',inputs[-1].get('bounds'))));x=(b[0]+b[2])//2;y=(b[1]+b[3])//2
 adb('shell','input','tap',str(x),str(y));adb('shell','input','text','SYNTHETIC_DRAFT');time.sleep(.6)
 assert re.search(r'mInputShown=true',adb('shell','dumpsys','input_method'))
 adb('shell','input','tap','850','900');time.sleep(.6)
 assert re.search(r'mInputShown=false',adb('shell','dumpsys','input_method'))
 assert 'SYNTHETIC_DRAFT' in dump()[0]
 steps.append('tap outside composer hides real soft keyboard and preserves draft')
 shot('chat-keyboard-dismissed')
 directory();editor();assert 'SYNTHETIC_DRAFT' in dump()[0]
 steps.append('sidebar main/directory route preserves active chat draft')
 result={'status':'passed','steps':steps,'android':adb('shell','getprop','ro.build.version.release'),'apk_sha256':apk_hash,'api':actual_api,'avd':a.avd}
except Exception as error:
 try:shot('failure')
 except Exception:pass
 result.update(error=str(error));raise
finally:
 (r/'summary.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(result,ensure_ascii=False))
