Gamepad Cursor Fix (WoW Forever)
================================

For keypads with an analog stick (like the HORI FFXIV keypad or an Azeron)
that WoW detects as a gamepad. You keep smooth analog movement, and the addon
turns off every game setting that lets the gamepad take over your mouse.

- Esc works on the first press while you're moving with the stick
  (closes bags/windows, or opens the main menu).
- The gamepad cursor modes and cursor-centering settings are forced off.

Known game bug
--------------
In WoW Forever the cursor can still hide and reappear at the center of the
screen after you move with the stick, even with every centering setting off.
That is a bug in the game itself. Version 1.5 adds two experiments against
it. Both are OFF until you turn them on, and both are saved:

/padfix look      While the stick is in use the game can get stuck in
                  "mouselook" (camera mode, cursor hidden) with no mouse
                  button held. This ends that mouselook as soon as it sees it.
/padfix restore   When the game parks the cursor at the center and you move
                  the mouse again, this moves the cursor back to where you
                  left it. The first time, the cursor may flicker for a
                  moment while the addon works out how to place it.

Try "look" first. If the cursor still ends up in the center, turn on
"restore" as well. If the game refuses either one, the addon says so in chat
and turns it off again.

Install
-------
Unzip into your WoW Forever AddOns folder so you end up with:

  ...\Interface\AddOns\GamepadCursorFix\GamepadCursorFix.toc

(Watch out for a doubled GamepadCursorFix\GamepadCursorFix folder.)

Leave the in-game "Enable Gamepad UI" option off, and keep your keypad's
stick set to Left Stick in its software.

Commands
--------
/padfix           Re-apply the settings and show status
/padfix esc       Turn the Esc fix on/off (saved between sessions)
/padfix look      Experiment: end stuck mouselook (see above)
/padfix restore   Experiment: put the cursor back after it's centered
/padfix watch     Troubleshooting: report what was happening whenever the
                  cursor snaps to the center, comes back there, or jumps
/padfix probe     Troubleshooting: show what this game version supports
/padfix list      Troubleshooting: list the game's gamepad and cursor settings

Notes
-----
The Esc fix doesn't run in combat, because WoW limits what addons can do with
windows during a fight.
