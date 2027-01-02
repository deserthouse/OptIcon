#!/usr/bin/env bash
# OptIcon 设备验证套件：一条命令跑完发版前应过的设备场景，输出逐项 PASS/FAIL 的报告。
#
# 用法（项目根目录；先启动 OptIcon_A16_root、装好被测的调试包；hook 不用管，开跑时会重新加载）：
#   bash scripts/device/run_suite.sh                  # 全部场景（约 35 分钟，含一次重启）
#   bash scripts/device/run_suite.sh --only d1,d4     # 只跑指定场景
#   bash scripts/device/run_suite.sh --skip d6b       # 跳过指定场景（d6b 最慢；d5 / d6 / d9 / d10 / d13 / d14 需要外网，d15 还要下几百 MB）
#
# 前提：调试包（带测试接收器与明文流量声明）、root（su）、宿主机不忙（CPU 持续低于 60%，否则不跑）。
# 三道闸：宿主机负载、设备状态（有窗口持有焦点、锁屏没有挂着）、场景完整（导航失败即停，不留凭空通过的检查）。
# 批 W 的场景（d17~d24，2026-12-01）：格式修复 / 非方图 / 归一化与重做 / 图标包聚合 / Material 网格 / 文案 / 地址校验 / 源列表的行。
# d25（2026-12-12）：视觉审查修复批的几何与对比度——开关留在原位、来源行与开关一致、48dp 触摸目标、标签对比度、顶栏徽章。
# d26、d27：单应用关闭保存与同一任务的后台进程回收。
# d28–d30：图标包临时选择、即时预览、失效来源和短屏大字。
# 细节见同目录 README.md。
# 套件自带备份与还原（偏好文件、显示设置、通知权限、图标库；PIN 用完即清），还原失败会在报告里标出。
# 视觉项（d8）只采集截图与几何数据并做基础断言；审美判读由具备视觉能力的模型或人来做。
# 报告末尾的「原始证据」一节留有关键日志文件、哈希与目录清单，供复核结论。
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
command -v cygpath >/dev/null 2>&1 && ROOT="$(cygpath -m "$ROOT")"
PORT="${PORT:-28765}"
ONLY=""; SKIP=""
while [ $# -gt 0 ]; do
  case "$1" in
    --only) ONLY="$2"; shift 2;;
    --skip) SKIP="$2"; shift 2;;
    *) echo "未知参数：$1" >&2; exit 2;;
  esac
done

OUT="$ROOT/tests/device-reports/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT/backup"
source "$ROOT/scripts/device/lib.sh"

SERVER_PID=""; PIN_SET=0; PICP_HASH0=""; RESTORE_FAILED=0
SYSUI_PID0=""; FONT0=""; NIGHT0=""; ACCEL0=""; IME0=""; COOLDOWN0=""; NOTIF_GRANTED0=""; PROXY0=""; PROXY_ORIGIN0=""; PROXY_TUNNEL_PORT=""; MASTER0=""
HAD_MIRROR_PLAIN=0; HAD_MIRROR_CUSTOM=0

# ── 导航 ──
goto_picp() {  # 设置页滚到「应用图标源」分区，输出 "同步按钮x 同步按钮y 标题y"
  open_settings || return 1
  local xy
  as input swipe 540 2100 540 1150 500; sleep 2; dump
  xy=$(section_sync_xy "App Icon Sources")
  if [ -z "$xy" ] && node_xy "Notification Icon Sources" >/dev/null 2>&1; then   # 页面还在顶部：那一下滑动没有生效
    log "滑动没有生效——再滑一次"
    as input swipe 540 2100 540 1150 500; sleep 2; dump; xy=$(section_sync_xy "App Icon Sources")
  fi
  [ -n "$xy" ] || { log "设置页上没找到「应用图标源」分区的同步按钮"; device_diag "picp-section-not-found"; return 1; }
  echo "$xy"
}
scroll_to_add() {  # 大字体下把「应用图标源」分区的添加按钮滚进屏幕，输出其坐标
  local k xy seen=0 sig="" prev=""
  for k in $(seq 1 14); do
    dump
    sig=$(md5sum "$OUT/_ui.xml" | cut -c1-32)
    [ "$sig" != "$prev" ] || { log "已经滚到底，没找到「应用图标源」分区的添加按钮"; return 1; }
    prev=$sig
    xy=$(python - "$OUT/_ui.xml" "$seen" <<'PY'
import io, re, sys
s = io.open(sys.argv[1], encoding="utf-8", errors="replace").read(); nodes = []
for m in re.finditer(r"<node [^>]*>", s):
    n = m.group(0)
    b = [int(x) for x in re.findall(r"\d+", (re.search(r'bounds="([^"]*)"', n) or [0, ""])[1])]
    nodes.append((b, (re.search(r'text="([^"]*)"', n) or [None, ""])[1]))
bottom = max(b[3] for b, t in nodes)
inside = sys.argv[2] == "1"      # 之前的某一帧里见过分区标题：标题现在可能已经滚出屏幕上沿
for b, t in sorted(nodes, key=lambda x: x[0][1]):   # 自上而下：标题之后的第一个「Add Custom」就是它的
    if t == "App Icon Sources":
        inside = True
    elif inside and t == "Add Custom" and b[1] > 330 and b[3] < bottom - 120:
        print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2); break
PY
)
    if [ -n "$xy" ]; then echo "$xy"; return 0; fi
    node_xy "App Icon Sources" >/dev/null 2>&1 && seen=1
    as input swipe 540 2000 540 1100 500; sleep 1.5
  done
  return 1
}
tap_auto_update() {  # 「Auto lib update (background)」这一行在设置页下方，页面停在顶部时不在屏幕上：
                     # 不在屏幕上就先滚到它所在的分区再点（2026-11-29 d14 首次上设备时漏了这一步，后面全落空）
  dump && node_xy "Auto lib update (background)" >/dev/null 2>&1 || goto_picp >/dev/null \
    || { log "没找到「Auto lib update (background)」这一行"; return 1; }
  tap_node "Auto lib update (background)"
}

# ═══════════════ 场景 ═══════════════

d1() {  # 没有自定义源 → 添加首个 PICP 源
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d1.xml" \
    custom_sub_sources- active_picp_source- active_ania_source- custom_sources_formats_migrated- picp_size_confirmed- >/dev/null
  prefs_inject "$OUT/p-d1.xml"
  goto_picp >/dev/null || { check "D1 进入应用图标源分区" false; return; }
  tap_below "App Icon Sources" "Add Custom"; sleep 2
  tap_field 0; sleep 1; as input text "SuitePICP"; sleep 1            # 0 = 名称，1 = 地址
  tap_field 1; sleep 1; as input text "http://127.0.0.1:$PORT/good.zip"; sleep 1
  tap_node "PICP zipball"; sleep 1; shot_dialog d1-01-add-dialog || true
  tap_node "Add"; sleep 3
  goto_picp >/dev/null; shot d1-02-after-add    # 冷启动重进：顺带验证落盘
  check "D1 新源出现在应用图标源分区" placed picp "SuitePICP"
  check "D1 新源不在通知图标源分区" not_placed notif "SuitePICP"
  check_eq "D1 落盘格式未被迁移覆盖" "$(prefs_cat | prefs_get custom_sub_sources | json_field format)" PICP_ZIPBALL
  check "D1 迁移标记已写入" test -n "$(prefs_cat | prefs_get custom_sources_formats_migrated)"
  note "D1 落盘的自定义源" "$(prefs_cat | prefs_get custom_sub_sources)"
  note "D1 迁移标记" "$(prefs_cat | prefs_get custom_sources_formats_migrated)"
  tap_row_button "SuitePICP" "More options"; sleep 1; tap_node "Edit source"; sleep 2; shot_dialog d1-03-edit-dialog || true
  check "D1 编辑对话框回显 PICP 为选中" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _picp_checked
  check "D1 选项之间的空隙明显大于一项内部的空隙" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _grouped
  check "D1 每个选项的标题都在自己那一行之内" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _titles_inside
  SCENARIO_DONE=1
}

d2() {  # 升级前数据：不带格式字段、被选为当前应用图标源的自定义源
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d2.xml" \
    'custom_sub_sources=[{"id":"custom_1","name":"OldZip","url":"https://example.com/old/pack.zip","description":""}]' \
    active_picp_source=custom_1 active_ania_source- custom_sources_formats_migrated- picp_size_confirmed- >/dev/null
  prefs_inject "$OUT/p-d2.xml"
  goto_picp >/dev/null || { check "D2 进入应用图标源分区" false; return; }
  shot d2-01-after-upgrade
  check "D2 旧的自定义应用图标源仍在该分区" placed picp "OldZip"
  check "D2 它不在通知图标源分区" not_placed notif "OldZip"
  check_eq "D2 迁移判为 PICP 整库包" "$(prefs_cat | prefs_get custom_sub_sources | json_field format)" PICP_ZIPBALL
  check_eq "D2 选中项未被重置" "$(prefs_cat | prefs_get active_picp_source)" custom_1
  SCENARIO_DONE=1
}

d3() {  # 无法判定的旧源
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d3.xml" \
    'custom_sub_sources=[{"id":"custom_2","name":"Mystery","url":"https://example.com/mystery","description":""}]' \
    active_picp_source- active_ania_source- custom_sources_formats_migrated- picp_size_confirmed- >/dev/null
  prefs_inject "$OUT/p-d3.xml"
  local hint="Data format not chosen yet"
  goto_picp >/dev/null || { check "D3 进入应用图标源分区" false; return; }
  shot d3-01-both-lists
  check "D3 待确认的源出现在通知图标源分区" placed notif "Mystery"
  check "D3 待确认的源出现在应用图标源分区" placed picp "Mystery"
  check "D3 两个分区都带提示" test "$(grep -o "$hint" "$OUT/_ui.xml" | wc -l)" -ge 2
  check_eq "D3 落盘为待确认" "$(prefs_cat | prefs_get custom_sub_sources | json_field format)" UNSPECIFIED
  tap_below "App Icon Sources" "Mystery"; sleep 1
  read -r sx sy ty <<< "$(section_sync_xy "App Icon Sources")"
  [ -n "${sx:-}" ] || { check "D3 找到应用图标源的同步按钮" false; return; }
  as input tap "$sx" "$sy"; sleep 3; shot d3-02-sync-refused
  case "$(status_under "$ty")" in *"no data format chosen"*) check "D3 同步被拒并引导编辑" true;; *) check "D3 同步被拒并引导编辑" false;; esac
  check "D3 被拒时没有弹体积确认" no_node "Sync the full icon library?"
  # 批 4（OI26-12）：行内的「选择格式」直达编辑对话框；找不到时退回「⋮ → Edit source」。
  # 用 tap_below 锚在「App Icon Sources」分区里：两个分区的 Mystery 行各有一个同名按钮，按全文找会先取到通知分区那个
  if tap_below "App Icon Sources" "Choose format"; then check "D3 行内有「选择格式」直达编辑" true
  else check "D3 行内有「选择格式」直达编辑" false; tap_row_button "Mystery" "More options"; sleep 1; tap_node "Edit source"; fi
  sleep 2; shot_dialog d3-03-edit-unspecified || true
  check "D3 行内按钮打开的是编辑对话框" node_xy "Edit Source"
  check "D3 编辑对话框里写着格式必选" node_xy "Required — pick one"
  check "D3 编辑对话框不预选任何格式" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _none_checked
  tap_node "PICP zipball"; sleep 1; tap_node "Save"; sleep 3
  check_eq "D3 选定格式后才能保存，且已保存" "$(prefs_cat | prefs_get custom_sub_sources | json_field format)" PICP_ZIPBALL
  goto_picp >/dev/null; shot d3-04-after-save
  check "D3 选定后提示消失" no_node "$hint"
  check "D3 选定后只留在应用图标源分区" not_placed notif "Mystery"
  check "D3 选定后仍在应用图标源分区" placed picp "Mystery"
  SCENARIO_DONE=1
}

d4_case() {  # 坏源文件名 期望的状态行片段
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d4.xml" \
    "custom_sub_sources=[{\"id\":\"custom_bad\",\"name\":\"BadSource\",\"url\":\"http://127.0.0.1:$PORT/$1\",\"description\":\"\",\"format\":\"PICP_ZIPBALL\"}]" \
    active_picp_source=custom_bad picp_size_confirmed=true >/dev/null
  prefs_inject "$OUT/p-d4.xml"
  read -r sx sy ty <<< "$(goto_picp)"
  [ -n "${sx:-}" ] || { check "D4 $1 进入应用图标源分区" false; return; }
  as input tap "$sx" "$sy"
  wait_sync_end; sleep 1; dump; shot "d4-${1%.*}"
  local st; st=$(status_under "$ty")
  case "$st" in *"$2"*) check "D4 $1 如实失败：$2" true;; *) check "D4 $1 如实失败：$2" false;; esac
  note "D4 $1 状态行" "$st"
  local h; h=$(picp_hash)
  check_eq "D4 $1 图标库逐字节不变" "$h" "$PICP_HASH0"
  note "D4 $1 图标库哈希" "$h"
  note "D4 $1 图标库目录清单" "$(picp_ls | tr '\n' ';')"
  save_logs "d4-${1%.*}"
  check "D4 $1 无暂存与归档残留" not picp_residue
}
d4() {
  # 四种坏源都来自本机测试源：走「本机源直连」（adb 反向转发 + 临时去掉全局代理，见 lib.sh）
  local_net_on || { check "D4 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  d4_case plain.txt "PICP archive invalid: truncated or not a zip archive"
  d4_case nomatch.zip "no usable icons"
  d4_case truncated.zip "PICP archive invalid: truncated or not a zip archive"
  d4_case truncated-mid.zip "PICP archive invalid: truncated or not a zip archive"
  local_net_off
  SCENARIO_DONE=1
}

d5() {  # 上游撤销在通知读取的两条通道上生效（需要外网）
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d5.xml" \
    'custom_sub_sources=[]' custom_sources_formats_migrated=1 picp_size_confirmed=true "method_enabled_$D5_CUSTOM=true" >/dev/null
  prefs_inject "$OUT/p-d5.xml"
  # 起点先对齐到当前上游（2026-11-29 整跑实证）：上一轮中途被打断时（d10b 的收尾没跑到），规则库里留着套件自己的
  # 测试包，下面同步时它们会和植入的两个包一起被撤销，「2 个撤销」就对不上。先同步一次，把规则库弄成当前上游的干净快照。
  # 这一步的目的是把起点弄干净，不是测网络：只对「下载失败」重试，最多六次（2026-11-30 定三次；
  # 2027-01-01 批 2 整跑里上游清单连着超时，三次不够——d12 / d16 的还原因此各判了一次失败，加到六次）。
  local st0 attempt
  for attempt in 1 2 3 4 5 6; do
    clear_logs
    rule_sync || { check "D5 起点对齐：打开设置页并找到同步按钮" false; return; }
    st0=$(rule_wait 300)
    case "$st0" in *"Download failed"*) ;; *) break;; esac
    [ "$attempt" -lt 6 ] || break
    note "D5 起点对齐：第 $attempt 次尝试「下载失败」（上游网络），20 秒后重试" "$(hook_logs | grep -m1 'OptIcon/Net' | sed 's/^.*OptIcon\/Net: //' | cut -c1-160)"
    sleep 20
  done
  note "D5 起点对齐的状态行" "$st0（第 $attempt 次尝试）"
  case "$st0" in *"ANIP synced"*|*"up to date"*) ;; *) check "D5 起点对齐：规则库同步到当前上游" false; save_logs d5-align-failed; return;; esac
  check "D5 起点对齐：规则库同步到当前上游" true
  check "D5 起点对齐：收尾完成" wait_hook "rule sync follow-up" 150
  sleep 2   # 收尾的日志之后才写撤销清单与版本戳
  python - "$OUT/suite-src.png" <<'PY'
import sys
from PIL import Image
img = Image.new("RGBA", (48, 48), (40, 90, 200, 255))
for x in range(6, 42):
    img.putpixel((x, 24), (255, 255, 255, 255)); img.putpixel((24, x), (255, 255, 255, 255))
img.save(sys.argv[1])
PY
  push "$OUT/suite-src.png" /data/local/tmp/suite-src.png
  # 规则库里造两个上游没有的包：同步后都会被判为撤销
  local ct; ct=$(label_of "$P/files")
  su_ "cp /data/local/tmp/suite-src.png $P/files/baked/suite-src.png && chown \$(stat -c %u:%g $P/files) $P/files/baked/suite-src.png && chcon $ct $P/files/baked/suite-src.png && cp $P/files/baked/suite-src.png $P/files/fankes_cache/$D5_PLAIN.png && cp $P/files/baked/suite-src.png $P/files/fankes_cache/$D5_CUSTOM.png && chown \$(stat -c %u:%g $P/files) $P/files/fankes_cache/$D5_PLAIN.png $P/files/fankes_cache/$D5_CUSTOM.png && chcon $ct $P/files/fankes_cache/$D5_PLAIN.png $P/files/fankes_cache/$D5_CUSTOM.png" \
    || check "D5 造出规则库里的多余包" false
  local pkg
  for pkg in $D5_PLAIN $D5_CUSTOM; do   # 共享目录的镜像走应用真实的写入链路（测试接收器）
    as am broadcast -a "$PKG.E2E_BAKE" -n "$PKG/.util.E2ETestReceiver" --es pkg "$pkg" --es method manual --es branch local --es path "$P/files/baked/suite-src.png" >/dev/null; sleep 4
    check "D5 测试接收器写出 $pkg 的共享镜像" as test -f "$SHARED/$pkg.opticon"
  done
  save_logs d5-seeded
  # hook 本地缓存里也各放一份（模拟从旧版本升级上来的设备：0.19.6 之前 hook 自同步常开）
  hook_cache_put "$D5_PLAIN" "$D5_CUSTOM" || check "D5 往 hook 本地缓存里放测试图标" false
  check "D5 前提：hook 本地缓存里有将被撤销的包" hook_cache_has "$D5_PLAIN"
  check "D5 前提：hook 本地缓存里有将被撤销的自定义包" hook_cache_has "$D5_CUSTOM"
  SYSUI_PID0=$(as pidof com.android.systemui | tr -d '\r')
  # 每次用不同的标签：同一个标签再发走的是「更新」路径，hook 的日志与行为都不一样
  local t1="suite$(date +%s)a" t2="suite$(date +%s)b"
  clear_logs
  as cmd notification post -S bigtext -t suite "$t1" "before sync" >/dev/null; sleep 3
  check "D5 同步前 hook 用镜像替换了该包的通知图标" hook_has "createIcons: $D5_PLAIN -> setSmallIcon replaced"
  save_logs d5-before-sync
  open_settings || { check "D5 打开设置页" false; return; }
  read -r sx sy ty <<< "$(section_sync_xy "Notification Icon Sources")"
  [ -n "${sx:-}" ] || { check "D5 找到通知图标源的同步按钮" false; return; }
  as input tap "$sx" "$sy"
  local st; st=$(wait_status "$ty" "ANIP synced|failed|unavailable|Invalid data|did not finish" 300)
  note "D5 规则库同步的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D5 规则库同步成功" true;; *) check "D5 规则库同步成功" false; save_logs d5-sync-failed; return;; esac
  check "D5 同步收尾完成（镜像 + 撤销清理）" wait_hook "rule sync follow-up" 150
  check "D5 撤销统计：2 个撤销、1 个清理、1 个因自定义保留" hook_has "revoked=2, mirrors removed=1, kept (customized)=1"
  check "D5 被撤销且未自定义的包：共享镜像已删除" not as test -f "$SHARED/$D5_PLAIN.opticon"
  check "D5 被撤销但启用了自定义的包：共享镜像保留" as test -f "$SHARED/$D5_CUSTOM.opticon"
  check "D5 规则库里已没有这两个包" not su_ "test -e $P/files/fankes_cache/$D5_PLAIN.png -o -e $P/files/fankes_cache/$D5_CUSTOM.png"
  check "D5 规则版本戳已写入" as test -s "$SHARED/rules_stamp.opticon"
  check "D5 撤销清单文件列出这两个包" revokes_both
  check "D5 hook 收到版本戳并作废图标缓存" hook_has "Rules stamp changed"
  save_logs d5-after-sync
  note "D5 共享目录清单" "$(ls_shared | tr '\n' ';')"
  note "D5 撤销清单文件内容" "$(shared_flag rules_revoked.opticon | tr '\n' ' ')"
  local i; for i in $(seq 1 10); do hook_cache_has "$D5_PLAIN" || break; sleep 3; done   # hook 侧的清理在自己的线程上
  check "D5 hook 本地缓存里被撤销的包已删除" not hook_cache_has "$D5_PLAIN"
  check "D5 hook 本地缓存里被撤销的自定义包也已删除" not hook_cache_has "$D5_CUSTOM"
  check "D5 hook 日志记下了本地缓存的清理" hook_has "dropped 2 revoked packages from hook-local cache"
  check_eq "D5 全程没有重启系统界面" "$(as pidof com.android.systemui | tr -d '\r')" "$SYSUI_PID0"
  clear_logs
  as cmd notification post -S bigtext -t suite "$t2" "after sync" >/dev/null; sleep 3
  check "D5 同步后的新通知不再被替换成旧图标" not hook_has "setSmallIcon replaced"
  save_logs d5-after-notification
  shot d5-01-after
  SCENARIO_DONE=1
}
revokes_both() {  # 撤销清单文件（每行一个包名）里两个测试包都在
  local list; list=$(shared_flag rules_revoked.opticon)
  printf '%s\n' "$list" | grep -qx "$D5_PLAIN" && printf '%s\n' "$list" | grep -qx "$D5_CUSTOM"
}

