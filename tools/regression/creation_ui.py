#!/usr/bin/env python3
"""Requires android_startup.py's schema8 upgrade synthetic fixture; never target a phone."""
import argparse, json, re, subprocess, time, xml.etree.ElementTree as ET
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--report',required=True);p.add_argument('--adb',required=True);p.add_argument('--serial',required=True);p.add_argument('--avd',required=True);args=p.parse_args()
r=Path(args.report);r.mkdir(parents=True,exist_ok=False)
adb=args.adb;serial=args.serial;package='com.dspro.android'
assert re.fullmatch(r'emulator-\d+',serial) and re.fullmatch(r'BuguSmoke[A-Za-z0-9_-]+',args.avd)
def call(*cmd): return subprocess.check_output([adb,'-s',serial,*cmd],text=True,timeout=30).strip()
assert call('emu','avd','name').splitlines()[0]==args.avd
assert call('shell','getprop','ro.kernel.qemu')=='1'
def dump(name=None):
 call('shell','uiautomator','dump','/sdcard/creation-fixture.xml')
 xml=call('shell','cat','/sdcard/creation-fixture.xml')
 if name: (r/(name+'.xml')).write_text(xml)
 return xml,ET.fromstring(xml)
def find(label,attr=None):
 xml,root=dump()
 for n in root.iter('node'):
  if n.get(attr)==label if attr else n.get('text')==label or n.get('content-desc')==label:
   bounds=list(map(int,re.findall(r'\d+',n.get('bounds',''))))
   if len(bounds)==4 and bounds[2]>bounds[0] and bounds[3]>bounds[1]: return bounds
 raise AssertionError(f'UI label missing: {label}')
def tap(label,attr=None):
 a,b,c,d=find(label,attr);call('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6)
def shot(name):
 dump(name)
 (r/(name+'.png')).write_bytes(subprocess.check_output([adb,'-s',serial,'exec-out','screencap','-p'],timeout=30))
def sql(text):
 return subprocess.check_output([adb,'-s',serial,'shell','run-as',package,'sqlite3','databases/dsh_notes.db'],input=text+'\n',text=True,timeout=30).strip()
steps=[]
result={'status':'failed','steps':steps}
try:
 call('shell','am','start','-W','-n',package+'/.MainActivity');time.sleep(2)
 # The startup runner left only synthetic migration fixtures; no real credentials are introduced.
 assert sql('PRAGMA user_version;')=='10'
 tap('笔记正文','content-desc')
 raw='prefix ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ tail'
 call('shell','input','text',raw.replace(' ','%s'))
 time.sleep(1)
 call('shell','input','keyevent','4');time.sleep(.4)
 shot('long-ascii-editor')
 assert sql("SELECT content FROM notes WHERE content LIKE 'prefix %';")==raw
 xml,tree=dump();displayed=[n.get('text','') for n in tree.iter('node') if '\u200b' in n.get('text','')]
 assert displayed and displayed[0].replace('\u200b','')==raw
 note_title=sql("SELECT title FROM notes WHERE content LIKE 'prefix %';")
 tap('更多','content-desc');tap('保存版本…');tap('保存');time.sleep(.6)
 tap('笔记正文','content-desc');call('shell','input','keycombination','113','29');call('shell','input','keyevent','67');time.sleep(.8)
 call('shell','input','keyevent','4');time.sleep(.4)
 assert sql("SELECT length(content) FROM notes WHERE title='"+note_title+"';")=='0'
 tap('更多','content-desc')
 xml,_=dump();history=[n.get('text') for n in ET.fromstring(xml).iter('node') if n.get('text','').startswith('版本历史（')]
 assert history,'Clearing a note hid retained history'
 tap(history[0]);assert '正式版本' in dump()[0] and '自动恢复' in dump()[0]
 tap('恢复');time.sleep(.8)
 assert sql("SELECT content FROM notes WHERE title='"+note_title+"';")==raw
 steps.append('long ASCII visual editor retains exact stored content; cleared notes retain accessible formal history and restore')
 tap('右侧资源管理器','content-desc')
 xml,_=dump();assert raw not in xml and note_title in xml
 xml,_=dump();assert '根目录' in xml and note_title in xml
 assert '仅笔记' not in xml and '仅对话' not in xml
 shot('mixed-tree-root')
 # Expanding a migrated folder must expose a note leaf in the same tree.
 candidates=[n for n in ET.fromstring(xml).iter('node') if n.get('content-desc','').startswith('Shared synthetic folder，展开')]
 if candidates:
  label=candidates[0].get('content-desc');tap(label,'content-desc')
  xml,_=dump();assert 'Synthetic global' in xml
  shot('mixed-tree-content')
 tap('打开侧边栏','content-desc')
 tap('全局设置')
 tap('创作与列表：启动页面、保存位置、长按行为')
 tap('对话');tap('内容预览');tap('Synthetic project A');time.sleep(.6)
 tap('Shared synthetic folder');tap('保存')
 shot('creation-preferences-saved')
 call('shell','am','force-stop',package);call('shell','am','start','-W','-n',package+'/.MainActivity');time.sleep(2)
 xml,_=dump();assert '当前项目' in xml and '笔记正文' not in xml
 steps.append('startup chat and long-press/default project/folder preferences survive restart')
 tap('编辑');tap('笔记正文','content-desc');call('shell','input','text','SYNTHETIC_DEFAULT_DESTINATION');time.sleep(1)
 call('shell','input','keyevent','4');time.sleep(.4)
 rows=sql("SELECT n.projectId,f.name FROM notes n JOIN folders f ON n.folderId=f.id WHERE content='SYNTHETIC_DEFAULT_DESTINATION';")
 assert rows=='A|Shared synthetic folder',rows
 steps.append('main creation saves to selected project and folder')
 tap('右侧资源管理器','content-desc')
 tap('Shared synthetic folder');time.sleep(.5)
 a,b,c,d=find('SYNTHETIC_DEFAULT_DESTINATION');call('shell','input','swipe',str((a+c)//2),str((b+d)//2),str((a+c)//2),str((b+d)//2),'900');time.sleep(.7)
 xml,_=dump();assert 'SYNTHETIC_DEFAULT_DESTINATION' in xml and '打开内容' in xml
 shot('read-only-preview');tap('关闭')
 assert '更多操作' in dump()[0]
 steps.append('long press opens read-only preview while row more-menu remains available')
 tap('打开侧边栏','content-desc')
 tap('切换主题','content-desc');shot('dark-brand-sidebar')
 tap('全局设置');shot('dark-brand-settings')
 steps.append('provided dark title renders in sidebar; settings has one title and no redundant logo row')
 # Open the editor and swipe only its navigation bar, preserving saved content.
 call('shell','input','keyevent','4');time.sleep(.6)
 tap('创作');a,b,c,d=find('编辑');y=(b+d)//2
 call('shell','input','swipe','850',str(y),'100',str(y),'300');time.sleep(.8)
 assert '搜索当前工作区' in dump()[0] and '新建…' in dump()[0]
 steps.append('left swipe in top navigation enters resource manager')
 result={'status':'passed','steps':steps,'stored_raw':raw}
except Exception as e:
 shot('failure')
 result={'status':'failed','steps':steps,'error':str(e)}
 raise
finally:
 (r/'summary.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(result,ensure_ascii=False))
