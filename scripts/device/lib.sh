#!/usr/bin/env bash
# 设备验证套件的公共函数。由 run_suite.sh source，不单独执行。
#
# 纪律：
#  - 只操作核身过的实例（AVD 名 + 机型都对了才动手），别的项目的实例不碰；
#  - 每个结论用 check 记录，报告里逐条可查；「看不到」不算「不存在」——判断不了的情况记失败；
#  - 视觉项只采集截图与几何数据，判读由具备视觉能力的模型或人来做；
#  - 设备路径一律经过 as()（带 MSYS_NO_PATHCONV，防止 Git Bash 把 /data/... 改写成本地路径）；
#    本地路径因此必须是相对路径或 C:/ 形式。

AVD_NAME="${AVD_NAME:-OptIcon_A16_root}"
AVD_MODEL="${AVD_MODEL:-sdk_gphone64_x86_64}"
PKG=io.github.deserthouse.opticon
P=/data/data/$PKG
SHARED=/sdcard/Download/OptIcon
# D5 用的两个包：规则库里有、上游没有（同步后都会被判为撤销）。一个没启用自定义，一个启用了。
D5_PLAIN=com.android.shell          # adb 能以它的身份发通知
D5_CUSTOM=io.suite.customized       # 不存在的包，只为造出「撤销 + 启用了自定义」的组合
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
command -v cygpath >/dev/null 2>&1 && DIR="$(cygpath -m "$DIR")"
OUT="${OUT:?run_suite.sh 负责设置 OUT（本次运行的输出目录）}"
S="${S:-}"
RESULTS="$OUT/results.tsv"
: > "$RESULTS"

log() { printf '%s %s\n' "$(date +%H:%M:%S)" "$*" >&2; }

# ── adb 服务隔离 ──
# 多个会话共用默认端口（5037）上的 adb 服务：别的会话重启它，这边的设备操作就会落空
# （2026-11-25 整跑时 d1 就这样失败过——点「添加」的那一下正赶上服务重启）。套件固定用自己的
# 服务端口；启动实例时必须带同一个环境变量，实例才会登记到这个服务上：
#   ANDROID_ADB_SERVER_PORT=5038 emulator -avd OptIcon_A16_root -no-snapshot -no-boot-anim
export ANDROID_ADB_SERVER_PORT="${ANDROID_ADB_SERVER_PORT:-5038}"

# ── 实例核身 ──
find_serial() {
  local s n
  for s in $(adb devices 2>/dev/null | awk '/emulator-/{print $1}'); do
    n=$(adb -s "$s" emu avd name 2>/dev/null | head -1 | tr -d '\r')
    [ "$n" = "$AVD_NAME" ] && { echo "$s"; return 0; }
  done
  return 1
}

require_avd() {
  [ -n "$S" ] || { S=$(find_serial) || { echo "在 adb 服务（端口 $ANDROID_ADB_SERVER_PORT）上找不到 $AVD_NAME。实例若登记在默认端口 5037 的服务上，套件看不到它：停掉实例，带 ANDROID_ADB_SERVER_PORT=$ANDROID_ADB_SERVER_PORT 重新启动。" >&2; exit 2; }; }
  local name model
  name=$(adb -s "$S" emu avd name 2>/dev/null | head -1 | tr -d '\r')
  model=$(adb -s "$S" shell getprop ro.product.model 2>/dev/null | tr -d '\r')
  [ "$name" = "$AVD_NAME" ] && [ "$model" = "$AVD_MODEL" ] || { echo "拒绝操作：$S 是 '$name / $model'，不是 $AVD_NAME" >&2; exit 2; }
}

a()  { adb -s "$S" "$@"; }
as() { MSYS_NO_PATHCONV=1 adb -s "$S" shell "$@"; }
# root：参数拼成一条命令交给 su -c。参数里不能有单引号。
su_() { MSYS_NO_PATHCONV=1 adb -s "$S" shell "su -c '$*'"; }
push() { MSYS_NO_PATHCONV=1 adb -s "$S" push "$1" "$2" >/dev/null 2>&1; }   # 以退出码判断成败，不往控制台刷进度
# 设备上某个文件或目录的安全标签（经 root：应用数据目录 shell 身份读不到）。
# root 建出来的文件不带应用数据目录的类别标记，应用读不到——造文件和还原之后都要按原目录的标签 chcon。
label_of() { su_ "ls -Zd $1" | tr -d '\r' | awk '{ for (i = 1; i <= NF; i++) if ($i ~ /_r:/) { print $i; exit } }'; }

# ── 检查点 ──
# check "描述" 条件命令...   条件命令退出码 0 = PASS；其余 = FAIL
# 条件命令的输出不进报告，诊断信息进 debug.log。check 自己在失败时也返回非零。
check() {
  local desc="$1"; shift
  if "$@" >/dev/null 2>>"$OUT/debug.log"; then
    printf 'PASS\t%s\n' "$desc" >> "$RESULTS"; log "PASS  $desc"
  else
    printf 'FAIL\t%s\n' "$desc" >> "$RESULTS"; log "FAIL  $desc"; return 1
  fi
}
check_eq() {  # check_eq "描述" 实际 期望
  if [ "$2" = "$3" ]; then printf 'PASS\t%s\n' "$1" >> "$RESULTS"; log "PASS  $1"
  else printf 'FAIL\t%s\t实际=%s\t期望=%s\n' "$1" "$2" "$3" >> "$RESULTS"; log "FAIL  $1  实际=$2 期望=$3"; return 1; fi
}
fails() { grep -c '^FAIL' "$RESULTS"; }
# note 标签 值：把原始证据（哈希、目录清单、环境信息）记进报告，结论之外留下可复核的东西
note() { printf 'NOTE\t%s\t%s\n' "$1" "$2" >> "$RESULTS"; }
not() { "$@"; [ $? -ne 0 ]; }
no_node() { not node_xy "$1"; }

