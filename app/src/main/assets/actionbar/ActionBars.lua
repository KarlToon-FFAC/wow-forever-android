-- Adapted from dienstag0815/wow-forever-touch, TouchForeverCooldown.lua (GPL-3.0).
-- The launcher supplies a sorted list of logical slots (1..96, then 97..106 for stances) in Slots.lua.
local _, ns = ...
local slots = ns.slots or {}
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
local bindingDirty, applying = true, false
local function bind()
    if #slots == 0 then bindingDirty=false; return end
    if InCombatLockdown() then return end
    applying = true
    ClearOverrideBindings(owner)
    tokens = {}
    local cursor = 1
    for _, id in ipairs(slots) do
        local cmd = command(id)
        local key1,key2=GetBindingKey(cmd)
        tokens[id]=existing(cmd,key1) or existing(cmd,key2)
        while not tokens[id] and cursor <= #spare do
            local token = spare[cursor]
            cursor = cursor+1
            local key = keys[token]
            local current = GetBindingAction(key, true)
            if not current or current == "" or current == cmd then
                if current ~= cmd then SetOverrideBinding(owner, false, key, cmd) end
                if GetBindingAction(key, true) == cmd then tokens[id] = token; break end
            end
        end
    end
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
    local function bindPreview(id)
        local name = previewButton(id)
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
    hideToken = bindPreview(0)
    previewTokens = {}
    if hideToken then
        for _,id in ipairs(slots) do previewTokens[id] = bindPreview(id) end
    end
    applying, bindingDirty = false, false
end
-- 4x2 physical pixels per cell. Each RGB channel carries four bits. Calibration
-- swatches compensate for gamma; the checksum rejects partially presented frames.
local cols, count = 64, 23 + 7*#slots + 2
local maxNameBytes = 128 -- Full UTF-8 first name, separator and surname.
local capacity = count + 5 + maxNameBytes + 128 + 96
local rows = math.ceil(capacity/cols)
f:SetFrameStrata("TOOLTIP"); f:SetFrameLevel(255); f:EnableMouse(false)
if f.SetIgnoreParentScale then f:SetIgnoreParentScale(true) end
local function scale()
    local _, h = GetPhysicalScreenSize()
    local parentScale = not f.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if h and h > 0 and parentScale>0 then f:SetScale(768/h/parentScale) end
    f:ClearAllPoints(); f:SetPoint("TOPLEFT", UIParent, "TOPLEFT")
    f:SetSize(cols*4, rows*2)
end
local function createCell(i)
    local t=f:CreateTexture(nil,"OVERLAY")
    t:SetPoint("TOPLEFT",f,"TOPLEFT", (i%cols)*4,-math.floor(i/cols)*2); t:SetSize(4,2)
    if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
    if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
    cells[i]=t
end
local function put(i,v)
    if previous[i] == v then return end
    if not cells[i] then createCell(i) elseif previous[i]==nil then cells[i]:Show() end
    previous[i]=v
    cells[i]:SetColorTexture(math.floor(v/256)/15, math.floor(v/16)%16/15, v%16/15, 1)
end
put(0,0xF0F); put(1,0x0F0); put(2,0x00F); put(3,0xFF0)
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
local function sampleStance(index,now)
    if not GetNumShapeshiftForms or index > GetNumShapeshiftForms() then return 0,0,0,0,false end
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
    if GetShapeshiftFormCooldown then
        local start,duration,enabled,rate=GetShapeshiftFormCooldown(index)
        if public(start) and public(duration) and public(enabled) and public(rate) and
                type(start)=="number" and type(duration)=="number" and duration>0 and enabled~=false and enabled~=0 then
            total=duration / (type(rate)=="number" and rate>0 and rate or 1)
            left=math.max(0,start+total-now)
        end
    end
    local time,frac=encodeCooldown(left,total)
    return tex%16777216,time,frac,flags,true
