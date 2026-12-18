-- Pure Lua unit tests for WFP_ChatChannels (ChatChannels.lua)
dofile("app/src/main/assets/bundled-addons/WFP_ChatChannels/ChatChannels.lua")

local M = WFP_ChatChannels
assert(M ~= nil, "WFP_ChatChannels module should be exported")

-- 1) sanitizeName: trims spaces, strips control chars, truncates UTF-8 safely
assert(M.sanitizeName("  Alice  ") == "Alice", "trim spaces")
assert(M.sanitizeName("张三\r\n") == "张三", "strip control chars")
assert(M.sanitizeName("   ") == nil, "blank string -> nil")
local longZh = "一二三四五六七八九十甲乙丙丁戊己庚" -- 51 bytes
local truncZh = M.sanitizeName(longZh)
assert(#truncZh == 48, "Chinese name should truncate cleanly to 48 bytes, got " .. tostring(#truncZh))
assert(truncZh == "一二三四五六七八九十甲乙丙丁戊己", "Chinese UTF-8 boundary preserved")

-- 2) recordWhisper: recency order, deduplication, cross-realm upgrade, max 4
local list = {}
assert(M.recordWhisper(list, "Alice") == true)
assert(M.recordWhisper(list, "张三-白银之手") == true)
assert(M.recordWhisper(list, "Bob") == true)
assert(M.recordWhisper(list, "Alice-Illidan") == true) -- upgrades Alice and moves to front
assert(#list == 3, "deduplicated count should be 3, got " .. #list)
assert(list[1] == "Alice-Illidan", "newest should be Alice-Illidan")
assert(list[2] == "Bob")
assert(list[3] == "张三-白银之手")

-- Repeating same top target returns false (no redundant seq bump)
assert(M.recordWhisper(list, "Alice-Illidan") == false)

-- Max 4 cap
assert(M.recordWhisper(list, "Charlie") == true)
assert(M.recordWhisper(list, "吉安娜") == true)
assert(#list == 4, "capped at 4")
assert(list[1] == "吉安娜")
assert(list[4] == "Bob", "oldest entry evicted")

-- 3) buildCells: signature, calibration, payload, checksum
local cells, bytes, sum = M.buildCells(list, 7)
assert(bytes[1] == 4, "payload count byte")
assert(#cells == 10 + math.floor((#bytes * 4 + 2) / 3) + 2, "exact cell count")
-- Check signature RGBs
assert(cells[1][1] == 1 and cells[1][2] == 0 and cells[1][3] == 1, "sig 0 magenta")
assert(cells[2][1] == 0 and cells[2][2] == 1 and cells[2][3] == 0, "sig 1 green")
assert(cells[3][1] == 0 and cells[3][2] == 1 and cells[3][3] == 1, "sig 2 cyan")
assert(cells[4][1] == 1 and cells[4][2] == 0 and cells[4][3] == 0, "sig 3 red")
assert(sum >= 0 and sum < 4093, "12-bit checksum range")

print("OK: chat_whisper_relay.lua passed all assertions")
