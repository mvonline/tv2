"""Convert only the Gradle staging copies of station artwork to small WebP files."""
from pathlib import Path
import sys

import gi
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import GdkPixbuf
from PIL import Image

def convert(path):
    pix = GdkPixbuf.Pixbuf.new_from_file_at_scale(str(path), 384, 200, True)
    mode = "RGBA" if pix.get_has_alpha() else "RGB"
    image = Image.frombytes(mode, (pix.get_width(), pix.get_height()),
                            pix.get_pixels(), "raw", mode, pix.get_rowstride())
    bounds = image.getbbox()
    if bounds:
        image.crop(bounds).save(str(path) + ".webp", quality=90, method=3)
        path.unlink()

if __name__ == "__main__":
    for logo in Path(sys.argv[1]).glob("*.svg"):
        try:
            convert(logo)
        except Exception as error:
            print(f"Keeping {logo.name}: {error}", file=sys.stderr)
