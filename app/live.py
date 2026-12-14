"""Per-connection ultra-fast live screen encoder (Protocol v2 + v1 compat).

Key speedups over naive full-frame streaming:
1. Raw BGRX byte comparison short-circuits unchanged frames before RGB
   conversion, resizing, or diffing (~3ms idle check, 0 wire bytes).
2. C-level ImageChops.difference + coarse grid subdivision isolates tight
   multi-rectangle dirty regions instead of one screen-spanning bounding box.
3. Greedy rectangle merging packs adjacent dirty tiles into minimal MCU-16
   aligned JPEG patches in a single binary WebSocket frame.
4. Progressive "Motion -> Crisp-on-Settle": fast NEAREST downscaling & lean
   4:2:0 JPEG during active motion, followed 180ms after motion stops by a
   crisp BILINEAR 4:4:4 refinement of the dirty region so text snaps sharp.
5. 6-tier RTT + wire-throughput adaptive quality keeps interaction responsive
   on everything from congested 3G to local gigabit Wi-Fi.
"""
from __future__ import annotations

import struct
import time
from io import BytesIO

from PIL import Image, ImageChops

from .screenshot import grab_raw, resize_image

# Protocol v1 (legacy 14-byte header + 1 JPEG)
HEADER_V1 = struct.Struct("!7H")
HEADER = HEADER_V1  # backward-compat alias

# Protocol v2: 16-byte header + N * (12-byte rect header + image bytes)
MAGIC_V2 = 0x50  # 'P'
VERSION_V2 = 2
FLAG_FULL = 0x01
FLAG_CRISP = 0x02
FLAG_WEBP = 0x04
FLAG_HEARTBEAT = 0x08

HEADER_V2 = struct.Struct("!BBBBHHHHHBB")
RECT_V2 = struct.Struct("!HHHHI")

PROFILES = {
    "480": (854, 42),
    "720": (1280, 50),
    "1080": (1920, 60),
}

# 6 adaptive tiers from ultra-constrained cellular up to sharp desktop HD.
AUTO = [
    (560, 26),   # 0: degraded cellular (~10-18 KB full frame)
    (720, 34),   # 1: weak mobile (~18-28 KB full frame)
    (960, 42),   # 2: standard 4G (~28-44 KB full frame)
    (1280, 50),  # 3: good 4G/5G/Wi-Fi
    (1440, 56),  # 4: fast Wi-Fi/5G
    (1920, 62),  # 5: high-bandwidth LAN/Wi-Fi
]

CRISP_SETTLE_SECONDS = 0.18
MOTION_WINDOW_SECONDS = 0.35
MAX_DIRTY_RECTS = 12
FULL_FRAME_AREA_RATIO = 0.65


def _align_rect(box: tuple[int, int, int, int], width: int, height: int) -> tuple[int, int, int, int]:
    left, top, right, bottom = box
    return (
        left & ~15,
        top & ~15,
        min(width, (right + 15) & ~15),
        min(height, (bottom + 15) & ~15),
    )


def _rect_area(r: tuple[int, int, int, int]) -> int:
    return max(0, r[2] - r[0]) * max(0, r[3] - r[1])


def _union_rect(a: tuple[int, int, int, int], b: tuple[int, int, int, int]) -> tuple[int, int, int, int]:
    return (min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3]))


