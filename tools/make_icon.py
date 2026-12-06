#!/usr/bin/env python3
"""Original procedural launcher icon (misty night forest + wooden cabin silhouette + glowing amber window)
for all Android mipmap densities. Pure Python (zero external deps/assets).
usage: make_icon.py <res dir>"""
import math, os, struct, sys, zlib

def write_png(path, w, h, rgba):
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF)
    raw = bytearray()
    row = w * 4
    for y in range(h):
        raw.append(0)
        raw.extend(rgba[y * row:(y + 1) * row])
    png = b'\x89PNG\r\n\x1a\n'
    png += chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
    png += chunk(b'IDAT', zlib.compress(bytes(raw), 9))
    png += chunk(b'IEND', b'')
    os.makedirs(os.path.dirname(path) or '.', exist_ok=True)
    with open(path, 'wb') as f:
        f.write(png)

def render(size):
    out = bytearray(size * size * 4)
    s = size / 512.0
    trees = [(82, 230, 58), (138, 255, 50), (376, 250, 52), (434, 224, 60)]
    for y in range(size):
        for x in range(size):
            px, py = (x + 0.5) / s, (y + 0.5) / s
            bx = max(16 + 108 - px, px - (496 - 108), 0.0)
            by = max(16 + 108 - py, py - (496 - 108), 0.0)
            if bx * bx + by * by > 108 * 108:
                continue
            # Misty midnight forest sky
            t = max(0.0, min(1.0, py / 512.0))
            r = int(14 + 18 * t)
            g = int(24 + 26 * t)
            b = int(26 + 20 * t)
            a = 255

            # Pale full moon glow upper-right
            md = math.hypot(px - 362.0, py - 122.0)
            if md < 42.0:
                r, g, b = 228, 232, 214
            elif md < 120.0:
                f = (1.0 - (md - 42.0) / 78.0) ** 2
                r = min(255, int(r + 58 * f))
                g = min(255, int(g + 64 * f))
                b = min(255, int(b + 54 * f))

            # Background pine tree silhouettes
            for tx, ty, tw in trees:
                if py >= ty and py <= 420:
                    tier = (py - ty) % 52.0
                    prog = (py - ty) / (420.0 - ty)
                    hw = tw * (0.25 + 0.75 * prog) * (0.55 + 0.45 * (tier / 52.0))
                    if abs(px - tx) <= hw:
                        r, g, b = 12, 20, 17

            # Ground / conveyor concrete slab
            if py > 392:
                r, g, b = 24, 28, 26
                if 418 <= py <= 434 and (int(px) // 36) % 2 == 0:
                    r, g, b = 46, 52, 48

            # Warm lantern glow around cabin window
            wd = math.hypot(px - 296.0, py - 318.0)
            if wd < 110.0 and py < 430:
                glow = (1.0 - wd / 110.0) ** 2
                r = min(255, int(r + 95 * glow))
                g = min(255, int(g + 56 * glow))
                b = min(255, int(b + 14 * glow))

            # Wooden cabin body + chimney + pitched roof
            if 316 <= px <= 346 and 166 <= py <= 246:
                r, g, b = 30, 26, 24  # chimney
            roof_y = 166.0 + abs(px - 256.0) * 0.62
            if py >= roof_y and py <= 264.0 and abs(px - 256.0) <= 156.0:
                r, g, b = 34, 24, 18  # pitched roof
                if abs(py - roof_y) < 10.0:
                    r, g, b = 52, 38, 28
            if 138 <= px <= 374 and 256 <= py <= 398:
                # Log wall stripes
                stripe = 1 if (int(py) // 18) % 2 == 0 else 0
                r, g, b = (48 + stripe * 8, 34 + stripe * 6, 24 + stripe * 4)
                # Door on left
                if 176 <= px <= 232 and 300 <= py <= 398:
                    r, g, b = 26, 18, 14
                    if math.hypot(px - 220.0, py - 352.0) < 4.5:
                        r, g, b = 212, 168, 86
                # Glowing amber window on right with cross mullions
                if 266 <= px <= 328 and 288 <= py <= 348:
                    if 294 <= px <= 300 or 315 <= py <= 321:
                        r, g, b = 36, 24, 16
                    else:
                        r, g, b = 248, 194, 88

            idx = (y * size + x) * 4
            out[idx:idx + 4] = bytes((r, g, b, a))
    return out

def main():
    res = sys.argv[1]
    sizes = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for k, sz in sizes.items():
        write_png(f'{res}/mipmap-{k}/ic_launcher.png', sz, sz, render(sz))
    write_png('docs/icon_512.png', 512, 512, render(512))

if __name__ == '__main__':
    main()
