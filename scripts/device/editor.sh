#!/usr/bin/env bash
# 由 run_suite.sh 载入，共用 lib.sh、批 W 的测试应用和图标包。只操作基线里没有自定义的包。

editor_select_icon() {
  detail_switch on
  tap_node "Current source" || return 1
  sleep 2
  scroll_to_node "Icon pack" && tap_node "Icon pack" || return 1
  # 批 5：图标包页顶栏写明为哪个应用选图标；只装了一个图标包时默认就选它，进来直接等计数行
  wait_text '[0-9]+ icons . [0-9]+ mappings' 90 >/dev/null || return 1
  tap_node "Search icons or app name" || return 1
  sleep 1
  as input text "$EDITOR_ICON"
  # 第 0 个同名节点是搜索输入框，第 1 个才是结果格的图标。
  wait_node "$EDITOR_ICON" 1 30 >/dev/null && tap_node "$EDITOR_ICON" 1 || return 1
  sleep 2
  dump || return 1
  check_eq "选中结果格后可以应用" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" true || return 1
}

editor_pick_icon() {
  editor_select_icon || return 1
  # 批 5：详情页的当前素材整行是一个读屏节点（「Current asset: <名字>」），图标名不再是单独的文字节点
  tap_node "Apply" && wait_node "$W_PACK_PKG" 0 20 >/dev/null && node_xy "Current asset: $EDITOR_ICON" >/dev/null
}

editor_saved() {  # 配置与文件两侧都要达到预期。不能把未加载、命令失败或空偏好当成关闭。
  local on="$1" n
  for n in $(seq 1 15); do
    if [ "$(prefs_cat | prefs_get "method_enabled_$W_APP_PKG")" = "$on" ]; then
      if [ "$on" = true ]; then
        as test -s "$SHARED/$W_APP_PKG.opticon" && su_ "test -s $W_BAKED/$W_APP_PKG.png && test -s $W_BAKED/$W_APP_PKG.meta" && return 0
      else
        as test ! -e "$SHARED/$W_APP_PKG.opticon" && su_ "test ! -e $W_BAKED/$W_APP_PKG.png && test ! -e $W_BAKED/$W_APP_PKG.meta" && return 0
      fi
    fi
    sleep 1
  done
  return 1
}

editor_recreate() {  # 后台回收后从同一张最近任务卡恢复，不能用 force-stop 或启动新任务代替
  local name="$1" old now task recent again w h i
  old=$(as pidof "$PKG" | tr -d '\r')
  task=$(editor_foreground_task)
  [[ "$old" =~ ^[0-9]+$ && "$task" =~ ^[0-9]+$ ]] || return 1
  as input keyevent HOME
  sleep 3
  as am kill "$PKG" || return 1
  # am kill 只结束「此刻可以结束」的进程，发出的那一刻不可以就什么都不做（2027-01-01 整跑 d27 第三次回收：回桌面 3 秒后
  # 发出的那一次没起作用，事件日志里没有 am_kill 记录，19 秒后 force-stop 才退；同一流程单独复现三次都是一次就退）。
  # 所以在等待窗口里每秒重发，而不是发一次干等——判定不变：进程要在窗口内退出、最近任务还在。
  for i in $(seq 1 12); do
    as pidof "$PKG" >/dev/null || break
    as am kill "$PKG"
    sleep 1
  done
  now=$(as pidof "$PKG" | tr -d '\r')
  recent=$(editor_recent_task)
  note "$name 后台回收" "前台任务 $task，最近任务 $recent，原进程 $old，回收后进程 ${now:-无}"
  check "$name 后台进程已退出，最近任务仍在" test -z "$now" -a "$recent" = "$task" || return 1
  read -r w h <<< "$(screen_wh)"
  as input keyevent APP_SWITCH
  sleep 2
  as input tap "$((w/2))" "$((h*44/100))"
  # 等页面标志和应用名都出现再判：只等「Enable custom notification icon」的那一份界面树里顶栏的应用名可能还没画出来
  # （2027-01-02 批 5 整跑 b5b 的 d27-pipe：详情其实恢复对了，失败截图里应用名、来源、文字都在，脚本却按「没恢复」提前返回）
  local left=30
  while [ "$left" -gt 0 ]; do
    dump
    node_xy "Enable custom notification icon" >/dev/null 2>&1 && node_xy "$W_APP" >/dev/null 2>&1 && break
    sleep 2; left=$((left - 2))
  done
  [ "$left" -gt 0 ] || { note "$name 恢复等待" "30 秒内界面树里没有同时出现页面标志与应用名"; return 1; }
  now=$(as pidof "$PKG" | tr -d '\r')
  again=$(editor_foreground_task)
  note "$name 任务与进程" "task $task → $again, pid $old → $now"
  check "$name 同一任务由新进程恢复原详情" test "$again" = "$task" -a -n "$now" -a "$old" != "$now" || return 1
  sleep 2
  shot "$name"
}
editor_foreground_task() {
  as dumpsys activity activities | tr -d '\r' | grep -F " $PKG/" |
    sed -n 's/^[[:space:]]*topResumedActivity=.* t\([0-9][0-9]*\)[ }].*/\1/p' | head -1
}
editor_recent_task() {
  # 多轮冷启动后，mHiddenTasks 可能先列出一批同包名的历史任务。只认真正的最近任务卡。
  as dumpsys activity recents | tr -d '\r' | grep -F ":$PKG}" |
    sed -n 's/^[[:space:]]*\* Recent #[0-9][0-9]*: Task{[^ ]* #\([0-9][0-9]*\) .*/\1/p' | head -1
}

