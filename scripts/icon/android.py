import sys
from brand import *
R = sys.argv[1] if len(sys.argv) > 1 else str(__import__("pathlib").Path(__file__).resolve().parents[2])
S = 72/1024; T = 18
HDR = '<?xml version="1.0" encoding="utf-8"?>\n'
def glyph_paths(color, tv=True):
    out = f'''        <path
            android:fillColor="{color}"
            android:fillType="evenOdd"
            android:pathData="{P_BODY}" />'''
    if tv:
        out += f'''
        <path
            android:strokeColor="{color}"
            android:strokeWidth="{TV_W}"
            android:strokeLineCap="round"
            android:strokeLineJoin="round"
            android:pathData="{TV}" />'''
    return out

def layer(comment, color):
    return HDR + f'''<!--
{comment}
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- The mark is drawn in a 1024 design space (scratch source: the circle icon);
         72/1024 maps that circle onto the launcher's visible 72dp, centred. -->
    <group android:scaleX="{S}" android:scaleY="{S}" android:translateX="{T}" android:translateY="{T}">
      <group android:translateX="{DX}" android:translateY="{DY}">
{glyph_paths(color)}
      </group>
    </group>
</vector>
'''

FG = layer("""  Adaptive-icon FOREGROUND: the PureTV mark. A "P" whose bowl is a play button,
  with a small "tv" tucked under it. White on the purple background layer, and
  well inside the 66dp safe zone so no launcher mask clips it.""", "#FFFFFFFF")
MONO = layer("""  Adaptive-icon MONOCHROME layer (Android 13 themed icons): the same mark as the
  foreground, as a plain silhouette the launcher tints.""", "#FFFFFFFF")

BG = HDR + f'''<!--
  Adaptive-icon BACKGROUND: violet, lighter at the top, with a soft highlight up
  and to the left, the way light falls on a real button. Full 108dp canvas: the
  launcher masks it (a circle on most phones and TVs).
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0 h108 v108 h-108 z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="54" android:startY="18" android:endX="54" android:endY="90">
                <item android:offset="0" android:color="#FFA472FF" />
                <item android:offset="0.55" android:color="#FF7B3FF2" />
                <item android:offset="1" android:color="#FF5420C9" />
            </gradient>
        </aapt:attr>
    </path>
    <path android:pathData="M0,0 h108 v108 h-108 z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="39.6" android:centerY="26.6" android:gradientRadius="61.2">
                <item android:offset="0" android:color="#47FFFFFF" />
                <item android:offset="0.6" android:color="#00FFFFFF" />
                <item android:offset="1" android:color="#00FFFFFF" />
            </gradient>
        </aapt:attr>
    </path>
</vector>
'''
# Status-bar icon: the P with its play button alone, which still reads at 24dp.
x0,y0,x1,y1 = P_ONLY_BOX
s = 20/(y1-y0); tx = (24-(x1-x0)*s)/2 - x0*s; ty = 2 - y0*s
STAT = HDR + f'''<!--
  Notification icon: the PureTV "P" with its play button, without the "tv",
  which is too small to read in the status bar. A white silhouette; Android tints it.
-->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <group android:scaleX="{s:.6f}" android:scaleY="{s:.6f}" android:translateX="{tx:.4f}" android:translateY="{ty:.4f}">
{glyph_paths("#FFFFFFFF", tv=False)}
    </group>
</vector>
'''
for app in ("app-android", "app-tv"):
    d = f"{R}/{app}/src/main/res/drawable"
    open(f"{d}/ic_launcher_foreground.xml","w").write(FG)
    open(f"{d}/ic_launcher_monochrome.xml","w").write(MONO)
    open(f"{d}/ic_launcher_background.xml","w").write(BG)
open(f"{R}/app-android/src/main/res/drawable/ic_stat_puretv.xml","w").write(STAT)
print("ok")