# ── 本机测试源的网络路径（2026-11-30） ──
# 模拟器带着全局代理时，应用访问 127.0.0.1 的请求经代理（本机是 xray）落回宿主机。这条「模拟器网络 ↔ 代理」的路
# 在突发大块数据下会丢字节：1.8MB 的包在 1440 字节边界处少十来个，限速发送只是把发生率压低（整跑里还是少过 1 个字节），
# 应用如实报「下载失败」。代理的排除名单、PAC 脚本在这台镜像上都不生效（各试过一次，连接仍由 xray 发起）。
# 所以用到本机源的场景改走 adb reverse：模拟器的 127.0.0.1:$PORT 直接连到宿主机的测试源（adb 自己的通道，不经过
# 模拟器网络）；期间先去掉全局代理，否则请求仍会被送进代理。这些场景不需要外网；收尾时把代理写回原值。
LOCAL_NET_ON=0
LOCAL_PROXY0=""
# 上游流量的隧道（2027-01-02 起套件默认开）：模拟器的虚拟路由开机一段时间后不再为新建的 TCP 连接建宿主侧套接字
# （批 3、批 4 各两次实证，都是「还原到真实上游」先挂；宿主机上 curl 走同一个代理是通的，冷启即愈）。准备阶段把虚拟机里的
# 全局代理指到 127.0.0.1:$PROXY_TUNNEL_PORT，由 adb reverse 转到宿主机的同一个端口——adb 自己的通道不经过虚拟路由。
# 设备重启会清掉反向转发：每个场景之前、d6b 开机之后都补一次（ensure_reverse 两份转发一起管）。SUITE_PROXY_TUNNEL=0 关掉。
PROXY_TUNNEL_PORT=""
ensure_reverse() {   # 两份反向转发都在：本机源的 tcp:$PORT，以及上游隧道的 tcp:$PROXY_TUNNEL_PORT（启用时）
  adb -s "$S" reverse "tcp:$PORT" "tcp:$PORT" >/dev/null 2>&1 && adb -s "$S" reverse --list 2>/dev/null | tr -d '\r' | grep -q "tcp:$PORT" || return 1
  if [ -n "${PROXY_TUNNEL_PORT:-}" ]; then
    adb -s "$S" reverse "tcp:$PROXY_TUNNEL_PORT" "tcp:$PROXY_TUNNEL_PORT" >/dev/null 2>&1 && adb -s "$S" reverse --list 2>/dev/null | tr -d '\r' | grep -q "tcp:$PROXY_TUNNEL_PORT" || return 1
  fi
  return 0
}
tunnel_ok() {       # 从虚拟机里经隧道向宿主机的代理发一个 CONNECT，要回 200（toybox 的 nc 读要靠 -W，标准输入还得撑住几秒）
  local r
  r=$(as "(printf 'CONNECT github.com:443 HTTP/1.1\r\nHost: github.com:443\r\n\r\n'; sleep 3) | nc -W 3 127.0.0.1 $PROXY_TUNNEL_PORT 2>/dev/null | head -c 40" 2>/dev/null | tr -d '\r')
  case "$r" in *"200 Connection established"*) return 0;; esac
  log "隧道的探测没有应答：『$r』"
  return 1
}
local_net_on() {   # 进入「本机源直连」：反向转发 + 去掉全局代理（原值记在 LOCAL_PROXY0）。已经在里面就什么都不做
  [ "$LOCAL_NET_ON" = "1" ] && return 0
  ensure_reverse || { log "adb reverse 没设上（tcp:$PORT）"; return 1; }
  LOCAL_PROXY0=$(as settings get global http_proxy | tr -d '\r')
  [ -n "$LOCAL_PROXY0" ] && [ "$LOCAL_PROXY0" != "null" ] || LOCAL_PROXY0=":0"   # 没设过代理时读出来是 null；:0 = 没有代理
  as settings put global http_proxy :0; sleep 3
  LOCAL_NET_ON=1   # 代理从这一刻起被改过：下面核对不过也算进去了，退出时照样写回
  [ "$(as settings get global http_proxy | tr -d '\r')" = ":0" ] || { log "全局代理没去掉"; return 1; }
}
local_net_off() {  # 退出「本机源直连」：代理写回原值并核对。没进去过就什么都不做
  [ "$LOCAL_NET_ON" = "1" ] || return 0
  as settings put global http_proxy "$LOCAL_PROXY0"; sleep 3
  LOCAL_NET_ON=0
  [ "$(as settings get global http_proxy | tr -d '\r')" = "$LOCAL_PROXY0" ] || log "全局代理没有写回原值（应为 $LOCAL_PROXY0）"
}

# ── 宿主机负载 ──
# 2026-11-25：宿主机在跑游戏时（CPU 85%）跑套件，虚拟机里的系统界面进程重启后起不来，整轮的失败全是环境造成的。
# 宿主机持续忙就不跑；确要在这种时候跑，设 SUITE_ALLOW_LOADED_HOST=1。
# 只按 CPU 判定——可用内存说明不了问题：游戏占着 34GB 私有内存的那晚可用内存还有 4.6GB，反而比平时
# 一台虚拟机加构建守护进程跑着的时候（约 3.5GB）多（2026-11-27 实测，那次内存判据把自己的整跑拦下了）。
# 提交率与硬缺页只为留记录，没有在故障现场标定过，不参与判定。
host_load() {  # 输出 "CPU%,提交率%,硬缺页每秒"；读不到时输出空
  powershell -NoProfile -Command "\$m=Get-CimInstance Win32_PerfFormattedData_PerfOS_Memory; \$c=(Get-CimInstance Win32_Processor | Measure-Object -Property LoadPercentage -Average).Average; '{0},{1},{2}' -f \$c, \$m.PercentCommittedBytesInUse, \$m.PagesPersec" 2>/dev/null | tr -d '\r'
}
host_loaded() {  # host_load 的输出 → CPU ≥ 60% 时退出码 0；读不到时不拦
  [[ "$1" =~ ^[0-9]+, ]] || return 1
  [ "${1%%,*}" -ge "${HOST_CPU_MAX:-60}" ]
}
# 游戏按进程名判，不看 CPU——加载、读条、暂停的间隙 CPU 会掉下来。
# 2026-11-30 凌晨：Company of Heroes 3 占着六七个核、总 CPU 30%~50%，这道只看 CPU 的闸没拦住，
# 整跑是在游戏运行期间跑的（虚拟机被抢，结果的可信度打折，也拖累游戏）。
# Steam 覆盖层挂着的目标进程也算：新出的游戏不用等这里更新名单。
GAME_NAMES="${GAME_NAMES:-EscapeFromTarkov|BattleNations|RelicCoH3|Modern Warships}"
game_running() {  # 输出在跑的游戏进程名（一行）；没有则无输出、退出码 1
  local names
  names=$(tasklist //FO CSV //NH 2>/dev/null | tr -d '\r' | awk -F'","' '{print $1}' | tr -d '"' \
    | grep -i -E "^(${GAME_NAMES})\.exe$" | head -1)
  [ -n "$names" ] && { echo "$names"; return 0; }
  powershell -NoProfile -Command "foreach (\$o in (Get-CimInstance Win32_Process -Filter \"Name='gameoverlayui64.exe'\")) { if (\$o.CommandLine -match '-pid (\d+)') { \$t = Get-CimInstance Win32_Process -Filter ('ProcessId=' + \$Matches[1]); if (\$t) { \$t.Name } } }" 2>/dev/null \
    | tr -d '\r' | grep -m1 . && return 0
  return 1
}
HOST_BUSY_WHY=""
HOST_OTHER_EMU_BUSY=0
# 别的会话的模拟器占多少 CPU（百分比，100 = 一个核；scripts/device/other_emu_cpu.ps1）。
# 2026-12-01 一下午三次被测应用 ANR，主线程都卡在等渲染线程上，每次都赶上另一台无窗口模拟器占着 1.5 个核：
# 那时总 CPU 才 30%~50%，只看总 CPU 的闸拦不住。别的模拟器忙就不跑。
other_emu_cpu() { powershell -NoProfile -ExecutionPolicy Bypass -File "$DIR/other_emu_cpu.ps1" -Avd "$AVD_NAME" 2>/dev/null | tr -d '\r ' | head -1; }
host_busy() {  # 退出码 0 = 宿主机忙，原因写进 HOST_BUSY_WHY。先看游戏进程（有就算）；再连续三次采样（间隔 10 秒）：
               # CPU 都过高、或别的模拟器一直占着不少于 OTHER_EMU_MAX（默认 80，即 0.8 个核）
  local i h game o high obusy omax   # 两项都要连续三次采样都超才算——别的实例开机、杀毒扫描这类瞬时尖峰不算
  HOST_BUSY_WHY=""
  HOST_OTHER_EMU_BUSY=0
  game=$(game_running)
  if [ -n "$game" ]; then HOST_BUSY_WHY="宿主机上有游戏进程（$game）"; return 0; fi
  omax="${OTHER_EMU_MAX:-80}"; high=0; obusy=0; h=""; o=""
  for i in 1 2 3; do
    h=$(host_load)
    host_loaded "$h" && high=$((high + 1))
    o=$(other_emu_cpu)
    if [[ "$o" =~ ^[0-9]+$ ]] && [ "$o" -ge "$omax" ]; then obusy=$((obusy + 1)); else o=""; fi
    [ "$i" = "3" ] || sleep 10
  done
  if [ "$high" -eq 3 ]; then
    HOST_BUSY_WHY="CPU 连续三次采样都不低于 ${HOST_CPU_MAX:-60}%（最后一次 ${h%%,*}%）"; return 0
  fi
  if [ "$obusy" -eq 3 ]; then
    HOST_OTHER_EMU_BUSY=1
    HOST_BUSY_WHY="别的会话的模拟器连续三次采样都占着不少于 ${omax}% CPU（最后一次 ${o}%；一个核 = 100%）"; return 0
  fi
  return 1
}

