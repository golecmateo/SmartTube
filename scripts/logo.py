"""logo.py — Procedural geometric logo generator for IMAGO (48x48 mathematical grid).

Two mirrored Cobalt Blue (#5B93FF -> #2A63E0) widescreen aperture brackets framing a centered
Warm Amber (#FFBE3D -> #F5930A) 45-degree diamond focal spark — clean, language-neutral,
zero play-button cliche, crisp from 16px to 512px on dark and light surfaces.

Generates:
  docs/logo.svg, docs/logo.png (512x512)
  smarttubetv/src/stbeta/res/mipmap-nodpi/app_icon.png (512x512)
  smarttubetv/src/stbeta/res/mipmap-nodpi-v30/app_icon.png (512x512)
  smarttubetv/src/stbeta/res/mipmap-nodpi/app_banner.png (640x360 TV banner)
  smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo.png (420x120 Browse wordmark)
  smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo_semi_red.png (420x120)
  smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo_semi_grey.png (420x120)
"""
import io
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)

BLUE = ((0x5B, 0x93, 0xFF), (0x2A, 0x63, 0xE0))
AMBER = ((0xFF, 0xBE, 0x3D), (0xF5, 0x93, 0x0A))
BG_GRAPHITE = (0x11, 0x12, 0x15)
BG_SURFACE = (0x18, 0x1A, 0x1F)
INK_PRIMARY = (0xF2, 0xF4, 0xF8)


def mark_shapes():
    """Symmetrical widescreen framing brackets (Cobalt Blue) cradling a central focal diamond (Warm Amber)."""
    # Left C-bracket with 45-degree inner chamfers (width 15, height 30, thickness 7.5)
    left_bracket = [
        (3.5, 9.0),
        (19.5, 9.0),
        (19.5, 16.5),
        (11.0, 16.5),
        (11.0, 31.5),
        (19.5, 31.5),
        (19.5, 39.0),
        (3.5, 39.0),
    ]
    right_bracket = [(48.0 - x, y) for x, y in reversed(left_bracket)]
    # Outer corners softly rounded (3.4), inner notch crisp (1.6)
    b_rad_l = [3.6, 2.0, 2.0, 1.8, 1.8, 2.0, 2.0, 3.6]
    b_rad_r = list(reversed(b_rad_l))

    # Centered Warm Amber 45-degree diamond spark (focal image point)
    r = 7.6
    cx, cy = 24.0, 24.0
    diamond = [(cx, cy - r), (cx + r, cy), (cx, cy + r), (cx - r, cy)]
    d_rad = [2.0, 2.0, 2.0, 2.0]

    return (
        (left_bracket, b_rad_l, BLUE),
        (right_bracket, b_rad_r, BLUE),
        (diamond, d_rad, AMBER),
    )


def arcs(pts, rad):
    out = []
    n_pts = len(pts)
    for n, (x, y) in enumerate(pts):
        (ax, ay), (bx, by), r = pts[n - 1], pts[(n + 1) % n_pts], rad[n]
        la, lb = math.hypot(ax - x, ay - y), math.hypot(bx - x, by - y)
        ux, uy, wx, wy = (ax - x) / la, (ay - y) / la, (bx - x) / lb, (by - y) / lb
        cos_a = max(-1.0, min(1.0, ux * wx + uy * wy))
        h = math.tan(math.acos(cos_a) / 2.0)
        d = min(r / h if h > 1e-6 else 0.0, la * 0.48, lb * 0.48)
        out.append(((x + ux * d, y + uy * d), (x + wx * d, y + wy * d), d * h, ux * wy - uy * wx < 0, (x, y)))
    return out


