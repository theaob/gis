"""Makes the icon files of the desktop programs from logo/icon.svg and logo/icon-small.svg.

Needs: pip install cairosvg pillow. Run it from the root of the repository after a change to these two files.
"""
import io
import cairosvg
from PIL import Image

LOGO = "logo"
DESKTOP = "prototype-desktop/icons"
WINDOW = "prototype-desktop/src/jvmMain/resources/icons"


def draw(size, part=1.0):
    """The icon in a square of [size] pixels, of which it fills [part]. Up to 32 pixels the logo in it is larger."""
    inner = round(size * part)
    file = f"{LOGO}/{'icon-small' if inner <= 32 else 'icon'}.svg"
    # Four times as large at first, for smoother edges.
    png = cairosvg.svg2png(url=file, output_width=inner * 4, output_height=inner * 4)
    icon = Image.open(io.BytesIO(png)).resize((inner, inner), Image.Resampling.LANCZOS)
    image = Image.new("RGBA", (size, size))
    image.paste(icon, ((size - inner) // 2, (size - inner) // 2))
    return image


for size in (16, 24, 32, 48, 64, 128, 256):
    draw(size).save(f"{WINDOW}/{size}.png", optimize=True)

draw(512).save(f"{DESKTOP}/linux.png", optimize=True)

sizes = [256, 128, 64, 48, 32, 24, 20, 16]
images = [draw(size) for size in sizes]
images[0].save(f"{DESKTOP}/windows.ico", sizes=[(size, size) for size in sizes], append_images=images[1:])

# On a Mac, icons leave a margin, so that they are as large as the others in the Dock.
images = [draw(size, 824 / 1024) for size in (1024, 512, 256, 128, 64, 32, 16)]
images[0].save(f"{DESKTOP}/macos.icns", append_images=images[1:])

# Phones and tablets round the corners themselves.
touch = Image.new("RGB", (180, 180), "#15465f")
icon = draw(180)
touch.paste(icon, (0, 0), icon)
touch.save(f"{LOGO}/icon-touch.png", optimize=True)
