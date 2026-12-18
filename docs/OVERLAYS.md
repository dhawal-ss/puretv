# Overlay and capture software

The NVIDIA overlay (Alt+Z, Instant Replay), Discord's and Steam's overlays, the Xbox Game Bar,
RivaTuner and MSI Afterburner, OBS's game capture, Overwolf and ReShade all work by putting a DLL
into every program that draws with Direct3D, OpenGL or Vulkan and hooking the call that shows a
frame. On the PC this was checked on, `nvspcap64.dll` (NVIDIA's capture hook) is loaded into
PureTV as soon as the window exists.

PureTV has several swap chains for those hooks to sit on: the window's own (Skia, Direct3D 12 by
default), one per libVLC or mpv video, and the transparent controls window over the video. Most
people never notice. When something is off, Settings > Compatibility is where to look:

- It lists the overlays actually hooked into PureTV right now (read from the process, not guessed).
- **Interface drawing** (Automatic, Direct3D, OpenGL, Software): how the window itself is drawn.
  OpenGL takes the Direct3D 12 swap chain out of the picture (checked: the app then loads OpenGL
  and no Direct3D 12). Applies after a restart.
- **Video output** (Automatic, Compatible): Compatible asks VLC for the older Direct3D 9 output and
  mpv for non-flip presentation, which capture software hooks more reliably. It is slower, and
  VLC keeps Direct3D 11 when RTX Video is on, since that needs it. Applies after a restart.

"Report a problem" includes the overlay list and these two choices.

What was not reproduced: an actual flicker, stall or crash caused by an overlay. The hook is there;
what it does to a given PC and driver needs someone who sees the problem to try the options above.