d6() {  # 自动更新开关（需要外网）。前提：此前 5 分钟内 hook 没有自同步过（事件触发的两次同步之间有最小间隔）
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d6.xml" 'custom_sub_sources=[]' custom_sources_formats_migrated=1 picp_size_confirmed=true auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-d6.xml"
  goto_picp >/dev/null || { check "D6 进入设置页" false; return; }
  SYSUI_PID0=$(as pidof com.android.systemui | tr -d '\r')
  clear_logs
  tap_node "Auto lib update (background)"      # 点行的标题：整行可点是触摸区审计的既定契约
  check "D6 打开后 hook 读到开" wait_hook "auto lib update is now on" 30
  check "D6 不重启系统界面即开始自同步" wait_hook "self-sync ok" 120
  check_eq "D6 偏好记为开" "$(prefs_cat | prefs_get auto_lib_update)" true
  check_eq "D6 共享文件为开" "$(shared_flag auto_lib_update.opticon)" true
  save_logs d6-after-on
  clear_logs
  tap_node "Auto lib update (background)"
  check "D6 关闭后 hook 读到关" wait_hook "auto lib update is now off" 30
  sleep 65
  save_logs d6-after-off
  check "D6 关闭后一个巡检周期内不再同步" not hook_synced
  note "D6 关闭后共享文件" "$(shared_flag auto_lib_update.opticon)"
  check_eq "D6 全程没有重启系统界面" "$(as pidof com.android.systemui | tr -d '\r')" "$SYSUI_PID0"
  # D6c：偏好被重置为关、共享文件仍是开 → 应用启动后自动对齐
  tap_node "Auto lib update (background)"; sleep 3
  check "D6c 造出不一致的前提（共享文件为开）" test "$(shared_flag auto_lib_update.opticon)" = true
  prefs_cat > "$OUT/p-d6c.xml"
  python "$DIR/mkprefs.py" "$OUT/p-d6c.xml" "$OUT/p-d6c2.xml" auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-d6c2.xml"
  app_launch; sleep 4
  check_eq "D6c 应用启动后共享文件被对齐为关" "$(shared_flag auto_lib_update.opticon)" false
  check "D6c hook 读到关" wait_hook "auto lib update is now off" 30
  SCENARIO_DONE=1
}

d6b() {  # 锁屏密码变体：重启后解锁前不工作、解锁后自行恢复
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d6b.xml" 'custom_sub_sources=[]' custom_sources_formats_migrated=1 picp_size_confirmed=true auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-d6b.xml"
  goto_picp >/dev/null || { check "D6b 进入设置页" false; return; }
  tap_node "Auto lib update (background)"
  check "D6b 前提：hook 读到开关已打开" wait_hook "auto lib update is now on" 30
  check_eq "D6b 前提：共享文件为开" "$(shared_flag auto_lib_update.opticon)" true
  keep_crashes   # 重启会清掉日志缓冲区，先留底
  as locksettings set-pin 1234 >/dev/null && PIN_SET=1
  check "D6b 前提：锁屏密码已设置" test "$(as locksettings get-disabled 2>/dev/null | tr -d '\r' | grep -c false)" = 1
  as reboot; S=""; sleep 25
  local i; for i in $(seq 1 40); do S=$(find_serial) || { sleep 5; continue; }; [ "$(as getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 5; done
  require_avd
  # 开机没完成就当场判失败并终止：下面的「解锁前没有同步」在没开起来的设备上会凭空通过。
  # 2026-11-29：无窗口 + swiftshader 的实例设了密码就开不了机（system_server 起来了、系统界面一直没起来），
  # 那一轮 d6b 的前提检查全是空过的，真正的卡点在后面的「留现场」。整跑要带窗口启动。
  if [ "$(as getprop sys.boot_completed | tr -d '\r')" = "1" ]; then
    check "D6b 重启后开机完成" true
    ensure_reverse >/dev/null 2>&1 || log "重启之后反向转发没补上（tcp:$PORT${PROXY_TUNNEL_PORT:+ / tcp:$PROXY_TUNNEL_PORT}）"   # 重启会清掉它们
  else
    device_diag "d6b-boot"
    check "D6b 重启后开机完成（200 秒内）" false
    DEVICE_DEAD=1; return   # 后面的场景不跑（主循环看 DEVICE_DEAD）；不置 SCENARIO_DONE，报告里记「中途返回」
  fi
  sleep 100   # 锁屏状态：超过开机宽限期与一个巡检周期
  check "D6b 解锁前没有同步" not hook_synced
  check "D6b 解锁前 hook 没能建立共享目录观察者" not hook_has "FileObserver established"
  save_logs d6b-locked
  as input keyevent KEYCODE_WAKEUP; sleep 2   # 熄屏时截屏是黑图：先点亮屏幕（仍然锁着）
  shot d6b-01-locked
  as "input keyevent KEYCODE_WAKEUP; sleep 1; input swipe 540 1900 540 700 300; sleep 1.5; input text 1234; sleep 0.5; input keyevent KEYCODE_ENTER"
  check "D6b 解锁后观察者被补建" wait_hook "FileObserver established" 90
  check "D6b 解锁后 hook 读到开" wait_hook "auto lib update is now on" 90
  check "D6b 解锁后自行完成一次同步" wait_hook "self-sync ok" 120
  save_logs d6b-after-unlock
  shot d6b-02-after-unlock
  # 重启之后共享目录要等首次解锁才读得到：解锁前观察者在不在，取决于 hook 有没有机会建立它
  SCENARIO_DONE=1
}

d7() {  # 首次同步的体积确认；同步中取消
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d7.xml" \
    "custom_sub_sources=[{\"id\":\"custom_slow\",\"name\":\"SlowSource\",\"url\":\"http://127.0.0.1:$PORT/slow.zip\",\"description\":\"\",\"format\":\"PICP_ZIPBALL\"}]" \
    active_picp_source=custom_slow picp_size_confirmed- >/dev/null
  prefs_inject "$OUT/p-d7.xml"
  local_net_on || { check "D7 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }   # 慢速源来自本机测试源
  # 导航不成功就停：往下每一步都会落空，而「没有开始同步」「图标库不变」这类检查会凭空通过
  goto_picp >/dev/null || { check "D7 进入应用图标源分区" false; return; }
  read -r sx sy ty <<< "$(section_sync_xy "App Icon Sources")"
  as input tap "$sx" "$sy"
  check "D7 首次同步弹出体积确认" wait_node "Sync the full icon library?" 0 8
  shot_dialog d7-01-size-dialog || true
  tap_node "Cancel"; sleep 2; dump
  check "D7 取消确认后没有开始同步" no_node "Cancel sync"
  check "D7 取消确认不算已确认" test -z "$(prefs_cat | prefs_get picp_size_confirmed)"
  as input tap "$sx" "$sy"
  check "D7 尚未确认时再次点击仍会弹" wait_node "Sync the full icon library?" 0 8
  [ -n "$(node_xy "Start sync")" ] || { check "D7 找到「Start sync」按钮" false; return; }
  tap_node "Start sync"; sleep 6; dump; shot d7-02-syncing
  check "D7 确认后同步开始并显示进度" grep -q "Downloading" "$OUT/_ui.xml"
  check_eq "D7 确认后偏好才记为已确认" "$(prefs_cat | prefs_get picp_size_confirmed)" true
  [ -n "$(node_xy "Cancel sync")" ] || { check "D7 找到「Cancel sync」按钮" false; return; }
  tap_node "Cancel sync"; wait_sync_end; sleep 1; dump; shot d7-03-cancelled
  local st; st=$(status_under "$ty")
  case "$st" in *"cancelled"*) check "D7 取消后状态行说明已取消并保留旧库" true;; *) check "D7 取消后状态行说明已取消并保留旧库" false;; esac
  note "D7 取消后的状态行" "$st"
  local cy; cy=$(xy_has "cancelled" | cut -d' ' -f2)
  [ -n "$cy" ] && check "D7 取消后的状态行不是错误色" python "$DIR/ink.py" "$OUT/d7-03-cancelled.png" "$cy" neutral
  as input tap "$sx" "$sy"; sleep 3; dump
  check "D7 确认过之后不再弹" no_node "Sync the full icon library?"
  tap_node "Cancel sync"; wait_sync_end   # 收尾：不让慢速源把图标库换掉
  check_eq "D7 图标库逐字节不变" "$(picp_hash)" "$PICP_HASH0"
  SCENARIO_DONE=1
}

d8() {  # 视觉项的采集与几何断言（2.0 倍字体、贴底软键盘、旋转、深色）
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d8.xml" \
    "custom_sub_sources=[{\"id\":\"custom_long\",\"name\":\"LongDesc\",\"url\":\"https://example.com/long\",\"description\":\"A deliberately long description used to make the edit dialog taller than the screen at the largest font scale, so that scrolling inside the dialog can be verified end to end.\",\"format\":\"PICP_ZIPBALL\"}]" \
    active_picp_source=custom_long picp_size_confirmed=true >/dev/null
  prefs_inject "$OUT/p-d8.xml"
  as settings put system font_scale 2.0; sleep 1
  # 这台模拟器挂着实体键盘，输入法默认只显示侧边工具条。打开「有实体键盘时也显示软键盘」之后，
  # 输入法在实例重启后**头一次**弹出时是贴底键盘；被收起（BACK）之后改为工具条或悬浮键盘。
  # 整跑时 d8 排在会重启的 d6b 之后；单独跑 d8 之前先重启实例。
  as settings put secure show_ime_with_hard_keyboard 1
  # 这里不用 goto_picp：2.0 倍字体下一下滑动未必把分区标题滑进屏幕，添加按钮交给下面的 scroll_to_add 自己找
  open_settings || { check "D8 进入设置页" false; return; }
  as input swipe 540 2100 540 1150 500; sleep 2
  read -r ax ay <<< "$(scroll_to_add)"
  [ -n "${ax:-}" ] || { check "D8 找到「应用图标源」分区的添加按钮" false; return; }
  as input tap "$ax" "$ay"; sleep 2; shot_dialog d8-01-add-2x || true
  check "D8 2.0 倍字体下三个格式选项都可见" test "$(grep -o 'text="PICP zipball"\|text="Legacy JSON"\|text="ANIP bundle"' "$OUT/_ui.xml" | wc -l)" -eq 3
  check "D8 单选行高都不低于 48dp" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _min_48
  # 软键盘弹出：对话框要收在键盘上方，按钮还能点到（内容区自己为键盘让位，不是靠系统平移窗口）
  tap_field 0; sleep 3; shot_dialog d8-02-add-2x-keyboard || true
  local top; top=$(ime_top)
  check "D8 前提：软键盘贴底弹出（不是悬浮键盘或侧边工具条）" test -n "$top" -a "$top" -lt 2000
  note "D8 添加对话框：键盘弹出时的键盘上沿" "${top:-（没有贴底键盘）}"
  check "D8 添加对话框：键盘弹出时「取消」「添加」都在键盘上方" buttons_above_ime "${top:-0}"
  check "D8 2.0 倍字体下每个选项的标题都在自己那一行之内" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _titles_inside
  # 在键盘上方的可滚动区域里滚，滚到底再断言。input swipe 的每个事件都等上一帧处理完才发下一个：模拟器一慢，
  # 500ms 里只剩四五个移动事件，抬起前最后一段位移不计入滚动，一下能滚多少随快慢变（2026-12-02 实测 490~676px，
  # 整跑 #7 就差这一下）。所以滑到「PICP zipball」进了界面树为止，最多四下；滑到底还看不见照样判失败。
  local k seen=0
  for k in 1 2 3 4; do
    as input swipe 540 1200 540 500 500; sleep 1.5; dump
    grep -q 'text="PICP zipball"' "$OUT/_ui.xml" && { seen=1; break; }
  done
  [ "$k" = 1 ] || note "D8 滚到底用的滑动次数" "$k 次${seen:+（见到底）}"
  # 一下滑过了头（惯性把第一项的标题顶出上沿）就小步找回：第一项出屏往回滚，回多了第三项出屏再往下一点。
  # 三项的标题加描述合计约 840px，比键盘上方的可视区（约 950px）矮——放得下，只是位置要对（2027-01-02 批 4 整跑第 2 轮：
  # 一下滑了约 800px，「ANIP bundle」出屏，断言挂在这里；检查原先只认那一下的结果）。
  # 步子必须比「三个标题同时可见」的窗口矮得多：那个窗口只有约 350px（批 4 的通过截图里第三项的标题刚进下沿、第一项的标题离上沿
  # 约 230px；b5b 的失败截图是列表到底、比它再往下约 350px、第一项刚整个出屏），而 400px / 400ms 的一下带着惯性要挪 500~800px——
  # 从窗口一侧跨到另一侧，方向跟着翻转，来回荡（批 4 两轮是 6 下、4 下才碰巧落进去；批 5 整跑 b5b 六下没落进去，报告目录
  # 20270102-142651；按这套几何做的收敛模拟 `tests/batch5-20270102/sim_d8.py`：旧参数约 6% 的情形六下找不回来）。改成
  # 200px / 1800ms（约 110px/s，低于 50dp/s 的惯性阈值）：不带惯性，一下最多挪 200px，从任何一侧都跳不过整个窗口。
  # 上限 30 下；连着两下位置没变（到头了）就停，照样按数到的项数判。
  local back n sig="" prev="" stuck=0
  for back in $(seq 1 30); do
    n=$(grep -o 'text="PICP zipball"\|text="Legacy JSON"\|text="ANIP bundle"' "$OUT/_ui.xml" | wc -l)
    [ "$n" -eq 3 ] && break
    prev=$sig; sig=$(grep -o 'text="Legacy JSON"[^>]*bounds="[^"]*"' "$OUT/_ui.xml" | grep -o 'bounds="[^"]*"')
    if [ -n "$sig" ] && [ "$sig" = "$prev" ]; then stuck=$((stuck + 1)); else stuck=0; fi
    [ "$stuck" -lt 2 ] || break
    if grep -q 'text="ANIP bundle"' "$OUT/_ui.xml"; then as input swipe 540 1200 540 1000 1800
    else as input swipe 540 700 540 900 1800; fi
    sleep 1.5; dump
  done
  [ "$back" = 1 ] || note "D8 滑过头之后找回用的滑动次数" "$back 次（最后数到 $n 项${stuck:+，位置不再变化}）"
  shot_dialog d8-02b-add-2x-scrolled || true
  check "D8 2.0 倍字体滚动后三个格式选项仍都可见" test "$n" -eq 3
  check "D8 2.0 倍字体下滚动后的行高都不低于 48dp" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _min_48
  check "D8 2.0 倍字体下选项之间的空隙明显大于一项内部的空隙" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _grouped
  check "D8 键盘弹出、内容滚动之后按钮仍在键盘上方" buttons_above_ime "${top:-0}"
  tap_node "Cancel"; sleep 2     # 关对话框即可，不用 BACK 收键盘（那会让输入法改显示工具条）
  # 对话框关闭后页面位置偶尔会变（见 scroll_to_text 的说明）：先把目标行滚进屏幕，并留证据
  scroll_to_text "LongDesc"
  tap_row_button "LongDesc" "More options"; sleep 1; tap_node "Edit source"; sleep 2
  tap_field 1; sleep 3; shot_dialog d8-03-edit-2x-keyboard || true
  local top2; top2=$(ime_top)
  check "D8 前提：编辑对话框里软键盘贴底弹出" test -n "$top2" -a "$top2" -lt 2000
  check "D8 编辑对话框：键盘弹出时「取消」「保存」都在键盘上方" buttons_above_ime "${top2:-0}"
  as input keyevent KEYCODE_BACK; sleep 1        # 收起键盘（后面不再需要键盘）
  check "D8 收起键盘后对话框还在" node_xy "Edit Source"
  shot_dialog d8-03-edit-2x-top || true
  as input swipe 780 1750 780 1050 600; sleep 1.5; shot_dialog d8-04-edit-2x-scrolled || true
  as settings put system accelerometer_rotation 0; as settings put system user_rotation 1; sleep 2
  check "D8 横屏下对话框底板不透明（不是过渡帧）" shot_dialog d8-05-landscape
  check "D8 旋转（界面重建）后对话框与输入仍在" grep -q 'text="https://example.com/long"' "$OUT/_ui.xml"
  as settings put system user_rotation 0; sleep 2
  as cmd uimode night yes; sleep 2
  check "D8 深色模式下对话框底板不透明（不是过渡帧）" shot_dialog d8-06-dark
  check "D8 深色模式下对话框仍在" node_xy "Edit Source"
  # 字体缩放与深色模式在这里就还原，不等整轮结束：后面的场景靠界面树定位状态行，要在默认字体下跑。
  # 2026-11-29 整跑实证：2.0 倍字体留到 d10，状态行折成四行，整行读不到，白等到超时。
  as settings put system font_scale "${FONT0:-1.0}"; as cmd uimode night "${NIGHT0:-no}"; sleep 2
  check_eq "D8 收尾：字体缩放回到开始前的值" "$(as settings get system font_scale | tr -d '\r')" "${FONT0:-1.0}"
  check_eq "D8 收尾：深色模式回到开始前的值" "$(as cmd uimode night | tr -d '\r' | awk '{print $NF}')" "${NIGHT0:-no}"
  SCENARIO_DONE=1
}

d9() {  # 共享目录被整体移走再放回：观察者随之作废，巡检发现目录回来后重新建立
  check "D9 前提：共享目录在" as test -d "$SHARED"
  clear_logs
  su_ "mv $SHARED $SHARED.removed" || { check "D9 移走共享目录" false; return; }
  check "D9 移走共享目录" not as test -d "$SHARED"
  check "D9 hook 发现监听的目录没了、放掉观察者" wait_hook "shared dir removed" 30
  su_ "mv $SHARED.removed $SHARED" || { check "D9 放回共享目录" false; return; }
  check "D9 放回共享目录" as test -d "$SHARED"
  # 放掉监听时要让它停止监听；否则旧监听成了孤儿，目录放回时会再回一声——同一目录上挂两个活着的监听
  check "D9 移走目录时只放掉一次监听（没有孤儿监听）" test "$(hook_logs | grep -c 'observer dropped')" = 1
  check "D9 目录回来后一个巡检周期内观察者重新建立" wait_hook "FileObserver established" 100
  save_logs d9
  SCENARIO_DONE=1
}

# ═══════════════ 规则库：上游对齐（批 UP） ═══════════════
# 共同的前提：偏好从备份出发，只有内置规则源、自动更新关、不带清单地址的设备验证入口（偏好键
# e2e_anip_manifest_url，只有调试包读它）。本机清单把「官方发布清单」指到测试源，测试源提供的包就是
# 上游 2026-11-26 那一份（924 条），只是换了标签 aaaaaaa——所以下面的已知答案对真实上游和本机清单都成立。
# 官方包核对不上时退回的整库归档同理有一个设备验证入口（偏好键 e2e_anip_archive_url），d12 用它把兜底
# 也指到测试源：真实上游的整库会跟着上游变，已知答案会漂。

anip_prefs() {  # anip_prefs 标签 [mkprefs 的额外参数…]
  local tag="$1"; shift
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-$tag.xml" \
    'custom_sub_sources=[]' active_ania_source- e2e_anip_manifest_url- e2e_anip_archive_url- \
    custom_sources_formats_migrated=1 auto_lib_update=false "$@" >/dev/null
  prefs_inject "$OUT/p-$tag.xml"
}

# anip_restore 场景名：回到上游官方地址同步一次，把规则库放回真实上游（用过本机清单的场景收尾用；需要外网）
anip_restore() {
  local_net_off   # 回到真实上游要外网：先把代理写回
  local st attempt
  # 上游网络偶发不稳（2026-11-30 整跑：发布清单 15 秒超时，退回整库又遇连接被切）：这一步的目的是把规则库放回去，
  # 不是测网络——只对「下载失败」重试，最多六次、每次 20 秒后，每一次都记进报告。别的结局不重试。
  # （2026-11-30 定三次；2027-01-01 批 2 整跑里清单连着超时三次，d12 / d16 的还原因此各判了一次失败，加到六次。）
  # 2027-01-01 整跑：清单超时之后整库下载成功，规则库回到了真实上游、来历却记成整库通道，下面的「来自官方发布通道」
  # 判了失败。同样是上游网络造成的，同样重试——认的是日志里的那两句（清单请求失败 + 取字节失败），别的退回不重试。
  local why
  for attempt in 1 2 3 4 5 6; do
    anip_prefs "$1-restore"
    clear_logs
    rule_sync || { check "$1 还原：打开设置页并找到同步按钮" false; return; }
    st=$(rule_wait)
    why=""
    case "$st" in *"Download failed"*) why="下载失败";; esac
    if [ -z "$why" ] && hook_has "release channel unavailable (manifest request failed)" \
       && hook_has "fetchBytesBounded failed" && ! grep_has "$(rule_source)" '"channel":"release"'; then
      why="发布清单没取到，退回了整库"
    fi
    [ -n "$why" ] || break
    [ "$attempt" -lt 6 ] || break
    note "$1 还原：第 $attempt 次尝试「$why」（上游网络），20 秒后重试" "$(hook_logs | grep -m1 'OptIcon/Net' | sed 's/^.*OptIcon\/Net: //' | cut -c1-160)"
    sleep 20
  done
  note "$1 还原后的状态行" "$st（第 $attempt 次尝试）"
  case "$st" in *"ANIP synced"*|*"up to date"*) check "$1 还原到真实上游" true;; *) check "$1 还原到真实上游" false; save_logs "$1-restore-failed"; return;; esac
  check "$1 还原的收尾完成" wait_hook "rule sync follow-up" 150
  check "$1 还原后快照的版本记录来自官方发布通道" grep_has "$(rule_source)" '"channel":"release"'
  check "$1 还原后标签不是本机清单的" not grep_has "$(rule_source)" '"tag":"aaaaaaa"'
  save_logs "$1-restore"
}

d10() {  # 真实上游（需要外网）：官方发布通道；别名与 SVG 两类包
  anip_prefs d10
  # 这一次一定要真的下载：抹掉快照的版本记录（0.19.7 及之前的快照本来就没有这个文件）
  su_ "rm -f $RULES/source.json"
  clear_logs
  rule_sync || { check "D10 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D10 规则库同步的状态行" "$st"
  shot d10-01-after-sync
  check "D10 状态行带上游版本（日期与标签）" grep_has "$st" "upstream [0-9]\{4\}-[0-9]\{2\}-[0-9]\{2\} ([0-9a-f]\{7\})"
  case "$st" in *"ANIP synced"*) check "D10 规则库同步成功" true;; *) check "D10 规则库同步成功" false; save_logs d10-sync-failed; return;; esac
  check "D10 同步收尾完成（镜像 + 撤销清理）" wait_hook "rule sync follow-up" 150
  check "D10 走的是官方发布通道，包通过了大小与哈希核对" hook_has "sha256 verified)"
  local tag; tag=$(hook_logs | grep -m1 -o "ANIP source: release [0-9a-f]*" | awk '{print $NF}')
  note "D10 上游版本" "${tag:-（日志里没有）}"
  note "D10 快照构成" "$(built_line)"
  save_logs d10-sync
  if [ "$tag" = "e98c906" ]; then
    check "D10 已知答案：924 个规则图标" grep_has "$st" "ANIP synced 924 rule icons"
    check "D10 已知答案：814 个位图 + 10 个 SVG 渲染 + 100 个别名，缺失、未解析与渲染失败都是 0" \
      hook_has "ANIP snapshot built: 924 icons (declared 924, written 814, rendered 10, aliased 100, carried over 0, missing 0, unresolved 0, render failed 0)"
  else
    note "D10 上游版本已不是已知答案那一份（e98c906）" "条数与构成以上面两行为准"
  fi
  check "D10 快照的版本记录：官方发布通道" grep_has "$(rule_source)" '"channel":"release"'
  check "D10 快照的版本记录：标签与日志一致" grep_has "$(rule_source)" "\"tag\":\"${tag:-none}\""
  check_eq "D10 快照里的 PNG 数 = 状态行里的条数" "$(rule_count)" "$(printf '%s' "$st" | grep -o 'ANIP synced [0-9]*' | awk '{print $3}')"
  # 别名与 SVG 两类包
  check "D10 别名包在快照里（抖音极速版）" su_ "test -f $RULES/com.ss.android.ugc.aweme.lite.png"
  check "D10 别名包的图与目标包逐字节相同" su_ "cmp -s $RULES/com.ss.android.ugc.aweme.lite.png $RULES/com.ss.android.ugc.aweme.png"
  check "D10 SVG 包渲染进了快照（理想汽车）" su_ "test -s $RULES/com.chehejia.oc.m01.png"
  pull_root "$RULES/com.chehejia.oc.m01.png" "$OUT/d10-svg-rendered.png"
  pull_root "$RULES/com.ss.android.ugc.aweme.png" "$OUT/d10-upstream-bitmap.png"
  check "D10 渲染出的 PNG：完整、能解码、不超过 150px、有可见像素" python "$DIR/pngstat.py" "$OUT/d10-svg-rendered.png" 150
  check "D10 取证：上游位图 PNG 完好" python "$DIR/pngstat.py" "$OUT/d10-upstream-bitmap.png"
  note "D10 渲染出的 PNG" "$(python "$DIR/pngstat.py" "$OUT/d10-svg-rendered.png")"
  check "D10 两类包都有共享目录的镜像" anip_mirrored com.ss.android.ugc.aweme.lite com.chehejia.oc.m01
  SYSUI_PID0=$(as pidof com.android.systemui | tr -d '\r')
  anip_shade D10 svg "$RULES/com.chehejia.oc.m01.png" d10-02
  anip_shade D10 bitmap "$RULES/com.ss.android.ugc.aweme.png" d10-03
  check_eq "D10 全程没有重启系统界面" "$(as pidof com.android.systemui | tr -d '\r')" "$SYSUI_PID0"
  note "D10 视觉判读（需要原生视觉模型）" "对照 d10-02-3-shade.png（SVG 渲染出的图标）与 d10-03-3-shade.png（上游位图）：两者在通知栏里的观感是否一致；d10-svg-rendered.png / d10-upstream-bitmap.png 是原图"
  SCENARIO_DONE=1
}