# 仅在显式指定时等待其它模拟器空闲。每次重新经过整道闸，游戏或宿主 CPU 过高仍立即中止。
host_still_busy() {
  local retries="${OTHER_EMU_WAIT_ROUNDS:-0}" round=0
  [[ "$retries" =~ ^[1-9][0-9]?$ ]] || retries=0
  while host_busy; do
    [ "$HOST_OTHER_EMU_BUSY" = 1 ] && [ "$round" -lt "$retries" ] || return 0
    round=$((round + 1))
    note "等待其它模拟器空闲（$round/$retries）" "$HOST_BUSY_WHY"
    log "$HOST_BUSY_WHY，30 秒后重新检查（$round/$retries）"
    sleep 30 || return 0
  done
  return 1
}

# ── 界面 ──
# dump：界面树落到 $OUT/_ui.xml；没采到时把本地文件清空并返回非零。
# 先删设备上的旧文件：采集失败时 uiautomator 不写新文件，留着旧的就会读到上一次的画面
# （2026-11-25 排查点击失效时被它骗过——设备没有焦点窗口，界面树却还是旧的设置页）。
# 采集也可能挂住（系统被饿着的时候），所以带超时。
# uiautomator 还会偶发地回一句「null root node」就退出（应用刚起来时最容易碰上；2026-11-30 两轮整跑的 d1 / d3
# 都因此「找不到界面节点：Settings」，重采一次就好）：几秒内就失败的这种重采，最多三次；等到超时的不再重试
# （设备已经不正常了，交给调用方）。
dump() {
  local try t0
  for try in 1 2 3; do
    t0=$(date +%s)
    MSYS_NO_PATHCONV=1 timeout "${DUMP_TIMEOUT:-60}" adb -s "$S" shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1
    as cat /sdcard/ui.xml > "$OUT/_ui.xml" 2>/dev/null
    [ -s "$OUT/_ui.xml" ] && return 0
    [ $(( $(date +%s) - t0 )) -lt "${DUMP_TIMEOUT:-60}" ] || return 1
    rm -f "$OUT/_ui.xml"; sleep 1
  done
  return 1
}
# node_xy 文本或content-desc [第几个] → "x y"；找不到时非零
node_xy() { python "$DIR/find.py" "$OUT/_ui.xml" "$1" "${2:-0}" 2>/dev/null; }
# xy_ 需要上下文的查找（见 pick.py）
xy_below()      { python "$DIR/pick.py" "$OUT/_ui.xml" below "$1" "$2" 2>/dev/null; }
xy_row_button() { python "$DIR/pick.py" "$OUT/_ui.xml" rowbutton "$1" "$2" 2>/dev/null; }
xy_has()        { python "$DIR/pick.py" "$OUT/_ui.xml" has "$1" 2>/dev/null; }
xy_field()      { python "$DIR/pick.py" "$OUT/_ui.xml" field "$1" 2>/dev/null; }
tap_node() { local xy; dump; xy=$(node_xy "$@") || { log "找不到界面节点：$1"; return 1; }; as input tap $xy; }
tap_below() { local xy; dump; xy=$(xy_below "$1" "$2") || { log "找不到「$2」（应在「$1」下方）"; return 1; }; as input tap $xy; }
tap_row_button() { local xy; dump; xy=$(xy_row_button "$1" "$2") || { log "找不到「$1」这一行的「$2」"; return 1; }; as input tap $xy; }
tap_field() { local xy; dump; xy=$(xy_field "$1") || { log "找不到第 $1 个输入框"; return 1; }; as input tap $xy; }
# wait_node 文本 [第几个] [超时秒] → 找到时输出坐标；超时非零
wait_node() {
  local left=$(( ${3:-20} )) xy=""
  while [ "$left" -gt 0 ]; do dump; xy=$(node_xy "$1" "${2:-0}") && { echo "$xy"; return 0; }; sleep 2; left=$((left-2)); done
  return 1
}
# scroll_to_text 文字：设置页往下滚，直到这个文字所在的行完整出现在屏幕上（最多 8 次小幅滚动）。
# 用于「对话框关闭之后页面位置可能变了」的场合——2026-11-25 整跑时 d8 遇到过一次：带键盘的
# 添加对话框关闭后设置页回到了顶部（低概率，八轮探针未能复现）。返回 0 = 在屏幕上或已滚到。
scroll_to_text() {
  local k
  for k in 1 2 3 4 5 6 7 8; do
    dump
    if python - "$OUT/_ui.xml" "$1" <<'ROWPY'; then return 0; fi
import io, re, sys
s = io.open(sys.argv[1], encoding="utf-8", errors="replace").read()
for m in re.finditer(r"<node [^>]*>", s):
    n = m.group(0)
    t = (re.search(r'text="([^"]*)"', n) or [None, ""])[1]
    if t == sys.argv[2]:
        b = [int(x) for x in re.findall(r"\d+", (re.search(r'bounds="([^"]*)"', n) or [0, ""])[1])]
        if 330 < b[1] and b[3] < 2200:
            sys.exit(0)
sys.exit(1)
ROWPY
    [ "$k" = "1" ] && note "D8 页面位置" "关闭添加对话框后「$1」这一行不在屏幕上——页面位置变了"
    as input swipe 540 2000 540 1100 500; sleep 1.5
  done
  return 1
}

