"""Gera o ícone do app a partir do logo oficial (docs/brand/qiwi-maker.webp).
- primeiro plano: a imagem original inteira, ocupando a janela visível de 72 dp do ícone adaptativo;
- fundo: a mesma imagem esticada e suavizada (só aparece na animação de paralaxe);
- monocromático (Android 13+): silhueta branca do emblema;
- ícones legados (quadrado e redondo): a própria imagem."""
import sys, os, numpy as np
from PIL import Image, ImageDraw, ImageFilter
src = Image.open(sys.argv[1]).convert('RGB'); res = sys.argv[2]
a = np.asarray(src).astype(int)
white = (a[..., 0] > 205) & (a[..., 1] > 205) & (a[..., 2] > 205)
mono = Image.fromarray(np.dstack([np.full(white.shape, 255, np.uint8)] * 3 + [(white * 255).astype(np.uint8)]), 'RGBA')
dens = {'mdpi': 1, 'hdpi': 1.5, 'xhdpi': 2, 'xxhdpi': 3, 'xxxhdpi': 4}
for d, f in dens.items():
    out = f'{res}/mipmap-{d}'; os.makedirs(out, exist_ok=True)
    n = int(108 * f); w = int(72 * f); off = (n - w) // 2
    bg = src.resize((n, n), Image.LANCZOS).filter(ImageFilter.GaussianBlur(2 * f))
    bg.save(f'{out}/ic_launcher_background.png', optimize=True)
    fg = Image.new('RGBA', (n, n), (0, 0, 0, 0)); fg.paste(src.resize((w, w), Image.LANCZOS).convert('RGBA'), (off, off))
    fg.save(f'{out}/ic_launcher_foreground.png', optimize=True)
    mm = Image.new('RGBA', (n, n), (0, 0, 0, 0)); mm.alpha_composite(mono.resize((w, w), Image.LANCZOS), (off, off))
    mm.save(f'{out}/ic_launcher_monochrome.png', optimize=True)
    s = int(48 * f)
    leg = src.resize((s, s), Image.LANCZOS).convert('RGBA'); leg.save(f'{out}/ic_launcher_legacy.png', optimize=True)
    m = Image.new('L', (s * 4, s * 4), 0); ImageDraw.Draw(m).ellipse((0, 0, s * 4 - 1, s * 4 - 1), fill=255)
    m = m.resize((s, s), Image.LANCZOS); rd = Image.new('RGBA', (s, s), (0, 0, 0, 0)); rd.paste(leg, (0, 0), m)
    rd.save(f'{out}/ic_launcher_round_legacy.png', optimize=True)
# prévia
n = 432; fg = Image.open(f'{res}/mipmap-xxxhdpi/ic_launcher_foreground.png'); bg = Image.open(f'{res}/mipmap-xxxhdpi/ic_launcher_background.png').convert('RGBA')
full = bg.copy(); full.alpha_composite(fg)
sheet = Image.new('RGBA', (n * 3 + 40, n), (225, 225, 225, 255))
for i, shape in enumerate(('circle', 'squircle', 'plain')):
    layer = full.crop((0, 0, 432, 432)).resize((n, n))
    m = Image.new('L', (n, n), 0); dr = ImageDraw.Draw(m)
    win = int(n * 72 / 108); o = (n - win) // 2
    if shape == 'circle': dr.ellipse((o, o, o + win, o + win), fill=255)
    elif shape == 'squircle': dr.rounded_rectangle((o, o, o + win, o + win), radius=int(win * .3), fill=255)
    else: dr.rectangle((o, o, o + win, o + win), fill=255)
    cell = Image.new('RGBA', (n, n), (0, 0, 0, 0)); cell.paste(layer, (0, 0), m)
    sheet.alpha_composite(cell, (i * (n + 20), 0))
sheet.convert('RGB').save('preview_v3.png')
