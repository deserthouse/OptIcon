#!/usr/bin/env python3
"""给设备套件报告末尾的崩溃总闸用：把崩溃缓冲区（logcat -b crash 的输出，加上留底）里的记录按包归属并分类。

用法：python crashclass.py <包名>      （崩溃日志从标准输入读）

每条记录输出一行「<时间> <归属> <类别> <要点>」；只对归属到这个包的记录分类，别的进程只计数。末尾一行汇总：
  attributed=<n> app=<n> env=<n>
退出码：归属到这个包的记录里没有 app / unknown → 0；有 → 1；脚本自己出错 → 2（调用方一律按「有」处理）。

类别：
  java     Java 崩溃（FATAL EXCEPTION，带「Process: 包名,」）                                             → app
  native   原生崩溃：出错线程的栈里有应用自己的帧（/data/app/ 下的库、base.apk、dalvik 的 oat / vdex），或进程已存活超过
           STARTUP_SEC 秒                                                                         → app
  startup  原生崩溃：进程存活不超过 STARTUP_SEC 秒，出错线程不是主线程，栈里（不算 <unknown>）只有 ART、信号链、libc 和
           它的两个插件库，并且出现 AttachCurrentThread / Thread::Attach 与 libperfetto_hprof / libadbconnection 之一。
           这是这台模拟器镜像里进程刚起时的竞争（2027-01-01、2027-01-02 各实证一次），没有任何应用的帧       → 环境，记备注，不判红
  unknown  原生崩溃，但取不到存活时间或栈，或者栈不符合已知签名                                        → 按 app 处理（宁可误报）

归属：Java 崩溃看「Process: 包名,」；原生崩溃看「Cmdline: 包名」、「>>> 包名 <<<」，或出错线程的名字等于包名末 15 个字符——
进程还没改写 cmdline 时 Cmdline 是 <pre-initialized>，而线程名已经是进程名（内核把新线程的名字设成进程名，最长 15 字符）。
"""
import re
import sys

STARTUP_SEC = 2
THREAD_NAME_MAX = 15
SYSTEM_LIBS = ("libart.so", "libsigchain.so", "libc.so", "libperfetto_hprof.so", "libadbconnection.so")
ATTACH_SIGS = ("AttachCurrentThread", "Thread::Attach")
PLUGIN_LIBS = ("libperfetto_hprof.so", "libadbconnection.so")
APP_LIB_MARKERS = ("/data/app/", "base.apk", "dalvik-", ".oat", ".odex", ".vdex")
LOGCAT_RE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d)\.\d+\s+\d+\s+\d+ \w ([^:]*?)\s*: (.*)$")
FRAME_RE = re.compile(r"^#(\d+)\s+pc\s+[0-9a-f]+\s+(\S+)(.*)$")


def strip_logcat(raw):
    """'01-01 20:14:50.153 18874 18874 F DEBUG   : Cmdline: x' → ('01-01 20:14:50', 'DEBUG', 'Cmdline: x')；不是日志行就原样当消息。"""
    m = LOGCAT_RE.match(raw)
    if m:
        return m.group(1), m.group(2).strip(), m.group(3)
    return "", "", raw


def split_records(text):
    """按 tombstone 头（*** *** …）、FATAL EXCEPTION 或 libc 的 Fatal signal 把日志拆成记录：[(时间, [消息行…])]。
    libc 那一行后面通常紧跟 tombstone 头——并进同一条记录；孤零零的一行（没有 tombstone）自成一条。"""
    records, cur, cur_when = [], [], ""
    for raw in text.splitlines():
        when, tag, msg = strip_logcat(raw.rstrip("\r"))
        if msg.startswith("Fatal signal"):
            if cur:
                records.append((cur_when, cur))
            cur, cur_when = [msg], when
            continue
        if msg.startswith("*** *** ***") or msg.startswith("FATAL EXCEPTION:"):
            if cur and len(cur) == 1 and cur[0].startswith("Fatal signal") and msg.startswith("***"):
                cur = [cur[0], msg]      # 并进紧随其后的 tombstone 记录
                continue
            if cur:
                records.append((cur_when, cur))
            cur, cur_when = [msg], when
            continue
        if cur:
            cur.append(msg)
    if cur:
        records.append((cur_when, cur))
    return records


def is_crash_record(lines):
    first = lines[0] if lines else ""
    return first.startswith("***") or first.startswith("Fatal signal") or "FATAL EXCEPTION:" in "\n".join(lines)