# shot 名称：截图（校验不是坏文件）+ 界面树
shot() {   # shot 名称：截图（校验不是坏文件）+ 界面树
  # 小文件有两种（2026-12-02 整跑 #5 的 d6b-02-after-unlock：解锁后 15580 字节，画面还没画出来）：过渡帧或暗画面，
  # 或者采集真坏了（几十字节、解不开）。先按「还没稳定」重拍（最多 3 次、隔 2 秒）；最后以「能不能解码」为准——
  # 解得开的小文件是暗画面，记一笔不算坏；解不开的才是采集侧的问题
  local i size st
  for i in 1 2 3; do
    adb -s "$S" exec-out screencap -p > "$OUT/$1.png"
    size=$(wc -c < "$OUT/$1.png")
    [ "$size" -ge 20000 ] && break
    [ "$i" = "3" ] || sleep 2
  done
  size=$(wc -c < "$OUT/$1.png")
  python "$DIR/pngstat.py" "$OUT/$1.png" >/dev/null 2>&1; st=$?
  if [ "$size" -lt 20000 ]; then
    if [ "$st" -eq 2 ]; then
      log "截图损坏（$size 字节）：$1 —— 是采集侧的问题，不是界面问题"; check "截图 $1 采集完好" false; return 3
    fi
    [ "$i" = "1" ] || note "截图 $1" "重拍了 $i 次仍是小文件（$size 字节）——画面本身是暗的，不是采集坏了"
  fi
  dump && cp "$OUT/_ui.xml" "$OUT/$1.xml"   # 界面树在截图之后现取，两者对应同一画面
}
# shot_dialog 名称：截对话框，并等到它的底板不透明为止（切换深色模式、旋转之后系统有过渡动画，
# 过早截图会截到底板透明的过渡帧）。最多 6 轮；仍不透明返回非零——由调用方决定要不要记成检查点。
# 退出码 0 = 截到的是稳定的画面；3 = 等完所有轮数都没截到像样的图（采集侧的问题）；1 = 图是好的但底板不透明。
shot_dialog() {
  local i size
  for i in 1 2 3 4 5 6; do
    adb -s "$S" exec-out screencap -p > "$OUT/$1.png"
    size=$(wc -c < "$OUT/$1.png")
    # 小文件有两种，分不出来：采集真坏了（几十字节），或者过渡帧——旋转中的一屏黑也是小文件。
    # 先按「还没稳定」接着等，轮数用完还是小文件才算采集损坏。
    # 2026-11-30 整跑：转到横屏 2 秒后截到的还是 1080×2400 的黑屏，原先在这里直接判失败；等一下就是正常的画面。
    if [ "$size" -lt 20000 ]; then sleep 2; continue; fi
    dump
    if python "$DIR/opaque.py" "$OUT/$1.png" "$OUT/_ui.xml" >> "$OUT/debug.log" 2>&1; then
      cp "$OUT/_ui.xml" "$OUT/$1.xml"
      [ "$i" -gt 1 ] && note "截图 $1" "第 $i 轮才稳定（对话框底板不透明）"
      return 0
    fi
    sleep 2
  done
  size=$(wc -c < "$OUT/$1.png")
  if [ "$size" -lt 20000 ]; then
    log "截图损坏（$size 字节）：$1 —— 等了 $i 轮都是这样，是采集侧的问题，不是界面问题"
    return 3
  fi
  cp "$OUT/_ui.xml" "$OUT/$1.xml"
  note "截图 $1" "$(python "$DIR/opaque.py" "$OUT/$1.png" "$OUT/_ui.xml" 2>&1 | tail -1)"
  return 1
}

# status_under 标题y → 标题下方 260px 内的状态行文字
status_under() {
  python - "$OUT/_ui.xml" "$1" <<'PY'
import io, re, sys
s = io.open(sys.argv[1], encoding="utf-8", errors="replace").read()
ty = int(sys.argv[2]); out = []
for m in re.finditer(r"<node [^>]*>", s):
    n = m.group(0)
    b = [int(x) for x in re.findall(r"\d+", (re.search(r'bounds="([^"]*)"', n) or [0, ""])[1])]
    t = (re.search(r'text="([^"]*)"', n) or [None, ""])[1]
    # 状态行里「上游版本 + 日期 +（标签）」之间是不换行空格（U+00A0，产品文案有意为之）：这里还原成普通空格，
    # 断言才能按普通空格去比（2026-11-30）
    t = t.replace("\u00a0", " ").replace("&#160;", " ").replace("&#xa0;", " ").replace("&#xA0;", " ")
    if t and len(b) == 4 and ty < (b[1] + b[3]) // 2 < ty + 260:
        out.append(t)
print(" | ".join(out))
PY
}
# section_sync_xy 分区标题 → 该分区同步按钮的 "x y" 与标题 y："x y ty"
section_sync_xy() {
  python - "$OUT/_ui.xml" "$1" <<'PY'
import io, re, sys
s = io.open(sys.argv[1], encoding="utf-8", errors="replace").read()
title = sys.argv[2]; ty = None
for m in re.finditer(r"<node [^>]*>", s):
    n = m.group(0)
    b = [int(x) for x in re.findall(r"\d+", (re.search(r'bounds="([^"]*)"', n) or [0, ""])[1])]
    if ('text="%s"' % title) in n:
        ty = (b[1] + b[3]) // 2
    # 读屏名带着库名（OI26-11，批 4：「Sync <分区标题>」）；旧包上是不带对象名的「Sync subscription source」
    elif re.search(r'content-desc="Sync (subscription source|%s)"' % re.escape(title), n) and ty is not None and abs((b[1] + b[3]) // 2 - ty) < 60:
        print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2, ty); break
PY
}
wait_sync_end() {  # 等「取消同步」按钮消失（上限约 60 秒）；规则库同步没有该按钮，用 wait_status
  local i; for i in $(seq 1 30); do dump; grep -q 'content-desc="Cancel sync"' "$OUT/_ui.xml" || return 0; sleep 2; done; return 1
}
wait_status() {   # wait_status 标题y "词1|词2|…" [超时秒] → 状态行出现任一词时输出状态行；超时非零
  local left=$(( ${3:-60} )) st="" w hit
  local -a words; IFS='|' read -r -a words <<< "$2"   # 只按竖线切：词条本身可以带空格
  while [ "$left" -gt 0 ]; do
    dump; st=$(status_under "$1"); hit=0
    for w in "${words[@]}"; do case "$st" in *"$w"*) hit=1;; esac; done
    [ "$hit" = 1 ] && { echo "$st"; return 0; }
    sleep 3; left=$((left-3))
  done
  echo "$st"; return 1
}
ime_shown() { as dumpsys input_method | tr -d '\r' | grep -q "mInputShown=true"; }
# 贴底软键盘的上沿（像素）。键盘没弹出、或者是悬浮键盘 / 侧边工具条（都不占屏幕底部）时输出空。
# 这台模拟器挂着实体键盘，输入法默认只显示侧边工具条，所以不能只看「输入法已显示」。
ime_top() {
  as dumpsys window 2>/dev/null | tr -d '\r' | python -c '
import re, sys
m = re.search(r"type=ime frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", sys.stdin.read())
if m:
    l, t, r, b = map(int, m.groups())
    if b - t >= 400:
        print(t)
'
}
# buttons_above_ime 键盘上沿：界面树里的 Add / Cancel / Save 都在它上方（键盘弹出时按钮还能点到）
buttons_above_ime() {
  python - "$OUT/_ui.xml" "$1" <<'PY'
import io, re, sys
s = io.open(sys.argv[1], encoding="utf-8", errors="replace").read(); top = int(sys.argv[2]); found = {}
for m in re.finditer(r"<node [^>]*>", s):
    n = m.group(0)
    g = lambda k: (re.search(k + r'="([^"]*)"', n) or [None, ""])[1]
    if g("text") in ("Add", "Cancel", "Save"):
        b = [int(x) for x in re.findall(r"\d+", g("bounds"))]
        found[g("text")] = b[3]
print(", ".join("%s bottom=%d" % kv for kv in sorted(found.items())))
sys.exit(0 if found and all(v <= top for v in found.values()) else 1)
PY
}

