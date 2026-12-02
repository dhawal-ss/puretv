# The PureTV mark, in a 1024 design space. One source for every platform.
P_BODY = ("M262 300Q262 244 318 244H520A166 166 0 0 1 520 576H374V724Q374 780 318 780Q262 780 262 724Z"
          "M470 334L470 486Q470 504 486 495L606 425Q620 416 606 407L486 337Q470 326 470 334Z")
TV = "M560 640V744Q560 782 596 782M528 676H616M664 676L716 784L768 676"
TV_W = 56
# Optical centre: the glyph's box is x 262..796, y 244..810.
DX, DY = -17, -15
P_ONLY_BOX = (262, 244, 686, 780)   # P with play, without tv
FULL_BOX = (262, 244, 796, 810)

def glyph_svg(fill="#fff", shadow=True, tv=True):
    f = ' filter="url(#sh)"' if shadow else ""
    t = (f'<path fill="none" stroke="{fill}" stroke-linecap="round" stroke-linejoin="round" '
         f'stroke-width="{TV_W}" d="{TV}"/>') if tv else ""
    return f'<g{f}><path fill="{fill}" fill-rule="evenodd" d="{P_BODY}"/>{t}</g>'

DEFS = '''<defs>
<linearGradient id="bg" x1="0" y1="0" x2="0" y2="1">
  <stop offset="0" stop-color="#A472FF"/><stop offset=".55" stop-color="#7B3FF2"/><stop offset="1" stop-color="#5420C9"/></linearGradient>
<radialGradient id="glow" cx=".3" cy=".12" r=".85">
  <stop offset="0" stop-color="#fff" stop-opacity=".28"/><stop offset=".6" stop-color="#fff" stop-opacity="0"/></radialGradient>
<filter id="sh" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="14" stdDeviation="18" flood-color="#2A0A6B" flood-opacity=".45"/></filter>
<filter id="outer" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="10" stdDeviation="14" flood-color="#000" flood-opacity=".30"/></filter>
</defs>'''

def icon_svg(diameter=1024, tv=True, outer_shadow=False):
    """Circle icon on a 1024 canvas; diameter < 1024 leaves a margin (macOS)."""
    s = diameter / 1024
    off = (1024 - diameter) / 2
    if tv:
        gx, gy = DX, DY
    else:  # centre the P on its own
        x0, y0, x1, y1 = P_ONLY_BOX
        gx, gy = 512 - (x0 + x1) / 2, 512 - (y0 + y1) / 2 - 6
    os_ = ' filter="url(#outer)"' if outer_shadow else ""
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024">{DEFS}
<g transform="translate({off} {off}) scale({s})">
<g{os_}><circle cx="512" cy="512" r="512" fill="url(#bg)"/></g><circle cx="512" cy="512" r="512" fill="url(#glow)"/>
<g transform="translate({gx} {gy})">{glyph_svg(tv=tv)}</g></g></svg>'''
