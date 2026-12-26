"""Makes the Simplified Chinese glyphs the game's own Chinese fonts lack (2026-12-22).

The game's "CN" font set is cut from Noto Sans TC (a Traditional Chinese face): about 2,400 characters of
GB2312 are not in it (还 这 吗 烦 饥 ...), so they vanish from any Chinese text, the game's own menus included.
This draws exactly those characters from Noto Sans SC (SIL Open Font Licence) in the eight sizes the game's
Chinese fonts come in, as AngelCode .fnt files that llmnpc.NpcFonts grafts onto the loaded fonts.

    python scripts/make_sc_font.py
"""
import re
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

GAME = Path(__import__("os").environ["LLMNPC_GAME"] + "/media/fonts")
FACE = "fonts/NotoSansSC-VF.ttf"     # github.com/google/fonts, ofl/notosanssc
OUT = Path(__file__).resolve().parents[1] / "game/LLMNPC/42/media/llmnpc_fonts"
PAGE = 512


def fnt_chars(path: Path) -> dict[int, dict[str, int]]:
    chars = {}
    for line in path.read_text(encoding="latin-1").splitlines():
        if line.startswith("char id="):
            row = {k: int(v) for k, v in re.findall(r"(\w+)=(-?\d+)", line)}
            chars[row["id"]] = row
    return chars


def sizes() -> dict[int, dict[str, int]]:
    """Line height -> the game's own 你 at that size (what our glyphs are matched to)."""
    found = {}
    for fnt in sorted(GAME.glob("CN/*x/zomboid*Chinese.fnt")):
        head = fnt.read_text(encoding="latin-1")[:600]
        line = int(re.search(r"lineHeight=(\d+)", head).group(1))
        if line not in found:
            found[line] = dict(fnt_chars(fnt)[ord("你")], base=int(re.search(r"base=(\d+)", head).group(1)))
    return found


def wanted() -> list[int]:
    have = set(fnt_chars(GAME / "CN/1x/zomboidSmallChinese.fnt"))
    gb = set()
    for hi in range(0xA1, 0xF8):
        for lo in range(0xA1, 0xFF):
            try:
                gb.add(ord(bytes([hi, lo]).decode("gb2312")))
            except UnicodeDecodeError:
                pass
    return sorted(c for c in gb - have if c > 0x2E7F)     # Han and CJK punctuation only


def face(em: int) -> ImageFont.FreeTypeFont:
    font = ImageFont.truetype(FACE, em)
    font.set_variation_by_axes([600])     # SemiBold, as the game's
    return font


def make(line: int, ref: dict[str, int], codes: list[int]) -> None:
    font = face(ref["xadvance"])
    # The em that gives 你 the game's height; then its top goes where the game's 你 has it.
    for em in range(ref["xadvance"] - 3, ref["xadvance"] + 4):
        trial = face(em)
        box = trial.getbbox("你")
        if box[3] - box[1] >= ref["height"]:
            font = trial
            break
    shift = ref["yoffset"] - font.getbbox("你")[1]
    advance = ref["xadvance"]
    pages, rows = [], []
    page = Image.new("L", (PAGE, PAGE), 0)
    x = y = tall = 0
    for code in codes:
        ch = chr(code)
        box = font.getbbox(ch)
        w, h = box[2] - box[0], box[3] - box[1]
        if w <= 0 or h <= 0:
            continue
        if x + w + 1 > PAGE:
            x, y, tall = 0, y + tall + 1, 0
        if y + h + 1 > PAGE:
            pages.append(page)
            page = Image.new("L", (PAGE, PAGE), 0)
            x = y = tall = 0
        ImageDraw.Draw(page).text((x - box[0], y - box[1]), ch, font=font, fill=255)
        rows.append(f"char id={code} x={x} y={y} width={w} height={h} xoffset={box[0]} yoffset={max(0, box[1] + shift)} "
                    f"xadvance={max(advance, round(font.getlength(ch)))} page={len(pages)} chnl=15")
        x, tall = x + w + 1, max(tall, h)
    pages.append(page)
    name = f"sc{line}"
    head = [f'info face="Noto Sans SC SemiBold" size={line} bold=0 italic=0 charset="" unicode=1 stretchH=100 smooth=1 aa=2 '
            f"padding=0,0,0,0 spacing=1,1 outline=0",
            f"common lineHeight={line} base={ref['base']} scaleW={PAGE} scaleH={PAGE} pages={len(pages)} packed=0 "
            f"alphaChnl=0 redChnl=4 greenChnl=4 blueChnl=4"]
    head += [f'page id={i} file="{name}_{i:02d}.png"' for i in range(len(pages))]
    head.append(f"chars count={len(rows)}")
    (OUT / f"{name}.fnt").write_text("\n".join(head + rows) + "\n", encoding="ascii", newline="\n")
    for i, img in enumerate(pages):
        white = Image.new("L", img.size, 255)
        Image.merge("LA", (white, img)).save(OUT / f"{name}_{i:02d}.png", optimize=True)
    print(f"{name}: {len(rows)} characters, {len(pages)} pages, em {font.size}")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("sc*"):
        old.unlink()
    codes = wanted()
    for line, ref in sorted(sizes().items()):
        make(line, ref, codes)
    (OUT / "OFL-NotoSansSC.txt").write_bytes(Path("fonts/OFL-NotoSansSC.txt").read_bytes())
    total = sum(f.stat().st_size for f in OUT.iterdir())
    print(f"{len(codes)} characters wanted; {total // 1024} KB in {OUT}")


if __name__ == "__main__":
    main()
