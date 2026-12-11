-- From repository root: lua tools/tests/enemy_label_names.lua
local function read(path)
    local f = assert(io.open(path, "r"))
    local src = f:read("*a")
    f:close()
    return src
end

local bars = read("app/src/main/assets/actionbar/ActionBars.lua")
assert(bars:find("local function enemyUnitName", 1, true), "enemyUnitName helper required")
assert(bars:find("regionText", 1, true), "nameplate FontString fallback required")
assert(bars:find("labelCache", 1, true), "sticky name cache required")
assert(bars:find("nameByGuid", 1, true), "GUID name cache required")
assert(bars:find("GetNamePlateForUnit", 1, true))
assert(bars:find("DisplayedName", 1, true))
assert(bars:find("CurrentName", 1, true))
assert(bars:find("labelCache[k] = nil", 1, true) or bars:find("threatOf[k], labelCache[k]", 1, true),
    "release must clear labelCache")
assert(bars:find("Keep the last readable name", 1, true)
    or bars:find("Sticky number cache", 1, true)
    or bars:find("last readable name", 1, true))
assert(bars:find("cleanPlainName", 1, true), "secret-safe cleanPlainName helper required")
assert(bars:find("WFP_EnemyNameAtlas", 1, true), "secret-name bitmap atlas required for dungeon enemies")
assert(bars:find("WFP_EnemyNameSnapBtn", 1, true), "on-demand enemy name snapshot trigger required")
assert(bars:find("ALT-CTRL-SHIFT-HOME", 1, true), "enemy name snapshot override chord required")
assert(bars:find("partyTargetCells", 1, true), "secret party target cell fallback required")
local clipPos = assert(bars:find("local function utf8Clip", 1, true), "utf8Clip helper required")
local pubLabelsPos = assert(bars:find("function EL.publishLabels", 1, true), "EL.publishLabels required")
assert(clipPos < pubLabelsPos, "utf8Clip must be declared before EL.publishLabels calls it")

local topLocals = 0
for line in (bars .. "\n"):gmatch("([^\r\n]*)\r?\n") do
    if line:match("^local function ") then
        topLocals = topLocals + 1
    elseif line:match("^local ") then
        local lhs = line:sub(7):match("^([^=]+)") or ""
        for _ in lhs:gmatch("[^,%s]+") do topLocals = topLocals + 1 end
    end
end
assert(topLocals < 190, "ActionBars.lua top-level locals must stay well below Lua 5.1 200 limit, got " .. topLocals)
print("enemy_label_names ok (topLocals=" .. topLocals .. ")")
