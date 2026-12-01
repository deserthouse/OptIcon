"""给被测应用的 ANR traces 分类（设备验证套件 report 末尾的 ANR 总闸用）。

用法：python anrclass.py <目录> <包名>
  目录里是从设备 /data/anr/ 拉下来的 traces（anr_* 与 temp_anr_*）。只看「Cmd line: <包名>」的那几份。
  每份取 main 线程最里侧的几帧：
    app     = 栈里有应用的代码（包名开头的帧），或最里侧的帧不在下面「渲染层」那几张表里 → 这个 ANR 是应用自己的问题
    render  = 最里侧的帧全在 HardwareRenderer / ThreadedRenderer / ViewRootImpl 的绘制与建渲染代理里，
              应用自己的代码一帧都没出现 → 模拟器的渲染管线卡住了（2026-12-01 一天五次：nCreateProxy 卡在
              ActivityThread.handleResumeActivity → WindowManagerGlobal.addView，这时 Compose 还没开始组合）
  只认 main 线程、且 main 线程是 Native/S（在等）的样本；找不到 main 线程的文件记 unknown，按 app 处理（宁可误报）。
输出每个文件一行，最后一行汇总：app=<n> render=<n> unknown=<n>。退出码：有 app / unknown → 1，只有 render 或什么都没有 → 0。
"""
import io
import os
import re
import sys

RENDER_PREFIXES = (
    "android.graphics.HardwareRenderer.",
    "android.graphics.RenderProxy.",
    "android.view.ThreadedRenderer.",
    "android.view.ViewRootImpl.",
    "android.view.WindowManagerGlobal.addView",
    "android.view.WindowManagerImpl.addView",
)
RENDER_NATIVE = ("nCreateProxy", "nSyncAndDrawFrame", "nSetStopped", "destroyHardwareRenderer")


def classify(text, pkg):
    m = re.search(r"----- pid (\d+) at", text)
    pid = m.group(1) if m else "?"
    # main 线程那一段：从 '"main"' 起到下一个空行
    i = text.find('"main" prio=')
    if i < 0:
        return pid, "unknown", "no main thread"
    block = text[i:]
    block = block[:block.find("\n\n")] if "\n\n" in block else block
    frames = [l.strip()[3:] for l in block.split("\n") if l.strip().startswith("at ")]
    if not frames:
        return pid, "unknown", "no frames"
    if any(f.startswith(pkg) or ("io.github.deserthouse" in f) for f in frames):
        return pid, "app", frames[0]
    top = frames[:3]
    if all(f.startswith(RENDER_PREFIXES) for f in top):
        native = re.search(r"at (android\.graphics\.HardwareRenderer\.\w+|android\.view\.ThreadedRenderer\.\w+)\(Native method\)", block)
        return pid, "render", (native.group(1) if native else top[0])
    return pid, "app", frames[0]


def main():
    d, pkg = sys.argv[1], sys.argv[2]
    counts = {"app": 0, "render": 0, "unknown": 0}
    seen = set()
    for name in sorted(os.listdir(d)):
        p = os.path.join(d, name)
        if not os.path.isfile(p) or os.path.getsize(p) == 0:
            continue
        try:
            text = io.open(p, encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        for m in re.finditer(r"----- pid (\d+) at.*?\nCmd line: ([^\n]*)", text):
            if m.group(2).strip() != pkg:
                continue
            # 一个进程可能在同一份文件里出现多次（多次采样）：逐段分类
            start = m.start()
            nxt = text.find("----- pid ", start + 10)
            seg = text[start:nxt if nxt > 0 else len(text)]
            pid, cls, top = classify(seg, pkg)
            key = (name, pid, cls, top)
            if key in seen:
                continue
            seen.add(key)
            counts[cls] += 1
            print("%s\tpid=%s\t%s\t%s" % (name, pid, cls, top))
    print("app=%d render=%d unknown=%d" % (counts["app"], counts["render"], counts["unknown"]))
    return 1 if counts["app"] or counts["unknown"] else 0


if __name__ == "__main__":
    sys.exit(main())
