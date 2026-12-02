"""Renders the banner at the top of the README (docs/images/banner.png): the wordmark
from the Android TV banner, the P mark standing in for the first letter of "PureTV",
on the icon's violet, with rounded corners. Drawn at 2x so it stays sharp on
high-density screens. Needs Google Chrome (headless) and ImageMagick 7 (`magick`)."""
import pathlib, subprocess, tempfile
from brand import P_BODY, P_ONLY_BOX

W, H, SCALE = 900, 250, 2
FONT_SIZE = 108
GAP = 6
OVERSHOOT = 0.045   # same as the TV banner: the round P overshoots the capital height
RADIUS = 28

ROOT = pathlib.Path(__file__).resolve().parents[2]
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
FONT = ROOT / "app-windows/src/main/resources/fonts/PureTvSansDisplay-ExtraBold.ttf"
OUT = ROOT / "docs/images/banner.png"

x0, y0, x1, y1 = P_ONLY_BOX
glyph = (f'<svg id="p" viewBox="{x0} {y0} {x1-x0} {y1-y0}" height="80">'
         f'<path fill="#fff" fill-rule="evenodd" d="{P_BODY}"/></svg>')
html = f'''<html><head><style>
@font-face{{font-family:PTV;src:url("{FONT.as_uri()}")}}
html,body{{margin:0;width:{W}px;height:{H}px;overflow:hidden;background:transparent}}
.b{{width:{W}px;height:{H}px;border-radius:{RADIUS}px;overflow:hidden;position:relative;
 display:flex;align-items:center;justify-content:center;
 background:radial-gradient(ellipse 70% 120% at 22% 0%,rgba(255,255,255,.26),rgba(255,255,255,0) 60%),
            radial-gradient(ellipse 60% 90% at 100% 100%,rgba(30,6,90,.35),rgba(30,6,90,0) 70%),
            linear-gradient(160deg,#A472FF,#7B3FF2 50%,#5420C9)}}
.w{{display:flex;align-items:baseline;filter:drop-shadow(0 8px 12px rgba(42,10,107,.45));margin-top:8px}}
.t{{font-family:PTV;font-size:{FONT_SIZE}px;color:#fff;letter-spacing:-2px;line-height:1}}
#p{{margin-right:{GAP}px}}
</style></head><body><div class="b"><div class="w">{glyph}<div class="t">ureTV</div></div></div>
<script>document.fonts.load("{FONT_SIZE}px PTV").then(() => {{
  const c = document.createElement("canvas").getContext("2d"); c.font = "{FONT_SIZE}px PTV";
  const cap = c.measureText("T").actualBoundingBoxAscent, p = document.getElementById("p");
  p.setAttribute("height", cap * (1 + 2 * {OVERSHOOT}));
  p.style.transform = `translateY(${{cap * {OVERSHOOT}}}px)`;
}});</script></body></html>'''

with tempfile.TemporaryDirectory() as tmp:
    page = pathlib.Path(tmp) / "banner.html"; page.write_text(html)
    shot = pathlib.Path(tmp) / "banner.png"
    subprocess.run([CHROME, "--headless=old", "--disable-gpu", "--hide-scrollbars",
                    f"--force-device-scale-factor={SCALE}", "--allow-file-access-from-files",
                    "--virtual-time-budget=4000", "--default-background-color=00000000",
                    f"--window-size={W},{H}", f"--screenshot={shot}", page.as_uri()],
                   check=True, capture_output=True)
    subprocess.run(["magick", str(shot), "-strip", f"PNG32:{OUT}"], check=True)
print(f"wrote {OUT.relative_to(ROOT)}")
