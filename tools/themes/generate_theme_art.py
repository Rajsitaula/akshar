#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Deterministic stdlib-only artwork generator for Akshar built-in keyboard themes.

Produces six 1080x720 RGBA PNG background images under:
  app/src/main/assets/ime/theme/org.projectakshar.themes/images/

Themes:
  - everest.png        (Akshar Everest Day)
  - chandra_surya.png  (Akshar Chandra-Surya Night)
  - jhanda.png         (Akshar Jhanda Night)
  - rastriya.png       (Akshar Rastriya Day: hills, rhododendron, peaks only)
  - dhaka_topi.png     (Akshar Dhaka Topi Day)
  - daura.png          (Akshar Daura Day)
"""

from __future__ import annotations

import argparse
import math
import struct
import zlib
from pathlib import Path
from typing import Callable, Dict, List, Sequence, Tuple

WIDTH = 1080
HEIGHT = 720
SUPERSAMPLE = 3
MAX_MOTIF_ALPHA = 0.35

RGB = Tuple[int, int, int]
RGBA = Tuple[int, int, int, float]
Point = Tuple[float, float]

# National theme motif allowlist: colours and landscape/floral motifs only (no coat of arms).
RASTRIYA_MOTIFS: Tuple[str, ...] = ("hills", "rhododendron", "peaks")

DEFAULT_OUTPUT_DIR = (
    Path(__file__).resolve().parents[2]
    / "app"
    / "src"
    / "main"
    / "assets"
    / "ime"
    / "theme"
    / "org.projectakshar.themes"
    / "images"
)


def _hex_to_rgb(color: str) -> RGB:
    s = color.strip().lstrip("#")
    if len(s) != 6:
        raise ValueError(f"Expected 6-digit RGB hex color, got {color!r}")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16))


def _motif_rgba(color: str, alpha: float) -> RGBA:
    if not (0.0 <= alpha <= MAX_MOTIF_ALPHA + 1e-9):
        raise ValueError(f"Motif alpha {alpha} exceeds MAX_MOTIF_ALPHA={MAX_MOTIF_ALPHA}")
    r, g, b = _hex_to_rgb(color)
    return (r, g, b, alpha)


def _make_blend_luts(sr: int, sg: int, sb: int, alpha_byte: int) -> Tuple[bytes, bytes, bytes]:
    inv = 255 - alpha_byte
    lut_r = bytes((sr * alpha_byte + d * inv + 127) // 255 for d in range(256))
    lut_g = bytes((sg * alpha_byte + d * inv + 127) // 255 for d in range(256))
    lut_b = bytes((sb * alpha_byte + d * inv + 127) // 255 for d in range(256))
    return lut_r, lut_g, lut_b


def _intersect_span_lists(
    span_lists: Sequence[Sequence[Tuple[int, int]]],
) -> List[Tuple[int, int]]:
    """Intersect multiple sorted lists of half-open integer intervals [x0, x1)."""
    if not span_lists:
        return []
    current = list(span_lists[0])
    for nxt in span_lists[1:]:
        if not current or not nxt:
            return []
        merged: List[Tuple[int, int]] = []
        i = 0
        j = 0
        while i < len(current) and j < len(nxt):
            lo = max(current[i][0], nxt[j][0])
            hi = min(current[i][1], nxt[j][1])
            if lo < hi:
                merged.append((lo, hi))
            if current[i][1] < nxt[j][1]:
                i += 1
            else:
                j += 1
        current = merged
    return current


class Canvas:
    """Tiny stdlib RGBA canvas backed by bytearrays with Nx supersampled anti-aliasing."""

    def __init__(self, width: int = WIDTH, height: int = HEIGHT, supersample: int = SUPERSAMPLE) -> None:
        self.width = width
        self.height = height
        self.supersample = max(1, supersample)
        size = width * height
        self._r = bytearray(size)
        self._g = bytearray(size)
        self._b = bytearray(size)
        self._a = bytearray(size)
        self._opaque = False
        self._row_uniform = [True] * height

    def _blend_pixel(self, idx: int, sr: int, sg: int, sb: int, sa: float) -> None:
        if sa <= 0.0:
            return
        if self._opaque:
            ai = int(sa * 255.0 + 0.5)
            if ai <= 0:
                return
            if ai >= 255:
                self._r[idx] = sr
                self._g[idx] = sg
                self._b[idx] = sb
                return
            inv = 255 - ai
            self._r[idx] = (sr * ai + self._r[idx] * inv + 127) // 255
            self._g[idx] = (sg * ai + self._g[idx] * inv + 127) // 255
            self._b[idx] = (sb * ai + self._b[idx] * inv + 127) // 255
            return

        da = self._a[idx] / 255.0
        if da <= 0.0:
            self._r[idx] = sr
            self._g[idx] = sg
            self._b[idx] = sb
            self._a[idx] = min(255, int(sa * 255.0 + 0.5))
            return

        out_a = sa + da * (1.0 - sa)
        if out_a <= 0.0:
            return
        w_src = sa / out_a
        w_dst = 1.0 - w_src
        self._r[idx] = min(255, int(sr * w_src + self._r[idx] * w_dst + 0.5))
        self._g[idx] = min(255, int(sg * w_src + self._g[idx] * w_dst + 0.5))
        self._b[idx] = min(255, int(sb * w_src + self._b[idx] * w_dst + 0.5))
        self._a[idx] = min(255, int(out_a * 255.0 + 0.5))

    def _blend_span_full(
        self,
        row_offset: int,
        x0: int,
        x1: int,
        sr: int,
        sg: int,
        sb: int,
        sa: float,
        luts: Tuple[bytes, bytes, bytes] | None,
    ) -> None:
        if x0 >= x1:
            return
        i0 = row_offset + x0
        i1 = row_offset + x1
        if self._opaque and luts is not None:
            lut_r, lut_g, lut_b = luts
            self._r[i0:i1] = self._r[i0:i1].translate(lut_r)
            self._g[i0:i1] = self._g[i0:i1].translate(lut_g)
            self._b[i0:i1] = self._b[i0:i1].translate(lut_b)
        else:
            for idx in range(i0, i1):
                self._blend_pixel(idx, sr, sg, sb, sa)

    def fill_gradient(
        self,
        stops: Sequence[Tuple[float, RGB]],
        y_start: int = 0,
        y_end: int | None = None,
        alpha: float = 1.0,
    ) -> None:
        """Fill a vertical multi-stop linear gradient across [y_start, y_end)."""
        if not stops or alpha <= 0.0:
            return
        ordered = sorted(stops, key=lambda item: item[0])
        y0 = max(0, y_start)
        y1 = self.height if y_end is None else min(self.height, y_end)
        if y0 >= y1:
            return
        span_h = max(1, (y1 - y0) - 1)
        w = self.width
        full_opaque = alpha >= 1.0 and y0 == 0 and y1 == self.height

        for y in range(y0, y1):
            t = (y - y0) / span_h if span_h > 0 else 0.0
            if t <= ordered[0][0]:
                cr, cg, cb = ordered[0][1]
            elif t >= ordered[-1][0]:
                cr, cg, cb = ordered[-1][1]
            else:
                cr, cg, cb = ordered[-1][1]
                for idx in range(len(ordered) - 1):
                    t0, c0 = ordered[idx]
                    t1, c1 = ordered[idx + 1]
                    if t0 <= t <= t1:
                        local = (t - t0) / (t1 - t0) if t1 > t0 else 0.0
                        cr = int(c0[0] + (c1[0] - c0[0]) * local + 0.5)
                        cg = int(c0[1] + (c1[1] - c0[1]) * local + 0.5)
                        cb = int(c0[2] + (c1[2] - c0[2]) * local + 0.5)
                        break

            row_start = y * w
            row_end = row_start + w
            if alpha >= 1.0:
                self._r[row_start:row_end] = bytes([cr]) * w
                self._g[row_start:row_end] = bytes([cg]) * w
                self._b[row_start:row_end] = bytes([cb]) * w
                self._a[row_start:row_end] = b"\xff" * w
                self._row_uniform[y] = True
            else:
                ai = int(alpha * 255.0 + 0.5)
                luts = _make_blend_luts(cr, cg, cb, ai) if self._opaque else None
                self._blend_span_full(row_start, 0, w, cr, cg, cb, alpha, luts)

        if full_opaque:
            self._opaque = True

    def fill_polygon(self, points: Sequence[Point], rgba: RGBA) -> None:
        """Rasterize a polygon with NxN supersampled anti-aliasing (even-odd rule)."""
        n = len(points)
        if n < 3:
            return
        sr, sg, sb, sa = rgba
        if sa <= 0.0:
            return

        ys = [p[1] for p in points]
        min_y = max(0, int(math.floor(min(ys))))
        max_y = min(self.height - 1, int(math.ceil(max(ys))))
        if min_y > max_y:
            return

        edges: List[Tuple[float, float, float, float, float]] = []
        for i in range(n):
            x0, y0 = points[i]
            x1, y1 = points[(i + 1) % n]
            if y0 == y1:
                continue
            if y0 > y1:
                x0, y0, x1, y1 = x1, y1, x0, y0
            edges.append((x0, y0, x1, y1, (x1 - x0) / (y1 - y0)))
        if not edges:
            return

        w = self.width
        ss = self.supersample
        inv_ss = 1.0 / ss
        total_samples = float(ss * ss)
        sub_x_offsets = tuple((k + 0.5) * inv_ss for k in range(ss))
        ai = int(sa * 255.0 + 0.5)
        luts = _make_blend_luts(sr, sg, sb, ai) if self._opaque else None

        for y in range(min_y, max_y + 1):
            sub_spans: List[List[Tuple[float, float]]] = []
            full_candidates: List[List[Tuple[int, int]]] = []
            any_span = False
            row_x_min = w
            row_x_max = 0

            for s in range(ss):
                sy = y + (s + 0.5) * inv_ss
                xs: List[float] = []
                for x0, y0, _, y1, slope in edges:
                    if y0 <= sy < y1:
                        xs.append(x0 + (sy - y0) * slope)
                if len(xs) < 2:
                    sub_spans.append([])
                    full_candidates.append([])
                    continue
                xs.sort()
                spans_s: List[Tuple[float, float]] = []
                full_s: List[Tuple[int, int]] = []
                for idx in range(0, len(xs) - 1, 2):
                    xa = max(0.0, xs[idx])
                    xb = min(float(w), xs[idx + 1])
                    if xb <= xa:
                        continue
                    any_span = True
                    spans_s.append((xa, xb))
                    bx0 = int(math.floor(xa))
                    bx1 = min(w, int(math.ceil(xb)))
                    if bx0 < row_x_min:
                        row_x_min = bx0
                    if bx1 > row_x_max:
                        row_x_max = bx1
                    fx0 = int(math.ceil(xa))
                    fx1 = int(math.floor(xb))
                    if fx0 < fx1:
                        full_s.append((fx0, fx1))
                sub_spans.append(spans_s)
                full_candidates.append(full_s)

            if not any_span:
                continue

            self._row_uniform[y] = False
            row_offset = y * w
            full_runs = _intersect_span_lists(full_candidates)

            for fx0, fx1 in full_runs:
                self._blend_span_full(row_offset, fx0, fx1, sr, sg, sb, sa, luts)

            # Build partial x-ranges outside full_runs within [row_x_min, row_x_max).
            partial_ranges: List[Tuple[int, int]] = []
            cursor = max(0, row_x_min)
            for fx0, fx1 in full_runs:
                if cursor < fx0:
                    partial_ranges.append((cursor, fx0))
                if fx1 > cursor:
                    cursor = fx1
            if cursor < min(w, row_x_max):
                partial_ranges.append((cursor, min(w, row_x_max)))

            for px0, px1 in partial_ranges:
                for x in range(px0, px1):
                    hits = 0
                    for spans_s in sub_spans:
                        if not spans_s:
                            continue
                        for xa, xb in spans_s:
                            if x + 1 <= xa:
                                break
                            if x >= xb:
                                continue
                            for ox in sub_x_offsets:
                                sx = x + ox
                                if xa <= sx < xb:
                                    hits += 1
                    if hits > 0:
                        self._blend_pixel(row_offset + x, sr, sg, sb, sa * (hits / total_samples))

    def fill_circle(self, cx: float, cy: float, radius: float, rgba: RGBA) -> None:
        """Rasterize a filled circle with NxN supersampled anti-aliasing."""
        if radius <= 0.0:
            return
        sr, sg, sb, sa = rgba
        if sa <= 0.0:
            return

        w = self.width
        min_y = max(0, int(math.floor(cy - radius)))
        max_y = min(self.height - 1, int(math.ceil(cy + radius)))
        if min_y > max_y:
            return

        ss = self.supersample
        inv_ss = 1.0 / ss
        total_samples = float(ss * ss)
        sub_offsets = tuple((k + 0.5) * inv_ss for k in range(ss))
        r2 = radius * radius
        ai = int(sa * 255.0 + 0.5)
        luts = _make_blend_luts(sr, sg, sb, ai) if self._opaque else None

        for y in range(min_y, max_y + 1):
            y_lo = y + sub_offsets[0]
            y_hi = y + sub_offsets[-1]
            if y_lo <= cy <= y_hi:
                dy_min = 0.0
            else:
                dy_min = min(abs(y_lo - cy), abs(y_hi - cy))
            if dy_min >= radius:
                continue

            dx_out = math.sqrt(r2 - dy_min * dy_min)
            bx0 = max(0, int(math.floor(cx - dx_out)))
            bx1 = min(w, int(math.ceil(cx + dx_out)))
            if bx0 >= bx1:
                continue

            self._row_uniform[y] = False
            row_offset = y * w

            dy_max = max(abs(y_lo - cy), abs(y_hi - cy))
            if dy_max < radius:
                dx_in = math.sqrt(r2 - dy_max * dy_max)
                fx0 = max(bx0, int(math.ceil(cx - dx_in)))
                fx1 = min(bx1, int(math.floor(cx + dx_in)))
            else:
                fx0 = bx1
                fx1 = bx0

            if fx0 < fx1:
                self._blend_span_full(row_offset, fx0, fx1, sr, sg, sb, sa, luts)
                edge_ranges = ((bx0, fx0), (fx1, bx1))
            else:
                edge_ranges = ((bx0, bx1),)

            dy_sq = tuple((y + oy - cy) ** 2 for oy in sub_offsets)
            for ex0, ex1 in edge_ranges:
                for x in range(ex0, ex1):
                    hits = 0
                    for ox in sub_offsets:
                        dx2 = (x + ox - cx) ** 2
                        for dy2 in dy_sq:
                            if dx2 + dy2 <= r2:
                                hits += 1
                    if hits > 0:
                        self._blend_pixel(row_offset + x, sr, sg, sb, sa * (hits / total_samples))

    def fill_pattern(
        self,
        tile_width: int,
        tile_height: int,
        draw_tile: Callable[["Canvas"], None],
        max_alpha: float = MAX_MOTIF_ALPHA,
    ) -> None:
        """Render a repeating supersampled pattern tile and composite it across the canvas."""
        if tile_width <= 0 or tile_height <= 0:
            return
        if max_alpha > MAX_MOTIF_ALPHA + 1e-9:
            raise ValueError(f"Pattern max_alpha {max_alpha} exceeds MAX_MOTIF_ALPHA={MAX_MOTIF_ALPHA}")

        tile = Canvas(tile_width, tile_height, supersample=self.supersample)
        draw_tile(tile)

        cap_byte = int(max_alpha * 255.0 + 0.5)
        if cap_byte < 255:
            for idx in range(len(tile._a)):
                if tile._a[idx] > cap_byte:
                    tile._a[idx] = cap_byte

        w = self.width
        h = self.height
        tw = tile_width
        th = tile_height
        repeats, rem = divmod(w, tw)

        for y in range(h):
            ty = y % th
            t_off = ty * tw
            row_off = y * w
            if self._opaque and self._row_uniform[y]:
                br = self._r[row_off]
                bg = self._g[row_off]
                bb = self._b[row_off]
                row_r = bytearray(tw)
                row_g = bytearray(tw)
                row_b = bytearray(tw)
                for tx in range(tw):
                    tidx = t_off + tx
                    ai = tile._a[tidx]
                    if ai == 0:
                        row_r[tx] = br
                        row_g[tx] = bg
                        row_b[tx] = bb
                    else:
                        inv = 255 - ai
                        row_r[tx] = (tile._r[tidx] * ai + br * inv + 127) // 255
                        row_g[tx] = (tile._g[tidx] * ai + bg * inv + 127) // 255
                        row_b[tx] = (tile._b[tidx] * ai + bb * inv + 127) // 255
                full_r = bytes(row_r) * repeats + bytes(row_r[:rem])
                full_g = bytes(row_g) * repeats + bytes(row_g[:rem])
                full_b = bytes(row_b) * repeats + bytes(row_b[:rem])
                self._r[row_off : row_off + w] = full_r
                self._g[row_off : row_off + w] = full_g
                self._b[row_off : row_off + w] = full_b
                self._row_uniform[y] = False
            else:
                self._row_uniform[y] = False
                for x in range(w):
                    tidx = t_off + (x % tw)
                    ai = tile._a[tidx]
                    if ai > 0:
                        self._blend_pixel(
                            row_off + x,
                            tile._r[tidx],
                            tile._g[tidx],
                            tile._b[tidx],
                            ai / 255.0,
                        )

    def to_rgba(self) -> bytearray:
        """Pack channel planes into a contiguous RGBA bytearray."""
        rgba = bytearray(self.width * self.height * 4)
        rgba[0::4] = self._r
        rgba[1::4] = self._g
        rgba[2::4] = self._b
        rgba[3::4] = self._a
        return rgba

    def to_png_bytes(self) -> bytes:
        return encode_png(self.width, self.height, self.to_rgba())


def _png_chunk(chunk_type: bytes, payload: bytes) -> bytes:
    crc = zlib.crc32(chunk_type)
    crc = zlib.crc32(payload, crc) & 0xFFFFFFFF
    return struct.pack(">I", len(payload)) + chunk_type + payload + struct.pack(">I", crc)


def encode_png(width: int, height: int, rgba: bytearray | bytes) -> bytes:
    """Encode an 8-bit RGBA bytearray into a deterministic PNG byte stream."""
    stride = width * 4
    if len(rgba) != stride * height:
        raise ValueError(f"Expected {stride * height} RGBA bytes, got {len(rgba)}")

    raw = bytearray((stride + 1) * height)
    mv = memoryview(rgba)
    for y in range(height):
        dst_off = y * (stride + 1)
        raw[dst_off] = 0  # Filter type 0 (None)
        raw[dst_off + 1 : dst_off + 1 + stride] = mv[y * stride : (y + 1) * stride]

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw), level=9)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", ihdr)
        + _png_chunk(b"IDAT", idat)
        + _png_chunk(b"IEND", b"")
    )


def _scale_pts(canvas: Canvas, pts: Sequence[Point]) -> List[Point]:
    sx = canvas.width / float(WIDTH)
    sy = canvas.height / float(HEIGHT)
    return [(x * sx, y * sy) for x, y in pts]


def _ribbon_polygon(p0: Point, p1: Point, half_width: float) -> List[Point]:
    dx = p1[0] - p0[0]
    dy = p1[1] - p0[1]
    length = math.hypot(dx, dy)
    if length == 0.0:
        return [p0, p0, p0, p0]
    nx = -dy / length * half_width
    ny = dx / length * half_width
    return [
        (p0[0] + nx, p0[1] + ny),
        (p1[0] + nx, p1[1] + ny),
        (p1[0] - nx, p1[1] - ny),
        (p0[0] - nx, p0[1] - ny),
    ]


# ---------------------------------------------------------------------------
# Theme 1: Everest (Day) - dawn gradient + layered snow peaks bottom 40%
# ---------------------------------------------------------------------------
def _fill_soft_glow(
    canvas: Canvas,
    cx: float,
    cy: float,
    max_radius: float,
    color: str,
    step_alpha: float,
    rings: int = 6,
) -> None:
    """Render a soft radial glow using gentle graduated translucent circles."""
    sx = canvas.width / float(WIDTH)
    sy = canvas.height / float(HEIGHT)
    s_min = min(sx, sy)
    rgba = _motif_rgba(color, step_alpha)
    for i in range(rings, 0, -1):
        frac = i / float(rings)
        canvas.fill_circle(cx * sx, cy * sy, max_radius * frac * s_min, rgba)


EVEREST_BACK_RANGE_RIGHT: Tuple[Point, ...] = (
    (606, 198),
    (672, 166),
    (734, 208),
    (878, 172),
    (966, 224),
    (1080, 198),
    (1080, 492),
    (928, 514),
    (735, 456),
    (712, 318),
    (632, 224),
)


def render_everest(canvas: Canvas) -> None:
    # Crisp clear Himalayan alpine dawn sky with clear contrast against sunlit snow summits.
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#9AC2E8")),
            (0.30, _hex_to_rgb("#BCD7F0")),
            (0.58, _hex_to_rgb("#E1EBF5")),
            (0.82, _hex_to_rgb("#D8E4F1")),
            (1.00, _hex_to_rgb("#C4D7EC")),
        ]
    )

    # Soft Himalayan dawn sun glow rising behind Lhotse and Sagarmatha.
    _fill_soft_glow(canvas, 760.0, 196.0, 235.0, "#FFE4BC", step_alpha=0.035, rings=7)

    # Distant atmospheric Himalayan peaks peeking through the high cols behind the main massif.
    back_range_left = [
        (0, 396),
        (0, 294),
        (98, 232),
        (196, 266),
        (368, 186),
        (462, 214),
        (454, 224),
        (372, 324),
        (264, 214),
        (156, 296),
        (64, 344),
    ]
    canvas.fill_polygon(_scale_pts(canvas, back_range_left), _motif_rgba("#4C78AB", 0.22))
    canvas.fill_polygon(_scale_pts(canvas, EVEREST_BACK_RANGE_RIGHT), _motif_rgba("#4C78AB", 0.22))

    # Sweeping overlapping wide-base alpine peaks (non-overlapping visible faces, diagonal ridge spines):
    # 1) Sagarmatha (center, 538,124), 2) Nuptse (left foreground, 264,214), 3) Lhotse (right foreground, 806,186).
    massif_base = [
        (0, 504),
        (0, 396),
        (64, 344),
        (156, 296),
        (264, 214),
        (372, 324),
        (454, 224),
        (538, 124),
        (632, 224),
        (712, 318),
        (806, 186),
        (918, 286),
        (996, 254),
        (1080, 326),
        (1080, 492),
        (928, 514),
        (735, 456),
        (578, 498),
        (468, 478),
        (292, 518),
        (142, 484),
    ]
    canvas.fill_polygon(_scale_pts(canvas, massif_base), _motif_rgba("#295386", 0.35))

    # Sweeping shadowed western rock faces (diagonal arête spines curving naturally into the valley).
    west_rock_faces = [
        # Sagarmatha shadowed Southwest Face (bounded cleanly by Nuptse's right slope)
        [(538, 124), (454, 224), (372, 324), (434, 408), (468, 478), (478, 412), (496, 314), (516, 218)],
        # Nuptse shadowed west wall sweeping wide to left edge
        [(264, 214), (156, 296), (64, 344), (0, 396), (0, 504), (142, 484), (176, 492), (214, 392), (244, 298)],
        # Lhotse shadowed west face overlapping Everest's lower-right skirt
        [(806, 186), (712, 318), (672, 412), (646, 480), (735, 456), (762, 378), (786, 282)],
        # Eastern sub-peak shadowed face
        [(996, 254), (918, 286), (948, 394), (972, 506), (986, 378)],
    ]
    for shadow in west_rock_faces:
        canvas.fill_polygon(_scale_pts(canvas, shadow), _motif_rgba("#122B54", 0.35))

    # Deeper rock couloir shadow directly west of each primary summit arête.
    deep_ridges = [
        [(538, 124), (470, 218), (450, 348), (468, 478), (496, 314), (516, 218)],
        [(806, 186), (736, 304), (706, 464), (735, 456), (762, 378), (786, 282)],
        [(264, 214), (186, 296), (142, 484), (176, 492), (214, 392), (244, 298)],
    ]
    for ridge in deep_ridges:
        canvas.fill_polygon(_scale_pts(canvas, ridge), _motif_rgba("#0A1D3D", 0.24))

    # Broad sunlit eastern snow slopes descending diagonally into the valley.
    east_snow_slopes = [
        # Sagarmatha broad sunlit eastern snow face
        [(538, 124), (632, 224), (712, 318), (672, 412), (646, 480), (578, 498), (468, 478), (478, 412), (496, 314), (516, 218)],
        # Nuptse broad sunlit eastern slope overlapping Sagarmatha's lower-left flank
        [(264, 214), (372, 324), (434, 408), (468, 478), (292, 518), (176, 492), (214, 392), (244, 298)],
        # Lhotse broad sunlit eastern slope
        [(806, 186), (918, 286), (948, 394), (972, 506), (928, 514), (735, 456), (762, 378), (786, 282)],
        # Eastern sub-peak sunlit face
        [(996, 254), (1080, 326), (1080, 492), (972, 506), (986, 378)],
    ]
    for slope in east_snow_slopes:
        pts = _scale_pts(canvas, slope)
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.35))
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.28))

    # Crisp upper summit snowfields with organic diagonal snow-tongue contours (<= 0.35 per pass).
    summit_snow_bright = [
        [(538, 124), (626, 218), (684, 304), (622, 344), (582, 284), (536, 368), (496, 314), (516, 218)],
        [(806, 186), (904, 274), (922, 356), (866, 326), (820, 382), (762, 378), (786, 282)],
        [(264, 214), (358, 310), (392, 386), (332, 350), (288, 404), (214, 392), (244, 298)],
        [(996, 254), (1076, 322), (1064, 394), (1020, 360), (986, 378)],
    ]
    for cap in summit_snow_bright:
        pts = _scale_pts(canvas, cap)
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.35))
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.32))

    # Delicate wind-blown spindrift plume and sunlit west-shoulder rim along Sagarmatha's crest.
    plume = [(538, 124), (588, 114), (646, 124), (602, 130), (552, 140)]
    canvas.fill_polygon(_scale_pts(canvas, plume), _motif_rgba("#FFFFFF", 0.32))
    west_rim = [(538, 124), (492, 188), (510, 198), (538, 162)]
    canvas.fill_polygon(_scale_pts(canvas, west_rim), _motif_rgba("#FFFFFF", 0.34))

    # Foreground alpine foothills meeting the mountain base seamlessly along (735, 456).
    foothills = [
        (0, 720),
        (0, 504),
        (142, 484),
        (292, 518),
        (468, 478),
        (578, 498),
        (735, 456),
        (928, 514),
        (1080, 492),
        (1080, 720),
    ]
    canvas.fill_polygon(_scale_pts(canvas, foothills), _motif_rgba("#142C52", 0.30))


# ---------------------------------------------------------------------------
# Theme 2: Chandra-Surya (Night) - navy + crescent moon top-left, 12-ray sun top-right
# ---------------------------------------------------------------------------
def _crescent_polygon(
    cx: float,
    cy: float,
    outer_r: float,
    inner_r: float,
    inner_dy: float,
    steps: int = 40,
) -> List[Point]:
    """Construct a smooth upward-cradling Nepali crescent moon polygon."""
    # Solve circle-circle intersection for outer (0, 0, outer_r) and inner (0, inner_dy, inner_r).
    # x^2 + y^2 = R^2 and x^2 + (y - dy)^2 = r^2  =>  y = (R^2 - r^2 + dy^2) / (2 * dy)
    y_int = (outer_r * outer_r - inner_r * inner_r + inner_dy * inner_dy) / (2.0 * inner_dy)
    x_int = math.sqrt(max(1.0, outer_r * outer_r - y_int * y_int))

    # Outer lower arc from right horn (+x_int, y_int) through bottom (0, +outer_r) to left horn (-x_int, y_int).
    a_right = math.atan2(y_int, x_int)
    a_left = math.atan2(y_int, -x_int)
    if a_left < a_right:
        a_left += 2.0 * math.pi

    pts: List[Point] = []
    for i in range(steps + 1):
        ang = a_right + (a_left - a_right) * (i / steps)
        pts.append((cx + outer_r * math.cos(ang), cy + outer_r * math.sin(ang)))

    # Inner concave arc back from left horn to right horn around (cx, cy + inner_dy).
    b_left = math.atan2(y_int - inner_dy, -x_int)
    b_right = math.atan2(y_int - inner_dy, x_int)
    if b_left < b_right:
        b_left += 2.0 * math.pi

    for i in range(1, steps):
        ang = b_left - (b_left - b_right) * (i / steps)
        pts.append((cx + inner_r * math.cos(ang), cy + inner_dy + inner_r * math.sin(ang)))

    return pts


def _star_polygon(
    cx: float,
    cy: float,
    outer_r: float,
    inner_r: float,
    rays: int,
    start_angle_deg: float = -90.0,
) -> List[Point]:
    pts: List[Point] = []
    start = math.radians(start_angle_deg)
    step = math.pi / rays
    for i in range(rays * 2):
        r = outer_r if i % 2 == 0 else inner_r
        ang = start + i * step
        pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
    return pts


def render_chandra_surya(canvas: Canvas) -> None:
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#071229")),
            (0.45, _hex_to_rgb("#0B1B3A")),
            (1.00, _hex_to_rgb("#11264E")),
        ]
    )

    sx = canvas.width / float(WIDTH)
    sy = canvas.height / float(HEIGHT)
    s_min = min(sx, sy)

    # Subtle deterministic starfield in upper sky.
    stars = (
        (320, 72, 2.0, 0.16),
        (415, 118, 1.7, 0.12),
        (510, 60, 2.3, 0.18),
        (605, 102, 1.8, 0.14),
        (695, 68, 2.1, 0.16),
        (760, 128, 1.6, 0.12),
        (365, 195, 1.8, 0.12),
        (540, 165, 2.0, 0.14),
        (655, 205, 1.6, 0.10),
        (260, 255, 1.7, 0.11),
        (815, 250, 1.7, 0.11),
        (470, 268, 1.5, 0.10),
    )
    for x, y, rad, alpha in stars:
        canvas.fill_circle(x * sx, y * sy, rad * s_min, _motif_rgba("#DCE8FF", alpha))

    # Top-left Chandra (crescent moon + subtle inner sunburst crest).
    moon_cx, moon_cy = 165.0, 145.0
    _fill_soft_glow(canvas, moon_cx, moon_cy, 128.0, "#A8C6FF", step_alpha=0.022, rings=6)

    crescent_pts = _crescent_polygon(moon_cx, moon_cy, outer_r=72.0, inner_r=58.0, inner_dy=-24.0)
    canvas.fill_polygon(_scale_pts(canvas, crescent_pts), _motif_rgba("#F3F6FF", 0.28))

    # Subtle 8-ray lunar crest seated gently in the cradle of the crescent.
    moon_crest = _star_polygon(moon_cx, moon_cy - 6.0, outer_r=31.0, inner_r=17.0, rays=8)
    canvas.fill_polygon(_scale_pts(canvas, moon_crest), _motif_rgba("#E4EEFF", 0.22))

    # Top-right Surya (12-ray sun).
    sun_cx, sun_cy = 915.0, 145.0
    _fill_soft_glow(canvas, sun_cx, sun_cy, 132.0, "#FFE0B0", step_alpha=0.024, rings=6)

    sun_pts = _star_polygon(sun_cx, sun_cy, outer_r=76.0, inner_r=45.0, rays=12)
    canvas.fill_polygon(_scale_pts(canvas, sun_pts), _motif_rgba("#F7EBD5", 0.26))
    canvas.fill_circle(sun_cx * sx, sun_cy * sy, 34.0 * s_min, _motif_rgba("#FFF5E4", 0.12))

    # Faint Himalayan ridge silhouette along very bottom edge to ground the night sky.
    horizon = [
        (0, 720),
        (0, 650),
        (190, 622),
        (370, 646),
        (540, 608),
        (725, 642),
        (910, 616),
        (1080, 644),
        (1080, 720),
    ]
    canvas.fill_polygon(_scale_pts(canvas, horizon), _motif_rgba("#DC143C", 0.10))


# ---------------------------------------------------------------------------
# Theme 3: Jhanda (Night) - Nepali double-pennant flag silhouette with deep blue border
# ---------------------------------------------------------------------------
def _offset_polygon_outward(points: Sequence[Point], dist: float) -> List[Point]:
    """Offset a clockwise polygon (screen coords, y-down) outward by uniform perpendicular dist."""
    n = len(points)
    lines: List[Tuple[float, float, float]] = []
    for i in range(n):
        x0, y0 = points[i]
        x1, y1 = points[(i + 1) % n]
        dx = x1 - x0
        dy = y1 - y0
        length = math.hypot(dx, dy)
        if length == 0.0:
            raise ValueError("Degenerate zero-length polygon edge")
        # Outward unit normal for a clockwise polygon in screen coordinates (+x right, +y down).
        nx = dy / length
        ny = -dx / length
        c = nx * x0 + ny * y0 + dist
        lines.append((nx, ny, c))

    out: List[Point] = []
    for i in range(n):
        a1, b1, c1 = lines[(i - 1) % n]
        a2, b2, c2 = lines[i]
        det = a1 * b2 - a2 * b1
        if abs(det) < 1e-9:
            raise ValueError("Parallel adjacent polygon edges cannot be mitred")
        out.append(((c1 * b2 - c2 * b1) / det, (a1 * c2 - a2 * c1) / det))
    return out


def _jhanda_polygons() -> Tuple[List[Point], List[Point]]:
    """Return (outer_border_pts, inner_field_pts) for Nepal's stacked double-pennant flag.

    Positioned centered-left at 85% canvas height on the 1080x720 coordinate grid:
      - Vertical left hoist shared by both right-pointing triangular pennants.
      - Smaller upper triangle stacked atop a larger 45-degree lower triangle.
      - Deep waist notch matching the iconic Schedule 1 proportions (~71% inward cut).
      - Exact uniform parallel-offset blue border following all five sides.
    """
    # Inner crimson field in normalized units (clockwise in screen coords, y-down).
    inner_u: List[Point] = [
        (0.0, 0.0),   # top-left sharp hoist apex
        (2.56, 1.88),  # upper smaller pennant right-pointing tip
        (0.88, 1.88),  # deep re-entrant waist notch
        (3.00, 4.00),  # lower larger pennant right-pointing tip (45-deg lower hypotenuse)
        (0.0, 4.00),  # bottom-left hoist corner
    ]
    border_u = 0.20
    outer_u = _offset_polygon_outward(inner_u, border_u)

    min_x = min(p[0] for p in outer_u)
    min_y = min(p[1] for p in outer_u)
    max_y = max(p[1] for p in outer_u)

    target_h = HEIGHT * 0.85  # 612px tall (~85% of 720px)
    scale = target_h / (max_y - min_y)
    x_off = 148.0 - min_x * scale
    y_off = (HEIGHT - target_h) * 0.5 - min_y * scale

    outer_pts = [(x * scale + x_off, y * scale + y_off) for x, y in outer_u]
    inner_pts = [(x * scale + x_off, y * scale + y_off) for x, y in inner_u]
    return outer_pts, inner_pts


def render_jhanda(canvas: Canvas) -> None:
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#820C20")),
            (0.50, _hex_to_rgb("#8E0E24")),
            (1.00, _hex_to_rgb("#750A1C")),
        ]
    )

    outer_pts, inner_pts = _jhanda_polygons()

    # Single continuous mitred deep-blue (#003893) border ring following the entire double-pennant
    # outline (zero joint overlap; inner cutout removed via even-odd rule).
    # Drawn as its own opaque-ish pre-mixed deep royal blue band rather than low alpha over crimson,
    # because #003893 at <=0.35 alpha over #8E0E24 mixes to purple (#5C1D4B). The resulting muted
    # #0E3488-ish blue keeps luminance low behind keys while reading authentically Nepali flag blue.
    # Both outer and inner loops start and end at index 0 (top-left apex) so the bridge segment
    # outer_pts[0] <-> inner_pts[0] retraces itself cleanly inside the top-left corner miter.
    inner_ccw = [inner_pts[0]] + list(reversed(inner_pts[1:])) + [inner_pts[0]]
    border_ring = outer_pts + [outer_pts[0]] + inner_ccw
    border_r, border_g, border_b = _hex_to_rgb("#003893")
    canvas.fill_polygon(_scale_pts(canvas, border_ring), (border_r, border_g, border_b, 0.90))

    # Inner Nepali crimson (#DC143C) field of the two stacked pennants (no moon/sun here).
    canvas.fill_polygon(_scale_pts(canvas, inner_pts), _motif_rgba("#DC143C", 0.35))


# ---------------------------------------------------------------------------
# Theme 4: Rastriya (Day) - green hills bottom, white peaks, rhododendron dots ONLY
# ---------------------------------------------------------------------------
def _draw_rastriya_hills(canvas: Canvas) -> None:
    """Draw rolling green Mahabharat hills rising cleanly across the lower half."""
    far_hills = [
        (0, 720),
        (0, 428),
        (130, 394),
        (265, 424),
        (415, 378),
        (560, 418),
        (715, 382),
        (875, 422),
        (1005, 392),
        (1080, 418),
        (1080, 720),
    ]
    near_hills = [
        (0, 720),
        (0, 548),
        (165, 506),
        (340, 546),
        (525, 510),
        (695, 552),
        (880, 504),
        (1080, 540),
        (1080, 720),
    ]
    canvas.fill_polygon(_scale_pts(canvas, far_hills), _motif_rgba("#387848", 0.28))
    canvas.fill_polygon(_scale_pts(canvas, near_hills), _motif_rgba("#225832", 0.30))


def _draw_rastriya_rhododendron(canvas: Canvas) -> None:
    """Draw subtle Lali Gurans (rhododendron) dot clusters."""
    sx = canvas.width / float(WIDTH)
    sy = canvas.height / float(HEIGHT)
    s_min = min(sx, sy)

    # Clustered 5-petal dot blossoms in lower hillsides and delicate accents near top edges.
    blossoms = (
        (92.0, 628.0, 15.0, 0.34),
        (164.0, 656.0, 12.0, 0.30),
        (244.0, 634.0, 10.5, 0.28),
        (540.0, 652.0, 11.0, 0.28),
        (988.0, 630.0, 15.0, 0.34),
        (912.0, 656.0, 12.0, 0.30),
        (834.0, 636.0, 10.5, 0.28),
        (82.0, 78.0, 9.5, 0.26),
        (132.0, 60.0, 7.5, 0.22),
        (998.0, 78.0, 9.5, 0.26),
        (948.0, 60.0, 7.5, 0.22),
    )
    petal_angles = tuple(math.radians(a) for a in (-90, -18, 54, 126, 198))
    for cx, cy, size, alpha in blossoms:
        petal_r = size * 0.48
        offset_r = size * 0.62
        for ang in petal_angles:
            px = (cx + math.cos(ang) * offset_r) * sx
            py = (cy + math.sin(ang) * offset_r) * sy
            canvas.fill_circle(px, py, petal_r * s_min, _motif_rgba("#C8102E", alpha))
        canvas.fill_circle(cx * sx, cy * sy, size * 0.26 * s_min, _motif_rgba("#D49B2A", min(alpha, 0.28)))


def _draw_rastriya_peaks(canvas: Canvas) -> None:
    """Draw sweeping overlapping Himalayan peaks high in the upper half with diagonal rock/snow faces."""
    # Base silhouette spans the upper half and meets the Mahabharat foothill line cleanly.
    peaks_rock = [
        (0, 428),
        (0, 396),
        (98, 252),
        (178, 286),
        (294, 182),
        (406, 314),
        (488, 224),
        (572, 130),
        (664, 226),
        (744, 314),
        (844, 176),
        (956, 268),
        (1034, 234),
        (1080, 276),
        (1080, 418),
        (1005, 392),
        (875, 422),
        (715, 382),
        (560, 418),
        (415, 378),
        (265, 424),
        (130, 394),
    ]
    canvas.fill_polygon(_scale_pts(canvas, peaks_rock), _motif_rgba("#386078", 0.35))

    # Sweeping shadowed western rock faces with diagonal ridge spines curving into the hills.
    west_rock_faces = [
        # Far-left shoulder
        [(98, 252), (0, 396), (0, 428), (112, 398), (94, 326)],
        # Left foreground massif (294, 182)
        [(294, 182), (178, 286), (130, 394), (232, 416), (264, 316)],
        # Central monumental summit (572, 130) framed behind left & right massifs
        [(572, 130), (488, 224), (406, 314), (464, 392), (512, 406), (534, 304), (554, 212)],
        # Right foreground massif (844, 176)
        [(844, 176), (744, 314), (692, 390), (715, 382), (792, 402), (818, 294)],
        # Far-right spur
        [(1034, 234), (956, 268), (968, 402), (1005, 392), (1026, 316)],
    ]
    for shadow in west_rock_faces:
        canvas.fill_polygon(_scale_pts(canvas, shadow), _motif_rgba("#1C3E54", 0.35))

    # Broad sunlit eastern snow slopes descending diagonally into the Mahabharat foothills.
    east_snow_slopes = [
        [(98, 252), (178, 286), (130, 394), (112, 398), (94, 326)],
        [(294, 182), (406, 314), (464, 392), (415, 378), (265, 424), (232, 416), (264, 316)],
        [(572, 130), (664, 226), (744, 314), (692, 390), (560, 418), (512, 406), (534, 304), (554, 212)],
        [(844, 176), (956, 268), (968, 402), (875, 422), (792, 402), (818, 294)],
        [(1034, 234), (1080, 276), (1080, 418), (1005, 392), (1026, 316)],
    ]
    for slope in east_snow_slopes:
        pts = _scale_pts(canvas, slope)
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.35))
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.28))

    # Crisp upper summit snowfields with organic snow-rib contours.
    summit_snow = [
        [(572, 130), (656, 218), (714, 302), (650, 336), (612, 278), (566, 352), (534, 304), (554, 212)],
        [(294, 182), (388, 294), (424, 356), (366, 322), (322, 370), (264, 316)],
        [(844, 176), (940, 256), (948, 344), (898, 314), (854, 366), (818, 294)],
        [(98, 252), (168, 286), (146, 342), (94, 326)],
    ]
    for cap in summit_snow:
        pts = _scale_pts(canvas, cap)
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.35))
        canvas.fill_polygon(pts, _motif_rgba("#FFFFFF", 0.32))

    # Crisp sunlit ridge rims along the three primary western shoulders.
    ridge_highlights = [
        [(572, 130), (530, 192), (546, 200), (572, 162)],
        [(294, 182), (256, 236), (270, 244), (294, 210)],
        [(844, 176), (808, 230), (822, 238), (844, 204)],
    ]
    for ridge in ridge_highlights:
        canvas.fill_polygon(_scale_pts(canvas, ridge), _motif_rgba("#FFFFFF", 0.32))


RASTRIYA_MOTIF_DRAWERS: Dict[str, Callable[[Canvas], None]] = {
    "hills": _draw_rastriya_hills,
    "rhododendron": _draw_rastriya_rhododendron,
    "peaks": _draw_rastriya_peaks,
}


def render_rastriya(canvas: Canvas) -> None:
    # Clear Himalayan morning sky so bright white snow peaks pop unmistakably behind smartbar & top rows.
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#BDD9CE")),
            (0.32, _hex_to_rgb("#D5E8DF")),
            (0.62, _hex_to_rgb("#E8F2EC")),
            (1.00, _hex_to_rgb("#E0ECE0")),
        ]
    )
    for motif in RASTRIYA_MOTIFS:
        RASTRIYA_MOTIF_DRAWERS[motif](canvas)


# ---------------------------------------------------------------------------
# Theme 5: Dhaka Topi (Day) - horizontal hand-woven Dhaka geometric bands
# ---------------------------------------------------------------------------
def _draw_dhaka_tile(tile: Canvas) -> None:
    """Draw a 180x240 seamless Palpali Dhaka horizontal-band textile weave tile.

    Arranges dense small-scale triangles, nested diamonds, zig-zag stripes, and
    fine weft-float dividers in horizontal bands using crimson, charcoal-black,
    white, ochre-orange, and forest green. Every motif stays <= MAX_MOTIF_ALPHA
    and uses disjoint/ring geometry so colours stay crisp without muddy overlap.
    """
    sx = tile.width / 180.0
    sy = tile.height / 240.0

    def p(x: float, y: float) -> Point:
        return (x * sx, y * sy)

    def rect(x0: float, y0: float, x1: float, y1: float, rgba: RGBA) -> None:
        tile.fill_polygon([p(x0, y0), p(x1, y0), p(x1, y1), p(x0, y1)], rgba)

    def tri(a: Point, b: Point, c: Point, rgba: RGBA) -> None:
        tile.fill_polygon([p(*a), p(*b), p(*c)], rgba)

    def tri_ring(
        outer: Tuple[Point, Point, Point],
        inner: Tuple[Point, Point, Point],
        rgba: RGBA,
    ) -> None:
        pts = [
            p(*outer[0]),
            p(*outer[1]),
            p(*outer[2]),
            p(*outer[0]),
            p(*inner[0]),
            p(*inner[2]),
            p(*inner[1]),
            p(*inner[0]),
        ]
        tile.fill_polygon(pts, rgba)

    def diamond(cx: float, cy: float, rx: float, ry: float, rgba: RGBA) -> None:
        tile.fill_polygon(
            [p(cx, cy - ry), p(cx + rx, cy), p(cx, cy + ry), p(cx - rx, cy)],
            rgba,
        )

    def diamond_ring(
        cx: float,
        cy: float,
        rx_out: float,
        ry_out: float,
        rx_in: float,
        ry_in: float,
        rgba: RGBA,
    ) -> None:
        pts = [
            p(cx, cy - ry_out),
            p(cx + rx_out, cy),
            p(cx, cy + ry_out),
            p(cx - rx_out, cy),
            p(cx, cy - ry_out),
            p(cx, cy - ry_in),
            p(cx - rx_in, cy),
            p(cx, cy + ry_in),
            p(cx + rx_in, cy),
            p(cx, cy - ry_in),
        ]
        tile.fill_polygon(pts, rgba)

    def zigzag_ribbon(
        y_peak: float,
        y_valley: float,
        period: float,
        thickness: float,
        rgba: RGBA,
    ) -> None:
        half = period * 0.5
        steps = int(round(180.0 / half))
        top_edge: List[Point] = []
        bot_edge: List[Point] = []
        # Extend one period beyond left and right bounds so tile wrap at x=0 and x=180 is seamless.
        for i in range(-2, steps + 3):
            x = i * half
            y = y_peak if i % 2 == 0 else y_valley
            top_edge.append(p(x, y))
            bot_edge.append(p(x, y + thickness))
        tile.fill_polygon(top_edge + list(reversed(bot_edge)), rgba)

    crimson = _motif_rgba("#C4122B", 0.33)
    black = _motif_rgba("#18120E", 0.32)
    white = _motif_rgba("#FFFFFF", 0.35)
    ochre = _motif_rgba("#DF7B08", 0.32)
    green = _motif_rgba("#0E7840", 0.30)

    # Band 0 (y=0..8): crisp guard pinstripe border.
    rect(0.0, 0.0, 180.0, 2.5, black)
    rect(0.0, 2.5, 180.0, 5.5, white)
    rect(0.0, 5.5, 180.0, 8.0, crimson)

    # Band 1 (y=8..36): interlocking sawtooth triangle row (period 30px -> 36 teeth across).
    for k in range(6):
        cx = 15.0 + k * 30.0
        tri_ring(
            ((cx, 9.5), (cx + 14.0, 34.5), (cx - 14.0, 34.5)),
            ((cx, 17.0), (cx + 8.5, 31.5), (cx - 8.5, 31.5)),
            crimson,
        )
        tri_ring(
            ((cx, 17.0), (cx + 8.5, 31.5), (cx - 8.5, 31.5)),
            ((cx, 22.5), (cx + 4.5, 29.5), (cx - 4.5, 29.5)),
            white,
        )
        tri((cx, 22.5), (cx + 4.5, 29.5), (cx - 4.5, 29.5), ochre)

    for k in range(7):
        gx = k * 30.0
        tri_ring(
            ((gx, 34.5), (gx - 13.5, 9.5), (gx + 13.5, 9.5)),
            ((gx, 26.5), (gx - 7.5, 12.5), (gx + 7.5, 12.5)),
            green,
        )
        tri_ring(
            ((gx, 26.5), (gx - 7.5, 12.5), (gx + 7.5, 12.5)),
            ((gx, 21.5), (gx - 3.5, 14.5), (gx + 3.5, 14.5)),
            white,
        )
        tri((gx, 21.5), (gx - 3.5, 14.5), (gx + 3.5, 14.5), black)

    # Band 2 (y=36..46): narrow handloom weft-float dash strip (period 15px).
    rect(0.0, 36.0, 180.0, 38.0, black)
    for k in range(12):
        x0 = k * 15.0
        rect(x0 + 0.5, 39.0, x0 + 5.5, 43.0, ochre)
        rect(x0 + 6.0, 39.0, x0 + 10.0, 43.0, white)
        rect(x0 + 10.5, 39.0, x0 + 14.5, 43.0, crimson)
    rect(0.0, 44.0, 180.0, 46.0, black)

    # Band 3 (y=46..106): hero Dhaka stepped-diamond medallion band (period 60px -> 18 across).
    rect(0.0, 46.0, 180.0, 48.0, white)
    rect(0.0, 104.0, 180.0, 106.0, white)
    for k in range(3):
        cx = 30.0 + k * 60.0
        cy = 76.0
        diamond_ring(cx, cy, 26.0, 26.0, 19.0, 19.0, crimson)
        diamond_ring(cx, cy, 19.0, 19.0, 13.5, 13.5, white)
        diamond_ring(cx, cy, 13.5, 13.5, 7.5, 7.5, black)
        diamond(cx, cy, 7.5, 7.5, ochre)

    # Interlocking green/white/crimson spandrel triangles & black waist lozenges between medallions.
    for k in range(4):
        sx_c = k * 60.0
        tri_ring(
            ((sx_c, 70.0), (sx_c - 22.0, 48.0), (sx_c + 22.0, 48.0)),
            ((sx_c, 62.0), (sx_c - 12.5, 50.0), (sx_c + 12.5, 50.0)),
            green,
        )
        tri_ring(
            ((sx_c, 62.0), (sx_c - 12.5, 50.0), (sx_c + 12.5, 50.0)),
            ((sx_c, 57.0), (sx_c - 6.5, 51.0), (sx_c + 6.5, 51.0)),
            white,
        )
        tri((sx_c, 57.0), (sx_c - 6.5, 51.0), (sx_c + 6.5, 51.0), crimson)

        tri_ring(
            ((sx_c, 82.0), (sx_c + 22.0, 104.0), (sx_c - 22.0, 104.0)),
            ((sx_c, 90.0), (sx_c + 12.5, 102.0), (sx_c - 12.5, 102.0)),
            green,
        )
        tri_ring(
            ((sx_c, 90.0), (sx_c + 12.5, 102.0), (sx_c - 12.5, 102.0)),
            ((sx_c, 95.0), (sx_c + 6.5, 101.0), (sx_c - 6.5, 101.0)),
            white,
        )
        tri((sx_c, 95.0), (sx_c + 6.5, 101.0), (sx_c - 6.5, 101.0), crimson)

        diamond(sx_c, 76.0, 7.5, 5.0, black)

    # Band 4 (y=106..116): fine crimson & black/white micro-diamond divider (period 18px).
    rect(0.0, 106.0, 180.0, 108.0, crimson)
    for k in range(10):
        x0 = k * 18.0
        diamond(x0 + 4.5, 111.0, 4.0, 2.6, black)
        diamond(x0 + 13.5, 111.0, 4.0, 2.6, white)
    rect(0.0, 114.0, 180.0, 116.0, crimson)

    # Band 5 (y=116..152): triple parallel zig-zag chevron stripes (period 36px -> 30 peaks across).
    zigzag_ribbon(118.0, 130.0, 36.0, 4.5, ochre)
    zigzag_ribbon(125.5, 137.5, 36.0, 5.0, black)
    zigzag_ribbon(133.5, 145.5, 36.0, 4.5, crimson)
    for k in range(5):
        vx = 18.0 + k * 36.0
        diamond(vx, 122.0, 4.5, 3.2, white)
    for k in range(6):
        px = k * 36.0
        tri((px, 144.0), (px + 6.5, 151.0), (px - 6.5, 151.0), green)

    # Band 6 (y=152..162): narrow green/white/crimson weft divider (period 20px).
    rect(0.0, 152.0, 180.0, 154.5, green)
    for k in range(9):
        x0 = k * 20.0
        rect(x0 + 1.0, 155.0, x0 + 9.0, 159.0, white)
        diamond(x0 + 14.5, 157.0, 4.5, 2.5, crimson)
    rect(0.0, 159.5, 180.0, 162.0, green)

    # Band 7 (y=162..204): alternating dual-colour Dhaka diamond row (period 45px -> 24 across).
    for k in range(4):
        cx = 22.5 + k * 45.0
        cy = 183.0
        if k % 2 == 0:
            diamond_ring(cx, cy, 18.5, 18.5, 12.5, 12.5, black)
            diamond_ring(cx, cy, 12.5, 12.5, 7.5, 7.5, white)
            diamond(cx, cy, 7.5, 7.5, green)
        else:
            diamond_ring(cx, cy, 18.5, 18.5, 12.5, 12.5, ochre)
            diamond_ring(cx, cy, 12.5, 12.5, 7.5, 7.5, white)
            diamond(cx, cy, 7.5, 7.5, crimson)

    for k in range(5):
        sx_c = k * 45.0
        tri((sx_c, 178.0), (sx_c - 15.0, 163.5), (sx_c + 15.0, 163.5), crimson)
        tri((sx_c, 188.0), (sx_c + 15.0, 202.5), (sx_c - 15.0, 202.5), black)

    # Band 8 (y=204..214): narrow black/white/green/crimson weft-dash strip (period 15px).
    rect(0.0, 204.0, 180.0, 206.0, black)
    for k in range(12):
        x0 = k * 15.0
        rect(x0 + 0.5, 207.0, x0 + 5.0, 211.0, crimson)
        rect(x0 + 5.5, 207.0, x0 + 9.5, 211.0, white)
        rect(x0 + 10.0, 207.0, x0 + 14.5, 211.0, green)
    rect(0.0, 212.0, 180.0, 214.0, black)

    # Band 9 (y=214..240): fine interlocking mountain-teeth sawtooth row (period 20px -> 54 across).
    for k in range(9):
        cx = 10.0 + k * 20.0
        tri((cx, 226.5), (cx - 9.0, 214.5), (cx + 9.0, 214.5), black)
    for k in range(10):
        ox = k * 20.0
        tri((ox, 227.5), (ox + 9.0, 239.5), (ox - 9.0, 239.5), ochre if k % 2 == 0 else crimson)
    zigzag_ribbon(224.8, 228.8, 20.0, 2.2, white)


def render_dhaka_topi(canvas: Canvas) -> None:
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#F2EAE0")),
            (0.50, _hex_to_rgb("#EFE6DA")),
            (1.00, _hex_to_rgb("#E8DDD0")),
        ]
    )
    tile_w = max(36, round(180 * canvas.width / WIDTH))
    tile_h = max(48, round(240 * canvas.height / HEIGHT))
    canvas.fill_pattern(tile_w, tile_h, _draw_dhaka_tile, max_alpha=MAX_MOTIF_ALPHA)


# ---------------------------------------------------------------------------
# Theme 6: Daura (Day) - cream with vertical pleat lines and crossed tie-string at left
# ---------------------------------------------------------------------------
def _draw_daura_pleat_tile(tile: Canvas) -> None:
    """Draw repeating handloom cream cotton vertical pleat fold lines."""
    tw = float(tile.width)
    th = float(tile.height)

    # Crisp pleat shadow crease + soft white ridge highlight + fine linen weave hairline.
    shadow_x = tw * 0.20
    ridge_x = tw * 0.26
    stitch_x = tw * 0.68

    tile.fill_polygon(
        [(shadow_x, 0.0), (shadow_x + tw * 0.055, 0.0), (shadow_x + tw * 0.055, th), (shadow_x, th)],
        _motif_rgba("#6E5A3A", 0.11),
    )
    tile.fill_polygon(
        [(ridge_x, 0.0), (ridge_x + tw * 0.07, 0.0), (ridge_x + tw * 0.07, th), (ridge_x, th)],
        _motif_rgba("#FFFFFF", 0.26),
    )
    tile.fill_polygon(
        [(stitch_x, 0.0), (stitch_x + tw * 0.025, 0.0), (stitch_x + tw * 0.025, th), (stitch_x, th)],
        _motif_rgba("#8A7350", 0.07),
    )


def _draw_daura_tie_knot(canvas: Canvas, cx: float, cy: float, scale: float = 1.0) -> None:
    """Draw a traditional Daura crossed tie-string (tunaa) motif with zero ribbon overlap."""
    sx = canvas.width / float(WIDTH)
    sy = canvas.height / float(HEIGHT)
    s_min = min(sx, sy)

    # Six non-overlapping ribbon arms radiating cleanly from the central knot radius.
    hub = 9.5 * scale
    arm_dirs = (
        (-0.86, -0.50, 48.0 * scale, 4.6 * scale),  # upper-left tie
        (0.86, -0.50, 48.0 * scale, 4.6 * scale),   # upper-right tie
        (-0.86, 0.50, 48.0 * scale, 4.6 * scale),   # lower-left tie
        (0.86, 0.50, 48.0 * scale, 4.6 * scale),    # lower-right tie
        (-0.36, 0.93, 66.0 * scale, 3.8 * scale),   # hanging left tail
        (0.40, 0.92, 62.0 * scale, 3.8 * scale),    # hanging right tail
    )
    ribbon_color = _motif_rgba("#6E5A3A", 0.28)
    for ux, uy, length, half_w in arm_dirs:
        p0 = (cx + ux * hub, cy + uy * hub)
        p1 = (cx + ux * length, cy + uy * length)
        canvas.fill_polygon(_scale_pts(canvas, _ribbon_polygon(p0, p1, half_w)), ribbon_color)

    # Central woven knot disc.
    canvas.fill_circle(cx * sx, cy * sy, 11.0 * scale * s_min, _motif_rgba("#5C4A2E", 0.32))
    canvas.fill_circle(cx * sx, cy * sy, 4.8 * scale * s_min, _motif_rgba("#FFFDF8", 0.28))


def render_daura(canvas: Canvas) -> None:
    canvas.fill_gradient(
        [
            (0.00, _hex_to_rgb("#F8F4EC")),
            (0.50, _hex_to_rgb("#F6F1E7")),
            (1.00, _hex_to_rgb("#EFE8DB")),
        ]
    )

    tile_w = max(16, round(72 * canvas.width / WIDTH))
    tile_h = max(16, round(72 * canvas.height / HEIGHT))
    canvas.fill_pattern(tile_w, tile_h, _draw_daura_pleat_tile, max_alpha=0.28)

    # Single continuous mitred diagonal overlapping chest-panel seam of the Daura along the left.
    seam_main = [
        (307.0, 0.0),
        (313.0, 0.0),
        (121.0, 441.0),
        (121.0, 720.0),
        (115.0, 720.0),
        (115.0, 439.0),
    ]
    seam_stitch = [
        (322.0, 0.0),
        (325.0, 0.0),
        (134.0, 442.0),
        (134.0, 720.0),
        (131.0, 720.0),
        (131.0, 441.0),
    ]

    canvas.fill_polygon(_scale_pts(canvas, seam_main), _motif_rgba("#6E5A3A", 0.16))
    canvas.fill_polygon(_scale_pts(canvas, seam_stitch), _motif_rgba("#8F7752", 0.12))

    # Crossed tie-string (tunaa) motifs anchored along the left overlap edge.
    _draw_daura_tie_knot(canvas, 212.0, 224.0, scale=1.0)
    _draw_daura_tie_knot(canvas, 118.0, 466.0, scale=0.92)


THEME_RENDERERS: Tuple[Tuple[str, Callable[[Canvas], None]], ...] = (
    ("everest", render_everest),
    ("chandra_surya", render_chandra_surya),
    ("jhanda", render_jhanda),
    ("rastriya", render_rastriya),
    ("dhaka_topi", render_dhaka_topi),
    ("daura", render_daura),
)


def generate(out_dir: Path) -> List[Path]:
    """Generate all six theme background PNGs into out_dir and return their paths."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    generated: List[Path] = []
    for name, renderer in THEME_RENDERERS:
        canvas = Canvas(WIDTH, HEIGHT, supersample=SUPERSAMPLE)
        renderer(canvas)
        out_path = out_dir / f"{name}.png"
        out_path.write_bytes(canvas.to_png_bytes())
        generated.append(out_path)
    return generated


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate Akshar built-in keyboard theme artwork PNGs.")
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=DEFAULT_OUTPUT_DIR,
        help="Destination directory for generated PNG files.",
    )
    args = parser.parse_args(argv)
    paths = generate(args.out_dir)
    for path in paths:
        print(f"Generated {path} ({path.stat().st_size:,} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
