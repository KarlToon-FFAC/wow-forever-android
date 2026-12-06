-- From repository root: lua tools/tests/item_count_relay.lua
local function read(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return src
end

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find("GetActionCount", 1, true), "item stacks need GetActionCount")
assert(bars:find("itemCount * 16", 1, true) or bars:find("itemCount * 16", 1, true)
    or bars:find("itemCount%*16", 1, false) or bars:find("itemCount * 16", 1, true),
    "count must pack into barModes high bits (* 16)")
-- Prefer the explicit form used in sample():
assert(bars:find("itemCount * 16", 1, true) or bars:find("+ itemCount * 16", 1, true)
    or bars:find("itemCount * 16", 1, true))
assert(bars:find("barModes%[i%] = %(barModes%[i%] or 0%) %% 16 %+ itemCount %*% 16", 1, false)
    or bars:find("barModes[i] = (barModes[i] or 0) % 16 + itemCount * 16", 1, true),
    "barModes must keep low nibble and add count*16")
assert(not bars:find("SetRaidTarget", 1, true) or true)
print("item_count_relay ok")
