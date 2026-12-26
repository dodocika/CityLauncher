"""Render design/assets/car.svg into the two PNG layers the app uses (needs Microsoft Edge)."""
import pathlib, re, subprocess, tempfile
root = pathlib.Path(__file__).resolve().parent.parent
svg = (root / "design/assets/car.svg").read_text(encoding="utf-8")
out = root / "app/src/main/res/drawable-nodpi"
edge = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
head, *body, tail = svg.split("\n")
accent = [l for l in body if "var(--a" in l]
assert accent, "no themed shapes found"
layers = {
    "car_body": [l for l in body if "var(--a" not in l],
    "car_accent": [re.sub(r"var\(--a,#\w+\)", "#fff", l) for l in accent],
}
_, _, vw, vh = map(float, re.search(r'viewBox="([^"]+)"', head).group(1).split())
W = 1290  # 1.5 times the size on screen
H = round(W * vh / vw)
with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as t:
    for name, lines in layers.items():
        page = pathlib.Path(t, name + ".html")
        page.write_text("<style>body{margin:0}svg{display:block;width:%dpx;height:%dpx}</style>" % (W, H) + "\n".join([head, *lines, tail]), encoding="utf-8")
        subprocess.run([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--default-background-color=00000000",
                        f"--user-data-dir={t}/edge", f"--window-size={W},{H}", f"--screenshot={out / (name + '.png')}", page.as_uri()],
                       check=True, capture_output=True)
        print(name, (out / (name + ".png")).stat().st_size)
