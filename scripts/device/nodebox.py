"""界面树（uiautomator dump）里按正则找节点、取外框。find.py 只按原样比对文字、只给中心点；几何断言要外框、要正则、
要还原转义（「Save & leave」在界面树里写的是「Save &amp; leave」）。

用法：
  python nodebox.py box <ui.xml> <正则> [第几个=0] [click]
      正则与节点的 text 或 content-desc 整体匹配 → 输出 "左 上 右 下"。带 click 时取它（或最近的祖先）里
      clickable="true" 的那一层的外框（按钮里的文字所在的控件）；没有可点的祖先就取它自己。没有匹配退出 1
  python nodebox.py list <ui.xml> <正则>
      每个匹配一行："左 上 右 下 clickable text"（全部匹配，按文档顺序）
  python nodebox.py beside <ui.xml> <锚点文字> <要找的文字>
      锚点（文字与它相同的第一个节点）右侧、同一行里，文字或读屏描述与要找的文字相同的第一个节点 →
      输出它的文字。顶栏的版本徽章这样取：列表里别处出现同样的字不算。没有 → 退出 1
"""
import html
import re
import sys


def nodes_with_ancestors(xml):
    """按文档顺序产出 (节点, 祖先链)。"""
    stack, out = [], []
    for m in re.finditer(r"<node [^>]*>|</node>", xml):
        tok = m.group(0)
        if tok.startswith("</"):
            if stack:
                stack.pop()
            continue
        g = lambda k: (re.search(k + r'="([^"]*)"', tok) or [None, ""])[1]
        b = [int(x) for x in re.findall(r"-?\d+", g("bounds"))]   # 伸到屏幕外的节点外框带负号
        if len(b) != 4:
            continue
        n = {"l": b[0], "t": b[1], "r": b[2], "b": b[3], "text": g("text"), "desc": g("content-desc"),
             "clickable": g("clickable") == "true"}
        out.append((n, list(stack)))
        stack.append(n)
    return out


def matches(node, pattern):
    return bool(re.fullmatch(pattern, node["text"]) or re.fullmatch(pattern, node["desc"]))


def beside(xml, anchor, want):
    nodes = [n for n, _ in nodes_with_ancestors(html.unescape(io_read(xml)))]
    a = next((n for n in nodes if n["text"] == anchor), None)
    if a is not None:
        for n in nodes:
            mid = (n["t"] + n["b"]) / 2
            if n["l"] >= a["r"] and a["t"] <= mid <= a["b"] and want in (n["text"], n["desc"]):
                print(n["text"])
                return
    sys.exit(1)


def main():
    mode, xml, pattern = sys.argv[1], sys.argv[2], sys.argv[3]
    if mode == "beside":
        beside(xml, pattern, sys.argv[4])
        return
    hits = [(n, chain) for n, chain in nodes_with_ancestors(html.unescape(io_read(xml))) if matches(n, pattern)]
    if mode == "list":
        for n, _ in hits:
            print("%d %d %d %d %s %s" % (n["l"], n["t"], n["r"], n["b"], "click" if n["clickable"] else "-", n["text"] or n["desc"]))
        sys.exit(0 if hits else 1)
    nth = int(sys.argv[4]) if len(sys.argv) > 4 and sys.argv[4] != "click" else 0
    if len(hits) <= nth:
        sys.exit(1)
    n, chain = hits[nth]
    if len(sys.argv) > 4 and sys.argv[-1] == "click":
        for cand in [n] + list(reversed(chain)):
            if cand["clickable"]:
                n = cand
                break
    print("%d %d %d %d" % (n["l"], n["t"], n["r"], n["b"]))


def io_read(path):
    return open(path, encoding="utf-8", errors="replace").read()


if __name__ == "__main__":
    main()
