"""图标包目录的已知答案（设备验证套件 d20 / d31 用）。

用法：python packfilter.py <aapt2 dump xmltree 的输出（appfilter）> <目标应用的包名> <目标应用的名字>
        [<aapt2 dump xmltree 的输出（xml/drawable）> <aapt2 dump resources 的输出>]
        aapt2 dump xmltree --file <资源在包里的路径> <图标包.apk>；aapt2 dump resources <图标包.apk>
输出一行（供 eval）：
  icons=<图标数> mappings=<映射数> query=<查询词> drawable=<图标名> k=<它的映射数>
  dir_only=<只在分类目录里的图标数> dir_unresolved=<分类目录里解析不到资源、也没映射的名字数>
  categories=<分类数> first_category=<第一个分类的标题（带 shell 引号）> first_count=<它的图标数>
  fold_n=<查询 settings 时「更多组件匹配」一组的枚数> settings_n=<查询 settings 的命中总数>
  similar_n=<「名称相近」一段的枚数（名字里含本应用的名或包名的最后一段）>

与 IconPackEngine.buildCatalogue / PackSearch 同一套规则：
  图标数 = 不同 drawable 的个数：appfilter 里的全部（哪怕解析不到资源）∪ 分类目录里解析得到资源的；
  映射数 = 不同的 (drawable, component) 对数（只来自 appfilter）；
  分类数 = 至少有一枚图标的分类；分类的图标数 = 它列出的名字里在并集里的（去重）；
  查询词从「被多个 component 引用的图标」里挑：按搜索规则只命中这一个图标的那个（类名部分，
  只有小写字母、数字、点、下划线——adb input text 打得进去）。挑不出来时 query 留空、退出码 3，
  场景里把那一项记成没法判断，不凭空通过。
"""
import io
import re
import shlex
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


def parse_directory(path):
    """xml/drawable 的 aapt2 dump xmltree → [(分类标题, [图标名])]。名字写成 drawable 属性或文本（T: '…'）都认。"""
    cats, title, names, in_item = [], None, None, False
    for line in io.open(path, encoding="utf-8", errors="replace"):
        s = line.strip()
        if s.startswith("E: "):
            in_item = False
            if s.startswith("E: category"):
                if names:
                    cats.append((title or "", names))
                title, names = None, []
            elif s.startswith("E: item") and names is not None:
                in_item = True
            continue
        if in_item:
            m = re.match(r'A: (?:\S+:)?drawable="([^"]*)"', s) or re.match(r"T: '(.*)'( \(Raw: .*\))?$", s)
            if m and m.group(1) not in names:
                names.append(m.group(1))
        elif s.startswith("A: "):
            m = re.match(r'A: (?:\S+:)?title="([^"]*)"', s)
            if m:
                title = m.group(1)
    if names:
        cats.append((title or "", names))
    return cats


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


def name_hit(name, q):
    """名字这一侧的命中：含 q（NAME / EXACT），或 q 是名字的子序列且至少 3 个字符（LOOSE）。"""
    d = name.lower()
    return q in d or (len(q) >= 3 and subseq(d, q))


def only_hit(by_drawable, extra_names, draw, q, target_pkg, app_label):
    """q 是否只命中 draw 这一个图标（PackSearch.search 的规则）。APP 组只在查询词说的是本应用时才多收名称相近的图标。"""
    pkg_seg = target_pkg.rsplit(".", 1)[-1].lower()
    label = app_label.lower().replace(" ", "")
    hints = [h for h in (pkg_seg, label) if len(h) >= 3]
    targets_app = len(q) >= 3 and (q in label or q in target_pkg.lower() or any(h in q for h in hints))
    for d, comps in by_drawable.items():
        if d == draw:
            continue
        if name_hit(d, q) or any(q in c.lower() for c in comps) or (targets_app and any(h in d.lower() for h in hints)):
            return False
    for d in extra_names:
        if name_hit(d, q) or (targets_app and any(h in d.lower() for h in hints)):
            return False
    return q in draw.lower() or any(q in c.lower() for c in by_drawable[draw])


def pick_query(by_drawable, extra_names, target_pkg, app_label):
    query = drawable = ""
    k = 0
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
            if only_hit(by_drawable, extra_names, draw, q, target_pkg, app_label):
                cand = (len(q), -len(comps), q, draw, len(comps))
                if best is None or cand < best:
                    best = cand
                break
    if best:
        query, drawable, k = best[2], best[3], best[4]
    return query, drawable, k


def fold_count(by_drawable, q):
    """查询 q 时「更多组件匹配」一组的枚数：component 里含 q、名字里不含 q（PackSearch 的 COMPONENT 组；
    查询词与本应用无关时 APP 组不会出现）。"""
    n = 0
    for draw, comps in by_drawable.items():
        d = draw.lower()
        cs = [c.lower() for c in comps]
        if d == q or q in cs or q in d:
            continue
        if any(q in c for c in cs):
            n += 1
    return n


def hits(by_drawable, union, q):
    """查询 q 的命中总数（PackSearch.search 的全部组）：名字命中（含 / 子序列），或任一 component 含 q。"""
    return sum(1 for d in union if name_hit(d, q) or any(q in c.lower() for c in by_drawable.get(d, [])))


def main():
    path, target_pkg, app_label = sys.argv[1], sys.argv[2], sys.argv[3]
    by_drawable = aggregate(parse(path))
    f_names = set(by_drawable)
    dir_only = dir_unresolved = 0
    categories = 0
    first_category = first_count = ""
    extra_names = []
    union = set(f_names)
    if len(sys.argv) > 4:
        cats = parse_directory(sys.argv[4])
        resources = set(re.findall(r"\bdrawable/(\S+)", io.open(sys.argv[5], encoding="utf-8", errors="replace").read()))
        dir_names = set()
        for _, names in cats:
            dir_names.update(names)
        resolvable = dir_names & resources
        union = f_names | resolvable
        dir_only = len(resolvable - f_names)
        dir_unresolved = len(dir_names - resources - f_names)
        extra_names = sorted(resolvable - f_names)
        for title, names in cats:
            kept = [n for n in names if n in union]
            if kept:
                categories += 1
                if not first_category:
                    first_category, first_count = title, len(kept)
    icons, mappings = len(union), sum(len(c) for c in by_drawable.values())
    query, drawable, k = pick_query(by_drawable, extra_names, target_pkg, app_label)
    print("icons=%d mappings=%d query=%s drawable=%s k=%d dir_only=%d dir_unresolved=%d categories=%d "
          "first_category=%s first_count=%s fold_n=%d settings_n=%d similar_n=%d" % (
              icons, mappings, query, drawable, k, dir_only, dir_unresolved, categories,
                  shlex.quote(first_category), first_count, fold_count(by_drawable, "settings"),
              hits(by_drawable, union, "settings"),
              len(similar(set(union), by_drawable, target_pkg, app_label))))


def similar(union, by_drawable, target_pkg, app_label):
    """「名称相近」一段：没映射到本应用、名字里含提示词（包名最后一段 / 应用名，都至少 3 个字符）的图标。"""
    pkg_seg = target_pkg.rsplit(".", 1)[-1].lower()
    label = app_label.lower().replace(" ", "")
    hints = [h for h in (pkg_seg, label) if len(h) >= 3]
    return sorted(d for d in union
                  if not any(c.startswith("ComponentInfo{" + target_pkg + "/") for c in by_drawable.get(d, []))
                  and any(h in d.lower() for h in hints))
    return 0 if query else 3


if __name__ == "__main__":
    sys.exit(main())
