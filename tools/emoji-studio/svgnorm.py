#!/usr/bin/env python3
"""Normalises the small SVG subset of the Fluent Emoji Flat files into plain absolute paths.

Everything an emoji draws becomes a list of ``Shape`` objects: one fill colour, one fill rule, one
opacity and a list of sub-paths made of ``M``, ``L``, ``C``, ``Q`` and ``Z`` segments in absolute
coordinates. ``rect``, ``circle`` and ``ellipse`` become paths, arcs become cubic curves and
``transform`` attributes are applied to the coordinates, so the app needs no SVG reader.

Files that use something this subset cannot express without changing the picture (gradients, strokes,
a clip path that is not the whole canvas) raise ``Unsupported``; the caller leaves such an emoji out.

Python standard library only.
"""

from __future__ import annotations

import math
import re
import xml.etree.ElementTree as ET
from typing import Dict, List, Optional, Sequence, Tuple

Segment = Tuple[str, Tuple[float, ...]]
Matrix = Tuple[float, float, float, float, float, float]

IDENTITY: Matrix = (1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
NAMED_COLOURS = {"white": "FFFFFF", "black": "000000"}
_NUMBER_RE = re.compile(r"[-+]?(?:\d+\.\d*|\.\d+|\d+)(?:[eE][-+]?\d+)?")
_TOKEN_RE = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d+\.\d*|\.\d+|\d+)(?:[eE][-+]?\d+)?")
_TRANSFORM_RE = re.compile(r"(matrix|translate|scale|rotate)\s*\(([^)]*)\)")
_ARGS = {"M": 2, "L": 2, "H": 1, "V": 1, "C": 6, "S": 4, "Q": 4, "T": 2, "A": 7, "Z": 0}
# Control point distance of the cubic curve that approximates a quarter circle.
KAPPA = 0.5522847498307936


class Unsupported(Exception):
    """The file uses a feature the pack format does not carry."""


class Shape:
    """One filled shape of an emoji, in drawing order."""

    __slots__ = ("fill", "even_odd", "opacity", "segments")

    def __init__(self, fill: str, even_odd: bool, opacity: float, segments: List[Segment]):
        self.fill = fill
        self.even_odd = even_odd
        self.opacity = opacity
        self.segments = segments


def multiply(a: Matrix, b: Matrix) -> Matrix:
    """The matrix that applies ``b`` first and ``a`` second."""
    return (
        a[0] * b[0] + a[2] * b[1],
        a[1] * b[0] + a[3] * b[1],
        a[0] * b[2] + a[2] * b[3],
        a[1] * b[2] + a[3] * b[3],
        a[0] * b[4] + a[2] * b[5] + a[4],
        a[1] * b[4] + a[3] * b[5] + a[5],
    )


def apply(m: Matrix, x: float, y: float) -> Tuple[float, float]:
    return (m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5])


def parse_transform(text: Optional[str]) -> Matrix:
    """The matrix of an SVG ``transform`` attribute (matrix, translate, scale and rotate)."""
    result = IDENTITY
    if not text:
        return result
    consumed = 0
    for match in _TRANSFORM_RE.finditer(text):
        consumed += 1
        name = match.group(1)
        args = [float(n) for n in _NUMBER_RE.findall(match.group(2))]
        if name == "matrix" and len(args) == 6:
            m: Matrix = (args[0], args[1], args[2], args[3], args[4], args[5])
        elif name == "translate" and args:
            m = (1.0, 0.0, 0.0, 1.0, args[0], args[1] if len(args) > 1 else 0.0)
        elif name == "scale" and args:
            m = (args[0], 0.0, 0.0, args[1] if len(args) > 1 else args[0], 0.0, 0.0)
        elif name == "rotate" and args:
            angle = math.radians(args[0])
            cos, sin = math.cos(angle), math.sin(angle)
            m = (cos, sin, -sin, cos, 0.0, 0.0)
            if len(args) == 3:
                cx, cy = args[1], args[2]
                m = multiply((1.0, 0.0, 0.0, 1.0, cx, cy), multiply(m, (1.0, 0.0, 0.0, 1.0, -cx, -cy)))
        else:
            raise Unsupported(f"transform {match.group(0)!r}")
        result = multiply(result, m)
    if consumed == 0 and text.strip():
        raise Unsupported(f"transform {text!r}")
    return result