d10b() {  # 彩色 SVG（本机测试源的自定义规则源）：渲染保留原色，通知栏里按单色着色
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d10b.xml" \
    "custom_sub_sources=[{\"id\":\"custom_vector\",\"name\":\"SuiteVector\",\"url\":\"http://127.0.0.1:$PORT/anip-extra.zip\",\"description\":\"\",\"format\":\"ANIP_BUNDLE\"}]" \
    active_ania_source=custom_vector e2e_anip_manifest_url- custom_sources_formats_migrated=1 auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-d10b.xml"
  local_net_on || { check "D10b 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  clear_logs
  rule_sync || { check "D10b 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D10b 规则库同步的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D10b 自定义规则源同步成功" true;; *) check "D10b 自定义规则源同步成功" false; save_logs d10b-sync-failed; return;; esac
  check "D10b 自定义源直接下载归档，状态行不带上游版本" not grep_has "$st" "upstream"
  check "D10b 同步收尾完成（镜像 + 撤销清理）" wait_hook "rule sync follow-up" 150
  note "D10b 快照构成" "$(built_line)"
  save_logs d10b-sync
  check "D10b 已知答案：926 = 924 + 彩色 SVG + 别名" \
    hook_has "ANIP snapshot built: 926 icons (declared 926, written 814, rendered 11, aliased 101, carried over 0, missing 0, unresolved 0, render failed 0)"
  check_eq "D10b 快照里的 PNG 数" "$(rule_count)" 926
  check "D10b 彩色 SVG 渲染进了快照" su_ "test -s $RULES/com.local.vector.png"
  pull_root "$RULES/com.local.vector.png" "$OUT/d10b-vector-rendered.png"
  check "D10b 渲染保留了 SVG 原本的红色（没有重新着色）" python "$DIR/pngstat.py" "$OUT/d10b-vector-rendered.png" 150 --red
  check "D10b 别名包的图与目标包逐字节相同" su_ "cmp -s $RULES/com.local.alias.png $RULES/com.ss.android.ugc.aweme.png"
  check "D10b 两类包都有共享目录的镜像" anip_mirrored com.local.vector com.local.alias
  SYSUI_PID0=$(as pidof com.android.systemui | tr -d '\r')
  anip_shade D10b vector "$RULES/com.local.vector.png" d10b-01 tint
  check_eq "D10b 全程没有重启系统界面" "$(as pidof com.android.systemui | tr -d '\r')" "$SYSUI_PID0"
  note "D10b 视觉判读（需要原生视觉模型）" "d10b-01-3-shade.png：红色圆形图标在通知栏里的观感；d10b-vector-rendered.png 是原图"
  # 还原：回到内置源。多出来的两个包随这次同步被撤销。上游网络偶发不稳，只对「下载失败」重试（同 d11 / d12 / d16 的收尾；
  # 整跑 #1 里这一步发布清单超时、整库连接被切，没有重试就红了）
  anip_restore "D10b"
  check "D10b 还原后两个测试包已撤销" not su_ "test -e $RULES/com.local.vector.png -o -e $RULES/com.local.alias.png"
  check "D10b 还原后两个测试包的镜像已删" not anip_mirrored com.local.vector com.local.alias
  save_logs d10b-restore
  SCENARIO_DONE=1
}

d11() {  # 上游没有新版本：第二次同步只取清单，不下载、不重建；镜像缺了才补发（本机清单）
  anip_prefs d11 "e2e_anip_manifest_url=http://127.0.0.1:$PORT/anip-release.json"
  local_net_on || { check "D11 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  local mark; mark=$(server_mark)
  clear_logs
  rule_sync || { check "D11 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D11 第一次同步的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D11 第一次同步成功（本机清单指向的包）" true;; *) check "D11 第一次同步成功（本机清单指向的包）" false; save_logs d11-first-failed; return;; esac
  check "D11 第一次同步的收尾完成" wait_hook "rule sync follow-up" 150
  save_logs d11-first
  check "D11 状态行带本机清单的日期与标签" grep_has "$st" "upstream 2026-11-26 (aaaaaaa)"
  check_eq "D11 第一次同步：清单 1 次、包 1 次" "$(server_count "$mark" /anip-release.json)/$(server_count "$mark" /anip-bundle-aaaaaaa.zip)" 1/1
  check "D11 快照的版本记录：官方发布通道 + 标签 aaaaaaa" grep_has "$(rule_source)" '"channel":"release","tag":"aaaaaaa"'
  check "D11 快照的版本记录带条数 924" grep_has "$(rule_source)" '"icons":924'
  local h0 stamp0; h0=$(rule_hash); stamp0=$(rule_stamp)
  check "D11 前提：第一次同步写了版本戳" test -n "$stamp0"
  shot d11-01-first
  # 第二次：同一个版本。不冷启动（冷启动会清掉状态行），在同一个页面上再点一次
  mark=$(server_mark)
  clear_logs
  sleep 2
  read -r sx sy RS_TY <<< "$(section_sync_xy "Notification Icon Sources")"
  [ -n "${sx:-}" ] || { check "D11 第二次同步：找到同步按钮" false; return; }
  as input tap "$sx" "$sy"; sleep 2
  st=$(rule_wait)
  note "D11 第二次同步的状态行" "$st"
  shot d11-02-second
  case "$st" in *"up to date"*) check "D11 第二次同步：已是最新" true;; *) check "D11 第二次同步：已是最新" false; save_logs d11-second-failed; return;; esac
  check "D11 「已是最新」带条数与上游版本" grep_has "$st" "Rules up to date · 924 icons · upstream 2026-11-26 (aaaaaaa)"
  check_eq "D11 第二次同步：清单 1 次、包 0 次" "$(server_count "$mark" /anip-release.json)/$(server_count "$mark" /anip-bundle-aaaaaaa.zip)" 1/0
  check "D11 日志：这个版本已经在本机，没有下载" hook_has "ANIP source: release aaaaaaa is already in place (924 icons) — nothing to download"
  check "D11 快照一个字节都没动" test "$(rule_hash)" = "$h0"
  check "D11 没有重建快照" not hook_has "ANIP snapshot built"
  # 上游没变时收尾先核实共享目录里的镜像（盲审 BU-02）：齐全就什么都不做——不重新镜像、不写版本戳、不做撤销清理
  check "D11 收尾核实了镜像、齐全，没有重新发布" hook_has "snapshot unchanged, mirrors complete — nothing to republish"
  check "D11 第二次同步没有重新发布（版本戳没重写）" test "$(rule_stamp)" = "$stamp0"
  check "D11 第二次同步没有做撤销清理" not hook_has "revoked="
  check "D11 无暂存与归档残留" not rule_residue
  save_logs d11-second
  # 第三次：从共享目录里删掉一个镜像再同步。上游还是没变，状态行仍是「已是最新」，但缺的镜像要补回来——
  # 「…发布到通知栏没有完成——请再同步一次」这条恢复路径靠的就是它
  local alias=com.ss.android.ugc.aweme.lite
  check "D11 前提：别名包在共享目录里有镜像" anip_mirrored "$alias"
  drop_mirror "$alias" || { check "D11 删掉共享目录里的一个镜像" false; save_logs d11-drop-failed; return; }
  check "D11 删掉共享目录里的一个镜像" not anip_mirrored "$alias"
  mark=$(server_mark)
  clear_logs
  sleep 2
  as input tap "$sx" "$sy"; sleep 2
  st=$(rule_wait)
  note "D11 第三次同步（共享目录里缺一个镜像）的状态行" "$st"
  shot d11-03-republished
  case "$st" in *"up to date"*) check "D11 缺镜像时上游仍是最新，状态行照旧" true;; *) check "D11 缺镜像时上游仍是最新，状态行照旧" false; save_logs d11-third-failed; return;; esac
  check_eq "D11 第三次同步：清单 1 次、包 0 次" "$(server_count "$mark" /anip-release.json)/$(server_count "$mark" /anip-bundle-aaaaaaa.zip)" 1/0
  check "D11 日志：发现镜像缺了、重新发布" hook_has "snapshot unchanged, mirrors missing — republishing"
  check "D11 缺的镜像补回来了" anip_mirrored "$alias"
  check "D11 重新发布写了版本戳（与第二次之后的不同）" test "$(rule_stamp)" != "$stamp0"
  check "D11 重新发布之后没有报「发布没完成」" not grep_has "$st" "did not finish"
  check "D11 第三次同步快照还是没动" test "$(rule_hash)" = "$h0"
  check "D11 第三次同步无暂存与归档残留" not rule_residue
  save_logs d11-republished
  anip_restore "D11"
  SCENARIO_DONE=1
}

d12_body() {  # 包核对不上：退回整库归档，状态行如实（不带上游版本）。清单与兜底归档都来自本机测试源，不需要外网
  echo badsha > "$DIR/payloads/mode.txt"
  anip_prefs d12 "e2e_anip_manifest_url=http://127.0.0.1:$PORT/anip-release.json" "e2e_anip_archive_url=http://127.0.0.1:$PORT/anip-archive.zip"
  local_net_on || { check "D12 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  local mark; mark=$(server_mark)
  clear_logs
  rule_sync || { check "D12 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D12 规则库同步的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D12 核对失败后同步仍然成功（退回整库）" true;; *) check "D12 核对失败后同步仍然成功（退回整库）" false; save_logs d12-failed; return;; esac
  check "D12 日志：官方包核对失败、退回整库" hook_has "failed its size / sha256 verification — falling back to the branch archive"
  check_eq "D12 本机清单取了 1 次、包下载了 1 次（下到了才核对）" "$(server_count "$mark" /anip-release.json)/$(server_count "$mark" /anip-bundle-aaaaaaa.zip)" 1/1
  check_eq "D12 兜底归档取自本机测试源（整库布局），1 次" "$(server_count "$mark" /anip-archive.zip)" 1
  check "D12 状态行如实：整库归档没有版本可报" not grep_has "$st" "upstream"
  check "D12 状态行如实：条数是整库的" grep_has "$st" "ANIP synced 924 rule icons"
  check "D12 快照的版本记录：整库归档" grep_has "$(rule_source)" '"channel":"archive"'
  check "D12 快照的版本记录带条数 924" grep_has "$(rule_source)" '"icons":924'
  check_eq "D12 快照完整（924 个 PNG）" "$(rule_count)" 924
  check "D12 已知答案：整库布局解析出的构成与官方包相同" \
    hook_has "ANIP snapshot built: 924 icons (declared 924, written 814, rendered 10, aliased 100, carried over 0, missing 0, unresolved 0, render failed 0)"
  check "D12 同步收尾完成" wait_hook "rule sync follow-up" 150
  check "D12 核对不过的包没有留下来" not rule_residue
  shot d12-01-after-sync
  save_logs d12
  anip_restore "D12"
  SCENARIO_DONE=1
}
d12() {  # d12_body 跑完（含中途返回）都把测试源改回正常的哈希
  d12_body
  echo good > "$DIR/payloads/mode.txt"
}

d13_probe() { as curl -s -m 12 -o /dev/null -w '%{http_code}\n' "$1/robots.txt" 2>/dev/null | tr -d '\r' | head -1; }
d13() {  # 没有代理的网络（U1-c）：同步要么成功，要么如实报「下载失败」——批 UP 去掉了前置探测
  anip_prefs d13
  PROXY0=$(as settings get global http_proxy | tr -d '\r')
  check "D13 前提：模拟器带着全局代理" test -n "$PROXY0" -a "$PROXY0" != "null" -a "$PROXY0" != ":0"
  note "D13 全局代理（开始前）" "$PROXY0"
  as settings put global http_proxy :0; sleep 3
  check_eq "D13 已去掉全局代理" "$(as settings get global http_proxy | tr -d '\r')" ":0"
  note "D13 直连连通性（设备上的 curl 取 robots.txt 的状态码；设备上没有 curl 时为空）" \
    "github.com=$(d13_probe https://github.com) raw.githubusercontent.com=$(d13_probe https://raw.githubusercontent.com)"
  clear_logs
  rule_sync || { check "D13 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D13 没有代理时同步的状态行" "$st"
  case "$st" in
    *"ANIP synced"*|*"up to date"*) check "D13 没有代理时同步成功（GitHub 直连可达）" true;;
    *"Download failed"*) check "D13 没有代理时如实报「下载失败」（不是前置探测的误拦）" true;;
    *) check "D13 没有代理时同步成功或如实报下载失败" false;;
  esac
  check "D13 状态行没有出现前置探测时期的用语（网络不可用）" not grep_has "$st" "unavailable"
  note "D13 通道日志" "$(hook_logs | grep -e "release channel unavailable" -e "could not be downloaded" -e "ANIP source" | sed 's/^ *[0-9-]* [0-9:.]* *[0-9]* *[0-9]* . //' | head -4 | tr '\n' ';')"
  shot d13-01-after
  save_logs d13
  as settings put global http_proxy "$PROXY0"; sleep 3
  check_eq "D13 全局代理已恢复" "$(as settings get global http_proxy | tr -d '\r')" "$PROXY0"
  SCENARIO_DONE=1
}

