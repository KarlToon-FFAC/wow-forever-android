-- From repository root: lua tools/tests/raid_marks_secure.lua
-- SetRaidTarget from addon OnClick taints Forever and disables WFP_ActionBars.
-- Raid marks must go through SecureActionButtonTemplate macros (/tm N) only.
local function read(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return src
end

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find('SecureActionButtonTemplate', 1, true),
    "raid mark buttons must use SecureActionButtonTemplate")
assert(bars:find('SetAttribute("type", "macro")', 1, true)
    or bars:find('SetAttribute(\'type\', \'macro\')', 1, true)
    or bars:find('SetAttribute("type", "macro")', 1, true),
    "raid mark buttons must be type=macro")
assert(bars:find('/tm ', 1, true), "raid marks must use /tm macros")
assert(not bars:find('pcall(SetRaidTarget', 1, true),
    "addon OnClick must not call SetRaidTarget (ADDON_ACTION_FORBIDDEN)")
assert(not bars:find('SetScript("OnClick"', 1, true) or not bars:find('WFP_RaidMark', 1, true) or
    (function()
        -- Allow OnClick elsewhere in the file (preview buttons); forbid it between
        -- ensureRaidMarkButton and bindRaidMarks.
        local start = bars:find('local function ensureRaidMarkButton', 1, true)
        local stop = bars:find('local function bindRaidMarks', 1, true)
        assert(start and stop and stop > start)
        local block = bars:sub(start, stop)
        assert(not block:find('SetScript("OnClick"', 1, true),
            "ensureRaidMarkButton must not attach an OnClick that calls SetRaidTarget")
        assert(block:find('SecureActionButtonTemplate', 1, true))
        assert(block:find('macrotext', 1, true))
        return true
    end)())
assert(bars:find('ALT%-CTRL%-SHIFT%-F', 1, false), "chords must stay ALT-CTRL-SHIFT-Fn")

print("raid_marks_secure ok")
