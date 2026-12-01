"""图标包 appfilter.xml 的已知答案（设备验证套件 d20 用）。

用法：python packfilter.py <aapt2 dump xmltree 的输出> <目标应用的包名> <目标应用的名字>
        aapt2 dump xmltree --file res/xml/appfilter.xml <图标包.apk> > 输出
输出一行：icons=<图标数> mappings=<映射数> query=<查询词> drawable=<图标名> k=<它的映射数>

与 IconPackEngine.aggregatePackIcons / sortPackIcons 同一套规则：
  图标数 = 不同 drawable 的个数；映射数 = 不同的 (drawable, component) 对数。
  查询词从「被多个 component 引用的图标」里挑：按应用的匹配规则只命中这一个图标的那个（类名部分，
  只有小写字母、数字、点、下划线——adb input text 打得进去）。挑不出来时 query 留空、退出码 3，
  场景里把那一项记成没法判断，不凭空通过。
"""
import io
import re
import sys


def parse(path):
    """aapt2 dump xmltree 的输出 → [(component, drawable)]；只收带 drawable 的 <item>。"""
    entries, comp, draw, in_item = [], None, None, False

    def flush():
        if in_item and draw is not None:
            entries.append((comp or "", draw))

    for line in io.open(path, encoding="utf-8", errors="replace"):
        s = line.strip()
        if s.startswith("E: "):
            flush()
            in_item, comp, draw = s.startswith("E: item"), None, None
        elif in_item and s.startswith("A: "):
            m = re.match(r'A: (?:\S+:)?component="([^"]*)"', s)
            if m:
                comp = m.group(1)
            m = re.match(r'A: (?:\S+:)?drawable="([^"]*)"', s)
            if m:
                draw = m.group(1)
    flush()
    return entries


def aggregate(entries):
    by_drawable = {}
    for comp, draw in entries:
        comps = by_drawable.setdefault(draw, [])
        if comp not in comps:
            comps.append(comp)
    return by_drawable


def subseq(s, q):
    i = 0
    for ch in s:
        if i < len(q) and ch == q[i]:
            i += 1
    return i == len(q)


def matches(comps, drawable, q, targets_app, pkg_hint, label_hint):
    d = drawable.lower()
    cs = [c.lower() for c in comps]
    if d == q or q in cs:
        return True
    if d.startswith(q) or any(c.startswith(q) for c in cs):
        return True
    if q in d or any(q in c for c in cs):
        return True
    if targets_app and (pkg_hint in d or label_hint in d):
        return True
    return len(q) >= 3 and subseq(d, q)


def main():
    path, target_pkg, app_label = sys.argv[1], sys.argv[2], sys.argv[3]
    by_drawable = aggregate(parse(path))
    icons, mappings = len(by_drawable), sum(len(c) for c in by_drawable.values())
    pkg_seg = target_pkg.rsplit(".", 1)[-1].lower()
    label = app_label.lower().replace(" ", "")
    pkg_hint = pkg_seg if len(pkg_seg) >= 3 else ""
    label_hint = label if len(label) >= 3 else ""
    query = drawable = ""
    k = 0
    # 每个图标一段小写文本（名字 + 全部 component）：候选词只许出现在一段里
    blobs = {d: (d.lower() + "\n" + "\n".join(c.lower() for c in cs)) for d, cs in by_drawable.items()}
    names = [d.lower() for d in by_drawable]
    best = None
    tried = 0
    # 被多个 component 引用的图标里，挑查询词最短的（打字快、不易错）；一样短时映射多的优先
    for draw, comps in sorted(by_drawable.items(), key=lambda kv: -len(kv[1])):
        if len(comps) < 2 or tried >= 400 or (best and best[0] <= 22):
            break
        for comp in comps[:40]:
            m = re.match(r'ComponentInfo\{[^/]*/([^}]*)\}', comp)
            if not m:
                continue
            q = m.group(1).lower()
            if not re.match(r"^[a-z0-9_.]{6,}$", q):
                continue
            tried += 1
            if sum(1 for blob in blobs.values() if q in blob) != 1 or q not in blobs[draw]:
                continue
            targets_app = len(q) >= 3 and (
                q in label or (bool(label_hint) and label_hint in q)
                or q in target_pkg.lower() or (bool(pkg_hint) and pkg_hint in q))
            if targets_app and any(pkg_hint in n or label_hint in n for n in names if n != draw.lower()):
                continue
            # 子序列匹配只对图标名做：别的图标名要是含这个查询词的子序列，也会被搜出来
            if any(subseq(n, q) for n in names if n != draw.lower()):
                continue
            cand = (len(q), -len(comps), q, draw, len(comps))
            if best is None or cand < best:
                best = cand
            break
    if best:
        query, drawable, k = best[2], best[3], best[4]
    print("icons=%d mappings=%d query=%s drawable=%s k=%d" % (icons, mappings, query, drawable, k))
    return 0 if query else 3


if __name__ == "__main__":
    sys.exit(main())
