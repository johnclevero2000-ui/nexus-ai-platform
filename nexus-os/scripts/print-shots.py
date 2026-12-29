"""Imprime capturas reducidas en base64: una línea «CAPTURA nombre datos» por imagen."""
import base64
import io
import pathlib
import sys

from PIL import Image

for path in sorted(pathlib.Path(sys.argv[1]).glob("*.png")):
    image = Image.open(path).convert("RGB")
    image.thumbnail((420, 940))
    out = io.BytesIO()
    image.save(out, "JPEG", quality=62)
    print("CAPTURA", path.stem, base64.b64encode(out.getvalue()).decode())
