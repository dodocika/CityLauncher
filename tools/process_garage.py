#!/usr/bin/env python3
"""
Processes Honda & Toyota studio car illustrations into compact transparent WebP assets
and surgical body-paint masks for real-time showroom paint recoloring in CityLauncher.
"""
import glob
import os
from collections import deque
from PIL import Image, ImageFilter

ART_DIR = "/home/antigravity/.gemini/jetski/brain/v1/default/jetski_remote_agents_3p_devbox/bae16e7c-39ae-495c-9d43-10b90ae3c935"
RES_DIR = "/home/antigravity/CarLauncher/app/src/main/res/drawable-nodpi"
SCRATCH_DIR = os.path.join(ART_DIR, "scratch")
os.makedirs(SCRATCH_DIR, exist_ok=True)


def latest_art(prefix: str) -> str:
    matches = sorted(glob.glob(os.path.join(ART_DIR, f"{prefix}_*.jpg")))
    if not matches:
        raise FileNotFoundError(f"No generated image matching {prefix}_*.jpg")
    return matches[-1]


def remove_white_bg(img: Image.Image) -> Image.Image:
    """Removes solid white outer studio background using BFS from borders with soft edge feathering."""
    rgba = img.convert("RGBA")
    w, h = rgba.size
    px = rgba.load()

    # If already has substantial transparency (e.g. existing Honda City PNGs), keep its alpha
    corners = [px[0, 0][3], px[w - 1, 0][3], px[0, h - 1][3], px[w - 1, h - 1][3]]
    if sum(1 for a in corners if a < 20) >= 3:
        return rgba

    visited = bytearray(w * h)
    bg = bytearray(w * h)
    q = deque()

    def is_bg_pixel(r, g, b):
        return r >= 232 and g >= 232 and b >= 232 and (max(r, g, b) - min(r, g, b)) <= 20

    for x in range(w):
        for y in (0, h - 1):
            idx = y * w + x
            if not visited[idx]:
                r, g, b, _ = px[x, y]
                if is_bg_pixel(r, g, b):
                    visited[idx] = 1
                    bg[idx] = 1
                    q.append((x, y))
    for y in range(h):
        for x in (0, w - 1):
            idx = y * w + x
            if not visited[idx]:
                r, g, b, _ = px[x, y]
                if is_bg_pixel(r, g, b):
                    visited[idx] = 1
                    bg[idx] = 1
                    q.append((x, y))

    while q:
        x, y = q.popleft()
        for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
            if 0 <= nx < w and 0 <= ny < h:
                idx = ny * w + nx
                if not visited[idx]:
                    visited[idx] = 1
                    r, g, b, _ = px[nx, ny]
                    if is_bg_pixel(r, g, b):
                        bg[idx] = 1
                        q.append((nx, ny))

    # Clear background and soften 1px anti-aliased fringe against white
    for y in range(h):
        row = y * w
        for x in range(w):
            if bg[row + x]:
                px[x, y] = (0, 0, 0, 0)
            else:
                # Check if adjacent to background (fringe pixel)
                near_bg = False
                for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                    if 0 <= nx < w and 0 <= ny < h and bg[ny * w + nx]:
                        near_bg = True
                        break
                if near_bg:
                    r, g, b, a = px[x, y]
                    lum = (r + g + b) // 3
                    if lum >= 220 and (max(r, g, b) - min(r, g, b)) <= 22:
                        new_a = max(0, min(255, int((248 - lum) * 7)))
                        px[x, y] = (r, g, b, new_a)

    return rgba


def fit_canvas(rgba: Image.Image, target_w: int, target_h: int, bottom_pad: int = 8) -> Image.Image:
    """Crops to non-transparent bounding box and fits cleanly centered & bottom-aligned."""
    bbox = rgba.getbbox()
    if bbox:
        rgba = rgba.crop(bbox)
    cw, ch = rgba.size
    avail_w = target_w - 24
    avail_h = target_h - bottom_pad - 16
    scale = min(avail_w / cw, avail_h / ch)
    nw = max(1, int(round(cw * scale)))
    nh = max(1, int(round(ch * scale)))
    resized = rgba.resize((nw, nh), Image.Resampling.LANCZOS)
    canvas = Image.new("RGBA", (target_w, target_h), (0, 0, 0, 0))
    ox = (target_w - nw) // 2
    oy = target_h - bottom_pad - nh
    canvas.paste(resized, (ox, oy), resized)
    return canvas


