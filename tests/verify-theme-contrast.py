"""Regression bound for the reading veil at maximum glass-shader output.

Read the palette and AA-independent central veil directly from production source.
Use linear-light blending (conservatively brighter than default sRGB Canvas).
This does not test font rendering, responsive layout, or margin pixels; inspect
actual emulator screenshots separately.
"""
import pathlib
import re

src = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/java/dev/keybound/app"
decor = (src / "GothicDecor.java").read_text()
palette = (src / "KeyboundPalette.java").read_text()

def rgb(hex_value):
    return tuple(int(hex_value[i:i + 2], 16) / 255 for i in (0, 2, 4))

def linear(v):
    return v / 12.92 if v <= .04045 else ((v + .055) / 1.055) ** 2.4

weights = (.2126, .7152, .0722)
def luminance(value):
    return sum(w * linear(x) for w, x in zip(weights, rgb(value)))

matte = re.search(r"int matte=0x([0-9a-fA-F]{8})", decor)[1]
alpha = int(matte[:2], 16) / 255
max_channel = float(re.search(r"clamp\(color \* vignette, 0\.0, (\.[0-9]+)\)", decor)[1])
worst_luma = alpha * luminance(matte[2:]) + (1 - alpha) * linear(max_channel)
for role in ("TEXT", "MUTED", "BRASS"):
    color = re.search(rf"\b{role}=0xff([0-9a-fA-F]{{6}})", palette)[1]
    contrast = (luminance(color) + .05) / (worst_luma + .05)
    print(f"{role}: worst-case reading-field contrast {contrast:.2f}:1")
    assert contrast >= 4.5, f"{role} reading field below 4.5:1"
