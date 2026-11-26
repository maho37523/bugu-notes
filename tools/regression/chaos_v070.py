#!/usr/bin/env python3
"""Exercise v0.7.0 startup, upgrade, system capture and promotion in a fresh BuguSmoke AVD."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.dspro.android"
ACTIVITY = PACKAGE + "/.MainActivity"
SHARED = "SyntheticShareV070"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--previous", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    assert re.fullmatch(r"emulator-\d+", args.serial) and args.avd.startswith("BuguSmoke")
    cmd = [args.adb, "-P", str(args.port), "-s", args.serial]
    args.report.mkdir(parents=True, exist_ok=False)
    summary = {"apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(), "checks": []}

    def adb(*arguments, input=None, check=True):
        result = subprocess.run([*cmd, *arguments], input=input, capture_output=True, text=True, timeout=50)
        if check and result.returncode:
            raise RuntimeError(f"{arguments}: {result.stdout} {result.stderr}")
        return result.stdout.strip()

    def sql(statement):
        return adb("shell", "run-as", PACKAGE, "sqlite3", "databases/dsh_notes.db", input=statement + "\n")

    def wait_for(probe, predicate, timeout=30):
        until = time.monotonic() + timeout
        last = None
        while time.monotonic() < until:
            last = probe()
            if predicate(last):
                return last
            time.sleep(0.5)
        raise AssertionError(f"Timed out. Last result: {str(last)[:300]}")

    def tree():
        file = "/sdcard/bugu-v070-window.xml"
        adb("shell", "uiautomator", "dump", file, check=False)
        return adb("shell", "cat", file, check=False)

    def snapshot(label):
        xml = tree()
        (args.report / (label + ".xml")).write_text(xml + "\n")
        with (args.report / (label + ".png")).open("wb") as image:
            subprocess.run([*cmd, "exec-out", "screencap", "-p"], stdout=image, check=True, timeout=25)
        return xml

    def start(*extra):
        result = adb("shell", "am", "start", "-W", "-n", ACTIVITY, *extra)
        assert "Status: ok" in result, result

    def tap(label):
        xml = wait_for(tree, lambda value: f'text="{label}"' in value)
        nodes = ET.fromstring(xml).findall(".//node")
        target = next(node for node in nodes if node.attrib.get("text") == label)
        left, top, right, bottom = map(int, re.findall(r"\d+", target.attrib["bounds"]))
        adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def passed(label):
        summary["checks"].append(label)
        print(f"PASS {label}", flush=True)

    try:
        assert adb("emu", "avd", "name").splitlines()[0] == args.avd
        assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
        assert adb("shell", "getprop", "ro.build.version.sdk") == "35"
        assert adb("shell", "getprop", "sys.boot_completed") == "1"
        assert not adb("shell", "pm", "path", PACKAGE, check=False), "AVD already contains an app"
        adb("install", str(args.apk))
        start()
        wait_for(tree, lambda xml: "案头" in xml and "黑洞" in xml)
        assert sql("PRAGMA user_version;") == "13"
        snapshot("fresh-library")
        passed("fresh startup and Room 13")
        # This instance was just installed by this invocation.
        adb("uninstall", PACKAGE)
        adb("install", str(args.previous))
        start()
        wait_for(tree, lambda xml: "打开侧边栏" in xml)
        adb("shell", "am", "force-stop", PACKAGE)
        assert sql("PRAGMA user_version;") == "12"
        sql("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) "
            "VALUES('legacy-v070','LegacyV070','Synthetic existing body',0,1,2);"
            "INSERT INTO chat_sessions(id,title,createdAt,updatedAt,boundNoteId) "
            "VALUES(71,'Synthetic session',1,2,'legacy-v070');")
        adb("install", "-r", str(args.apk))
        start()
        wait_for(tree, lambda xml: "案头" in xml and "黑洞" in xml)
        assert sql("PRAGMA user_version;") == "13"
        assert sql("SELECT content,isChaosEntry,mediaType,distillStatus FROM notes WHERE id='legacy-v070';") == "Synthetic existing body|0|TEXT|NONE"
        assert sql("SELECT boundNoteId FROM chat_sessions WHERE id=71;") == "legacy-v070"
        passed("12-to-13 device upgrade with note and collaboration preserved")
        start("-a", "android.intent.action.SEND", "-t", "text/plain", "--es", "android.intent.extra.TEXT", SHARED)
        wait_for(tree, lambda xml: "记录" in xml and SHARED in xml and "重试" in xml)
        assert sql(f"SELECT isChaosEntry,mediaType,distillStatus FROM notes WHERE content='{SHARED}';") == "1|TEXT|FAILED"
        tap("重试")
        wait_for(tree, lambda xml: "重试" in xml and SHARED in xml)
        snapshot("chaos-offline-retry")
        passed("system share capture and no-key retry")
        tap("更多操作")
        tap("移入笔记")
        tap("未分类")
        assert sql(f"SELECT isChaosEntry FROM notes WHERE content='{SHARED}';") == "0"
        tap("笔记")
        wait_for(tree, lambda xml: SHARED in xml and "新建笔记" in xml)
        passed("promotion preserves row and appears in formal directory")
        start("-a", "android.intent.action.PROCESS_TEXT", "-t", "text/plain",
              "--es", "android.intent.extra.PROCESS_TEXT", shlex.quote("SyntheticSelectedV070"))
        wait_for(tree, lambda xml: "SyntheticSelectedV070" in xml and "记录" in xml)
        assert sql("SELECT isChaosEntry FROM notes WHERE content='SyntheticSelectedV070';") == "1"
        passed("system selected-text capture")
        assert PACKAGE not in adb("logcat", "-b", "crash", "-d")
        summary["status"] = "passed"
    except Exception as error:
        summary.update(status="failed", error=str(error))
        raise
    finally:
        (args.report / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n")


if __name__ == "__main__":
    main()
