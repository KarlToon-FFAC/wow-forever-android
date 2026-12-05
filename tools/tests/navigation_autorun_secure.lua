-- From repository root: lua tools/tests/navigation_autorun_secure.lua
-- ToggleAutoRun is protected. Only a hardware click on WFP_NavAssistToggle may call it.
local function read(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return src
end

local nav = read("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")
assert(nav:find('inHardwareToggle and type%(ToggleAutoRun%) == "function"', 1, false),
    "ToggleAutoRun must be gated on the WFP_NavAssistToggle hardware click")
assert(not nav:find('if type%(ToggleAutoRun%) == "function" and pcall%(ToggleAutoRun%)', 1, true),
    "unguarded pcall(ToggleAutoRun) would disable the addon from OnUpdate")
assert(nav:find("requestLauncher", 1, true), "insecure paths must signal the launcher")
assert(nav:find("KIND_CLICK", 1, true) and nav:find("KIND_NUMLOCK", 1, true))
assert(nav:find("WFP_NavAssistRequest", 1, true), "pixel strip is the no-io request channel")
assert(nav:find("NAV_OFFSET_X = 4, 64 * 4", 1, true) or nav:find("64 * 4", 1, true))
assert(not nav:find('button("跟随", 16, onToggle)', 1, true),
    "HUD 跟随 must not call onToggle directly (no io, no hardware ToggleAutoRun)")
assert(nav:find('requestLauncher(KIND_CLICK)', 1, true))
assert(nav:find("SetScript(\"OnClick\", function()", 1, true))
assert(nav:find("inHardwareToggle = true", 1, true))
assert(nav:find("inHardwareToggle = false", 1, true))
assert(nav:find("ALT-CTRL-SHIFT-F12", 1, true))
assert(nav:find('state = "OFF"', 1, true))
assert(nav:find("userHid = true", 1, true))
assert(nav:find("ALT-CTRL-SHIFT-F11", 1, true))
assert(nav:find("KIND_STEER", 1, true))
assert(nav:find("WFP_NavAssistSteer", 1, true))
assert(nav:find("requestLauncher(KIND_STEER)", 1, true))
local steerBtn = nav:find('CreateFrame("Button", "WFP_NavAssistSteer"', 1, true)
local yaw = nav:find("pcall(FlipCameraYaw, cmd)", 1, true)
assert(steerBtn and yaw and yaw > steerBtn, "FlipCameraYaw may only run on WFP_NavAssistSteer OnClick")
local steerFn = nav:find("local function steer(", 1, true)
local updateFn = nav:find("local function update(", 1, true)
assert(steerFn and updateFn and (not yaw or yaw < steerFn or yaw > updateFn),
    "FlipCameraYaw must not be called from steer()/OnUpdate")

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, -22)', 1, true),
    "badge color-code must sit under the number, not on the glyph")
assert(not bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, 0)', 1, true),
    "badge marker must not cover the number at the badge centre")

print("navigation_autorun_secure ok")
