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
  # 批 5：选包走底部面板。面板打开时页面上有两处写着包名（当前包那一行、面板里的行），当前包的行尾有「Current」标记，
  # 点标记所在的行最稳
  tap_node "$W_PACK" && wait_node "Choose an icon pack" 0 15 >/dev/null || return 1
  dump; check "D28 选包面板里当前包有标记" node_xy "Current" || return 1
  shot d28-02b-pack-sheet
  tap_node "Current" && { sleep 2; dump; } && no_node "Choose an icon pack" || return 1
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
  # 批 5：当前包不可用时那一行仍是「Select an icon pack」，点开选包面板；面板里只有这一个包，它的名字只出现一次
  tap_node "Select an icon pack" && wait_node "Choose an icon pack" 0 20 >/dev/null && tap_node "$W_PACK" || return 1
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

grid_scroll_to() {  # grid_scroll_to 文字 [最多滑几次，默认 8]：选图网格里往上滑，直到这段文字出现在屏幕上。
  local k="${2:-8}" i    # 滑动起点留在键盘上方（输入查询词之后键盘可能还在）；一下滑多少随模拟器快慢变，所以循环到目标进了界面树
  dump; node_xy "$1" >/dev/null 2>&1 && return 0
  for i in $(seq 1 "$k"); do
    as input swipe 540 1350 540 650 500; sleep 1.5
    dump; node_xy "$1" >/dev/null 2>&1 && return 0
  done
  return 1
}
picker_sections() {  # 批 5：分段、「更多组件匹配」折叠、选包面板、从详情页当前素材行直达并定位
  local st=""
  open_detail "$W_APP" && detail_switch on || return 1
  tap_node "Current source" || return 1
  sleep 2
  scroll_to_node "Icon pack" && tap_node "Icon pack" || return 1
  w_known || return 1
  wait_text '[0-9]+ icons . [0-9]+ mappings' 90 >/dev/null || return 1
  dump
  check "D31 顶栏写明为哪个应用选图标" node_xy "Pick an icon for $W_APP" || return 1
  check "D31 图标包页没有换来源的下拉标题" no_node "Choose asset" || return 1
  # 分段：名字里带本应用提示词的排在最前（「名称相近」），标题带数量、独占一行
  check "D31 空查询第一段是「名称相近」，数量 = 已知答案" node_xy "Similar names · $similar_n" || return 1
  check "D31 网格里最靠上的段标题就是「名称相近」" python "$DIR/uinode.py" firstheading "$OUT/_ui.xml" "Similar names · $similar_n"
  check "D31 段标题独占一行、只占一行" python "$DIR/uinode.py" headerrow "$OUT/_ui.xml" "Similar names · $similar_n"
  shot d31-01-sections
  # 折叠：查询词同时命中别的组与「组件匹配」时，「更多组件匹配」默认折成一行（在名称匹配那一组之后，要往下滚）
  tap_node "Search icons or app name" || return 1
  sleep 1; as input text settings
  grid_scroll_to "More component matches · $fold_n" || { shot d31-02-no-fold; return 1; }
  check "D31 查询 settings 时「更多组件匹配」默认折叠成一行，数量 = 已知答案" true
  st=$(wait_text '[0-9]*/[0-9]* icons . [0-9]* mappings' 10) || return 1
  note "D31 查询 settings 后的计数行" "$st"
  check_eq "D31 查询 settings 的命中数 = 已知答案" "$(printf '%s' "$st" | sed 's#^\([0-9]*\)/.*#\1#')" "$settings_n"
  dump; shot d31-02-folded
  tap_node "More component matches · $fold_n" || return 1
  sleep 2; dump
  check "D31 点了折叠行之后这一组展开（出现「组件匹配」的标题）" node_xy "Component matches · $fold_n" || return 1
  check "D31 展开后没有折叠行了" no_node "More component matches · $fold_n"
  shot d31-03-unfolded
  # 清空重来：折叠回到默认
  tap_node "Clear search" || return 1
  sleep 1; as input text settings
  grid_scroll_to "More component matches · $fold_n" || return 1
  check "D31 清空重来后回到默认折叠" true
  # 选包面板：当前包有标记；按返回只收起面板、选择器还在
  tap_node "Clear search" || return 1
  tap_node "$W_PACK" && wait_node "Choose an icon pack" 0 15 >/dev/null || return 1
  dump
  check "D31 选包面板出现，当前包有标记" node_xy "Current" || return 1
  shot d31-04-pack-sheet
  as input keyevent BACK; sleep 2; dump
  check "D31 按返回收起面板，选择器还在" no_node "Choose an icon pack" && node_xy "Pick an icon for $W_APP" || return 1
  # 详情页直达：关掉选择器（没有改动），按老路选一枚、应用、保存、回首页再进详情；
  # 当前素材这一整行可点，进去就定位到已保存的图
  tap_node "Close" && wait_node "Current source" 0 20 >/dev/null || return 1
  editor_select_icon || return 1
  tap_node "Apply" && wait_node "$W_PACK_PKG" 0 20 >/dev/null || return 1
  tap_node "Save"; sleep 8
  tap_node "Back" && wait_node "Settings" 0 20 >/dev/null || return 1
  open_detail "$W_APP" || return 1
  wait_node "Current asset: $EDITOR_ICON" 0 20 >/dev/null || return 1
  shot d31-05-detail-row
  tap_node "Current asset: $EDITOR_ICON" || return 1
  # 等到那一枚滚进屏幕、预览条也在，才判：预览条随网格第一帧就画出来，定位要等分段的行算好才滚——只等「Locate selection」
  # 的那一份界面树里图标还没滚进来（批 5 整跑 b5c：停止时的界面上图标在、选中、预览齐全，脚本却判成「不在屏幕上」）
  local left=30
  while [ "$left" -gt 0 ]; do
    dump
    node_xy "$EDITOR_ICON" >/dev/null 2>&1 && node_xy "Locate selection" >/dev/null 2>&1 && break
    sleep 2; left=$((left - 2))
  done
  [ "$left" -gt 0 ] || { check "D31 从当前素材行进入：30 秒内已保存的图标与预览条没有一起出现" false; return 1; }
  check "D31 从当前素材行进入：定位到已保存的图（选中、预览齐全）" picker_selected || return 1
  check "D31 定位到的图标在屏幕上" node_xy "$EDITOR_ICON" || return 1
  shot d31-06-located
  tap_node "Close" && wait_node "Current asset: $EDITOR_ICON" 0 20 >/dev/null || return 1
  leave_discard
  check_eq "D31 只是看了看：配置没变" "$(prefs_cat | prefs_get "pack_drawable_$W_APP_PKG")" "$EDITOR_ICON"
}

d31() { editor_case d31 picker_sections; }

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
  # 批 5：只装了一个图标包时默认就选它；顶栏写明为哪个应用选图标
  tap_node "Icon pack" && wait_node "Search icons" 0 60 >/dev/null || return 1
  # 界面树里的文字是截断之前的那一句（AGENTS.md，2026-12-12）：这条只核对「标题在、写的是哪个应用」；截没截靠截图与下面的几何断言
  check "D30 顶栏写明为哪个应用选图标" node_xy "Pick an icon for $W_APP"
  # 几何：标题的高度不超过同屏一行正文（搜索框的占位文字）的 2.5 倍——两行与三行之间；不依赖字体缩放曲线与密度的具体数
  tb=$(python "$DIR/nodebox.py" box "$OUT/_ui.xml" "Pick an icon for.*"); read -r _ t _ b <<< "$tb"
  lb=$(python "$DIR/nodebox.py" box "$OUT/_ui.xml" "Search icons"); read -r _ lt _ lb <<< "$lb"
  check "D30（2 倍字体、短屏）顶栏标题不超过两行（与同屏一行正文比）" test -n "${b:-}${t:-}${lb:-}${lt:-}" -a $(( (b - t) * 10 )) -le $(( (lb - lt) * 25 ))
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