def _merge_rects(rects: list[tuple[int, int, int, int]], max_rects: int = MAX_DIRTY_RECTS) -> list[tuple[int, int, int, int]]:
    """Merge overlapping or near-adjacent rectangles when union wastes little area."""
    if len(rects) <= 1:
        return rects
    merged = list(rects)
    changed = True
    while changed and len(merged) > 1:
        changed = False
        i = 0
        while i < len(merged):
            j = i + 1
            while j < len(merged):
                a, b = merged[i], merged[j]
                # Merge if overlapping/touching (with 16px pad) OR union overhead <= 28%
                u = _union_rect(a, b)
                ua = _rect_area(u)
                sum_a = _rect_area(a) + _rect_area(b)
                touches = (
                    a[0] <= b[2] + 16
                    and b[0] <= a[2] + 16
                    and a[1] <= b[3] + 16
                    and b[1] <= a[3] + 16
                )
                if (touches and ua <= sum_a * 1.35 + 4096) or ua <= sum_a * 1.15:
                    merged[i] = u
                    merged.pop(j)
                    changed = True
                else:
                    j += 1
            i += 1

    # If still over cap, merge the pair with minimum wasted area.
    while len(merged) > max_rects:
        best_pair = (0, 1)
        best_waste = None
        for i in range(len(merged)):
            for j in range(i + 1, len(merged)):
                u = _union_rect(merged[i], merged[j])
                waste = _rect_area(u) - _rect_area(merged[i]) - _rect_area(merged[j])
                if best_waste is None or waste < best_waste:
                    best_waste = waste
                    best_pair = (i, j)
        i, j = best_pair
        merged[i] = _union_rect(merged[i], merged[j])
        merged.pop(j)

    return merged


