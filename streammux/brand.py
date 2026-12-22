#!/usr/bin/env python3
"""Draws StreamMux's art over the names upstream uses. python3 -I streammux/brand.py <streammux-mark.webp>"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

OUT = Path(__file__).resolve().parent.parent / "app/src/streammux/res"
MARK = Image.open(sys.argv[1]).convert("RGBA")
MARK = MARK.crop(MARK.getbbox())
FONT = "/usr/share/fonts/google-noto/NotoSansMono-Black.ttf"
WHITE, VIOLET, BLACK = (244, 244, 246, 255), (120, 103, 255, 255), (5, 5, 6, 255)


def fit(image, width, height):
    scale = min(width / image.width, height / image.height)
    return image.resize((round(image.width * scale), round(image.height * scale)), Image.LANCZOS)


def lettering(height):
    font = ImageFont.truetype(FONT, 400)
    step = font.getlength("M") * .97
    art = Image.new("RGBA", (round(step * 9 + 100), 600))
    draw = ImageDraw.Draw(art)
    for i, letter in enumerate("STREAMMUX"):
        draw.text((40 + i * step, 40), letter, font=font, fill=WHITE if i < 6 else VIOLET)
    art = art.crop(art.getbbox())
    return art.resize((round(art.width * height / art.height), height), Image.LANCZOS)


def lockup(width, height, mark_width):
    """Upstream cuts the symbol out of the left [mark_width] pixels."""
    art = Image.new("RGBA", (width, height))
    mark = fit(MARK, mark_width * .92, height * .92)
    art.alpha_composite(mark, ((mark_width - mark.width) // 2, (height - mark.height) // 2))
    word = fit(lettering(400), width - mark_width - 10, height * .5)
    art.alpha_composite(word, (mark_width + 10, (height - word.height) // 2))
    return art


def on(canvas, art):
    canvas.alpha_composite(art, ((canvas.width - art.width) // 2, (canvas.height - art.height) // 2))
    return canvas


def save(image, name):
    path = OUT / name
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, **({"quality": 95, "method": 6} if path.suffix == ".webp" else {}))


full = lockup(1209, 314, 318)
save(full, "drawable-nodpi/app_logo_wordmark.webp")
save(full, "drawable-nodpi/app_logo_wordmark_glass.webp")
save(full.resize((431, 112), Image.LANCZOS), "drawable-nodpi/app_logo_wordmark_glass_small.webp")
save(on(Image.new("RGBA", (432, 432)), fit(MARK, 236, 236)), "drawable-nodpi/arc_launcher_foreground.webp")
for density, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    save(on(Image.new("RGBA", (size, size), BLACK), fit(MARK, size * .7, size * .7)), f"mipmap-{density}/ic_launcher.png")
for density, size in (("xhdpi", (640, 360)), ("xxxhdpi", (1280, 720))):
    banner = on(Image.new("RGBA", size, BLACK), fit(full.crop(full.getbbox()), size[0] * .8, size[1] * .5))
    for name in ("banner", "banner_card_original"):
        save(banner, f"mipmap-{density}/{name}.webp")
    save(on(Image.new("RGBA", size), fit(full.crop(full.getbbox()), size[0] * .8, size[1] * .5)), f"mipmap-{density}/banner_card_clear_original.webp")
