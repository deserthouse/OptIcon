#!/usr/bin/env bash
# 由 run_suite.sh 载入。editor_case 负责基线检查、失败留图与偏好还原。

picker_selected() {
  node_xy "Selected $W_PACK · $EDITOR_ICON" >/dev/null &&
    node_xy "Original icon" >/dev/null && node_xy "Dark status bar" >/dev/null &&
    node_xy "Light status bar" >/dev/null && node_xy "Locate selection" >/dev/null &&
    [ "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" = true ]
}

picker_preview() {
  open_detail "$W_APP" && editor_select_icon || return 1
  check "D28 选中项标明包和名称，原图及深浅两种预览齐全" picker_selected || return 1
  check "D28 选图时详情页不接收触摸或读屏焦点" no_node "Current source" || return 1
  shot d28-01-selected
  # 直接追加到 hammer 仍能命中按应用提示返回的结果，必须先清空。
  tap_node "Clear search" && tap_node "Search icons or app name" || return 1
  sleep 1
  as input text zzzzzzzzzzzzz
  wait_node "No matching icons" 0 25 >/dev/null || return 1
  check "D28 搜索无结果，仍明确显示将要应用的图标" picker_selected || return 1
  shot d28-02-empty
  tap_node "$W_PACK" && wait_node "$W_PACK" 0 15 >/dev/null && tap_node "$W_PACK" || return 1
  wait_node "No matching icons" 0 15 >/dev/null || return 1
  check "D28 重选同一包不清搜索和选择" picker_selected || return 1
  tap_node "Locate selection" && wait_node "$EDITOR_ICON" 0 30 >/dev/null || return 1
  check "D28 定位清空过滤并回到选中项" node_xy "Search icons or app name" || return 1
  check "D28 定位不清除预览" picker_selected || return 1
  shot d28-03-located
  tap_node "Close" || return 1
  check "D28 取消后保留原来源" wait_node "Rule library (ANIP)" 0 20 || return 1
  leave_discard
  check_eq "D28 没有写入图标偏好" "$(prefs_cat | prefs_get "pack_drawable_$W_APP_PKG")" "" || return 1
  check "D28 没有写入私有文件或共享图" picker_no_output
}

picker_no_output() {
  as test ! -e "$SHARED/$W_APP_PKG.opticon" &&
    su_ "test ! -e $W_BAKED/$W_APP_PKG.png && test ! -e $W_BAKED/$W_APP_PKG.meta"
}

picker_missing() {
  local missing=io.suite.absent.iconpack
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d29-missing.xml" auto_lib_update=false \
    "method_enabled_$W_APP_PKG=true" "strategy_$W_APP_PKG=ASSET_IMPORT" "asset_sub_$W_APP_PKG=ICON_PACK" \
    "icon_pack_$W_APP_PKG=$missing" "pack_drawable_$W_APP_PKG=$EDITOR_ICON" >/dev/null || return 1
  prefs_inject "$OUT/p-d29-missing.xml" && open_detail "$W_APP" || return 1
  wait_node "$missing" 0 20 >/dev/null && tap_node "Current source" || return 1
  sleep 2
  scroll_to_node "Icon pack" && tap_node "Icon pack" || return 1
  wait_node "Check again" 0 20 >/dev/null || return 1
  check "D29 明示失效包" ui_text "$missing is unavailable.*" || return 1
  check "D29 失效包不展示旧候选" no_node "$EDITOR_ICON" || return 1
  check_eq "D29 不能应用失效来源" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" false || return 1
  shot d29-01-unavailable
  tap_node "Check again" && wait_node "Check again" 0 20 >/dev/null || return 1
  tap_node "Select an icon pack" && wait_node "$W_PACK" 0 20 >/dev/null && tap_node "$W_PACK" || return 1
  wait_text '[0-9]+ icons . [0-9]+ mappings' 90 >/dev/null || return 1
  dump || return 1
  check_eq "D29 换到有效包不继承同名图" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" false || return 1
  shot d29-02-new-pack
  tap_node "Close" && wait_node "$missing" 0 20 >/dev/null || return 1
  check_eq "D29 取消不覆盖原来源" "$(prefs_cat | prefs_get "icon_pack_$W_APP_PKG")" "$missing" || return 1
  check "D29 未生成或交付替代图" picker_no_output
}

