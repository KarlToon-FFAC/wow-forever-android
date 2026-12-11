-- From repository root: lua tools/tests/navigation_autorun_secure.lua
-- WoW Forever 1.60.1 marks ToggleAutoRun() and TurnLeftStart()/TurnRightStart() as
-- Blizzard-only protected functions (calling them from Lua raises ADDON_ACTION_FORBIDDEN).
-- Navigation.lua must never call ToggleAutoRun or FlipCameraYaw; it binds legal Blizzard
-- override actions (TOGGLEAUTORUN, TURNLEFT, TURNRIGHT) and signals the launcher over the
-- WFP_NavAssistRequest pixel strip.
local function read(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return src
end

local nav = read("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")
assert(not nav:find("pcall(ToggleAutoRun)", 1, true),
    "Navigation.lua must not call ToggleAutoRun() from Lua (raises ADDON_ACTION_FORBIDDEN)")
assert(not nav:find("pcall(FlipCameraYaw", 1, true),
    "FlipCameraYaw only orbits the camera and does not turn the character during auto-run")
assert(nav:find("requestLauncher", 1, true), "addon must signal the launcher via pixel strip")
assert(nav:find("KIND_IDLE", 1, true) and nav:find("KIND_CLICK", 1, true) and nav:find("KIND_AUTORUN", 1, true) and nav:find("KIND_JUMP", 1, true))
assert(nav:find("KIND_TURN_LEFT", 1, true) and nav:find("KIND_TURN_RIGHT", 1, true))
assert(nav:find("KIND_LOOK_LEFT", 1, true) and nav:find("KIND_LOOK_RIGHT", 1, true))
assert(not nav:find("if (IsSwimming and IsSwimming())", 1, true), "swimming must continue navigating instead of triggering nonground abort")
assert(nav:find("updateUnstuck", 1, true), "3-stage obstacle bypass controller required")
assert(nav:find("routeCache", 1, true) and nav:find("OnRouteChanged", 1, true), "mobile CPU RouteApi cache required")
assert(nav:find("ALT-CTRL-SHIFT-F10", 1, true) and nav:find('"JUMP"', 1, true), "legal JUMP override chord required for obstacles and riverbanks")
assert(nav:find("IsMouselooking", 1, true), "addon must check mouselook state before turning")
assert(nav:find("SetGamePadFreeLook", 1, true), "addon must clear GamePad Freelook via SetGamePadFreeLook(false), not MouselookStop alone")
assert(nav:find('IsMouseButtonDown("RightButton")', 1, true), "KIND_LOOK must only fire when RightButton is physically held")
assert(nav:find("WFP_NavAssistRequest", 1, true), "pixel strip is the no-io request channel")
assert(nav:find('"TOPRIGHT", -18, -1', 1, true), "navStrip must stay well left of the soft-keyboard strip at -2")
assert(nav:find('hud:SetFrameStrata("MEDIUM")', 1, true), "HUD must stay at MEDIUM strata so chat input stays clickable")
assert(not nav:find("FALL_DEBOUNCE_SEC", 1, true), "jumping (IsFalling) must not trigger nonground abort")
assert(nav:find("SPEED_LOW_DEBOUNCE_SEC", 1, true), "speedLow must be debounced and ignore brief jump dips")
assert(not nav:find("PLAYER_REGEN_DISABLED", 1, true), "entering combat must not interrupt navigation")
assert(not nav:find("flags.speedUnreadable = true", 1, true), "combat secret GetUnitSpeed must fall back to world delta speed instead of aborting")
assert(nav:find("motionEst", 1, true), "world-coordinate velocity estimator required when GetUnitSpeed is secret in combat")
assert(nav:find('"AnyDown", "AnyUp"', 1, true), "toggle click target must accept both down and up CVar modes")
assert(nav:find("G.validJourney(api.Active(), journeyState, journey, isGhost, true)", 1, true), "combat journey state must be allowed during navigation")
assert(nav:find("ALT-CTRL-SHIFT-F12", 1, true))
assert(nav:find("ALT-CTRL-SHIFT-F11", 1, true))
assert(nav:find('TURN_LEFT_KEY = "LEFT"', 1, true))
assert(nav:find('TURN_RIGHT_KEY = "RIGHT"', 1, true))
assert(nav:find('"TOGGLEAUTORUN"', 1, true))
assert(nav:find('"TURNLEFT"', 1, true))
assert(nav:find('"TURNRIGHT"', 1, true))
assert(nav:find('state = "OFF"', 1, true))
assert(nav:find("userHid = true", 1, true))

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, -22)', 1, true),
    "badge color-code must sit under the number, not on the glyph")
assert(not bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, 0)', 1, true),
    "badge marker must not cover the number at the badge centre")

print("navigation_autorun_secure ok")