def _arc_to_cubics(
    x1: float, y1: float, rx: float, ry: float, phi_deg: float, large: bool, sweep: bool, x2: float, y2: float
) -> List[Segment]:
    """An SVG elliptical arc as cubic curves (SVG 1.1 implementation notes, F.6.5)."""
    if rx == 0 or ry == 0 or (x1 == x2 and y1 == y2):
        return [("L", (x2, y2))]
    rx, ry = abs(rx), abs(ry)
    phi = math.radians(phi_deg % 360.0)
    cos_phi, sin_phi = math.cos(phi), math.sin(phi)
    dx, dy = (x1 - x2) / 2.0, (y1 - y2) / 2.0
    x1p = cos_phi * dx + sin_phi * dy
    y1p = -sin_phi * dx + cos_phi * dy
    scale = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if scale > 1.0:
        root = math.sqrt(scale)
        rx, ry = rx * root, ry * root
    numerator = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
    denominator = rx * rx * y1p * y1p + ry * ry * x1p * x1p
    factor = math.sqrt(max(0.0, numerator / denominator)) if denominator else 0.0
    if large == sweep:
        factor = -factor
    cxp = factor * rx * y1p / ry
    cyp = -factor * ry * x1p / rx
    cx = cos_phi * cxp - sin_phi * cyp + (x1 + x2) / 2.0
    cy = sin_phi * cxp + cos_phi * cyp + (y1 + y2) / 2.0

    def angle(ux: float, uy: float, vx: float, vy: float) -> float:
        dot = ux * vx + uy * vy
        length = math.hypot(ux, uy) * math.hypot(vx, vy)
        value = math.acos(max(-1.0, min(1.0, dot / length))) if length else 0.0
        return -value if ux * vy - uy * vx < 0 else value

    theta = angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    delta = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if not sweep and delta > 0:
        delta -= 2.0 * math.pi
    elif sweep and delta < 0:
        delta += 2.0 * math.pi
    pieces = max(1, int(math.ceil(abs(delta) / (math.pi / 2.0) - 1e-9)))
    step = delta / pieces
    handle = 4.0 / 3.0 * math.tan(step / 4.0)
    out: List[Segment] = []
    for index in range(pieces):
        a0 = theta + index * step
        a1 = a0 + step
        cos0, sin0, cos1, sin1 = math.cos(a0), math.sin(a0), math.cos(a1), math.sin(a1)
        p1 = (cos0 - handle * sin0, sin0 + handle * cos0)
        p2 = (cos1 + handle * sin1, sin1 - handle * cos1)
        p3 = (cos1, sin1)
        coords: List[float] = []
        for px, py in (p1, p2, p3):
            ex, ey = rx * px, ry * py
            coords.extend((cos_phi * ex - sin_phi * ey + cx, sin_phi * ex + cos_phi * ey + cy))
        out.append(("C", tuple(coords)))
    # End exactly on the stated end point, so rounding never opens a gap.
    last = out[-1][1]
    out[-1] = ("C", (last[0], last[1], last[2], last[3], x2, y2))
    return out