end
local function sample(id,now)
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
    if not (public(start) and public(duration) and public(enabled) and public(rate)) then
        if tex~=0 and tex==lastIcon[slot] and lastEnd[slot] then
            total=lastDuration[slot]; left=math.max(0,lastEnd[slot]-now)
        end
    elseif type(start)=="number" and type(duration)=="number" and duration>0 and enabled~=false and enabled~=0 then
        total=duration / (type(rate)=="number" and rate>0 and rate or 1)
        left=math.max(0, start+total-now)
        lastEnd[slot],lastDuration[slot],lastIcon[slot]=start+total,total,tex
    else
        lastEnd[slot],lastDuration[slot],lastIcon[slot]=nil,nil,nil
    end
    local charges, maximum
    if C_ActionBar and C_ActionBar.GetActionCharges then
        local info=C_ActionBar.GetActionCharges(slot)
        if info then charges,maximum=info.currentCharges,info.maxCharges end
    elseif GetActionCharges then charges,maximum=GetActionCharges(slot) end
    if public(charges) and public(maximum) and type(charges)=="number" and type(maximum)=="number" and maximum>1 and charges>0 then left=0 end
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
-- Forever returns first name and surname separately from UnitName. GetUnitName
-- supplies the complete display string, including the client's separator.
local nameConstants = Constants and Constants.CharacterNameSeparatorConsts
local foreverNames = nameConstants ~= nil or
    (GetBuildInfo and select(4, GetBuildInfo()) == 16001)
local function playerName()
    local full = plain(GetUnitName and GetUnitName("player", false), maxNameBytes)
    if not UnitName then return full end
    local first, second = UnitName("player")
    first = plain(first, maxNameBytes)
    if full ~= "" and full ~= first then return full end
    if first == "" then return full end
    if foreverNames then
        local surname = plain(second, maxNameBytes)
        if surname ~= "" and not first:find("%s") then
            local separator = nameConstants and nameConstants.CHARACTERNAME_SURNAME_SEPARATOR
            if type(separator) ~= "string" or separator == "" then separator = " " end
            return plain(first .. separator .. surname, maxNameBytes)
        end
    end
    return first
end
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
        for i=pos+1,oldEnd do cells[i]:Hide(); previous[i]=nil end
    end
end
local beat, elapsed, dirty=0,0,true
local function publish()
    beat=(beat+1)%4096
    local pos,sum=20,0
    local function emit(v) put(pos,v); pos=pos+1; sum=(sum*31+v)%4093 end
    emit(beat); emit(128 + #slots); emit(hideToken or 0)
    local now=GetTime()
    for _,id in ipairs(slots) do
        local ok,icon,time,frac,flags,valid,slot
        if id > 96 then
            ok,icon,time,frac,flags,valid=pcall(sampleStance,id-96,now)
        else
            ok,icon,time,frac,slot=pcall(sample,id,now)
            flags,valid=0,true
            if ok then
                local known,value=pcall(availability,slot)
                if known then flags=value end
            end
        end
        if not ok then icon,time,frac,flags=0,0,0,0 end
        emit(id + flags*128); emit(valid and tokens[id] or 0); emit(math.floor(icon/4096)); emit(icon%4096); emit(time); emit(frac); emit(previewTokens[id] or 0)
    end
    put(pos,sum); put(pos+1,0x0FF)
end
f:SetScript("OnEvent", function(_, event)
    if applying then return end
    if event=="PLAYER_ENTERING_WORLD" then inWorld=true; nextIdentity=0 end
    if event=="PLAYER_LEAVING_WORLD" then inWorld=false; nextIdentity=0; publishIdentity(GetTime()) end
    if event=="PLAYER_LOGIN" or event=="UPDATE_BINDINGS" or event=="PLAYER_REGEN_ENABLED" then bindingDirty=true end
    if event=="DISPLAY_SIZE_CHANGED" or event=="UI_SCALE_CHANGED" or event=="PLAYER_ENTERING_WORLD" then scale() end
    dirty=true
end)
for _,event in ipairs({"PLAYER_LOGIN","PLAYER_ENTERING_WORLD","PLAYER_LEAVING_WORLD","UPDATE_BINDINGS","PLAYER_REGEN_ENABLED","ACTIONBAR_SLOT_CHANGED","ACTIONBAR_PAGE_CHANGED","UPDATE_BONUS_ACTIONBAR","ACTIONBAR_UPDATE_COOLDOWN","UPDATE_SHAPESHIFT_FORMS","UPDATE_SHAPESHIFT_FORM","UPDATE_SHAPESHIFT_COOLDOWN","SPELL_UPDATE_COOLDOWN","DISPLAY_SIZE_CHANGED","UI_SCALE_CHANGED"}) do pcall(f.RegisterEvent,f,event) end
f:SetScript("OnUpdate",function(_,dt)
    elapsed=elapsed+dt
    if #slots==0 and elapsed<.75 then return end
    if elapsed<.10 and not (dirty and elapsed>=.033) then return end
    elapsed,dirty=0,false
    if bindingDirty and not InCombatLockdown() then
        local ok=pcall(bind)
        if not ok then applying,bindingDirty=false,false end
    end
    publish()
    publishIdentity(GetTime())
end)
scale()