# ── 设备状态 ──
# 2026-11-25 的教训：宿主机被挤占时重启系统界面进程，新进程起不来（启动超时被杀），框架就一直把锁屏
# 置为显示中——没有窗口持有焦点，之后每一次点击都被输入分发器丢掉（"no touchable window" /
# "no focused window"），整轮跑完只剩一屏看不懂的失败。所以导航之前先确认设备本身是好的；不好就取证并停。
focus_state() {  # ok = 有窗口持有焦点且锁屏没有挂着；否则给出原因（nofocus / keyguard / unknown），判定见 focus.py
  as dumpsys window | tr -d '\r' | python "$DIR/focus.py"   # 一份快照里同时有焦点和锁屏状态
}
device_ready() {  # device_ready [超时秒]：设备能接收点击（启动过渡的空档不算）时退出码 0
  local left=$(( ${1:-30} ))
  while [ "$left" -gt 0 ]; do
    [ "$(focus_state)" = "ok" ] && return 0
    sleep 3; left=$((left-3))
  done
  log "设备不接收点击：$(focus_state)"; return 1
}
device_diag() {  # device_diag 标签：设备状态不对时留现场，报告里记一条指向它的证据
  local d="$OUT/diag-$1" i=0
  while [ -e "$d" ]; do i=$((i+1)); d="$OUT/diag-$1-$i"; done
  mkdir -p "$d"
  # 取证也有时限：半启动的实例上采集可能不返回（黑屏时等一个不会来的画面），到点就放弃那一份，还原照常。
  local t="${DIAG_TIMEOUT:-60}"
  # timeout 是外部程序，调不了 as() 这个 shell 函数，这里直接写 adb；也别写成 `timeout N env …`——本机 PATH 上
  # 的 env 不是 coreutils 的那个，包一层之后 adb 的输出全没了（2026-11-29 离线自检抓到）
  # 只等这几条采集命令自己的进程：不带参数的 wait 会等「所有」后台任务，包括套件自己起的本机测试源进程
  # （它永远不退出）——两次整跑在「留现场」这一步各挂了一两个小时（73 分钟 / 86 分钟），当时都误判成采集命令没时限。
  local -a pids=()
  MSYS_NO_PATHCONV=1 timeout "$t" adb -s "$S" shell dumpsys input > "$d/input.txt" 2>&1 & pids+=($!)
  MSYS_NO_PATHCONV=1 timeout "$t" adb -s "$S" shell dumpsys window > "$d/window.txt" 2>&1 & pids+=($!)
  MSYS_NO_PATHCONV=1 timeout "$t" adb -s "$S" shell dumpsys power > "$d/power.txt" 2>&1 & pids+=($!)
  MSYS_NO_PATHCONV=1 timeout "$t" adb -s "$S" shell dumpsys activity activities > "$d/activities.txt" 2>&1 & pids+=($!)
  MSYS_NO_PATHCONV=1 timeout "$t" adb -s "$S" shell dumpsys dropbox > "$d/dropbox.txt" 2>&1 & pids+=($!)
  timeout "$t" adb -s "$S" logcat -d -b all -v time -t 4000 > "$d/logcat.txt" 2>&1 & pids+=($!)
  ( timeout "$t" adb -s "$S" exec-out screencap -p > "$d/screen.png" 2>/dev/null ) & pids+=($!)
  wait "${pids[@]}"
  for f in input window power activities dropbox logcat; do [ -s "$d/$f.txt" ] || log "现场 $f.txt 没采到（$t 秒内没有返回）"; done
  note "设备现场（$1）" "$(basename "$d")/：$(grep -m1 'mCurrentFocus=' "$d/window.txt" | tr -d '\r' | tr -s ' ')；锁屏 $(grep -m1 -A1 'KeyguardServiceDelegate' "$d/window.txt" | tr -d '\r' | sed -n 2p | tr -d ' ')"
  log "设备现场已留在 $d"
}

# ── 保持亮屏（2026-11-30） ──
# 这台实例的屏幕超时是「永不」，但窗口管理器在锁屏相关状态下另行设了 10 秒的活动超时（系统日志：Going to sleep due to
# timeout (screenOffTimeout=2147483647, activityTimeoutWM=10000)）。d6b 解锁后自同步多花了几秒，截图时屏幕已经灭了、
# 设备重新上锁，后面的场景全跑不了。运行期间每 4 秒注入一个 KEYCODE_UNKNOWN：没有任何界面副作用，电源管理却把它
# 算作用户活动（亮屏时的 KEYCODE_WAKEUP 不算，鼠标移动也不算——都试过）。
KEEP_AWAKE_PID=""
keep_awake_start() {
  [ -z "$KEEP_AWAKE_PID" ] || return 0
  local flag="$OUT/.keep-awake"; : > "$flag"
  ( while [ -e "$flag" ]; do timeout 10 adb -s "$S" shell input keyevent KEYCODE_UNKNOWN >/dev/null 2>&1; sleep 4; done ) &
  KEEP_AWAKE_PID=$!
}
keep_awake_stop() {
  [ -n "$KEEP_AWAKE_PID" ] || return 0
  rm -f "$OUT/.keep-awake"; wait "$KEEP_AWAKE_PID" 2>/dev/null; KEEP_AWAKE_PID=""
}