def build_paint_mask(rgba: Image.Image, is_front: bool) -> Image.Image:
    """
    Isolates painted white/pearl body panels into a crisp grayscale mask (255=paint, 0=trim/glass/lights/wheels).
    Uses connected-component area filtering so tiny white elements (license plate text, reverse lights,
    emblems, wheel spokes) are automatically excluded!
    """
    w, h = rgba.size
    px = rgba.load()

    # Step 1: candidate bright-neutral pixels (pearl/cool white body paint)
    cand = bytearray(w * h)
    opaque_count = 0
    for y in range(h):
        row = y * w
        for x in range(w):
            r, g, b, a = px[x, y]
            if a < 180:
                continue
            opaque_count += 1
            mx = max(r, g, b)
            mn = min(r, g, b)
            diff = mx - mn
            # Exclude red/amber/blue saturated parts and dark glass/tires/trim/outlines
            # Body paint in studio white/warm pearl shading: mx >= 165, mn >= 152, diff <= 30
            if mx >= 168 and mn >= 152 and diff <= 30:
                # Extra guard against slightly warm amber/reddish light edges
                if not (r > g + 16 and r > b + 16):
                    cand[row + x] = 1

    # Step 2: connected components on candidate pixels; keep only large contiguous body panels
    comp_id = [0] * (w * h)
    comp_areas = [0]
    comp_boxes = [(w, h, 0, 0)]
    cur_id = 0

    for y in range(h):
        row = y * w
        for x in range(w):
            idx = row + x
            if cand[idx] and comp_id[idx] == 0:
                cur_id += 1
                q = deque([(x, y)])
                comp_id[idx] = cur_id
                area = 0
                x0, y0, x1, y1 = x, y, x, y
                while q:
                    cx, cy = q.popleft()
                    area += 1
                    if cx < x0: x0 = cx
                    if cx > x1: x1 = cx
                    if cy < y0: y0 = cy
                    if cy > y1: y1 = cy
                    for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
                        if 0 <= nx < w and 0 <= ny < h:
                            nidx = ny * w + nx
                            if cand[nidx] and comp_id[nidx] == 0:
                                comp_id[nidx] = cur_id
                                q.append((nx, ny))
                comp_areas.append(area)
                comp_boxes.append((x0, y0, x1, y1))

    # Minimum body panel size: 0.18% of opaque car pixels (keeps side mirrors & pillars, drops plate letters/spokes/badges)
    min_area = max(90, int(opaque_count * 0.0018))

    # Exclude small bright pieces inside lower-left wheel regions on front 3/4 views
    keep = bytearray(cur_id + 1)
    for cid in range(1, cur_id + 1):
        area = comp_areas[cid]
        x0, y0, x1, y1 = comp_boxes[cid]
        cx = (x0 + x1) * 0.5 / w
        cy = (y0 + y1) * 0.5 / h
        if area < min_area:
            continue
        # On front 3/4 view, skip bright alloy wheel spokes sitting inside the bottom-left/mid-left tire zones
        if is_front and area < opaque_count * 0.015:
            if (cx < 0.14 and cy > 0.52) or (0.29 < cx < 0.44 and cy > 0.60):
                continue
        # Skip license plate white region if somehow merged, and tiny headlight/grille chrome strips
        if not is_front and area < opaque_count * 0.008:
            # Skip tiny chrome badges or reverse lamps inside taillight band
            if 0.42 < cy < 0.64 and (cx < 0.22 or cx > 0.78):
                continue
        keep[cid] = 1

    mask = Image.new("L", (w, h), 0)
    mpx = mask.load()
    for y in range(h):
        row = y * w
        for x in range(w):
            cid = comp_id[row + x]
            if cid and keep[cid]:
                mpx[x, y] = 255

    # Slight smooth blur (0.7px) clamped inside opaque car alpha for clean anti-aliased paint transitions
    mask = mask.filter(ImageFilter.GaussianBlur(radius=0.7))
    mpx = mask.load()
    for y in range(h):
        for x in range(w):
            a = px[x, y][3]
            if a < 80:
                mpx[x, y] = 0
            elif mpx[x, y] > a:
                mpx[x, y] = a

    return mask


