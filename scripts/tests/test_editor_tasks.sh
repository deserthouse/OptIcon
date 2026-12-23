#!/usr/bin/env bash
# 仅用 dumpsys 样例验证任务号读取，不连接 adb。运行 bash scripts/tests/test_editor_tasks.sh。
set -eu
source "$(dirname "$0")/../device/editor.sh"
PKG=io.github.deserthouse.opticon
as() {
  case "$*" in
    'dumpsys activity activities')
      echo "    topResumedActivity=ActivityRecord{aaa u0 $visible/.ui.MainActivity t613}"
      echo "    lastPausedActivity=ActivityRecord{bbb u0 $PKG/.ui.MainActivity t600}"
      ;;
    'dumpsys activity recents')
      echo "mHiddenTasks=[Task{aaa #611 type=standard A=10239:$PKG}, Task{bbb #600 type=standard A=10239:$PKG}]"
      echo "  * Recent #0: Task{ccc #2 type=standard A=10210:other.app}"
      if [ -n "$recent" ]; then echo "  * Recent #1: Task{ddd #$recent type=standard A=10239:$PKG}"; fi
      ;;
    *) exit 1 ;;
  esac
}

visible=$PKG
recent=613
test "$(editor_foreground_task)" = 613
test "$(editor_recent_task)" = 613
recent=616
test "$(editor_recent_task)" = 616
recent=""
test -z "$(editor_recent_task)"
visible=other.app
test -z "$(editor_foreground_task)"
echo "editor task selection passed"
