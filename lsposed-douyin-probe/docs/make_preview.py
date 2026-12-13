from PIL import Image, ImageDraw, ImageFont

S = 3
W, H = 340 * S, 185 * S
base = Image.new("RGBA", (W, H), (16, 19, 26, 255))
d = ImageDraw.Draw(base)

for y in range(H):
    t = y / H
    d.line([(0, y), (W, y)], fill=(int(30 + 36 * (1 - t)), int(34 + 22 * (1 - t)), int(52 + 36 * (1 - t)), 255))
d.ellipse([-W * 0.5, H * 0.2, W * 0.7, H * 1.6], fill=(84, 46, 136, 52))
for i in range(44):
    a = int(90 * (i / 44) ** 2)
    d.rectangle([0, i, W, i + 1], fill=(0, 0, 0, a))
    d.rectangle([0, H - i - 1, W, H - i], fill=(0, 0, 0, a))

CNR = "C:/Windows/Fonts/msyh.ttc"
MONOB = "C:/Windows/Fonts/consolab.ttf"

def f(p, dp): return ImageFont.truetype(p, int(dp * S))
def text(xy, s, font, fill): d.text(xy, s, font=font, fill=fill)
def rr(box, r, fill, outline=None, wpx=1):
    d.rounded_rectangle(box, radius=r, fill=fill, outline=outline, width=wpx)

x0, y0, cw, pad = 12 * S, 16 * S, 196 * S, 10 * S

overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
od = ImageDraw.Draw(overlay)

def otext(xy, s, font, fill): od.text(xy, s, font=font, fill=fill)
def orr(box, r, fill): od.rounded_rectangle(box, radius=r, fill=fill)

# accent line
for px in range(28 * S):
    t = px / (28 * S)
    od.line([(x0 + pad + px, y0 + 8 * S), (x0 + pad + px, y0 + 9.5 * S)],
            fill=(int(0x37 + (0x8B - 0x37) * t), int(0xE6 + (0x5C - 0xE6) * t), 255, 255))

chip_font = f(MONOB, 8)
cursor = y0 + 8 * S + 1.5 * S + 6 * S

# header
od.ellipse([x0 + pad, cursor + 2.5 * S, x0 + pad + 4 * S, cursor + 6.5 * S], fill=(0x37, 0xE6, 0xFF, 255))
otext((x0 + pad + 8 * S, cursor - 0.5 * S), "播放信息", f(CNR, 8.5), (0xAE, 0xBA, 0xCE, 200))
c_w = d.textlength("H.265", font=chip_font) + 8 * S
cx = x0 + cw - pad - c_w
orr([cx, cursor - 1 * S, cx + c_w, cursor + 9 * S], 4 * S, (0x8F, 0xBE, 0xFF, 40))
otext((cx + 4 * S, cursor + 0.5 * S), "H.265", chip_font, (0x8F, 0xBE, 0xFF, 255))
cursor += 11 * S + 4 * S

# resolution + quality chip
otext((x0 + pad, cursor - 3 * S), "1080 × 1920", f(MONOB, 16), (244, 248, 255, 255))
q_w = d.textlength("1080p", font=chip_font) + 8 * S
qx = x0 + cw - pad - q_w
orr([qx, cursor + 0.5 * S, qx + q_w, cursor + 10.5 * S], 4 * S, (0x37, 0xE6, 0xFF, 40))
otext((qx + 4 * S, cursor + 1.5 * S), "1080p", chip_font, (0x37, 0xE6, 0xFF, 255))
cursor += 18 * S

# hairline
od.line([(x0 + pad, cursor + 1.5 * S), (x0 + cw - pad, cursor + 1.5 * S)], fill=(255, 255, 255, 26))
cursor += 6 * S

# bitrate block
otext((x0 + pad, cursor - 3 * S), "4.12 Mbps", f(MONOB, 11), (244, 248, 255, 255))
cursor += 13 * S
otext((x0 + pad, cursor - 3 * S), "0.52 MB/s · 30 fps", f(CNR, 8), (0xA2, 0xB0, 0xC4, 160))
cursor += 10 * S
otext((x0 + pad, cursor - 2 * S), "硬解 · c2.qti.hevc.decoder", f(CNR, 8), (0xA2, 0xB0, 0xC4, 160))
cursor += 10 * S
otext((x0 + pad, cursor), "单击换单位 · 双击收起", f(CNR, 7.5), (0xA2, 0xB0, 0xC4, 140))

content = overlay.getbbox()
card_bottom = content[3] + 8 * S
rr([x0, y0, x0 + cw, card_bottom], 14 * S, (15, 23, 33, 246), (255, 255, 255, 34), 2)
base = Image.alpha_composite(base, overlay)
d = ImageDraw.Draw(base)

# collapsed pill
px0, py0 = 12 * S, card_bottom + 8 * S
pill_font = f(MONOB, 9)
pill_str = "1080p · 4.12 Mbps · 30fps"
ph = 18 * S
pw = d.textlength(pill_str, font=pill_font) + 26 * S
rr([px0, py0, px0 + pw, py0 + ph], ph // 2, (15, 23, 33, 246), (0x37, 0xE6, 0xFF, 85), max(1, S))
d.ellipse([px0 + 8 * S, py0 + ph / 2 - 2 * S, px0 + 12 * S, py0 + ph / 2 + 2 * S], fill=(0x37, 0xE6, 0xFF, 255))
text((px0 + 17 * S, py0 + 3.5 * S), pill_str, pill_font, (244, 248, 255, 255))

img = base.convert("RGB")
img.save("hud-preview.png")
print("ok", img.size)
