"""Makes the textures for her chat bar (2026-11-08): the game draws only square boxes, so rounded
panels, pills and circles come from small white images the bar tints. The panels are the game's
nine-patch format (zombie.core.textures.NinePatchTexture): a 1-pixel marker row on top and column on
the left, opaque where the image may stretch. Icons are white lines on clear, drawn at 2x and scaled.

    .venv\\Scripts\\python scripts\\make_ui_textures.py
"""
import math
import os

from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(__file__), "..", "game", "LLMNPC", "42", "media", "ui", "LLMNPC")
SS = 4  # supersampling for smooth edges
WHITE = (255, 255, 255, 255)


def rounded(size, radius, line=0):
    """A white rounded square of `size`, filled, or only its outline `line` pixels wide."""
    big = Image.new("RGBA", (size * SS, size * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(big)
    box = (0, 0, size * SS - 1, size * SS - 1)
    if line:
        d.rounded_rectangle(box, radius * SS, outline=WHITE, width=round(line * SS))
    else:
        d.rounded_rectangle(box, radius * SS, fill=WHITE)
    return big.resize((size, size), Image.LANCZOS)


def nine_patch(name, radius, line=0):
    middle = 2
    size = radius * 2 + middle
    content = rounded(size, radius, line)
    image = Image.new("RGBA", (size + 1, size + 1), (0, 0, 0, 0))
    image.paste(content, (1, 1))
    for i in range(radius, radius + middle):
        image.putpixel((1 + i, 0), (0, 0, 0, 255))
        image.putpixel((0, 1 + i), (0, 0, 0, 255))
    image.save(os.path.join(OUT, name + ".png"))


def circle(name, size, line=0):
    big = Image.new("RGBA", (size * SS, size * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(big)
    box = (0, 0, size * SS - 1, size * SS - 1)
    if line:
        d.ellipse(box, outline=WHITE, width=round(line * SS))
    else:
        d.ellipse(box, fill=WHITE)
    big.resize((size, size), Image.LANCZOS).save(os.path.join(OUT, name + ".png"))


def icon(name, draw, size=48):
    """An icon on a 24-unit grid, drawn by draw(d, s) where s scales grid units to pixels."""
    big = Image.new("RGBA", (size * SS, size * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(big)
    draw(d, size * SS / 24.0)
    big.resize((size, size), Image.LANCZOS).save(os.path.join(OUT, name + ".png"))


def stroke(d, s, points, width=2.0):
    pts = [(x * s, y * s) for x, y in points]
    w = round(width * s)
    d.line(pts, fill=WHITE, width=w, joint="curve")
    for x, y in pts:  # round caps
        d.ellipse((x - w / 2, y - w / 2, x + w / 2, y + w / 2), fill=WHITE)


def ring(d, s, cx, cy, r, width=2.0):
    w = width * s
    d.ellipse(((cx - r) * s - w / 2, (cy - r) * s - w / 2, (cx + r) * s + w / 2, (cy + r) * s + w / 2), outline=WHITE, width=round(w))


def clock(d, s):
    ring(d, s, 12, 12, 9)
    stroke(d, s, [(12, 7), (12, 12), (15, 14)])


def gear(d, s):
    cx = cy = 12
    for k in range(8):
        a = k * math.pi / 4
        stroke(d, s, [(cx + 6.5 * math.cos(a), cy + 6.5 * math.sin(a)), (cx + 9.5 * math.cos(a), cy + 9.5 * math.sin(a))], 3.2)
    ring(d, s, cx, cy, 6.5)
    ring(d, s, cx, cy, 2.6)


def mic(d, s):
    w = round(2 * s)
    d.rounded_rectangle((9 * s, 3 * s, 15 * s, 14 * s), 3 * s, outline=WHITE, width=w)
    d.arc((5 * s, 4 * s, 19 * s, 18 * s), 0, 180, fill=WHITE, width=w)
    stroke(d, s, [(12, 18), (12, 21)])


def send(d, s):
    stroke(d, s, [(5, 12), (19, 12)], 2.4)
    stroke(d, s, [(13, 6), (19, 12), (13, 18)], 2.4)


def back(d, s):
    stroke(d, s, [(19, 12), (5, 12)])
    stroke(d, s, [(11, 6), (5, 12), (11, 18)])


def close(d, s):
    stroke(d, s, [(6, 6), (18, 18)])
    stroke(d, s, [(18, 6), (6, 18)])


def person(d, s):
    ring(d, s, 12, 8, 4)
    w = round(2 * s)
    d.arc((4 * s, 13 * s, 20 * s, 29 * s), 180, 360, fill=WHITE, width=w)


def main():
    os.makedirs(OUT, exist_ok=True)
    nine_patch("round18", 18)
    nine_patch("round18_line", 18, 1.2)
    nine_patch("round32", 32)
    nine_patch("round32_line3", 32, 3)
    nine_patch("round18_line3", 18, 3)
    nine_patch("pill", 20)
    nine_patch("pill_line", 20, 1.2)
    nine_patch("round12", 12)
    nine_patch("round12_line", 12, 1.2)
    nine_patch("round8", 8)
    nine_patch("round6", 6)
    nine_patch("round6_line3", 6, 3)
    circle("circle", 128)
    circle("circle_line", 128, 3)
    circle("circle_line6", 128, 7)
    for name, draw in [("clock", clock), ("gear", gear), ("mic", mic), ("send", send), ("back", back), ("close", close), ("person", person)]:
        icon("icon_" + name, draw)
    print("textures in", os.path.normpath(OUT))


if __name__ == "__main__":
    main()
