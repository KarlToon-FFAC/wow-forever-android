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
assert(nav:find("requestToggle", 1, true), "insecure paths must still ask the launcher")
assert(nav:find('SetScript("OnClick", function()', 1, true))
assert(nav:find("inHardwareToggle = true", 1, true))
assert(nav:find("inHardwareToggle = false", 1, true))
assert(nav:find("Interface/AddOns/WFP_NavigationAssist/nav-request.txt", 1, true))
assert(nav:find("ALT-CTRL-SHIFT-F12", 1, true))

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, -22)', 1, true),
    "badge color-code must sit under the number, not on the glyph")
assert(not bars:find('bm:SetPoint("CENTER", b, "CENTER", 0, 0)', 1, true),
    "badge marker must not cover the number at the badge centre")

print("navigation_autorun_secure ok")