# ── 应用与偏好 ──
app_stop()      { as am force-stop "$PKG"; }
DEVICE_DEAD=0   # 1 = 设备已经不接收点击（见 device_ready）；之后的场景不再跑
# screen_texts：最近一次界面树里的可见文字（最多 12 条），用一句话说明「屏幕上是什么」。没有界面树时输出空。
# 2026-11-30：实例的桌面进程在前一次看门狗重启之后一直卡着，开跑后每个场景都「应用首页没有就绪」——屏幕上其实是
# 系统的「Pixel Launcher isn't responding」对话框；日志里只有这一句，看不出原因。
screen_texts() {
  [ -s "$OUT/_ui.xml" ] || return 0
  python - "$OUT/_ui.xml" <<'PY'
import io, re, sys
out = []
for m in re.finditer(r"<node [^>]*>", io.open(sys.argv[1], encoding="utf-8", errors="replace").read()):
    n = m.group(0)
    for key in ("text", "content-desc"):
        x = (re.search(r'%s="([^"]*)"' % key, n) or [0, ""])[1]
        if x and x not in out:
            out.append(x)
print(" | ".join(out[:12]))
PY
}
app_launch() {  # 冷启动并回到首页；顺带确认设备能接收点击
  [ "$DEVICE_DEAD" = "0" ] || return 1
  local try
  for try in 1 2; do
    app_stop; as monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    wait_node "Settings" 0 30 >/dev/null && break
    log "应用首页没有就绪；屏幕上：$(screen_texts)"
    # 模拟器的渲染管线会卡住（见 anrclass.py）：应用要么被系统判「没有响应」、对话框盖在屏幕上，要么首页迟迟
    # 不出现、屏幕停在桌面（整跑 #4 的 d19：79 秒没出来，没有 ANR 记录；单独复现 5 秒就出来）。都不是场景能处理的——
    # 点掉对话框、重启一次应用再等。只重启一次：再不起就当真不起，留给调用方记失败（2026-12-02）
    if [ "$try" = 1 ] && device_ready 5; then
      dump; tap_node "Wait" >/dev/null 2>&1
      LAUNCH_RESTARTS=$((LAUNCH_RESTARTS + 1)); note "应用首页 30 秒内没有就绪，重启了一次" "$(screen_texts | cut -c1-120)"
      continue
    fi
    device_ready 5 && return 1   # 设备是好的，只是应用没起来：留给调用方记失败
    DEVICE_DEAD=1; device_diag "app-not-ready"; return 1
  done
  device_ready 30 || { DEVICE_DEAD=1; device_diag "device-not-ready"; return 1; }
}
open_settings() {  # 设置页顶部（未滚动）。点了没进去就再点一次（最多两次）。
  local try
  for try in 1 2; do
    app_launch || return 1
    tap_node "Settings" || return 1
    wait_node "Notification Icon Sources" 0 20 >/dev/null && return 0
    [ "$try" = "1" ] && [ "$DEVICE_DEAD" = "0" ] || break
    log "点了「Settings」但设置页没有出现——再点一次"
  done
  device_diag "settings-not-opened"
  return 1
}
prefs_cat()     { su_ "cat $P/shared_prefs/optcon_prefs.xml" 2>/dev/null | tr -d '\r'; }
prefs_pull()    { prefs_cat > "$1"; }
# prefs_inject 本地xml：停应用后整体替换偏好文件（保留属主与标签）
prefs_inject() {
  app_stop; push "$1" /data/local/tmp/opticon-prefs.xml || return 1
  su_ "cat /data/local/tmp/opticon-prefs.xml > $P/shared_prefs/optcon_prefs.xml"
}
# prefs_get 键 → 值（字符串或布尔/整数）；没有则输出空。用法：prefs_cat | prefs_get 键
# 管道里的数据先读进变量再作为参数交给 Python：`python - <<'PY'` 已经把标准输入给了脚本本身
prefs_get() {
  local data; data=$(cat)
  python - "$1" "$data" <<'PY'
import html, re, sys
s, k = sys.argv[2], re.escape(sys.argv[1])
m = re.search(r'<string name="%s"[^>]*>(.*?)</string>' % k, s, re.S) or \
    re.search(r'<(?:boolean|int|long|float) name="%s" value="([^"]*)"' % k, s)
print(html.unescape(m.group(1)) if m else "")
PY
}
# json_field 字段名 [第几个对象，默认0] → 标准输入是 JSON 数组，输出该对象的字段值（字符串）
json_field() {
  local data; data=$(cat)
  python - "$1" "${2:-0}" "$data" <<'PY'
import json, sys
try:
    arr = json.loads(sys.argv[3])
    print(str(arr[int(sys.argv[2])].get(sys.argv[1], "")))
except Exception:
    print("")
PY
}
# placed 分区(notif|picp) 源名字 → 该源显示在这个分区里时退出码 0（判定方法见 place.py）
placed() { python "$DIR/place.py" "$OUT/_ui.xml" "$2" "$1"; }
# 「不在某个分区里」：分区的锚点不在屏幕上时无法判断，记失败而不是通过
not_placed() {
  python "$DIR/place.py" "$OUT/_ui.xml" "$2" "$1"
  local rc=$?
  [ "$rc" -ne 2 ] || { echo "分区的锚点不在屏幕上，无法判断 $2 是否在 $1" >&2; return 1; }
  [ "$rc" -eq 1 ]
}
shared_flag()   { as cat "$SHARED/$1" 2>/dev/null | tr -d '\r'; }
picp_hash()     { su_ "cd $P/files/picp/icons 2>/dev/null && sha256sum * | sha256sum" | tr -d '\r' | cut -c1-64; }
picp_ls()       { su_ "ls -la $P/files/picp/" | tr -d '\r'; }
picp_residue()  { picp_ls | grep -q "staging\|\.zip"; }
# OptIcon/Subscription（同步入口：批 W1 的格式修复日志）、OptIcon/RecipeRebake（批 W3 的重做）也在里面
hook_logs()     { adb -s "$S" logcat -d -s OptIcon/NotifHook:V OptIcon/HookLibSync:V OptIcon/SettingsVM:V OptIcon/AnipSync:V OptIcon/PicpEngine:V OptIcon/IconLibEngine:V OptIcon/AppListVM:V OptIcon/E2E:V OptIcon/Net:V OptIcon/Subscription:V OptIcon/RecipeRebake:V 2>/dev/null | tr -d '\r'; }
hook_has()      { hook_logs | grep -q -- "$1"; }
wait_hook() {   # wait_hook 词 [超时秒]：等日志出现某词
  local left=$(( ${2:-90} )); while [ "$left" -gt 0 ]; do hook_has "$1" && return 0; sleep 3; left=$((left-3)); done; return 1
}
save_logs()     { hook_logs > "$OUT/$1.log"; }          # hook / 应用日志落盘
ls_shared()     { as ls -la "$SHARED" | tr -d '\r'; }    # 共享目录清单
pin_cleared()   { as locksettings get-disabled 2>/dev/null | tr -d '\r' | grep -q true; }

# 清掉测试期间发的通知。系统没有提供「取消通知」的命令行（cmd notification 没有 cancel），
# 只能走通知栏的「全部清除」。尽力而为，不计分——清不掉只影响整洁，不影响结论。
clear_notifications() {
  local xy
  as cmd statusbar expand-notifications; sleep 2; dump
  xy=$(node_xy "Clear all notifications.") && { as input tap $xy; sleep 1; }
  as cmd statusbar collapse
}

