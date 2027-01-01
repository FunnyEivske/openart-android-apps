#!/usr/bin/env python3
"""Generates per-app Android Adaptive Icons with Android 13+ Material You
`<monochrome>` 2-tone system-theme support for all 16 ArtCraft Android apps.

Outputs inside `branding/icons/<app_id>/`:
  - `ic_launcher_foreground.png`  (432x432 RGBA, transparent bg, 66% safe zone)
  - `ic_launcher_monochrome.png`  (432x432 RGBA, pure #FFFFFF on transparent bg)
  - `ic_launcher.png`             (192x192 RGBA, legacy rounded-square badge)
  - `colors.json`                 ({monogram, accent, dark_bg})
"""

from __future__ import annotations

import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

APP_ICON_SPECS: dict[str, tuple[str, str, str]] = {
    "photocraft": ("Pc", "#38bdf8", "#0b1c26"),
    "vectorcraft": ("Vc", "#f59e0b", "#241808"),
    "anicraft": ("Ac", "#fb7185", "#260f16"),
    "texturecraft": ("Tc", "#14b8a6", "#09201e"),
    "materialcraft": ("Mc", "#84cc16", "#172209"),
    "filmcraft": ("Fc", "#ec4899", "#250d1a"),
    "lightcraft": ("Lc", "#06b6d4", "#081e24"),
    "pdfcraft": ("Pdf", "#ef4444", "#260d0d"),
    "effectcraft": ("Ec", "#a855f7", "#1b0f26"),
    "designcraft": ("Dc", "#e11d48", "#240a12"),
    "figcraft": ("Fg", "#10b981", "#092118"),
    "soundcraft": ("Sc", "#6366f1", "#121329"),
    "cadcraft": ("Cd", "#f97316", "#261408"),
    "wordcraft": ("Wc", "#2563eb", "#0c1529"),
    "deckcraft": ("Dk", "#ea580c", "#261208"),
    "gridcraft": ("Gc", "#16a34a", "#0a2112"),
}

FONT_CANDIDATES = [
    "/usr/share/fonts/liberation/LiberationSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
    "/usr/share/fonts/TTF/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
]


def load_font(size: int) -> ImageFont.FreeTypeFont:
    for path in FONT_CANDIDATES:
        if Path(path).is_file():
            return ImageFont.truetype(path, size=size)
    raise SystemExit("ERROR: No bold sans-serif TTF font found for icon generation.")


def hex_to_rgba(hex_color: str, alpha: int = 255) -> tuple[int, int, int, int]:
    h = hex_color.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), alpha)


def draw_centered_text(
    draw: ImageDraw.ImageDraw,
    text: str,
    center: tuple[float, float],
    font: ImageFont.FreeTypeFont,
    fill: tuple[int, int, int, int],
) -> None:
    bbox = draw.textbbox((0, 0), text, font=font)
    tw = bbox[2] - bbox[0]
    th = bbox[3] - bbox[1]
    x = center[0] - tw / 2 - bbox[0]
    y = center[1] - th / 2 - bbox[1]
    draw.text((x, y), text, font=font, fill=fill)


def render_supersampled(size: int, draw_fn) -> Image.Image:
    scale = 2
    hi = Image.new("RGBA", (size * scale, size * scale), (0, 0, 0, 0))
    draw = ImageDraw.Draw(hi)
    draw_fn(draw, size * scale, scale)
    return hi.resize((size, size), resample=Image.Resampling.LANCZOS)


def generate_icon_set(out_dir: Path, monogram: str, accent: str, dark_bg: str) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    accent_rgba = hex_to_rgba(accent)
    dark_rgba = hex_to_rgba(dark_bg)
    white_rgba = (255, 255, 255, 255)

    font_fg_size = 112 if len(monogram) > 2 else 144
    font_legacy_size = 66 if len(monogram) > 2 else 88

    # 1. Adaptive foreground (432x432, transparent bg, strictly inside 66% safe zone)
    def draw_fg(d: ImageDraw.ImageDraw, s: int, sc: int) -> None:
        c = s / 2
        half = 112 * sc
        d.rounded_rectangle(
            [c - half, c - half, c + half, c + half],
            radius=42 * sc,
            outline=accent_rgba,
            width=8 * sc,
        )
        draw_centered_text(d, monogram, (c, c), load_font(font_fg_size * sc), accent_rgba)

    fg = render_supersampled(432, draw_fg)
    fg.save(out_dir / "ic_launcher_foreground.png", "PNG")

    # 2. Android 13+ Material You <monochrome> (432x432, pure #FFFFFF on transparent bg)
    def draw_mono(d: ImageDraw.ImageDraw, s: int, sc: int) -> None:
        c = s / 2
        half = 112 * sc
        d.rounded_rectangle(
            [c - half, c - half, c + half, c + half],
            radius=42 * sc,
            outline=white_rgba,
            width=8 * sc,
        )
        draw_centered_text(d, monogram, (c, c), load_font(font_fg_size * sc), white_rgba)

    mono = render_supersampled(432, draw_mono)
    # Guarantee pure #FFFFFF RGB everywhere alpha > 0 so system 2-tone tinting is exact.
    r, g, b, a = mono.split()
    white_layer = Image.new("L", mono.size, 255)
    mono_clean = Image.merge("RGBA", (white_layer, white_layer, white_layer, a))
    mono_clean.save(out_dir / "ic_launcher_monochrome.png", "PNG")

    # 3. Legacy fallback icon (192x192, rounded-square tinted badge matching Hub AppTile)
    def draw_legacy(d: ImageDraw.ImageDraw, s: int, sc: int) -> None:
        pad = 10 * sc
        d.rounded_rectangle(
            [pad, pad, s - pad, s - pad],
            radius=42 * sc,
            fill=dark_rgba,
            outline=accent_rgba,
            width=7 * sc,
        )
        draw_centered_text(d, monogram, (s / 2, s / 2), load_font(font_legacy_size * sc), accent_rgba)

    legacy = render_supersampled(192, draw_legacy)
    legacy.save(out_dir / "ic_launcher.png", "PNG")

    (out_dir / "colors.json").write_text(
        json.dumps({"monogram": monogram, "accent": accent, "dark_bg": dark_bg}, indent=2) + "\n",
        encoding="utf-8",
    )


def main() -> None:
    root = Path(__file__).resolve().parent.parent
    icons_root = root / "branding" / "icons"
    for app_id, (monogram, accent, dark_bg) in APP_ICON_SPECS.items():
        generate_icon_set(icons_root / app_id, monogram, accent, dark_bg)
    print(f"Generated Adaptive + Material You monochrome icon sets for {len(APP_ICON_SPECS)} apps in {icons_root}.")


if __name__ == "__main__":
    main()
