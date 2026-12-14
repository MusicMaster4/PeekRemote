from __future__ import annotations

import platform
import threading
from dataclasses import dataclass
from datetime import datetime
from io import BytesIO

from PIL import Image, ImageGrab

try:
    import mss

    _MSS_OK = True
except Exception:  # pragma: no cover - optional fast path
    _MSS_OK = False

# Thread-local mss handle avoids creating/destroying GDI DCs and bitmaps on
# every frame (drops Windows capture time from ~110ms to ~27-32ms).
_MSS_LOCAL = threading.local()
_MONITORS_CACHE: list["Monitor"] = []
_MONITORS_CACHE_AT = 0.0


def _get_mss():
    sct = getattr(_MSS_LOCAL, "sct", None)
    if sct is None:
        sct = mss.mss()
        _MSS_LOCAL.sct = sct
    return sct


def _reset_mss() -> None:
    sct = getattr(_MSS_LOCAL, "sct", None)
    if sct is not None:
        try:
            sct.close()
        except Exception:
            pass
        _MSS_LOCAL.sct = None


@dataclass(frozen=True)
class Screenshot:
    data: bytes
    filename: str
    timestamp: datetime
    width: int
    height: int
    media_type: str
    monitor_id: int
    monitor_left: int
    monitor_top: int
    monitor_width: int
    monitor_height: int


@dataclass(frozen=True)
class Monitor:
    id: int
    left: int
    top: int
    width: int
    height: int
    primary: bool = False


def _monitors_mss() -> list[Monitor]:
    if not _MSS_OK:
        return []
    for attempt in range(2):
        try:
            sct = _get_mss()
            monitors = []
            for index, raw in enumerate(sct.monitors[1:], start=1):
                monitors.append(
                    Monitor(
                        id=index,
                        left=int(raw["left"]),
                        top=int(raw["top"]),
                        width=int(raw["width"]),
                        height=int(raw["height"]),
                        primary=index == 1,
                    )
                )
            return monitors
        except Exception:
            _reset_mss()
            if attempt == 1:
                return []
    return []


def list_monitors() -> list[Monitor]:
    monitors = _monitors_mss()
    if monitors:
        return monitors
    image = ImageGrab.grab()
    width, height = image.size
    return [Monitor(id=1, left=0, top=0, width=width, height=height, primary=True)]


def monitor_for_id(monitor_id: int | None = None) -> Monitor:
    monitors = list_monitors()
    if not monitors:
        return Monitor(id=1, left=0, top=0, width=0, height=0, primary=True)
    if monitor_id is not None:
        for monitor in monitors:
            if monitor.id == monitor_id:
                return monitor
    return monitors[0]


def _privacy_capture_enabled() -> bool:
    if platform.system() != "Windows":
        return False
    try:
        from . import privacy

        return bool(privacy.state().enabled)
    except Exception:
        return False


def _grab_imagegrab_monitor(monitor_id: int | None = None) -> tuple[Image.Image, Monitor]:
    monitor = monitor_for_id(monitor_id)
    bbox = (
        monitor.left,
        monitor.top,
        monitor.left + monitor.width,
        monitor.top + monitor.height,
    )
    image = ImageGrab.grab(
        bbox=bbox,
        include_layered_windows=False,
        all_screens=True,
    )
    if image.mode != "RGB":
        image = image.convert("RGB")
    return image, monitor


def grab_raw(monitor_id: int | None = None) -> tuple[bytes | None, Image.Image | None, tuple[int, int], Monitor]:
    """Fast capture returning raw BGRX bytes when mss is used so callers can
    short-circuit identical frames in C before doing RGB conversion or resize.

    Returns (raw_bgrx_or_none, pil_rgb_or_none, (width, height), monitor).
    """
    if _privacy_capture_enabled():
        try:
            image, monitor = _grab_imagegrab_monitor(monitor_id)
            return None, image, image.size, monitor
        except Exception:
            pass

    if _MSS_OK:
        for attempt in range(2):
            try:
                sct = _get_mss()
                index = monitor_id if monitor_id and 0 < monitor_id < len(sct.monitors) else 1
                if index >= len(sct.monitors):
                    index = 1
                raw = sct.monitors[index] if len(sct.monitors) > 1 else sct.monitors[0]
                shot = sct.grab(raw)
                monitor = Monitor(
                    id=index if len(sct.monitors) > 1 else 1,
                    left=int(raw["left"]),
                    top=int(raw["top"]),
                    width=int(raw["width"]),
                    height=int(raw["height"]),
                    primary=index == 1,
                )
                return shot.raw, None, shot.size, monitor
            except Exception:
                _reset_mss()
                if attempt == 1:
                    break

    image = ImageGrab.grab()
    if image.mode != "RGB":
        image = image.convert("RGB")
    return None, image, image.size, Monitor(id=1, left=0, top=0, width=image.size[0], height=image.size[1], primary=True)


def _grab_image(monitor_id: int | None = None) -> tuple[Image.Image, Monitor]:
    raw_bytes, image, size, monitor = grab_raw(monitor_id)
    if image is not None:
        return image, monitor
    return Image.frombytes("RGB", size, raw_bytes, "raw", "BGRX"), monitor


def _normalize_format(image_format: str) -> tuple[str, str, str]:
    fmt = image_format.strip().lower()
    if fmt in {"jpg", "jpeg"}:
        return "JPEG", "jpg", "image/jpeg"
    if fmt == "webp":
        return "WEBP", "webp", "image/webp"
    return "PNG", "png", "image/png"


def resize_image(image: Image.Image, max_width: int | None, *, fast: bool = False) -> Image.Image:
    if not max_width or image.width <= max_width:
        return image
    size = (max_width, max(1, round(image.height * max_width / image.width)))
    if fast:
        return image.resize(size, Image.Resampling.NEAREST)
    return image.resize(size, Image.Resampling.BILINEAR, reducing_gap=1.5)


def grab_resized(monitor_id: int | None, max_width: int | None, *, fast: bool = False):
    image, monitor = _grab_image(monitor_id)
    return resize_image(image, max_width, fast=fast), monitor


def capture_screen(
    *,
    image_format: str = "jpeg",
    quality: int = 72,
    max_width: int | None = None,
    monitor_id: int | None = None,
) -> Screenshot:
    timestamp = datetime.now()
    image, monitor = grab_resized(monitor_id, max_width, fast=False)
    width, height = image.size

    fmt, extension, media_type = _normalize_format(image_format)
    if fmt in {"JPEG", "WEBP"} and image.mode != "RGB":
        image = image.convert("RGB")

    buffer = BytesIO()
    if fmt == "PNG":
        image.save(buffer, fmt, compress_level=3)
    elif fmt == "JPEG":
        image.save(
            buffer,
            fmt,
            quality=max(1, min(int(quality), 95)),
            optimize=False,
            subsampling=2 if quality < 70 else 1,
        )
    else:
        image.save(buffer, fmt, quality=max(1, min(int(quality), 95)), method=0)

    return Screenshot(
        data=buffer.getvalue(),
        filename=f"screenshot_{timestamp.strftime('%Y%m%d_%H%M%S')}.{extension}",
        timestamp=timestamp,
        width=width,
        height=height,
        media_type=media_type,
        monitor_id=monitor.id,
        monitor_left=monitor.left,
        monitor_top=monitor.top,
        monitor_width=monitor.width,
        monitor_height=monitor.height,
    )
