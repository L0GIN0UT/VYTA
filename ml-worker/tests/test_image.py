import io

import pytest
from PIL import Image

from worker.image import ImageError, prepare_image


def _jpeg_with_exif(size: tuple[int, int], orientation: int | None = None) -> bytes:
    img = Image.new("RGB", size, (200, 30, 30))
    exif = Image.Exif()
    exif[0x010F] = "TestMake"  # Make
    exif[0x0132] = "2026:01:01 10:00:00"  # DateTime
    if orientation is not None:
        exif[0x0112] = orientation
    buf = io.BytesIO()
    img.save(buf, format="JPEG", exif=exif)
    return buf.getvalue()


def test_downscale_keeps_aspect() -> None:
    out = prepare_image(_jpeg_with_exif((3000, 1500)), max_side_px=1024)
    with Image.open(io.BytesIO(out)) as img:
        assert img.format == "JPEG"
        assert img.size == (1024, 512)


def test_small_image_not_upscaled() -> None:
    out = prepare_image(_jpeg_with_exif((200, 100)), max_side_px=1024)
    with Image.open(io.BytesIO(out)) as img:
        assert img.size == (200, 100)


def test_exif_stripped() -> None:
    src = _jpeg_with_exif((300, 200))
    with Image.open(io.BytesIO(src)) as img:
        assert len(img.getexif()) > 0
    out = prepare_image(src)
    with Image.open(io.BytesIO(out)) as img:
        assert len(img.getexif()) == 0
    assert b"TestMake" not in out


def test_orientation_applied_before_strip() -> None:
    out = prepare_image(_jpeg_with_exif((300, 200), orientation=6))
    with Image.open(io.BytesIO(out)) as img:
        assert img.size == (200, 300)


def test_png_with_alpha_converted() -> None:
    buf = io.BytesIO()
    Image.new("RGBA", (50, 50), (0, 0, 0, 0)).save(buf, format="PNG")
    out = prepare_image(buf.getvalue())
    with Image.open(io.BytesIO(out)) as img:
        assert img.mode == "RGB"


def test_garbage_raises() -> None:
    with pytest.raises(ImageError):
        prepare_image(b"not an image")
