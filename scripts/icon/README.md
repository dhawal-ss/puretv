# The PureTV icon

One drawing, every platform. `brand.py` holds the mark: a "P" whose bowl is a play
button, with a small "tv" under it, on a violet circle. `puretv-icon.svg` is the full
icon at 1024 px, for reference and for anywhere else it's needed (store pages, the site).

- `python3 android.py` writes the phone and TV launcher layers (foreground, background,
  monochrome) and the notification icon as vector drawables.
- `python3 readme.py` writes the banner at the top of the repo README.
- `python3 desktop_and_tv.py` writes the desktop `.ico`, `.icns` and `.png`, the window
  and tray icons, and the Android TV banner. It needs Google Chrome, ImageMagick 7 and,
  for the `.icns`, macOS.

At 24 px and under (the Windows tray, small list views, the status bar) the "tv" can't
be read, so those sizes show the "P" alone. The in-app marks use the same path data
from `core/.../brand/PureTvMark.kt`; keep it in step with `brand.py`.
