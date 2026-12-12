-- From repository root: lua tools/tests/navigation_autorun_secure.lua
-- WoW Forever 1.60.1 marks ToggleAutoRun() and TurnLeftStart()/TurnRightStart() as
-- Blizzard-only protected functions (calling them from Lua raises ADDON_ACTION_FORBIDDEN).
-- Navigation.lua must never call ToggleAutoRun or FlipCameraYaw; it binds legal Blizzard
-- override actions (TOGGLEAUTORUN, TURNLEFT, TURNRIGHT) and signals the launcher over the
-- WFP_NavAssistRequest pixel strip.
local function read(path)
    local f = assert(io.open(path, "rb"))
    local src = f:read("*a")
    f:close()
    return src
end

local function stripComments(src)
    local out = {}
    for line in src:gmatch("[^\r\n]+") do
        out[#out + 1] = line:gsub("%-%-.*$", "")
    end
    return table.concat(out, "\n")
end

local nav = read("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")
local navCode = stripComments(nav)
assert(nav:sub(1, 3) ~= "\239\187\191", "Navigation.lua must not have UTF-8 BOM")
assert(not nav:find("pcall(ToggleAutoRun)", 1, true),
    "Navigation.lua must not call ToggleAutoRun() from Lua (raises ADDON_ACTION_FORBIDDEN)")
assert(not navCode:find("ToggleAutoRun(", 1, true), "Navigation.lua must not call ToggleAutoRun(")
assert(not navCode:find("TurnLeftStart", 1, true) and not navCode:find("TurnRightStart", 1, true),
    "Navigation.lua must not call TurnLeftStart/TurnRightStart")
assert(not nav:find("pcall(FlipCameraYaw", 1, true),
    "FlipCameraYaw only orbits the camera and does not turn the character during auto-run")
assert(not navCode:find("SetBinding(", 1, true), "Navigation.lua must only use SetOverrideBinding*")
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
assert(nav:find("holdStop = false", 1, true), "stop paths must clear holdStop = false")
assert(nav:find("WFP_NavObstacles", 1, true), "Navigation.lua must integrate WFP_NavObstacles")
assert(nav:find("planDetour", 1, true), "Navigation.lua must invoke OBS.planDetour on stall")
assert(nav:find("stampContact", 1, true), "Navigation.lua must support stampContact")

local stopStart = nav:find("stopFollow%s*=%s*function%s*%(")
assert(stopStart, "stopFollow definition required")
local stopEnd = nav:find("\r?\nend\r?\n", stopStart)
assert(stopEnd, "stopFollow end required")
local stopBody = nav:sub(stopStart, stopEnd)
assert(stopBody:find("hud:Hide()", 1, true), "stopFollow must auto-hide HUD")
assert(stopBody:find("holdStop = false", 1, true), "stopFollow must clear holdStop = false")
assert(stopBody:find("userHid = true", 1, true), "stopFollow must set userHid = true")
assert(stopBody:find('"OFF"', 1, true), "stopFollow must reset state to OFF")

local toc = read("app/src/main/assets/bundled-addons/WFP_NavigationAssist/WFP_NavigationAssist.toc")
local tocFiles = {}
for line in toc:gmatch("[^\r\n]+") do
    local t = line:match("^%s*(.-)%s*$")
    if t ~= "" and t:sub(1, 1) ~= "#" then
        tocFiles[#tocFiles + 1] = t
    end
end
assert(#tocFiles == 3 and tocFiles[1] == "Geometry.lua" and tocFiles[2] == "Obstacles.lua" and tocFiles[3] == "Navigation.lua",
    "WFP_NavigationAssist.toc must load Geometry.lua, Obstacles.lua, Navigation.lua in order")

local obs = read("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Obstacles.lua")
assert(obs:sub(1, 3) ~= "\239\187\191", "Obstacles.lua must not have UTF-8 BOM")
assert(not obs:find("ToggleAutoRun", 1, true), "Obstacles.lua must not reference ToggleAutoRun")
assert(not obs:find("TurnLeftStart", 1, true) and not obs:find("TurnRightStart", 1, true),
    "Obstacles.lua must not reference TurnLeftStart/TurnRightStart")
assert(not obs:find("FlipCameraYaw", 1, true), "Obstacles.lua must not reference FlipCameraYaw")
assert(not obs:find("SetBinding(", 1, true), "Obstacles.lua must not call SetBinding(")
assert(obs:find("LoadAddOn", 1, true) and obs:find("IsAddOnLoaded", 1, true),
    "Obstacles.lua must support C_AddOns and legacy LoadAddOn/IsAddOnLoaded")
assert(obs:find("MAX_REGIONS%s*=%s*2"), "Obstacles.lua must bound region LRU to MAX_REGIONS = 2")
assert(obs:find("MAX_CHUNKS%s*=%s*8"), "Obstacles.lua must bound micro-chunk LRU to MAX_CHUNKS = 8")
assert(obs:find("WFP_NavObstacles", 1, true), "Obstacles.lua must export WFP_NavObstacles")
assert(obs:find("stampContact", 1, true), "Obstacles.lua must expose stampContact")
assert(obs:find("planDetour", 1, true), "Obstacles.lua must expose planDetour")

local navObsPacks = {
    "WFP_NavObs_0_3_3", "WFP_NavObs_0_3_4", "WFP_NavObs_0_3_5", "WFP_NavObs_0_3_6", "WFP_NavObs_0_3_7",
    "WFP_NavObs_0_4_2", "WFP_NavObs_0_4_3", "WFP_NavObs_0_4_4", "WFP_NavObs_0_4_5", "WFP_NavObs_0_4_6", "WFP_NavObs_0_4_7",
    "WFP_NavObs_0_5_2", "WFP_NavObs_0_5_3", "WFP_NavObs_0_5_4", "WFP_NavObs_0_5_5", "WFP_NavObs_0_5_6",
    "WFP_NavObs_1_0_0",
    "WFP_NavObs_1_3_1", "WFP_NavObs_1_3_2", "WFP_NavObs_1_3_3", "WFP_NavObs_1_3_4", "WFP_NavObs_1_3_5", "WFP_NavObs_1_3_6",
    "WFP_NavObs_1_4_1", "WFP_NavObs_1_4_2", "WFP_NavObs_1_4_3", "WFP_NavObs_1_4_4", "WFP_NavObs_1_4_5", "WFP_NavObs_1_4_6",
    "WFP_NavObs_1_5_1", "WFP_NavObs_1_5_2", "WFP_NavObs_1_5_3", "WFP_NavObs_1_5_4", "WFP_NavObs_1_5_5", "WFP_NavObs_1_5_6",
    "WFP_NavObs_1_6_2",
    "WFP_NavObs_2991_3_2", "WFP_NavObs_2991_3_3",
}
for _, pack in ipairs(navObsPacks) do
    local data = read("app/src/main/assets/bundled-addons/" .. pack .. "/Data.lua")
    assert(data:sub(1, 3) ~= "\239\187\191", pack .. "/Data.lua must not have UTF-8 BOM")
    local tileCount = 0
    for line in data:gmatch("[^\r\n]+") do
        local rle = line:match('^%s*%[%d+%]%s*=%s*"([^"]*)"%s*,?%s*$')
        if rle then
            tileCount = tileCount + 1
            assert(not rle:find("-", 1, true), pack .. "/Data.lua RLE must not contain '-'")
            assert(rle:match("^[0-9A-Za-z%+%$%.%!%;%*]*$"), pack .. "/Data.lua RLE has invalid character")
        else
            assert(not line:match("^%s*%[%d+%]"), pack .. "/Data.lua tile entry must be single-line")
        end
    end
    assert(tileCount > 0, pack .. "/Data.lua must contain at least 1 tile")
end

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, -22)', 1, true),
    "badge color-code must sit under the number, not on the glyph")
assert(not bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, 0)', 1, true),
    "badge marker must not cover the number at the badge centre")

print("navigation_autorun_secure ok")