def find_dirty_rects(prev: Image.Image, cur: Image.Image) -> list[tuple[int, int, int, int]]:
    """Find tight MCU-aligned dirty rectangles between two equal-sized RGB frames."""
    diff = ImageChops.difference(prev, cur)
    bbox = diff.getbbox()
    if bbox is None:
        return []

    w, h = cur.size
    total_area = w * h
    aligned_bbox = _align_rect(bbox, w, h)
    if _rect_area(aligned_bbox) <= total_area * 0.16:
        return [aligned_bbox]

    bx0, by0, bx1, by1 = bbox
    bw, bh = bx1 - bx0, by1 - by0
    cols, rows = 8, 6
    cw = max(64, (bw + cols - 1) // cols)
    ch = max(64, (bh + rows - 1) // rows)

    rects: list[tuple[int, int, int, int]] = []
    for ry in range(by0, by1, ch):
        ry1 = min(by1, ry + ch)
        band_box = diff.crop((bx0, ry, bx1, ry1)).getbbox()
        if band_box is None:
            continue
        sx0, sx1 = bx0 + band_box[0], bx0 + band_box[2]
        if (sx1 - sx0) * (ry1 - ry) <= total_area * 0.10:
            rects.append(_align_rect((sx0, ry + band_box[1], sx1, ry + band_box[3]), w, h))
            continue
        for rx in range(sx0, sx1, cw):
            rx1 = min(sx1, rx + cw)
            sub = diff.crop((rx, ry, rx1, ry1)).getbbox()
            if sub is not None:
                rects.append(
                    _align_rect((rx + sub[0], ry + sub[1], rx + sub[2], ry + sub[3]), w, h)
                )

    if not rects:
        return [aligned_bbox]
    merged = _merge_rects(rects)
    if sum(_rect_area(r) for r in merged) >= total_area * FULL_FRAME_AREA_RATIO:
        return [(0, 0, w, h)]
    return merged


class LiveEncoder:
    def __init__(self, proto: int = 2):
        self.proto = proto
        self.previous: Image.Image | None = None
        self.prev_raw: bytes | None = None
        self.prev_raw_monitor = None
        self.geometry = None
        self.seq = 0
        self.last_motion_at = 0.0
        self.pending_crisp_rects: list[tuple[int, int, int, int]] = []
        self.pending_crisp_full = False
        self.force_next_full = False

    def reset(self) -> None:
        self.previous = None
        self.prev_raw = None
        self.prev_raw_monitor = None
        self.geometry = None
        self.pending_crisp_rects.clear()
        self.pending_crisp_full = False
        self.force_next_full = True

    def _next_seq(self) -> int:
        self.seq = (self.seq + 1) & 0xFFFF
        return self.seq

    def _encode_patch(self, region: Image.Image, quality: int, *, crisp: bool = False) -> bytes:
        buf = BytesIO()
        region.save(
            buf,
            "JPEG",
            quality=max(18, min(int(quality), 88)),
            optimize=False,
            subsampling=0 if crisp else 2,
        )
        return buf.getvalue()

    def _pack_v2(
        self,
        image: Image.Image,
        monitor,
        rects: list[tuple[int, int, int, int]],
        quality: int,
        *,
        is_full: bool,
        is_crisp: bool,
    ) -> tuple[bytes, int]:
        seq = self._next_seq()
        flags = (FLAG_FULL if is_full else 0) | (FLAG_CRISP if is_crisp else 0)
        out = BytesIO()
        out.write(
            HEADER_V2.pack(
                MAGIC_V2,
                VERSION_V2,
                flags,
                len(rects),
                seq,
                image.width,
                image.height,
                monitor.width,
                monitor.height,
                monitor.id & 0xFF,
                quality & 0xFF,
            )
        )
        full_box = (0, 0, image.width, image.height)
        for box in rects:
            region = image if box == full_box else image.crop(box)
            payload = self._encode_patch(region, quality, crisp=is_crisp)
            out.write(RECT_V2.pack(box[0], box[1], box[2] - box[0], box[3] - box[1], len(payload)))
            out.write(payload)
        return out.getvalue(), seq

    def encode_heartbeat(self, monitor_id: int = 1) -> tuple[bytes, int]:
        seq = self._next_seq()
        if self.proto < 2:
            return b"", seq
        w, h = self.previous.size if self.previous is not None else (0, 0)
        mw = self.prev_raw_monitor.width if self.prev_raw_monitor is not None else w
        mh = self.prev_raw_monitor.height if self.prev_raw_monitor is not None else h
        mid = self.prev_raw_monitor.id if self.prev_raw_monitor is not None else monitor_id
        data = HEADER_V2.pack(
            MAGIC_V2,
            VERSION_V2,
            FLAG_HEARTBEAT,
            0,
            seq,
            w,
            h,
            mw,
            mh,
            mid & 0xFF,
            0,
        )
        return data, seq

    def capture(self, monitor_id: int, profile: tuple[int, int]) -> tuple[bytes, int, bool] | None:
        """Capture and encode next frame if changed (or crisp refinement is due).

        Returns (wire_bytes, seq, is_crisp) or None if nothing changed.
        """
        max_width, quality = profile
        now = time.monotonic()

        raw_bytes, pil_img, raw_size, monitor = grab_raw(monitor_id)
        target_w = min(max_width, raw_size[0]) if max_width else raw_size[0]
        target_h = (
            max(1, round(raw_size[1] * target_w / raw_size[0]))
            if target_w < raw_size[0]
            else raw_size[1]
        )
        geometry = (monitor, (target_w, target_h))

        # Fast-path: raw BGRX bytes identical -> skip RGB conversion, resize, and diff!
        raw_unchanged = (
            not self.force_next_full
            and raw_bytes is not None
            and self.prev_raw is not None
            and self.geometry == geometry
            and raw_bytes == self.prev_raw
        )

        if raw_unchanged:
            # If a motion frame recently used lower quality/fast scaling, emit one
            # crisp refinement pass once the screen settles.
            if (
                self.proto >= 2
                and (self.pending_crisp_full or self.pending_crisp_rects)
                and (now - self.last_motion_at) >= CRISP_SETTLE_SECONDS
                and self.previous is not None
            ):
                base_rgb = Image.frombytes("RGB", raw_size, raw_bytes, "raw", "BGRX")
                crisp_img = resize_image(base_rgb, max_width, fast=False)
                crisp_quality = min(76, max(quality + 18, 66))
                if self.pending_crisp_full:
                    rects = [(0, 0, crisp_img.width, crisp_img.height)]
                else:
                    rects = _merge_rects(self.pending_crisp_rects, max_rects=8)
                self.previous = crisp_img
                self.pending_crisp_rects.clear()
                self.pending_crisp_full = False
                data, seq = self._pack_v2(
                    crisp_img,
                    monitor,
                    rects,
                    crisp_quality,
                    is_full=self.pending_crisp_full or (
                        len(rects) == 1 and rects[0] == (0, 0, crisp_img.width, crisp_img.height)
                    ),
                    is_crisp=True,
                )
                return data, seq, True
            return None

        if pil_img is None:
            pil_img = Image.frombytes("RGB", raw_size, raw_bytes, "raw", "BGRX")

        in_motion = (now - self.last_motion_at) <= MOTION_WINDOW_SECONDS
        needs_full = self.force_next_full or self.geometry != geometry or self.previous is None
        use_fast_resize = in_motion and not needs_full and target_w < raw_size[0]
        image = resize_image(pil_img, max_width, fast=use_fast_resize)

        self.prev_raw = raw_bytes
        self.prev_raw_monitor = monitor
        self.force_next_full = False

        if self.proto < 2:
            # Legacy v1 single-rect format
            box = (0, 0, *image.size)
            if not needs_full:
                bounds = ImageChops.difference(self.previous, image).getbbox()
                if bounds is None:
                    return None
                box = _align_rect(bounds, image.width, image.height)
            buf = BytesIO()
            buf.write(
                HEADER_V1.pack(
                    *image.size,
                    monitor.width,
                    monitor.height,
                    monitor.id,
                    box[0],
                    box[1],
                )
            )
            region = image if box == (0, 0, *image.size) else image.crop(box)
            buf.write(self._encode_patch(region, quality, crisp=False))
            self.previous = image
            self.geometry = geometry
            self.last_motion_at = now
            return buf.getvalue(), self._next_seq(), False

        # Protocol v2 multi-rect encoding
        if needs_full:
            rects = [(0, 0, image.width, image.height)]
            is_full = True
        else:
            rects = find_dirty_rects(self.previous, image)
            if not rects:
                return None
            is_full = len(rects) == 1 and rects[0] == (0, 0, image.width, image.height)

        self.previous = image
        self.geometry = geometry
        self.last_motion_at = now

        # Queue crisp refinement if we encoded at low quality or fast NEAREST scaling
        if use_fast_resize or quality < 58:
            if is_full:
                self.pending_crisp_full = True
                self.pending_crisp_rects.clear()
            elif not self.pending_crisp_full:
                self.pending_crisp_rects.extend(rects)
                if len(self.pending_crisp_rects) > 16:
                    self.pending_crisp_rects = _merge_rects(self.pending_crisp_rects, max_rects=8)

        data, seq = self._pack_v2(
            image,
            monitor,
            rects,
            quality,
            is_full=is_full,
            is_crisp=False,
        )
        return data, seq, False


class AdaptiveQuality:
    """Bandwidth- and RTT-aware tier controller (6 tiers, fast downshift, smooth upshift)."""

    def __init__(self, level: int = 2):
        self.level = max(0, min(level, len(AUTO) - 1))
        self.fast = 0
        self.ema_rtt = 0.08
        self.ema_bps = 800_000.0  # bytes/sec estimate

    def feedback(self, seconds: float, size: int) -> None:
        if seconds <= 0:
            return
        self.ema_rtt = self.ema_rtt * 0.65 + seconds * 0.35
        if size >= 4096:
            inst_bps = size / max(seconds, 0.005)
            self.ema_bps = self.ema_bps * 0.70 + inst_bps * 0.30

        # Immediate downshift on latency spikes so slow/jittery cellular never stalls.
        if seconds > 0.55 and self.level > 0:
            self.level = max(0, self.level - 2)
            self.fast = 0
            return
        if (seconds > 0.28 or (size >= 6144 and self.ema_bps < 110_000)) and self.level > 0:
            self.level = max(0, self.level - 1)
            self.fast = 0
            return

        # Smooth upshift when significant frames land quickly with healthy throughput.
        if size >= 6144:
            if seconds < 0.12 and self.ema_rtt < 0.14:
                self.fast += 1
                if self.fast >= 4:
                    self.level = min(len(AUTO) - 1, self.level + 1)
                    self.fast = 0
            else:
                self.fast = 0

    def max_in_flight(self) -> int:
        # Allow deeper pipelining on snappy links; keep tight backpressure on slow links.
        if self.ema_rtt < 0.09:
            return 3
        if self.ema_rtt < 0.22:
            return 2
        return 1
