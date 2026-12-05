import argparse
import math
import os
import re
import shutil
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

WATCHFACE_V2_ID = "167210066"
WATCHFACE_V2_TITLE = "NothingRus V2"
COMPILER_DEFAULT_ID = b"167210065"
GEN2_MAGIC = b"\x5a\xa5\x34\x12"
BIN_OFFSET_DATA = 0x20
BIN_OFFSET_ID = 0x28
BIN_OFFSET_NAME = 0x68
BIN_ID_SLOT_LEN = 64

BASE_DIR = Path(__file__).resolve().parent
FONT_ROUNDED_PATH = r"C:\Windows\Fonts\ARLRDBD.TTF"

W, H = 320, 385
BLACK = (0, 0, 0, 255)
WHITE = (255, 255, 255, 255)
MUTED_LINE = (195, 195, 202, 255)
MUTED_DOT = (70, 70, 76, 255)
TRANSPARENT = (0, 0, 0, 0)

# 5x7 dot-matrix glyphs tuned to Nothing / Apple Watch dot-matrix aesthetic
GLYPHS_5X7 = {
    "0": [
        ".###.",
        "#...#",
        "#..##",
        "#.#.#",
        "##..#",
        "#...#",
        ".###.",
    ],
    "1": [
        "..#..",
        ".##..",
        "#.#..",
        "..#..",
        "..#..",
        "..#..",
        "#####",
    ],
    "2": [
        ".###.",
        "#...#",
        "....#",
        "..##.",
        ".#...",
        "#....",
        "#####",
    ],
    "3": [
        ".###.",
        "#...#",
        "....#",
        "..##.",
        "....#",
        "#...#",
        ".###.",
    ],
    "4": [
        "...#.",
        "..##.",
        ".#.#.",
        "#..#.",
        "#####",
        "...#.",
        "...#.",
    ],
    "5": [
        "#####",
        "#....",
        "#....",
        "####.",
        "....#",
        "#...#",
        ".###.",
    ],
    "6": [
        ".###.",
        "#...#",
        "#....",
        "####.",
        "#...#",
        "#...#",
        ".###.",
    ],
    "7": [
        "#####",
        "....#",
        "...#.",
        "..#..",
        ".#...",
        ".#...",
        ".#...",
    ],
    "8": [
        ".###.",
        "#...#",
        "#...#",
        ".###.",
        "#...#",
        "#...#",
        ".###.",
    ],
    "9": [
        ".###.",
        "#...#",
        "#...#",
        ".####",
        "....#",
        "....#",
        ".###.",
    ],
    "-": [
        ".....",
        ".....",
        ".....",
        "..###",
        ".....",
        ".....",
        ".....",
    ],
    ".": [
        "..",
        "..",
        "..",
        "..",
        "..",
        "##",
        "##",
    ],
    ",": [
        "..",
        "..",
        "..",
        "..",
        "..",
        ".#",
        "#.",
    ],
    ":": [
        "..",
        "##",
        "##",
        "..",
        "##",
        "##",
        "..",
    ],
    "%": [
        "##..#",
        "##.#.",
        "..#..",
        "..#..",
        ".#...",
        "#.##.",
        "#..##",
    ],
    "°": [
        ".##.",
        "#..#",
        "#..#",
        ".##.",
        "....",
        "....",
        "....",
    ],
    " ": [
        "...",
        "...",
        "...",
        "...",
        "...",
        "...",
        "...",
    ],
    "+": [".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."],
    "(": ["...#.", "..#..", ".#...", ".#...", ".#...", "..#..", "...#."],
    ")": [".#...", "..#..", "...#.", "...#.", "...#.", "..#..", ".#..."],
    "/": ["....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."],
    # Latin uppercase A-Z
    "A": [".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "B": ["####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."],
    "C": [".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."],
    "D": ["####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."],
    "E": ["#####", "#....", "#....", "####.", "#....", "#....", "#####"],
    "F": ["#####", "#....", "#....", "####.", "#....", "#....", "#...."],
    "G": [".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."],
    "H": ["#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "I": [".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "J": ["..###", "...#.", "...#.", "...#.", "#..#.", "#..#.", ".##.."],
    "K": ["#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"],
    "L": ["#....", "#....", "#....", "#....", "#....", "#....", "#####"],
    "M": ["#...#", "##.##", "#.#.#", "#...#", "#...#", "#...#", "#...#"],
    "N": ["#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#"],
    "O": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "P": ["####.", "#...#", "#...#", "####.", "#....", "#....", "#...."],
    "Q": [".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"],
    "R": ["####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"],
    "S": [".####", "#....", "#....", ".###.", "....#", "....#", "####."],
    "T": ["#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."],
    "U": ["#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "V": ["#...#", "#...#", "#...#", "#...#", ".#.#.", ".#.#.", "..#.."],
    "W": ["#...#", "#...#", "#...#", "#...#", "#.#.#", "##.##", "#...#"],
    "X": ["#...#", ".#.#.", "..#..", "..#..", "..#..", ".#.#.", "#...#"],
    "Y": ["#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."],
    "Z": ["#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"],
    # Cyrillic uppercase
    "А": [".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "Б": ["#####", "#....", "#....", "####.", "#...#", "#...#", "####."],
    "В": ["####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."],
    "Г": ["#####", "#....", "#....", "#....", "#....", "#....", "#...."],
    "Д": [".###.", ".#.#.", ".#.#.", ".#.#.", "#####", "#...#", "#...#"],
    "Е": ["#####", "#....", "#....", "####.", "#....", "#....", "#####"],
    "З": [".###.", "#...#", "....#", "..##.", "....#", "#...#", ".###."],
    "И": ["#...#", "#..##", "#.#.#", "##..#", "#...#", "#...#", "#...#"],
    "К": ["#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"],
    "М": ["#...#", "##.##", "#.#.#", "#...#", "#...#", "#...#", "#...#"],
    "Н": ["#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "О": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "П": ["#####", "#...#", "#...#", "#...#", "#...#", "#...#", "#...#"],
    "Р": ["####.", "#...#", "#...#", "####.", "#....", "#....", "#...."],
    "С": [".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."],
    "Т": ["#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."],
    "Ч": ["#...#", "#...#", "#...#", ".####", "....#", "....#", "....#"],
    "Я": [".####", "#...#", "#...#", ".####", "..#.#", ".#..#", "#...#"],
}


def dot_glyph_size(ch: str, dot: int, gap: int) -> tuple[int, int]:
    rows = GLYPHS_5X7[ch]
    cols = len(rows[0])
    step = dot + gap
    return cols * step - gap, len(rows) * step - gap


def draw_dot_glyph(
    img: Image.Image,
    x: int,
    y: int,
    ch: str,
    dot: int,
    gap: int,
    color: tuple[int, int, int, int] = WHITE,
) -> tuple[int, int]:
    rows = GLYPHS_5X7[ch]
    draw = ImageDraw.Draw(img)
    step = dot + gap
    for r_idx, row in enumerate(rows):
        for c_idx, cell in enumerate(row):
            if cell == "#":
                px = x + c_idx * step
                py = y + r_idx * step
                draw.rectangle((px, py, px + dot - 1, py + dot - 1), fill=color)
    return dot_glyph_size(ch, dot, gap)


def measure_dot_text(text: str, dot: int, gap: int, char_spacing: int) -> tuple[int, int]:
    if not text:
        return 0, 0
    total_w = 0
    max_h = 0
    for idx, ch in enumerate(text):
        gw, gh = dot_glyph_size(ch, dot, gap)
        total_w += gw
        if idx + 1 < len(text):
            total_w += char_spacing
        max_h = max(max_h, gh)
    return total_w, max_h


def draw_dot_text(
    img: Image.Image,
    x: int,
    y: int,
    text: str,
    dot: int,
    gap: int,
    char_spacing: int,
    color: tuple[int, int, int, int] = WHITE,
) -> tuple[int, int]:
    cur_x = x
    max_h = 0
    for idx, ch in enumerate(text):
        gw, gh = draw_dot_glyph(img, cur_x, y, ch, dot, gap, color)
        cur_x += gw + (char_spacing if idx + 1 < len(text) else 0)
        max_h = max(max_h, gh)
    return cur_x - x, max_h


def render_dot_text_sprite(
    text: str,
    dot: int,
    gap: int,
    char_spacing: int,
    color: tuple[int, int, int, int] = WHITE,
    fixed_size: tuple[int, int] | None = None,
    align: str = "center",
) -> Image.Image:
    w, h = measure_dot_text(text, dot, gap, char_spacing)
    cw, ch_h = fixed_size if fixed_size else (max(1, w), max(1, h))
    im = Image.new("RGBA", (cw, ch_h), TRANSPARENT)
    if align == "center":
        ox = (cw - w) // 2
    elif align == "right":
        ox = cw - w
    else:
        ox = 0
    oy = (ch_h - h) // 2
    draw_dot_text(im, ox, oy, text, dot, gap, char_spacing, color)
    return im


def make_smooth_time_digits(cell_w: int, cell_h: int, font_size: int) -> dict[str, Image.Image]:
    """Renders 4x supersampled rounded geometric digits 0-9 and ':' into fixed cells."""
    scale = 4
    hi_w, hi_h = cell_w * scale, cell_h * scale
    font = ImageFont.truetype(FONT_ROUNDED_PATH, font_size * scale)

    # Measure baseline consistently using '0' so all digits share identical vertical baseline
    probe = Image.new("L", (hi_w * 2, hi_h * 2), 0)
    pd = ImageDraw.Draw(probe)
    ref_bbox = pd.textbbox((0, 0), "0", font=font)
    ref_h = ref_bbox[3] - ref_bbox[1]
    base_y = (hi_h - ref_h) // 2 - ref_bbox[1]

    out: dict[str, Image.Image] = {}
    for ch in list("0123456789") + [":"]:
        cw = cell_w if ch != ":" else max(12, cell_w // 3)
        c_hi_w = cw * scale
        canvas = Image.new("L", (c_hi_w, hi_h), 0)
        cd = ImageDraw.Draw(canvas)
        bbox = cd.textbbox((0, 0), ch, font=font)
        gw = bbox[2] - bbox[0]
        if ch == ":":
            gh = bbox[3] - bbox[1]
            cy = (hi_h - gh) // 2 - bbox[1] - 2 * scale
            cx = (c_hi_w - gw) // 2 - bbox[0]
            cd.text((cx, cy), ch, font=font, fill=255)
        else:
            cx = (c_hi_w - gw) // 2 - bbox[0]
            cd.text((cx, base_y), ch, font=font, fill=255)

        alpha = canvas.resize((cw, cell_h), Image.Resampling.LANCZOS)
        rgba = Image.new("RGBA", (cw, cell_h), (255, 255, 255, 0))
        rgba.putalpha(alpha)
        out[ch] = rgba
    return out


def draw_pixel_bitmap_icon(bitmap: list[str], scale: int = 1, color=WHITE) -> Image.Image:
    h = len(bitmap)
    w = len(bitmap[0])
    im = Image.new("RGBA", (w * scale, h * scale), TRANSPARENT)
    d = ImageDraw.Draw(im)
    for r_i, row in enumerate(bitmap):
        for c_i, c in enumerate(row):
            if c == "#":
                d.rectangle(
                    (c_i * scale, r_i * scale, (c_i + 1) * scale - 1, (r_i + 1) * scale - 1),
                    fill=color,
                )
    return im


ASSETS_DIR = BASE_DIR / "assets"
REF_IMG_PATH = ASSETS_DIR / "reference.png"


def extract_clean_ref_icon(ref_l: Image.Image, crop_box: tuple[int, int, int, int], out_size: tuple[int, int], box_size: tuple[int, int] = (18, 16)) -> Image.Image:
    """Crops icon from reference, strips JPEG compression haze, rescales crisply, and centers in box."""
    sub = ref_l.crop(crop_box)
    # Trim empty margins before scaling
    cleaned = sub.point(lambda p: 0 if p < 38 else min(255, int((p - 38) * 1.25)))
    bb = cleaned.getbbox()
    if bb:
        cleaned = cleaned.crop(bb)
    scaled = cleaned.resize(out_size, Image.Resampling.LANCZOS)
    # Slight threshold sharpen so small watchface icons look crisp on 320x385 LCD
    alpha = scaled.point(lambda p: 0 if p < 60 else min(255, int((p - 35) * 1.25)))
    icon = Image.new("RGBA", out_size, (255, 255, 255, 0))
    icon.putalpha(alpha)

    canvas = Image.new("RGBA", box_size, TRANSPARENT)
    canvas.alpha_composite(icon, ((box_size[0] - out_size[0]) // 2, (box_size[1] - out_size[1]) // 2))
    return canvas


def make_mini_icons() -> dict[str, Image.Image]:
    ASSETS_DIR.mkdir(exist_ok=True)
    steps_file = ASSETS_DIR / "ref_steps.png"
    arrow_file = ASSETS_DIR / "ref_arrow.png"
    flame_file = ASSETS_DIR / "ref_flame.png"

    if REF_IMG_PATH.exists():
        ref_l = Image.open(REF_IMG_PATH).convert("L")
        steps_im = extract_clean_ref_icon(ref_l, (144, 228, 166, 244), (17, 13))
        arrow_im = extract_clean_ref_icon(ref_l, (144, 256, 161, 270), (14, 13))
        flame_im = extract_clean_ref_icon(ref_l, (146, 282, 164, 296), (14, 13))
        steps_im.save(steps_file)
        arrow_im.save(arrow_file)
        flame_im.save(flame_file)
    else:
        steps_im = Image.open(steps_file).convert("RGBA")
        arrow_im = Image.open(arrow_file).convert("RGBA")
        flame_im = Image.open(flame_file).convert("RGBA")

    return {
        "steps": steps_im,
        "arrow": arrow_im,
        "flame": flame_im,
    }


def draw_dot_weather_icon(kind: str, w: int = 44, h: int = 34, dot: int = 2, gap: int = 1) -> Image.Image:
    """Renders crisp hollow/outline Nothing-style dot-matrix weather icons."""
    patterns = {
        "sun": [
            "....#....",
            ".#.....#.",
            "...###...",
            "..#...#..",
            "#.#...#.#",
            "..#...#..",
            "...###...",
            ".#.....#.",
            "....#....",
        ],
        "part_cloud": [
            "..#..#......",
            "...##.......",
            ".##..##.....",
            "...#....###.",
            ".......#...#",
            ".....##....#",
            "....#......#",
            ".....######.",
        ],
        "cloud": [
            ".........",
            "...###...",
            "..#...#..",
            ".#.....#.",
            "#......#.",
            "#.......#",
            ".#######.",
            ".........",
        ],
        "rain": [
            "...###...",
            "..#...#..",
            ".#.....#.",
            "#.......#",
            ".#######.",
            ".........",
            "..#.#.#..",
            ".#.#.#...",
        ],
        "snow": [
            "...###...",
            "..#...#..",
            "#.......#",
            ".#######.",
            ".........",
            ".#..#..#.",
            "..#...#..",
            ".#..#..#.",
        ],
        "storm": [
            "...###...",
            "..#...#..",
            "#.......#",
            ".#######.",
            "....##...",
            "...##....",
            "....#....",
            "...#.....",
        ],
        "fog": [
            ".#######.",
            ".........",
            "#########",
            ".........",
            ".#######.",
            ".........",
            "..#####..",
        ],
    }
    bm = patterns[kind]
    rows, cols = len(bm), len(bm[0])
    step = dot + gap
    bw = cols * step - gap
    bh = rows * step - gap
    im = Image.new("RGBA", (w, h), TRANSPARENT)
    d = ImageDraw.Draw(im)
    ox = (w - bw) // 2
    oy = (h - bh) // 2
    for r_i, row in enumerate(bm):
        for c_i, ch in enumerate(row):
            if ch == "#":
                px = ox + c_i * step
                py = oy + r_i * step
                d.rectangle((px, py, px + dot - 1, py + dot - 1), fill=WHITE)
    return im


WEATHER_KIND_BY_INDEX = {
    0: "sun",
    1: "part_cloud",
    2: "cloud",
    3: "rain",
    4: "storm",
    5: "snow",
    6: "rain",
    7: "rain",
    8: "rain",
    9: "rain",
    10: "rain",
    11: "rain",
    12: "rain",
    13: "snow",
    14: "snow",
    15: "snow",
    16: "snow",
    17: "snow",
    18: "fog",
    19: "rain",
    20: "fog",
    21: "rain",
    22: "rain",
    23: "rain",
    24: "rain",
    25: "rain",
    26: "snow",
    27: "snow",
    28: "snow",
    29: "fog",
    30: "fog",
    31: "fog",
    32: "fog",
    33: "snow",
    34: "cloud",
    35: "cloud",
}


def make_circle_sprite(size: int, stroke: int, inner_img: Image.Image) -> Image.Image:
    scale = 4
    hi = Image.new("RGBA", (size * scale, size * scale), TRANSPARENT)
    d = ImageDraw.Draw(hi)
    pad = stroke * scale // 2
    d.ellipse(
        (pad, pad, size * scale - pad - 1, size * scale - pad - 1),
        outline=WHITE,
        width=stroke * scale,
    )
    ring = hi.resize((size, size), Image.Resampling.LANCZOS)
    ring.alpha_composite(
        inner_img,
        ((size - inner_img.width) // 2, (size - inner_img.height) // 2),
    )
    return ring


def draw_signature_grid_lines(
    bg: Image.Image,
    x_left: int,
    x_v1: int,
    x_v2: int,
    x_right: int,
    y_top: int,
    y_bot: int,
    extend_v1_bot: int = 0,
    extend_v2_bot: int = 0,
    stroke: int = 2,
) -> None:
    """Draws the crisp 45-deg chamfered L-line, middle vertical split, and bottom full bar."""
    d = ImageDraw.Draw(bg)
    chamfer = 12
    # 45-degree diagonal bevel from (x_v1, y_top + chamfer) up-right to (x_v1 + chamfer, y_top)
    d.line([(x_v1, y_top + chamfer), (x_v1 + chamfer, y_top)], fill=WHITE, width=stroke)
    # Horizontal top segment above Center + Right columns
    d.rectangle((x_v1 + chamfer, y_top, x_right, y_top + stroke - 1), fill=WHITE)
    # Left vertical divider down to bottom bar (plus optional footer extension)
    d.rectangle((x_v1, y_top + chamfer, x_v1 + stroke - 1, y_bot + extend_v1_bot), fill=WHITE)
    # Right vertical divider with small breathing gap below top bar (matches reference)
    d.rectangle((x_v2, y_top + 9, x_v2 + stroke - 1, y_bot + extend_v2_bot), fill=WHITE)
    # Full horizontal bottom bar
    d.rectangle((x_left, y_bot, x_right, y_bot + stroke - 1), fill=WHITE)


def make_double_battery_icon() -> Image.Image:
    bm = [
        "################..",
        "#..............###",
        "#..###..###....###",
        "#..###..###....###",
        "#..###..###....###",
        "#..............###",
        "################..",
    ]
    return draw_pixel_bitmap_icon(bm, scale=1, color=WHITE)


def generate_shared_assets(out_root: Path):
    # Even glyph width (20x27) avoids firmware OOB/alignment crashes on Redmi Watch 5 Active;
    # 5x7 dot=3 gap=1 spans 19px with 1px transparent right pad (Spacing=0 gives natural 1px kerning).
    big_digits = {}
    for ch in list("0123456789") + ["-"]:
        big_digits[ch] = render_dot_text_sprite(ch, dot=3, gap=1, char_spacing=0, fixed_size=(20, 27))
    small_percent = render_dot_text_sprite("%", dot=2, gap=1, char_spacing=0, fixed_size=(14, 27), align="left")
    big_degree = render_dot_text_sprite("°", dot=3, gap=1, char_spacing=0, fixed_size=(15, 27))
    big_dot = render_dot_text_sprite(".", dot=3, gap=1, char_spacing=0, fixed_size=(7, 27))

    med_digits = {}
    for ch in list("0123456789"):
        med_digits[ch] = render_dot_text_sprite(ch, dot=2, gap=1, char_spacing=0, fixed_size=(14, 20))

    # Distance KM sprites mapped by Steps (0..30000 in 500-step increments, ~0.725m/step)
    km_sprites: list[tuple[int, str, Image.Image]] = []
    for steps in range(0, 30001, 500):
        km_val = steps * 0.000725
        txt = f"{km_val:.1f} KM"
        spr = render_dot_text_sprite(
            txt, dot=2, gap=1, char_spacing=2, fixed_size=(90, 20), align="left"
        )
        km_sprites.append((steps, txt, spr))

    # Russian weekday circles (0 = ВС .. 6 = СБ per Redmi Watch 5 Active EasyFace Index_Src=2012)
    weekdays_ru = ["ВС", "ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ"]
    week_circles_v1 = []
    week_circles_v2 = []
    for day_code in weekdays_ru:
        inner1 = render_dot_text_sprite(day_code, dot=3, gap=1, char_spacing=3)
        week_circles_v1.append(make_circle_sprite(68, 3, inner1))
        inner2 = render_dot_text_sprite(day_code, dot=3, gap=1, char_spacing=3)
        week_circles_v2.append(make_circle_sprite(66, 3, inner2))

    # Cover all Xiaomi weather condition codes (0..33 per XiaomiWeatherConditions + 34..35 safety margin)
    weather_icons_lg = [
        draw_dot_weather_icon(WEATHER_KIND_BY_INDEX.get(i, "cloud"), w=46, h=36, dot=3, gap=1)
        for i in range(36)
    ]

    return {
        "big_digits": big_digits,
        "small_percent": small_percent,
        "big_degree": big_degree,
        "big_dot": big_dot,
        "med_digits": med_digits,
        "km_sprites": km_sprites,
        "weekdays_ru": weekdays_ru,
        "week_circles_v1": week_circles_v1,
        "week_circles_v2": week_circles_v2,
        "weather_icons_lg": weather_icons_lg,
        "icons": make_mini_icons(),
        "batt_hdr_icon": make_double_battery_icon(),
    }


def write_fprj(path: Path, title: str, widgets_xml: list[str]) -> None:
    lines = [
        '<?xml version="1.0" encoding="utf-16" ?>',
        '<FaceProject DeviceType="3651">',
        f'    <Screen Title="{title}" Bitmap="preview.png">',
    ]
    lines.extend(f"        {w}" for w in widgets_xml)
    lines.extend([
        "    </Screen>",
        "</FaceProject>",
    ])
    path.write_text("\n".join(lines) + "\n", encoding="utf-16")


def save_dedicated_digit_arrays(
    img_dir: Path,
    time_digits: dict[str, Image.Image],
    assets: dict,
) -> dict[str, str]:
    """Saves separate sprite arrays per Shape=32 widget so Compiler.exe never shares glyph tables."""
    for i in range(10):
        time_digits[str(i)].save(img_dir / f"img_arr_hr_{i:02d}.png")
        time_digits[str(i)].save(img_dir / f"img_arr_min_{i:02d}.png")
        assets["med_digits"][str(i)].save(img_dir / f"img_arr_steps_{i:02d}.png")
        assets["med_digits"][str(i)].save(img_dir / f"img_arr_cal_{i:02d}.png")
        for prefix in ("batt", "temp", "day", "mon"):
            assets["big_digits"][str(i)].save(img_dir / f"img_arr_{prefix}_{i:02d}.png")
    assets["big_digits"]["-"].save(img_dir / "img_arr_temp_10.png")

    def list_11_zero(prefix: str) -> str:
        return "|".join(f"img_arr_{prefix}_{i:02d}.png" for i in range(10)) + f"|img_arr_{prefix}_00.png"

    return {
        "hr": list_11_zero("hr"),
        "min": list_11_zero("min"),
        "batt": list_11_zero("batt"),
        "steps": list_11_zero("steps"),
        "cal": list_11_zero("cal"),
        "day": list_11_zero("day"),
        "mon": list_11_zero("mon"),
        "temp": "|".join(f"img_arr_temp_{i:02d}.png" for i in range(11)) + "|img_arr_temp_10.png",
    }


def build_variant_1(out_root: Path, assets: dict) -> Image.Image:
    """Variant 1: Reference top-left weekday circle ('ВС') + 21:30, center grid, clean footer."""
    proj_dir = out_root / "easyface_v1"
    img_dir = proj_dir / "images"
    if proj_dir.exists():
        shutil.rmtree(proj_dir)
    img_dir.mkdir(parents=True)

    time_digits = make_smooth_time_digits(cell_w=38, cell_h=62, font_size=58)

    bg = Image.new("RGBA", (W, H), BLACK)
    week_x, week_y = 20, 34
    time_y = 36
    hr_x = 112
    colon_x = hr_x + 38 * 2 + 1
    min_x = colon_x + time_digits[":"].width + 1

    # Middle block grid coordinates (aligned columns with generous breathing room)
    x_left, x_v1, x_v2, x_right = 14, 104, 222, 306
    y_top, y_bot = 132, 238
    draw_signature_grid_lines(bg, x_left, x_v1, x_v2, x_right, y_top, y_bot, extend_v1_bot=0, extend_v2_bot=0, stroke=2)

    # Left col: compact battery icon + BAT in crisp dot=2, and right-aligned % digits with 12px margin to x_v1
    hdr_y = y_top + 18
    lbl_bat = render_dot_text_sprite("BAT", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(assets["batt_hdr_icon"], (x_left + 4, hdr_y + 6))
    bg.alpha_composite(lbl_bat, (x_left + 28, hdr_y))

    bat_val_x, bat_val_y, bat_val_w = x_left + 2, y_top + 54, 60
    bat_pct_x = bat_val_x + bat_val_w + 3
    bg.alpha_composite(assets["small_percent"], (bat_pct_x, bat_val_y))

    # Center col icons (aligned vertically with clean spacing)
    row1_y, row2_y, row3_y = y_top + 15, y_top + 44, y_top + 73
    icon_x = x_v1 + 7
    center_val_x = icon_x + 21
    bg.alpha_composite(assets["icons"]["steps"], (icon_x, row1_y + 2))
    bg.alpha_composite(assets["icons"]["arrow"], (icon_x, row2_y + 2))
    bg.alpha_composite(assets["icons"]["flame"], (icon_x, row3_y + 2))

    # Right col: crisp dot=2 ТЕМП + temp digits + '°'
    lbl_wx = render_dot_text_sprite("ТЕМП", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(lbl_wx, (x_v2 + 11, hdr_y))
    temp_val_x, temp_val_y, temp_val_w = x_v2 + 4, y_top + 54, 60
    bg.alpha_composite(assets["big_degree"], (temp_val_x + temp_val_w + 2, temp_val_y))

    # Footer: attached seamless vertical bar from y_bot down, Left = ДАТА 29.11, Right = НЕБО + hollow weather
    footer_div_x = 198
    d_bg = ImageDraw.Draw(bg)
    d_bg.rectangle((footer_div_x, y_bot + 2, footer_div_x + 1, 342), fill=WHITE)

    footer_lbl_y = y_bot + 18
    lbl_date = render_dot_text_sprite("ДАТА", dot=2, gap=1, char_spacing=2, color=WHITE)
    lbl_sky = render_dot_text_sprite("НЕБО", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(lbl_date, (74, footer_lbl_y))
    bg.alpha_composite(lbl_sky, (224, footer_lbl_y))

    date_y = footer_lbl_y + 34
    day_x = 54
    dot_x = day_x + 19 * 2 + 4
    mon_x = dot_x + 9
    bg.alpha_composite(assets["big_dot"], (dot_x, date_y))

    wx_icon_x, wx_icon_y = 232, date_y - 5

    # Save EasyFace PNG sprites with dedicated non-shared arrays per Shape=32 widget
    bg.save(img_dir / "img_0000.png")
    time_digits[":"].save(img_dir / "img_colon.png")
    digit_lists = save_dedicated_digit_arrays(img_dir, time_digits, assets)

    for idx, wc in enumerate(assets["week_circles_v1"]):
        wc.save(img_dir / f"img_arr_week_{idx:02d}.png")

    for idx, wx in enumerate(assets["weather_icons_lg"]):
        wx.save(img_dir / f"img_arr_wx_{idx:02d}.png")

    km_list_entries = []
    for steps_k, _, spr in assets["km_sprites"]:
        fn = f"img_arr_km_{steps_k:05d}.png"
        spr.save(img_dir / fn)
        km_list_entries.append(f"({steps_k}):{fn}")

    week_list = "|".join(f"({i}):img_arr_week_{i:02d}.png" for i in range(7))
    wx_list = "|".join(f"({i}):img_arr_wx_{i:02d}.png" for i in range(len(assets["weather_icons_lg"])))

    widgets = [
        f'<Widget Shape="30" Name="image_back" X="0" Y="0" Width="320" Height="385" Alpha="255" Visible_Src="0" Bitmap="img_0000.png" />',
        f'<Widget Shape="31" Name="widget_week" X="{week_x}" Y="{week_y}" Width="68" Height="68" Alpha="255" Visible_Src="0" Index_Src="2012" DefaultIndex="0" BitmapList="{week_list}" />',
        f'<Widget Shape="32" Name="widget_Hour" X="{hr_x}" Y="{time_y}" Width="76" Height="62" Alpha="255" Digits="2" Alignment="0" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="811" BitmapList="{digit_lists["hr"]}" />',
        f'<Widget Shape="30" Name="image_colon" X="{colon_x}" Y="{time_y}" Width="{time_digits[":"].width}" Height="62" Alpha="255" Visible_Src="0" Bitmap="img_colon.png" />',
        f'<Widget Shape="32" Name="widget_Min" X="{min_x}" Y="{time_y}" Width="76" Height="62" Alpha="255" Digits="2" Alignment="0" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="1011" BitmapList="{digit_lists["min"]}" />',
        f'<Widget Shape="32" Name="widget_Battery" X="{bat_val_x}" Y="{bat_val_y}" Width="{bat_val_w}" Height="27" Alpha="255" Digits="3" Alignment="2" Spacing="0" Blanking="1" Visible_Src="0" Value_Src="841" BitmapList="{digit_lists["batt"]}" />',
        f'<Widget Shape="32" Name="widget_Steps" X="{center_val_x}" Y="{row1_y}" Width="78" Height="20" Alpha="255" Digits="5" Alignment="0" Spacing="2" Blanking="1" Visible_Src="0" Value_Src="821" BitmapList="{digit_lists["steps"]}" />',
        f'<Widget Shape="31" Name="widget_DistKm" X="{center_val_x}" Y="{row2_y}" Width="90" Height="20" Alpha="255" Visible_Src="0" Index_Src="821" DefaultIndex="8000" BitmapList="{"|".join(km_list_entries)}" />',
        f'<Widget Shape="32" Name="widget_Calories" X="{center_val_x}" Y="{row3_y}" Width="78" Height="20" Alpha="255" Digits="5" Alignment="0" Spacing="2" Blanking="1" Visible_Src="0" Value_Src="823" BitmapList="{digit_lists["cal"]}" />',
        f'<Widget Shape="32" Name="widget_tempC" X="{temp_val_x}" Y="{temp_val_y}" Width="{temp_val_w}" Height="27" Alpha="255" Digits="3" Alignment="2" Spacing="0" Blanking="1" Visible_Src="0" Value_Src="2031" BitmapList="{digit_lists["temp"]}" />',
        f'<Widget Shape="32" Name="widget_Day" X="{day_x}" Y="{date_y}" Width="40" Height="27" Alpha="255" Digits="2" Alignment="2" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="1812" BitmapList="{digit_lists["day"]}" />',
        f'<Widget Shape="32" Name="widget_Mon" X="{mon_x}" Y="{date_y}" Width="40" Height="27" Alpha="255" Digits="2" Alignment="0" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="1012" BitmapList="{digit_lists["mon"]}" />',
        f'<Widget Shape="31" Name="widget_WeatherIcon" X="{wx_icon_x}" Y="{wx_icon_y}" Width="46" Height="36" Alpha="255" Visible_Src="0" Index_Src="3031" DefaultIndex="1" BitmapList="{wx_list}" />',
    ]
    write_fprj(proj_dir / "NothingRus_V2.fprj", WATCHFACE_V2_TITLE, widgets)
    write_fprj(out_root / "NothingRus_V2.fprj", WATCHFACE_V2_TITLE, widgets)

    prv = bg.copy()
    prv.alpha_composite(assets["week_circles_v1"][0], (week_x, week_y))
    prv.alpha_composite(time_digits["2"], (hr_x, time_y))
    prv.alpha_composite(time_digits["1"], (hr_x + 38, time_y))
    prv.alpha_composite(time_digits[":"], (colon_x, time_y))
    prv.alpha_composite(time_digits["3"], (min_x, time_y))
    prv.alpha_composite(time_digits["0"], (min_x + 38, time_y))

    prv.alpha_composite(assets["big_digits"]["7"], (bat_val_x + bat_val_w - 39, bat_val_y))
    prv.alpha_composite(assets["big_digits"]["5"], (bat_val_x + bat_val_w - 19, bat_val_y))

    for idx, dch in enumerate("7110"):
        prv.alpha_composite(assets["med_digits"][dch], (center_val_x + idx * 16, row1_y))
    prv.alpha_composite(assets["km_sprites"][16][2], (center_val_x, row2_y))
    for idx, dch in enumerate("429"):
        prv.alpha_composite(assets["med_digits"][dch], (center_val_x + idx * 16, row3_y))

    prv.alpha_composite(assets["big_digits"]["-"], (temp_val_x + temp_val_w - 39, temp_val_y))
    prv.alpha_composite(assets["big_digits"]["2"], (temp_val_x + temp_val_w - 19, temp_val_y))

    prv.alpha_composite(assets["big_digits"]["2"], (day_x, date_y))
    prv.alpha_composite(assets["big_digits"]["9"], (day_x + 20, date_y))
    prv.alpha_composite(assets["big_digits"]["1"], (mon_x, date_y))
    prv.alpha_composite(assets["big_digits"]["1"], (mon_x + 20, date_y))
    prv.alpha_composite(assets["weather_icons_lg"][1], (wx_icon_x, wx_icon_y))

    prv.resize((180, 216), Image.Resampling.LANCZOS).save(img_dir / "preview.png")
    return prv


def build_variant_2(out_root: Path, assets: dict) -> Image.Image:
    """Variant 2: Wide bold centered 21:30 at top, signature aligned 3-column grid top & bottom."""
    proj_dir = out_root / "easyface_v2"
    img_dir = proj_dir / "images"
    if proj_dir.exists():
        shutil.rmtree(proj_dir)
    img_dir.mkdir(parents=True)

    time_digits = make_smooth_time_digits(cell_w=50, cell_h=80, font_size=74)

    bg = Image.new("RGBA", (W, H), BLACK)

    time_y = 22
    colon_w = time_digits[":"].width
    total_time_w = 50 * 4 + 2 + colon_w + 4
    hr_x = (W - total_time_w) // 2
    colon_x = hr_x + 50 * 2 + 2
    min_x = colon_x + colon_w + 2

    # Both vertical dividers continue seamlessly below y_bot to frame [ВС] | [ДАТА 29.11] | [НЕБО]
    x_left, x_v1, x_v2, x_right = 14, 104, 222, 306
    y_top, y_bot = 128, 234
    draw_signature_grid_lines(bg, x_left, x_v1, x_v2, x_right, y_top, y_bot, extend_v1_bot=98, extend_v2_bot=98, stroke=2)

    hdr_y = y_top + 18
    lbl_bat = render_dot_text_sprite("ЗАРЯД", dot=2, gap=1, char_spacing=1, color=WHITE)
    bg.alpha_composite(lbl_bat, (x_left + 3, hdr_y))
    bat_val_x, bat_val_y, bat_val_w = x_left + 2, y_top + 54, 60
    bg.alpha_composite(assets["small_percent"], (bat_val_x + bat_val_w + 3, bat_val_y))

    row1_y, row2_y, row3_y = y_top + 15, y_top + 44, y_top + 73
    icon_x = x_v1 + 10
    center_val_x = icon_x + 21
    bg.alpha_composite(assets["icons"]["steps"], (icon_x, row1_y + 3))
    bg.alpha_composite(assets["icons"]["arrow"], (icon_x, row2_y + 3))
    bg.alpha_composite(assets["icons"]["flame"], (icon_x, row3_y + 3))

    lbl_wx = render_dot_text_sprite("ТЕМП", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(lbl_wx, (x_v2 + 11, hdr_y))
    temp_val_x, temp_val_y, temp_val_w = x_v2 + 4, y_top + 54, 60
    bg.alpha_composite(assets["big_degree"], (temp_val_x + temp_val_w + 2, temp_val_y))

    # Footer aligned 1-to-1 inside the same 3 vertical columns!
    footer_lbl_y = y_bot + 16
    week_x, week_y = 24, y_bot + 26
    lbl_date = render_dot_text_sprite("ДАТА", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(lbl_date, (132, footer_lbl_y))
    lbl_sky = render_dot_text_sprite("НЕБО", dot=2, gap=1, char_spacing=2, color=WHITE)
    bg.alpha_composite(lbl_sky, (233, footer_lbl_y))

    date_y = footer_lbl_y + 34
    day_x = 116
    dot_x = day_x + 19 * 2 + 3
    mon_x = dot_x + 8
    bg.alpha_composite(assets["big_dot"], (dot_x, date_y))

    wx_icon_x, wx_icon_y = 242, date_y - 5

    bg.save(img_dir / "img_0000.png")
    time_digits[":"].save(img_dir / "img_colon.png")
    digit_lists = save_dedicated_digit_arrays(img_dir, time_digits, assets)

    for idx, wc in enumerate(assets["week_circles_v2"]):
        wc.save(img_dir / f"img_arr_week_{idx:02d}.png")

    for idx, wx in enumerate(assets["weather_icons_lg"]):
        wx.save(img_dir / f"img_arr_wx_{idx:02d}.png")

    km_list_entries = []
    for steps_k, _, spr in assets["km_sprites"]:
        fn = f"img_arr_km_{steps_k:05d}.png"
        spr.save(img_dir / fn)
        km_list_entries.append(f"({steps_k}):{fn}")

    week_list = "|".join(f"({i}):img_arr_week_{i:02d}.png" for i in range(7))
    wx_list = "|".join(f"({i}):img_arr_wx_{i:02d}.png" for i in range(len(assets["weather_icons_lg"])))

    widgets = [
        f'<Widget Shape="30" Name="image_back" X="0" Y="0" Width="320" Height="385" Alpha="255" Visible_Src="0" Bitmap="img_0000.png" />',
        f'<Widget Shape="32" Name="widget_Hour" X="{hr_x}" Y="{time_y}" Width="101" Height="80" Alpha="255" Digits="2" Alignment="0" Spacing="1" Blanking="0" Visible_Src="0" Value_Src="811" BitmapList="{digit_lists["hr"]}" />',
        f'<Widget Shape="30" Name="image_colon" X="{colon_x}" Y="{time_y}" Width="{colon_w}" Height="80" Alpha="255" Visible_Src="0" Bitmap="img_colon.png" />',
        f'<Widget Shape="32" Name="widget_Min" X="{min_x}" Y="{time_y}" Width="101" Height="80" Alpha="255" Digits="2" Alignment="0" Spacing="1" Blanking="0" Visible_Src="0" Value_Src="1011" BitmapList="{digit_lists["min"]}" />',
        f'<Widget Shape="32" Name="widget_Battery" X="{bat_val_x}" Y="{bat_val_y}" Width="{bat_val_w}" Height="27" Alpha="255" Digits="3" Alignment="2" Spacing="0" Blanking="1" Visible_Src="0" Value_Src="841" BitmapList="{digit_lists["batt"]}" />',
        f'<Widget Shape="32" Name="widget_Steps" X="{center_val_x}" Y="{row1_y}" Width="78" Height="20" Alpha="255" Digits="5" Alignment="0" Spacing="2" Blanking="1" Visible_Src="0" Value_Src="821" BitmapList="{digit_lists["steps"]}" />',
        f'<Widget Shape="31" Name="widget_DistKm" X="{center_val_x}" Y="{row2_y}" Width="90" Height="20" Alpha="255" Visible_Src="0" Index_Src="821" DefaultIndex="8000" BitmapList="{"|".join(km_list_entries)}" />',
        f'<Widget Shape="32" Name="widget_Calories" X="{center_val_x}" Y="{row3_y}" Width="78" Height="20" Alpha="255" Digits="5" Alignment="0" Spacing="2" Blanking="1" Visible_Src="0" Value_Src="823" BitmapList="{digit_lists["cal"]}" />',
        f'<Widget Shape="32" Name="widget_tempC" X="{temp_val_x}" Y="{temp_val_y}" Width="{temp_val_w}" Height="27" Alpha="255" Digits="3" Alignment="2" Spacing="0" Blanking="1" Visible_Src="0" Value_Src="2031" BitmapList="{digit_lists["temp"]}" />',
        f'<Widget Shape="31" Name="widget_week" X="{week_x}" Y="{week_y}" Width="66" Height="66" Alpha="255" Visible_Src="0" Index_Src="2012" DefaultIndex="0" BitmapList="{week_list}" />',
        f'<Widget Shape="32" Name="widget_Day" X="{day_x}" Y="{date_y}" Width="40" Height="27" Alpha="255" Digits="2" Alignment="2" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="1812" BitmapList="{digit_lists["day"]}" />',
        f'<Widget Shape="32" Name="widget_Mon" X="{mon_x}" Y="{date_y}" Width="40" Height="27" Alpha="255" Digits="2" Alignment="0" Spacing="0" Blanking="0" Visible_Src="0" Value_Src="1012" BitmapList="{digit_lists["mon"]}" />',
        f'<Widget Shape="31" Name="widget_WeatherIcon" X="{wx_icon_x}" Y="{wx_icon_y}" Width="46" Height="36" Alpha="255" Visible_Src="0" Index_Src="3031" DefaultIndex="1" BitmapList="{wx_list}" />',
    ]
    write_fprj(proj_dir / "NothingRus_Alt.fprj", "NothingRus Alt", widgets)

    prv = bg.copy()
    prv.alpha_composite(time_digits["2"], (hr_x, time_y))
    prv.alpha_composite(time_digits["1"], (hr_x + 51, time_y))
    prv.alpha_composite(time_digits[":"], (colon_x, time_y))
    prv.alpha_composite(time_digits["3"], (min_x, time_y))
    prv.alpha_composite(time_digits["0"], (min_x + 51, time_y))

    prv.alpha_composite(assets["big_digits"]["7"], (bat_val_x + bat_val_w - 39, bat_val_y))
    prv.alpha_composite(assets["big_digits"]["5"], (bat_val_x + bat_val_w - 19, bat_val_y))

    for idx, dch in enumerate("7110"):
        prv.alpha_composite(assets["med_digits"][dch], (center_val_x + idx * 16, row1_y))
    prv.alpha_composite(assets["km_sprites"][16][2], (center_val_x, row2_y))
    for idx, dch in enumerate("429"):
        prv.alpha_composite(assets["med_digits"][dch], (center_val_x + idx * 16, row3_y))

    prv.alpha_composite(assets["big_digits"]["-"], (temp_val_x + temp_val_w - 39, temp_val_y))
    prv.alpha_composite(assets["big_digits"]["2"], (temp_val_x + temp_val_w - 19, temp_val_y))

    prv.alpha_composite(assets["week_circles_v2"][0], (week_x, week_y))
    prv.alpha_composite(assets["big_digits"]["2"], (day_x, date_y))
    prv.alpha_composite(assets["big_digits"]["9"], (day_x + 20, date_y))
    prv.alpha_composite(assets["big_digits"]["1"], (mon_x, date_y))
    prv.alpha_composite(assets["big_digits"]["1"], (mon_x + 20, date_y))
    prv.alpha_composite(assets["weather_icons_lg"][1], (wx_icon_x, wx_icon_y))

    prv.resize((180, 216), Image.Resampling.LANCZOS).save(img_dir / "preview.png")
    return prv


def make_bezel_frame(face: Image.Image) -> Image.Image:
    """Applies realistic Redmi Watch 5 Active rounded corner frame on dark studio background for presentation."""
    mask = Image.new("L", (W, H), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle((0, 0, W - 1, H - 1), radius=54, fill=255)
    framed = Image.new("RGBA", (W, H), TRANSPARENT)
    framed.paste(face, (0, 0), mask)
    return framed


def validate_fprj_project(proj_dir: Path, fprj_name: str) -> None:
    """Validates sprite alignment, uniqueness, canvas bounds, and full Xiaomi enum coverage."""
    fprj_path = proj_dir / fprj_name
    img_dir = proj_dir / "images"
    tree = ET.parse(fprj_path)
    root = tree.getroot()
    assert root.attrib.get("DeviceType") == "3651", f"Unexpected DeviceType in {fprj_path}"

    seen_numeric_sets: set[tuple[str, ...]] = set()
    for w in root.findall("./Screen/Widget"):
        shape = w.attrib["Shape"]
        name = w.attrib["Name"]
        x, y = int(w.attrib["X"]), int(w.attrib["Y"])
        width, height = int(w.attrib["Width"]), int(w.attrib["Height"])
        assert 0 <= x and 0 <= y and x + width <= W and y + height <= H, (
            f"Widget {name} out of {W}x{H} bounds: ({x},{y},{width},{height})"
        )

        if shape == "32":
            digits = int(w.attrib["Digits"])
            spacing = int(w.attrib["Spacing"])
            bitmaps = tuple(b.strip() for b in w.attrib["BitmapList"].split("|") if b.strip())
            assert len(bitmaps) >= 11, f"{name} needs at least 11 bitmaps"
            assert bitmaps not in seen_numeric_sets, f"{name} shares BitmapList with another Shape=32 widget"
            seen_numeric_sets.add(bitmaps)

            sizes = set()
            for fn in bitmaps:
                with Image.open(img_dir / fn) as im:
                    sizes.add(im.size)
            assert len(sizes) == 1, f"{name} has mixed glyph sizes: {sizes}"
            gw, gh = next(iter(sizes))
            assert gw % 2 == 0, f"{name} sprite width must be even, got {gw}"
            expected_w = digits * gw + (digits - 1) * spacing
            assert width == expected_w, f"{name} Width={width} != expected {expected_w} (gw={gw}, Digits={digits}, Spacing={spacing})"
            assert height == gh, f"{name} Height={height} != glyph height {gh}"

        elif shape == "31":
            idx_src = w.attrib.get("Index_Src")
            entries = {}
            for item in w.attrib["BitmapList"].split("|"):
                m = re.match(r"^\((\d+)\):(.+)$", item.strip())
                assert m, f"Bad entry in {name}: {item}"
                entries[int(m.group(1))] = m.group(2)
            if idx_src == "3031":
                missing = [i for i in range(36) if i not in entries]
                assert not missing, f"{name} missing weather indices: {missing}"
            elif idx_src == "2012":
                missing = [i for i in range(7) if i not in entries]
                assert not missing, f"{name} missing weekday indices: {missing}"


def find_easyface_compiler(explicit_path: str | None = None) -> Path:
    candidates = []
    if explicit_path:
        candidates.append(Path(explicit_path))
    env_path = os.environ.get("EASYFACE_COMPILER")
    if env_path:
        candidates.append(Path(env_path))
    candidates.extend([
        BASE_DIR.parent / "tools" / "EasyFace_Gen2_CompilerV451" / "Compiler.exe",
        BASE_DIR.parents[1] / "redmi-watch-5-active-nothing-wf" / "tools" / "EasyFace_Gen2_CompilerV451" / "Compiler.exe",
    ])
    for c in candidates:
        if c.is_file():
            return c.resolve()
    raise FileNotFoundError("EasyFace Compiler.exe not found; pass --compiler or set EASYFACE_COMPILER")


def patch_watchface_bin_id(bin_path: Path, new_id: str, expected_title: str) -> bytes:
    """Patches ASCII Watchface ID at Gen2 header offset 0x28 and validates resulting header."""
    data = bytearray(bin_path.read_bytes())
    assert data[:4] == GEN2_MAGIC, f"Bad Gen2 magic: {data[:4].hex()}"
    cur_id = data[BIN_OFFSET_ID:BIN_OFFSET_ID + BIN_ID_SLOT_LEN].split(b"\x00", 1)[0]
    if cur_id != new_id.encode("ascii"):
        assert cur_id == COMPILER_DEFAULT_ID, f"Unexpected compiler ID {cur_id!r}"
        new_id_bytes = new_id.encode("ascii")
        assert len(new_id_bytes) < BIN_ID_SLOT_LEN
        data[BIN_OFFSET_ID:BIN_OFFSET_ID + BIN_ID_SLOT_LEN] = new_id_bytes.ljust(BIN_ID_SLOT_LEN, b"\x00")
        bin_path.write_bytes(bytes(data))

    verified = bin_path.read_bytes()
    actual_id = verified[BIN_OFFSET_ID:BIN_OFFSET_ID + BIN_ID_SLOT_LEN].split(b"\x00", 1)[0].decode("ascii")
    actual_name = verified[BIN_OFFSET_NAME:BIN_OFFSET_NAME + BIN_ID_SLOT_LEN].split(b"\x00", 1)[0].decode("ascii", errors="replace")
    data_off = struct.unpack_from("<I", verified, BIN_OFFSET_DATA)[0]
    assert actual_id == new_id, f"ID mismatch: {actual_id}"
    assert actual_name == expected_title, f"Title mismatch: {actual_name}"
    assert 0 < data_off < len(verified), f"Invalid offsetData={data_off} for len={len(verified)}"
    return verified


def compile_watchface_v2(compiler_path: Path) -> Path:
    """Compiles NothingRus V2 via EasyFace Compiler.exe, patches ID, and copies into Android assets."""
    proj_dir = BASE_DIR / "easyface_v1"
    fprj = proj_dir / "NothingRus_V2.fprj"
    out_dir = proj_dir / "output"
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True)

    proc = subprocess.Popen(
        [str(compiler_path), "-b", str(fprj), str(out_dir), "NothingRus_V2", WATCHFACE_V2_ID],
        cwd=str(compiler_path.parent),
    )
    try:
        proc.wait(timeout=20)
    except subprocess.TimeoutExpired:
        proc.kill()
        raise RuntimeError("EasyFace Compiler.exe timed out")
    finally:
        # EasyFace spawns a resident child adb.exe inside its tool directory; clean it up so stdio never hangs.
        if os.name == "nt":
            subprocess.run(
                [
                    "powershell",
                    "-NoProfile",
                    "-Command",
                    f"Get-Process adb -ErrorAction SilentlyContinue | Where-Object {{ $_.Path -eq '{compiler_path.parent / 'adb.exe'}' }} | Stop-Process -Force",
                ],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                check=False,
            )

    if proc.returncode != 0:
        raise RuntimeError(f"Compiler.exe exited with code {proc.returncode}")

    compiled = out_dir / "NothingRus_V2.bin"
    if not compiled.is_file():
        no_ext = out_dir / "NothingRus_V2"
        if no_ext.is_file():
            compiled = no_ext
        else:
            candidates = [p for p in out_dir.iterdir() if p.is_file() and p.suffix in ("", ".bin")]
            if len(candidates) != 1:
                raise FileNotFoundError(f"Expected 1 compiled file in {out_dir}, found {candidates}")
            compiled = candidates[0]

    verified = patch_watchface_bin_id(compiled, WATCHFACE_V2_ID, WATCHFACE_V2_TITLE)
    repo_bin = BASE_DIR / "NothingRus_V2.bin"
    repo_bin.write_bytes(verified)

    assets_dir = BASE_DIR.parent / "android" / "app" / "src" / "main" / "assets" / "watchfaces"
    if assets_dir.is_dir():
        (assets_dir / "NothingRus_V2.bin").write_bytes(verified)
        preview_src = BASE_DIR / "previews" / "preview_v1_320x385.png"
        if preview_src.is_file():
            shutil.copy2(preview_src, assets_dir / "preview_v2.png")

    print(f"Compiled & verified {repo_bin} (ID={WATCHFACE_V2_ID}, {len(verified)} bytes)")
    return repo_bin


def main():
    parser = argparse.ArgumentParser(description="Generate and optionally compile NothingRus watchfaces.")
    parser.add_argument("--compile", action="store_true", help="Compile NothingRus V2 with EasyFace Compiler.exe and patch ID")
    parser.add_argument("--compiler", default=None, help="Explicit path to EasyFace Compiler.exe")
    args = parser.parse_args()

    previews_dir = BASE_DIR / "previews"
    previews_dir.mkdir(exist_ok=True)
    assets = generate_shared_assets(BASE_DIR)

    p1 = build_variant_1(BASE_DIR, assets)
    p2 = build_variant_2(BASE_DIR, assets)
    validate_fprj_project(BASE_DIR / "easyface_v1", "NothingRus_V2.fprj")
    validate_fprj_project(BASE_DIR / "easyface_v2", "NothingRus_Alt.fprj")

    p1.save(previews_dir / "preview_v1_320x385.png")
    p2.save(previews_dir / "preview_v2_320x385.png")

    p1_2x = p1.resize((W * 2, H * 2), Image.Resampling.NEAREST)
    p2_2x = p2.resize((W * 2, H * 2), Image.Resampling.NEAREST)
    p1_2x.save(previews_dir / "preview_v1_2x.png")
    p2_2x.save(previews_dir / "preview_v2_2x.png")

    # Side-by-side 2x presentation sheet on subtle #111114 studio background
    pad = 44
    label_h = 56
    sheet = Image.new("RGBA", (W * 4 + pad * 3, H * 2 + label_h + pad * 2), (17, 17, 20, 255))
    f1_2x = make_bezel_frame(p1).resize((W * 2, H * 2), Image.Resampling.NEAREST)
    f2_2x = make_bezel_frame(p2).resize((W * 2, H * 2), Image.Resampling.NEAREST)

    sheet.alpha_composite(f1_2x, (pad, pad + label_h))
    sheet.alpha_composite(f2_2x, (pad * 2 + W * 2, pad + label_h))

    # Crisp bezel outline on presentation sheet
    sd = ImageDraw.Draw(sheet)
    for ox, title in [(pad, "V1: CIRCLE TOP (320X385 X2)"), (pad * 2 + W * 2, "V2: BOLD TIME + CIRCLE BOT")]:
        sd.rounded_rectangle((ox - 2, pad + label_h - 2, ox + W * 2 + 1, pad + label_h + H * 2 + 1), radius=108, outline=(62, 62, 70, 255), width=3)
        lbl = render_dot_text_sprite(title, dot=2, gap=1, char_spacing=2, color=(210, 210, 218, 255))
        sheet.alpha_composite(lbl, (ox + (W * 2 - lbl.width) // 2, pad + 12))

    sheet.save(previews_dir / "comparison_v1_v2_2x.png")

    # Also save Cyrillic weekday strip preview to verify all 7 days visually
    strip = Image.new("RGBA", (7 * 76 + 16, 84), (17, 17, 20, 255))
    for i, wc in enumerate(assets["week_circles_v1"]):
        strip.alpha_composite(wc, (8 + i * 76, 8))
    strip.save(previews_dir / "weekdays_ru_check.png")

    print("Generated previews and EasyFace bundles successfully:")
    for p in sorted(previews_dir.glob("*.png")):
        print(" -", p)
    print(" -", BASE_DIR / "easyface_v1")
    print(" -", BASE_DIR / "easyface_v2")

    if args.compile:
        compiler_path = find_easyface_compiler(args.compiler)
        compile_watchface_v2(compiler_path)


if __name__ == "__main__":
    main()

