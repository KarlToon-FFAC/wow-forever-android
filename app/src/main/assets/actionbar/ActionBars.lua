-- Adapted from dienstag0815/wow-forever-touch, TouchForeverCooldown.lua (GPL-3.0).
-- The launcher supplies a sorted list of logical slots (1..96, then 97..106 for stances) in Slots.lua.
local _, ns = ...
local slots = ns.slots or {}
-- ns.enemy = {count=N, dirs={[k]=degrees}} turns on enemy numbering. Visible non-friendly
-- nameplates (any nameplate1..40 token) receive sticky compact numbers 1..12; count only
-- enables the feature, every number up to 12 is always tracked and relayed. target=true (the
-- "click the current target's nameplate" button) needs the markers too: alone (count=0) it numbers
-- and marks plates for the relay without showing the numbered badges.
local enemyConfig = type(ns.enemy)=="table" and ns.enemy or {}
local showBadges = (tonumber(enemyConfig.count) or 0) > 0 or enemyConfig.nearby == true
local enemyEnabled = showBadges or enemyConfig.target == true
local enemyCount = enemyEnabled and 12 or 0
local enemyUnits = enemyEnabled and 40 or 0
local enemyDirs = type(enemyConfig.dirs)=="table" and enemyConfig.dirs or {}
-- ns.enemy.threat = true (a radial menu shows threat on its enemy cells) relays, per number, the
-- player's threat state, whether the player is attacking it and who it is attacking (see "Threat").
local threatEnabled = enemyEnabled and enemyConfig.threat == true
-- ns.party = true turns on the party roster: the player and party1..4 with name, class colour
-- and the key token of the player's own TARGETSELF / TARGETPARTYMEMBERn binding (see "Party roster").
local partyEnabled = ns.party == true
-- ns.raidMarks = true binds off-screen SecureActionButton macros that run /tm on the current
-- target via ALT-CTRL-SHIFT-F1..F9 (F1 = clear, F2..F9 = star..skull). Addon OnClick must not
-- call SetRaidTarget directly: Forever treats that as ADDON_ACTION_FORBIDDEN and disables us.
local raidMarksEnabled = ns.raidMarks == true
local PT = {
    commands = {[0]="TARGETSELF", "TARGETPARTYMEMBER1", "TARGETPARTYMEMBER2", "TARGETPARTYMEMBER3", "TARGETPARTYMEMBER4"},
    tokens = {},
    classIds = {WARRIOR=1, PALADIN=2, HUNTER=3, ROGUE=4, PRIEST=5, DEATHKNIGHT=6, SHAMAN=7, MAGE=8,
        WARLOCK=9, MONK=10, DRUID=11, DEMONHUNTER=12, EVOKER=13},
    state = {},
    due = 0,
    bars = {},
    partyTargetCells = {},
}
local EL = {
    NAME_BYTES = 24,
    ENTRIES = 12,
    SNAP_KEY = "ALT-CTRL-SHIFT-HOME",
    CELL_W = 116,
    CELL_H = 22,
    HEADER_H = 2,
    PALETTE = {{1,0,0},{0,1,0},{0,0,1},{1,1,0},{0,1,1},{1,0,1}},
    SIG = {{1,0,1},{1,1,0},{0,1,1},{0,1,0}}, -- magenta, yellow, cyan, green
    headerCells = {},
    cells = {},
    slots = {},
    distAt = {},
    distVal = {},
    seq = 0,
}
local PARTY_MAGIC, PARTY_ENTRIES, PARTY_NAME_BYTES = 0xA47, 5, 48
-- Four header words, then per member bits, key token, name length, health percent and a fixed name
-- field, checksum.
local PARTY_UNKNOWN_HP = 101
local PARTY_CELLS = 4 + PARTY_ENTRIES * (4 + PARTY_NAME_BYTES) + 1
local f = CreateFrame("Frame", nil, UIParent)
local owner = CreateFrame("Frame")
local bases = {"ActionButton", "MultiBarBottomLeftButton", "MultiBarBottomRightButton", "MultiBarRightButton", "MultiBarLeftButton", "MultiBar5Button", "MultiBar6Button", "MultiBar7Button"}
local offsets = {0, 60, 48, 24, 36, 144, 156, 168}
-- Wire key IDs are shared with ActionBarSync.kt. Use the player's binding first.
local baseKeys, keys, keyCode, spare = {}, {}, {}, {}
for k in ("ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890-="):gmatch(".") do baseKeys[#baseKeys+1]=k end
for i=1,12 do baseKeys[#baseKeys+1]="F"..i end
for _,k in ipairs({"HOME","END","INSERT","DELETE","PAGEUP","PAGEDOWN","UP","DOWN","LEFT","RIGHT","SPACE","TAB","BUTTON3"}) do baseKeys[#baseKeys+1]=k end
for i=0,9 do baseKeys[#baseKeys+1]="NUMPAD"..i end
for _,mod in ipairs({"", "SHIFT-", "CTRL-", "ALT-", "CTRL-SHIFT-", "ALT-SHIFT-", "ALT-CTRL-"}) do
    for i,k in ipairs(baseKeys) do
        local key=mod..k
        keys[#keys+1]=key; keyCode[key]=#keys
        if #mod>6 and i<=38 then spare[#spare+1]=#keys end
    end
end
local tokens, cells, previous = {}, {}, {}
local function existing(cmd, key)
    if not key or GetBindingAction(key,true)~=cmd then return end
    local normalized=key:gsub("SHIFT%-CTRL%-","CTRL-SHIFT-"):gsub("CTRL%-ALT%-","ALT-CTRL-"):gsub("SHIFT%-ALT%-","ALT-SHIFT-")
    return keyCode[normalized]
end
local function parts(id) return math.floor((id-1)/12)+1, (id-1)%12+1 end
local function action(id)
    local bar, n = parts(id)
    local b = _G[bases[bar] .. n]
    if b and type(b.action) == "number" and (not issecretvalue or not issecretvalue(b.action)) then return b.action end
    if bar == 1 and GetActionBarPage then return (GetActionBarPage()-1)*12+n end
    return offsets[bar]+n
end
local function command(id)
    local bar, n = parts(id)
    if id > 96 then return "SHAPESHIFTBUTTON"..(id-96) end
    if bar == 1 then return "ACTIONBUTTON" .. n end
    return "MULTIACTIONBAR" .. (bar-1) .. "BUTTON" .. n
end
local function public(v) return not issecretvalue or not issecretvalue(v) end
-- Dedicated UI buttons only display or dismiss this private tooltip. Cast keys keep
-- priority. Resolve the live action on click so paging, macros and items work.
local tip = CreateFrame("GameTooltip", "WFP_ActionPreviewTooltip", UIParent, "GameTooltipTemplate")
tip:EnableMouse(false)
local previewButtons, previewTokens, hideToken = {}, {}, nil
local function previewButton(id)
    if previewButtons[id] then return previewButtons[id] end
    local name = "WFP_ActionPreviewButton"..id
    local button = CreateFrame("Button", name, UIParent)
    button:RegisterForClicks("AnyDown", "AnyUp")
    button:SetScript("OnClick", function()
        if id == 0 then tip:Hide(); return end
        tip:SetOwner(UIParent, "ANCHOR_NONE")
        tip:ClearAllPoints()
        tip:SetPoint("BOTTOMRIGHT", UIParent, "BOTTOMRIGHT", -12, 24)
        tip:ClearLines()
        if id > 96 then
            local index = id - 96
            if GetNumShapeshiftForms and index <= GetNumShapeshiftForms() then
                if tip.SetShapeshift then
                    tip:SetShapeshift(index)
                else
                    local _, name, _, fourth, fifth = GetShapeshiftFormInfo(index)
                    local spell = type(name)=="string" and fifth or fourth
                    if type(spell)=="number" then tip:SetSpellByID(spell) end
                end
            else tip:SetText(EMPTY or "—") end
        else
            local slot = action(id)
            if HasAction and not HasAction(slot) then tip:SetText(EMPTY or "—")
            else tip:SetAction(slot) end
        end
        tip:Show()
    end)
    previewButtons[id] = name
    return name
end
-- nameplateN unit tokens cannot be targeted by addon code: /target nameplateN, [@nameplateN]
-- and a secure "target" button with unit="nameplateN" are all ignored by the client (verified
-- on Forever 1.60.1 by other addons, and documented on Warcraft Wiki's UnitToken page). The
-- phone therefore selects a numbered enemy by pressing the player's own "target nearest enemy"
-- binding (Tab) and watching which number carries the target flag, repeating until it matches.
local CYCLE_COMMAND = "TARGETNEARESTENEMY"
local cycleToken = nil
local bindingDirty, applying = true, false
-- Off-screen secure click targets for raid markers. Hardware chords inject a click; the secure
-- macro runs /tm so Blizzard's handler sets the mark (no tainted SetRaidTarget from addon code).
local raidMarkButtons = {}
local function ensureRaidMarkButton(index)
    -- index 0..8: /tm value (0 clears). Button i maps to chord F(i+1).
    if raidMarkButtons[index] then return raidMarkButtons[index] end
    local name = "WFP_RaidMark"..index
    local button = CreateFrame("Button", name, UIParent, "SecureActionButtonTemplate")
    button:SetSize(1, 1)
    button:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -8, 8)
    button:RegisterForClicks("AnyUp", "AnyDown")
    button:SetAttribute("type", "macro")
    button:SetAttribute("macrotext", "/tm "..index)
    raidMarkButtons[index] = name
    return name
end
local function bindRaidMarks()
    if not raidMarksEnabled then return end
    if InCombatLockdown() then return end
    for i = 0, 8 do
        local name = ensureRaidMarkButton(i)
        local key = "ALT-CTRL-SHIFT-F"..(i + 1)
        if GetBindingAction(key, true) ~= "CLICK "..name..":LeftButton" then
            SetOverrideBindingClick(owner, false, key, name, "LeftButton")
        end
    end
end
-- On-demand secret-name bitmap atlas trigger (ALT-CTRL-SHIFT-HOME -> CLICK WFP_EnemyNameSnapBtn).
-- Pre-bound out of combat so opening the enemy menu inside a dungeon/combat legally renders
-- Midnight secret UnitName strings through native FontStrings for ~0.24s, then auto-hides.
function EL.bindSnap()
    if enemyCount == 0 then return end
    if InCombatLockdown() then return end
    if not EL.snapBtn then
        local btn = CreateFrame("Button", "WFP_EnemyNameSnapBtn", UIParent)
        btn:SetSize(1, 1)
        btn:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -8, 8)
        btn:RegisterForClicks("AnyDown")
        btn:SetScript("OnClick", function()
            if EL.showAtlas then pcall(EL.showAtlas) end
        end)
        EL.snapBtn = btn
    end
    local clickCmd = "CLICK WFP_EnemyNameSnapBtn:LeftButton"
    if GetBindingAction(EL.SNAP_KEY, true) ~= clickCmd then
        SetOverrideBindingClick(owner, false, EL.SNAP_KEY, "WFP_EnemyNameSnapBtn", "LeftButton")
    end
end
local function bind()
    if #slots == 0 and enemyCount == 0 and not partyEnabled and not raidMarksEnabled then bindingDirty=false; return end
    if InCombatLockdown() then return end
    applying = true
    ClearOverrideBindings(owner)
    tokens = {}
    local cursor = 1
    -- The player's own key wins; otherwise the next free spare chord is bound to the command.
    local function commandToken(cmd)
        local key1,key2=GetBindingKey(cmd)
        local found=existing(cmd,key1) or existing(cmd,key2)
        while not found and cursor <= #spare do
            local token = spare[cursor]
            cursor = cursor+1
            local key = keys[token]
            local current = GetBindingAction(key, true)
            if not current or current == "" or current == cmd then
                if current ~= cmd then SetOverrideBinding(owner, false, key, cmd) end
                if GetBindingAction(key, true) == cmd then found = token; break end
            end
        end
        return found
    end
    -- Enemy selection depends on the cycle key, so it is bound before any action.
    cycleToken = enemyCount > 0 and commandToken(CYCLE_COMMAND) or nil
    if partyEnabled then for e=0,PARTY_ENTRIES-1 do PT.tokens[e] = commandToken(PT.commands[e]) end end
    for _, id in ipairs(slots) do tokens[id] = commandToken(command(id)) end
    -- Walk unused two-modifier chords after reserving every normal action.
    -- Exclude navigation/system keys such as Alt+Ctrl+Delete.
    local candidates = {}
    for token = 4*#baseKeys+1, #keys do
        local base = baseKeys[(token-1) % #baseKeys + 1]
        if base:len()==1 or base:match("^NUMPAD") or
                (base:match("^F%d") and not keys[token]:match("^ALT%-CTRL")) then
            candidates[#candidates+1] = token
        end
    end
    -- A full eight-bar layout can need 97 preview keys in addition to 96
    -- activation keys. Fall back to unused single-modifier function/keypad keys.
    for token = #baseKeys+1, 4*#baseKeys do
        local base = baseKeys[(token-1) % #baseKeys + 1]
        if base:match("^NUMPAD") or (base:match("^F%d") and not keys[token]:match("^ALT%-")) then
            candidates[#candidates+1] = token
        end
    end
    local candidate = 1
    local function bindClick(name)
        while candidate <= #candidates do
            local token = candidates[candidate]
            candidate = candidate + 1
            local key = keys[token]
            if (GetBindingAction(key,true) or "") == "" then
                SetOverrideBindingClick(owner, false, key, name, "LeftButton")
                if GetBindingAction(key,true) == "CLICK "..name..":LeftButton" then return token end
            end
        end
    end
    hideToken, previewTokens = nil, {}
    if #slots > 0 then hideToken = bindClick(previewButton(0)) end
    if hideToken then
        for _,id in ipairs(slots) do previewTokens[id] = bindClick(previewButton(id)) end
    end
    bindRaidMarks()
    EL.bindSnap()
    applying, bindingDirty = false, false
end
-- 1x1 perimeter micro-frame v2 (v1-compatible logical offsets). Each RGB channel carries four bits.
-- Cells start at (22px top header + 4-edge round-robin along the outer 1px border of the viewport),
-- reducing screen footprint by >30x vs the old 256x180 top-left block.
local cols, count = 64, 23 + 7*#slots + 2
local maxNameBytes = 128 -- Full UTF-8 first name, separator and surname.
local enemyStart = count + 5 + maxNameBytes + 128 + 96
local barStart = enemyStart + 41
local barEnd = barStart + 3 + #slots
local stripRow = math.floor(barEnd/cols) + 1
local dialRow = stripRow + math.ceil(#slots/4)
local rows = #slots > 0 and dialRow or math.ceil(barStart/cols)
local partyRow = #slots > 0 and (dialRow + math.ceil(#slots/16)*8) or math.ceil(barStart/cols)
local partyStart = partyRow * cols
local partyBarRow = partyRow + math.ceil(PARTY_CELLS/cols)
if partyEnabled then rows = partyBarRow + math.ceil(PARTY_ENTRIES/4) end
local TH = {row = partyBarRow + math.ceil(PARTY_ENTRIES/4)}
TH.start, TH.stripRow, TH.holderRow = TH.row * cols, TH.row + 3, TH.row + 6
if threatEnabled then rows = math.max(rows, TH.row + 8) end
EL.row = TH.row + 8
EL.start = EL.row * cols
EL.CELLS = 4 + EL.ENTRIES * (2 + EL.NAME_BYTES) + 1
rows = math.max(rows, EL.row + math.ceil(EL.CELLS / cols))
-- Combat vitals & Buff/Debuff trailer (strictly below EnemyLabelWire so no older offset moves).
local CB = {
    MAGIC = 0xC0B,
    VERSION = 1,
    UNKNOWN_PCT = 101,
    NO_TARGET_PCT = 102,
    AURA_SLOTS = 24,
    CELLS = 4 + 4 + 24 * 4 + 1,
    due = 0,
    dirty = true,
    bars = {},
    auras = {},
    lastFlags = 0,
    lastPlayerHp = 101,
    lastPlayerPower = 101,
    lastTargetHp = 102,
    lastSecondary = 0,
    lastAuraHeader = 0,
}
CB.row = EL.row + math.ceil(EL.CELLS / cols)
CB.start = CB.row * cols
CB.stripRow = CB.row + math.ceil(CB.CELLS / cols)
rows = math.max(rows, CB.stripRow + 1)
local G2 = {w = 720, h = 720, sizeCells = {}}
function G2.cellPos(i)
    if i < 20 then return i, 0 end
    local k = i - 20
    local side, step = k % 4, math.floor(k / 4)
    local W, H = G2.w, G2.h
    if side == 0 then
        local span = math.max(32, W - 52)
        return 24 + (step % span), math.floor(step / span)
    elseif side == 1 then
        local span = math.max(32, H - 8)
        return W - 1 - math.floor(step / span), 4 + (step % span)
    elseif side == 2 then
        local span = math.max(32, W - 8)
        return W - 5 - (step % span), H - 1 - math.floor(step / span)
    else
        local span = math.max(32, H - 8)
        return math.floor(step / span), H - 5 - (step % span)
    end
end
function G2.stripPos(slot)
    local W, H = G2.w, G2.h
    local perLine = math.max(4, math.floor((W - 16) / 18))
    local evenOdd = slot % 2
    local half = math.floor(slot / 2)
    local line, col = math.floor(half / perLine), half % perLine
    return 8 + col * 18, evenOdd == 0 and (H - 3 - line) or (2 + line)
end
function G2.dialPos(i)
    local W, H = G2.w, G2.h
    local perRow = math.max(4, math.floor((W - 16) / 6))
    return W - 8 - ((i % perRow) + 1) * 6, H - 10 - math.floor(i / perRow) * 6
end
f:SetFrameStrata("TOOLTIP"); f:SetFrameLevel(255); f:EnableMouse(false)
if f.SetIgnoreParentScale then f:SetIgnoreParentScale(true) end
if f.SetIgnoreParentAlpha then f:SetIgnoreParentAlpha(true) end
local function snapTex(t)
    if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
    if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
    return t
end
local function setWordColor(t, v)
    t:SetColorTexture(math.floor(v/256)/15, math.floor(v/16)%16/15, v%16/15, 1)
end
local function createCell(i)
    local t=snapTex(f:CreateTexture(nil,"OVERLAY"))
    local x, y = G2.cellPos(i)
    t:SetPoint("TOPLEFT",f,"TOPLEFT", x, -y); t:SetSize(1,1)
    cells[i]=t
end
local function put(i,v)
    if previous[i] == v then return end
    if not cells[i] then createCell(i) elseif previous[i]==nil then cells[i]:Show() end
    previous[i]=v
    setWordColor(cells[i], v)
end
put(0,0x0FF); put(1,0xF0F); put(2,0xFF0); put(3,0x0F0)
for n=0,15 do put(4+n,n*273) end
local lastEnd,lastDuration,lastIcon={},{},{}
local function encodeCooldown(left,total)
    local timeCode=0
    if left>0 then
        timeCode=left<360 and math.min(3599,math.max(1,math.floor(left*10+.5))) or math.min(4095,3600+math.floor((left-360)/30+.5))
    end
    local fraction=total>0 and math.min(4095,math.floor(left/total*4095+.5)) or 0
    return timeCode,fraction
end
-- Combat cooldowns are secret values. Widgets still accept them, so each slot
-- drives a white-on-black progress strip that Android measures in pixels. Lua
-- cannot read these pixels back, which keeps them outside every checksum.
-- Modes: 1 StatusBar timer, 2 readable numbers, 3 Cooldown swipe in a 16x16 dial.
local white8 = "Interface\\Buttons\\WHITE8X8"
local interpolation = Enum and Enum.StatusBarInterpolation and Enum.StatusBarInterpolation.Immediate or 0
local remainingTime = Enum and Enum.StatusBarTimerDirection and Enum.StatusBarTimerDirection.RemainingTime or 1
local strips, dials, barModes = {}, {}, {}
local barsDirty, barsDue = true, 0
local function given(v) return not public(v) or v ~= nil end
local function strip(i)
    if strips[i] then return strips[i] end
    local x, y = G2.stripPos(17 + i)
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(18, 1); back:SetColorTexture(0, 0, 0, 1)
    local bar = CreateFrame("StatusBar", nil, f)
    bar:SetPoint("TOPLEFT", f, "TOPLEFT", x+1, -y); bar:SetSize(16, 1)
    bar:SetStatusBarTexture(white8); bar:SetStatusBarColor(1, 1, 1, 1)
    bar:SetMinMaxValues(0, 1); bar:SetValue(0); bar:EnableMouse(false)
    bar._back = back
    strips[i] = bar
    return bar
end
local function dial(i)
    if dials[i] then dials[i]._back:Show(); dials[i]:Show(); return dials[i] end
    local x, y = G2.dialPos(i)
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(6, 6); back:SetColorTexture(0, 0, 0, 1)
    local cd = CreateFrame("Cooldown", nil, f)
    cd:SetPoint("TOPLEFT", f, "TOPLEFT", x + 1, -(y + 1)); cd:SetSize(4, 4); cd:EnableMouse(false)
    if cd.SetSwipeTexture then cd:SetSwipeTexture(white8) end
    if cd.SetSwipeColor then cd:SetSwipeColor(1, 1, 1, 1) end
    if cd.SetDrawEdge then cd:SetDrawEdge(false) end
    if cd.SetDrawBling then cd:SetDrawBling(false) end
    if cd.SetHideCountdownNumbers then cd:SetHideCountdownNumbers(true) end
    if cd.SetReverse then cd:SetReverse(false) end
    cd._back = back
    dials[i] = cd
    return cd
end
local function driveBar(i, getDuration, arg, start, duration, rate, readable, left, total)
    local d, hasDuration
    if getDuration then
        local ok, value = pcall(getDuration, arg)
        if ok then d, hasDuration = value, given(value) end
        if ok and not hasDuration and C_DurationUtil and C_DurationUtil.CreateDuration then
            ok, value = pcall(C_DurationUtil.CreateDuration)
            if ok and given(value) then d, hasDuration = value, true end
        end
    end
    local bar = strip(i)
    if hasDuration and bar.SetTimerDuration and pcall(bar.SetTimerDuration, bar, d, interpolation, remainingTime) then return 1 end
    if readable then
        bar:SetMinMaxValues(0, 1); bar:SetValue(total>0 and math.min(1, left/total) or 0)
        return 2
    end
    if hasDuration or (given(start) and given(duration)) then
        local cd = dial(i)
        if hasDuration and cd.SetCooldownFromDurationObject and pcall(cd.SetCooldownFromDurationObject, cd, d) then return 3 end
        if given(start) and given(duration) and pcall(cd.SetCooldown, cd, start, duration, rate) then return 3 end
    end
    return 0
end
-- Bit 2 marks charges that are still available, bit 3 marks readable numbers.
-- Bits 4..11 carry GetActionCount (item stack / usable qty), 0 when not an item.
local function refreshBar(i, getDuration, arg, start, duration, rate, readable, left, total, suppressed)
    local mode = barModes[i] and barModes[i] % 4
    if barsDirty or mode == nil or mode == 2 then
        mode = driveBar(i, getDuration, arg, start, duration, rate, readable, left, total)
    end
    if mode ~= 3 and dials[i] then dials[i]._back:Hide(); dials[i]:Hide() end
    barModes[i] = mode + (suppressed and 4 or 0) + (readable and 8 or 0)
    return mode
end
local function stanceDuration(spell)
    return C_Spell.GetSpellCooldownDuration(spell)
end
local function sampleStance(index,now,i)
    if not GetNumShapeshiftForms or index > GetNumShapeshiftForms() then barModes[i]=0; return 0,0,0,0,false end
    local tex,second,third,fourth,fifth=GetShapeshiftFormInfo(index)
    local active,castable,spell
    if type(second)=="string" then active,castable,spell=third,fourth,fifth
    else active,castable,spell=second,third,fourth end
    if public(tex) and type(tex)~="number" and public(spell) and type(spell)=="number" then
        local texture = C_Spell and C_Spell.GetSpellTexture or GetSpellTexture
        if texture then tex=texture(spell) end
    end
    if not public(tex) or type(tex)~="number" then tex=0 end
    local flags=0
    if public(active) and (active==true or active==1) then flags=4 end
    if public(castable) and (castable==false or castable==0) then flags=flags+1 end
    local left,total=0,0
    local start,duration,enabled,rate
    if GetShapeshiftFormCooldown then start,duration,enabled,rate=GetShapeshiftFormCooldown(index) end
    local readable=GetShapeshiftFormCooldown~=nil and public(start) and public(duration) and public(enabled) and public(rate)
    if readable and type(start)=="number" and type(duration)=="number" and duration>0 and enabled~=false and enabled~=0 then
        total=duration / (type(rate)=="number" and rate>0 and rate or 1)
        left=math.max(0,start+total-now)
    end
    local getDuration = C_Spell and C_Spell.GetSpellCooldownDuration and public(spell) and type(spell)=="number" and stanceDuration
    refreshBar(i, getDuration, spell, start, duration, rate, readable, left, total, false)
    local time,frac=encodeCooldown(left,total)
    return tex%16777216,time,frac,flags,true
end
local function actionDuration(slot)
    return C_ActionBar.GetActionCooldownDuration(slot)
end
local function sample(id,now,i)
    local slot = action(id)
    local getTexture = (C_ActionBar and C_ActionBar.GetActionTexture) or GetActionTexture
    local tex = getTexture and getTexture(slot)
    if not public(tex) or type(tex) ~= "number" then tex=0 end
    local start, duration, enabled, rate
    if C_ActionBar and C_ActionBar.GetActionCooldown then
        local cd=C_ActionBar.GetActionCooldown(slot)
        if cd then start,duration,enabled,rate=cd.startTime,cd.duration,cd.isEnabled,cd.modRate end
    elseif GetActionCooldown then start,duration,enabled,rate=GetActionCooldown(slot) end
    local left,total=0,0
    local readable = public(start) and public(duration) and public(enabled) and public(rate)
    if readable and type(start)=="number" and type(duration)=="number" and duration>0 and enabled~=false and enabled~=0 then
        total=duration / (type(rate)=="number" and rate>0 and rate or 1)
        left=math.max(0, start+total-now)
        lastEnd[slot],lastDuration[slot],lastIcon[slot]=start+total,total,tex
    elseif readable then
        lastEnd[slot],lastDuration[slot],lastIcon[slot]=nil,nil,nil
    end
    local charges, maximum
    if C_ActionBar and C_ActionBar.GetActionCharges then
        local info=C_ActionBar.GetActionCharges(slot)
        if info then charges,maximum=info.currentCharges,info.maxCharges end
    elseif GetActionCharges then charges,maximum=GetActionCharges(slot) end
    local suppressed = public(charges) and public(maximum) and type(charges)=="number" and type(maximum)=="number" and maximum>1 and charges>0
    local getDuration = C_ActionBar and C_ActionBar.GetActionCooldownDuration and actionDuration
    local mode = refreshBar(i, getDuration, slot, start, duration, rate, readable, left, total, suppressed)
    -- The pixel bar supersedes the cache, which cannot see combat starts or resets.
    if not readable and mode == 0 and tex~=0 and tex==lastIcon[slot] and lastEnd[slot] then
        total=lastDuration[slot]; left=math.max(0,lastEnd[slot]-now)
    end
    if suppressed then left=0 end
    -- Item stack / usable quantity (GetActionCount). Packed above the low barMode nibble so
    -- the Android overlay can draw WoW-style corner counts without a protocol bump.
    local itemCount = 0
    if GetActionCount then
        local c = GetActionCount(slot)
        if public(c) and type(c)=="number" and c > 0 then itemCount = math.min(255, math.floor(c)) end
    end
    barModes[i] = (barModes[i] or 0) % 16 + itemCount * 16
    local timeCode,fraction = encodeCooldown(left,total)
    return tex%16777216,timeCode,fraction,slot
end
-- Only tint when the client supplies an unrestricted answer for this target.
local function availability(slot)
    local flags=0
    local usableFn=(C_ActionBar and C_ActionBar.IsUsableAction) or IsUsableAction
    if usableFn then
        local usable, noResource=usableFn(slot)
        if public(usable) and public(noResource) and usable==false and noResource==true then flags=1 end
    end
    local rangeFn=(C_ActionBar and C_ActionBar.IsActionInRange) or IsActionInRange
    if rangeFn then
        local inRange=rangeFn(slot)
        if public(inRange) and (inRange==false or inRange==0) then flags=flags+2 end
    end
    return flags
end
-- Optional trailer following the action-bar footer. The two fields are UTF-8
-- byte strings. Their separate checksum lets older action frames remain usable.
local lastName, lastRealm, lastID, nextIdentity, inWorld = nil, nil, nil, 0, false
local function plain(v, limit)
    return public(v) and type(v)=="string" and #v<=limit and v or ""
end
local function readable(fn, ...)
    if not fn then return nil end
    local ok, v = pcall(fn, ...)
    if ok and public(v) then return v end
end
-- Forever returns first name and surname separately from UnitName. GetUnitName
-- supplies the complete display string, including the client's separator.
local nameConstants = Constants and Constants.CharacterNameSeparatorConsts
local foreverNames = nameConstants ~= nil or
    (GetBuildInfo and select(4, GetBuildInfo()) == 16001)
local function unitDisplayName(unit)
    local full = plain(GetUnitName and GetUnitName(unit, false), maxNameBytes)
    if not UnitName then return full end
    local first, second = UnitName(unit)
    first = plain(first, maxNameBytes)
    if full ~= "" and full ~= first then return full end
    if first == "" then return full end
    if foreverNames or readable(UnitIsPlayer, unit) == false then
        local surname = plain(second, maxNameBytes)
        if surname ~= "" and surname ~= first then
            local separator = nameConstants and nameConstants.CHARACTERNAME_SURNAME_SEPARATOR
            if type(separator) ~= "string" or separator == "" then separator = " " end
            return plain(first .. separator .. surname, maxNameBytes)
        end
    end
    return first
end
local function playerName() return unitDisplayName("player") end
local function characterID()
    local saved = plain(WFP_LayoutCharacterID, 96)
    if saved:sub(1,6)=="local-" then return saved end
    local id = plain(UnitGUID and UnitGUID("player"), 96)
    if id == "" and saved ~= "" then return saved end
    if id == "" then
        -- Per-character SavedVariables give us a stable local identity even when
        -- the client does not expose a player GUID. Never derive a realm from it.
        id = string.format("local-%x-%04x%04x%04x%04x", time(), math.random(0,65535),
            math.random(0,65535), math.random(0,65535), math.random(0,65535))
    end
    if saved~=id then WFP_LayoutCharacterID=id end
    return id
end
local function publishIdentity(now)
    if now < nextIdentity then return end
    nextIdentity = now + 1
    if not GetUnitName and not UnitName then return end
    local name, realm, id = "", "", ""
    if inWorld then
        name=playerName()
        if name=="" then return end
        realm=plain(GetRealmName and GetRealmName(),128)
        id=characterID()
    end
    if lastName==name and lastRealm==realm and lastID==id then return end
    local oldEnd = lastName and count+4+#lastName+#lastRealm+#lastID
    lastName, lastRealm, lastID = name, realm, id
    local pos,sum=count,0
    local function write(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    write(0xBA8); write(#name); write(#realm); write(#id)
    for _,field in ipairs({name,realm,id}) do
        for i=1,#field do write(field:byte(i)) end
    end
    put(pos,sum)
    if oldEnd then
        for i=pos+1,oldEnd do if cells[i] then cells[i]:Hide() end previous[i]=nil end
    end
end
-- Enemy nameplates. The client hands out nameplate tokens from a shared pool (friendly
-- plates, recycled frames), so a nearby enemy is often nameplate14 or nameplate23. Every
-- visible non-friendly token (hostile or attackable neutral) gets the smallest free compact
-- number 1..12 and keeps it until its plate goes away; a freed number rests briefly before
-- it is handed out again, so a flick aimed at the old number never lands on a newcomer.
-- Only readable answers count; secret or failing calls are treated as "no".
-- Badge colours are shared with EnemyBadge.kt so each number matches its wedge.
local enemyColors = {0xFFD60A, 0x22D3EE, 0xFB923C, 0x4ADE80, 0xF472B6, 0x3B82F6,
    0xF8FAFC, 0xA78BFA, 0xA3E635, 0x2DD4BF, 0xF87171, 0xD97706}
local classCodes = {normal=0, elite=1, rare=2, rareelite=3, worldboss=4, trivial=5, minus=5}
local circle = "Interface\\CharacterFrame\\TempPortraitAlphaMask"
local badges, plates, enemies, markers, badgeMarks, bars = {}, {}, {}, {}, {}, {}
local threatOf = {} -- Per number, see "Threat"; dropped with the number so a newcomer never inherits it.
local numberOf, unitOf, freedAt = {}, {}, {}
-- Last readable level/name per enemy number. UnitName is often restricted in instances while
-- UnitLevel still answers; keep the last good name and fall back to the plate's painted title.
-- nameByGuid survives number reuse so the same trash mob keeps its name across plate blinks.
local labelCache, nameByGuid = {}, {}
local REUSE_DELAY = .75
-- A mob whose GUID is readable keeps its number for this long after its plate goes away (turning
-- the camera, a tree trunk, distance): the same GUID on any plate token gets the same number back.
-- Secret GUIDs (combat) are never compared nor used as keys; those mobs only get REUSE_DELAY.
local GUID_GRACE = 12
local guidOf, numberByGuid, reservedAt = {}, {}, {}
local enemyElapsed, enemyDirty = 0, true
local function nameplateIndex(unit)
    if type(unit) ~= "string" or not public(unit) then return end
    local u = tonumber(unit:match("^nameplate(%d+)$"))
    if u and u >= 1 and u <= enemyUnits then return u end
end
local function disc(parent, layer, sublevel, size, hex)
    local t = parent:CreateTexture(nil, layer, nil, sublevel)
    t:SetTexture(circle); t:SetPoint("CENTER"); t:SetSize(size, size)
    t:SetVertexColor(math.floor(hex/65536)/255, math.floor(hex/256)%256/255, hex%256/255, 1)
    return t
end
-- Nameplates must not run AnimationGroups; the target glow pulses from OnUpdate.
local function pulse(badge, dt)
    badge.phase = (badge.phase + dt) % 1.2
    badge.glow:SetAlpha(.45 + .55*math.abs(math.sin(badge.phase*math.pi/1.2)))
end
local function badge(k)
    if badges[k] then return badges[k] end
    local b = CreateFrame("Frame", nil, UIParent)
    b:EnableMouse(false)
    if b.SetMouseClickEnabled then b:SetMouseClickEnabled(false) end
    if b.SetMouseMotionEnabled then b:SetMouseMotionEnabled(false) end
    if b.SetIgnoreParentAlpha then b:SetIgnoreParentAlpha(true) end
    b:SetSize(34, 34)
    -- Gold marks the current target only; the black edge keeps it apart from yellow #1.
    b.glow = disc(b, "BACKGROUND", 0, 50, 0xFFD21A)
    b.ring = disc(b, "BORDER", 0, 38, 0xFFD21A)
    b.edge = disc(b, "BORDER", 1, 29, 0x000000)
    b.fill = disc(b, "ARTWORK", 0, 24, enemyColors[k])
    -- A rim pip points the way to flick on the wheel for this number.
    local dir = tonumber(enemyDirs[k])
    if dir then
        local x, y = math.sin(math.rad(dir))*13, math.cos(math.rad(dir))*13
        b.pipBack = disc(b, "ARTWORK", 2, 10, 0x000000); b.pipBack:SetPoint("CENTER", b, "CENTER", x, y)
        b.pip = disc(b, "ARTWORK", 3, 6, 0xFFFFFF); b.pip:SetPoint("CENTER", b, "CENTER", x, y)
    end
    b.label = b:CreateFontString(nil, "OVERLAY")
    b.label:SetFont(STANDARD_TEXT_FONT or "Fonts\\FRIZQT__.TTF", k > 9 and 13 or 16, "THICKOUTLINE")
    b.label:SetPoint("CENTER", b, "CENTER", 0, 0)
    b.label:SetTextColor(1, 1, 1, 1)
    b.label:SetText(tostring(k))
    b.phase = 0
    b.glow:Hide(); b.ring:Hide()
    b:Hide()
    badges[k] = b
    return b
end
local function style(b, state)
    if b.target ~= state.target then
        b.target = state.target
        local edge, fill = state.target and 31 or 29, state.target and 26 or 24
        b.edge:SetSize(edge, edge); b.fill:SetSize(fill, fill)
        if state.target then
            b.ring:Show(); b.glow:Show(); b:SetScript("OnUpdate", pulse)
        else
            b.ring:Hide(); b.glow:Hide(); b:SetScript("OnUpdate", nil)
        end
    end
    b:SetAlpha(state.tap and .6 or 1)
end
-- The client still returns the old plate during NAME_PLATE_UNIT_REMOVED, so the
-- badge is detached immediately instead of being looked up again.
local function unmount(k)
    local b = badges[k]
    if b then
        b:Hide(); b:SetScript("OnUpdate", nil); b.target = nil
        b:ClearAllPoints(); pcall(b.SetParent, b, UIParent)
    end
    local m = markers[k]
    if m then m:Hide(); m:ClearAllPoints(); pcall(m.SetParent, m, UIParent) end
    local bm = badgeMarks[k]
    if bm then bm:Hide(); bm:ClearAllPoints(); pcall(bm.SetParent, bm, UIParent) end
    plates[k], bars[k] = nil, nil
end
-- Drops a number's GUID link and any reservation.
local function forget(k)
    local guid = guidOf[k]
    if guid and numberByGuid[guid] == k then numberByGuid[guid] = nil end
    guidOf[k], reservedAt[k] = nil, nil
end
local function expireReserved(now)
    for k=1,enemyCount do
        if reservedAt[k] and now - reservedAt[k] >= GUID_GRACE then forget(k) end
    end
end
-- Combat ended or the zone changed: reservations are void, visible plates keep their numbers.
local function flushReserved()
    for k=1,enemyCount do if reservedAt[k] then forget(k) end end
end
-- The plate is gone. With reserve, a readable GUID keeps the number for GUID_GRACE seconds.
local function release(u, reserve)
    local k = numberOf[u]
    if not k then return end
    unmount(k)
    enemies[k], unitOf[k], numberOf[u], threatOf[k], labelCache[k] = nil, nil, nil, nil, nil
    EL.distAt[k], EL.distVal[k] = nil, nil
    local now = GetTime()
    freedAt[k] = now
    if reserve ~= false and guidOf[k] then reservedAt[k] = now else forget(k) end
end
-- Returns the number for a plate that has none, and whether it is a restored reservation.
local function assign(guid)
    local now, resting = GetTime(), nil
    expireReserved(now)
    local back = guid and numberByGuid[guid]
    if back and reservedAt[back] and not unitOf[back] then return back, true end
    for k=1,enemyCount do
        if not unitOf[k] and not reservedAt[k] then
            if not freedAt[k] or now - freedAt[k] >= REUSE_DELAY then return k end
            resting = resting or k
        end
    end
    if resting then return resting end
    -- Every number is on screen or reserved: the longest-reserved one makes room for the newcomer.
    local oldest
    for k=1,enemyCount do
        if reservedAt[k] and not unitOf[k] and (not oldest or reservedAt[k] < reservedAt[oldest]) then oldest = k end
    end
    if oldest then forget(oldest); return oldest end
end
-- The health bar a badge and marker hang on. Plater keeps its own unit frame in plate.unitFrame
-- (created lazily, possibly after NAME_PLATE_UNIT_ADDED); the default UI uses plate.UnitFrame.
-- Only plain field reads: nothing on the plate is written or measured (plates are restricted).
local function field(t, key)
    if type(t) ~= "table" then return nil end
    local ok, v = pcall(function() return t[key] end)
    if ok and type(v) == "table" and public(v) then return v end
end
local function findHealthBar(plate)
    local plater, blizzard = field(plate, "unitFrame"), field(plate, "UnitFrame")
    return field(plater, "healthBar") or field(blizzard, "healthBar") or field(blizzard, "HealthBarsContainer")
        or plater or blizzard or plate
end
ns.findHealthBar = findHealthBar
-- Machine-readable micro-marker on the health bar, shared with EnemyMarker.kt: a
-- 1-pixel black border around five 4x5-pixel cells [white][d1][d2][check][white], drawn at one unit per
-- physical pixel. v = k-1, d1 = v/6, d2 = v%6, check = (d1+d2+4)%6, digits as R, G, B, Y, C, M.
-- Android clicks the marker's centre, so it sits on the bar's vertical centre: the point with the most
-- room inside a 10-14 pixel bar and its hit area when the plate bobs or the camera turns (a marker on
-- the bottom edge put the click 4-5 pixels from the edge, and a few pixels of motion missed). It is
-- MARK_X pixels left of the centre so a centred health text stays readable.
local markPalette = {{1,0,0},{0,1,0},{0,0,1},{1,1,0},{0,1,1},{1,0,1}}
local MARK_CELL_W, MARK_CELL_H, MARK_CELLS, MARK_X = 4, 5, 5, -24
local function markerColors(k)
    local v = k - 1
    local d1, d2 = math.floor(v/6), v%6
    return {{1,1,1}, markPalette[d1+1], markPalette[d2+1], markPalette[(d1+d2+4)%6+1], {1,1,1}}
end
ns.markerColors = markerColors
local function markerScale(m)
    local _, h = GetPhysicalScreenSize()
    if h and h > 0 then m:SetScale(768/h) end
end
-- Bar markers use k (1..13). Badge markers use encode 13+k so a scan can tell the number
-- in front of the plate from the click point on the bar (EnemyMarker.badgeIndex).
local function marker(k, store, code)
    store = store or markers
    code = code or k
    if store[k] then return store[k] end
    local m = CreateFrame("Frame", nil, UIParent)
    m:EnableMouse(false)
    if m.SetMouseClickEnabled then m:SetMouseClickEnabled(false) end
    if m.SetMouseMotionEnabled then m:SetMouseMotionEnabled(false) end
    if m.SetIgnoreParentAlpha then m:SetIgnoreParentAlpha(true) end
    -- Pixel exact regardless of the plate's own (distance or Plater) scale.
    if m.SetIgnoreParentScale then m:SetIgnoreParentScale(true) end
    markerScale(m)
    m:SetSize(MARK_CELLS*MARK_CELL_W + 2, MARK_CELL_H + 2)
    local function solid(layer, sub, x, w, rgb)
        local t = m:CreateTexture(nil, layer, nil, sub)
        t:SetPoint("TOPLEFT", m, "TOPLEFT", x, -(x == 0 and 0 or 1)); t:SetSize(w, x == 0 and MARK_CELL_H + 2 or MARK_CELL_H)
        if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
        if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
        t:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
        return t
    end
    m.border = solid("ARTWORK", 0, 0, MARK_CELLS*MARK_CELL_W + 2, {0,0,0})
    m.cells = {}
    for i, rgb in ipairs(markerColors(code)) do m.cells[i] = solid("OVERLAY", 0, 1 + (i-1)*MARK_CELL_W, MARK_CELL_W, rgb) end
    m:Hide()
    store[k] = m
    return m
end
local function levelOf(frame)
    local level = frame and readable(frame.GetFrameLevel, frame)
    return type(level) == "number" and level or 0
end
-- Nameplates live on WorldFrame at BACKGROUND; the minimap (MinimapCluster / Minimap) sits in
-- UIParent at LOW or MEDIUM. Plater often raises its unitFrame or healthBar above that, which
-- is why its bars clear the minimap while a badge that only inherited the raw plate's
-- BACKGROUND strata would be covered. Overlays use at least HIGH (above the default minimap,
-- below DIALOG / FULLSCREEN_DIALOG / TOOLTIP popups) and follow the host when it is already higher.
local STRATA_RANK = {
    BACKGROUND = 1, LOW = 2, MEDIUM = 3, HIGH = 4,
    DIALOG = 5, FULLSCREEN = 6, FULLSCREEN_DIALOG = 7, TOOLTIP = 8
}
local OVERLAY_MIN_STRATA = "HIGH"
local function strataOf(frame)
    local s = frame and readable(frame.GetFrameStrata, frame)
    if type(s) == "string" and STRATA_RANK[s] then return s end
end
local function maxStrata(...)
    local best, bestRank = OVERLAY_MIN_STRATA, STRATA_RANK[OVERLAY_MIN_STRATA]
    for i = 1, select("#", ...) do
        local s = select(i, ...)
        local r = type(s) == "string" and STRATA_RANK[s]
        if r and r > bestRank then best, bestRank = s, r end
    end
    return best
end
local function uiFrame(name)
    local ok, v = pcall(function() return _G[name] end)
    if ok and type(v) == "table" and public(v) then return v end
end
local function overlayStrata(plate, bar)
    return maxStrata(
        OVERLAY_MIN_STRATA,
        strataOf(plate),
        strataOf(bar),
        strataOf(field(plate, "unitFrame")),
        strataOf(field(plate, "UnitFrame"))
    )
end
local function overlayBaseLevel(plate, bar, strata)
    local base = math.max(levelOf(plate), levelOf(bar))
    local function consider(name)
        local mm = uiFrame(name)
        if not mm then return end
        -- Only frames in the same strata compete; a MEDIUM minimap cannot cover a HIGH overlay.
        local s = strataOf(mm)
        if not s or s == strata then base = math.max(base, levelOf(mm)) end
    end
    consider("MinimapCluster")
    consider("Minimap")
    return base
end
-- Raises frame above the minimap and at least as high as the plate / Plater bar.
-- offset 10 = marker (on the bar), 20 = badge (beside it, above the marker).
local function applyOverlayLayer(frame, plate, bar, offset)
    local strata = overlayStrata(plate, bar)
    if frame.SetFrameStrata then pcall(frame.SetFrameStrata, frame, strata) end
    local base = overlayBaseLevel(plate, bar, strata)
    frame:SetFrameLevel(math.min(9000, base + offset))
    return base
end
-- Puts marker m on the plate's health bar; returns the base frame level of plate and bar.
local function anchorMarker(m, plate, bar)
    if not (bar ~= plate and pcall(m.SetParent, m, bar)) then pcall(m.SetParent, m, plate) end
    local base = applyOverlayLayer(m, plate, bar, 10)
    -- Vertically centred on the bar, just left of its centre text (offsets are physical pixels).
    -- A plate drawn in front also hides this marker, so a click never lands on the wrong unit.
    m:ClearAllPoints(); m:SetPoint("CENTER", bar, "CENTER", MARK_X, 0)
    if m.SetIgnoreParentScale then m:SetIgnoreParentScale(true) end
    if m.SetIgnoreParentAlpha then m:SetIgnoreParentAlpha(true) end
    markerScale(m)
    return base
end
local function mount(k, unit)
    if not (C_NamePlate and C_NamePlate.GetNamePlateForUnit) then return false end
    local ok, plate = pcall(C_NamePlate.GetNamePlateForUnit, unit)
    if not ok or not public(plate) or type(plate) ~= "table" then return false end
    local b, m = badge(k), marker(k)
    -- Re-anchor when the plate is recycled or Plater attaches its health bar after the plate appeared.
    local bar = findHealthBar(plate)
    if plates[k] ~= plate or bars[k] ~= bar then
        for j, other in pairs(plates) do if j ~= k and other == plate then unmount(j) end end
        if not pcall(b.SetParent, b, plate) then return false end
        -- The marker overlaps the bar, so it lives on the bar itself: Plater can give its unit frame a
        -- different strata from the Blizzard plate (or reparent it), and a marker left on the plate is
        -- then drawn underneath the bar it marks while the badge beside it still shows.
        anchorMarker(m, plate, bar)
        -- Numbers sit left of the bar, so overlapping plates still show them in a column.
        b:ClearAllPoints(); b:SetPoint("RIGHT", bar, "LEFT", -4, 0)
        if b.SetIgnoreParentAlpha then b:SetIgnoreParentAlpha(true) end
        -- Color-code just under the 34-unit disc so the number stays readable (encode 13+k,
        -- distinct from the bar marker). Android adds BADGE_MARK_TO_NUMBER_Y to the scanned
        -- centre to recover the glyph. Offsets are badge-frame units (Y up in WoW).
        local bm = marker(k, badgeMarks, 13 + k)
        if not pcall(bm.SetParent, bm, b) then pcall(bm.SetParent, bm, plate) end
        bm:ClearAllPoints(); bm:SetPoint("CENTER", b, "CENTER", 0, -22)
        if bm.SetIgnoreParentScale then bm:SetIgnoreParentScale(true) end
        if bm.SetIgnoreParentAlpha then bm:SetIgnoreParentAlpha(true) end
        markerScale(bm)
        plates[k], bars[k] = plate, bar
    end
    -- Re-apply every scan so a late Plater strata change or a HIGH minimap is picked up.
    applyOverlayLayer(m, plate, bar, 10)
    applyOverlayLayer(b, plate, bar, 20)
    local bm = badgeMarks[k]
    if bm then
        applyOverlayLayer(bm, plate, bar, 21)
        if bm.SetIgnoreParentScale then bm:SetIgnoreParentScale(true) end
        markerScale(bm)
    end
    if showBadges then
        b:Show()
        if bm then bm:Show() end
    else
        b:Hide()
        if bm then bm:Hide() end
    end
    m:Show()
    return true
end
-- Hostile and neutral units both pass UnitCanAttack. When that answer is restricted, a
-- readable reaction of neutral or worse that is not marked friendly counts as well.
local function attackable(unit)
    local can = readable(UnitCanAttack, "player", unit)
    if can ~= nil then return can == true end
    local reaction = readable(UnitReaction, unit, "player")
    return type(reaction) == "number" and reaction <= 4 and readable(UnitIsFriend, "player", unit) == false
end
function EL.isBoss(unit, cls)
    if cls == 4 then return true end
    local lv = readable(UnitLevel, unit) or (UnitEffectiveLevel and readable(UnitEffectiveLevel, unit))
    if type(lv) == "number" and lv < 0 then return true end
    if UnitIsBossMob and readable(UnitIsBossMob, unit) == true then return true end
    for b = 1, 8 do
        local bu = "boss" .. b
        if readable(UnitExists, bu) and readable(UnitIsUnit, unit, bu) == true then return true end
    end
    return false
end
function EL.probeDistance(unit)
    local anyFalse = false
    if CheckInteractDistance then
        local d3 = readable(CheckInteractDistance, unit, 3)
        if d3 == true then return 1 elseif d3 == false then anyFalse = true end
        local d2 = readable(CheckInteractDistance, unit, 2)
        if d2 == true then return 1 elseif d2 == false then anyFalse = true end
    end
    local itemRange = C_Item and C_Item.IsItemInRange
    if itemRange then
        local r10 = readable(itemRange, 32321, unit)
        if r10 == true then return 1 elseif r10 == false then anyFalse = true end
        local r15 = readable(itemRange, 1251, unit)
        if r15 == true then return 2 elseif r15 == false then anyFalse = true end
        local r20 = readable(itemRange, 21519, unit)
        if r20 == true then return 2 elseif r20 == false then anyFalse = true end
    end
    if CheckInteractDistance then
        local d4 = readable(CheckInteractDistance, unit, 4)
        if d4 == true then return 3 elseif d4 == false then anyFalse = true end
    end
    if itemRange then
        local r30 = readable(itemRange, 1180, unit)
        if r30 == true then return 3 elseif r30 == false then anyFalse = true end
        local r40 = readable(itemRange, 28767, unit)
        if r40 == true then return 4 elseif r40 == false then return 5 end
    end
    if LibStub and not EL.rcChecked then
        EL.rcChecked = true
        local ok, lib = pcall(LibStub, "LibRangeCheck-3.0", true)
        if ok and type(lib) == "table" and lib.GetHarmMaxChecker then EL.rc = lib end
    end
    if EL.rc then
        for tier, yds in ipairs({10, 20, 30, 40}) do
            local okC, fn = pcall(EL.rc.GetHarmMaxChecker, EL.rc, yds, true)
            if okC and type(fn) == "function" then
                local inR = readable(fn, unit)
                if inR == true then return tier elseif inR == false then anyFalse = true end
            end
        end
    end
    if UnitInRange then
        local uir = readable(UnitInRange, unit)
        if uir == true then return 4 elseif uir == false then return 5 end
    end
    return anyFalse and 4 or 0
end
function EL.distanceTier(k, unit)
    local now = GetTime()
    local due = EL.distAt[k]
    if due and now < due and EL.distVal[k] ~= nil then return EL.distVal[k] end
    local tier = EL.probeDistance(unit)
    EL.distAt[k], EL.distVal[k] = now + 0.25, tier
    return tier
end
local function updateUnit(u)
    local unit = "nameplate"..u
    if not readable(UnitExists, unit) then release(u); return end
    if not attackable(unit) or readable(UnitIsDead, unit) then release(u, false); return end
    -- Only a readable GUID (a string) is ever compared or used as a key.
    local guid = readable(UnitGUID, unit)
    if type(guid) ~= "string" then guid = nil end
    local k = numberOf[u]
    -- The token was recycled for another mob without a removal event.
    if k and guid and guidOf[k] and guidOf[k] ~= guid then release(u); k = nil end
    if not k then
        k = assign(guid)
        if not k then return end -- More than twelve: wait for a number to free up.
        numberOf[u], unitOf[k], freedAt[k], reservedAt[k] = k, u, nil, nil
    end
    if guid and guidOf[k] ~= guid then
        forget(k)
        guidOf[k], numberByGuid[guid] = guid, k
    end
    local state = enemies[k] or {}
    state.target = readable(UnitIsUnit, unit, "target") == true
    state.class = classCodes[readable(UnitClassification, unit) or ""] or 0
    state.boss = EL.isBoss(unit, state.class)
    state.tap = readable(UnitIsTapDenied, unit) == true
    state.combat = readable(UnitAffectingCombat, unit) == true
    enemies[k] = state
    if mount(k, unit) then style(badges[k], state) else unmount(k) end
end
-- The current target's plate when it has no number of its own (a friendly or non-attackable NPC, or
-- a thirteenth enemy) carries marker TARGET_MARK, so Android can click the target's plate directly.
-- A numbered target needs none: the relay flags its number as the target. Never on the player.
local TARGET_MARK = 13
local targetPlate, targetBar
local function hideTargetMarker()
    local m = markers[TARGET_MARK]
    if m and (targetPlate or m:IsShown()) then m:Hide(); m:ClearAllPoints(); pcall(m.SetParent, m, UIParent) end
    targetPlate, targetBar = nil, nil
end
ns.hideTargetMarker = hideTargetMarker
local function updateTargetMarker()
    if not readable(UnitExists, "target") or readable(UnitIsUnit, "target", "player") == true then return hideTargetMarker() end
    for k=1,enemyCount do
        if unitOf[k] and plates[k] and enemies[k] and enemies[k].target then return hideTargetMarker() end
    end
    if not (C_NamePlate and C_NamePlate.GetNamePlateForUnit) then return hideTargetMarker() end
    local ok, plate = pcall(C_NamePlate.GetNamePlateForUnit, "target")
    if not ok or not public(plate) or type(plate) ~= "table" then return hideTargetMarker() end
    local m = marker(TARGET_MARK)
    local bar = findHealthBar(plate)
    if targetPlate ~= plate or targetBar ~= bar then
        anchorMarker(m, plate, bar)
        targetPlate, targetBar = plate, bar
    end
    applyOverlayLayer(m, plate, bar, 10)
    m:Show()
end
-- What the game itself has under the cursor, so the phone presses only once the game has taken
-- a moved cursor (the drawn cursor moves at once, the game's hover a few frames later). Per
-- number: 0 unknown (secret or no answer), 1 not under the cursor, 2 under the cursor. The
-- current target under the cursor is kept apart (true only when readable).
local hoverOf, hoverTarget = {}, false
-- How the game takes input right now (version 4, in the first number's hover word): 1 known, 2 gamepad mode
-- (IsUsingGamepad: after stick input the game hides the cursor and plates take no mouse at all),
-- 4 mouselook (camera mode, cursor hidden), 8 gamepad free look. The phone wakes the mouse and
-- waits for a plain mouse state before it moves onto a plate.
local inputMode = 0
local function readInputMode()
    local pad = readable(IsUsingGamepad)
    if pad == nil then
        local mouse = readable(IsUsingMouse)
        if mouse ~= nil then pad = not mouse end
    end
    if pad == nil then return 0 end
    local mode = 1 + (pad and 2 or 0)
    if readable(IsMouselooking) == true then mode = mode + 4 end
    if readable(IsGamePadFreelookEnabled) == true then mode = mode + 8 end
    return mode
end
local function readHover()
    local changed = false
    local mode = readInputMode()
    if mode ~= inputMode then inputMode, changed = mode, true end
    local any = readable(UnitExists, "mouseover")
    for k=1,enemyCount do
        local v = 0
        local u = unitOf[k]
        if any == false then v = 1
        elseif any == true and u then
            local same = readable(UnitIsUnit, "mouseover", "nameplate"..u)
            if same == true then v = 2 elseif same == false then v = 1 end
        end
        if hoverOf[k] ~= v then hoverOf[k], changed = v, true end
    end
    local t = any == true and readable(UnitIsUnit, "mouseover", "target") == true
    if t ~= hoverTarget then hoverTarget, changed = t, true end
    return changed
end
-- Enemy trailer: magic, version, flags (1 combat, 2 has target, 4*cycle key token, 2048 the
-- target is under the cursor), count + 16*target sequence, then per number its value, state bits
-- (1 exists, 2 target, 4 tap denied, 8 in combat, 16*classification) and its hover word (see readHover).
-- The target sequence (0..255) steps on every PLAYER_TARGET_CHANGED, so the phone sees a Tab press
-- land even when the target moved between two unnumbered units (a thirteenth enemy, an unplated one).
-- The first number's hover word also carries 4*input mode (see readInputMode): the count word has
-- no room left once it holds the sequence.
local targetSeq, targetUrgent = 0, false
-- Version 5: each number's value word also carries its threat (see "Threat") above its low four
-- bits: 16*threat code (0..6) + 128*attacked by the player + 256*holder code (0..13).

local function publishEnemies()
    local pos,sum=enemyStart,0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    local flags=0
    if InCombatLockdown() or readable(UnitAffectingCombat, "player") then flags=1 end
    if readable(UnitExists, "target") then flags=flags+2 end
    -- Version 2: the flags word also carries the key token of "target nearest enemy" above bit 1.
    flags=flags+4*(cycleToken or 0)
    -- Version 3: bit 11 says the current target is under the cursor.
    if hoverTarget then flags=flags+2048 end
    -- Version 4: the count word also carries the target sequence above its low four bits, and the
    -- first number's hover word the input mode above its low two bits.
    emit(0xE4A); emit(5); emit(flags); emit(enemyCount + 16*targetSeq)
    for k=1,enemyCount do
        local state, u = enemies[k], unitOf[k]
        local bits = 0
        if state and u then
            bits=1+(state.target and 2 or 0)+(state.tap and 4 or 0)+(state.combat and 8 or 0)+state.class*16
        end
        -- The third word was a key token before version 2; it now carries the hover state.
        local hover = u and hoverOf[k] or 0
        if k == 1 then hover = hover + 4*inputMode end
        local value = k
        local t = u and threatOf[k]
        if t then value = k + 16*t.code + (t.attack and 128 or 0) + 256*t.holder end
        emit(value); emit(bits); emit(hover)
    end
    put(pos,sum)
end
-- Party roster. Entry 0 is the player, entries 1..4 are party1..party4. Names go over the wire
-- as UTF-8 bytes (clipped to a whole character, realm never appended), the class as the numeric
-- classID, and the key token is the player's own TARGETSELF / TARGETPARTYMEMBERn key (or a spare
-- chord bound in bind()). The phone presses that key, so targeting never depends on the name and
-- works with any characters or realm. Only readable answers count: a secret name or class keeps the
-- last readable one for that unit, and a member who left clears the entry.
-- A secret answer is never compared, formatted or used as a key: such a member is relayed as
-- "unknown" in the trailer and its health is read from the pixel strip below instead.
-- Readable string from a FontString GetText or a plain string field (Plater stores either).
-- CRITICAL: always check issecretvalue BEFORE string comparison/length/concatenation; in Midnight
-- instances FontString:GetText() returns a secret string whose `== ""` throws a Lua error.
local function utf8Clip(s, limit)
    if #s <= limit then return s end
    local cut = limit
    while cut > 0 do
        local b = s:byte(cut+1)
        if b and b >= 0x80 and b < 0xC0 then cut = cut - 1 else break end
    end
    return s:sub(1, cut)
end
function EL.cleanPlainName(v)
    if v == nil then return nil end
    if issecretvalue and issecretvalue(v) then return nil end
    if type(v) ~= "string" then return nil end
    local ok, s = pcall(function()
        if v == "" then return "" end
        -- Strip WoW color escape tags and collapse wrapped newlines/spaces into single ASCII spaces.
        local cleaned = v:gsub("|c%x%x%x%x%x%x%x%x", ""):gsub("|r", ""):gsub("[%c%s]+", " "):match("^%s*(.-)%s*$")
        if not cleaned or cleaned == "" then return "" end
        if #cleaned > maxNameBytes then cleaned = utf8Clip(cleaned, maxNameBytes) end
        return cleaned
    end)
    if ok and type(s) == "string" and s ~= "" then return s end
end
local function regionText(parent, key)
    if type(parent) ~= "table" or type(key) ~= "string" then return end
    local ok, region = pcall(function() return parent[key] end)
    if not ok or region == nil then return end
    if issecretvalue and issecretvalue(region) then return end
    if type(region) == "string" then return EL.cleanPlainName(region) end
    if type(region) ~= "table" then return end
    local okText, text = pcall(function() return region.GetText and region:GetText() end)
    if not okText then return end
    return EL.cleanPlainName(text)
end
local function plateUnitFrame(plate)
    if type(plate) ~= "table" then return end
    local ok, v = pcall(function() return plate.UnitFrame or plate.unitFrame end)
    if ok and type(v) == "table" then return v end
end
-- Prefer UnitName/GetUnitName/UnitNameUnmodified; if those are secret or blank (common for
-- instance trash — UnitLevel still answers while the name is secret), try target alias, Plater
-- and Blizzard nameplate FontStrings, and C_TooltipInfo. Never invent a name when secret.
local function enemyUnitName(unit, isTarget)
    local ok, n = pcall(unitDisplayName, unit)
    local cleaned = ok and EL.cleanPlainName(n)
    if cleaned then return cleaned end
    if GetUnitName then
        local g = EL.cleanPlainName(readable(GetUnitName, unit, false))
        if g then return g end
    end
    local direct = EL.cleanPlainName(readable(UnitName, unit))
    if direct then return direct end
    if UnitNameUnmodified then
        local unmod = EL.cleanPlainName(readable(UnitNameUnmodified, unit))
        if unmod then return unmod end
    end
    if isTarget then
        local tok, tn = pcall(unitDisplayName, "target")
        local tc = (tok and EL.cleanPlainName(tn))
            or (GetUnitName and EL.cleanPlainName(readable(GetUnitName, "target", false)))
            or EL.cleanPlainName(readable(UnitName, "target"))
            or (UnitNameUnmodified and EL.cleanPlainName(readable(UnitNameUnmodified, "target")))
        if tc then return tc end
    end
    if C_NamePlate and C_NamePlate.GetNamePlateForUnit then
        local pok, plate = pcall(C_NamePlate.GetNamePlateForUnit, unit)
        if pok and type(plate) == "table" then
            local uf = plateUnitFrame(plate)
            local keys = {"unitName", "name", "Name", "DisplayedName", "CurrentName", "namePlateUnitName",
                "unitNameInternal", "unitFullNameInternal", "CurrentUnitNameString", "ActorNameSpecial"}
            for _, key in ipairs(keys) do
                local t = regionText(uf, key) or regionText(plate, key)
                if t then return t end
            end
            if uf then
                local okA, anchor = pcall(function() return uf.NameAnchor or uf.nameAnchor end)
                if okA and type(anchor) == "table" then
                    for _, key in ipairs({"unitName", "name", "Name", "DisplayedName"}) do
                        local t = regionText(anchor, key)
                        if t then return t end
                    end
                end
                -- Plater nests its main FontString under unitFrame.healthBar.unitName.
                local okH, bar = pcall(function() return uf.healthBar or uf.HealthBar end)
                if okH and type(bar) == "table" then
                    for _, key in ipairs({"unitName", "name", "Name", "DisplayedName"}) do
                        local t = regionText(bar, key)
                        if t then return t end
                    end
                end
            end
        end
    end
    if C_TooltipInfo and C_TooltipInfo.GetUnit then
        local tok, tip = pcall(C_TooltipInfo.GetUnit, unit)
        if tok and public(tip) and type(tip) == "table" and public(tip.lines) and type(tip.lines) == "table" then
            local line1 = tip.lines[1]
            if public(line1) and type(line1) == "table" then
                local lt = EL.cleanPlainName(line1.leftText)
                if lt then return lt end
            end
        end
    end
    return ""
end
-- On-demand secret-name bitmap atlas (WFP_EnemyNameAtlas): when inside a dungeon/raid where
-- UnitName("nameplateN") returns a Midnight secret string, Lua cannot inspect its bytes, but
-- WoW's FontString:SetText(secretName) renders it natively. Flashes at TOPLEFT(8,-12) for 0.24s
-- only when Android requests a capture upon opening the enemy menu, then hides automatically.
function EL.ensureAtlas()
    if EL.atlas then return EL.atlas end
    local af = CreateFrame("Frame", "WFP_EnemyNameAtlas", UIParent)
    af:SetFrameStrata("TOOLTIP")
    af:SetFrameLevel(250)
    af:EnableMouse(false)
    if af.SetIgnoreParentScale then af:SetIgnoreParentScale(true) end
    if af.SetIgnoreParentAlpha then af:SetIgnoreParentAlpha(true) end
    local bg = af:CreateTexture(nil, "BACKGROUND")
    bg:SetAllPoints()
    bg:SetColorTexture(0, 0, 0, 1)
    for i = 1, 21 do
        local t = snapTex(af:CreateTexture(nil, "OVERLAY"))
        t:SetPoint("TOPLEFT", af, "TOPLEFT", i - 1, 0)
        t:SetSize(1, EL.HEADER_H)
        EL.headerCells[i] = t
    end
    local fontPath = STANDARD_TEXT_FONT
    if (not fontPath or fontPath == "") and GameFontNormal and GameFontNormal.GetFont then
        local okF, fp = pcall(GameFontNormal.GetFont, GameFontNormal)
        if okF and type(fp) == "string" and fp ~= "" then fontPath = fp end
    end
    fontPath = fontPath or "Fonts\\FRIZQT__.TTF"
    for k = 1, 12 do
        local cell = CreateFrame("Frame", nil, af)
        cell:EnableMouse(false)
        if cell.SetClipsChildren then cell:SetClipsChildren(true) end
        cell:SetSize(EL.CELL_W, EL.CELL_H)
        local fs = cell:CreateFontString(nil, "OVERLAY")
        fs:SetFont(fontPath, 13, "")
        fs:SetTextColor(1, 1, 1, 1)
        if fs.SetShadowOffset then fs:SetShadowOffset(0, 0) end
        fs:SetJustifyH("LEFT")
        fs:SetJustifyV("MIDDLE")
        if fs.SetWordWrap then fs:SetWordWrap(false) end
        if fs.SetNonSpaceWrap then fs:SetNonSpaceWrap(false) end
        if fs.SetMaxLines then fs:SetMaxLines(1) end
        -- Anchor without fixed FontString width so space-separated names never word-break onto a hidden 2nd line; cell:SetClipsChildren clips cleanly.
        fs:SetPoint("LEFT", cell, "LEFT", 3, 0)
        EL.cells[k] = cell
        EL.slots[k] = fs
    end
    af:Hide()
    EL.atlas = af
    return af
end
function EL.showAtlas()
    if enemyCount == 0 then return end
    local maxK = 0
    for k = 1, enemyCount do
        if enemies[k] and unitOf[k] then maxK = k end
    end
    if maxK == 0 then
        if EL.atlas then EL.atlas:Hide() end
        EL.hideAt = nil
        return
    end
    local af = EL.ensureAtlas()
    local pw, ph = GetPhysicalScreenSize()
    local parentScale = not af.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if ph and ph > 0 and parentScale > 0 then af:SetScale(768 / ph / parentScale) end
    local availW = math.max(240, math.floor((pw and pw > 0) and pw or 720) - 16)
    local cols = math.min(6, math.max(2, math.floor(availW / EL.CELL_W)))
    local rows = math.ceil(maxK / cols)
    af:ClearAllPoints()
    af:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 8, -12)
    af:SetSize(cols * EL.CELL_W, EL.HEADER_H + rows * EL.CELL_H)
    EL.seq = (EL.seq + 1) % 6
    local maskLo, maskHi = 0, 0
    for i, rgb in ipairs(EL.SIG) do
        EL.headerCells[i]:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
    end
    local pSeq = EL.PALETTE[EL.seq + 1]
    local pCols = EL.PALETTE[cols]
    local pRows = EL.PALETTE[rows]
    EL.headerCells[5]:SetColorTexture(pSeq[1], pSeq[2], pSeq[3], 1)
    EL.headerCells[6]:SetColorTexture(pCols[1], pCols[2], pCols[3], 1)
    EL.headerCells[7]:SetColorTexture(pRows[1], pRows[2], pRows[3], 1)
    for k = 1, 12 do
        local cell = EL.cells[k]
        local fs = EL.slots[k]
        local u = unitOf[k]
        local active = k <= maxK and enemies[k] ~= nil and u ~= nil
        local hc = EL.headerCells[7 + k]
        if active then
            hc:SetColorTexture(1, 1, 1, 1)
            if k <= 6 then maskLo = maskLo + (2 ^ (k - 1)) else maskHi = maskHi + (2 ^ (k - 7)) end
            local col = (k - 1) % cols
            local row = math.floor((k - 1) / cols)
            cell:ClearAllPoints()
            cell:SetPoint("TOPLEFT", af, "TOPLEFT", col * EL.CELL_W, -(EL.HEADER_H + row * EL.CELL_H))
            local unit = "nameplate" .. u
            -- Forever 1.60.1 splits space-separated names across UnitName's two return values (first, surname);
            -- GetUnitName(unit, false) returns the complete joined display string (plain or Midnight secret string).
            local drawn = false
            if GetUnitName then
                local gok, gName = pcall(GetUnitName, unit, false)
                local hasG = gok and ((issecretvalue and issecretvalue(gName)) or (type(gName) == "string" and gName ~= ""))
                if hasG and pcall(fs.SetText, fs, gName) then drawn = true end
            end
            if not drawn and UnitName then
                local ok, n1, n2 = pcall(UnitName, unit)
                if ok then
                    if public(n1) and type(n1) == "string" and n1 ~= "" and public(n2) and type(n2) == "string" and n2 ~= "" and n2 ~= n1
                        and (foreverNames or readable(UnitIsPlayer, unit) == false) then
                        local sep = nameConstants and nameConstants.CHARACTERNAME_SURNAME_SEPARATOR
                        if type(sep) ~= "string" or sep == "" then sep = " " end
                        drawn = pcall(fs.SetText, fs, n1 .. sep .. n2)
                    elseif (issecretvalue and issecretvalue(n1)) or (type(n1) == "string" and n1 ~= "") then
                        drawn = pcall(fs.SetText, fs, n1)
                    end
                end
            end
            if not drawn then fs:SetText("") end
            cell:Show()
        else
            hc:SetColorTexture(0, 0, 0, 1)
            fs:SetText("")
            cell:Hide()
        end
    end
    local chk = (EL.seq + cols * 3 + rows * 7 + maskLo * 5 + maskHi * 11) % 36
    local d1, d2 = math.floor(chk / 6), chk % 6
    local p1, p2 = EL.PALETTE[d1 + 1], EL.PALETTE[d2 + 1]
    EL.headerCells[20]:SetColorTexture(p1[1], p1[2], p1[3], 1)
    EL.headerCells[21]:SetColorTexture(p2[1], p2[2], p2[3], 1)
    EL.hideAt = GetTime() + 0.24
    af:Show()
end
-- Enemy level + name + boss/distance trailer for enemy menus and enemy monitor (below threat holder cells).
function EL.publishLabels()
    local pos,sum=EL.start,0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(0xE4C); emit(1); emit(EL.ENTRIES); emit(0)
    for k=1,EL.ENTRIES do
        local level, name, isBoss, dist = 0, "", false, 0
        local u = unitOf[k]
        local state = enemies[k]
        if state and u then
            local unit = "nameplate"..u
            local lv = readable(UnitLevel, unit) or (UnitEffectiveLevel and readable(UnitEffectiveLevel, unit))
            if type(lv) == "number" then
                if lv < 0 then level = 255
                elseif lv > 0 then level = math.min(254, math.floor(lv)) end
            end
            isBoss = state.boss == true or level == 255 or EL.isBoss(unit, state.class)
            state.boss = isBoss
            dist = EL.distanceTier(k, unit)
            local ok, n = pcall(enemyUnitName, unit, state.target == true)
            if ok and type(n) == "string" and n ~= "" then name = utf8Clip(n, EL.NAME_BYTES) end
            local guid = guidOf[k]
            local cached = labelCache[k]
            if name ~= "" then
                labelCache[k] = {level = level > 0 and level or (cached and cached.level or 0), name = name}
                if type(guid) == "string" then nameByGuid[guid] = name end
            else
                -- Sticky number cache, then GUID cache: instance trash often loses UnitName while
                -- the plate still shows (or previously showed) a readable title.
                if cached and type(cached.name) == "string" and cached.name ~= "" then
                    name = cached.name
                    if level == 0 and type(cached.level) == "number" then level = cached.level end
                elseif type(guid) == "string" and type(nameByGuid[guid]) == "string" and nameByGuid[guid] ~= "" then
                    name = nameByGuid[guid]
                    labelCache[k] = {level = level, name = name}
                end
            end
            if level > 0 and labelCache[k] then labelCache[k].level = level end
        end
        local levelWord = level + (isBoss and 256 or 0) + dist * 512
        emit(levelWord); emit(#name)
        for i=1,EL.NAME_BYTES do
            local b = name:byte(i) or 0
            emit(b)
        end
    end
    put(pos,sum)
end
-- Health percent 0..100 for a unit, or nil when it cannot be read right now. Plain numbers are
-- divided here; when the client hides them (combat, instances) UnitHealthPercent is asked next
-- (scaled to 0..100 by the client's own curve when there is one, otherwise a 0..1 fraction).
-- A secret answer is never compared, formatted or used as a key: such a member is relayed as
-- "unknown" in the trailer and its health is read from the pixel strip below instead.
function PT.healthPercent(unit)
    local cur, max = readable(UnitHealth, unit), readable(UnitHealthMax, unit)
    if type(cur) == "number" and type(max) == "number" and max > 0 then
        return math.max(0, math.min(100, math.floor(cur / max * 100 + .5)))
    end
    if UnitHealthPercent then
        local scale = CurveConstants and CurveConstants.ScaleTo100
        local pct = readable(UnitHealthPercent, unit, false, scale)
        if type(pct) == "number" and pct == pct then
            if not scale then pct = pct * 100 end
            return math.max(0, math.min(100, math.floor(pct + .5)))
        end
    end
end
function PT.targetCell(e)
    if PT.partyTargetCells[e] then return PT.partyTargetCells[e] end
    local i = partyStart + PARTY_CELLS + e
    local x, y = G2.cellPos(i)
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(1, 1); back:SetColorTexture(0, 0, 0, 1)
    local lit = snapTex(f:CreateTexture(nil, "OVERLAY", nil, 1))
    lit:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); lit:SetSize(1, 1); lit:SetColorTexture(1, 1, 1, 1)
    lit:SetAlpha(0)
    lit._cellIdx = i
    lit._back = back
    PT.partyTargetCells[e] = lit
    return lit
end
function PT.clearTargetCell(e)
    local c = PT.partyTargetCells[e]
    if c then c:SetAlpha(0) end
end
function PT.driveTargetCell(e, secretBool)
    local c = PT.targetCell(e)
    if c.SetAlphaFromBoolean and pcall(c.SetAlphaFromBoolean, c, secretBool, 1, 0) then
        return true
    end
    c:SetAlpha(0)
    return false
end
function PT.bar(e)
    if PT.bars[e] then return PT.bars[e] end
    local x, y = G2.stripPos(e)
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(18, 1); back:SetColorTexture(0, 0, 0, 1)
    local bar = CreateFrame("StatusBar", nil, f)
    bar:SetPoint("TOPLEFT", f, "TOPLEFT", x+1, -y); bar:SetSize(16, 1)
    bar:SetStatusBarTexture(white8); bar:SetStatusBarColor(1, 1, 1, 1)
    bar:SetMinMaxValues(0, 1); bar:SetValue(0); bar:EnableMouse(false)
    bar._back = back
    PT.bars[e] = bar
    return bar
end
-- StatusBar:SetMinMaxValues/SetValue take secret numbers, so the raw UnitHealth/UnitHealthMax pair
-- (the idiom every unit frame uses) keeps the strip correct while Lua itself can read nothing.
function PT.driveHealthBar(e, unit, exists)
    local bar = PT.bar(e)
    if exists then
        if UnitHealth and UnitHealthMax and pcall(function()
            bar:SetMinMaxValues(0, UnitHealthMax(unit)); bar:SetValue(UnitHealth(unit))
        end) then return end
        local scale = CurveConstants and CurveConstants.ScaleTo100
        if UnitHealthPercent and scale and pcall(function()
            bar:SetMinMaxValues(0, 100); bar:SetValue(UnitHealthPercent(unit, false, scale))
        end) then return end
    end
    bar:SetMinMaxValues(0, 1); bar:SetValue(0)
end
function PT.update()
    for e=0,PARTY_ENTRIES-1 do
        local unit = e == 0 and "player" or "party"..e
        local st = PT.state[e] or {}
        PT.state[e] = st
        local exists = readable(UnitExists, unit)
        if exists ~= nil then st.exists = exists and true or false
        elseif e == 0 and st.exists == nil then st.exists = true end
        if st.exists then
            local ok, name = pcall(unitDisplayName, unit)
            if ok and type(name) == "string" and name ~= "" then st.name = utf8Clip(name, PARTY_NAME_BYTES) end
            local classOk, _, token = pcall(UnitClass, unit)
            if classOk and public(token) and type(token) == "string" then st.class = PT.classIds[token] or 0 end
            st.dead = readable(UnitIsDeadOrGhost, unit) == true
            st.offline = readable(UnitIsConnected, unit) == false
            -- A reading that is unreadable now is never replaced by an old one: the trailer says
            -- "unknown" and the strip (driven below) carries the live value.
            local hp = PT.healthPercent(unit)
            if st.dead then hp = 0 end
            st.hp = hp
            local thOk, th = pcall(UnitThreatSituation or function() end, unit)
            st.threat = (thOk and public(th) and type(th) == "number" and th >= 0 and th <= 3) and (math.floor(th) + 1) or 0
            local tOk, isTarget = pcall(UnitIsUnit or function() end, unit, "target")
            if tOk and public(isTarget) then
                st.target = isTarget == true
                st.targetSecret = false
                PT.clearTargetCell(e)
            elseif tOk and isTarget ~= nil and PT.driveTargetCell(e, isTarget) then
                st.target = false
                st.targetSecret = true
            else
                st.target = false
                st.targetSecret = false
                PT.clearTargetCell(e)
            end
        elseif exists ~= nil then
            st.name, st.class, st.dead, st.offline, st.hp, st.threat = nil, nil, false, false, nil, 0
            st.target, st.targetSecret = false, false
            PT.clearTargetCell(e)
        end
        if st.exists ~= nil then PT.driveHealthBar(e, unit, st.exists and not st.dead) end
    end
end
-- Party trailer: magic, version, entry count, reserved flags, then per entry state bits (1 exists,
-- 2*classID (bits 1-4), 32 dead or ghost, 64 offline), key token, name length, health percent
-- (0..100, 101 unknown) and the fixed 48-byte name field (zero padded), then a checksum over the
-- header, the four words and the used name bytes of every entry.
function PT.publish()
    local pos, sum = partyStart, 0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(PARTY_MAGIC); emit(1); emit(PARTY_ENTRIES); emit(0)
    for e=0,PARTY_ENTRIES-1 do
        local st = PT.state[e]
        local exists = st and st.exists
        local name = exists and st.name or ""
        local bits = 0
        if exists then
            bits = 1 + (st.class or 0)*2 + (st.dead and 32 or 0) + (st.offline and 64 or 0)
                + (st.threat or 0)*128 + (st.target and 1024 or 0) + (st.targetSecret and 2048 or 0)
        end
        emit(bits); emit(PT.tokens[e] or 0); emit(#name)
        emit(exists and st.hp or PARTY_UNKNOWN_HP)
        for i=1,PARTY_NAME_BYTES do
            local b = name:byte(i) or 0
            put(pos,b); pos=pos+1
            if i <= #name then sum=(sum*31+b)%4093 end
        end
    end
    put(pos,sum)
end
-- Threat. Per number: the player's threat state on it, whether the player is attacking it, and who
-- it is attacking (its target, the holder of its aggro). Forever runs the modern client, where
-- UnitThreatSituation / UnitIsUnit can come back as secret values in combat (and the combat log is
-- forbidden to addons). A readable answer goes into the enemy trailer; a secret one is handed to a
-- widget instead, like party health: a StatusBar per number takes the secret threat status, and one
-- texture per (number, candidate) takes a secret UnitIsUnit through SetAlphaFromBoolean.
-- Threat codes: 0 unknown, 1 not on the threat table, 2..5 status 0..3, 6 secret (read the strip).
-- Holder codes: 0 unknown, 1 player, 2..5 party1..4, 6 the player's pet, 7 someone else (no name),
-- 8..11 someone else named in the holder trailer, 12 nobody, 13 secret (read the holder cells).
TH.UNKNOWN, TH.NONE, TH.SECRET = 0, 1, 6
TH.H_UNKNOWN, TH.H_OTHER, TH.H_NAMED, TH.H_NOBODY, TH.H_SECRET = 0, 7, 8, 12, 13
TH.MAGIC, TH.NAMES, TH.NAME_BYTES = 0xE7B, 4, 36
TH.units = {"player", "party1", "party2", "party3", "party4", "pet"}
-- A spell the player finished on the current target counts as attacking it this long (about two GCDs).
TH.ATTACK_WINDOW = 3
TH.autoAttack, TH.autoRepeat, TH.castAt, TH.castSeq = false, false, -100, -1
TH.dirty, TH.due = true, 0
TH.bars, TH.cells, TH.names = {}, {}, {}
function TH.threatBar(k)
    if TH.bars[k] then return TH.bars[k] end
    local x, y = G2.stripPos(5 + (k - 1))
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(18, 1); back:SetColorTexture(0, 0, 0, 1)
    local bar = CreateFrame("StatusBar", nil, f)
    bar:SetPoint("TOPLEFT", f, "TOPLEFT", x+1, -y); bar:SetSize(16, 1)
    bar:SetStatusBarTexture(white8); bar:SetStatusBarColor(1, 1, 1, 1)
    bar:SetMinMaxValues(-1, 3); bar:SetValue(-1); bar:EnableMouse(false)
    bar._back = back
    TH.bars[k] = bar
    return bar
end
function TH.holderCell(k, j)
    local key = (k-1)*6 + j
    if TH.cells[key] then return TH.cells[key] end
    local i = TH.holderRow*cols + key - 1
    local x, y = G2.cellPos(i)
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); back:SetSize(1, 1); back:SetColorTexture(0, 0, 0, 1)
    local lit = snapTex(f:CreateTexture(nil, "OVERLAY", nil, 1))
    lit:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y); lit:SetSize(1, 1); lit:SetColorTexture(1, 1, 1, 1)
    lit:SetAlpha(0)
    lit._cellIdx = i
    lit._back = back
    TH.cells[key] = lit
    return lit
end
function TH.clearHolderCells(k)
    for j=1,#TH.units do
        local c = TH.cells[(k-1)*6 + j]
        if c then c:SetAlpha(0) end
    end
end
-- The threat code for a numbered unit; drives its strip only when the answer is secret.
function TH.threatCode(k, unit)
    if not UnitThreatSituation then return TH.UNKNOWN end
    local ok, status = pcall(UnitThreatSituation, "player", unit)
    if ok and public(status) then
        if TH.bars[k] then TH.bars[k]:SetValue(-1) end
        if status == nil then return TH.NONE end
        if type(status) == "number" and status >= 0 and status <= 3 then return 2 + math.floor(status) end
        return TH.UNKNOWN
    end
    local bar = TH.threatBar(k)
    if ok and pcall(function() bar:SetMinMaxValues(-1, 3); bar:SetValue(status) end) then return TH.SECRET end
    bar:SetMinMaxValues(-1, 3); bar:SetValue(-1)
    return TH.UNKNOWN
end
-- Up to four other holders (an NPC, a stranger) are named in the holder trailer, deduplicated.
function TH.namedHolder(name)
    for i, known in ipairs(TH.names) do if known == name then return TH.H_NAMED + i - 1 end end
    if #TH.names >= TH.NAMES then return TH.H_OTHER end
    TH.names[#TH.names+1] = name
    return TH.H_NAMED + #TH.names - 1
end
function TH.holderCode(k, unit)
    local tu = unit.."target"
    local exists = readable(UnitExists, tu)
    if exists == false or exists == 0 then TH.clearHolderCells(k); return TH.H_NOBODY end
    if not UnitIsUnit then return TH.H_UNKNOWN end
    local answers, hidden = {}, false
    for j, who in ipairs(TH.units) do
        local ok, same = pcall(UnitIsUnit, tu, who)
        if ok and public(same) then
            if same == true then TH.clearHolderCells(k); return j end
        elseif ok then answers[j], hidden = same, true end
    end
    if hidden then
        local drawn = true
        for j=1,#TH.units do
            local c = TH.holderCell(k, j)
            if answers[j] ~= nil then
                if not (c.SetAlphaFromBoolean and pcall(c.SetAlphaFromBoolean, c, answers[j], 1, 0)) then drawn = false; c:SetAlpha(0) end
            else c:SetAlpha(0) end
        end
        if drawn then return TH.H_SECRET end
        TH.clearHolderCells(k)
        return TH.H_UNKNOWN
    end
    TH.clearHolderCells(k)
    if exists ~= true then return TH.H_UNKNOWN end
    local ok, name = pcall(unitDisplayName, tu)
    if ok and type(name) == "string" and name ~= "" then return TH.namedHolder(utf8Clip(name, TH.NAME_BYTES)) end
    return TH.H_OTHER
end
-- "The player is attacking it": it is the current target and the player is auto-attacking, auto
-- shooting, casting or channelling, or finished a spell on this same target within TH.ATTACK_WINDOW.
function TH.attackingTarget(now)
    if TH.autoAttack or TH.autoRepeat then return true end
    if readable(IsCurrentSpell, 6603) == true then return true end
    if UnitCastingInfo and readable(UnitCastingInfo, "player") ~= nil then return true end
    if UnitChannelInfo and readable(UnitChannelInfo, "player") ~= nil then return true end
    return TH.castSeq == targetSeq and now - TH.castAt < TH.ATTACK_WINDOW
end
function TH.updateThreats(now)
    TH.names = {}
    local attacking = TH.attackingTarget(now)
    for k=1,enemyCount do
        local u = unitOf[k]
        if u then
            local unit = "nameplate"..u
            local t = threatOf[k] or {}
            local ok, code = pcall(TH.threatCode, k, unit)
            t.code = ok and code or TH.UNKNOWN
            local hok, holder = pcall(TH.holderCode, k, unit)
            t.holder = hok and holder or TH.H_UNKNOWN
            t.attack = attacking and enemies[k] ~= nil and enemies[k].target == true
            threatOf[k] = t
        else
            threatOf[k] = nil
            if TH.bars[k] then TH.bars[k]:SetValue(-1) end
            TH.clearHolderCells(k)
        end
    end
end
-- Holder trailer: magic, version, name count, reserved, then four entries of length + a fixed
-- 36-byte zero-padded UTF-8 name, then a checksum over the header, lengths and used bytes.
function TH.publishThreat()
    local pos, sum = TH.start, 0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(TH.MAGIC); emit(1); emit(#TH.names); emit(0)
    for i=1,TH.NAMES do
        local name = TH.names[i] or ""
        emit(#name)
        for b=1,TH.NAME_BYTES do
            local v = name:byte(b) or 0
            put(pos,v); pos=pos+1
            if b <= #name then sum=(sum*31+v)%4093 end
        end
    end
    put(pos,sum)
end
-- Cooldown-bar header: magic, the action frame's beat, slot count, one mode word
-- per slot in action-frame order, checksum. The strips themselves follow below it.
local function publishBars(beat)
    local pos,sum=barStart,0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(0xB4C); emit(beat); emit(#slots)
    for i=0,#slots-1 do emit(barModes[i] or 0) end
    put(pos,sum)
end
-- Nameplate clicks need the game in mouse mode. After stick input (the on-screen stick is a
-- gamepad) it stays in gamepad mode for GamePadOverlapMouseMs (2000 ms by default), where enemy
-- plates can be neither clicked nor moused over: a click right after walking silently missed until
-- two seconds of mouse-only input had passed. Only for layouts that click plates; never in combat.
local function mouseNameplates()
    if InCombatLockdown() then return end
    local get = (C_CVar and C_CVar.GetCVar) or GetCVar
    local set = (C_CVar and C_CVar.SetCVar) or SetCVar
    if not (get and set) then return end
    local ok, v = pcall(get, "GamePadOverlapMouseMs")
    if ok and v ~= nil and tostring(v) ~= "0" then pcall(set, "GamePadOverlapMouseMs", "0") end
end

-- Combat vitals & Buff/Debuff relay (player resource, player/target HP, player buffs/debuffs,
-- target debuffs). Read-only & combat-safe under WoW 1.60.1 secret-value protection: any secret
-- number falls back to StatusBar pixel strips (CB.bars[0..2]) without throwing Lua errors.
function CB.hashName(name)
    if type(name) ~= "string" then return 0 end
    local trimmed = name:match("^%s*(.-)%s*$")
    if not trimmed or trimmed == "" then return 0 end
    local h = 17
    for i = 1, #trimmed do
        local b = trimmed:byte(i)
        if b >= 65 and b <= 90 then b = b + 32 end
        h = (h * 31 + b) % 4093
    end
    if h == 0 then h = 1 end
    return h
end

function CB.durationBucket(remaining)
    if remaining == nil then return 31 end
    if remaining <= 0 then return 0 end
    local sec = math.max(1, math.floor(remaining + 0.5))
    if sec <= 20 then return sec end
    if sec <= 25 then return 21 end
    if sec <= 30 then return 22 end
    if sec <= 40 then return 23 end
    if sec <= 50 then return 24 end
    if sec <= 60 then return 25 end
    if sec <= 90 then return 26 end
    if sec <= 120 then return 27 end
    if sec <= 180 then return 28 end
    if sec <= 300 then return 29 end
    return 30
end

function CB.strip(idx)
    local bar = CB.bars[idx]
    if bar then return bar end
    local back = snapTex(f:CreateTexture(nil, "OVERLAY"))
    back:SetColorTexture(0, 0, 0, 1)
    local x, y = G2.stripPos(17 + #slots + idx)
    back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
    back:SetSize(18, 1)
    bar = CreateFrame("StatusBar", nil, f)
    bar:SetPoint("TOPLEFT", f, "TOPLEFT", x + 1, -y)
    bar:SetSize(16, 1)
    bar:SetStatusBarTexture(white8); bar:SetStatusBarColor(1, 1, 1, 1)
    bar:SetMinMaxValues(0, 1); bar:SetValue(0)
    bar._back = back
    CB.bars[idx] = bar
    return bar
end

function CB.driveHealthStrip(idx, unit)
    local bar = CB.strip(idx)
    if UnitHealth and UnitHealthMax and pcall(function()
        bar:SetMinMaxValues(0, UnitHealthMax(unit)); bar:SetValue(UnitHealth(unit))
    end) then return end
    local scale = CurveConstants and CurveConstants.ScaleTo100
    if UnitHealthPercent and scale and pcall(function()
        bar:SetMinMaxValues(0, 100); bar:SetValue(UnitHealthPercent(unit, false, scale))
    end) then return end
    bar:SetMinMaxValues(0, 1); bar:SetValue(0)
end

function CB.drivePowerStrip(idx, unit, powerType)
    local bar = CB.strip(idx)
    if UnitPower and UnitPowerMax and pcall(function()
        bar:SetMinMaxValues(0, UnitPowerMax(unit, powerType)); bar:SetValue(UnitPower(unit, powerType))
    end) then return end
    local scale = CurveConstants and CurveConstants.ScaleTo100
    if UnitPowerPercent and scale and pcall(function()
        bar:SetMinMaxValues(0, 100); bar:SetValue(UnitPowerPercent(unit, powerType, false, scale))
    end) then return end
    bar:SetMinMaxValues(0, 1); bar:SetValue(0)
end

function CB.readHealthPct(unit, stripIdx)
    if readable(UnitIsDeadOrGhost, unit) == true then
        if CB.bars[stripIdx] then CB.bars[stripIdx]:SetMinMaxValues(0, 1); CB.bars[stripIdx]:SetValue(0) end
        return 0
    end
    local cur, max = readable(UnitHealth, unit), readable(UnitHealthMax, unit)
    if type(cur) == "number" and type(max) == "number" and max > 0 then
        return math.max(0, math.min(100, math.floor(cur / max * 100 + 0.5)))
    end
    if UnitHealthPercent then
        local scale = CurveConstants and CurveConstants.ScaleTo100
        local pct = readable(UnitHealthPercent, unit, false, scale)
        if type(pct) == "number" then
            return math.max(0, math.min(100, math.floor(pct + 0.5)))
        end
    end
    pcall(CB.driveHealthStrip, stripIdx, unit)
    return CB.UNKNOWN_PCT
end

function CB.readPowerPct(unit, powerType, stripIdx)
    local cur, max = readable(UnitPower, unit, powerType), readable(UnitPowerMax, unit, powerType)
    if type(cur) == "number" and type(max) == "number" then
        if max <= 0 then return 0 end
        return math.max(0, math.min(100, math.floor(cur / max * 100 + 0.5)))
    end
    if UnitPowerPercent then
        local scale = CurveConstants and CurveConstants.ScaleTo100
        local pct = readable(UnitPowerPercent, unit, powerType, false, scale)
        if type(pct) == "number" then
            return math.max(0, math.min(100, math.floor(pct + 0.5)))
        end
    end
    pcall(CB.drivePowerStrip, stripIdx, unit, powerType)
    return CB.UNKNOWN_PCT
end

function CB.readSecondaryPower()
    -- Try common secondary power types (ComboPoints=4, SoulShards=7, HolyPower=9, Chi=12).
    local types = {4, 7, 9, 12}
    for _, pt in ipairs(types) do
        local cur, max = readable(UnitPower, "player", pt), readable(UnitPowerMax, "player", pt)
        if type(cur) == "number" and type(max) == "number" and max > 0 and max <= 20 then
            local c = math.max(0, math.min(63, math.floor(cur)))
            local m = math.max(0, math.min(63, math.floor(max)))
            return c + m * 64
        end
    end
    if GetComboPoints then
        local ok, cp = pcall(GetComboPoints, "player", "target")
        if ok and public(cp) and type(cp) == "number" and cp > 0 then
            return math.min(63, math.floor(cp)) + 5 * 64
        end
    end
    return 0
end

function CB.collectAuras(unit, filter, kind, limit, out, now)
    local count, sawSecret = 0, false
    local getByIndex = C_UnitAuras and C_UnitAuras.GetAuraDataByIndex
    for i = 1, 40 do
        if count >= limit or #out >= CB.AURA_SLOTS then break end
        local spellId, name, stacks, expTime, duration
        if getByIndex then
            local ok, aura = pcall(getByIndex, unit, i, filter)
            if not ok then break end
            if aura == nil then break end
            if not public(aura) or type(aura) ~= "table" then
                sawSecret = true
            else
                if public(aura.spellId) and type(aura.spellId) == "number" then spellId = aura.spellId
                elseif aura.spellId ~= nil then sawSecret = true end
                if public(aura.name) and type(aura.name) == "string" then name = aura.name
                elseif aura.name ~= nil then sawSecret = true end
                local apps = aura.applications
                if public(apps) and type(apps) == "number" then stacks = apps end
                if public(aura.expirationTime) and type(aura.expirationTime) == "number" then expTime = aura.expirationTime
                elseif aura.expirationTime ~= nil then sawSecret = true end
                if public(aura.duration) and type(aura.duration) == "number" then duration = aura.duration end
            end
        elseif UnitAura then
            local ok, n, _, st, _, dur, exp, _, _, _, sid = pcall(UnitAura, unit, i, filter)
            if not ok or n == nil then break end
            if public(n) and type(n) == "string" then name = n else sawSecret = true end
            if public(sid) and type(sid) == "number" then spellId = sid end
            if public(st) and type(st) == "number" then stacks = st end
            if public(exp) and type(exp) == "number" then expTime = exp end
            if public(dur) and type(dur) == "number" then duration = dur end
        else
            break
        end
        if (spellId and spellId > 0) or (name and name ~= "") then
            local sid = (spellId and spellId > 0) and (math.floor(spellId) % 16777216) or 0
            local nh = CB.hashName(name)
            local st = (stacks and stacks > 0) and math.min(31, math.floor(stacks)) or 0
            local remBucket
            if expTime == nil then
                remBucket = (duration == 0) and 0 or 31
            elseif expTime <= 0 or (duration and duration <= 0) then
                remBucket = 0
            else
                remBucket = CB.durationBucket(math.max(0.1, expTime - now))
            end
            out[#out + 1] = {kind = kind, spellId = sid, nameHash = nh, stacks = st, bucket = remBucket}
            count = count + 1
        end
    end
    return count, sawSecret
end

function CB.update(now)
    local inCombat = (InCombatLockdown() or readable(UnitAffectingCombat, "player") == true) and true or false
    local hasTarget = readable(UnitExists, "target") == true
    local targetCanAttack = hasTarget and readable(UnitCanAttack, "player", "target") == true or false
    local targetDead = hasTarget and readable(UnitIsDeadOrGhost, "target") == true or false
    local playerDead = readable(UnitIsDeadOrGhost, "player") == true
    local casting = false
    if UnitCastingInfo then
        local ok, n = pcall(UnitCastingInfo, "player")
        if ok and n ~= nil then casting = true end
    end
    if not casting and UnitChannelInfo then
        local ok, n = pcall(UnitChannelInfo, "player")
        if ok and n ~= nil then casting = true end
    end
    local pType = readable(UnitPowerType, "player")
    if type(pType) ~= "number" or pType < 0 then pType = 0 end
    local wirePowerType = pType <= 14 and math.floor(pType) or 15

    local playerHp = CB.readHealthPct("player", 0)
    local playerPower = CB.readPowerPct("player", pType, 1)
    local targetHp = hasTarget and CB.readHealthPct("target", 2) or CB.NO_TARGET_PCT
    local secondary = CB.readSecondaryPower()

    local auras = {}
    local sawSecret = false
    local bCnt, s1 = CB.collectAuras("player", "HELPFUL", 1, 12, auras, now)
    local dCnt, s2 = CB.collectAuras("player", "HARMFUL", 2, 6, auras, now)
    local tdCnt, s3 = 0, false
    if hasTarget and not targetDead then
        tdCnt, s3 = CB.collectAuras("target", "HARMFUL|PLAYER", 3, 6, auras, now)
        if tdCnt == 0 and not s3 then
            tdCnt, s3 = CB.collectAuras("target", "HARMFUL", 3, 6, auras, now)
        end
    end
    sawSecret = s1 or s2 or s3

    local flags = (inCombat and 1 or 0)
        + (hasTarget and 2 or 0)
        + (targetCanAttack and 4 or 0)
        + (targetDead and 8 or 0)
        + (playerDead and 16 or 0)
        + (casting and 32 or 0)
        + (sawSecret and 64 or 0)
        + wirePowerType * 128

    CB.lastFlags = flags
    CB.lastAuraHeader = math.min(31, bCnt + dCnt) + math.min(31, tdCnt) * 32
    CB.lastPlayerHp = playerHp
    CB.lastPlayerPower = playerPower
    CB.lastTargetHp = targetHp
    CB.lastSecondary = secondary
    CB.auras = auras
end

function CB.publish(now)
    if CB.dirty or now >= CB.due then
        CB.dirty = false
        CB.due = now + 0.1
        pcall(CB.update, now)
    end
    local pos, sum = CB.start, 0
    local function emit(v) put(pos, v); pos = pos + 1; sum = (sum * 31 + v) % 4093 end
    emit(CB.MAGIC); emit(CB.VERSION); emit(CB.lastFlags); emit(CB.lastAuraHeader)
    emit(CB.lastPlayerHp); emit(CB.lastPlayerPower); emit(CB.lastTargetHp); emit(CB.lastSecondary)
    for i = 1, CB.AURA_SLOTS do
        local a = CB.auras[i]
        if a then
            emit(math.floor(a.spellId / 4096) % 4096)
            emit(a.spellId % 4096)
            emit(a.nameHash % 4096)
            emit((a.kind % 4) + (a.stacks % 32) * 4 + (a.bucket % 32) * 128)
        else
            emit(0); emit(0); emit(0); emit(0)
        end
    end
    put(pos, sum)
end

local beat, elapsed, dirty=0,0,true
local function publish()
    beat=(beat+1)%4096
    local pos,sum=20,0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(beat); emit(128 + #slots); emit(hideToken or 0)
    local now=GetTime()
    if now >= barsDue then barsDirty, barsDue = true, now + .5 end
    for index,id in ipairs(slots) do
        local i=index-1
        local ok,icon,time,frac,flags,valid,slot
        if id > 96 then
            ok,icon,time,frac,flags,valid=pcall(sampleStance,id-96,now,i)
        else
            ok,icon,time,frac,slot=pcall(sample,id,now,i)
            flags,valid=0,true
            if ok then
                local known,value=pcall(availability,slot)
                if known then flags=value end
            end
        end
        if not ok then icon,time,frac,flags=0,0,0,0; barModes[i]=0 end
        emit(id + flags*128); emit(valid and tokens[id] or 0); emit(math.floor(icon/4096)); emit(icon%4096); emit(time); emit(frac); emit(previewTokens[id] or 0)
    end
    put(pos,sum); put(pos+1,0x0FF)
    barsDirty=false
    if #slots>0 then publishBars(beat) end
    if threatEnabled then TH.publishThreat() end
    if enemyCount>0 then publishEnemies(); EL.publishLabels() end
    if partyEnabled then
        if now >= PT.due then PT.due = now + .25; pcall(PT.update) end
        PT.publish()
    end
    CB.publish(now)
end
TH.events = {UNIT_THREAT_LIST_UPDATE=true, UNIT_THREAT_SITUATION_UPDATE=true, UNIT_TARGET=true,
    PLAYER_ENTER_COMBAT=true, PLAYER_LEAVE_COMBAT=true, START_AUTOREPEAT_SPELL=true, STOP_AUTOREPEAT_SPELL=true,
    UNIT_SPELLCAST_SUCCEEDED=true, UNIT_SPELLCAST_START=true, UNIT_SPELLCAST_STOP=true,
    UNIT_SPELLCAST_CHANNEL_START=true, UNIT_SPELLCAST_CHANNEL_STOP=true}
f:SetScript("OnEvent", function(_, event, unit)
    -- Threat changes refresh the threat fields only (at most every 0.1 s); nothing else is rescanned.
    if TH.events[event] then
        if event=="PLAYER_ENTER_COMBAT" then TH.autoAttack=true
        elseif event=="PLAYER_LEAVE_COMBAT" then TH.autoAttack=false
        elseif event=="START_AUTOREPEAT_SPELL" then TH.autoRepeat=true
        elseif event=="STOP_AUTOREPEAT_SPELL" then TH.autoRepeat=false
        elseif event=="UNIT_SPELLCAST_SUCCEEDED" then
            if public(unit) and unit=="player" and readable(UnitExists, "target") and readable(UnitCanAttack, "player", "target") == true then
                TH.castAt, TH.castSeq = GetTime(), targetSeq
            end
        end
        TH.dirty=true
        if partyEnabled and (event=="UNIT_THREAT_LIST_UPDATE" or (event=="UNIT_THREAT_SITUATION_UPDATE" and public(unit) and type(unit)=="string" and (unit=="player" or unit:match("^party%d$")))) then PT.due,dirty=0,true end
        return
    end
    if event=="NAME_PLATE_UNIT_REMOVED" or event=="NAME_PLATE_UNIT_ADDED" then
        local u=nameplateIndex(unit)
        if u and event=="NAME_PLATE_UNIT_REMOVED" then release(u, true) elseif u then pcall(updateUnit,u) end
        -- The target's own plate went away (the client still answers for it during the event).
        if event=="NAME_PLATE_UNIT_REMOVED" and readable(UnitIsUnit, unit, "target") == true then hideTargetMarker() end
        if event=="NAME_PLATE_UNIT_ADDED" then pcall(updateTargetMarker) end
        dirty=true
        return
    end
    -- A changed target is published on the very next frame (no 33 ms throttle): Tab seeking and party target highlight wait on it.
    if event=="PLAYER_TARGET_CHANGED" then
        targetSeq, targetUrgent = (targetSeq+1)%256, true
        if partyEnabled then PT.due = 0 end
    end
    if event=="UNIT_POWER_UPDATE" or event=="UNIT_POWER_FREQUENT" or event=="UNIT_AURA" or event=="UNIT_DISPLAYPOWER" then
        CB.dirty = true; dirty = true; return
    end
    if event=="PLAYER_TARGET_CHANGED" or event=="PLAYER_REGEN_DISABLED" then enemyDirty,dirty,TH.dirty,CB.dirty=true,true,true,true; return end
    if event=="GROUP_ROSTER_UPDATE" or event=="UNIT_NAME_UPDATE" or event=="PARTY_MEMBERS_CHANGED" then PT.due,dirty=0,true; return end
    -- Health changes refresh the roster at once. Unit events are registered for the party only; a
    -- client without RegisterUnitEvent delivers every unit, so the token is filtered here.
    if event=="UNIT_HEALTH" or event=="UNIT_MAXHEALTH" or event=="UNIT_CONNECTION" or event=="UNIT_THREAT_SITUATION_UPDATE" then
        if public(unit) and type(unit)=="string" and (unit=="player" or unit:match("^party%d$")) then PT.due,dirty=0,true end
        return
    end
    if event=="PLAYER_REGEN_ENABLED" or event=="PLAYER_ENTERING_WORLD" or event=="ZONE_CHANGED_NEW_AREA" then flushReserved() end
    if applying then return end
    if event=="PLAYER_ENTERING_WORLD" then inWorld=true; nextIdentity=0 end
    if enemyEnabled and (event=="PLAYER_ENTERING_WORLD" or event=="PLAYER_REGEN_ENABLED") then pcall(mouseNameplates) end
    if event=="PLAYER_LEAVING_WORLD" then inWorld=false; nextIdentity=0; publishIdentity(GetTime()) end
    if event=="PLAYER_LOGIN" or event=="UPDATE_BINDINGS" or event=="PLAYER_REGEN_ENABLED" then bindingDirty=true end
    if event=="DISPLAY_SIZE_CHANGED" or event=="UI_SCALE_CHANGED" or event=="PLAYER_ENTERING_WORLD" then
        G2.scale()
        for _, m in pairs(markers) do markerScale(m) end
        for _, m in pairs(badgeMarks) do markerScale(m) end
    end
    barsDirty,enemyDirty,dirty=true,true,true
end)
for _,event in ipairs({"PLAYER_LOGIN","PLAYER_ENTERING_WORLD","PLAYER_LEAVING_WORLD","UPDATE_BINDINGS","PLAYER_REGEN_ENABLED","PLAYER_REGEN_DISABLED","PLAYER_TARGET_CHANGED","ACTIONBAR_SLOT_CHANGED","ACTIONBAR_PAGE_CHANGED","UPDATE_BONUS_ACTIONBAR","ACTIONBAR_UPDATE_COOLDOWN","UPDATE_SHAPESHIFT_FORMS","UPDATE_SHAPESHIFT_FORM","UPDATE_SHAPESHIFT_COOLDOWN","SPELL_UPDATE_COOLDOWN","DISPLAY_SIZE_CHANGED","UI_SCALE_CHANGED"}) do pcall(f.RegisterEvent,f,event) end
for _,event in ipairs({"UNIT_POWER_UPDATE","UNIT_POWER_FREQUENT","UNIT_AURA","UNIT_HEALTH","UNIT_MAXHEALTH","UNIT_DISPLAYPOWER"}) do
    if f.RegisterUnitEvent then pcall(f.RegisterUnitEvent,f,event,"player","target")
    else pcall(f.RegisterEvent,f,event) end
end
if partyEnabled then
    for _,event in ipairs({"GROUP_ROSTER_UPDATE","UNIT_NAME_UPDATE","PARTY_MEMBERS_CHANGED","UNIT_THREAT_LIST_UPDATE","PLAYER_TARGET_CHANGED"}) do pcall(f.RegisterEvent,f,event) end
    for _,event in ipairs({"UNIT_HEALTH","UNIT_MAXHEALTH","UNIT_CONNECTION","UNIT_THREAT_SITUATION_UPDATE"}) do
        if f.RegisterUnitEvent then pcall(f.RegisterUnitEvent,f,event,"player","party1","party2","party3","party4")
        else pcall(f.RegisterEvent,f,event) end
    end
end
if enemyCount > 0 then
    for _,event in ipairs({"NAME_PLATE_UNIT_ADDED","NAME_PLATE_UNIT_REMOVED","PLAYER_TARGET_CHANGED","PLAYER_REGEN_DISABLED","ZONE_CHANGED_NEW_AREA"}) do pcall(f.RegisterEvent,f,event) end
end
if threatEnabled then
    for _,event in ipairs({"UNIT_THREAT_LIST_UPDATE","UNIT_THREAT_SITUATION_UPDATE","UNIT_TARGET","PLAYER_ENTER_COMBAT",
            "PLAYER_LEAVE_COMBAT","START_AUTOREPEAT_SPELL","STOP_AUTOREPEAT_SPELL"}) do pcall(f.RegisterEvent,f,event) end
    for _,event in ipairs({"UNIT_SPELLCAST_SUCCEEDED","UNIT_SPELLCAST_START","UNIT_SPELLCAST_STOP",
            "UNIT_SPELLCAST_CHANNEL_START","UNIT_SPELLCAST_CHANNEL_STOP"}) do
        if f.RegisterUnitEvent then pcall(f.RegisterUnitEvent,f,event,"player") else pcall(f.RegisterEvent,f,event) end
    end
end
f:SetScript("OnUpdate",function(_,dt)
    if EL.atlas and EL.hideAt and GetTime() >= EL.hideAt then
        EL.hideAt = nil
        EL.atlas:Hide()
    end
    elapsed=elapsed+dt
    -- Low-frequency fallback for recycled plates and deaths without events.
    if enemyCount>0 then
        enemyElapsed=enemyElapsed+dt
        if enemyDirty or enemyElapsed>=.25 then
            enemyElapsed,enemyDirty=0,false
            for u=1,enemyUnits do pcall(updateUnit,u) end
            pcall(updateTargetMarker)
            dirty=true
            TH.dirty=true
        end
        -- Threat follows the scan and its own events, never more than every 0.1 s, so it cannot slow
        -- the per-frame Tab and hover publishing below.
        if threatEnabled and TH.dirty then
            local now = GetTime()
            if now >= TH.due then
                TH.dirty, TH.due = false, now + .1
                pcall(TH.updateThreats, now)
                dirty=true
            end
        end
    end
    if #slots==0 and enemyCount==0 and not partyEnabled and elapsed<.75 then return end
    -- A hover change is published on this very frame: the phone holds a click until it sees it.
    local hovered = false
    if enemyCount>0 then
        local ok, changed = pcall(readHover)
        hovered = ok and changed
    end
    if not hovered and not targetUrgent and elapsed<.10 and not (dirty and elapsed>=.033) then return end
    elapsed,dirty,targetUrgent=0,false,false
    if bindingDirty and not InCombatLockdown() then
        local ok=pcall(bind)
        if not ok then applying,bindingDirty=false,false end
    end
    publish()
    publishIdentity(GetTime())
end)
function G2.scale()
    local pw, ph = GetPhysicalScreenSize()
    local parentScale = not f.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if ph and ph > 0 and parentScale > 0 then f:SetScale(768 / ph / parentScale) end
    local nw = math.max(160, math.min(4095, math.floor((pw and pw > 0) and pw or 720) - 2))
    local nh = math.max(160, math.min(4095, math.floor((ph and ph > 0) and ph or 720) - 2))
    f:ClearAllPoints(); f:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 1, -1)
    f:SetSize(nw, nh)
    for idx = 1, 2 do
        if not G2.sizeCells[idx] then
            local sc = snapTex(f:CreateTexture(nil, "OVERLAY"))
            sc:SetPoint("TOPLEFT", f, "TOPLEFT", 19 + idx, 0); sc:SetSize(1, 1)
            G2.sizeCells[idx] = sc
        end
    end
    setWordColor(G2.sizeCells[1], nw)
    setWordColor(G2.sizeCells[2], nh)
    if G2.w == nw and G2.h == nh then return end
    G2.w, G2.h = nw, nh
    for i, t in pairs(cells) do
        local x, y = G2.cellPos(i)
        t:ClearAllPoints(); t:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
    end
    for _, lit in pairs(TH.cells) do
        local x, y = G2.cellPos(lit._cellIdx)
        lit._back:ClearAllPoints(); lit._back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
        lit:ClearAllPoints(); lit:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
    end
    for _, lit in pairs(PT.partyTargetCells) do
        local x, y = G2.cellPos(lit._cellIdx)
        lit._back:ClearAllPoints(); lit._back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
        lit:ClearAllPoints(); lit:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
    end
    local function moveStrip(slot, bar)
        local x, y = G2.stripPos(slot)
        bar._back:ClearAllPoints(); bar._back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
        bar:ClearAllPoints(); bar:SetPoint("TOPLEFT", f, "TOPLEFT", x + 1, -y)
    end
    for e, bar in pairs(PT.bars) do moveStrip(e, bar) end
    for k, bar in pairs(TH.bars) do moveStrip(5 + (k - 1), bar) end
    for i, bar in pairs(strips) do moveStrip(17 + i, bar) end
    for idx, bar in pairs(CB.bars) do moveStrip(17 + #slots + idx, bar) end
    for i, cd in pairs(dials) do
        local x, y = G2.dialPos(i)
        cd._back:ClearAllPoints(); cd._back:SetPoint("TOPLEFT", f, "TOPLEFT", x, -y)
        cd:ClearAllPoints(); cd:SetPoint("TOPLEFT", f, "TOPLEFT", x + 1, -(y + 1))
    end
end
G2.scale()
