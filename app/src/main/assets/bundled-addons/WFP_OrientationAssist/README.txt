WFP_OrientationAssist — in-game resolution flip for portrait ↔ landscape.

The launcher rewrites Constants.lua on every launch with both target sizes, then
injects ALT-CTRL-SHIFT-F10 (landscape) or ALT-CTRL-SHIFT-INSERT (portrait) after
resizing the Android layout / X desktop. The secure OnClick calls SetCVar for
gxFullscreenResolution and gxWindowedResolution and RestartGx so the graphics
engine restarts without a logout.

F10 is unused by raid marks (F1–F9) and navigation assist (F11/F12).
INSERT is likewise unused by those override chords.