# ── 崩溃与 ANR 总闸 ──
# 概率性的崩溃靠单个场景的断言抓不住：清日志之前先把崩溃缓冲区留底，报告末尾统一查一次。
# ANR（「isn't responding」）同理：它不进崩溃缓冲区，记在 events 里（am_anr，带包名）；2026-12-01 d23 第一跑时
# 界面上盖着系统的「OptIcon isn't responding」，检查点全红却看不出原因——现在同样留底、末尾统一查
# 这几条都带时限（2026-12-01 晚：实例在收尾途中被外部关掉，report 里的 logcat -d 没有时限，整条链挂在上面——
# 没了设备的 adb 调用不一定立刻报错）
clear_logs() {
    timeout 30 adb -s "$S" logcat -d -b crash 2>/dev/null | tr -d '\r' >> "$OUT/crashes.log"
    timeout 30 adb -s "$S" logcat -d -b events 2>/dev/null | tr -d '\r' | grep -- "am_anr" >> "$OUT/anrs.log"
    timeout 30 adb -s "$S" logcat -c -b all
}
keep_crashes()  { timeout 30 adb -s "$S" logcat -d -b crash 2>/dev/null | tr -d '\r' >> "$OUT/crashes.log"; }
# 崩溃的分类（2027-01-02 之前 crash_of 只认 Java 崩溃的「Process: 包名,」，原生崩溃的身份在 Cmdline / 「>>> 包名 <<<」/ 线程名里：
# 批 4 第 4 轮整跑 494 / 0、总闸写着「全程被测应用没有崩溃」，报告目录的 crashes.log 里却有被测进程的一条 SIGSEGV。
# 现在崩溃缓冲区加留底交给 crashclass.py 按包归属后分类：java / native（带应用帧，或进程已存活超过 2 秒）/ unknown 都判红；
# startup = 进程刚起、出错线程的栈只在 ART 与它的插件库里（这台模拟器镜像的启动竞争，批 3、批 4 各一次）记备注、不判红。
# 分类规则与归属方法写在脚本自己的说明里，夹具是那两次真实的崩溃日志（scripts/tests/test_crashclass.py）。
crash_class() {  # crash_class 包名 输出文件：分类落盘；退出码 0 = 没有要判红的，1 = 有，别的 = 脚本自己出错（调用方按「有」处理）
  local rc=0
  { timeout 30 adb -s "$S" logcat -d -b crash 2>/dev/null | tr -d '\r'; cat "$OUT/crashes.log" 2>/dev/null; } \
    | python "$DIR/crashclass.py" "$1" > "$2" 2>&1 || rc=$?
  [ "$rc" -eq 0 ] || return "$rc"
}
crash_gate() {   # crash_gate 称呼 包名 标签：报告末尾的崩溃总闸（全程<称呼>没有崩溃）
  local f="$OUT/crash-class-$3.txt" rc=0
  crash_class "$2" "$f" || rc=$?
  if [ "$rc" -gt 1 ]; then check "全程$1没有崩溃（崩溃分类脚本出错，按不通过处理）" false; return 0; fi
  if ! grep -q "^attributed=[1-9]" "$f"; then check "全程$1没有崩溃" true; return 0; fi
  note "运行期间$1进程的崩溃（按 crashclass.py 分类）" "$(grep -v '^attributed=' "$f" | tr '\n' ';' | cut -c1-700)"
  if [ "$rc" -eq 0 ]; then
    check "全程$1没有崩溃（进程刚起时 ART 插件线程的系统级崩溃记在备注里，不算应用的崩溃）" true
  else
    check "全程$1没有崩溃" false
  fi
}
anr_of() {       # anr_of 包名：运行期间这个进程被系统判过「没有响应」
    { timeout 30 adb -s "$S" logcat -d -b events 2>/dev/null | tr -d '\r'; cat "$OUT/anrs.log" 2>/dev/null; } | grep -- "am_anr" | grep -q ",$1,"
}
# ANR 的分类（2026-12-02）：这台模拟器的渲染管线会卡住——2026-12-01 一天五次，其中四次的主线程栈里没有一帧应用代码
# （nCreateProxy 卡在 ActivityThread.handleResumeActivity → WindowManagerGlobal.addView，这时 Compose 还没开始组合；
# 另两次是 nSyncAndDrawFrame / nSetStopped，在等渲染线程）。这种不是应用的 ANR。报告末尾把运行期间新出的 traces
# 拉下来，按 main 线程最里侧的帧分类（anrclass.py）：栈里有应用代码的、或分不了类的才算应用的 ANR；只在渲染层里的
# 记成环境卡顿，写进备注。
LAUNCH_RESTARTS=0   # 应用首页 30 秒内没就绪、重启了一次应用的次数（报告末尾记一笔）
anr_traces_snapshot() { su_ "ls /data/anr 2>/dev/null" | tr -d '\r' | sort > "$OUT/anr-before.txt"; }
anr_pull_traces() {   # 运行期间新出的 traces → $OUT/anr/（每份带时限，最多 20 份）；文件清单在 $OUT/anr-new.txt
  local d="$OUT/anr" f n=0
  mkdir -p "$d"
  { su_ "ls /data/anr 2>/dev/null" | tr -d '\r' | sort; } | comm -23 - "$OUT/anr-before.txt" > "$OUT/anr-new.txt"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    n=$((n + 1)); [ "$n" -le 20 ] || break
    MSYS_NO_PATHCONV=1 timeout 30 adb -s "$S" exec-out "su -c 'cat /data/anr/$f'" > "$d/$f" 2>/dev/null
    [ -s "$d/$f" ] || rm -f "$d/$f"
  done < "$OUT/anr-new.txt"
}
anr_verdict_app() {  # 退出码 0 = 运行期间有应用自身代码造成的 ANR（或分不了类的）；分类结果写在 $OUT/anr-class.txt
  [ -s "$OUT/anr-new.txt" ] || return 1
  local rc=0
  python "$DIR/anrclass.py" "$OUT/anr" "$PKG" > "$OUT/anr-class.txt" 2>&1 || rc=$?
  # anrclass.py 的退出码：有 app / unknown → 1，只有 render 或什么都没有 → 0；别的（脚本自己出错）也按「有」处理，宁可误报。
  # 2026-12-02 整跑 #6：这里第一版把两个方向写反了——分类是 render，总闸却判红
  [ "$rc" -ne 0 ]
}

# ── hook 本地规则缓存（系统界面进程自己的 cacheDir） ──
# 注意是「设备加密存储」那一份（/data/user_de），不是 /data/user/0：hook 拿到的系统界面上下文
# 是设备保护存储的上下文，开机后、用户解锁前就能读。放到 /data/user/0 下那份里，hook 看不到
# （2026-11-25 首次复验时就在这里放错了，日志是「dropped 0」）。属主与标签照父目录抄。
HOOK_CACHE_PARENT=/data/user_de/0/com.android.systemui/cache
HOOK_CACHE=$HOOK_CACHE_PARENT/opticon_hook_icons
hook_cache_has() { su_ "test -f $HOOK_CACHE/$1.png"; }
# 往 hook 本地缓存里放图标文件，属主与安全标签同该目录（模拟「旧版本自同步留下的快照」）
hook_cache_put() {
  local src=/data/local/tmp/suite-src.png ct own pkg
  ct=$(label_of "$HOOK_CACHE_PARENT")
  own=$(su_ "stat -c %u:%g $HOOK_CACHE_PARENT" | tr -d '\r')
  [ -n "$ct" ] && [ -n "$own" ] || { log "读不到系统界面缓存目录的安全标签或属主"; return 1; }
  su_ "mkdir -p $HOOK_CACHE && chown $own $HOOK_CACHE && chcon $ct $HOOK_CACHE" || return 1
  for pkg in "$@"; do
    su_ "cp $src $HOOK_CACHE/$pkg.png && chown $own $HOOK_CACHE/$pkg.png && chcon $ct $HOOK_CACHE/$pkg.png" || return 1
  done
}

