"""把图标母图生成 README 用的两档 PNG。

## 历史

本脚本原先负责把 Android **自适应图标（矢量 XML）** 渲染成 PNG，
因为 README 里直接引用 `ic_launcher.xml` 会让浏览器显示破图。
v1.19.0 起应用图标换成了位图，那条路径已不存在，脚本随之改写。

## 现在的做法

- 母图：`assets/icon-master.png`（1024×1024，无 alpha，量化到 128 色）。
- 产物：`assets/logo-192.png`、`assets/logo-512.png`。
  README 头部引用的是 192 那档。
- 量化：`FASTOCTREE` + 不抖动。图标是大块纯色，量化后肉眼无差，
  体积却从上百 KB 降到几 KB —— README 每拉一次页面都要下载它。

## 换图标时怎么做

1. 换 `app/src/main/res/mipmap-*/ic_launcher_app.png`（五档，应用图标）；
2. 用新图覆盖 `assets/icon-master.png`（建议 1024，纯色图先量化）；
3. 跑一次本脚本，提交 `assets/logo-*.png`；
4. 关于页读的是 `mipmap/ic_launcher_app`，不用改代码。

⚠️ 三处必须同步：应用图标（mipmap）、关于页（Image 组件读 mipmap）、
README（本脚本产出的 assets/logo-*.png）。少一处就会出现
「App 里换了、GitHub 上还是旧图」。
"""

from __future__ import annotations

import argparse
from pathlib import Path

from PIL import Image

SIZES = (192, 512)
QUANTIZE_COLORS = 128
DEFAULT_MASTER = Path(__file__).resolve().parent.parent / "assets" / "icon-master.png"


def render(source: Path, out_dir: Path) -> list[tuple[Path, int]]:
    base = Image.open(source).convert("RGB")
    shortest = min(base.size)
    if shortest < max(SIZES):
        print(f"警告：母图最短边只有 {shortest}px，放大到 {max(SIZES)}px 会变糊")

    results: list[tuple[Path, int]] = []
    for size in SIZES:
        resized = base.resize((size, size), Image.LANCZOS)
        quantized = resized.quantize(
            colors=QUANTIZE_COLORS,
            method=Image.FASTOCTREE,
            dither=Image.NONE,
        )
        target = out_dir / f"logo-{size}.png"
        quantized.save(target, optimize=True)
        results.append((target, target.stat().st_size))
    return results


def main() -> None:
    parser = argparse.ArgumentParser(description="生成 README 用的 logo-192 / logo-512")
    parser.add_argument(
        "--source",
        type=Path,
        default=DEFAULT_MASTER,
        help=f"图标母图，默认 {DEFAULT_MASTER}",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=DEFAULT_MASTER.parent,
        help="输出目录，默认与母图同目录（assets/）",
    )
    args = parser.parse_args()

    if not args.source.is_file():
        raise SystemExit(f"母图不存在：{args.source}")
    args.out_dir.mkdir(parents=True, exist_ok=True)

    for path, size in render(args.source, args.out_dir):
        print(f"{path}  {size} bytes")


if __name__ == "__main__":
    main()