def apply_paint_preview(rgba: Image.Image, mask: Image.Image, target_rgb: tuple[int, int, int]) -> Image.Image:
    """Exact preview of the Kotlin showroom metallic car paint recolor shader."""
    out = rgba.copy()
    px = out.load()
    mpx = mask.load()
    tr, tg, tb = target_rgb[0] / 255.0, target_rgb[1] / 255.0, target_rgb[2] / 255.0
    target_lum = 0.299 * tr + 0.587 * tg + 0.114 * tb
    w, h = out.size

    for y in range(h):
        for x in range(w):
            m = mpx[x, y]
            if m == 0:
                continue
            r, g, b, a = px[x, y]
            lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            # Studio shading factor normalized to pearl-white baseline (~0.92)
            shade = max(0.18, min(1.12, lum / 0.90))
            # Glossy clearcoat specular reflection (essential for realistic black/dark paints!)
            spec_raw = max(0.0, (lum - 0.88) / 0.12)
            spec = (spec_raw * spec_raw) * (0.42 if target_lum < 0.35 else 0.28)

            nr = min(1.0, tr * shade + spec)
            ng = min(1.0, tg * shade + spec)
            nb = min(1.0, tb * shade + spec)

            t = m / 255.0
            fr = int(round((r / 255.0 * (1.0 - t) + nr * t) * 255.0))
            fg = int(round((g / 255.0 * (1.0 - t) + ng * t) * 255.0))
            fb = int(round((b / 255.0 * (1.0 - t) + nb * t) * 255.0))
            px[x, y] = (fr, fg, fb, a)
    return out


MODELS = [
    ("city", os.path.join(RES_DIR, "car_rear.png"), os.path.join(RES_DIR, "car_body.png")),
    ("civic", latest_art("car_civic_rear"), latest_art("car_civic_front")),
    ("jazz", latest_art("car_jazz_rear"), latest_art("car_jazz_front")),
    ("hrv", latest_art("car_hrv_rear"), latest_art("car_hrv_front")),
    ("yaris_ativ", latest_art("car_yaris_ativ_rear"), latest_art("car_yaris_ativ_front")),
    ("altis", latest_art("car_altis_rear"), latest_art("car_altis_front")),
    ("fortuner", latest_art("car_fortuner_rear"), None),
    ("revo", latest_art("car_revo_rear"), latest_art("car_revo_front")),
]

PREVIEW_PAINTS = [
    ("White", None),
    ("Red", (214, 30, 42)),
    ("Blue", (28, 102, 224)),
    ("Black", (34, 38, 46)),
    ("Silver", (184, 192, 204)),
]


def main():
    preview_rows = []
    for mid, rear_path, front_path in MODELS:
        print(f"Processing {mid}...")
        rear_rgba = fit_canvas(remove_white_bg(Image.open(rear_path)), 600, 540, bottom_pad=8)
        rear_mask = build_paint_mask(rear_rgba, is_front=False)
        rear_rgba.save(os.path.join(RES_DIR, f"car_{mid}_rear.webp"), "WEBP", quality=90, method=6)
        rear_mask.save(os.path.join(RES_DIR, f"car_{mid}_rear_mask.webp"), "WEBP", quality=85, method=6)

        row_imgs = []
        for _, rgb in PREVIEW_PAINTS:
            img = rear_rgba if rgb is None else apply_paint_preview(rear_rgba, rear_mask, rgb)
            row_imgs.append(img.resize((220, 198), Image.Resampling.LANCZOS))

        if front_path:
            front_rgba = fit_canvas(remove_white_bg(Image.open(front_path)), 960, 543, bottom_pad=6)
            front_mask = build_paint_mask(front_rgba, is_front=True)
            front_rgba.save(os.path.join(RES_DIR, f"car_{mid}_front.webp"), "WEBP", quality=90, method=6)
            front_mask.save(os.path.join(RES_DIR, f"car_{mid}_front_mask.webp"), "WEBP", quality=85, method=6)
            red_front = apply_paint_preview(front_rgba, front_mask, (214, 30, 42))
            row_imgs.append(red_front.resize((350, 198), Image.Resampling.LANCZOS))
        preview_rows.append((mid, row_imgs))

    # Build verification contact sheet
    sheet_w = 220 * len(PREVIEW_PAINTS) + 360
    sheet_h = 210 * len(preview_rows)
    sheet = Image.new("RGB", (sheet_w, sheet_h), (28, 32, 40))
    for r_idx, (_, imgs) in enumerate(preview_rows):
        x = 0
        y = r_idx * 210 + 6
        for im in imgs:
            sheet.paste(im, (x, y), im)
            x += im.width + 4
    out_preview = os.path.join(SCRATCH_DIR, "garage_preview.png")
    sheet.save(out_preview)
    print("Saved preview:", out_preview)


if __name__ == "__main__":
    main()
