#!/usr/bin/env python3
"""Builds the target dummy's 64x64 Minecraft skin (classic arms) from two Z-Image material textures.

    python3 make_skin.py burlap.png wood.png dummy-skin.png [preview.png]

The materials were made with
    zimg gen "coarse natural burlap sack fabric, tight woven jute fibres, beige and light tan colour with darker
              brown fibre flecks, top-down view, flat even lighting" --texture --width 512 --height 512
    zimg gen "rough weathered pine wood surface with vertical grain, warm medium brown with darker brown streaks and
              small knots, top-down view, flat even lighting" --texture --width 512 --height 512
A burlap sack head with stitched eyes and a rope at the neck, a burlap body with a target on the chest, burlap arms
with straw at the hands, and wooden post legs. The finished skin is uploaded once through MineSkin; see README.
"""
import random
import sys

from PIL import Image, ImageEnhance

PATCH = 6  # Material pixels averaged into one skin pixel.
THREAD = (74, 48, 28, 255)
ROPE_DARK = (112, 84, 46, 255)
ROPE_LIGHT = (150, 118, 70, 255)
STRAW = [(222, 190, 92, 255), (200, 166, 72, 255), (236, 208, 120, 255)]
RED = (176, 34, 34, 255)
WHITE = (236, 230, 214, 255)

random.seed(26)


def material(path, contrast):
    image = Image.open(path).convert("RGB")
    return ImageEnhance.Contrast(image).enhance(contrast)


def sample(source, width, height):
    """A width x height patch of the material, each pixel the average of PATCH x PATCH texels, from a random spot."""
    x = random.randrange(0, source.width - width * PATCH)
    y = random.randrange(0, source.height - height * PATCH)
    crop = source.crop((x, y, x + width * PATCH, y + height * PATCH))
    return crop.resize((width, height), Image.BOX).convert("RGBA")


def shade(face, top=1.06, bottom=0.86):
    """Lighter at the top of a face, darker at the bottom, like the game's own skins."""
    pixels = face.load()
    for y in range(face.height):
        f = top + (bottom - top) * (y / max(1, face.height - 1))
        for x in range(face.width):
            r, g, b, a = pixels[x, y]
            pixels[x, y] = (min(255, int(r * f)), min(255, int(g * f)), min(255, int(b * f)), a)
    return face


def box(skin, source, origin, size, shading=True):
    """The six faces of a cuboid at its UV origin, with the standard Minecraft layout. size = (w, h, d)."""
    u, v = origin
    w, h, d = size
    faces = {
        "top": (u + d, v, w, d), "bottom": (u + d + w, v, w, d),
        "right": (u, v + d, d, h), "front": (u + d, v + d, w, h),
        "left": (u + d + w, v + d, d, h), "back": (u + d + w + d, v + d, w, h),
    }
    for name, (x, y, fw, fh) in faces.items():
        face = sample(source, fw, fh)
        if shading and name not in ("top", "bottom"):
            shade(face)
        elif name == "bottom":
            shade(face, 0.82, 0.82)
        skin.paste(face, (x, y))
    return faces


def put(skin, x, y, color):
    skin.putpixel((x, y), color)


def main():
    burlap_path, wood_path, out = sys.argv[1:4]
    preview = sys.argv[4] if len(sys.argv) > 4 else None
    burlap = material(burlap_path, 1.6)
    wood = material(wood_path, 1.3)
    skin = Image.new("RGBA", (64, 64), (0, 0, 0, 0))

    head = box(skin, burlap, (0, 0), (8, 8, 8))
    box(skin, burlap, (16, 16), (8, 12, 4))  # Body
    right_arm = box(skin, burlap, (40, 16), (4, 12, 4))
    left_arm = box(skin, burlap, (32, 48), (4, 12, 4))
    box(skin, wood, (0, 16), (4, 12, 4))  # Right leg
    box(skin, wood, (16, 48), (4, 12, 4))  # Left leg

    # Face: stitched X eyes and a stitched mouth.
    fx, fy = head["front"][0], head["front"][1]
    for ex in (0, 5):
        for dx, dy in ((0, 0), (2, 0), (1, 1), (0, 2), (2, 2)):
            put(skin, fx + ex + dx, fy + 1 + dy, THREAD)
    for mx, my in ((1, 5), (2, 6), (3, 5), (4, 6), (5, 5), (6, 6)):
        put(skin, fx + mx, fy + my, THREAD)

    # Seam down the back of the sack.
    bx, by = head["back"][0], head["back"][1]
    for y in range(0, 8, 2):
        put(skin, bx + 4, by + y, THREAD)

    # Rope around the neck: the bottom row of the hat layer's side faces, twisted.
    for name in ("right", "front", "left", "back"):
        x, y, w, h = head[name]
        for i in range(w):
            put(skin, x + 32 + i, y + h - 1, ROPE_LIGHT if (i + (x // 8)) % 2 == 0 else ROPE_DARK)
    # The knot, on the front, hanging below.
    put(skin, fx + 32 + 3, fy + 6, ROPE_DARK)
    put(skin, fx + 32 + 4, fy + 6, ROPE_LIGHT)

    # Target on the chest: red and white rings around the middle of the 8 x 12 front.
    cx, cy = 24, 25
    for y in range(20, 32):
        for x in range(20, 28):
            dist = ((x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2) ** 0.5
            for radius, color in ((1.2, RED), (2.3, WHITE), (3.4, RED), (4.2, WHITE)):
                if dist < radius:
                    put(skin, x, y, color)
                    break

    # Stitched cuffs and straw at the hands.
    for arm in (right_arm, left_arm):
        for name in ("right", "front", "left", "back"):
            x, y, w, h = arm[name]
            for i in range(w):
                put(skin, x + i, y + h - 3, THREAD if i % 2 == 0 else skin.getpixel((x + i, y + h - 3)))
                put(skin, x + i, y + h - 1, random.choice(STRAW))
                if random.random() < 0.6:
                    put(skin, x + i, y + h - 2, random.choice(STRAW))
        x, y, w, h = arm["bottom"]
        for i in range(w):
            for j in range(h):
                put(skin, x + i, y + j, random.choice(STRAW))

    skin.save(out)

    if preview:
        # Front view, the way the dummy faces you, 10x.
        front = Image.new("RGBA", (16, 32), (60, 60, 60, 255))
        def face(region, dest):
            x, y, w, h = region
            front.alpha_composite(skin.crop((x, y, x + w, y + h)), dest)
        face(head["front"], (4, 0))
        hat = (head["front"][0] + 32, head["front"][1], 8, 8)
        face(hat, (4, 0))
        face((20, 20, 8, 12), (4, 8))
        face((44, 20, 4, 12), (0, 8))
        face((36, 52, 4, 12), (12, 8))
        face((4, 20, 4, 12), (4, 20))
        face((20, 52, 4, 12), (8, 20))
        sheet = Image.new("RGBA", (16 * 10 + 64 * 5 + 20, 64 * 5), (40, 40, 40, 255))
        sheet.alpha_composite(front.resize((160, 320), Image.NEAREST), (0, 0))
        sheet.alpha_composite(skin.resize((320, 320), Image.NEAREST), (180, 0))
        sheet.save(preview)


if __name__ == "__main__":
    main()
