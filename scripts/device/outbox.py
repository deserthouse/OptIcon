"""看一张烘焙产物（PNG）的落位（设备验证套件 d18 / d19 用）：画布尺寸、可见像素的包围盒、中心、长短边、宽高比。

用法：python scripts/device/outbox.py <png> [--size WxH] [--center X Y 容差] [--long N 容差]
                                    [--square 容差] [--side N 容差] [--max-coverage 比例]
  --size    画布必须正好是这个尺寸
  --center  包围盒的中心与 (X, Y) 相差不超过容差（像素，四舍五入前比较）
  --long    包围盒的长边等于 N（± 容差）
  --square  包围盒的宽与高相差不超过容差（没有被拉伸）
  --side    包围盒的宽、高都等于 N（± 容差）
  --max-coverage  可见像素占整张画布的比例不超过它（0.7 = 七成）：实心方块、实心圆盘这类一眼就不对的产物过不了
可见 = alpha > 32（与归一化取内容包围盒的阈值相同）。退出码 0 = 全部满足；1 = 有一条不满足；2 = 文件读不了。
输出一行：画布、包围盒、中心、长短边、比例，以及不满足的项。
"""
import sys

from PIL import Image


def main():
    path = sys.argv[1]
    args = sys.argv[2:]

    def opt(name, count):
        if name in args:
            i = args.index(name)
            return [float(v) if "." in v else int(v) for v in args[i + 1:i + 1 + count]]
        return None

    size = [int(v) for v in args[args.index("--size") + 1].lower().split("x")] if "--size" in args else None
    center = opt("--center", 3)
    long_side = opt("--long", 2)
    square = opt("--square", 1)
    side = opt("--side", 2)
    max_cov = opt("--max-coverage", 1)
    try:
        with open(path, "rb") as f:
            head = f.read(8)
        assert head == b"\x89PNG\r\n\x1a\n", "not a PNG file"
        img = Image.open(path)
        img.load()
    except Exception as e:  # noqa: BLE001 - 任何读不出都算 2
        print("unreadable: %s" % e)
        return 2
    w, h = img.size
    box = img.convert("RGBA").getchannel("A").point(lambda a: 255 if a > 32 else 0).getbbox()
    problems = []
    if box is None:
        print("%dx%d bbox=none; nothing visible" % (w, h))
        return 1
    l, t, r, b = box            # PIL 的右、下边是开区间
    visible = sum(1 for v in img.convert("RGBA").getchannel("A").tobytes() if v > 32)   # alpha 通道每个像素一字节
    coverage = visible / float(w * h)
    bw, bh = r - l, b - t
    cx, cy = (l + r) / 2.0, (t + b) / 2.0
    longest, shortest = max(bw, bh), min(bw, bh)
    if size and (w, h) != (size[0], size[1]):
        problems.append("canvas is %dx%d, want %dx%d" % (w, h, size[0], size[1]))
    if center and (abs(cx - center[0]) > center[2] or abs(cy - center[1]) > center[2]):
        problems.append("center is (%.1f, %.1f), want (%d, %d) +- %d" % (cx, cy, center[0], center[1], center[2]))
    if long_side and abs(longest - long_side[0]) > long_side[1]:
        problems.append("long side is %d, want %d +- %d" % (longest, long_side[0], long_side[1]))
    if square and abs(bw - bh) > square[0]:
        problems.append("box is %dx%d, not square (+- %d)" % (bw, bh, square[0]))
    if side and (abs(bw - side[0]) > side[1] or abs(bh - side[0]) > side[1]):
        problems.append("box is %dx%d, want %d +- %d on both sides" % (bw, bh, side[0], side[1]))
    if max_cov and coverage > max_cov[0]:
        problems.append("%.0f%% of the canvas is visible, want at most %.0f%% (a solid block?)" % (coverage * 100, max_cov[0] * 100))
    print("%dx%d bbox=(%d,%d,%d,%d) box=%dx%d center=(%.1f,%.1f) long=%d short=%d ratio=%.3f coverage=%.0f%%%s" % (
        w, h, l, t, r, b, bw, bh, cx, cy, longest, shortest, (shortest / longest) if longest else 0.0, coverage * 100,
        ("; " + "; ".join(problems)) if problems else ""))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
