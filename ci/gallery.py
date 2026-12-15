"""Only the disposable emulator's synthetic screens enter this contact sheet."""
from pathlib import Path
from PIL import Image

for folder in sorted(Path("screens").glob("*dpi")):
    frames = sorted(folder.glob("*.png"))
    if not frames:
        continue
    gallery = Image.new("RGB", (5*154, ((len(frames)+4)//5)*338), "#45494b")
    for i, file in enumerate(frames):
        shot = Image.open(file)
        shot.thumbnail((150,334))
        gallery.paste(shot,(i%5*154,i//5*338))
    gallery.save(folder/"overview.jpg",quality=90)