def parse_path(d: str) -> List[Segment]:
    """SVG path data as absolute ``M``, ``L``, ``C``, ``Q`` and ``Z`` segments."""
    tokens = _TOKEN_RE.findall(d)
    out: List[Segment] = []
    pos = 0
    command = ""
    cx = cy = sx = sy = 0.0
    last_ctrl: Optional[Tuple[float, float]] = None
    last_kind = ""
    while pos < len(tokens):
        token = tokens[pos]
        if token.isalpha():
            command = token
            pos += 1
            if command in "Zz":
                out.append(("Z", ()))
                cx, cy = sx, sy
                last_kind = "Z"
                continue
        elif not command:
            raise Unsupported("path data starts with a number")
        elif command in "Zz":
            raise Unsupported("number after a close command")
        upper = command.upper()
        count = _ARGS[upper]
        if pos + count > len(tokens):
            raise Unsupported("path data ends inside a command")
        try:
            args = [float(t) for t in tokens[pos:pos + count]]
        except ValueError as error:
            raise Unsupported("command letter inside the arguments of a command") from error
        pos += count
        relative = command.islower()
        if upper == "M":
            x, y = (cx + args[0], cy + args[1]) if relative else (args[0], args[1])
            out.append(("M", (x, y)))
            cx, cy, sx, sy = x, y, x, y
            command = "l" if relative else "L"  # Further pairs are line segments.
        elif upper == "L":
            x, y = (cx + args[0], cy + args[1]) if relative else (args[0], args[1])
            out.append(("L", (x, y)))
            cx, cy = x, y
        elif upper == "H":
            x = cx + args[0] if relative else args[0]
            out.append(("L", (x, cy)))
            cx = x
        elif upper == "V":
            y = cy + args[0] if relative else args[0]
            out.append(("L", (cx, y)))
            cy = y
        elif upper in "CS":
            points = [p + (cx if i % 2 == 0 else cy) for i, p in enumerate(args)] if relative else list(args)
            if upper == "S":
                if last_kind == "C" and last_ctrl:
                    points = [2 * cx - last_ctrl[0], 2 * cy - last_ctrl[1]] + points
                else:
                    points = [cx, cy] + points
            out.append(("C", tuple(points)))
            last_ctrl = (points[2], points[3])
            cx, cy = points[4], points[5]
        elif upper in "QT":
            points = [p + (cx if i % 2 == 0 else cy) for i, p in enumerate(args)] if relative else list(args)
            if upper == "T":
                if last_kind == "Q" and last_ctrl:
                    points = [2 * cx - last_ctrl[0], 2 * cy - last_ctrl[1]] + points
                else:
                    points = [cx, cy] + points
            out.append(("Q", tuple(points)))
            last_ctrl = (points[0], points[1])
            cx, cy = points[2], points[3]
        elif upper == "A":
            x, y = (cx + args[5], cy + args[6]) if relative else (args[5], args[6])
            out.extend(_arc_to_cubics(cx, cy, args[0], args[1], args[2], args[3] != 0, args[4] != 0, x, y))
            cx, cy = x, y
        last_kind = "C" if upper in "CS" else "Q" if upper in "QT" else upper
    return out


def ellipse_path(cx: float, cy: float, rx: float, ry: float) -> List[Segment]:
    kx, ky = rx * KAPPA, ry * KAPPA
    return [
        ("M", (cx + rx, cy)),
        ("C", (cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)),
        ("C", (cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)),
        ("C", (cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)),
        ("C", (cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)),
        ("Z", ()),
    ]


def rect_path(x: float, y: float, w: float, h: float, rx: float, ry: float) -> List[Segment]:
    rx, ry = min(rx, w / 2.0), min(ry, h / 2.0)
    if rx <= 0 or ry <= 0:
        return [("M", (x, y)), ("L", (x + w, y)), ("L", (x + w, y + h)), ("L", (x, y + h)), ("Z", ())]
    kx, ky = rx * (1 - KAPPA), ry * (1 - KAPPA)
    return [
        ("M", (x + rx, y)),
        ("L", (x + w - rx, y)),
        ("C", (x + w - kx, y, x + w, y + ky, x + w, y + ry)),
        ("L", (x + w, y + h - ry)),
        ("C", (x + w, y + h - ky, x + w - kx, y + h, x + w - rx, y + h)),
        ("L", (x + rx, y + h)),
        ("C", (x + kx, y + h, x, y + h - ky, x, y + h - ry)),
        ("L", (x, y + ry)),
        ("C", (x, y + ky, x + kx, y, x + rx, y)),
        ("Z", ()),
    ]


def transform_segments(segments: Sequence[Segment], m: Matrix) -> List[Segment]:
    if m == IDENTITY:
        return list(segments)
    out: List[Segment] = []
    for kind, coords in segments:
        moved: List[float] = []
        for index in range(0, len(coords), 2):
            moved.extend(apply(m, coords[index], coords[index + 1]))
        out.append((kind, tuple(moved)))
    return out