d28() { editor_case d28 picker_preview; }
d29() { editor_case d29 picker_missing; }

# 短屏必须从来源入口进入并点到结果格。只接受本套件约定的原始显示参数，
# 避免 reset 覆盖测试者已设置的设备尺寸。
PICKER_DISPLAY_CHANGED=0
picker_restore_display() {
  [ "$PICKER_DISPLAY_CHANGED" = 1 ] || return 0
  as wm size reset
  as wm density reset
  as settings put system font_scale "$FONT0"
  if [ "$IME0" = null ]; then as settings delete secure show_ime_with_hard_keyboard
  else as settings put secure show_ime_with_hard_keyboard "$IME0"; fi
  sleep 3
  check_eq "D30 还原分辨率" "$(as wm size)" "$PICKER_SIZE" || return 1
  check_eq "D30 还原密度" "$(as wm density)" "$PICKER_DENSITY" || return 1
  check_eq "D30 还原字体" "$(as settings get system font_scale | tr -d '\r')" "$FONT0" || return 1
  check_eq "D30 还原输入法设置" "$(as settings get secure show_ime_with_hard_keyboard | tr -d '\r')" "$IME0" || return 1
  PICKER_DISPLAY_CHANGED=0
}

picker_short() {
  local i xy y top
  open_detail "$W_APP" && detail_switch on || return 1
  PICKER_SIZE=$(as wm size)
  PICKER_DENSITY=$(as wm density)
  [[ "$PICKER_SIZE" == "Physical size: "* && "$PICKER_DENSITY" == "Physical density: "* &&
     "$PICKER_SIZE$PICKER_DENSITY" != *Override* && -n "$FONT0" && -n "$IME0" ]] || return 1
  PICKER_DISPLAY_CHANGED=1
  as wm size 720x1240 && as wm density 320 && as settings put system font_scale 2.0 &&
    as settings put secure show_ime_with_hard_keyboard 1 || return 1
  sleep 3
  check "D30 短屏生效" grep_has "$(as wm size)" "Override size: 720x1240" || return 1
  check "D30 320 dpi 生效" grep_has "$(as wm density)" "Override density: 320" || return 1
  check_eq "D30 2 倍字体生效" "$(as settings get system font_scale | tr -d '\r')" 2.0 || return 1
  wait_node "Current source" 0 20 >/dev/null && tap_node "Current source" || return 1
  sleep 2
  for i in 1 2 3 4 5; do
    dump || return 1
    xy=$(node_xy "Icon pack") && [ "${xy#* }" -lt 1070 ] && break
    as input swipe 385 1044 385 412 352
    sleep 1
  done
  shot d30-01-sources
  tap_node "Icon pack" && wait_node "Select an icon pack" 0 20 >/dev/null || return 1
  tap_node "Select an icon pack" && wait_node "$W_PACK" 0 20 >/dev/null && tap_node "$W_PACK" || return 1
  wait_node "Search icons" 0 60 >/dev/null || return 1
  shot d30-02-grid
  check_eq "D30 未选择时不可应用" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" false || return 1
  tap_node "Search icons" || return 1
  sleep 2
  as input text "$EDITOR_ICON"
  wait_node "$EDITOR_ICON" 1 30 >/dev/null || return 1
  shot d30-03-ime
  top=$(ime_top)
  note "D30 贴底输入法上沿" "${top:-未检测到贴底键盘}"
  check "D30 贴底键盘已弹出" test -n "$top" || return 1
  xy=$(node_xy "$EDITOR_ICON" 1) || return 1
  y=${xy#* }
  check "D30 候选在键盘上方" test "$y" -lt "$top" || return 1
  as input tap $xy
  wait_node "Locate selection" 0 20 >/dev/null || return 1
  shot d30-04-selected
  xy=$(node_xy "Light status bar") || return 1
  check "D30 选中即时预览在键盘上方" test "${xy#* }" -lt "$top" || return 1
  check_eq "D30 选中后可以应用" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" true || return 1
  tap_node "Apply" && wait_node "$W_PACK_PKG" 0 20 >/dev/null || return 1
  check "D30 确认只带回草稿" picker_no_output || return 1
  leave_discard
  picker_restore_display
}

d30() {
  editor_case d30 picker_short
  picker_restore_display || SCENARIO_DONE=0
}