d14() {  # 总开关关 + 自动更新开（批 MT M5）：总开关关着时自同步不跑；重新打开后恢复（需要外网）
  anip_prefs d14
  check "D14 前提：总开关开着" test "$(shared_flag master_switch.opticon)" = true
  open_settings || { check "D14 打开设置页" false; return; }
  clear_logs
  tap_node "Master Switch"; sleep 2
  check "D14 关总开关先弹确认" wait_node "Turn off master switch?" 0 10
  tap_node "Turn off"; sleep 3
  check_eq "D14 总开关已关（共享文件）" "$(shared_flag master_switch.opticon)" false
  # 用开关的切换把循环叫醒几轮（事件触发）：总开关关着，这些轮都不该同步。这一行在页面下方，tap_auto_update 会先滚到它
  tap_auto_update
  check "D14 hook 读到自动更新为开" wait_hook "auto lib update is now on" 30
  tap_auto_update
  check "D14 hook 读到自动更新为关" wait_hook "auto lib update is now off" 30
  tap_auto_update
  check "D14 hook 再次读到开（循环活着，被事件叫醒）" wait_hook "auto lib update is now on" 30
  sleep 90
  save_logs d14-master-off
  check "D14 总开关关着时 hook 不自同步（被事件叫醒之后 90 秒内）" not hook_synced
  check_eq "D14 自动更新的共享文件为开（开关本身是生效的）" "$(shared_flag auto_lib_update.opticon)" true
  # 总开关重新打开：再给一个事件，自同步照常进行。总开关在页面顶部——上一步为了点自动更新滚下去了，先回到顶部
  clear_logs
  open_settings || { check "D14 重新打开设置页（回到顶部）" false; return; }
  tap_node "Master Switch"; sleep 3
  check_eq "D14 总开关重新打开" "$(shared_flag master_switch.opticon)" true
  tap_auto_update
  check "D14 hook 读到关" wait_hook "auto lib update is now off" 30
  tap_auto_update
  check "D14 hook 读到开" wait_hook "auto lib update is now on" 30
  # 循环恢复了 = 总开关打开之后发起了一次自同步（ok 或 failed 都算）。上游网络偶发不稳时这次同步会如实失败并退避
  # （2026-11-30 整跑：发布清单超时、整库连接被切），不代表循环没恢复；同步成功的路径由 d6 / d6b 覆盖。失败原因记进报告。
  local i r=""
  for i in $(seq 1 50); do
    r=$(hook_logs | grep -m1 "self-sync ok\|self-sync failed\|self-sync skipped")
    [ -n "$r" ] && break
    sleep 3
  done
  case "$r" in
    *"self-sync ok"*) check "D14 总开关打开后自同步恢复" true;;
    *"self-sync failed (NETWORK)"*) check "D14 总开关打开后自同步恢复" true
      note "D14 恢复后的这次同步没成功（上游网络；循环是活的）" "$(echo "$r" | sed 's/^.*self-sync //' | cut -c1-160)";;
    *) check "D14 总开关打开后自同步恢复" false;;   # 没发起同步，或因为别的原因失败（本地问题、数据无效）
  esac
  note "D14 恢复后的同步结果" "$(echo "$r" | sed 's/^.*self-sync //')"
  save_logs d14-master-on
  shot d14-01-after
  tap_auto_update; sleep 3
  check_eq "D14 收尾：自动更新为关" "$(shared_flag auto_lib_update.opticon)" false
  SCENARIO_DONE=1
}

d15() {  # 内置应用图标源（完美图标补全计划）从同步入口做一次真实同步（批 UP U3）。需要外网：整库几百 MB，
         # 经模拟器的全局代理下载，是套件里最费流量的场景。地址换成了普通归档地址（批 UP），这一条证明它真的能下。
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d15.xml" \
    'custom_sub_sources=[]' active_picp_source- active_ania_source- custom_sources_formats_migrated=1 picp_size_confirmed=true auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-d15.xml"
  # 导航不成功就停：往下「等同步成功」会空等到超时，超时之后的检查会凭空通过
  read -r sx sy ty <<< "$(goto_picp)"
  [ -n "${sx:-}" ] || { check "D15 进入应用图标源分区" false; return; }
  # 上限 30 分钟（每次尝试）。成功的状态行是「Icon library synced: N icons, M of your apps covered」（批 W U15 换了说法）；进度文案里没有 synced 这个词。
  # 词表里原有一个「Fetch failed」——那是详情页图标库那一句旧文案（批 3 删了），设置页的状态行从来不说这句，是个死分支，一并去掉。
  # 「Failed to download PICP」是环境性的结局——上游或模拟器的代理通道把整库连接切了（2027-01-01 第 3 轮整跑里两次都在 80 秒处
  # 断流；同一个包、同一台实例十分钟后单跑 108 秒就下完，宿主机经同一个代理 22 秒下完）。只对它重试：隔 20 秒、最多三次、每次记进报告；
  # 别的结局（体积超限、同步失败、保住了上一份）不重试，与 d5 的起点对齐同一口径
  local st attempt
  for attempt in 1 2 3; do
    if [ "$attempt" -gt 1 ]; then
      read -r sx sy ty <<< "$(goto_picp)"
      [ -n "${sx:-}" ] || { check "D15 再次进入应用图标源分区" false; return; }
    fi
    clear_logs
    as input tap "$sx" "$sy"
    st=$(wait_status "$ty" "Icon library synced|PICP sync failed|Failed to download PICP|previous library kept|exceeds the size limit" 1800)
    note "D15 内置应用图标源同步的状态行" "$st（第 $attempt 次尝试）"
    case "$st" in *"Failed to download PICP"*) ;; *) break;; esac
    [ "$attempt" -lt 3 ] || break
    note "D15 第 $attempt 次尝试「下载失败」（上游或代理通道），20 秒后重试" "$(hook_logs | grep -m1 'OptIcon/Net' | sed 's/^.*OptIcon\/Net: //' | cut -c1-160)"
    sleep 20
  done
  shot d15-01-after
  local pkgs icons
  pkgs=$(printf '%s' "$st" | sed -n 's/.*Icon library synced: \([0-9][0-9]*\) icons,.*/\1/p')
  icons=$(printf '%s' "$st" | sed -n 's/.*icons, \([0-9][0-9]*\) of your apps covered.*/\1/p')
  if [ -z "$pkgs" ] || [ -z "$icons" ]; then
    check "D15 内置源真实同步成功（状态行带包数与图标数）" false
    save_logs d15-failed
    return
  fi
  check "D15 内置源真实同步成功（状态行带包数与图标数）" true
  check "D15 包数与图标数都不是 0" test "$pkgs" -gt 0 -a "$icons" -gt 0
  # 状态行说得对不对，以磁盘为准：索引随图标目录一起切换进来（icons/index.txt），包数应当与状态行一致。
  # 「M of your apps covered」是已安装应用里在索引中有图标的个数，不是落盘的 PNG 数，所以不对 PNG 计数。
  # 引擎在同步成功时不打日志（「PICP index source」只在读取路径、且索引不在规范位置时才打），所以不拿日志当证据；
  # PicpEngine 在同步路径上只打警告，一条都没有才算干净。
  check "D15 图标库索引随同步落盘（icons/index.txt）" su_ "test -s $P/files/picp/icons/index.txt"
  # 按非空行数：索引末行没有换行符，wc -l 会少算一个（2026-11-29 实测：wc -l 1963、非空行 1964，与状态行一致）
  check_eq "D15 索引里的包数 = 状态行里的包数" "$(su_ "grep -c . $P/files/picp/icons/index.txt" | tr -d '\r ')" "$pkgs"
  check "D15 同步过程引擎没有报警告" not picp_warned
  note "D15 已安装应用数（设备上）" "$(as pm list packages -3 | tr -d '\r' | wc -l)"
  note "D15 图标库目录" "$(picp_ls | tr '\n' ';')"
  save_logs d15
  SCENARIO_DONE=1
}

d16() {  # 恶意输入的两条路径（盲审 BU-08 的设备验证；别名链深度与条目数上限是纯逻辑，只有 JVM 单测）。
         # 这两条在单测里验证不了：JVM 上的 JSON 参考实现自己会把栈溢出转成解析异常，守卫有没有都一样。
         # 前半：发布通道的清单本身嵌套极深 → 官方通道用不了、退回整库（本机测试源的整库布局包），同步照常成功。
         # 后半：类别清单嵌套极深（在归档里）→ 这一份归档被拒绝、同步如实失败、现有规则库不动、应用不崩。
  # —— 前半 ——
  anip_prefs d16 "e2e_anip_manifest_url=http://127.0.0.1:$PORT/anip-deep.json" "e2e_anip_archive_url=http://127.0.0.1:$PORT/anip-archive.zip"
  local_net_on || { check "D16 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  local mark; mark=$(server_mark)
  clear_logs
  rule_sync || { check "D16 打开设置页并找到规则库的同步按钮" false; return; }
  local st; st=$(rule_wait)
  note "D16 发布清单嵌套极深时的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D16 发布清单嵌套极深：官方通道用不了，退回整库后同步成功" true;; *) check "D16 发布清单嵌套极深：官方通道用不了，退回整库后同步成功" false; save_logs d16-manifest-failed; return;; esac
  check "D16 日志：官方通道拒收了嵌套极深的清单、退回整库" hook_has "ANIP release channel unavailable"
  note "D16 发布清单被拒的原因" "$(hook_logs | grep -m1 'ANIP release channel unavailable' | sed 's/^.*ANIP release channel unavailable //')"
  check_eq "D16 嵌套极深的清单只取了一次" "$(server_count "$mark" /anip-deep.json)" 1
  check "D16 应用没有崩溃、仍在运行" as pidof "$PKG"
  save_logs d16-manifest
  # —— 后半 ——
  anip_prefs d16 "e2e_anip_manifest_url=http://127.0.0.1:$PORT/no-such-manifest.json" "e2e_anip_archive_url=http://127.0.0.1:$PORT/anip-deep.zip"
  local h0; h0=$(rule_hash)
  mark=$(server_mark)
  clear_logs
  rule_sync || { check "D16 后半：打开设置页并找到规则库的同步按钮" false; return; }
  st=$(rule_wait)
  note "D16 同步恶意归档的状态行" "$st"
  shot d16-01-after
  case "$st" in *"Invalid data"*) check "D16 嵌套极深的类别清单被拒绝，状态行如实报「数据无效」" true;; *) check "D16 嵌套极深的类别清单被拒绝，状态行如实报「数据无效」" false; save_logs d16-failed; return;; esac
  check "D16 日志：官方通道用不了、退回整库" hook_has "falling back to the branch archive"
  check "D16 日志：归档在解析类别清单时被拒绝" hook_has "ANIP snapshot rejected (manifest app unparsable"
  note "D16 归档被拒的原因" "$(hook_logs | grep -m1 'ANIP snapshot rejected' | sed 's/^.*ANIP snapshot rejected //')"
  check_eq "D16 恶意归档只取了一次" "$(server_count "$mark" /anip-deep.zip)" 1
  check "D16 现有规则库一个字节都没动" test "$(rule_hash)" = "$h0"
  check "D16 应用没有崩溃、仍在运行（后半）" as pidof "$PKG"
  check "D16 无暂存与归档残留" not rule_residue
  save_logs d16
  anip_restore "D16"
  SCENARIO_DONE=1
}

