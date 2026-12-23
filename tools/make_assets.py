#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
用来生成logo
Author: Jaryan
Date: 2026-12-24
Version: 1.0.0
"""
import os
import random

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
LOGO = os.path.join(ROOT, "LOGO.jpg")

PAPER = (242, 240, 235, 255)
DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}


def make_icons():
    logo = Image.open(LOGO).convert("RGBA")
    for density, scale in DENSITIES.items():
        size = int(round(108 * scale))
        target = int(round(size * 0.68))
        art = logo.resize((target, target), Image.LANCZOS)

        mask = Image.new("L", (target, target), 0)
        ImageDraw.Draw(mask).rounded_rectangle(
            [0, 0, target - 1, target - 1], radius=int(target * 0.16), fill=255
        )
        mask = mask.filter(ImageFilter.GaussianBlur(max(1, int(target * 0.015))))

        canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        canvas.paste(art, ((size - target) // 2, (size - target) // 2), mask)

        out_dir = os.path.join(RES, f"drawable-{density}")
        os.makedirs(out_dir, exist_ok=True)
        canvas.save(os.path.join(out_dir, "ic_launcher_foreground.png"))

        gray = logo.convert("L").resize((target, target), Image.LANCZOS)
        mono = Image.new("RGBA", (target, target), (0, 0, 0, 0))
        mono.putalpha(gray.point(lambda v: max(0, min(255, int((205 - v) * 1.5)))))
        mono.putalpha(
            Image.composite(mono.getchannel("A"), Image.new("L", (target, target), 0), mask)
        )
        mono_canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        mono_canvas.paste(mono, ((size - target) // 2, (size - target) // 2), mono)
        mono_canvas.save(os.path.join(out_dir, "ic_launcher_monochrome.png"))

        preview = Image.new("RGBA", (size, size), PAPER)
        preview.alpha_composite(canvas)
        circle = Image.new("L", (size, size), 0)
        ImageDraw.Draw(circle).ellipse([0, 0, size - 1, size - 1], fill=255)
        preview.putalpha(circle)
        if density == "xxxhdpi":
            preview.save(os.path.join(ROOT, "tools", "icon-preview.png"))


def make_paper():
    rnd = random.Random(7)
    n = 160
    tile = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    px = tile.load()
    for y in range(n):
        for x in range(n):
            v = rnd.random()
            if v < 0.10:
                px[x, y] = (92, 84, 68, rnd.randint(4, 9))
            elif v < 0.16:
                px[x, y] = (255, 255, 248, rnd.randint(4, 8))
    draw = ImageDraw.Draw(tile)
    for _ in range(6):
        x0, y0 = rnd.randrange(n), rnd.randrange(n)
        draw.line([(x0, y0), (x0 + rnd.randint(8, 30), y0 + rnd.randint(-2, 2))],
                  fill=(110, 100, 82, 5), width=1)

    out_dir = os.path.join(RES, "drawable-nodpi")
    os.makedirs(out_dir, exist_ok=True)
    tile.save(os.path.join(out_dir, "paper_grain.png"))


if __name__ == "__main__":
    make_icons()
    make_paper()
    print("done")