# ── 杂项 ──
grep_has() { printf '%s\n' "$1" | grep -q -- "$2"; }   # grep_has 文本 基本正则
# hook_synced：日志里有一次真正跑过的自同步（不论结果）。批 UP 之后「同步过、上游没变」的日志不带 ingested，
# 所以「没有同步过」的检查不能只看 ingested。
hook_synced() { hook_logs | grep -q -e "self-sync ok" -e "self-sync failed" -e "rule icons into hook-local cache" -e "nothing to sync"; }
# picp_warned：应用图标库的引擎在日志里说过话。它在同步路径上只打警告（成功是静默的），所以有一条就不干净。
picp_warned() { hook_logs | grep -q "OptIcon/PicpEngine"; }

# ── 本机测试源的请求计数 ──
# server.log 每个请求一行。server_mark 记下当前行数；server_count 标记 路径 → 两个标记之间该路径的请求数。
server_mark()  { wc -l < "$OUT/server.log" | tr -d ' '; }
server_count() { tail -n "+$(( $1 + 1 ))" "$OUT/server.log" | grep -c -- "GET $2 "; }

# ── 规则库（上游 ANIP 快照，应用侧） ──
RULES=$P/files/fankes_cache
pull_root()   { MSYS_NO_PATHCONV=1 adb -s "$S" exec-out "su -c 'cat $1'" > "$2" 2>/dev/null; [ -s "$2" ]; }
rule_source() { su_ "cat $RULES/source.json" 2>/dev/null | tr -d '\r'; }   # 快照的来历（channel / tag / timestamp / sha256 / icons）
rule_count()  { su_ "ls $RULES" 2>/dev/null | tr -d '\r' | grep -c '\.png$'; }
rule_hash()   { su_ "cd $RULES && sha256sum * | sha256sum" 2>/dev/null | tr -d '\r' | cut -c1-64; }
built_line()  { hook_logs | grep -m1 "ANIP snapshot built" | sed 's/^.*ANIP snapshot built: //'; }
anip_mirrored() { local p; for p in "$@"; do as test -f "$SHARED/$p.opticon" || return 1; done; }   # 这些包在共享目录里都有镜像
rule_residue()  { su_ "test -e $P/files/fankes_cache.zip.tmp -o -d $RULES.staging -o -d $RULES.prev"; }
# rule_stamp：规则版本戳文件的「修改时间 大小」。收尾重新发布时会重写它——拿前后两次的值判断有没有重新发布。
rule_stamp()  { as stat -c '%Y %s' "$SHARED/rules_stamp.opticon" 2>/dev/null | tr -d '\r'; }
# drop_mirror 包名：经媒体库删掉这个包在共享目录里的镜像（应用删镜像走的也是这条路）。删后文件应不存在。
drop_mirror() {
  as content delete --uri content://media/external/downloads --where "\"_display_name='$1.opticon'\"" >/dev/null 2>&1
  not as test -f "$SHARED/$1.opticon"
}

# rule_sync：设置页上点「通知图标源」的同步按钮。状态行出现的位置留在 RS_TY（之后用 rule_wait 取）。
rule_sync() {
  local sx sy
  open_settings || return 1
  read -r sx sy RS_TY <<< "$(section_sync_xy "Notification Icon Sources")"
  [ -n "${sx:-}" ] || { log "没找到通知图标源分区的同步按钮"; device_diag "notif-section-not-found"; return 1; }
  as input tap "$sx" "$sy"
}
# rule_wait [超时秒] → 状态行（出现结论词时）；超时时也输出当时的状态行，但退出码非零
# 结论词要跟得上产品文案：漏了一个，那种结局就要空等到超时才判失败（2026-11-28 盲审 BU-11f：漏了「存储空间不足」）
# 「actually a PICP」是批 W1 的格式修复：源的内容认出来是 PICP 整库包、登记已改、让用户去应用图标源里同步
rule_wait() { wait_status "$RS_TY" "ANIP synced|up to date|failed|unavailable|Invalid data|did not finish|Not enough storage space|actually a PICP" "${1:-300}"; }

# plant_mirror 快照里的PNG：把它作为 com.android.shell 的共享镜像（经应用真实的写入链路，应用才删得掉）
plant_mirror() {
  local ct; ct=$(label_of "$P/files")
  su_ "cp $1 $P/files/baked/suite-plant.png && chown \$(stat -c %u:%g $P/files) $P/files/baked/suite-plant.png && chcon $ct $P/files/baked/suite-plant.png" || return 1
  as am broadcast -a "$PKG.E2E_BAKE" -n "$PKG/.util.E2ETestReceiver" --es pkg "$D5_PLAIN" --es method manual --es branch local --es path "$P/files/baked/suite-plant.png" >/dev/null
  sleep 4
  as test -f "$SHARED/$D5_PLAIN.opticon"
}
# unplant_mirror：删掉上面放的镜像（经媒体库，与应用自己走的是同一条路）
unplant_mirror() {
  note "删除测试镜像 $D5_PLAIN" "$(as content delete --uri content://media/external/downloads --where "\"_display_name='$D5_PLAIN.opticon'\"" 2>&1 | tr -d '\r' | tr '\n' ' ')"
  not as test -f "$SHARED/$D5_PLAIN.opticon"
}

# anip_shade 场景 标签 快照里的PNG 截图前缀 [tint]：把这张图当成 com.android.shell 的小图标发一条通知，
# 留下状态栏与通知栏的截图——审美判读交给具备视觉能力的模型或人。带 tint 时另做一条硬检查：
# 状态栏里新出现的像素都是无彩色的（彩色位图同样被按单色着色）。
anip_shade() {
  local t="suite$(date +%s)$2"
  clear_logs
  plant_mirror "$3" || { log "没能把 $3 放成 $D5_PLAIN 的共享镜像"; unplant_mirror; return 1; }
  shot "$4-1-before"
  as cmd notification post -S bigtext -t suite "$t" "rule icon $2" >/dev/null; sleep 3
  check "$1（$2）hook 用这张图替换了通知小图标" hook_has "createIcons: $D5_PLAIN -> setSmallIcon replaced"
  shot "$4-2-status-bar"
  [ "${5:-}" = "tint" ] && check "$1（$2）状态栏里的小图标是单色（彩色位图同样被着色）" python "$DIR/tint.py" "$OUT/$4-1-before.png" "$OUT/$4-2-status-bar.png"
  as cmd statusbar expand-notifications; sleep 2
  shot "$4-3-shade"
  as cmd statusbar collapse; sleep 1
  clear_notifications
  save_logs "$4-replaced"
  unplant_mirror
}
