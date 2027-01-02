"""界面树（uiautomator dump）的几种查找，find.py / pick.py 之外、批 W 的场景要用的几条。

用法：
  python uinode.py text <ui.xml> <正则>          第一个文字或 content-desc 整体匹配正则的节点 → 输出它（没有则退出 1）
  python uinode.py enabled <ui.xml> <文字>       这段文字所在的控件能不能点 → 输出 true / false（没有这个节点退出 2）。
                                                 按钮里的文字节点自己永远是可用的；不可用记在它外面那层
                                                 clickable=true 的节点上（这台设备写成 enable="false"）
  python uinode.py firstheading <ui.xml> <标题文字> 选图网格里最靠上的那个段标题（文字形如「… · 12」）必须是它 → 输出 ok；不是时输出实际那个，退出 1
  python uinode.py headerrow <ui.xml> <标题文字> 选图网格的段标题：占满一行（宽度不小于最右沿的 60%——一排三格时一格约 30%）、
                                                 只占一行（高度不超过 70px）→ 输出 "ok 宽 高"；不满足时输出原因，退出 1
  python uinode.py gridheader <ui.xml> <标题文字> 底部弹层里网格的分组标题：这一行里没有格子（标题占满整行）、
                                                 标题只占一行、宽度不小于它下面那一排格子 → 输出 "ok x y"
                                                 （标题下方第一个格子的中心）；不满足时输出原因，退出 1
"""
import io
import re
import sys
import xml.etree.ElementTree as ET


def nodes(xml):
    out = []
    for m in re.finditer(r"<node [^>]*>", xml):
        n = m.group(0)
        g = lambda k: (re.search(k + r'="([^"]*)"', n) or [None, ""])[1]
        b = [int(x) for x in re.findall(r"\d+", g("bounds"))]
        if len(b) == 4:
            out.append({"l": b[0], "t": b[1], "r": b[2], "b": b[3], "text": g("text"), "desc": g("content-desc"),
                        "clickable": g("clickable") == "true", "enabled": g("enabled") != "false"})
    return out


def cmd_text(xml, pattern):
    rx = re.compile(pattern)
    for n in nodes(xml):
        if (n["text"] and rx.fullmatch(n["text"])) or (n["desc"] and rx.fullmatch(n["desc"])):
            print(n["text"] or n["desc"])
            return 0
    return 1


def cmd_enabled(xml, text):
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return 2
    parents = {c: p for p in root.iter() for c in p}

    def state(n):
        return n.get("enabled", n.get("enable", "true")) != "false"

    for n in root.iter("node"):
        if n.get("text") == text or n.get("content-desc") == text:
            cur = n
            while cur is not None and cur.get("clickable") != "true":
                cur = parents.get(cur)
            print("true" if state(cur if cur is not None else n) else "false")
            return 0
    return 2


def cmd_firstheading(xml, title):
    rx = re.compile(r".+ · \d+")
    heads = [n for n in nodes(xml) if rx.fullmatch(n["text"]) or rx.fullmatch(n["desc"])]
    if not heads:
        print("no section heading on screen")
        return 1
    first = min(heads, key=lambda n: n["t"])
    got = first["text"] or first["desc"]
    if got != title:
        print("first heading is %r" % got)
        return 1
    print("ok")
    return 0


def cmd_headerrow(xml, title):
    ns = nodes(xml)
    heads = [n for n in ns if n["text"] == title]
    if not heads:
        print("header %r not on screen" % title)
        return 1
    h = heads[0]
    right = max(n["r"] for n in ns)   # 屏幕内容宽度：最靠右的那个节点的右沿
    w = h["r"] - h["l"]
    if h["b"] - h["t"] > 70:
        print("header wraps: height %dpx" % (h["b"] - h["t"]))
        return 1
    if right > 0 and w < right * 0.6:
        print("header is narrow: %dpx of %d" % (w, right))
        return 1
    print("ok %d %d" % (w, h["b"] - h["t"]))
    return 0


def cmd_gridheader(xml, title):
    ns = nodes(xml)
    heads = [n for n in ns if n["text"] == title]
    if not heads:
        print("header %r not on screen" % title)
        return 1
    h = heads[0]
    if h["b"] - h["t"] > 70:
        print("header wraps: height %dpx" % (h["b"] - h["t"]))
        return 1
    # 格子：能点、没有文字、边长都不超过 300px（整屏的遮罩与弹层本身不算）
    cells = [n for n in ns if n["clickable"] and not n["text"] and not n["desc"]
             and n["r"] - n["l"] <= 300 and n["b"] - n["t"] <= 300]
    # 标题这一项占的纵向范围：文字上方 16dp、下方 8dp 的留白（密度 2.625 px/dp → 42px / 21px），各留 2px 余量。
    # 标题不占满整行时，同一行里的格子与这段范围必然重叠（格子跟着行顶对齐，高度 ≥ 48dp）；
    # 上一行的格子结束在行顶上方、下一行的格子从标题下方开始，都不会重叠
    top, bottom = h["t"] - 40, h["b"] + 19
    sharing = [c for c in cells if c["t"] < bottom and c["b"] > top]
    if sharing:
        print("%d cell(s) share the header's row: first at x=%d..%d y=%d..%d" % (
            len(sharing), sharing[0]["l"], sharing[0]["r"], sharing[0]["t"], sharing[0]["b"]))
        return 1
    below = [c for c in cells if c["t"] >= h["b"]]
    if not below:
        print("no cell below the header")
        return 1
    # 占满整行的标题，它的节点左右端与格子那几排的左右端对齐；只占一格的标题比这一排窄
    top = min(c["t"] for c in below)
    row = [c for c in below if c["t"] <= top + 20]
    if h["l"] > min(c["l"] for c in row) or h["r"] < max(c["r"] for c in row):
        print("header is narrower than the grid: %d..%d, cells %d..%d" % (
            h["l"], h["r"], min(c["l"] for c in row), max(c["r"] for c in row)))
        return 1
    c = min(below, key=lambda n: (n["t"], n["l"]))
    print("ok %d %d" % ((c["l"] + c["r"]) // 2, (c["t"] + c["b"]) // 2))
    return 0


def main():
    cmd, xml = sys.argv[1], sys.argv[2]
    with io.open(xml, encoding="utf-8", errors="replace") as f:
        s = f.read()
    if cmd == "text":
        return cmd_text(s, sys.argv[3])
    if cmd == "enabled":
        return cmd_enabled(s, sys.argv[3])
    if cmd == "gridheader":
        return cmd_gridheader(s, sys.argv[3])
    if cmd == "headerrow":
        return cmd_headerrow(s, sys.argv[3])
    if cmd == "firstheading":
        return cmd_firstheading(s, sys.argv[3])
    print("unknown command: %s" % cmd)
    return 2


if __name__ == "__main__":
    sys.exit(main())