editor_off() {
  node_xy "Source: Disabled" >/dev/null && no_node "Current source" &&
    grep -q 'checkable="true" checked="false"' "$OUT/_ui.xml"
}

editor_disable() {
  local route
  open_detail "$W_APP" && editor_pick_icon || return 1
  for route in top leave; do
    detail_switch on
    wait_node "Current asset: $EDITOR_ICON" 0 15 >/dev/null && tap_node "Save" || return 1
    check "D26 $route 启用保存已提交，共享文件和私有图、元数据都在" editor_saved true || return 1
    check_eq "D26 $route 提交的图标是所选图标" "$(prefs_cat | prefs_get "pack_drawable_$W_APP_PKG")" "$EDITOR_ICON" || return 1
    shot "d26-$route-on"
    detail_switch off
    wait_node "Source: Disabled" 0 15 >/dev/null || return 1
    if [ "$route" = top ]; then
      tap_node "Save" || return 1
    else
      as input keyevent BACK
      wait_node "Unsaved changes" 0 15 >/dev/null && tap_node "Save &amp; leave" || return 1
    fi
    check "D26 $route 关闭已提交，共享文件和私有图、元数据都已撤销" editor_saved false || return 1
    if [ "$route" = top ]; then
      dump || return 1
      check "D26 仍在详情页，关闭保存已退出等待" node_xy "Save" || return 1
      tap_node "Back" && wait_node "Settings" 0 15 >/dev/null || return 1
      open_detail "$W_APP" || return 1
      editor_recreate "d26-top-saved" || return 1
      check "D26 关闭保存后恢复详情，开关和来源均为停用" editor_off || return 1
      tap_node "Back" || return 1
    fi
    check "D26 $route 保存后回到首页，无等待或未保存提示" wait_node "Settings" 0 20 || return 1
    open_detail "$W_APP" || return 1
    check "D26 $route 冷启动仍为关闭" wait_node "Source: Disabled" 0 15 || return 1
    shot "d26-$route-reopened"
  done
  tap_node "Back" && wait_node "Settings" 0 15 >/dev/null
}

editor_text() {  # 只传下面三个固定的用例值，竖线须作为字面量交给 Android
  tap_node "Current source" || return 1
  sleep 2
  scroll_to_node "Emoji / text" && tap_node "Emoji / text" || return 1
  wait_node "Emoji or text" 0 15 >/dev/null && tap_field 0 || return 1   # 批 3：提示改了措辞（不再是「single character」）
  sleep 1
  as input keyevent KEYCODE_MOVE_END KEYCODE_DEL KEYCODE_DEL KEYCODE_DEL
  as "input text '$1'"
  sleep 1
  tap_node "OK" && wait_node "Current source" 0 15 >/dev/null && node_xy "$1" >/dev/null
}

editor_draft() {
  local word name
  open_detail "$W_APP" && editor_pick_icon || return 1
  check_eq "D27 未保存的图标尚未写进偏好" "$(prefs_cat | prefs_get "pack_drawable_$W_APP_PKG")" "" || return 1
  editor_recreate d27-pack || return 1
  check "D27 最后一次操作是选图，恢复图标包" node_xy "$W_PACK_PKG" || return 1
  check "D27 同时恢复具体图标" node_xy "Current asset: $EDITOR_ICON" || return 1
  for word in AB '|' 'A|B'; do
    case "$word" in AB) name=plain;; '|') name=bar;; *) name=pipe;; esac
    editor_text "$word" || return 1
    editor_recreate "d27-$name" || return 1
    check "D27 最后一次操作是输入 $word，恢复完整文字" node_xy "$word" || return 1
  done
  detail_switch off
  wait_node "Source: Disabled" 0 15 >/dev/null || return 1
  editor_recreate d27-off || return 1
  check "D27 最后一次操作是关闭，恢复后仍为关闭" editor_off || return 1
  detail_switch on
  check "D27 重新开启仍显示 A|B" wait_node "A|B" 0 15 || return 1
  tap_node "Back" && wait_node "Unsaved changes" 0 15 >/dev/null && tap_node "Discard draft" || return 1   # 批 3：按钮写明丢的是草稿
  wait_node "Settings" 0 15 >/dev/null && open_detail "$W_APP" || return 1
  check "D27 放弃后重新进入已回到原配置" wait_node "Source: Disabled" 0 15 || return 1
  detail_switch on
  check "D27 旧图标与文字均未复活" wait_node "Rule library (ANIP)" 0 15 || return 1
  leave_discard
  check_eq "D27 没有把草稿写成正式配置" "$(prefs_cat | prefs_get "emoji_text_$W_APP_PKG")" ""
}

editor_case() {
  local name="$1" body="$2" rc=0
  check "$name 测试应用未配置且无烘焙文件" w_base_ok || return
  check "$name 没有已有的共享交付文件" as test ! -e "$SHARED/$W_APP_PKG.opticon" || return
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-$name.xml" emoji_unlocked=true auto_lib_update=false >/dev/null || return
  prefs_inject "$OUT/p-$name.xml" || return
  "$body" || rc=1
  if [ "$rc" != 0 ]; then
    shot "$name-failed"
    note "$name 停止时的界面" "$(screen_texts)"
  fi
  a logcat -d -s OptIcon/PubCoord:V OptIcon/PublishTx:V OptIcon/AppDetailVM:V > "$OUT/$name-editor.log"
  prefs_inject "$OUT/backup/optcon_prefs.xml" || return
  if [ "$rc" = 0 ]; then SCENARIO_DONE=1; fi
}

EDITOR_ICON="${EDITOR_ICON:-hammer}"
d26() { editor_case d26 editor_disable; }
d27() { editor_case d27 editor_draft; }