def colour(value: str) -> str:
    """``RRGGBB`` for a fill value of the files (``#RGB``, ``#RRGGBB`` or one of two names)."""
    text = value.strip()
    if text.lower() in NAMED_COLOURS:
        return NAMED_COLOURS[text.lower()]
    if re.fullmatch(r"#[0-9a-fA-F]{6}", text):
        return text[1:].upper()
    if re.fullmatch(r"#[0-9a-fA-F]{3}", text):
        return "".join(ch * 2 for ch in text[1:]).upper()
    raise Unsupported(f"fill {value!r}")


def _local(tag: str) -> str:
    return tag.split("}")[-1]


def _number(element: ET.Element, name: str, default: float = 0.0) -> float:
    value = element.get(name)
    return float(value) if value not in (None, "") else default


def _clip_is_whole_canvas(clip: ET.Element, width: float, height: float) -> bool:
    children = list(clip)
    if len(children) != 1 or _local(children[0].tag) != "rect":
        return False
    rect = children[0]
    if rect.get("transform"):
        return False
    return (
        _number(rect, "x") <= 0.0 and _number(rect, "y") <= 0.0
        and _number(rect, "x") + _number(rect, "width") >= width
        and _number(rect, "y") + _number(rect, "height") >= height
    )


def read_svg(text: str) -> Tuple[Tuple[float, float], List[Shape]]:
    """Canvas size and the filled shapes of one Fluent Flat SVG, in drawing order."""
    root = ET.fromstring(text)
    view = [float(n) for n in (root.get("viewBox") or "").split()]
    if len(view) != 4 or view[0] != 0 or view[1] != 0:
        raise Unsupported(f"viewBox {root.get('viewBox')!r}")
    width, height = view[2], view[3]
    clips: Dict[str, ET.Element] = {}
    for element in root.iter():
        if _local(element.tag) == "clipPath" and element.get("id"):
            clips[element.get("id", "")] = element
    shapes: List[Shape] = []

    def walk(element: ET.Element, matrix: Matrix, opacity: float) -> None:
        tag = _local(element.tag)
        if tag in ("defs", "clipPath", "filter", "title", "desc"):
            return
        if tag in ("linearGradient", "radialGradient", "mask", "pattern", "image", "text", "use"):
            raise Unsupported(tag)
        here = multiply(matrix, parse_transform(element.get("transform")))
        alpha = opacity * _number(element, "opacity", 1.0)
        clip = element.get("clip-path")
        if clip:
            match = re.fullmatch(r"url\(#([^)]+)\)", clip.strip())
            target = clips.get(match.group(1)) if match else None
            if target is None or not _clip_is_whole_canvas(target, width, height):
                raise Unsupported("clip path that is not the whole canvas")
        if tag in ("svg", "g"):
            for child in element:
                walk(child, here, alpha)
            return
        if tag not in ("path", "rect", "circle", "ellipse"):
            raise Unsupported(tag)
        stroke = element.get("stroke")
        if stroke and stroke != "none":
            raise Unsupported("stroke")
        fill = element.get("fill")
        if fill is None or fill == "none":
            return  # Nothing is painted.
        if fill.startswith("url("):
            raise Unsupported("gradient fill")
        alpha *= _number(element, "fill-opacity", 1.0)
        if tag == "path":
            segments = parse_path(element.get("d") or "")
        elif tag == "rect":
            rx = element.get("rx")
            ry = element.get("ry")
            rxv = float(rx) if rx else (float(ry) if ry else 0.0)
            ryv = float(ry) if ry else rxv
            segments = rect_path(
                _number(element, "x"), _number(element, "y"),
                _number(element, "width"), _number(element, "height"), rxv, ryv,
            )
        elif tag == "circle":
            radius = _number(element, "r")
            segments = ellipse_path(_number(element, "cx"), _number(element, "cy"), radius, radius)
        else:
            segments = ellipse_path(
                _number(element, "cx"), _number(element, "cy"), _number(element, "rx"), _number(element, "ry"),
            )
        if not segments:
            return
        shapes.append(Shape(
            fill=colour(fill),
            even_odd=element.get("fill-rule") == "evenodd",
            opacity=max(0.0, min(1.0, alpha)),
            segments=transform_segments(segments, here),
        ))

    walk(root, IDENTITY, 1.0)
    return (width, height), shapes