def outline(pts, rad):
    out = []
    for (px, py), (qx, qy), r, cw, (x, y) in arcs(pts, rad):
        if r < 1e-4:
            out.append((x, y))
            continue
        mx, my = (px + qx) / 2.0 - x, (py + qy) / 2.0 - y
        d2 = (px - x) ** 2 + (py - y) ** 2
        f = (d2 + r * r) / math.sqrt(d2 + r * r) / math.hypot(mx, my)
        cx, cy = x + mx * f, y + my * f
        a, e = math.atan2(py - cy, px - cx), math.atan2(qy - cy, qx - cx)
        e = (e - a + math.pi) % (2 * math.pi) - math.pi
        out += [(cx + r * math.cos(a + e * t / 12), cy + r * math.sin(a + e * t / 12)) for t in range(13)]
    return out


def rasterize_shapes(buf, w, h, ox, oy, scale, shapes, sub=8):
    for pts, rad, (top, bot) in shapes:
        poly = outline(pts, rad)
        y0 = min(y for _, y in poly)
        y1 = max(y for _, y in poly)
        sp = [(ox + x * scale / 48.0, oy + y * scale / 48.0) for x, y in poly]
        min_py = max(0, int(math.floor(min(y for _, y in sp))))
        max_py = min(h - 1, int(math.ceil(max(y for _, y in sp))))
        for py in range(min_py, max_py + 1):
            cov = {}
            for s in range(sub):
                sy = py + (s + 0.5) / sub
                xs = []
                n = len(sp)
                for idx in range(n):
                    x_a, y_a = sp[idx - 1]
                    x_b, y_b = sp[idx]
                    if (y_a <= sy) != (y_b <= sy):
                        xs.append(x_a + (sy - y_a) * (x_b - x_a) / (y_b - y_a))
                xs.sort()
                for x0, x1 in zip(xs[::2], xs[1::2]):
                    ix0 = max(0, int(math.floor(x0)))
                    ix1 = min(w - 1, int(math.floor(x1)))
                    for ix in range(ix0, ix1 + 1):
                        seg = max(0.0, min(x1, ix + 1.0) - max(x0, float(ix))) / sub
                        if seg > 0.0:
                            cov[ix] = cov.get(ix, 0.0) + seg
            if not cov:
                continue
            gy = (py + 0.5 - oy) * 48.0 / scale
            t = max(0.0, min(1.0, (gy - y0) / max(1e-5, y1 - y0)))
            cr = top[0] + (bot[0] - top[0]) * t
            cg = top[1] + (bot[1] - top[1]) * t
            cb = top[2] + (bot[2] - top[2]) * t
            row = buf[py]
            for ix, a in cov.items():
                if a > 1.0:
                    a = 1.0
                pr, pg, pb, pa = row[ix]
                row[ix] = (
                    cr * a + pr * (1.0 - a),
                    cg * a + pg * (1.0 - a),
                    cb * a + pb * (1.0 - a),
                    a + pa * (1.0 - a),
                )


def encode_png(buf, w, h):
    rows = []
    for row in buf:
        line = bytearray(1 + w * 4)
        off = 1
        for r, g, b, a in row:
            if a > 1e-6:
                line[off] = min(255, max(0, round(r / a)))
                line[off + 1] = min(255, max(0, round(g / a)))
                line[off + 2] = min(255, max(0, round(b / a)))
                line[off + 3] = min(255, max(0, round(a * 255)))
            off += 4
        rows.append(bytes(line))
    raw = b"".join(rows)
    part = lambda tag, data: struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
    return (
        b"\x89PNG\r\n\x1a\n"
        + part(b"IHDR", struct.pack(">2I5B", w, h, 8, 6, 0, 0, 0))
        + part(b"IDAT", zlib.compress(raw, 9))
        + part(b"IEND", b"")
    )


def make_svg():
    lines = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" role="img" aria-label="IMAGO">']
    body = []
    for n, (pts, rad, (top, bot)) in enumerate(mark_shapes()):
        d = ""
        for (px, py), (qx, qy), r, cw, _ in arcs(pts, rad):
            d += "%s%.2f %.2fA%.2f %.2f 0 0 %d %.2f %.2f" % ("L" if d else "M", px, py, r, r, cw, qx, qy)
        lines.append(
            '<linearGradient id="g%d" x2="0" y2="1"><stop stop-color="#%02X%02X%02X"/><stop offset="1" stop-color="#%02X%02X%02X"/></linearGradient>'
            % ((n,) + top + bot)
        )
        body.append('<path fill="url(#g%d)" d="%sZ"/>' % (n, d))
    return "\n".join(lines + body + ["</svg>", ""])