# ═══════════════ 批 W（2026-12-01）═══════════════
# W_APP：图标是自适应图标的第三方应用（来源列表里才有「Adaptive layers」），基线偏好里没有配置它；
# W_PACK：设备上装的图标包。换实例时按实际改（环境变量可覆盖）。
W_APP_PKG="${W_APP_PKG:-me.app.xp.ad.hammer}"; W_APP="${W_APP:-AdHammer}"
W_PACK_PKG="${W_PACK_PKG:-com.donnnno.arcticons.light}"; W_PACK="${W_PACK:-Arcticons Black}"
W_BAKED=$P/files/baked; W_E2E=$P/files/e2e
W_MANUAL=io.suite.manual; W_PICP=io.suite.picp   # 不存在的包：只为造出「按本地图重绘」「PICP」两种配置
SDK_DIR=$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties" | tr -d '\r' | sed 's/\\:/:/')
command -v cygpath >/dev/null 2>&1 && SDK_DIR="$(cygpath -u "$SDK_DIR")"
AAPT2=$(ls "$SDK_DIR"/build-tools/*/aapt2.exe 2>/dev/null | sort -V | tail -1)
theme_packs() {  # 应答图标包 action（与应用同一口径：Intent(action) 的 com.novalauncher.THEME / org.adw.launcher.THEMES）的包名，去重排序。
                # 是 action 不是 category——写成 -c 一律答空（2027-01-02 诊断轮 d1）
  { as cmd package query-activities --brief -a com.novalauncher.THEME 2>/dev/null
    as cmd package query-activities --brief -a org.adw.launcher.THEMES 2>/dev/null; } | tr -d '\r' \
    | grep -oE '^ *[A-Za-z0-9_.]+/' | tr -d ' /' | sort -u
}
W_EXTRA_PACKS=""
w_single_pack() {  # 只留 W_PACK_PKG 一个图标包：别的先把安装包拉到报告目录再卸掉（收尾 w_restore_packs 装回）。
                   # 枚举里得先有 W_PACK_PKG——没有就是查询口径不对（仪器没对上），这时不动任何包
  local p apk path size ok
  W_EXTRA_PACKS=""
  theme_packs | grep -qx "$W_PACK_PKG" || { note "只留一个图标包：枚举里没有 ${W_PACK}，查询口径不对，没动任何包" "$(theme_packs | tr '\n' ' ')"; return 1; }
  for p in $(theme_packs); do
    [ "$p" = "$W_PACK_PKG" ] && continue
    if [ ! -s "$OUT/extra-packs/$p/base.apk" ]; then
      # 带拆分包的包（Pure：base + split_*）要全拉下来；exec-out 的管道会截断（m5 拉到过 91 KB 的 Lawnicons）——逐个核对与设备上一样大
      mkdir -p "$OUT/extra-packs/$p"; ok=1
      for apk in $(as pm path "$p" | tr -d '\r' | sed 's/^package://'); do
        path="${apk##*/}"
        pull_root "$apk" "$OUT/extra-packs/$p/$path" || { ok=0; break; }
        size=$(su_ "stat -c %s $apk" | tr -d '\r')
        [ -n "$size" ] && [ "$size" = "$(stat -c %s "$OUT/extra-packs/$p/$path")" ] || { ok=0; break; }
      done
      [ "$ok" = 1 ] || { rm -rf "$OUT/extra-packs/$p"; note "只留一个图标包：${p} 的安装包拉得不全，没卸它" "设备上 ${size:-?} 字节、拉下来 $(stat -c %s "$OUT/extra-packs/$p/$path" 2>/dev/null || echo 0) 字节（$path）"; continue; }
    fi
    as pm uninstall "$p" 2>/dev/null | tr -d '\r' | grep -q Success && W_EXTRA_PACKS="$W_EXTRA_PACKS $p" || note "只留一个图标包：卸不掉 $p"
  done
  [ -z "$W_EXTRA_PACKS" ] || note "只留一个图标包：卸掉了" "${W_EXTRA_PACKS# }（安装包在 extra-packs/，收尾装回）"
  [ "$(theme_packs)" = "$W_PACK_PKG" ]
}
w_restore_packs() {  # 收尾：把 w_single_pack 卸掉的包装回去（拆分包用 install-multiple），逐个核对
  local p
  for p in ${W_EXTRA_PACKS:-}; do
    if ls "$OUT/extra-packs/$p"/*.apk >/dev/null 2>&1; then
      adb -s "$S" install-multiple -r "$OUT/extra-packs/$p"/*.apk >/dev/null 2>&1
    fi
    check "还原：图标包 ${p} 已装回" as pm path "$p"
  done
}

ui_text() { python "$DIR/uinode.py" text "$OUT/_ui.xml" "$1" 2>/dev/null; }   # 最近一次界面树里第一段整体匹配正则的文字
wait_text() {  # wait_text "正则" [超时秒] → 那段文字出现时输出它；超时非零
  local left=$(( ${2:-20} )) t=""
  while [ "$left" -gt 0 ]; do dump; t=$(ui_text "$1") && { echo "$t"; return 0; }; sleep 2; left=$((left-2)); done
  return 1
}
open_detail() {  # open_detail 应用名：在首页上找到这个应用的卡片（最多往下翻 10 屏），点开它的详情页
  app_launch || return 1
  local k xy=""
  for k in $(seq 1 10); do
    dump
    xy=$(node_xy "$1") && { as input tap $xy; sleep 2; break; }
    as input swipe 540 1900 540 900 500; sleep 2
  done
  [ -n "$xy" ] || { log "首页上找不到「$1」"; return 1; }
  wait_node "Enable custom notification icon" 0 15 >/dev/null || { log "「$1」的详情页没有出现；屏幕上：$(screen_texts)"; return 1; }
}
detail_switch() {  # detail_switch on|off：详情页顶上的开关，已经是要的状态就不动
  dump
  if [ "$1" = "on" ]; then node_xy "Current source" >/dev/null 2>&1 && return 0; else node_xy "Current source" >/dev/null 2>&1 || return 0; fi
  tap_node "Enable custom notification icon"; sleep 2
}
leave_discard() {  # 详情页上有没保存的改动：返回 →「Discard draft」；没有改动就直接回首页
  tap_node "Back"; sleep 2
  dump; node_xy "Discard draft" >/dev/null 2>&1 && { tap_node "Discard draft"; sleep 2; }
}
settings_find() {  # settings_find 文字：设置页从顶部滚到底找这段文字。top = 一进来就能看到；none = 翻到底都没有
  local k sig="" prev=""
  for k in $(seq 0 12); do
    dump
    node_xy "$1" >/dev/null 2>&1 && { echo top; return 0; }
    sig=$(md5sum "$OUT/_ui.xml" | cut -c1-32)
    [ "$sig" != "$prev" ] || break        # 滑动之后页面没变：到底了
    prev=$sig
    as input swipe 540 2000 540 1100 500; sleep 1.5
  done
  echo none; return 1
}
bake_config() {  # bake_config 包名 输出名：调试接收器按偏好里的配置走产品的烘焙入口（与详情页保存同一条路），
                 # 只写 files/e2e/<名>.png，不发布、不改偏好
  clear_logs
  as am broadcast -a "$PKG.E2E_BAKE_CONFIG" -n "$PKG/.util.E2ETestReceiver" --es pkg "$1" --es name "$2" >/dev/null
  wait_hook "E2E CONFIG bake=ok" 60
}
push_e2e() {  # push_e2e 本地文件 设备上的文件名：放进应用的 files/e2e/，属主与安全标签照 files/ 抄
  local ct; ct=$(label_of "$P/files")
  push "$1" "/data/local/tmp/$2" && su_ "mkdir -p $W_E2E && cp /data/local/tmp/$2 $W_E2E/$2 && rm -f /data/local/tmp/$2 && chown -R \$(stat -c %u:%g $P/files) $W_E2E && chcon -R $ct $W_E2E"
}
clear_field() { as input keyevent KEYCODE_MOVE_END $(printf '67 %.0s' $(seq 1 48)); sleep 1; }   # 光标到末尾再退格 48 次
scroll_to_node() {  # scroll_to_node 文字 [最多滑几次，默认 4]：当前页面（设置页、底部弹层都一样）往上滑，直到这段文字出现在屏幕上
  local k="${2:-4}" i
  dump; node_xy "$1" >/dev/null 2>&1 && return 0
  for i in $(seq 1 "$k"); do
    as input swipe 540 2000 540 1200 400; sleep 1.5
    dump; node_xy "$1" >/dev/null 2>&1 && return 0
  done
  return 1
}
w_cleanup() {  # 批 W 场景的收尾：删掉场景造出来的烘焙产物、共享镜像、Material 资产与临时文件（偏好由各场景从备份重新注入）
  local p
  for p in "$W_APP_PKG" "$W_MANUAL" "$W_PICP"; do
    as test -f "$SHARED/$p.opticon" && drop_mirror "$p"
    su_ "rm -f $W_BAKED/$p.png $W_BAKED/$p.meta $HOOK_CACHE/$p.png"
  done
  su_ "rm -f $P/files/assets/material-Chat.png"
  su_ "rm -rf $W_E2E /data/local/tmp/w-*.png"
}
w_base_ok() {  # 这些场景会删 W_APP 的烘焙产物与 Material 资产：先确认基线里本来就没有（有就不该动）
  local bk; bk=$(tr -d '\r' < "$OUT/backup/optcon_prefs.xml")
  not grep_has "$bk" "method_enabled_$W_APP_PKG" && not su_ "test -e $W_BAKED/$W_APP_PKG.png -o -e $W_BAKED/$W_APP_PKG.meta -o -e $P/files/assets/material-Chat.png"
}
w_picp_pkg() {  # 图标库里第一个「干净」的包名：图标文件非空、基线偏好里没有它的任何配置、也没有它的烘焙产物
                # （d19 拿它当 PICP 配置的包）。这台实例基线里的库是空壳（1964 个 0 字节的 PNG）——整跑时 d15 先同步真实库
  local p bk; bk=$(tr -d '\r' < "$OUT/backup/optcon_prefs.xml")
  for p in $(su_ "ls $P/files/picp/icons" | tr -d '\r' | grep '\.png$' | head -60 | sed 's/\.png$//'); do
    su_ "test -s $P/files/picp/icons/$p.png" || continue
    grep_has "$bk" "_$p\"" && continue
    su_ "test -e $W_BAKED/$p.png" && continue
    echo "$p"; return 0
  done
  return 1
}
# 注意：mkprefs 的参数里带设备路径（key=/data/…）时前面要加 MSYS_NO_PATHCONV=1——Git Bash 会把 /data/… 改写成 Windows 路径
w1_prefs() {  # w1_prefs 标签 地址 登记格式：一个自定义通知图标源，登记成给定的格式、选为当前源
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-$1.xml" \
    "custom_sub_sources=[{\"id\":\"custom_w1\",\"name\":\"W1Zip\",\"url\":\"$2\",\"description\":\"\",\"format\":\"$3\"}]" \
    active_ania_source=custom_w1 active_picp_source- custom_sources_formats_migrated=1 auto_lib_update=false >/dev/null
  prefs_inject "$OUT/p-$1.xml"
}

d17() {  # 按内容修复源的格式（批 W1）：登记的格式与下载到的内容不符时改登记，认不出不改。本机测试源，不需要外网
  local st h0 p0 mark
  local_net_on || { check "D17 本机源直连（adb 反向转发 + 去掉全局代理）" false; return; }
  h0=$(rule_hash); p0=$(picp_hash)
  # ① 登记成「旧版 JSON」、内容是 PICP 整库包 → 改成 PICP 整库包；整库不在这里下，提示去应用图标源里同步
  w1_prefs d17a "http://127.0.0.1:$PORT/good.zip" LEGACY_JSON
  mark=$(server_mark); clear_logs
  rule_sync || { check "D17 打开设置页并找到通知图标源的同步按钮" false; return; }
  st=$(rule_wait 120)
  note "D17 ① 登记成旧版 JSON、内容是 PICP 整库包时的状态行" "$st"
  shot d17-01-picp-repaired
  check "D17 ① 状态行说明这个源其实是 PICP 整库包" grep_has "$st" "actually a PICP archive"
  check "D17 ① 登记的格式改成了 PICP 整库包" grep_has "$(prefs_cat | prefs_get custom_sub_sources)" '"format":"PICP_ZIPBALL"'
  check_eq "D17 ① 通知图标源的选中项不再指着它（回到内置源）" "$(prefs_cat | prefs_get active_ania_source)" ania_raw
  check "D17 ① 日志记下了这次修复" hook_has "source format repaired: id=custom_w1 LEGACY_JSON -> PICP_ZIPBALL"
  # 首页每张卡片都会打「PICP index source: …」（查有没有 PICP 图标），所以不拿图标库引擎的日志当证据，看请求与磁盘
  check_eq "D17 ① 整库只取了一次（给内容识别用），没有在这里开始下载" "$(server_count "$mark" /good.zip)" 1
  check_eq "D17 ① 图标库一个字节都没动" "$(picp_hash)" "$p0"
  check_eq "D17 ① 规则库一个字节都没动" "$(rule_hash)" "$h0"
  dump; check "D17 ① 它离开了通知图标源分区" not_placed notif "W1Zip"
  save_logs d17-picp
  goto_picp >/dev/null; dump; check "D17 ① 它出现在应用图标源分区" placed picp "W1Zip"
  # ② 登记成「旧版 JSON」、内容是 ANIP 资源包 → 改成 ANIP 资源包，当次同步接着做完。
  #    盘上先放一份旧版规则文件（用过 0.19.x 旧版源的用户都有）：同步收尾不能把它导进刚同步好的规则库
  #   （盲审 W-1：收尾原先按发起前算的 LEGACY_JSON 走了「导入旧版规则」，把快照就地覆盖回去）
  w1_prefs d17b "http://127.0.0.1:$PORT/anip-bundle-aaaaaaa.zip" LEGACY_JSON
  printf '%s' '[{"packageName":"io.suite.legacy","iconBitmap":"AA=="}]' > "$OUT/w-legacy-rules.json"
  push "$OUT/w-legacy-rules.json" /data/local/tmp/w-legacy-rules.json
  local ct; ct=$(label_of "$P/files")
  [ -n "$ct" ] && su_ "cp /data/local/tmp/w-legacy-rules.json $P/files/icon_rules.json && chown \$(stat -c %u:%g $P/files) $P/files/icon_rules.json && chcon $ct $P/files/icon_rules.json && rm -f /data/local/tmp/w-legacy-rules.json" \
    || check "D17 ② 盘上放一份旧版规则文件" false
  check "D17 ② 前提：盘上有旧版规则文件" su_ "test -s $P/files/icon_rules.json"
  clear_logs
  rule_sync || { check "D17 ② 打开设置页并找到同步按钮" false; return; }
  st=$(rule_wait 300)
  note "D17 ② 登记成旧版 JSON、内容是 ANIP 资源包时的状态行" "$st"
  case "$st" in *"ANIP synced"*) check "D17 ② 格式改好之后，当次同步接着做完" true;; *) check "D17 ② 格式改好之后，当次同步接着做完" false; save_logs d17-anip-failed; return;; esac
  check "D17 ② 已知答案：924 条（官方包原样）" grep_has "$st" "ANIP synced 924 rule icons"
  check_eq "D17 ② 快照里的 PNG 数 = 状态行里的条数" "$(rule_count)" "$(printf '%s' "$st" | grep -o 'ANIP synced [0-9]*' | awk '{print $3}')"
  check "D17 ② 登记的格式改成了 ANIP 资源包" grep_has "$(prefs_cat | prefs_get custom_sub_sources)" '"format":"ANIP_BUNDLE"'
  check_eq "D17 ② 选中项仍是这个源" "$(prefs_cat | prefs_get active_ania_source)" custom_w1
  check "D17 ② 日志记下了这次修复" hook_has "source format repaired: id=custom_w1 LEGACY_JSON -> ANIP_BUNDLE"
  check "D17 ② 同步收尾完成（镜像 + 撤销清理）" wait_hook "rule sync follow-up" 150
  # 收尾按同步实际走的格式（ANIP 资源包）判断：旧版规则文件不导入。导入的话会往快照目录里写 io.suite.legacy.png
  check "D17 ② 盘上残留的旧版规则文件没有被导进刚同步好的规则库" not su_ "test -e $RULES/io.suite.legacy.png"
  check "D17 ② 快照的版本记录还在（导入旧版规则会删掉它）" su_ "test -s $RULES/source.json"
  check_eq "D17 ② 快照里的 PNG 数仍是 924（没有被旧文件增减）" "$(rule_count)" 924
  check "D17 ② 旧版规则文件本身还在（同步不动它）" su_ "test -s $P/files/icon_rules.json"
  dump; check "D17 ② 它仍在通知图标源分区" placed notif "W1Zip"
  # 同步中途改了格式之后，设置页的源列表要跟着刷新：同一页上点「编辑订阅源」，选中的就是新格式
  # （对抗自查 F-6：不刷新的话这里还显示旧格式，顺手保存就把它写回去了）
  dump; tap_row_button "W1Zip" "More options" && { sleep 2; dump; tap_node "Edit source" >/dev/null && { sleep 2; shot_dialog d17-03-edit-after-repair >/dev/null 2>&1 || true; }; }
  check "D17 ② 同步改了格式之后，「编辑订阅源」里选中的是新格式（ANIP 资源包）" python "$DIR/radios.py" "$OUT/_ui.xml" "$DENSITY" _checked "ANIP bundle"
  as input keyevent KEYCODE_BACK; sleep 2
  save_logs d17-anip
  # ③ 认不出的 zip：不改，如实报「数据无效」
  w1_prefs d17c "http://127.0.0.1:$PORT/junk.zip" LEGACY_JSON
  clear_logs
  rule_sync || { check "D17 ③ 打开设置页并找到同步按钮" false; return; }
  st=$(rule_wait 120)
  note "D17 ③ 认不出的 zip 的状态行" "$st"
  check "D17 ③ 认不出的内容如实报「数据无效」" grep_has "$st" "Invalid data"
  check "D17 ③ 登记的格式没改" grep_has "$(prefs_cat | prefs_get custom_sub_sources)" '"format":"LEGACY_JSON"'
  check "D17 ③ 日志里没有修复" not hook_has "source format repaired"
  check_eq "D17 ③ 选中项仍是这个源" "$(prefs_cat | prefs_get active_ania_source)" custom_w1
  # ④ 登记成「ANIP 资源包」、内容却是 PICP 整库包：同步被拒时也要认出来
  w1_prefs d17d "http://127.0.0.1:$PORT/good.zip" ANIP_BUNDLE
  mark=$(server_mark); clear_logs
  rule_sync || { check "D17 ④ 打开设置页并找到同步按钮" false; return; }
  st=$(rule_wait 120)
  note "D17 ④ 登记成 ANIP 资源包、内容是 PICP 整库包时的状态行" "$st"
  shot d17-02-picp-under-anip
  check "D17 ④ 状态行说明这个源其实是 PICP 整库包" grep_has "$st" "actually a PICP archive"
  check "D17 ④ 登记的格式改成了 PICP 整库包" grep_has "$(prefs_cat | prefs_get custom_sub_sources)" '"format":"PICP_ZIPBALL"'
  check_eq "D17 ④ 通知图标源的选中项不再指着它（回到内置源）" "$(prefs_cat | prefs_get active_ania_source)" ania_raw
  check "D17 ④ 日志记下了这次修复" hook_has "source format repaired: id=custom_w1 ANIP_BUNDLE -> PICP_ZIPBALL"
  check "D17 ④ 无暂存与归档残留" not rule_residue
  check_eq "D17 ④ 整库只取了一次，没有开始下载" "$(server_count "$mark" /good.zip)" 1
  check_eq "D17 ④ 图标库一个字节都没动" "$(picp_hash)" "$p0"
  check "D17 应用没有崩溃、仍在运行" as pidof "$PKG"
  save_logs d17-anip-picp
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  su_ "rm -f $P/files/icon_rules.json"   # 场景放的旧版规则文件（restore 里也删一次，兜住中途失败）
  SCENARIO_DONE=1
}

d18() {  # 非方形的上传图保持宽高比（批 W2）：240×120 与 120×240 的样图（蓝底上一个白圆）烘出来，圆还是圆、落在画布正中
  local name
  check "D18 前提：基线里没有配置 ${W_APP}（场景会删它的烘焙产物）" w_base_ok
  python - "$OUT" <<'PY'
import sys
from PIL import Image, ImageDraw
def make(path, w, h):   # 不透明的蓝底 + 正中一个直径 80px 的白色圆（不抗锯齿，边缘干净）
    img = Image.new("RGBA", (w, h), (40, 90, 200, 255))
    cx, cy, r = w // 2, h // 2, 40
    ImageDraw.Draw(img).ellipse((cx - r, cy - r, cx + r - 1, cy + r - 1), fill=(255, 255, 255, 255))
    img.save(path)
make(sys.argv[1] + "/w-wide.png", 240, 120)
make(sys.argv[1] + "/w-tall.png", 120, 240)
PY
  push_e2e "$OUT/w-wide.png" wide.png || { check "D18 把样图放进应用的 files/e2e/" false; return; }
  push_e2e "$OUT/w-tall.png" tall.png
  for name in wide tall; do   # 两张图缩进 96 的画布都是 0.4 倍：圆的直径 32px、圆心 (48, 48)
    MSYS_NO_PATHCONV=1 python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d18-$name.xml" \
      "method_enabled_$W_APP_PKG=true" "strategy_$W_APP_PKG=ALGORITHM" "algo_source_$W_APP_PKG=LOCAL_FILE" "custom_path_$W_APP_PKG=$W_E2E/$name.png" >/dev/null
    prefs_inject "$OUT/p-d18-$name.xml"
    bake_config "$W_APP_PKG" "bar-$name" && pull_root "$W_E2E/bar-$name.png" "$OUT/d18-$name.png" \
      || { check "D18 ${name}：按配置烘焙出图标" false; save_logs "d18-$name-failed"; w_cleanup; return; }
    note "D18 ${name} 的产物" "$(python "$DIR/outbox.py" "$OUT/d18-$name.png" 2>&1)"
    check "D18 ${name}：画布 96×96、圆心在正中、圆没有被拉成椭圆（直径 32±3）" \
      python "$DIR/outbox.py" "$OUT/d18-$name.png" --size 96x96 --center 48 48 2 --square 2 --side 32 3
  done
  save_logs d18
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  w_cleanup
  SCENARIO_DONE=1
}

d19() {  # 归一化与重做（批 W3）：新烘焙的自适应 / PICP 图标是 96×96、内容居中、长边 86；
         # 升级后首次启动把旧配方的「自适应拆解」重做一遍，别的路线不动；再启动不重做
  local ct h_old h_after
  check "D19 前提：基线里没有配置 ${W_APP}（场景会删它的烘焙产物）" w_base_ok
  # —— 归一化：按配置烘焙（与详情页保存同一条路）——
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d19.xml" \
    "method_enabled_$W_APP_PKG=true" "strategy_$W_APP_PKG=ASSET_IMPORT" "asset_sub_$W_APP_PKG=ADAPTIVE_DECOMPOSE" >/dev/null
  prefs_inject "$OUT/p-d19.xml"
  bake_config "$W_APP_PKG" norm-adaptive && pull_root "$W_E2E/norm-adaptive.png" "$OUT/d19-adaptive.png" \
    || { check "D19 自适应图标：按配置烘焙出图标" false; save_logs d19-adaptive-failed; w_cleanup; return; }
  note "D19 自适应图标的产物" "$(python "$DIR/outbox.py" "$OUT/d19-adaptive.png" 2>&1)"
  # AdHammer 的前景层自带底色（一整块绿底）：按透明度取轮廓会烘出一块白方块——必须按颜色把图形取出来，可见像素占不到七成
  # 长边 86±2、圆心 ±2：归一化把内容包围盒向外扩 1px 再画，抗锯齿边的 alpha 也过得了 32，量出来是 87 或 88（整跑 #2 实测：
  # 按颜色取出的图形是 88、PICP 那一份是 87）；容差写成 ±1 是我写错了，产物本身是对的
  check "D19 自适应图标：96×96、内容居中、长边 86、不是一整块实心方块" python "$DIR/outbox.py" "$OUT/d19-adaptive.png" --size 96x96 --center 48 48 2 --long 86 2 --max-coverage 0.70
  # PICP 的素材按目标包名取：配置的包名就得是图标库里有图标的那个（不要求它装在设备上）；挑一个基线里没配置过的
  W_PICP=$(w_picp_pkg) || { check "D19 前提：本地图标库里有非空的图标文件（单独跑 d19 之前要先跑 d15 同步真实库）" false; W_PICP=io.suite.picp; }
  if [ "$W_PICP" != "io.suite.picp" ]; then
    python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d19p.xml" \
      "method_enabled_$W_PICP=true" "strategy_$W_PICP=ASSET_IMPORT" "asset_sub_$W_PICP=PERFECT_ICONS" >/dev/null
    prefs_inject "$OUT/p-d19p.xml"
    bake_config "$W_PICP" norm-picp && pull_root "$W_E2E/norm-picp.png" "$OUT/d19-picp.png" \
      || { check "D19 PICP 图标（$W_PICP）：按配置烘焙出图标" false; save_logs d19-picp-failed; w_cleanup; return; }
    note "D19 PICP 图标（$W_PICP）的产物" "$(python "$DIR/outbox.py" "$OUT/d19-picp.png" 2>&1)"
    check "D19 PICP 图标：96×96、内容居中、长边 86" python "$DIR/outbox.py" "$OUT/d19-picp.png" --size 96x96 --center 48 48 1 --long 86 1
  fi
  # —— 重做：升级后首次启动 ——
  python - "$OUT" <<'PY'
import sys
from PIL import Image, ImageDraw
img = Image.new("RGBA", (48, 48), (40, 90, 200, 255))   # 旧产物：明显不是 96×96 的一张图
for x in range(6, 42):
    img.putpixel((x, 24), (255, 255, 255, 255)); img.putpixel((24, x), (255, 255, 255, 255))
img.save(sys.argv[1] + "/w-old.png")
img = Image.new("RGBA", (240, 120), (40, 90, 200, 255))   # 「按本地图重绘」那一份的输入（同 d18 的宽图）
cx, cy, r = 120, 60, 40
ImageDraw.Draw(img).ellipse((cx - r, cy - r, cx + r - 1, cy + r - 1), fill=(255, 255, 255, 255))
img.save(sys.argv[1] + "/w-wide.png")
PY
  printf '%s' '{"detail":"old","recipe":1}' > "$OUT/w-meta1.json"     # 带配方字段、值是旧配方
  printf '%s' '{"detail":"old"}' > "$OUT/w-meta0.json"                # 0.20.0 及之前的写法：没有配方字段
  # 值里有设备路径：不让 Git Bash 改写（续行符后面不能跟注释——整跑 #1 就是这样丢了配置）
  MSYS_NO_PATHCONV=1 python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d19b.xml" \
    "method_enabled_$W_APP_PKG=true" "strategy_$W_APP_PKG=ASSET_IMPORT" "asset_sub_$W_APP_PKG=ADAPTIVE_DECOMPOSE" \
    "method_enabled_$W_MANUAL=true" "strategy_$W_MANUAL=ALGORITHM" "algo_source_$W_MANUAL=LOCAL_FILE" "custom_path_$W_MANUAL=$W_E2E/wide.png" >/dev/null
  prefs_inject "$OUT/p-d19b.xml"
  push_e2e "$OUT/w-wide.png" wide.png
  ct=$(label_of "$P/files")
  push "$OUT/w-old.png" /data/local/tmp/w-old.png; push "$OUT/w-meta1.json" /data/local/tmp/w-meta1.json; push "$OUT/w-meta0.json" /data/local/tmp/w-meta0.json
  [ -n "$ct" ] && su_ "cp /data/local/tmp/w-old.png $W_BAKED/$W_APP_PKG.png && cp /data/local/tmp/w-old.png $W_BAKED/$W_MANUAL.png && cp /data/local/tmp/w-meta1.json $W_BAKED/$W_APP_PKG.meta && cp /data/local/tmp/w-meta0.json $W_BAKED/$W_MANUAL.meta && chown \$(stat -c %u:%g $P/files) $W_BAKED/$W_APP_PKG.png $W_BAKED/$W_APP_PKG.meta $W_BAKED/$W_MANUAL.png $W_BAKED/$W_MANUAL.meta && chcon $ct $W_BAKED/$W_APP_PKG.png $W_BAKED/$W_APP_PKG.meta $W_BAKED/$W_MANUAL.png $W_BAKED/$W_MANUAL.meta" \
    || check "D19 造出旧配方的产物（自适应拆解 + 按本地图重绘各一份）" false
  h_old=$(su_ "sha256sum $W_BAKED/$W_MANUAL.png" | cut -c1-64)
  clear_logs
  app_launch || { check "D19 冷启动应用（启动时重做）" false; w_cleanup; return; }
  check "D19 启动时把旧配方的自适应图标重做了一遍，别的没动" wait_hook "recipe rebake: 1 redone, 0 kept as-is" 180
  check "D19 重做后 meta 记着新配方（2）" grep_has "$(su_ "cat $W_BAKED/$W_APP_PKG.meta" | tr -d '\r')" '"recipe":"2"'
  pull_root "$W_BAKED/$W_APP_PKG.png" "$OUT/d19-rebaked.png" && check "D19 重做后的图标：96×96、居中、长边 86、不是实心方块" \
    python "$DIR/outbox.py" "$OUT/d19-rebaked.png" --size 96x96 --center 48 48 2 --long 86 2 --max-coverage 0.70
  note "D19 重做后的产物" "$(python "$DIR/outbox.py" "$OUT/d19-rebaked.png" 2>&1)"
  check "D19 重做后共享目录里有它的镜像" as test -f "$SHARED/$W_APP_PKG.opticon"
  check_eq "D19 镜像与烘焙产物逐字节相同" "$(as sha256sum "$SHARED/$W_APP_PKG.opticon" | cut -c1-64)" "$(su_ "sha256sum $W_BAKED/$W_APP_PKG.png" | cut -c1-64)"
  check_eq "D19 按本地图重绘的应用没有重做：meta 还是旧的" "$(su_ "cat $W_BAKED/$W_MANUAL.meta" | tr -d '\r')" '{"detail":"old"}'
  check_eq "D19 按本地图重绘的应用没有重做：图标逐字节相同" "$(su_ "sha256sum $W_BAKED/$W_MANUAL.png" | cut -c1-64)" "$h_old"
  check "D19 配置没被重做改动（偏好里仍是自适应拆解）" grep_has "$(prefs_cat | prefs_get "asset_sub_$W_APP_PKG")" ADAPTIVE_DECOMPOSE
  h_after=$(su_ "sha256sum $W_BAKED/$W_APP_PKG.png $W_BAKED/$W_APP_PKG.meta" | cut -c1-64 | tr '\n' ' ')
  sleep 5; clear_logs
  app_launch || { check "D19 再次冷启动" false; w_cleanup; return; }
  sleep 12
  check "D19 第二次启动不再重做（日志里没有重做）" not hook_has "recipe rebake"
  check_eq "D19 第二次启动之后产物没变" "$(su_ "sha256sum $W_BAKED/$W_APP_PKG.png $W_BAKED/$W_APP_PKG.meta" | cut -c1-64 | tr '\n' ' ')" "$h_after"
  save_logs d19-rebake
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  w_cleanup
  SCENARIO_DONE=1
}

w_known() {  # 批 5：图标包目录的已知答案，从设备上装的包里用 aapt2 数出来（映射 ∪ 分类目录里解析得到资源的）。
                # 结果写进 $OUT/w-known.env，每次调用都重新 source（别的场景可能改过同名变量）；数不出来返回非零
  local apk path="" rpath="" args=() rc=0
  # set -u：先给全部变量一个空默认值——数不出来时后面引用的是空值，断言据此如实变红，而不是整个脚本在这里退出
  icons="" mappings="" query="" drawable="" k="" dir_only="" dir_unresolved="" categories="" fold_n="" settings_n="" similar_n="" W_APPFILTER_PATH=""
  if [ ! -s "$OUT/w-known.env" ]; then
    apk=$(as pm path "$W_PACK_PKG" | tr -d '\r' | sed 's/^package://' | head -1)
    [ -n "$apk" ] && pull_root "$apk" "$OUT/w-pack.apk" || { note "已知答案：取不到图标包的安装包" "$W_PACK_PKG"; return 1; }
    "$AAPT2" dump resources "$OUT/w-pack.apk" > "$OUT/w-resources.txt" 2>/dev/null || note "已知答案：aapt2 dump resources 失败" ""
    # 资源在包里的路径可能被混淆（Arcticons Black 里是 res/hAN.xml）：先按资源名查出文件路径
    path=$(grep -A1 "xml/appfilter$" "$OUT/w-resources.txt" | grep -o "res/[^ ]*\.xml" | head -1)
    [ -n "$path" ] && "$AAPT2" dump xmltree --file "$path" "$OUT/w-pack.apk" > "$OUT/w-appfilter.txt" 2>/dev/null
    rpath=$(grep -A1 "xml/drawable$" "$OUT/w-resources.txt" | grep -o "res/[^ ]*\.xml" | head -1)
    if [ -n "$rpath" ]; then "$AAPT2" dump xmltree --file "$rpath" "$OUT/w-pack.apk" > "$OUT/w-drawable.txt" 2>/dev/null; fi
    rm -f "$OUT/w-pack.apk"   # 几十 MB 的安装包不留档
    : > "$OUT/w-known.env"
    if [ -s "$OUT/w-appfilter.txt" ]; then
      args=("$OUT/w-appfilter.txt" "$W_APP_PKG" "$W_APP")
      [ -s "$OUT/w-drawable.txt" ] && args+=("$OUT/w-drawable.txt" "$OUT/w-resources.txt")
      python "$DIR/packfilter.py" "${args[@]}" > "$OUT/w-known.env" 2>>"$OUT/debug.log"; rc=$?
      note "已知答案：packfilter 的退出码" "$rc（0 = 数出来了；3 = 没挑出只命中一个图标的查询词，那一项记成没法判断）"
    else
      note "已知答案：没读出 appfilter.xml（aapt2 的路径或文件不对）" ""
    fi
    printf "W_APPFILTER_PATH='%s'\n" "$path" >> "$OUT/w-known.env"
    note "已知答案：包里的资源文件" "appfilter=${path:-（没找到）} drawable=${rpath:-（没有分类目录）}"
  fi
  . "$OUT/w-known.env"
  [ -n "$icons" ]
}
d20() {  # 图标包浏览（批 W4；批 5 改）：一个图标一格，按 component 的别名也搜得到；目录是映射与分类目录的并集，
         # 顶栏写明为哪个应用选图标、没有换来源的下拉，只装了一个包时默认就选它。已知答案从包里的 appfilter + xml/drawable + 资源表数出来
  local st
  check "D20 前提：设备上装着图标包 ${W_PACK}" as pm path "$W_PACK_PKG"
  # 批 5：默认选包的规则是「只有一个包 / 只有一个包直接适配才替用户选，否则先出选包面板」。这台镜像的基线里装着三个包
  # （Arcticons Black、Lawnicons、Pure Icon Pack——2027-01-02 设备轮 m3 抓到），旧版那条「只装了一个图标包时默认选它」一直靠
  # Arcticons 排第一空过。前提由场景自己造、自己核对：别的包卸掉（安装包先拉下来），收尾装回
  check "D20 前提：只留一个图标包（别的卸掉，收尾装回）" w_single_pack || note "D20 设备上的图标包" "$(theme_packs | tr '\n' ' ')"
  check "D20 前提：基线里没有配置 ${W_APP}（场景会删它的烘焙产物）" w_base_ok
  w_known || { check "D20 取已知答案（拉包、aapt2 数目录）" false; return; }
  note "D20 已知答案（appfilter.xml ∪ xml/drawable）" "icons=$icons（只在分类目录里的 $dir_only，解析不到的 $dir_unresolved）mappings=$mappings categories=$categories；别名条目 query=$query → drawable=$drawable（k=$k）"
  check "D20 按资源名 xml/appfilter 找到它在包里的路径" test -n "$W_APPFILTER_PATH"
  check "D20 读出包里的 appfilter.xml" test -s "$OUT/w-appfilter.txt"
  open_detail "$W_APP" || { check "D20 打开 ${W_APP} 的详情页" false; return; }
  detail_switch on
  tap_node "Current source" || { check "D20 详情页上有「Current source」" false; leave_discard; w_cleanup; return; }
  sleep 2
  scroll_to_node "Icon pack" && tap_node "Icon pack" || { check "D20 来源列表里有「Icon pack」" false; save_logs d20-failed; w_cleanup; return; }
  # 批 5：图标包页的顶栏写明为哪个应用选图标，没有换来源的下拉；只装了一个图标包时默认就选它
  # 等到当前包那一行出现再判：顶栏先画出来，包列表读到之后才有这一行——只等顶栏的那一份界面树里还没有它
  # （批 5 整跑 b5c：16:54:40 顶栏在、这一行还没画出来，默认选包被误判成没生效；三秒后计数行就对上了）
  wait_node "$W_PACK" 0 30 >/dev/null || { check "D20 顶栏写明「Pick an icon for ${W_APP}」、当前包那一行出现" false; shot d20-00-no-title; save_logs d20-failed; w_cleanup; return; }
  check "D20 顶栏写明「Pick an icon for ${W_APP}」" node_xy "Pick an icon for $W_APP"
  check "D20 图标包页没有换来源的下拉标题" no_node "Choose asset"
  check "D20 没有自动弹出选包面板（默认选包生效；面板里的行也写着包名，光找到包名不算）" no_node "Choose an icon pack"
  check "D20 只装了一个图标包时默认选它（当前包那一行写着包名）" node_xy "$W_PACK"
  st=$(wait_text '[0-9]+ icons . [0-9]+ mappings' 90) || { check "D20 计数行出现" false; save_logs d20-failed; w_cleanup; return; }
  note "D20 计数行" "$st"
  check_eq "D20 图标数 / 映射数 = 已知答案" "$(printf '%s' "$st" | sed 's/^\([0-9]*\) icons . \([0-9]*\) mappings$/\1\/\2/')" "$icons/$mappings"
  dump
  check_eq "D20 没有已选图标时不可应用" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" Apply)" false
  shot d20-01-grid
  # 空查询的分段（批 5）：这个应用不在包里，没有「此应用」一段；名字里带本应用提示词的排在最前（「名称相近」）
  if [ "$similar_n" -gt 0 ]; then
    check "D20 第一段是「名称相近」，标题带数量" node_xy "Similar names · $similar_n"
    check "D20 网格里最靠上的段标题就是「名称相近」" python "$DIR/uinode.py" firstheading "$OUT/_ui.xml" "Similar names · $similar_n"
    check "D20 段标题独占一行、只占一行" python "$DIR/uinode.py" headerrow "$OUT/_ui.xml" "Similar names · $similar_n"
  fi
  if [ -z "$query" ]; then
    check "D20 按 component 搜（没从 appfilter 里挑出只命中一个图标的查询词，没法判断）" false
    w_cleanup; return
  fi
  tap_node "Search icons or app name" || { check "D20 选择器里有搜索框" false; w_cleanup; return; }
  sleep 1; as input text "$query"
  st=$(wait_text "1/$icons icons . [0-9]+ mappings" 30) || { check "D20 按 component 搜：只剩这一个图标" false; shot d20-02-search-failed; save_logs d20-failed; w_cleanup; return; }
  note "D20 搜索（$query）后的计数行" "$st"
  check "D20 按 component 搜：只剩这一个图标" true
  check_eq "D20 搜索后的映射数 = 引用这个图标的 component 数" "$(printf '%s' "$st" | sed 's/.* icons . \([0-9]*\) mappings$/\1/')" "$k"
  dump; check "D20 搜到的是那个共用的图标" node_xy "$drawable"
  shot d20-02-search
  tap_node "$drawable"; sleep 2; dump
  check_eq "D20 选中后「Apply」可点" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" "Apply")" true
  tap_node "Apply"; sleep 3
  dump; check "D20 回到详情页，当前来源是这个图标包（行上显示包名）" node_xy "$W_PACK_PKG"
  shot d20-03-detail
  tap_node "Save"; sleep 8   # 顶栏的保存留在详情页（既有设计）：保存成功后返回，没有「未保存」的对话框
  dump; shot d20-04-saved
  check_eq "D20 保存：选中的图标写进了偏好" "$(prefs_cat | prefs_get "pack_drawable_$W_APP_PKG")" "$drawable"
  check_eq "D20 保存：子策略是图标包" "$(prefs_cat | prefs_get "asset_sub_$W_APP_PKG")" ICON_PACK
  check "D20 保存：烘焙产物发布到了共享目录" as test -f "$SHARED/$W_APP_PKG.opticon"
  check "D20 保存之后仍停在详情页" node_xy "Status Bar Preview"
  tap_node "Back"; sleep 2
  wait_node "Settings" 0 20 >/dev/null && check "D20 保存之后按返回直接回首页（没有未保存的提示）" true || check "D20 保存之后按返回直接回首页（没有未保存的提示）" false
  check "D20 应用没有崩溃、仍在运行" as pidof "$PKG"
  save_logs d20
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  w_cleanup
  SCENARIO_DONE=1
}

d21() {  # Material 图标库按类别分段（批 W5）：类别标题独占一行、只占一行；点一个图标仍能选中并保存（批 W U18）
  local xy="" cx="" cy="" rc=1
  check "D21 前提：基线里没有配置 ${W_APP}（场景会删它的烘焙产物）" w_base_ok
  open_detail "$W_APP" || { check "D21 打开 ${W_APP} 的详情页" false; return; }
  detail_switch on
  tap_node "Current source" || { check "D21 详情页上有「Current source」" false; leave_discard; return; }
  sleep 2
  scroll_to_node "Material icon library" && tap_node "Material icon library" || { check "D21 来源列表里有「Material icon library」" false; leave_discard; return; }
  wait_node "Communication" 0 15 >/dev/null || { check "D21 弹层里出现第一个类别名" false; save_logs d21-failed; w_cleanup; return; }
  sleep 2; shot_dialog d21-01-grid || true
  xy=$(python "$DIR/uinode.py" gridheader "$OUT/_ui.xml" "Communication"); rc=$?
  note "D21 第一个类别标题（Communication）" "$xy"
  check "D21 类别标题独占一行（标题这一行里没有格子）、只占一行" test "$rc" = 0 -a "${xy%% *}" = ok
  [ "$rc" = 0 ] || { save_logs d21-failed; w_cleanup; return; }   # 拿不到格子的坐标，往下没法点
  read -r _ cx cy <<< "$xy"
  as input tap "$cx" "$cy"; sleep 3
  dump
  check "D21 点第一个图标之后弹层收起" no_node "Communication"
  check "D21 当前来源显示所选图标的名字（第一个类别里的第一个：Chat）" node_xy "Chat"
  shot d21-02-picked
  tap_node "Save"; sleep 8   # 顶栏的保存留在详情页（既有设计）
  check_eq "D21 保存：来源是 Material 图标库" "$(prefs_cat | prefs_get "algo_source_$W_APP_PKG")" MATERIAL_LIB
  check_eq "D21 保存：图标名是 Chat" "$(prefs_cat | prefs_get "material_icon_$W_APP_PKG")" Chat
  check "D21 保存：所选图标渲染成了资产位图" su_ "test -s $P/files/assets/material-Chat.png"
  pull_root "$W_BAKED/$W_APP_PKG.png" "$OUT/d21-baked.png" && check "D21 保存：烘焙产物是 96×96" python "$DIR/outbox.py" "$OUT/d21-baked.png" --size 96x96
  check "D21 保存：烘焙产物发布到了共享目录" as test -f "$SHARED/$W_APP_PKG.opticon"
  dump; check "D21 保存之后仍停在详情页" node_xy "Status Bar Preview"
  tap_node "Back"; sleep 2
  wait_node "Settings" 0 20 >/dev/null && check "D21 保存之后按返回直接回首页（没有未保存的提示）" true || check "D21 保存之后按返回直接回首页（没有未保存的提示）" false
  check "D21 应用没有崩溃、仍在运行" as pidof "$PKG"
  save_logs d21
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  w_cleanup
  SCENARIO_DONE=1
}

d22() {  # 文案与首页（批 W6 / W8）：首页计数、未改动应用的状态标签、未启用时没有预览卡、来源标签本地化、
         # 设置页的说明、Android 17 以下的设备上没有「Notification Style」分区
  local want tag
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  want=$(tr -d '\r' < "$OUT/backup/optcon_prefs.xml" | grep -c '<boolean name="method_enabled_[^"]*" value="true"')
  app_launch || { check "D22 冷启动应用" false; return; }
  dump
  check "D22 首页状态行带「Apps configured: N」，N = 偏好里启用了自定义图标的应用数" \
    grep_has "$(ui_text 'Module connected . Apps configured: [0-9]+')" "Apps configured: $want"
  check "D22 ${W_APP} 的卡片上有「Adaptive」标签" node_xy "Adaptive"
  shot d22-01-home
  note "D22 视觉判读（需要原生视觉模型）" "d22-01-home.png：未改动应用卡片上的「Adaptive」标签应是灰色的普通字，明显弱于「Lib」「Perfect」这类强调标签；d22-02-detail-off.png / d22-03-detail-on.png：未启用时顶部没有预览卡，启用后出现；d22-01-home.png 顶部状态行：Module connected · Apps configured: $want"
  open_detail "$W_APP" || { check "D22 打开 ${W_APP} 的详情页" false; return; }
  shot d22-02-detail-off
  check "D22 未启用时没有预览卡" no_node "Status Bar Preview"
  detail_switch on
  shot d22-03-detail-on
  check "D22 启用后出现预览卡" node_xy "Status Bar Preview"
  tag=$(ui_text 'Source: .*'); note "D22 详情页上的来源标签" "${tag:-（没有）}"
  # 枚举名都是连续的大写字母（ADAPTIVE、PICP、ICONPACK_MANUAL、AUTO_MISS…）；本地化的标签首字母之后就是小写
  check "D22 来源标签是一句本地化的文字（首字母之后是小写）" python "$DIR/uinode.py" text "$OUT/_ui.xml" 'Source: [A-Z][a-z].*'
  check "D22 来源标签里没有枚举名（ADAPTIVE、PICP 这类）" not python "$DIR/uinode.py" text "$OUT/_ui.xml" 'Source: [A-Z]{2,}'
  leave_discard
  open_settings || { check "D22 打开设置页" false; return; }
  # Android 17 以下藏掉的只是「Notification area icons」这一行（hook 只在 17 上存在）；「Notification Style」分区标题
  # 和下面的「强制单色」都还在（对抗自查 F-11：标题跟着藏掉的话那张卡就没有分组了）
  scroll_to_node "Notification Style" || { check "D22 设置页上有「Notification Style」分区标题" false; return; }
  dump
  check "D22 设置页上有「Notification Style」分区标题" node_xy "Notification Style"
  check "D22 这台设备（Android 16）上没有「Notification area icons」这一行" no_node "Notification area icons"
  # 「强制单色」的卡片多半还在屏幕下沿之外（标题刚滚进来时它还没进来——整跑 #6 这里找了一下没找到）：先滚进屏幕再找
  scroll_to_node "Force monochrome (experimental)" || { check "D22 「强制单色」的卡片还在分区标题之下" false; return; }
  dump
  check "D22 「强制单色」的卡片还在分区标题之下" node_xy "Force monochrome (experimental)"
  open_settings || { check "D22 再次打开设置页" false; return; }
  scroll_to_node "Show fine-tune options" || { check "D22 设置页上有「Show fine-tune options」" false; return; }
  check "D22 「Show fine-tune options」的说明是一句完整的话" grep_has "$(ui_text 'Off = every app is processed.*')" "advanced sliders"
  SCENARIO_DONE=1
}

d23() {  # 自定义源的地址校验（批 W7）：不合规的地址在输入框下面说明原因、「Add」不可点；改对就好
  local n0
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  n0=$(prefs_cat | prefs_get custom_sub_sources)
  goto_picp >/dev/null || { check "D23 进入应用图标源分区" false; return; }
  tap_below "App Icon Sources" "Add Custom" || { check "D23 点开「Add Custom」" false; return; }
  sleep 2
  tap_field 0; sleep 1; as input text "SuiteURL"; sleep 1
  tap_node "PICP zipball"; sleep 1
  tap_field 1; sleep 1
  as input text "http://example.com/x.zip"; sleep 2; dump
  check "D23 http 开头：输入框下面说明「必须以 https:// 开头」" node_xy "The address must start with https://"
  check_eq "D23 http 开头：「Add」不可点" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" "Add")" false
  shot_dialog d23-01-not-https || true
  clear_field; as input text "https://example.com/a%sb.zip"; sleep 2; dump
  check "D23 带空格：说明「地址里不能有空格」" node_xy "The address cannot contain spaces"
  check_eq "D23 带空格：「Add」不可点" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" "Add")" false
  clear_field; as input text "https://"; sleep 2; dump
  check "D23 没有主机名：说明「https:// 后面缺少主机名」" node_xy "The address is missing a host name after https://"
  clear_field; as input text "https://example.com/x.zip"; sleep 2; dump
  check "D23 改对之后说明消失" not python "$DIR/uinode.py" text "$OUT/_ui.xml" 'The address (cannot contain spaces|must start with https://|is missing a host name)'
  check_eq "D23 改对之后「Add」可点" "$(python "$DIR/uinode.py" enabled "$OUT/_ui.xml" "Add")" true
  shot_dialog d23-02-valid || true
  tap_node "Cancel"; sleep 2
  check_eq "D23 取消之后没有多出源" "$(prefs_cat | prefs_get custom_sub_sources)" "$n0"
  SCENARIO_DONE=1
}

d24() {  # 源列表的行（批 W8）：内置源不再常驻描述与项目地址，地址收进「⋮」菜单的「Project page」；自定义源照旧显示自己的说明
  local anip="Android Notification Icon Project (ANIP, formerly AndroidNotifyIconAdapt)"
  open_settings || { check "D24 打开设置页" false; return; }
  shot d24-01-notif-section
  check "D24 内置通知图标源的行下没有描述文字" not ui_text '.*BetterAndroid community.*'
  check "D24 内置通知图标源的行上没有项目地址" not ui_text '.*github\.com/BetterAndroid.*'
  tap_row_button "$anip" "More options" || { check "D24 打开内置源的菜单" false; return; }
  sleep 2; shot_dialog d24-02-builtin-menu || true
  check "D24 内置源的菜单里有「Project page」" node_xy "Project page"
  # 批 4（OI26-12）：内置源的菜单项叫「View & copy」，不再是「Edit source」（界面树里 & 写作 &amp;，find.py 按原样比）
  check "D24 内置源的菜单里是「View & copy」" node_xy "View &amp; copy"
  check "D24 内置源的菜单里没有「Edit source」" no_node "Edit source"
  as input keyevent KEYCODE_BACK; sleep 2     # 收起菜单；不去打开浏览器
  goto_picp >/dev/null || { check "D24 进入应用图标源分区" false; return; }
  check "D24 内置应用图标源的行上没有项目地址" not ui_text '.*github\.com/pzcn.*'
  tap_row_button "Perfect Icons Completion Project (PICP)" "More options"; sleep 2; dump   # 菜单是点了之后才有的：重新采界面树
  check "D24 内置应用图标源的菜单里也有「Project page」" node_xy "Project page"
  as input keyevent KEYCODE_BACK; sleep 2
  # 自定义源：说明与说明里的链接照旧显示在行下
  python "$DIR/mkprefs.py" "$OUT/backup/optcon_prefs.xml" "$OUT/p-d24.xml" \
    'custom_sub_sources=[{"id":"custom_row","name":"SuiteRow","url":"https://example.com/row.zip","description":"Suite row description\nhttps://example.com/row-home","format":"PICP_ZIPBALL"}]' \
    active_picp_source- custom_sources_formats_migrated=1 >/dev/null
  prefs_inject "$OUT/p-d24.xml"
  goto_picp >/dev/null || { check "D24 再次进入应用图标源分区" false; return; }
  scroll_to_node "https://example.com/row-home" || { check "D24 自定义源说明里的链接在页面上" false; shot d24-03-custom-row; prefs_inject "$OUT/backup/optcon_prefs.xml"; return; }
  dump
  check "D24 自定义源的行下仍显示它的说明" node_xy "Suite row description"
  check "D24 自定义源说明里的链接仍显示" node_xy "https://example.com/row-home"
  shot d24-03-custom-row
  tap_row_button "SuiteRow" "More options"; sleep 2; dump
  check "D24 自定义源的菜单里是「Edit source」" node_xy "Edit source"
  check "D24 自定义源的菜单里没有「Project page」" no_node "Project page"
  as input keyevent KEYCODE_BACK; sleep 2
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  SCENARIO_DONE=1
}

# ═══════════════ 视觉审查修复批（2026-12-12）═══════════════
# 外框的查找走 nodebox.py：正则、还原转义、取得到文字所在的可点控件（lib.sh 的 find.py 只按原样比对文字、只给中心点）
node_box() { python "$DIR/nodebox.py" box "$OUT/_ui.xml" "$@" 2>/dev/null; }          # node_box 正则 [第几个] [click] → "左 上 右 下"
has_text() { python "$DIR/nodebox.py" box "$OUT/_ui.xml" "$1" >/dev/null 2>&1; }     # 有文字整体匹配正则的节点 → 退出 0
box_min() {  # box_min "左 上 右 下" 最小边长px：宽、高都不小于它 → 退出 0。取不到外框时是空串，照样判不过
  python -c "import sys; l, t, r, b = [int(v) for v in sys.argv[1].split()]; m = int(sys.argv[2]); sys.exit(0 if r - l >= m and b - t >= m else 1)" "$1" "$2"
}
box_below() {  # box_below "左 上 右 下" 横线：这个外框整个在这条线之下 → 退出 0
  python -c "import sys; l, t, r, b = [int(v) for v in sys.argv[1].split()]; sys.exit(0 if t > int(sys.argv[2]) else 1)" "$1" "$2"
}
box_inside() {  # box_inside "左 上 右 下" "宽 高"：这个外框在屏幕之内 → 退出 0
  python -c "import sys; l, t, r, b, w, h = [int(v) for v in sys.argv[1].split() + sys.argv[2].split()]; sys.exit(0 if l >= 0 and t >= 0 and r <= w and b <= h else 1)" "$1" "$2"
}
screen_wh() { as wm size | tr -d '\r' | awk '{w=$NF; sub("x"," ",w); print w}' | tail -1; }   # 生效的宽高：有 Override 时是 Override 那一行
pill_contrast() { python "$DIR/contrast.py" "$@"; }   # 标签文字与底色的对比度：最低值低于下限退出 1（取样法见 contrast.py）
suite_version() { sed -n 's/^val MODULE_VERSION_NAME = "\(.*\)"$/\1/p' "$ROOT/app/build.gradle.kts" | tr -d '\r'; }   # 被测源码的版本号
badge_short() {  # 阶段短标签，与 AppListScreen.kt 的 shortBadgeText 是同一条规则：预发布 → 阶段名（rc → RC，其余首字母大写）；正式版 → 「v主.次」
  case "$1" in
    *-alpha) echo Alpha;; *-beta) echo Beta;; *-rc) echo RC;;
    *) echo "v${1%%.*}.$(echo "${1#*.}" | cut -d. -f1)";;
  esac
}
badge_text() {  # 顶栏字标右侧、同一行的版本徽章的文字（徽章带着读屏描述「v版本号」，按它找）；这一行没有徽章 → 空串
  local v; v=$(suite_version)
  python "$DIR/nodebox.py" beside "$OUT/_ui.xml" "OptIcon" "v$v" 2>/dev/null
}
badge_ok() {  # badge_ok full|short：徽章的文字必须是完整的版本号（full）或阶段短标签（short）→ 退出 0。
              # 这台设备上默认字体放得下完整版本、2.0 倍字体放得下短标签——各钉一个期望值，按宽度选错了就不过；「不显示」只发生在
              # 更窄的屏上，这里不算过。界面树里的文字是截断之前的那一句：这条断言核对了「按宽度选了哪一种」，截没截要看截图
  local b; b=$(badge_text)
  if [ "$1" = short ]; then [ "$b" = "$(badge_short "$(suite_version)")" ]; else [ -n "$b" ] && [ "$b" = "v$(suite_version)" ]; fi
}
d25_home_buttons() {  # d25_home_buttons 标签 最小边长px：顶栏的「刷新」「设置」各查一条
  local btn
  for btn in Refresh Settings; do
    note "D25 $1：「$btn」的外框" "$(node_box "$btn" 0 click)"
    check "D25 $1：「$btn」不小于 48dp" box_min "$(node_box "$btn" 0 click)" "$2"
  done
}
d25_legends() { has_text 'Monochrome silhouette \(white\)' && has_text 'Semi-transparent edge'; }   # 预览卡下面的两条图例
d25_source_ok() {  # 开关下面那一句来源：启用之后读得到，既不是「Source: Disabled」也不是「Source: Checking…」
  local t; t=$(ui_text 'Source: .*')
  [ -n "$t" ] && ! grep_has "$t" 'Source: Disabled' && ! grep_has "$t" 'Source: Checking'
}
d25_preview() {  # d25_preview 标签：预览卡上的模式切换与图例（启用之后的详情页）
  local box
  box=$(node_box 'Dark status bar|Light status bar' 0 click)
  note "D25 $1：模式切换的外框" "${box:-（没有）}"
  check "D25 $1：模式切换不小于 48dp" box_min "$box" "$D25_MIN"
  check "D25 $1：模式切换整行在屏幕之内" box_inside "$box" "$(screen_wh)"
  check "D25 $1：两条图例都是完整的文字" d25_legends
}
d25_two_x() {  # 2.0 倍字体。中途返回也没关系：字体由调用方还原
  app_launch || { check "D25 2.0 倍字体下冷启动应用" false; return; }
  dump
  check "D25 2.0 倍字体下顶栏的徽章是阶段短标签" badge_ok short
  note "D25 2.0 倍字体下顶栏徽章的文字" "$(badge_text)"
  d25_home_buttons "2.0 倍字体下" "$D25_MIN"
  shot d25-04-home-2x
  open_detail "$W_APP" || { check "D25 2.0 倍字体下打开 ${W_APP} 的详情页" false; return; }
  detail_switch on; dump
  d25_preview "2.0 倍字体下"
  shot d25-05-detail-2x
  note "D25 视觉判读（需要原生视觉模型）" "d25-04-home-2x.png：顶栏是「OptIcon」加阶段短标签，徽章没有被截断，刷新与设置两个图标完整；d25-05-detail-2x.png：预览卡的标题与模式切换上下排列时，图标在标签右侧、两条图例各占一行或一行两条、都没有被截断；d25-01-home.png：应用名仍是卡片上第一眼看到的内容，「Adaptive」标签不抢眼"
  leave_discard
}

# ── d25 的前置（2027-01-01）：给规则库临时放一条样本应用的规则 ──
# 样本应用（AdHammer）不在任何一份真实规则库里——本机固定样本（d17 同步进来的）与当前上游（cc8c083，2027-01-01 查过）都没有，
# 规则库来源的预览卡就没有图。旧卡片在没有图时照样画两条图例，「两条图例完整」那条断言从 2026-12-12 起一直是空过的；
# 批 3 起没有图的卡片写一句原因、不画图例，断言就不成立。所以 d25 自己造条件（做法同 tests/batch3-20270101/b3_p1.sh）：
# meta.json 多一项 + 一张 PNG（属主与标签照库目录里的文件），场景收尾时还原——中途返回也还原。
D25_HAD_PNG=0
d25_seed_sample() {
  su_ "cat $RULES/meta.json" 2>/dev/null | tr -d '\r' > "$OUT/d25-meta-orig.json"
  [ -s "$OUT/d25-meta-orig.json" ] || { check "D25 前置：读得到规则库的 meta.json" false; return 1; }
  check "D25 前置：读得到规则库的 meta.json" true
  python - "$OUT/d25-meta-orig.json" "$OUT/d25-meta-test.json" "$W_APP_PKG" "$W_APP" <<'PY'
import io, json, sys
src, dst, pkg, name = sys.argv[1:5]
data = json.load(io.open(src, encoding="utf-8"))
apps = data.get("apps", [])
if not any(a.get("packageName") == pkg for a in apps):
    apps.append({"packageName": pkg, "appName": name, "contributorName": "", "isEnabled": True})
data["apps"] = apps
io.open(dst, "w", encoding="utf-8").write(json.dumps(data, ensure_ascii=False))
PY
  python - "$OUT/d25-rule.png" <<'PY'
import sys
from PIL import Image
img = Image.new("RGBA", (48, 48), (40, 90, 200, 255))
for x in range(6, 42):
    img.putpixel((x, 24), (255, 255, 255, 255)); img.putpixel((24, x), (255, 255, 255, 255))
img.save(sys.argv[1])
PY
  { push "$OUT/d25-meta-test.json" /data/local/tmp/d25-meta-test.json && push "$OUT/d25-rule.png" /data/local/tmp/d25-rule.png; } \
    || { check "D25 前置：假规则的两个文件推进设备" false; return 1; }
  su_ "cat /data/local/tmp/d25-meta-test.json > $RULES/meta.json" || return 1
  D25_HAD_PNG=0; su_ "test -e $RULES/$W_APP_PKG.png" && D25_HAD_PNG=1 && su_ "mv $RULES/$W_APP_PKG.png $RULES/$W_APP_PKG.png.d25"
  local ct; ct=$(label_of "$RULES")
  su_ "cp /data/local/tmp/d25-rule.png $RULES/$W_APP_PKG.png && chown \$(stat -c %u:%g $RULES) $RULES/$W_APP_PKG.png && chcon $ct $RULES/$W_APP_PKG.png" \
    || { check "D25 前置：假规则放进规则库" false; return 1; }
  check "D25 前置：假规则放进规则库（原来有图：$D25_HAD_PNG）" true
}
d25_unseed_sample() {  # 还原假规则。中途返回也要走到这里；两次调用是无害的（第二次什么都不剩）
  if [ -s "$OUT/d25-meta-orig.json" ]; then
    push "$OUT/d25-meta-orig.json" /data/local/tmp/d25-meta-orig.json && su_ "cat /data/local/tmp/d25-meta-orig.json > $RULES/meta.json"
    check_eq "D25 收尾：meta.json 与原来逐字节一致" "$(su_ "cat $RULES/meta.json" | tr -d '\r' | sha256sum | cut -c1-64)" "$(tr -d '\r' < "$OUT/d25-meta-orig.json" | sha256sum | cut -c1-64)"
  fi
  if [ "$D25_HAD_PNG" = 1 ]; then su_ "mv -f $RULES/$W_APP_PKG.png.d25 $RULES/$W_APP_PKG.png"; else su_ "rm -f $RULES/$W_APP_PKG.png"; fi
  su_ "rm -f /data/local/tmp/d25-meta-test.json /data/local/tmp/d25-meta-orig.json /data/local/tmp/d25-rule.png"
  check "D25 收尾：假规则已撤掉" d25_seed_gone
}
d25_seed_gone() {
  if [ "$D25_HAD_PNG" = 1 ]; then not su_ "test -e $RULES/$W_APP_PKG.png.d25"; else not su_ "test -e $RULES/$W_APP_PKG.png"; fi &&
  not su_ "test -e /data/local/tmp/d25-rule.png -o -e /data/local/tmp/d25-meta-test.json"
}

d25() {  # 视觉审查修复批（2026-12-12）：开关留在原位、来源行说的与开关一致；模式切换与顶栏按钮不小于 48dp；两条图例完整；
         # 「Adaptive」标签的对比度；顶栏徽章不被截断。默认字体一遍，深色主题下再看一次对比度，最后 2.0 倍字体一遍
  prefs_inject "$OUT/backup/optcon_prefs.xml"
  # 规则库在进程启动时载入：先停掉应用，放好假规则再冷启动（见上面「d25 的前置」）；收尾先停应用再撤——不留带着假规则的进程
  app_stop
  d25_seed_sample || { d25_unseed_sample; return; }
  d25_body
  app_stop
  d25_unseed_sample
}
d25_body() {
  local b0 b b1 lab lab2 night0
  D25_MIN=$(python -c "print(round(48 * $DENSITY))")
  app_launch || { check "D25 冷启动应用" false; return; }
  dump
  check "D25 顶栏的徽章是完整的版本号" badge_ok full
  note "D25 顶栏徽章的文字" "$(badge_text)"
  d25_home_buttons "默认字体下" "$D25_MIN"
  shot d25-01-home
  check "D25 浅色主题下「Adaptive」标签的对比度不低于 4.5∶1" pill_contrast "$OUT/d25-01-home.png" "$OUT/d25-01-home.xml" "Adaptive" 4.5
  night0=$(as cmd uimode night | tr -d '\r' | awk '{print $NF}')
  as cmd uimode night yes; sleep 2
  shot d25-02-home-dark
  check "D25 深色主题下「Adaptive」标签的对比度不低于 4.5∶1" pill_contrast "$OUT/d25-02-home-dark.png" "$OUT/d25-02-home-dark.xml" "Adaptive" 4.5
  as cmd uimode night "${night0:-no}"; sleep 2
  check_eq "D25 收尾：深色模式回到开始前的值" "$(as cmd uimode night | tr -d '\r' | awk '{print $NF}')" "${night0:-no}"
  open_detail "$W_APP" || { check "D25 打开 ${W_APP} 的详情页" false; return; }
  dump; b0=$(node_box "Enable custom notification icon" 0 click)
  note "D25 开关行的外框（未启用）" "${b0:-（没有）}"
  check_eq "D25 未启用时来源行是「Source: Disabled」" "$(ui_text 'Source: .*')" "Source: Disabled"
  detail_switch on; dump; shot d25-06-detail-on
  b1=$(node_box "Enable custom notification icon" 0 click)
  note "D25 开关行的外框（启用之后）" "${b1:-（没有）}"
  check_eq "D25 启用之后开关行的外框不变（开关留在原位）" "$b1" "$b0"
  read -r _ _ _ b <<< "$b0"
  check "D25 预览卡在开关行下方" box_below "$(node_box 'Status Bar Preview')" "$b"
  d25_preview "默认字体下"
  check "D25 启用之后来源行不是「未启用」、也不是「正在检测」" d25_source_ok
  lab=$(ui_text 'Dark status bar|Light status bar')
  check "D25 读得到预览的模式标签" test -n "$lab"
  [ -n "$lab" ] && { tap_node "$lab"; sleep 1.5; dump; }        # 空字符串拿去查找会匹配到没有文字的节点、点到别处
  lab2=$(ui_text 'Dark status bar|Light status bar')
  check "D25 点一下模式切换，标签换成另一档" python -c "import sys; a, b = sys.argv[1:3]; sys.exit(0 if a and b and a != b else 1)" "$lab" "$lab2"
  shot d25-07-detail-light
  [ -n "$lab2" ] && { tap_node "$lab2"; sleep 1.5; dump; }
  check_eq "D25 再点一下模式切换，标签换回来" "$(ui_text 'Dark status bar|Light status bar')" "$lab"
  detail_switch off; dump
  check_eq "D25 停用之后来源行是「Source: Disabled」" "$(ui_text 'Source: .*')" "Source: Disabled"
  check_eq "D25 停用之后开关行的外框不变" "$(node_box "Enable custom notification icon" 0 click)" "$b0"
  leave_discard
  as settings put system font_scale 2.0; sleep 2
  d25_two_x
  as settings put system font_scale "${FONT0:-1.0}"; sleep 2
  check_eq "D25 收尾：字体缩放回到开始前的值" "$(as settings get system font_scale | tr -d '\r')" "${FONT0:-1.0}"
  SCENARIO_DONE=1
}

source "$DIR/editor.sh"
source "$DIR/picker.sh"

# ═══════════════ 备份 / 还原 / 报告 ═══════════════

setup() {
  require_avd
  adb -s "$S" logcat -c -b all
  anr_traces_snapshot   # 记下此刻 /data/anr 里有哪些 traces：报告末尾只看运行期间新出的
  # 宿主负载过高就不跑（见 lib.sh 的「宿主机负载」）：这时跑出来的失败和被测包无关
  local h r; h=$(host_load); r="${h#*,}"
  note "环境：宿主机负载（开始时）" "CPU ${h%%,*}%，提交率 ${r%%,*}%，硬缺页 ${r#*,} 每秒"
  if [ "${SUITE_ALLOW_LOADED_HOST:-0}" != "1" ]; then
    check "宿主机空闲（没有游戏进程；CPU 连续三次采样都低于 60%）" not host_still_busy \
      || { log "$HOST_BUSY_WHY，不跑。等宿主空闲再试；确要跑设 SUITE_ALLOW_LOADED_HOST=1"; return 1; }
  fi
  check "被测包已安装" as pm path "$PKG"
  # hook 在不在，不能靠日志里翻「安装」那一行——系统界面进程启动几分钟后它就被刷掉了。
  # 每次都重启系统界面进程，让 hook 随**当前安装的包**重新加载（也保证了跑的是新装的那一版）。
  log "重启系统界面进程，让 hook 随当前安装的包重新加载"
  su_ "kill \$(pidof com.android.systemui)"
  local i; for i in $(seq 1 40); do hook_has "self-sync loop starting" && break; sleep 2; done
  check "hook 已注入系统界面" hook_has "self-sync loop starting"
  # 系统界面进程不在的这段时间里，框架把锁屏置为显示中，新进程起来之后才撤掉。宿主机忙的时候新进程
  # 起不来，锁屏就一直挂着、点击全被丢——确认它撤掉了再往下跑（见 lib.sh 的「设备状态」）
  check "重启系统界面之后设备恢复可交互（有窗口持有焦点、锁屏没有挂着）" device_ready 90 \
    || { device_diag "after-systemui-restart"; log "重启系统界面之后设备没有恢复可交互，终止"; return 1; }
  check "root 可用" test "$(su_ "id -u" | tr -d '\r')" = 0
  keep_awake_start   # 运行期间不让屏幕熄灭（见 lib.sh 的「保持亮屏」）：d6b 解锁后曾因锁屏状态的 10 秒超时熄屏、重新上锁
  app_stop
  prefs_pull "$OUT/backup/optcon_prefs.xml"
  check "已备份偏好文件" test -s "$OUT/backup/optcon_prefs.xml"
  DENSITY="${DENSITY:-$(python -c "print(round($(as wm density | tr -d '\r' | awk '{print $NF}') / 160.0, 4))")}"
  FONT0=$(as settings get system font_scale | tr -d '\r'); NIGHT0=$(as cmd uimode night | tr -d '\r' | awk '{print $NF}')
  ACCEL0=$(as settings get system accelerometer_rotation | tr -d '\r'); IME0=$(as settings get secure show_ime_with_hard_keyboard | tr -d '\r')
  COOLDOWN0=$(as settings get global notification_cooldown_enabled | tr -d '\r')
  NOTIF_GRANTED0=$(as dumpsys package "$PKG" | tr -d '\r' | grep -c "POST_NOTIFICATIONS: granted=true")
  PROXY0=$(as settings get global http_proxy | tr -d '\r')   # 本机源直连 / d13 都会临时去掉代理（d13 还会把它改写成当时的值）
  PROXY_ORIGIN0="$PROXY0"   # 开跑前的原值，场景不碰它；还原时按它写回
  # 上游流量改走 adb 反向转发的隧道（见 lib.sh 的「上游流量的隧道」）：代理的端口取模拟器原来那个全局代理的端口。
  # 设不上或探测不通就沿用原来的全局代理（记一笔，不判失败）——那是 2027-01-02 之前的跑法，虚拟路由跑一阵后可能吞新连接。
  if [ "${SUITE_PROXY_TUNNEL:-1}" = "1" ] && [[ "$PROXY0" = *:* ]] && [ "$PROXY0" != ":0" ]; then
    PROXY_TUNNEL_PORT="${PROXY0##*:}"
    if ensure_reverse && as settings put global http_proxy "127.0.0.1:$PROXY_TUNNEL_PORT" && sleep 3 && tunnel_ok; then
      check "上游流量改走 adb 反向转发的隧道（127.0.0.1:$PROXY_TUNNEL_PORT → 宿主机的同一个端口；原来是 $PROXY0）" true
    else
      PROXY_TUNNEL_PORT=""
      as settings put global http_proxy "$PROXY0"; sleep 3
      note "上游流量没走成隧道，沿用模拟器的全局代理" "$PROXY0——虚拟路由跑一阵后可能吞新连接，见 README"
    fi
  fi
  as test -f "$SHARED/$D5_PLAIN.opticon" && HAD_MIRROR_PLAIN=1
  as test -f "$SHARED/$D5_CUSTOM.opticon" && HAD_MIRROR_CUSTOM=1
  MASTER0=$(shared_flag master_switch.opticon)
  PICP_HASH0=$(picp_hash)
  adb -s "$S" logcat -c -b all   # 从干净的状态开始记（崩溃总闸只看本次运行期间）
  note "环境：被测包" "$(as dumpsys package "$PKG" | tr -d '\r' | grep -m1 -E 'versionName' | tr -s ' ' | sed 's/^ //') / $(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null)"
  note "环境：设备" "$AVD_NAME（$S）Android $(as getprop ro.build.version.release | tr -d '\r') / API $(as getprop ro.build.version.sdk | tr -d '\r')，密度 $DENSITY px/dp"
  if [ -n "$PROXY_TUNNEL_PORT" ]; then
    note "环境：测试源与上游" "http://127.0.0.1:$PORT/（用到本机源的场景走 adb 反向转发、临时去掉全局代理）；其余经 adb 反向转发的隧道 127.0.0.1:$PROXY_TUNNEL_PORT 走宿主机的代理（模拟器原来的全局代理是 $PROXY0）"
  else
    note "环境：测试源" "http://127.0.0.1:$PORT/（用到本机源的场景走 adb 反向转发、临时去掉全局代理；其余经模拟器的全局代理 $PROXY0）"
  fi
  if [ -n "$PICP_HASH0" ]; then
    su_ "cd $P/files && tar -cf /data/local/tmp/opticon-suite-picp.tar picp"
    check "已备份图标库（内容哈希 $PICP_HASH0）" as test -s /data/local/tmp/opticon-suite-picp.tar
    note "图标库目录清单（开始前）" "$(picp_ls | tr '\n' ';')"
  fi
  as settings put global notification_cooldown_enabled false
  as pm grant "$PKG" android.permission.POST_NOTIFICATIONS
  python "$DIR/serve.py" "$PORT" 2>"$OUT/server.log" & SERVER_PID=$!
  # 起服务后轮询到它能应答为止（要先离线生成测试样本，几秒钟）；探不到就停，不让后面的场景白跑
  local i up=1
  for i in $(seq 1 40); do
    sleep 1
    [ "$(curl --noproxy '*' -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/plain.txt" 2>/dev/null)" = "200" ] && { up=0; break; }
  done
  check "本机测试源已启动（$i 秒后能应答）" test "$up" = 0
  echo good > "$DIR/payloads/mode.txt"   # 规则库清单的哈希模式：每轮从「正确」开始（d12 会临时改成 badsha）
  [ "$(fails)" -eq 0 ]
}

restore() {
  log "开始还原设备…"
  app_stop
  local_net_off
  picker_restore_display || RESTORE_FAILED=1
  w_restore_packs   # d20 卸掉的多余图标包装回去（没卸过就不做）
  if [ -s "$OUT/backup/optcon_prefs.xml" ]; then
    prefs_inject "$OUT/backup/optcon_prefs.xml" || { check "还原：偏好文件" false; RESTORE_FAILED=1; }
    check_eq "还原：偏好文件与备份逐字节一致" "$(prefs_cat | sha256sum | cut -c1-64)" "$(tr -d '\r' < "$OUT/backup/optcon_prefs.xml" | sha256sum | cut -c1-64)" || RESTORE_FAILED=1
  fi
  [ -n "$FONT0" ] && as settings put system font_scale "$FONT0"
  [ -n "$NIGHT0" ] && as cmd uimode night "$NIGHT0"
  [ -n "$ACCEL0" ] && as settings put system accelerometer_rotation "$ACCEL0"
  [ -n "$IME0" ] && { [ "$IME0" = "null" ] && as settings delete secure show_ime_with_hard_keyboard || as settings put secure show_ime_with_hard_keyboard "$IME0"; }
  [ -n "$COOLDOWN0" ] && as settings put global notification_cooldown_enabled "$COOLDOWN0"
  [ "$NOTIF_GRANTED0" = "0" ] && as pm revoke "$PKG" android.permission.POST_NOTIFICATIONS
  # 开跑前的全局代理（PROXY_ORIGIN0）：准备阶段可能把它指到了隧道上，d13 / 本机源直连也临时改过——没改回来就改回来
  if [ -n "${PROXY_ORIGIN0:-}" ]; then
    [ "$(as settings get global http_proxy | tr -d '\r')" = "$PROXY_ORIGIN0" ] || as settings put global http_proxy "$PROXY_ORIGIN0"
    check_eq "还原：模拟器的全局代理" "$(as settings get global http_proxy | tr -d '\r')" "$PROXY_ORIGIN0" || RESTORE_FAILED=1
  fi
  adb -s "$S" reverse --remove "tcp:$PORT" >/dev/null 2>&1   # 本机源直连用的反向转发，用完撤掉
  if [ -n "${PROXY_TUNNEL_PORT:-}" ]; then adb -s "$S" reverse --remove "tcp:$PROXY_TUNNEL_PORT" >/dev/null 2>&1; fi   # 上游隧道的也是
  echo good > "$DIR/payloads/mode.txt"
  clear_notifications
  if as test -d "$SHARED.removed"; then    # d9 中途失败时的兜底：目录被移走了就放回去
    su_ "mv $SHARED.removed $SHARED" && check "还原：共享目录已放回" as test -d "$SHARED"
  fi
  if [ "$PIN_SET" = "1" ]; then
    as locksettings clear --old 1234 >/dev/null
    check "还原：锁屏密码已清除" pin_cleared
  fi
  if [ -n "$PICP_HASH0" ] && [ "$(picp_hash)" != "$PICP_HASH0" ]; then
    local ct; ct=$(label_of "$P/files")
    su_ "cd $P/files && rm -rf picp && tar -xf /data/local/tmp/opticon-suite-picp.tar && chcon -R $ct picp"
    check_eq "还原：图标库内容哈希与备份一致" "$(picp_hash)" "$PICP_HASH0" || RESTORE_FAILED=1
  fi
  # 测试造出来的共享目录镜像：经媒体库删除（应用自己走的就是这条路），只删套件创建的
  local pkg n
  for pkg in "$D5_PLAIN" "$D5_CUSTOM"; do
    if [ "$pkg" = "$D5_PLAIN" ] && [ "$HAD_MIRROR_PLAIN" = "1" ]; then continue; fi
    if [ "$pkg" = "$D5_CUSTOM" ] && [ "$HAD_MIRROR_CUSTOM" = "1" ]; then continue; fi
    if as test -f "$SHARED/$pkg.opticon"; then
      n=$(as content delete --uri content://media/external/downloads --where "\"_display_name='$pkg.opticon'\"" 2>&1 | tr -d '\r' | tr '\n' ' ')
      note "还原：删除测试镜像 $pkg" "$n"
      check "还原：测试镜像 $pkg 已清除" not as test -f "$SHARED/$pkg.opticon"
    fi
  done
  su_ "rm -f $HOOK_CACHE/$D5_PLAIN.png $HOOK_CACHE/$D5_CUSTOM.png"   # 以防场景中途失败
  su_ "rmdir /data/user/0/com.android.systemui/cache/opticon_hook_icons 2>/dev/null"   # 早期版本误建在普通存储下的空目录
  su_ "rm -f $P/files/fankes_cache/$D5_PLAIN.png $P/files/fankes_cache/$D5_CUSTOM.png /data/local/tmp/opticon-prefs.xml /data/local/tmp/suite-src.png /data/local/tmp/opticon-suite-picp.tar $P/files/baked/suite-src.png $P/files/baked/suite-plant.png $P/files/baked/$D5_PLAIN.png $P/files/baked/$D5_CUSTOM.png"
  w_cleanup   # 批 W 的场景中途失败时留下的烘焙产物、镜像与临时文件
  su_ "rm -f $P/files/icon_rules.json"   # d17 放的旧版规则文件（场景收尾没走到时）
  check "还原：临时文件已清除" not su_ "test -e /data/local/tmp/opticon-prefs.xml -o -e /data/local/tmp/suite-src.png -o -e /data/local/tmp/opticon-suite-picp.tar -o -e $P/files/baked/suite-plant.png"
  # d14 动过总开关：它不在偏好文件里，备份还原不了。不一样就按开始前的值把共享文件写回去，再核对
  # （d14 中途失败时开关可能停在关：只核对不还原，后面的场景和下一轮都会带着一个关着的总开关）
  if [ -n "${MASTER0:-}" ] && [ "$(shared_flag master_switch.opticon)" != "$MASTER0" ]; then
    note "还原：总开关与开始前不同（$(shared_flag master_switch.opticon)），按开始前的值写回" "$MASTER0"
    su_ "printf '%s' '$MASTER0' > $SHARED/master_switch.opticon"
  fi
  if [ -n "${MASTER0:-}" ]; then
    check_eq "还原：总开关与开始前一致" "$(shared_flag master_switch.opticon)" "$MASTER0" || RESTORE_FAILED=1
  fi
  [ -n "$SERVER_PID" ] && kill "$SERVER_PID" 2>/dev/null
  keep_awake_stop
  report
  CLEANED=1
}
# 正常结束走 finish（还原并定退出码）；准备阶段过后才装 EXIT 兜底（准备阶段还没动过设备）
on_exit() { [ "${CLEANED:-0}" = "1" ] || restore; }
finish() { restore; [ "$(fails)" -eq 0 ] && [ "$RESTORE_FAILED" = "0" ]; }

report() {
  # 崩溃总闸：任何场景里被测应用或系统界面崩过，整份报告都不算通过——Java 崩溃和原生崩溃都算，按包归属、分类
  # （进程刚起时 ART 插件线程的系统级崩溃记备注、不判红；见 lib.sh 的「崩溃的分类」）
  crash_gate "被测应用" "$PKG" app
  crash_gate "系统界面" com.android.systemui systemui
  # ANR 总闸：运行期间被测应用被系统判过「没有响应」的，把 traces 拉下来分类——栈里有应用代码的（或分不了类的）
  # 才判红；只在模拟器的渲染层里卡住的记成环境卡顿，写进备注（见 lib.sh 的「ANR 的分类」）
  anr_pull_traces
  if anr_of "$PKG"; then
    note "运行期间被测应用的 ANR（events）" "$(grep -- ",$PKG," "$OUT/anrs.log" 2>/dev/null | tail -n 3 | cut -c1-230 | tr '
' ';')"
    if anr_verdict_app; then
      note "ANR traces 的分类" "$(head -n 20 "$OUT/anr-class.txt" 2>/dev/null | tr '	' ' ' | tr '
' ';' | cut -c1-500)"
      check "全程被测应用没有由自身代码造成的 ANR" false
    else
      note "ANR traces 的分类" "$(head -n 20 "$OUT/anr-class.txt" 2>/dev/null | tr '	' ' ' | tr '
' ';' | cut -c1-500)"
      check "全程被测应用没有由自身代码造成的 ANR（渲染层的环境卡顿不算，见备注）" true
    fi
  else
    check "全程被测应用没有 ANR（没有被系统判「没有响应」）" true
  fi
  [ "$LAUNCH_RESTARTS" = "0" ] || note "应用首页 30 秒内没就绪、重启了一次应用的次数" "$LAUNCH_RESTARTS（模拟器的渲染管线卡住；见上面的备注）"
  check "全程系统界面没有 ANR" not anr_of com.android.systemui
  local f="$OUT/REPORT.md" pass fail
  pass=$(grep -c '^PASS' "$RESULTS"); fail=$(grep -c '^FAIL' "$RESULTS")
  {
    echo "# 设备验证报告 $(date +%F\ %T)"
    echo
    echo "通过 $pass 项，失败 $fail 项。"
    echo
    echo "| 结果 | 检查点 |"; echo "|---|---|"
    awk -F'\t' '$1!="NOTE" { printf "| %s | %s %s |\n", ($1=="PASS"?"✅":"❌"), $2, ($3!=""?$3:"") }' "$RESULTS"
    echo
    echo "## 原始证据"
    echo
    awk -F'\t' '$1=="NOTE" { printf "- %s：`%s`\n", $2, $3 }' "$RESULTS"
    echo
    echo "截图、界面树与各阶段日志（\`*.log\`）在本目录；审美判读见 d8-*，逐项结论以本表为准——没列出的场景没有在设备上验证。"
  } > "$f"
  log "报告：$f（通过 $pass，失败 $fail）"
  [ "$fail" -eq 0 ] && [ "$RESTORE_FAILED" = "0" ]
}

want() {  # 场景是否要跑
  local s="$1"
  case ",$SKIP," in *",$s,"*) return 1;; esac
  [ -z "$ONLY" ] || case ",$ONLY," in *",$s,"*) return 0;; *) return 1;; esac
}

CLEANED=0
if ! setup; then log "准备阶段失败，终止"; trap on_exit EXIT; restore; exit 1; fi
trap on_exit EXIT
for s in d1 d2 d3 d4 d5 d6 d6b d7 d8 d9 d10 d10b d11 d12 d13 d14 d15 d16 d17 d18 d19 d20 d21 d22 d23 d24 d25 d26 d27 d28 d29 d30 d31; do
  want "$s" || continue
  if [ "$DEVICE_DEAD" = "1" ]; then log "设备已经不接收点击，$s 不跑了"; continue; fi
  h=$(host_load); r="${h#*,}"
  if [ "${SUITE_ALLOW_LOADED_HOST:-0}" != "1" ] && host_still_busy; then
    note "宿主机负载（$s 之前）" "$HOST_BUSY_WHY；CPU ${h%%,*}%，提交率 ${r%%,*}%，硬缺页 ${r#*,} 每秒"
    check "宿主机空闲（$s 之前：没有游戏进程，CPU 连续三次采样都低于 60%）" false
    log "$HOST_BUSY_WHY，终止。等宿主空闲再跑"
    break
  fi
  # 设备已经不接收点击时后面的场景跑了也白跑（场景里有的导航跑在子 shell 里，DEVICE_DEAD 传不回来，所以在这里再看一眼）
  if ! device_ready 15; then
    device_diag "before-$s"
    check "设备可交互（$s 之前：有窗口持有焦点、锁屏没有挂着）" false
    log "设备不接收点击，终止。看报告目录 diag-before-$s/ 里的现场"
    break
  fi
  ensure_reverse >/dev/null 2>&1 || true   # 设备重启会清掉反向转发（本机源的、上游隧道的）：每个场景之前补一次，补不上由用到它的场景自己报
  log "──── $s ────"
  require_avd
  SCENARIO_DONE=0
  "$s"
  local_net_off   # 场景之后一律退出「本机源直连」：中途返回的场景没走到收尾，下一个场景可能要用外网
  # 场景中途返回时，它后面的检查项会凭空消失——这里明确记一笔
  check "场景 $s 跑到了最后（没有中途返回）" test "$SCENARIO_DONE" = 1
done
finish
exit $?