def parse_uptime(lines):
    for l in lines:
        m = re.search(r"Process uptime: (?:(\d+)m\s*)?(\d+)s", l)
        if m:
            return int(m.group(1) or 0) * 60 + int(m.group(2)
                                                    )
    return None


def faulting_thread(lines):
    """出错线程那段：返回 (线程名, 帧的整行列表)。只取出错线程自己的那一组帧，别的线程的不要。"""
    name, frames, in_frames = None, [], False
    for l in lines:
        m = re.match(r"pid: \d+, tid: \d+, name: (.*?)\s*>>> ", l)
        if m and name is None:
            name = m.group(1).strip()
            continue
        if l.strip() == "backtrace:":
            in_frames = True
            continue
        if in_frames:
            if FRAME_RE.match(l.strip()):
                frames.append(l.strip())
            elif frames:
                break   # 这一组的帧结束了（后面是 memory near 或别的线程）
    return name, frames


def frame_paths(frames):
    paths = []
    for l in frames:
        m = FRAME_RE.match(l)
        if m and m.group(2) != "<unknown>":
            paths.append(m.group(2))
    return paths


def classify_native(lines):
    uptime = parse_uptime(lines)
    name, frames = faulting_thread(lines)
    if uptime is None or not frames:
        return "unknown", "取不到存活时间或出错线程的栈"
    paths = frame_paths(frames)
    if any(any(mark in p for mark in APP_LIB_MARKERS) for p in paths):
        return "native", "栈里有应用自己的帧"
    if uptime > STARTUP_SEC:
        return "native", "进程已存活 %d 秒" % uptime
    text = " ".join(frames)
    if name != "main" and paths and all(any(p.endswith(lib) for lib in SYSTEM_LIBS) for p in paths) \
            and any(sig in text for sig in ATTACH_SIGS) and any(lib in text for lib in PLUGIN_LIBS):
        return "startup", "进程刚起 %d 秒，ART 插件线程附着运行时（系统级，没有应用的帧）" % uptime
    return "unknown", "进程刚起 %d 秒，但栈不符合已知的启动竞争签名" % uptime


def classify_record(lines, pkg):
    """返回 (归属到这个包, 类别或 '-', 要点)。"""
    text = "\n".join(lines)
    if "FATAL EXCEPTION:" in text:
        m = re.search(r"Process: ([^,\s]+),", text)
        if m and m.group(1) == pkg:
            what = re.search(r"FATAL EXCEPTION: (.*)", text)
            return True, "java", "Java 崩溃：" + (what.group(1).strip()[:80] if what else "")
        return False, "-", "别的进程的 Java 崩溃"
    cmd = re.search(r"^Cmdline: (.*)$", text, re.M)
    cmdline = cmd.group(1).strip() if cmd else ""
    name, _ = faulting_thread(lines)
    inside = re.search(r">>> (\S+) <<<", text)
    short = pkg[-THREAD_NAME_MAX:]
    proc = re.search(r"in tid \d+ \(([^)]+)\), pid \d+ \(([^)]+)\)", lines[0])
    by_libc_line = bool(proc) and (proc.group(1) == short or proc.group(2) == short)   # 只有 libc 那一行、没有 tombstone 时
    if cmdline == pkg or (inside and inside.group(1) == pkg) or (name and name == short) or by_libc_line:
        kind, why = classify_native(lines)
        return True, kind, why
    return False, "-", "别的进程的原生崩溃（%s）" % (cmdline or "?")


def classify(text, pkg):
    """返回 (逐条输出的行, 汇总行, 退出码)。"""
    out, attributed, app, env = [], 0, 0, 0
    for when, lines in split_records(text):
        if not is_crash_record(lines):
            continue
        mine, kind, why = classify_record(lines, pkg)
        if mine:
            attributed += 1
            if kind in ("java", "native", "unknown"):
                app += 1
            elif kind == "startup":
                env += 1
        out.append("%s %s %s %s" % (when or "?", "本包" if mine else "别的进程", kind if mine else "-", why))
    return out, "attributed=%d app=%d env=%d" % (attributed, app, env), (1 if app else 0)


def main(argv):
    if len(argv) != 2:
        print(__doc__.strip().splitlines()[0])
        return 2
    lines, summary, rc = classify(sys.stdin.read(), argv[1])
    print("\n".join(lines + [summary]))
    return rc


if __name__ == "__main__":
    sys.exit(main(sys.argv))