def flatten(segments: Sequence[Segment], steps: int = 8) -> List[List[Tuple[float, float]]]:
    """The sub-paths of a shape as closed polygons (curves cut into ``steps`` straight pieces)."""
    polygons: List[List[Tuple[float, float]]] = []
    current: List[Tuple[float, float]] = []
    x = y = 0.0
    for kind, c in segments:
        if kind == "M":
            if len(current) > 1:
                polygons.append(current)
            current = [(c[0], c[1])]
            x, y = c[0], c[1]
        elif kind == "L":
            current.append((c[0], c[1]))
            x, y = c[0], c[1]
        elif kind == "C":
            for index in range(1, steps + 1):
                t = index / steps
                u = 1 - t
                current.append((
                    u * u * u * x + 3 * u * u * t * c[0] + 3 * u * t * t * c[2] + t * t * t * c[4],
                    u * u * u * y + 3 * u * u * t * c[1] + 3 * u * t * t * c[3] + t * t * t * c[5],
                ))
            x, y = c[4], c[5]
        elif kind == "Q":
            for index in range(1, steps + 1):
                t = index / steps
                u = 1 - t
                current.append((u * u * x + 2 * u * t * c[0] + t * t * c[2], u * u * y + 2 * u * t * c[1] + t * t * c[3]))
            x, y = c[2], c[3]
        elif kind == "Z":
            if len(current) > 1:
                polygons.append(current)
                x, y = current[0]
            current = [(x, y)]
    if len(current) > 1:
        polygons.append(current)
    return polygons


def bounds(polygons: Sequence[Sequence[Tuple[float, float]]]) -> Tuple[float, float, float, float]:
    xs = [p[0] for polygon in polygons for p in polygon]
    ys = [p[1] for polygon in polygons for p in polygon]
    if not xs:
        return (0.0, 0.0, 0.0, 0.0)
    return (min(xs), min(ys), max(xs), max(ys))


def area(polygons: Sequence[Sequence[Tuple[float, float]]]) -> float:
    """Sum of the absolute areas of the sub-paths (holes count as area: good enough to rank shapes)."""
    total = 0.0
    for polygon in polygons:
        acc = 0.0
        for index, (x0, y0) in enumerate(polygon):
            x1, y1 = polygon[(index + 1) % len(polygon)]
            acc += x0 * y1 - x1 * y0
        total += abs(acc) / 2.0
    return total


def covered(polygons: Sequence[Sequence[Tuple[float, float]]], even_odd: bool, size: int, scale: float) -> List[List[bool]]:
    """A ``size`` x ``size`` coverage grid of a shape (pixel centres, ``scale`` pixels per unit)."""
    grid = [[False] * size for _ in range(size)]
    edges: List[Tuple[float, float, float, float, int]] = []
    for polygon in polygons:
        for index, (x0, y0) in enumerate(polygon):
            x1, y1 = polygon[(index + 1) % len(polygon)]
            if y0 == y1:
                continue
            if y0 < y1:
                edges.append((x0 * scale, y0 * scale, x1 * scale, y1 * scale, 1))
            else:
                edges.append((x1 * scale, y1 * scale, x0 * scale, y0 * scale, -1))
    for row in range(size):
        yc = row + 0.5
        crossings: List[Tuple[float, int]] = []
        for x0, y0, x1, y1, direction in edges:
            if y0 <= yc < y1:
                crossings.append((x0 + (yc - y0) * (x1 - x0) / (y1 - y0), direction))
        if not crossings:
            continue
        crossings.sort()
        winding = 0
        line = grid[row]
        for index in range(len(crossings) - 1):
            winding += crossings[index][1]
            inside = (winding % 2 != 0) if even_odd else (winding != 0)
            if not inside:
                continue
            start = max(0, int(math.ceil(crossings[index][0] - 0.5)))
            end = min(size - 1, int(math.floor(crossings[index + 1][0] - 0.5)))
            for column in range(start, end + 1):
                line[column] = True
    return grid


def encode_path(segments: Sequence[Segment], unit: int = 100) -> str:
    """The path in the pack's form: a command letter, then whole numbers in 1/``unit`` of a canvas unit."""
    parts: List[str] = []
    for kind, coords in segments:
        if coords:
            parts.append(kind + " ".join(str(int(round(v * unit))) for v in coords))
        else:
            parts.append(kind)
    return "".join(parts)
