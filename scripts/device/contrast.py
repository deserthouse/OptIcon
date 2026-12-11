"""截图里某个标签的文字与底色的对比度（WCAG，sRGB 相对亮度）。

用法：python contrast.py <截图.png> <ui.xml> <标签文字的正则> [下限=4.5]
界面树里文字（或 content-desc）整体匹配正则的每个节点，在截图上取它的外框：
  底色 = 框内最常见的颜色；字形实心色 = 与底色亮度差最大的那一小撮像素（2%）的中位色。
每个节点输出一行，最后一行是最低值；最低值低于下限时退出 1，找不到节点退出 2。
取样法在 2026-12-11 的发布包上做过阳性对照：旧版「Adaptive」标签量出来 2.90∶1，与审查报告一致。
"""
import os
import sys
import warnings
from collections import Counter

from PIL import Image

warnings.filterwarnings("ignore", category=DeprecationWarning)   # getdata 在 Pillow 14 改名；两边的解释器都要能跑
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nodebox  # noqa: E402


def luminance(c):
    def ch(v):
        v /= 255.0
        return v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4
    return 0.2126 * ch(c[0]) + 0.7152 * ch(c[1]) + 0.0722 * ch(c[2])


def contrast(a, b):
    la, lb = luminance(a), luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)


def measure(im, box):
    px = list(im.crop((box["l"], box["t"], box["r"], box["b"])).convert("RGB").getdata())
    bg = Counter(px).most_common(1)[0][0]
    far = sorted(px, key=lambda p: -abs(luminance(p) - luminance(bg)))[: max(20, len(px) // 50)]
    mid = len(far) // 2
    fg = tuple(sorted(c[i] for c in far)[mid] for i in range(3))
    return bg, fg


def main():
    shot, xml, label = sys.argv[1], sys.argv[2], sys.argv[3]
    floor = float(sys.argv[4]) if len(sys.argv) > 4 else 4.5
    im = Image.open(shot)
    hits = [n for n, _ in nodebox.nodes_with_ancestors(nodebox.io_read(xml)) if nodebox.matches(n, label)]
    if not hits:
        print("no node with text %r" % label)
        sys.exit(2)
    worst = None
    for n in hits:
        bg, fg = measure(im, n)
        ratio = contrast(bg, fg)
        worst = ratio if worst is None else min(worst, ratio)
        print("%d,%d,%d,%d bg #%02X%02X%02X glyph #%02X%02X%02X -> %.2f:1" % (
            (n["l"], n["t"], n["r"], n["b"]) + bg + fg + (ratio,)))
    print("min %.2f:1 (floor %.1f)" % (worst, floor))
    sys.exit(0 if worst >= floor else 1)


if __name__ == "__main__":
    main()
