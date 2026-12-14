"""Only the disposable emulator's synthetic screens enter this contact sheet."""
import base64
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
    if folder.name in ("420dpi","480dpi"):
        gallery.save("/tmp/check.jpg",quality=68)
        data=base64.b64encode(Path("/tmp/check.jpg").read_bytes()).decode()
        for start in range(0,len(data),3000):
            print("REVIEWFRAME"+folder.name+" "+data[start:start+3000])
