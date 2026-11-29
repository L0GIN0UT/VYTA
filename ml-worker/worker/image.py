"""Image preparation: orientation fix, downscale, EXIF strip, JPEG re-encode."""

from __future__ import annotations

import io

from PIL import Image, ImageOps, UnidentifiedImageError


class ImageError(ValueError):
    """Input is not a decodable image."""


def prepare_image(data: bytes, max_side_px: int = 1024, quality: int = 85) -> bytes:
    try:
        with Image.open(io.BytesIO(data)) as img:
            img.load()
            rotated = ImageOps.exif_transpose(img)
            out = rotated.convert("RGB")
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError) as e:
        raise ImageError(f"cannot decode image: {e}") from e
    out.thumbnail((max_side_px, max_side_px), Image.Resampling.LANCZOS)
    buf = io.BytesIO()
    out.save(buf, format="JPEG", quality=quality)  # no exif= -> metadata dropped
    return buf.getvalue()