def fill_bg(w, h, color, alpha=1.0):
    c = (color[0] * alpha, color[1] * alpha, color[2] * alpha, alpha)
    return [[c for _ in range(w)] for _ in range(h)]


def render_app_icon(size=512, with_bg=True):
    buf = fill_bg(size, size, BG_SURFACE, 1.0) if with_bg else [[(0.0, 0.0, 0.0, 0.0)] * size for _ in range(size)]
    pad = size * (0.12 if with_bg else 0.04)
    rasterize_shapes(buf, size, size, pad, pad, size - 2 * pad, mark_shapes(), sub=8)
    return encode_png(buf, size, size)


def render_wordmark_png(w, h, with_bg=False):
    from PIL import Image, ImageDraw, ImageFont

    mark_size = int(round(h * (0.52 if with_bg else 0.78)))
    mark_img = Image.open(io.BytesIO(render_app_icon(mark_size, with_bg=False))).convert("RGBA")

    canvas = Image.new("RGBA", (w, h), BG_GRAPHITE + (255,) if with_bg else (0, 0, 0, 0))

    font_path = r"C:\Windows\Fonts\seguisb.ttf"
    if not os.path.exists(font_path):
        font_path = r"C:\Windows\Fonts\segoeuib.ttf"
    font_size = int(round(h * (0.28 if with_bg else 0.50)))
    font = ImageFont.truetype(font_path, font_size)

    word = "IMAGO"
    tracking = max(2, int(round(font_size * 0.10)))
    draw = ImageDraw.Draw(canvas)
    char_boxes = [draw.textbbox((0, 0), ch, font=font) for ch in word]
    char_widths = [b[2] - b[0] for b in char_boxes]
    text_w = sum(char_widths) + tracking * (len(word) - 1)
    min_top = min(b[1] for b in char_boxes)
    max_bot = max(b[3] for b in char_boxes)
    text_h = max_bot - min_top

    gap = int(round(mark_size * 0.20))
    total_w = mark_size + gap + text_w
    ox = (w - total_w) // 2
    oy_mark = (h - mark_size) // 2
    oy_text = (h - text_h) // 2 - min_top

    canvas.alpha_composite(mark_img, (ox, oy_mark))
    cx = ox + mark_size + gap
    for ch, box, cw in zip(word, char_boxes, char_widths):
        draw.text((cx - box[0], oy_text), ch, font=font, fill=INK_PRIMARY + (255,))
        cx += cw + tracking

    out = io.BytesIO()
    canvas.save(out, format="PNG", optimize=True)
    return out.getvalue()


if __name__ == "__main__":
    os.makedirs("docs", exist_ok=True)
    with open("docs/logo.svg", "w", newline="\n") as f:
        f.write(make_svg())
    with open("docs/logo.png", "wb") as f:
        f.write(render_app_icon(512, with_bg=False))

    icon_bg = render_app_icon(512, with_bg=True)
    for p in (
        "smarttubetv/src/stbeta/res/mipmap-nodpi/app_icon.png",
        "smarttubetv/src/stbeta/res/mipmap-nodpi-v30/app_icon.png",
    ):
        with open(p, "wb") as f:
            f.write(icon_bg)

    banner = render_wordmark_png(640, 360, with_bg=True)
    with open("smarttubetv/src/stbeta/res/mipmap-nodpi/app_banner.png", "wb") as f:
        f.write(banner)

    wordmark = render_wordmark_png(420, 120, with_bg=False)
    for p in (
        "smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo.png",
        "smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo_semi_red.png",
        "smarttubetv/src/stbeta/res/mipmap-nodpi/app_logo_semi_grey.png",
    ):
        with open(p, "wb") as f:
            f.write(wordmark)

    print("Generated IMAGO SVG, icon, banner, and wordmark assets cleanly!")
