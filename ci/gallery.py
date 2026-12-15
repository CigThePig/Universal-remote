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

    # Larger, curated previews for the release page. All original captures stay in the ZIP.
    picks = (["05-remote-dark", "08-apps", "08-power", "11-remote-light", "08-text", "09-settings"]
             if folder.name == "420dpi" else
             ["09-quick", "14-notification", "16-locked"])
    if all((folder / (name + ".png")).exists() for name in picks):
        preview = Image.new("RGB", (1224, 880 * (len(picks) // 3) + 16), "#222a32")
        for i, name in enumerate(picks):
            with Image.open(folder / (name + ".png")) as shot:
                shot.thumbnail((386, 864), Image.Resampling.LANCZOS)
                preview.paste(shot, (16 + 402 * (i % 3), 16 + 880 * (i // 3)))
        preview.save(folder / "preview.jpg", quality=94)
