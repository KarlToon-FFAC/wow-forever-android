-- Run with Lua 5.1+ from the project root. Drive the real addon with WoW API fixtures.
-- Modes (arg[2]): default, stance, character, surnames, emptyrealm, enemy, enemyguid, enemyfull, bars, targetonly, party, threat.
local hooks, cells, events, aliases = {}, {}, {}, {}
local unitEvents = {}
local busy = { ["CTRL-SHIFT-A"]="OPENALLBAGS", ["1"]="ACTIONBUTTON1" }
local combat, now, cooldown, rate, charges, icon, guarded = false, 1000, 20, 1, 0, 135826, false
local cdStart = 1000
-- Secret values hide a real number from the addon; only widgets may unwrap it.
local secretMeta = {}
local function hidden(v) return setmetatable({value=v}, secretMeta) end
local secret = hidden(nil)
function issecretvalue(v) return getmetatable(v) == secretMeta end
local function reveal(v) if issecretvalue(v) then return v.value end return v end
local function noop() end
local clicks, shownSlot, shownStance, visible = {}, nil, nil, false
-- Widget capability switches: no StatusBar timers, Cooldown widgets that reject input.
local noTimer, brokenCooldown = false, false
local main, loading, frames = nil, false, {}
local function remaining(d)
    if type(d) ~= "table" or not d.duration or d.duration <= 0 then return 0 end
    return math.max(0, math.min(1, (d.start + d.duration - now) / d.duration))
end
local function recorder(owner)
    local r = {shown=true}
    function r:SetText(t) r.text=t end
    function r:SetVertexColor(cr,cg,cb) r.color={cr,cg,cb} end
    function r:SetSize(w,h) r.w,r.h=w,h end
    function r:SetPoint(p,rel,relP,x,y) r.x,r.y=x,y; r.anchor={p,rel,relP,x,y} end
    function r:SetColorTexture(cr,cg,cb) r.rgb={cr,cg,cb} end
    function r:Show() r.shown=true end
    function r:Hide() r.shown=false end
    function r:SetAlpha(a) r.alpha=a end
    return setmetatable(r, {__index=function(_, k) if k:match("^%u") then return noop end end})
end
local function frame(kind, name, parent, template)
    local f = {kind=kind, name=name, kids={}, shown=true, attrs={}, scripts={}, template=template}
    setmetatable(f, {__index=function(_, k)
        if kind=="StatusBar" and k=="SetTimerDuration" then
            if noTimer then return nil end
            return function(self, d) self.timer=d; self.value=nil end
        end
        if kind=="Cooldown" and k=="SetCooldownFromDurationObject" then return nil end
        if k:match("^%u") then return noop end
    end})
    frames[#frames+1] = f
    if loading and not main and kind=="Frame" then main = f end
    function f:SetScript(k,fn)
        if kind=="Button" then clicks[name]=fn elseif f==main then hooks[k]=fn else f.scripts[k]=fn end
    end
    if kind=="GameTooltip" then
        function f:SetAction(slot) shownSlot=slot end
        function f:SetShapeshift(index) shownStance=index end
        function f:Show() visible=true end
        function f:Hide() visible=false end
    else
        function f:Show() f.shown=true end
        function f:Hide() f.shown=false end
    end
    function f:RegisterEvent(k) events[k]=true end
    function f:RegisterUnitEvent(k, ...) events[k]=true; unitEvents[k]={...} end
    function f:EnableMouse(v) f.mouse=v end
    function f:SetMouseClickEnabled(v) f.click=v end
    function f:SetIgnoreParentAlpha(v) f.ignoreAlpha=v end
    function f:SetFrameLevel(v) f.level=v end
    function f:GetFrameLevel() return f.level or 5 end
    function f:SetFrameStrata(v) f.strata=v end
    function f:GetFrameStrata() return f.strata or "MEDIUM" end
    function f:SetAlpha(v) f.alpha=v end
    function f:SetAttribute(k,v) f.attrs[k]=v end
    function f:SetPoint(p,rel,relP,x,y) f.x,f.y=x,y; f.anchor={p,rel,relP,x,y} end
    function f:ClearAllPoints() f.anchor=nil end
    function f:SetScale(v) f.scale=v end
    function f:SetIgnoreParentScale(v) f.ignoreScale=v end
    function f:SetMouseMotionEnabled(v) f.motion=v end
    function f:SetSize(w,h) f.w,f.h=w,h end
    function f:SetParent(p)
        if f.parent then f.parent.kids[f]=nil end
        f.parent=p; if p then p.kids[f]=true end
    end
    if kind=="StatusBar" then
        function f:SetValue(v) f.value=v; f.timer=nil end
        function f:SetMinMaxValues(lo, hi) f.lo, f.hi = lo, hi end
    elseif kind=="Cooldown" then
        function f:SetCooldown(start,duration)
            if brokenCooldown then error("cooldown widget unavailable") end
            f.cd={start=reveal(start), duration=reveal(duration)}
        end
    end
    function f:CreateFontString() local r=recorder(f); f.label=r; return r end
    function f:CreateTexture()
        if f ~= main then local r=recorder(f); f.textures=f.textures or {}; f.textures[#f.textures+1]=r; return r end
        local index, code, alpha
        local t = {}
        function t:SetPoint(_,_,_,x,y)
            if x % 4 == 0 and y % 2 == 0 then index = (-y/2)*64 + x/4 end
        end
        local function paint() if index and code then cells[index+1]=(alpha or 1) >= .5 and code or 0 end end
        function t:SetColorTexture(r,g,b)
            code=math.floor(r*15+.5)*256+math.floor(g*15+.5)*16+math.floor(b*15+.5); paint()
        end
        -- Widgets may take secret alphas: a lit cell shows its colour, an unlit one the black behind it.
        function t:SetAlpha(a) alpha=a; paint() end
        function t:SetAlphaFromBoolean(v, yes, no)
            if rawget(_G, "noAlphaBool") then error("SetAlphaFromBoolean unavailable") end
            alpha = reveal(v) and (yes or 1) or (no or 0); paint() end
        return setmetatable(t, {__index=function() return noop end})
    end
    if parent and parent.kids then f:SetParent(parent) end
    return f
end
CreateFrame=frame; UIParent=frame("Frame"); ActionButton1={action=1}
function GetPhysicalScreenSize() return 1152,1152 end
function InCombatLockdown() return combat end
local cvars = {GamePadOverlapMouseMs="2000"}
C_CVar = {GetCVar=function(n) return cvars[n] end, SetCVar=function(n, v) assert(not combat); cvars[n]=tostring(v) end}
function GetTime() return now end
function ClearOverrideBindings() assert(not combat); aliases={} end
function SetOverrideBinding(_,_,key,cmd) assert(not combat and not busy[key]); aliases[key]=cmd end
function SetOverrideBindingClick(owner,priority,key,name,button)
    SetOverrideBinding(owner,priority,key,"CLICK "..name..":"..button)
end
function GetBindingAction(key, overrides) return (overrides and aliases[key]) or busy[key] or "" end
function GetBindingKey(cmd)
    if cmd=="ACTIONBUTTON1" then return "1" end
    for key,bound in pairs(busy) do if bound==cmd and cmd=="TARGETNEARESTENEMY" then return key end end
end
local touched={}
-- Per-slot overrides: perSlot[slot] = {start=, duration=, charges=}.
local perSlot = {}
local function cooldownOf(slot)
    local p = perSlot[slot]
    if p then return p.start, p.duration end
    return cdStart, cooldown
end
function GetActionTexture(slot) touched[slot]=true; return slot==1 and icon or icon+slot end
C_ActionBar={GetActionCooldown=function(slot)
        local start, duration = cooldownOf(slot)
        if guarded then return {startTime=hidden(start),duration=hidden(duration),isEnabled=hidden(true),modRate=hidden(rate)} end
        return {startTime=start,duration=duration,isEnabled=true,modRate=rate} end,
    GetActionCooldownDuration=function(slot)
        local start, duration = cooldownOf(slot)
        return {start=start, duration=duration/rate}
    end,
    GetActionCharges=function(slot)
        local p = perSlot[slot]
        local c = p and p.charges or charges
        if guarded then return {currentCharges=hidden(c),maxCharges=hidden(2)} end
        return {currentCharges=c,maxCharges=2} end}
function IsActionInRange(slot) if slot==61 then return false elseif slot==1 then return secret end end
function IsUsableAction(slot) if slot==61 then return false,true end; return true,false end
local mode = arg and arg[2]
local stanceMode = mode=="stance"
local enemyFull = mode=="enemyfull"
local guidMode = mode=="enemyguid"
local targetOnly = mode=="targetonly"
local threatMode = mode=="threat"
local enemyMode = mode=="enemy" or guidMode or targetOnly or threatMode
local barsMode = mode=="bars"
local partyMode = mode=="party"
local selected = {1,13,25,37,49,61,73,85,96}
if stanceMode then selected={97,98,106} end
if enemyMode then selected={1} end
if enemyFull then selected={}; for id=1,106 do selected[#selected+1]=id end end
if barsMode then selected={1,2,3,97} end
if partyMode then selected={1} end
local surnameMode = mode=="surnames"
local emptyRealm = mode=="emptyrealm"
local characterMode = surnameMode or emptyRealm or mode=="character"
local liveName, liveRealm = "鬼头大王", "艾尔文森林"
local liveId="Player-123-0000ABCD"
if emptyRealm then liveRealm="" end
if characterMode then
    selected={}
    function UnitGUID() return liveId end
    function time() return 1700000000 end
    function UnitName(unit) assert(unit=="player"); return liveName end
    function GetRealmName() return liveRealm end
end
local firstPart, secondPart = "鬼头", "圣盾"
if surnameMode then
    liveRealm=""
    Constants={CharacterNameSeparatorConsts={CHARACTERNAME_SURNAME_SEPARATOR=" "}}
    function UnitName() return firstPart, secondPart end
    function GetUnitName() return firstPart.." "..secondPart end
end
local forms=2
local stanceStart, stanceDuration = 999, 3
function GetNumShapeshiftForms() return forms end
function GetShapeshiftFormInfo(i)
    if i==1 then return 135893,true,true,465 end
    return 135890,"Aura",false,true,7294
end
function GetShapeshiftFormCooldown(i)
    local start, duration = stanceStart, i==1 and stanceDuration or 0
    if guarded then return hidden(start), hidden(duration), hidden(1), hidden(1) end
    return start,duration,1,1
end
C_Spell={GetSpellCooldownDuration=function(spell)
    if spell==465 then return {start=stanceStart, duration=stanceDuration} end
    return {start=0, duration=0}
end}
-- Nameplate fixtures. units[token] describes what the client would report.
local units, platesByUnit, target, mouseover, secretHover = {}, {}, nil, nil, false
local function unitField(u, field)
    local v = units[u] and units[u][field]
    return v
end
if enemyMode then
    function UnitExists(u)
        if u=="target" then return target~=nil end
        if u=="mouseover" then return mouseover~=nil end
        return unitField(u,"exists") or false
    end
    function UnitCanAttack(_,u) if u=="target" then u=target end; return u and unitField(u,"hostile") or false end
    function UnitIsDead(u) return unitField(u,"dead") or false end
    function UnitIsUnit(a,b)
        if a=="mouseover" then
            if secretHover then return secret end
            if b=="target" then return mouseover~=nil and mouseover==target end
            return mouseover==b
        end
        if a=="target" and b=="player" then return target=="player" end
        return b=="target" and a==target
    end
    function UnitClassification(u) return unitField(u,"class") or "normal" end
    function UnitGUID(u) return units[u] and units[u].guid end
    function UnitIsTapDenied(u) return unitField(u,"tap") or false end
    function UnitAffectingCombat(u) if u=="player" then return combat end return unitField(u,"combat") or false end
    function UnitReaction(u) return unitField(u,"reaction") end
    function UnitIsFriend(_,u) return unitField(u,"friend") end
    C_NamePlate={GetNamePlateForUnit=function(u)
        if u=="target" then return target and platesByUnit[target] end
        return platesByUnit[u]
    end}
end
if enemyMode then busy["TAB"]="TARGETNEARESTENEMY" end
local enemyConfig = enemyMode and {count=4, dirs={[1]=0,[2]=90,[3]=180,[4]=270}} or nil
if enemyFull then enemyConfig = {count=12, nearby=true, dirs={}} end
-- Only the "click the current target's nameplate" button is bound: no enemy numbers anywhere.
if targetOnly then enemyConfig = {count=0, target=true, dirs={}} end
-- A radial menu shows threat on its enemy cells.
if threatMode then enemyConfig = {count=12, nearby=true, threat=true, dirs={}} end
-- Threat fixtures: units[np].threat (nil: not on the table) and units[np].holder (a unit token the
-- holder is, a stranger's name, or nil for no target). secretThreat / secretHolder hide the answers.
local secretThreat, secretHolder, secretName = false, false, false
local currentSpell, casting = false, nil
if threatMode then
    local baseIsUnit, baseExists = UnitIsUnit, UnitExists
    local function holderOf(u) local np=u:match("^(nameplate%d+)target$"); return np and units[np] and units[np].holder, np end
    function UnitThreatSituation(who, u)
        assert(who=="player")
        local v = units[u] and units[u].threat
        if secretThreat then return hidden(v) end
        return v
    end
    function UnitExists(u)
        local holder, np = holderOf(u)
        if np then return holder ~= nil end
        return baseExists(u)
    end
    function UnitIsUnit(a, b)
        local holder, np = holderOf(a)
        if np then
            local same = holder == b
            if secretHolder then return hidden(same) end
            return same
        end
        return baseIsUnit(a, b)
    end
    function UnitName(u)
        local holder = holderOf(u)
        if holder and not holder:match("^party%d$") and holder~="player" and holder~="pet" then
            if secretName then return hidden(holder) end
            return holder
        end
    end
    function IsCurrentSpell(id) return id==6603 and currentSpell end
    function UnitCastingInfo(u) if u=="player" then return casting end end
end

-- Party fixtures: roster[e] describes player (0) and party1..4. secretFields lists what the client
-- hides in combat, curve says whether UnitHealthPercent has a ScaleTo100 curve to use.
local roster, secretFields, percentOnly = {}, {}, nil
if partyMode then
    local baseBindingKey = GetBindingKey
    busy["F1"]="TARGETPARTYMEMBER1"
    function GetBindingKey(cmd) if cmd=="TARGETPARTYMEMBER1" then return "F1" end return baseBindingKey(cmd) end
    local function member(unit) return roster[unit=="player" and 0 or tonumber(unit:match("^party(%d)$"))] end
    local function field(unit, name, value)
        if secretFields[name] then return hidden(value) end
        return value
    end
    function UnitExists(u) local m=member(u); return m ~= nil and not m.gone end
    function GetUnitName(u) local m=member(u); return m and field(u,"name",m.name) end
    function UnitName(u) local m=member(u); return m and field(u,"name",m.name) end
    function UnitClass(u) local m=member(u); if m then return "x", field(u,"class",m.class) end end
    function UnitIsDeadOrGhost(u) local m=member(u); return m and m.dead or false end
    function UnitIsConnected(u) local m=member(u); return not (m and m.offline) end
    function UnitHealth(u) local m=member(u); return m and field(u,"health",m.hp) end
    function UnitHealthMax(u) local m=member(u); return m and field(u,"health",m.max or 100) end
    function UnitHealthPercent(u, predicted, curve)
        local m=member(u); if not m then return end
        if secretFields.percent then return hidden(50) end
        local max = m.max or 100
        if max == 0 then return 0 end
        if curve then return m.hp / max * 100 end
        return m.hp / max
    end
    CurveConstants = {ScaleTo100={}}
end
loading=true
local addonNs = {slots=selected, enemy=enemyConfig, party=partyMode or nil}
assert(loadfile('app/src/main/assets/actionbar/ActionBars.lua'))('WFP_ActionBars', addonNs)
loading=false
local function step() hooks.OnUpdate(nil,.11) end
local function event(name, unit) hooks.OnEvent(nil,name,unit) end
local function dump(file, limit)
    local out = {}
    if not limit then
        limit = 0
        for i in pairs(cells) do if i > limit then limit = i end end
    end
    for i=1,limit do out[i]=cells[i] or 0 end
    file:write(table.concat(out,","))
end
-- Layout mirrors the addon and ActionBarWire.kt.
local function layout(n)
    local count = 23 + 7*n + 2
    local enemyStart = count + 5 + 128 + 128 + 96
    local barStart = enemyStart + 41
    local barEnd = barStart + 3 + n
    local stripRow = math.floor(barEnd/64) + 1
    local dialRow = stripRow + math.ceil(n/4)
    local partyStart=(n > 0 and dialRow + math.ceil(n/16)*8 or math.ceil(barStart/64))*64
    -- Party trailer rows, then two rows of party strips, then the threat region.
    local threatRow=partyStart/64 + math.ceil((4 + 5*(4+48) + 1)/64) + 2
    return {enemyStart=enemyStart, barStart=barStart, barEnd=barEnd, stripRow=stripRow, dialRow=dialRow,
        partyStart=partyStart, threatRow=threatRow, threatStart=threatRow*64}
end
local L = layout(#selected)
local function cell(i) return cells[i+1] end
local function checksum(from, to)
    local sum=0
    for i=from,to do sum=(sum*31+cell(i))%4093 end
    return sum
end
local function stripOf(i)
    local x, y = (i%4)*64+2, -(L.stripRow + math.floor(i/4))*2
    for _,fr in ipairs(frames) do if fr.kind=="StatusBar" and fr.x==x and fr.y==y then return fr end end
end
local function dialOf(i)
    local x, y = (i%16)*16 + 2, -(L.dialRow + math.floor(i/16)*8)*2 - 2
    for _,fr in ipairs(frames) do if fr.kind=="Cooldown" and fr.x==x and fr.y==y then return fr end end
end
local function fill(i)
    local bar = stripOf(i)
    if not bar then return nil end
    if bar.timer then return remaining(bar.timer) end
    return bar.value or 0
end
local function dialFill(i) local d=dialOf(i); return d and d.cd and remaining(d.cd) or 0 end
local function barMode(i) return cell(L.barStart+3+i) end
local function barsValid()
    return cell(L.barStart)==0xB4C and cell(L.barStart+1)==cell(20) and cell(L.barStart+2)==#selected and
        cell(L.barEnd)==checksum(L.barStart, L.barEnd-1)
end
local function near(a, b) return a and math.abs(a-b) < 1e-6 end
if partyMode then
    local P = L.partyStart
    local ENTRY = 4 + 48
    local function entry(e)
        local base = P + 4 + e*ENTRY
        local size, bytes = cell(base+2), {}
        for i=1,size do bytes[i]=string.char(cell(base+4+i-1)) end
        return {bits=cell(base), key=cell(base+1), size=size, hp=cell(base+3), name=table.concat(bytes), base=base}
    end
    local function validTrailer()
        assert(cell(P)==0xA47 and cell(P+1)==1 and cell(P+2)==5 and cell(P+3)==0, "party header")
        local sum = 0
        for i=P,P+3 do sum=(sum*31+cell(i))%4093 end
        for e=0,4 do
            local en = entry(e)
            for i=en.base,en.base+3 do sum=(sum*31+cell(i))%4093 end
            for i=1,en.size do sum=(sum*31+cell(en.base+3+i))%4093 end
            for i=en.size+1,48 do assert(cell(en.base+3+i)==0, "name padding is zero") end
        end
        assert(sum==cell(P+4+5*ENTRY), "party checksum")
    end
    local function refresh() now=now+1; step() end
    -- The trailer starts on its own pixel row, after the last progress dial.
    assert(P % 64 == 0 and P >= L.barEnd, P)
    -- Solo: only the player exists, as a Paladin at 80% health; party1..4 are empty entries.
    roster[0]={name="鬼头大王", class="PALADIN", hp=80}
    step()
    validTrailer()
    local me = entry(0)
    assert(me.bits==1+2*2 and me.hp==80 and me.name=="鬼头大王" and me.key>0, me.bits)
    for e=1,4 do local en=entry(e); assert(en.bits==0 and en.size==0 and en.hp==101 and en.name=="", e) end
    -- Key tokens: the player's own F1 for party1, spare chords for the rest; all distinct.
    assert(aliases["F1"]==nil and busy["F1"]=="TARGETPARTYMEMBER1")
    local seen = {}
    for e=0,4 do local k=entry(e).key; assert(k>0 and not seen[k], e); seen[k]=true end
    local spareFor = {}
    for key,cmd in pairs(aliases) do spareFor[cmd]=key end
    assert(spareFor.TARGETSELF and spareFor.TARGETPARTYMEMBER2 and spareFor.TARGETPARTYMEMBER4 and not spareFor.TARGETPARTYMEMBER1)
    -- A group: Chinese names are clipped to whole characters within 48 bytes, dead and offline flags.
    local long = ("长"):rep(20)
    roster[1]={name="Aelin", class="WARRIOR", hp=50}
    roster[2]={name=long, class="PRIEST", hp=100}
    roster[3]={name="Mira", class="MAGE", hp=40, dead=true}
    roster[4]={name="Zed", class="DEMONHUNTER", hp=90, offline=true}
    event("GROUP_ROSTER_UPDATE"); step()
    validTrailer()
    assert(entry(1).bits==1+1*2 and entry(1).hp==50 and entry(1).name=="Aelin")
    assert(entry(2).bits==1+5*2 and entry(2).size==48 and entry(2).name==("长"):rep(16) and entry(2).hp==100)
    assert(entry(3).bits==1+8*2+32 and entry(3).hp==0, "a dead member is at 0%")
    assert(entry(4).bits==1+12*2+64 and entry(4).hp==90)
    -- An unknown class is sent as zero, never as a stale value.
    roster[4].class="BARD"; refresh()
    assert(entry(4).bits==1+0*2+64)
    roster[4].class="EVOKER"; refresh(); assert(entry(4).bits==1+13*2+64)
    if arg[1] then local file=assert(io.open(arg[1],"w")); dump(file, P+5+5*ENTRY); file:close() end
    -- The strips below the trailer: one StatusBar per entry, driven by the raw health pair, which widgets
    -- accept even when it is secret. Absent members and the dead sit at zero.
    local barRow = P/64 + math.ceil((4 + 5*ENTRY + 1)/64)
    local function barOf(e)
        local x, y = (e%4)*64+2, -(barRow + math.floor(e/4))*2
        for _,fr in ipairs(frames) do if fr.kind=="StatusBar" and fr.x==x and fr.y==y then return fr end end
    end
    local function barFill(e)
        local bar = barOf(e); assert(bar, "party strip "..e)
        local hi = reveal(bar.hi)
        if not hi or hi <= 0 then return 0 end
        return math.max(0, math.min(1, reveal(bar.value) / hi))
    end
    assert(near(barFill(0), .8) and near(barFill(1), .5) and near(barFill(2), 1) and near(barFill(3), 0) and near(barFill(4), .9),
        "strips follow readable health")
    -- Strips are 60 px wide with two black pixels either side, four to a pixel row, like the cooldown strips.
    local b1 = barOf(1); assert(b1.w==60 and b1.h==2 and b1.mouse==false, "strip geometry")
    -- Combat: names, classes and raw health turn secret. The percent API (with a curve) still answers.
    combat=true
    secretFields={name=true, class=true, health=true}
    roster[1].hp, roster[1].max = 33, 100
    refresh(); validTrailer()
    assert(entry(1).hp==33 and entry(1).name=="Aelin" and entry(1).bits==1+1*2, "secret name/class keep the last readable")
    assert(near(barFill(1), .33), "the strip is driven by the secret raw pair")
    -- Without a curve the client answers with a 0..1 fraction.
    CurveConstants=nil; roster[1].hp=.5; roster[1].max=1; refresh(); assert(entry(1).hp==50 and near(barFill(1), .5))
    -- Zero maximum health is not divided: the percent API is used instead.
    secretFields={}; roster[1].hp, roster[1].max = 0, 0; refresh(); assert(entry(1).hp==0, "zero max falls back to the percent API")
    -- Everything health-related is secret (combat in an instance): the trailer says "unknown" (101), never a
    -- stale number, and the live level is carried by the strip alone.
    CurveConstants={ScaleTo100={}}
    secretFields={health=true, percent=true}
    roster[1].hp, roster[1].max = 10, 100; roster[2].hp, roster[2].max = 70, 100; roster[4].hp, roster[4].max = 35, 100
    refresh(); validTrailer()
    assert(entry(1).hp==101 and entry(2).hp==101 and entry(4).hp==101, "unreadable health is unknown, not stale")
    assert(near(barFill(1), .10) and near(barFill(2), .70) and near(barFill(4), .35), "strips keep moving in combat")
    -- It keeps following damage and healing while the numbers stay hidden.
    roster[1].hp = 90; refresh(); assert(near(barFill(1), .90) and entry(1).hp==101)
    secretFields={}; combat=false
    roster[1].hp, roster[1].max = 55, 100; refresh(); assert(entry(1).hp==55 and near(barFill(1), .55), "readable again")
    roster[2].hp, roster[2].max = 30, 60; refresh(); assert(entry(2).hp==50, "health is relative to max health")
    -- Health events refresh the trailer at once, without waiting for the periodic tick, but only for the
    -- player and party units; a nameplate or target event is ignored.
    assert(events.UNIT_HEALTH and events.UNIT_MAXHEALTH and events.UNIT_CONNECTION and events.GROUP_ROSTER_UPDATE)
    local registered = {}
    for _,u in ipairs(unitEvents.UNIT_HEALTH or {}) do registered[u]=true end
    assert(registered.player and registered.party1 and registered.party2 and registered.party3 and registered.party4 and not registered.target)
    roster[2].hp, roster[2].max = 15, 60
    event("UNIT_HEALTH", "target"); step(); assert(entry(2).hp==50, "other units never refresh the roster")
    event("UNIT_HEALTH", "party2"); step(); assert(entry(2).hp==25, "UNIT_HEALTH refreshes at once")
    roster[2].hp = 6; event("UNIT_MAXHEALTH", "party2"); step(); assert(entry(2).hp==10)
    roster[2].hp = 30
    step(); assert(entry(2).hp==10, "nothing changes between events inside the tick")
    now=now+.3; step(); assert(entry(2).hp==50, "the periodic tick still catches a missed event")
    -- Members who leave clear their whole entry, including stale name bytes.
    roster[2].gone=true; roster[3].gone=true; event("GROUP_ROSTER_UPDATE"); step()
    validTrailer()
    for _,e in ipairs({2,3}) do local en=entry(e); assert(en.bits==0 and en.size==0 and en.hp==101, e) end
    assert(entry(2).name=="" and entry(3).name=="" and entry(1).name=="Aelin" and entry(4).name=="Zed")
    -- A member without a name API result still shows as present, with no name bytes.
    roster[1].name=""; roster[1].class="HUNTER"; refresh()
    assert(entry(1).bits==1+3*2 and entry(1).name=="Aelin", "empty names never overwrite a readable one")
    print("Party relay passed for solo and group rosters, clipped UTF-8 names, class IDs, dead/offline flags, key tokens, health percent via raw values, curve and fraction, secret fallbacks and departures.")
    return
end
if surnameMode then
    local function login(expected)
        event("PLAYER_ENTERING_WORLD")
        hooks.OnUpdate(nil,1)
        assert(cells[26]==0xBA8 and cells[27]==#expected and cells[28]==0, expected)
        for i=1,#expected do assert(cells[29+i]==expected:byte(i), expected) end
    end
    local file=assert(io.open(arg[1],"w"))
    local function line() dump(file); file:write("\n") end
    login("鬼头 圣盾")
    line()
    event("PLAYER_LEAVING_WORLD")
    liveId="Player-123-0000ABCE"; secondPart="圣光"
    login("鬼头 圣光")
    line()
    event("PLAYER_LEAVING_WORLD"); GetUnitName=nil
    login("鬼头 圣光")
    event("PLAYER_LEAVING_WORLD"); GetUnitName=function() return firstPart end
    login("鬼头 圣光")
    event("PLAYER_LEAVING_WORLD")
    firstPart,secondPart="十方清风明月长安城","晨星暮雪山河万里春"
    login(firstPart.." "..secondPart)
    line(); file:close()
    print("Full-name relay passed for shared first names, tuple fallback and UTF-8 over 48 bytes.")
    return
end
if characterMode then
    event("PLAYER_ENTERING_WORLD")
    hooks.OnUpdate(nil,1)
    assert(cells[22]==128 and cells[23]==0 and next(aliases)==nil)
    assert(cells[26]==0xBA8 and cells[27]==#liveName and cells[28]==#liveRealm and cells[29]==#liveId)
    -- Without enemy targeting or slots no trailer or strip is drawn.
    assert(cell(L.enemyStart)==nil and cell(L.barStart)==nil)
    if arg[1] then local file=assert(io.open(arg[1],"w")); dump(file); file:close() end
    event("PLAYER_LEAVING_WORLD")
    assert(cells[27]==0 and cells[28]==0 and cells[29]==0)
    liveName,liveRealm="小号","新服"
    event("PLAYER_ENTERING_WORLD")
    hooks.OnUpdate(nil,1)
    assert(cells[27]==#liveName and cells[28]==#liveRealm and cells[30]==liveName:byte(1))
    -- A client with an unreadable GUID and no realm API still reports the role.
    event("PLAYER_LEAVING_WORLD")
    liveId=secret; GetRealmName=nil; WFP_LayoutCharacterID=nil
    event("PLAYER_ENTERING_WORLD"); hooks.OnUpdate(nil,1)
    local localId=WFP_LayoutCharacterID
    assert(localId:match("^local%-") and cells[27]==#liveName and cells[28]==0 and cells[29]==#localId)
    event("PLAYER_LEAVING_WORLD"); event("PLAYER_ENTERING_WORLD"); hooks.OnUpdate(nil,1)
    assert(WFP_LayoutCharacterID==localId)
    print("Character changes relayed with empty realm, restricted GUID and zero dynamic slots.")
    return
end
if enemyMode then
    local function plate(level) local p=frame("Frame"); p.level=level; return p end
    local function badgeOn(p)
        for kid in pairs(p.kids) do if kid.label and kid.shown then return kid end end
    end
    local function markerOn(p)
        for _, holder in ipairs({p, addonNs.findHealthBar(p)}) do
            if holder.kids then for kid in pairs(holder.kids) do if kid.cells and kid.shown then return kid end end end
        end
    end
    local function markersOn(p)
        local n = 0
        for _, holder in ipairs({p, addonNs.findHealthBar(p)}) do
            if holder.kids then for kid in pairs(holder.kids) do if kid.cells and kid.shown then n = n + 1 end end end
            if holder == addonNs.findHealthBar(p) then break end
        end
        return n
    end
    -- Independent copy of the marker code shared with EnemyMarker.kt.
    local function expectedMarker(k)
        local pal={{1,0,0},{0,1,0},{0,0,1},{1,1,0},{0,1,1},{1,0,1}}
        local v=k-1; local d1,d2=math.floor(v/6),v%6
        return {{1,1,1},pal[d1+1],pal[d2+1],pal[(d1+d2+4)%6+1],{1,1,1}}
    end
    local function sameColor(a,b) return a[1]==b[1] and a[2]==b[2] and a[3]==b[3] end
    local function checkMarker(m, k, bar)
        assert(m and m.mouse==false and m.click==false and m.motion==false, "marker never takes the mouse")
        assert(m.ignoreScale==true and m.ignoreAlpha==true and math.abs(m.scale-768/1152)<1e-9, "pixel-exact marker")
        assert(m.w==22 and m.h==7, "22x7 pixels")
        assert(m.anchor[1]=="CENTER" and m.anchor[2]==bar and m.anchor[3]=="CENTER" and m.anchor[4]==-24 and m.anchor[5]==0, "marker on the bar's vertical centre, left of the centre text")
        local want=expectedMarker(k)
        assert(sameColor(m.border.rgb,{0,0,0}) and m.border.w==22 and m.border.h==7)
        for i=1,5 do
            local c=m.cells[i]
            assert(sameColor(c.rgb,want[i]), "marker "..k.." cell "..i)
            assert(c.w==4 and c.h==5 and c.anchor[4]==1+(i-1)*4 and c.anchor[5]==-1)
        end
    end
    local function checkBadge(b, bar)
        assert(b.anchor[1]=="RIGHT" and b.anchor[2]==bar and b.anchor[3]=="LEFT" and b.anchor[4]==-4 and b.anchor[5]==0, "badge left of the bar")
    end
    -- Same key order as ActionBars.lua and ActionBarSync.kt.
    local keyToken = {}
    do
        local base = {}
        for k in ("ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890-="):gmatch(".") do base[#base+1]=k end
        for i=1,12 do base[#base+1]="F"..i end
        for _,k in ipairs({"HOME","END","INSERT","DELETE","PAGEUP","PAGEDOWN","UP","DOWN","LEFT","RIGHT","SPACE","TAB","BUTTON3"}) do base[#base+1]=k end
        for i=0,9 do base[#base+1]="NUMPAD"..i end
        local n=0
        for _,mod in ipairs({"", "SHIFT-", "CTRL-", "ALT-", "CTRL-SHIFT-", "ALT-SHIFT-", "ALT-CTRL-"}) do
            for _,k in ipairs(base) do n=n+1; keyToken[mod..k]=n end
        end
    end
    local function enemyWords()
        local s=L.enemyStart
        assert(cell(s)==0xE4A and cell(s+1)==5 and cell(s+3)%16==12)
        assert(cell(s+4+36)==checksum(s, s+3+36), "enemy checksum")
        local out={flags=cell(s+2)%4, cycle=math.floor((cell(s+2)%2048)/4), targetHover=cell(s+2)>=2048,
            targetSeq=math.floor(cell(s+3)/16), mode=math.floor(cell(s+4+2)/4)}
        assert(out.targetSeq<256 and out.mode<16, "v4 sequence and input mode in range")
        for k=1,12 do
            local base=s+4+(k-1)*3
            local hover=cell(base+2)
            -- Version 4: the first number's hover word also carries 4*input mode.
            if k==1 then hover=hover%4 end
            -- Version 5: the value word carries the threat fields above the number.
            local value=cell(base)
            assert(value%16==k and hover>=0 and hover<=2, "hover word")
            -- No unit on a number: never under the cursor.
            if cell(base+1)==0 then assert(hover==0, "hover on an empty number") end
            out[k]={bits=cell(base+1), hover=hover, threat=math.floor(value/16)%8,
                attack=math.floor(value/128)%2==1, holder=math.floor(value/256)}
            if cell(base+1)==0 then assert(value==k, "no threat fields on an empty number") end
        end
        return out
    end
    if targetOnly then
        step(); assert(events.NAME_PLATE_UNIT_ADDED and events.PLAYER_TARGET_CHANGED)
        -- Hostile plates are still numbered and marked for the relay, but no badge is shown.
        local hp=plate(30); units.nameplate5={exists=true, hostile=true}; platesByUnit.nameplate5=hp
        event("NAME_PLATE_UNIT_ADDED","nameplate5"); step()
        assert(not badgeOn(hp), "no numbered badge without enemy numbers in any layout")
        checkMarker(markerOn(hp), 1, hp)
        local wire=enemyWords(); assert(wire[1].bits%2==1 and wire.flags<2)
        -- The hostile target is found through its relayed number: no target marker on top.
        target="nameplate5"; event("PLAYER_TARGET_CHANGED"); step()
        wire=enemyWords(); assert(wire.flags>=2 and math.floor(wire[1].bits/2)%2==1)
        assert(markersOn(hp)==1)
        -- A friendly NPC target has no number: its plate gets the target marker 13.
        local fp=plate(40); units.nameplate6={exists=true, hostile=false, reaction=5, friend=true}; platesByUnit.nameplate6=fp
        event("NAME_PLATE_UNIT_ADDED","nameplate6")
        target="nameplate6"; event("PLAYER_TARGET_CHANGED"); step()
        assert(not badgeOn(fp)); checkMarker(markerOn(fp), 13, fp)
        wire=enemyWords(); assert(wire.flags>=2 and math.floor(wire[1].bits/2)%2==0)
        -- Plate clicks need mouse mode right after stick input: never in combat, then on entering the world.
        combat=true; event("PLAYER_ENTERING_WORLD"); assert(cvars.GamePadOverlapMouseMs=="2000")
        combat=false; event("PLAYER_ENTERING_WORLD"); assert(cvars.GamePadOverlapMouseMs=="0")
        cvars.GamePadOverlapMouseMs="2000"; event("PLAYER_REGEN_ENABLED"); assert(cvars.GamePadOverlapMouseMs=="0")
        print("Target-only relay passed: plates marked without badges, numbered and friendly targets both locatable.")
        return
    end
    if threatMode then
        local T = L.threatStart
        local function plateUnit(u, fields)
            fields.exists, fields.hostile = true, true
            units["nameplate"..u]=fields; platesByUnit["nameplate"..u]=plate(10+u)
            event("NAME_PLATE_UNIT_ADDED", "nameplate"..u)
        end
        local function names()
            assert(cell(T)==0xE7B and cell(T+1)==1 and cell(T+3)==0, "holder trailer header")
            local sum, out = 0, {}
            for i=T,T+3 do sum=(sum*31+cell(i))%4093 end
            for e=0,3 do
                local base=T+4+e*37
                local size=cell(base); sum=(sum*31+size)%4093
                local bytes={}
                for i=1,size do bytes[i]=string.char(cell(base+i)); sum=(sum*31+cell(base+i))%4093 end
                for i=size+1,36 do assert(cell(base+i)==0, "zero padding") end
                if e < cell(T+2) then out[#out+1]=table.concat(bytes) else assert(size==0) end
            end
            assert(cell(T+4+4*37)==sum, "holder trailer checksum")
            return out
        end
        local function threatStrip(k)
            local x, y = ((k-1)%4)*64+2, -(L.threatRow + 3 + math.floor((k-1)/4))*2
            for _,fr in ipairs(frames) do if fr.kind=="StatusBar" and fr.x==x and fr.y==y then return fr end end
        end
        local function stripLevel(k)
            local bar=threatStrip(k); if not bar then return 0 end
            local v=reveal(bar.value); if v==nil then return 0 end
            return (v-bar.lo)/(bar.hi-bar.lo)
        end
        local function holderLit(k)
            local lit={}
            for j=1,6 do lit[j]=(cells[(L.threatRow+6)*64+(k-1)*6+j] or 0)==0xFFF end
            return lit
        end
        local function settle() now=now+.3; hooks.OnUpdate(nil,.3) end
        step()
        assert(events.UNIT_THREAT_LIST_UPDATE and events.UNIT_THREAT_SITUATION_UPDATE and events.UNIT_TARGET)
        assert(events.PLAYER_ENTER_COMBAT and events.START_AUTOREPEAT_SPELL and events.UNIT_SPELLCAST_SUCCEEDED)
        assert(unitEvents.UNIT_SPELLCAST_SUCCEEDED[1]=="player", "spell casts of the player only")
        -- #1 the player tanks it securely, #2 party1 tanks it insecurely, #3 a guard has it while the player
        -- is high on threat, #4 no target and low threat, #5 the pet has it and the player is not on its table.
        plateUnit(2, {threat=3, holder="player"})
        plateUnit(5, {threat=2, holder="party1"})
        plateUnit(7, {threat=1, holder="卫兵托马斯"})
        plateUnit(9, {threat=0})
        plateUnit(11, {holder="pet"})
        combat=true; settle()
        local wire=enemyWords()
        assert(wire[1].threat==5 and wire[1].holder==1, "secure tank: status 3, held by the player")
        assert(wire[2].threat==4 and wire[2].holder==2, "insecure: status 2, held by party1")
        assert(wire[3].threat==3 and wire[3].holder==8, "high threat, held by a named stranger")
        assert(wire[4].threat==2 and wire[4].holder==12, "low threat, nobody targeted")
        assert(wire[5].threat==1 and wire[5].holder==6, "not on the table, the pet holds it")
        for k=1,5 do assert(not wire[k].attack) end
        for k=6,12 do assert(wire[k].bits==0 and wire[k].threat==0 and wire[k].holder==0) end
        local list=names(); assert(#list==1 and list[1]=="卫兵托马斯", list[1])
        -- Readable answers leave the strips empty and the holder cells dark.
        for k=1,5 do assert(stripLevel(k)==0); for j=1,6 do assert(not holderLit(k)[j]) end end
        -- Attacking: only the current target, and only while auto attack, a cast or a fresh spell says so.
        target="nameplate2"; event("PLAYER_TARGET_CHANGED"); settle()
        wire=enemyWords(); assert(not wire[1].attack, "a target alone is not being attacked")
        currentSpell=true; event("UNIT_THREAT_LIST_UPDATE","nameplate2"); settle()
        wire=enemyWords(); assert(wire[1].attack and not wire[2].attack, "auto attack on the target")
        if arg[1] then local file=assert(io.open(arg[1],"w")); dump(file); file:write("\n") ; file:close() end
        currentSpell=false; event("PLAYER_LEAVE_COMBAT"); settle()
        wire=enemyWords(); assert(not wire[1].attack)
        event("PLAYER_ENTER_COMBAT"); settle(); assert(enemyWords()[1].attack, "melee swing started")
        event("PLAYER_LEAVE_COMBAT"); settle()
        casting="火球术"; event("UNIT_SPELLCAST_START","player"); settle(); assert(enemyWords()[1].attack, "casting at the target")
        casting=nil; event("UNIT_SPELLCAST_SUCCEEDED","player"); settle(); assert(enemyWords()[1].attack, "spell just landed")
        now=now+3.1; event("UNIT_TARGET","nameplate2"); settle(); assert(not enemyWords()[1].attack, "an old spell no longer counts")
        event("UNIT_SPELLCAST_SUCCEEDED","player"); settle(); assert(enemyWords()[1].attack)
        target="nameplate5"; event("PLAYER_TARGET_CHANGED"); settle()
        wire=enemyWords(); assert(not wire[1].attack and not wire[2].attack, "a spell on the old target never lights the new one")
        -- Threat changes arrive through their events, within 0.1 s, without waiting for the 0.25 s scan.
        units.nameplate2.threat=1; units.nameplate2.holder="party1"
        event("UNIT_THREAT_SITUATION_UPDATE","nameplate2"); now=now+.11; hooks.OnUpdate(nil,.11)
        wire=enemyWords(); assert(wire[1].threat==3 and wire[1].holder==2, "aggro lost to party1")
        units.nameplate2.threat=3; units.nameplate2.holder="player"
        -- Throttled: a second event inside 0.1 s waits for the next window.
        event("UNIT_THREAT_SITUATION_UPDATE","nameplate2"); hooks.OnUpdate(nil,.001)
        assert(enemyWords()[1].threat==3, "at most one threat pass per 0.1 s")
        now=now+.11; hooks.OnUpdate(nil,.11); assert(enemyWords()[1].threat==5)
        -- Secret threat (combat restrictions): the strip carries the status, the word says "read the strip".
        secretThreat=true; settle()
        wire=enemyWords()
        for k=1,5 do assert(wire[k].threat==6, "secret threat code") end
        assert(near(stripLevel(1), 1) and near(stripLevel(2), .75) and near(stripLevel(3), .5) and near(stripLevel(4), .25))
        assert(stripLevel(5)==0, "a secret nil is never drawn as a status")
        -- Secret holder: the holder cells carry UnitIsUnit, one lit cell per number at most.
        secretHolder=true; settle()
        wire=enemyWords()
        for _,k in ipairs({1,2,3,5}) do assert(wire[k].holder==13, "secret holder code") end
        assert(wire[4].holder==12, "UnitExists still says nobody is targeted")
        local want={[1]=1,[2]=2,[5]=6}
        for k=1,5 do
            local lit=holderLit(k)
            for j=1,6 do assert(lit[j]==(want[k]==j), "holder cell "..k.."/"..j) end
        end
        assert(#names()==0, "no names while holders are secret")
        -- A client that cannot take a secret alpha cannot draw secret holders: unknown, never a guess.
        _G.noAlphaBool=true; settle()
        wire=enemyWords(); assert(wire[1].holder==0 and wire[2].holder==0 and wire[4].holder==12)
        for j=1,6 do assert(not holderLit(1)[j]) end
        _G.noAlphaBool=false; settle(); assert(enemyWords()[1].holder==13)
        local file=arg[1] and assert(io.open(arg[1],"a"))
        if file then
            dump(file); file:write("\n")
            local fills={}; for k=1,12 do fills[k]=math.floor(stripLevel(k)*4095+.5) end
            file:write(table.concat(fills, ",")); file:write("\n"); file:close()
        end
        secretThreat=false
        -- Secret names: the stranger is "someone else" without a name.
        secretHolder=false; secretName=true; settle()
        wire=enemyWords(); assert(wire[3].holder==7 and #names()==0, "secret stranger name: other, unnamed")
        secretName=false
        -- Five strangers: four names fit, the fifth is unnamed.
        units.nameplate2.holder="甲"; units.nameplate5.holder="乙"; units.nameplate7.holder="丙"
        units.nameplate9.holder="丁"; units.nameplate11.holder="戊"; settle()
        wire=enemyWords(); list=names()
        assert(#list==4 and wire[1].holder==8 and wire[4].holder==11 and wire[5].holder==7, "four named holders")
        -- Two plates on the same stranger share one name entry.
        units.nameplate5.holder="甲"; settle(); wire=enemyWords()
        assert(wire[2].holder==8 and #names()==4)
        -- No threat API at all: unknown everywhere, nothing breaks.
        local api=UnitThreatSituation; UnitThreatSituation=nil; settle()
        wire=enemyWords(); for k=1,5 do assert(wire[k].threat==0) end
        UnitThreatSituation=api
        -- A plate that goes away takes its threat fields with it at once.
        event("NAME_PLATE_UNIT_REMOVED","nameplate2"); step()
        wire=enemyWords(); assert(wire[1].bits==0 and wire[1].threat==0 and wire[1].holder==0)
        print("Threat relay passed for four states and nil, attack detection, player/party/pet/named/unnamed holders, secret strips and holder cells, throttling and removal.")
        return
    end
    if guidMode then
        step()
        assert(events.ZONE_CHANGED_NEW_AREA and events.PLAYER_REGEN_ENABLED and events.PLAYER_ENTERING_WORLD)
        local function add(u, guid)
            units["nameplate"..u]={exists=true, hostile=true, guid=guid}
            platesByUnit["nameplate"..u]=plate(10+u)
            event("NAME_PLATE_UNIT_ADDED", "nameplate"..u)
        end
        local function number(u)
            local b=platesByUnit["nameplate"..u] and badgeOn(platesByUnit["nameplate"..u])
            return b and tonumber(b.label.text)
        end
        local function gone(u)
            event("NAME_PLATE_UNIT_REMOVED", "nameplate"..u)
            units["nameplate"..u]=nil; platesByUnit["nameplate"..u]=nil
        end
        local function scan() hooks.OnUpdate(nil,.26) end
        -- Everything off screen, reservations flushed, rest periods over.
        local function reset()
            for u=1,40 do if units["nameplate"..u] then gone(u) end end
            event("ZONE_CHANGED_NEW_AREA"); now=now+5; scan()
        end
        -- 1. #1 turns away, #2 stays #2, a newcomer cannot take the reserved #1, #1 returns on another token.
        add(1,"Creature-A"); add(2,"Creature-B")
        assert(number(1)==1 and number(2)==2)
        gone(1); scan()
        assert(number(2)==2, "#2 never shifts to #1")
        now=now+3
        add(3,"Creature-C"); assert(number(3)==3, "newcomer skips the reserved number")
        now=now+5
        add(9,"Creature-A"); assert(number(9)==1, "same GUID, other token: number restored")
        assert(number(2)==2 and number(3)==3)
        step(); local wire=enemyWords(); assert(wire[1].bits%2==1 and wire[2].bits%2==1 and wire[3].bits%2==1)
        -- 2. Grace period: back at 11.9 s the number returns, after 12 s it is gone.
        reset()
        add(1,"Creature-A"); add(2,"Creature-B")
        gone(1); gone(2)
        now=now+11.9; add(5,"Creature-B"); assert(number(5)==2, "restored inside the grace period")
        gone(5); now=now+12.1; scan()
        add(6,"Creature-A"); assert(number(6)==1, "expired reservation: smallest free number")
        add(7,"Creature-B"); assert(number(7)==2)
        reset()
        add(1,"Creature-A"); add(2,"Creature-B"); gone(2); gone(1)
        now=now+12.1
        add(8,"Creature-B"); assert(number(8)==1, "expired reservation is not restored")
        -- 3. A mob that died is not reserved: same GUID on a new plate takes the normal path (0.75 s rest).
        reset()
        add(1,"Creature-A"); add(2,"Creature-B")
        units.nameplate1.dead=true; scan()
        assert(not number(1) and number(2)==2)
        gone(1)
        add(5,"Creature-A"); assert(number(5)==3, "dead mob keeps no reservation; #1 still rests")
        now=now+1; scan()
        add(6,"Creature-D"); assert(number(6)==1)
        -- 4. Combat end and zone changes flush reservations but keep visible plates.
        for _,flush in ipairs({"PLAYER_REGEN_ENABLED","ZONE_CHANGED_NEW_AREA","PLAYER_ENTERING_WORLD"}) do
            reset()
            add(1,"Creature-A"); add(2,"Creature-B"); add(3,"Creature-C")
            gone(1); gone(2)
            event(flush); now=now+1; scan()
            assert(number(3)==3, "visible plate keeps its number on "..flush)
            add(8,"Creature-B"); assert(number(8)==1, "reservation flushed on "..flush)
        end
        -- Without a flush the same sequence restores #2.
        reset()
        add(1,"Creature-A"); add(2,"Creature-B"); gone(1); gone(2); now=now+1
        add(8,"Creature-B"); assert(number(8)==2)
        -- 5. All twelve numbers on screen or reserved: the longest-reserved one is evicted for a newcomer.
        reset()
        for k=1,12 do add(k,"Creature-"..k) end
        for k=1,12 do assert(number(k)==k) end
        gone(1); now=now+1; gone(2); now=now+1
        add(20,"Creature-New"); assert(number(20)==1, "oldest reservation evicted first")
        add(21,"Creature-1"); assert(number(21)==2, "next oldest reservation makes room")
        add(22,"Creature-2"); assert(not number(22), "nothing left to evict: waits for a free number")
        -- 6. Secret GUIDs (combat): no error, no comparison, behaviour as before (token + 0.75 s rest).
        reset()
        units.nameplate1={exists=true, hostile=true, guid=secret}; platesByUnit.nameplate1=plate(11)
        units.nameplate2={exists=true, hostile=true, guid=secret}; platesByUnit.nameplate2=plate(12)
        event("NAME_PLATE_UNIT_ADDED","nameplate1"); event("NAME_PLATE_UNIT_ADDED","nameplate2")
        assert(number(1)==1 and number(2)==2)
        gone(1); scan()
        assert(number(2)==2)
        add(3,secret); assert(number(3)==3, "#1 still rests for 0.75 s")
        now=now+1
        units.nameplate9={exists=true, hostile=true, guid=secret}; platesByUnit.nameplate9=plate(19)
        event("NAME_PLATE_UNIT_ADDED","nameplate9"); assert(number(9)==1, "after the rest the smallest number is free again")
        -- A readable GUID is picked up once combat ends, and a mixed pull never errors.
        units.nameplate2.guid="Creature-X"; scan(); gone(2)
        now=now+1; add(11,"Creature-X"); assert(number(11)==2)
        print("Enemy GUID cache passed for number restore within 12 s on another token, expiry, death, combat-end and zone flushes, oldest-reserved eviction and secret GUIDs.")
        return
    end
    step(); assert(events.NAME_PLATE_UNIT_ADDED and events.NAME_PLATE_UNIT_REMOVED and events.PLAYER_TARGET_CHANGED)
    -- nameplateN cannot be targeted by addon code (/target nameplateN, [@nameplateN] and a secure
    -- "target" button are all ignored by the client), so no per-nameplate button may exist.
    for _,fr in ipairs(frames) do assert(not (fr.name and fr.name:match("^WFP_NP")), fr.name) end
    for _,cmd in pairs(aliases) do assert(not cmd:match("WFP_NP"), cmd) end
    local wire=enemyWords()
    -- The player's own Tab binding is relayed as the cycle key, with no new override binding.
    assert(wire.cycle==keyToken["TAB"] and wire.cycle>0 and wire.cycle<=511, wire.cycle)
    assert(aliases["TAB"]==nil)
    for k=1,12 do assert(wire[k].bits==0) end
    -- Friendly, dead and secret plates never get numbers. High tokens and neutral units do.
    local p1, p2, p3, p4, p14, p23, p30 = plate(10), plate(12), plate(14), plate(16), plate(18), plate(20), plate(22)
    units.nameplate1={exists=true, hostile=false, reaction=5, friend=true}; platesByUnit.nameplate1=p1
    units.nameplate2={exists=true, hostile=true, class="elite", combat=true}; platesByUnit.nameplate2=p2
    units.nameplate3={exists=true, hostile=true, dead=true}; platesByUnit.nameplate3=p3
    units.nameplate4={exists=true, hostile=secret}; platesByUnit.nameplate4=p4
    units.nameplate14={exists=true, hostile=true}; platesByUnit.nameplate14=p14
    units.nameplate23={exists=true, hostile=true, reaction=4, friend=false}; platesByUnit.nameplate23=p23
    -- Restricted UnitCanAttack: a readable neutral reaction that is not friendly still counts.
    units.nameplate30={exists=true, hostile=secret, reaction=4, friend=false}; platesByUnit.nameplate30=p30
    for _,u in ipairs({"nameplate1","nameplate2","nameplate3","nameplate4","nameplate14","nameplate23","nameplate30"}) do event("NAME_PLATE_UNIT_ADDED", u) end
    step()
    local b1, b2, b3, b4 = badgeOn(p2), badgeOn(p14), badgeOn(p23), badgeOn(p30)
    assert(b1 and b1.label.text=="1" and not b1.ring.shown and not b1.glow.shown)
    assert(b2 and b2.label.text=="2" and b3 and b3.label.text=="3" and b4 and b4.label.text=="4")
    -- The colour and the rim pip (pointing right for #2) match the radial wedge.
    assert(b2.fill.color[1]==0x22/255 and b2.pip and b2.pip.x>12 and math.abs(b2.pip.y)<1e-9)
    assert(b1.mouse==false and b1.click==false and b1.ignoreAlpha==true and b1.level==32)
    assert(not badgeOn(p1) and not badgeOn(p3) and not badgeOn(p4))
    wire=enemyWords()
    assert(wire[1].bits==1+8+16, wire[1].bits)
    -- No layout asked for threat: the version 5 fields stay zero and no threat region is drawn.
    for k=1,12 do assert(wire[k].threat==0 and not wire[k].attack and wire[k].holder==0) end
    assert(not events.UNIT_THREAT_LIST_UPDATE and cells[L.threatStart+1]==nil)
    assert(wire[2].bits==1 and wire[3].bits==1 and wire[4].bits==1 and wire[5].bits==0)
    -- Current target: thick gold ring, pulsing glow driven by OnUpdate.
    target="nameplate2"; combat=true; event("PLAYER_TARGET_CHANGED"); step()
    wire=enemyWords()
    assert(wire.flags==3 and wire[1].bits==1+2+8+16)
    assert(b1.target and b1.scripts.OnUpdate and b1.ring.shown and b1.glow.shown and b1.edge.color[1]==0)
    b1.scripts.OnUpdate(b1, .3); assert(b1.glow.alpha and b1.glow.alpha > .45)
    if arg[1] then local file=assert(io.open(arg[1],"w")); dump(file); file:close() end
    -- Hover: nothing under the cursor is a readable "no" for every live number.
    assert(wire[1].hover==1 and wire[4].hover==1 and not wire.targetHover)
    -- The game's own mouseover is relayed on the very next frame, without waiting for the 33 ms tick.
    mouseover="nameplate14"; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire[2].hover==2 and wire[1].hover==1 and wire[3].hover==1 and not wire.targetHover)
    assert(wire.flags==3 and wire.cycle>0, "hover bit leaves flags and the cycle key intact")
    -- The target under the cursor sets bit 11 as well.
    mouseover="nameplate2"; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire[1].hover==2 and wire[2].hover==1 and wire.targetHover)
    -- A secret answer is "unknown", never a guess.
    secretHover=true; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire[1].hover==0 and wire[2].hover==0 and not wire.targetHover)
    secretHover=false; mouseover=nil; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire[1].hover==1 and wire[2].hover==1 and not wire.targetHover)
    -- Input mode: unknown without the gamepad API, then gamepad mode, mouselook and free look,
    -- each relayed on the very frame it changes.
    assert(wire.mode==0, "no input API: mode unknown")
    local pad, look, free = true, false, false
    IsUsingGamepad=function() return pad end
    IsMouselooking=function() return look end
    IsGamePadFreelookEnabled=function() return free end
    hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1+2, wire.mode)
    assert(wire[1].hover==1 and wire.flags==3, "mode leaves the rest of the trailer intact")
    pad=false; hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1)
    look=true; hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1+4)
    look=false; free=true; hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1+8)
    free=false; hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1)
    -- Only IsUsingMouse: its opposite stands in; a secret answer is unknown.
    IsUsingGamepad=nil; IsUsingMouse=function() return false end
    hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==1+2)
    IsUsingMouse=function() return secret end
    hooks.OnUpdate(nil,.001); wire=enemyWords(); assert(wire.mode==0)
    IsUsingMouse, IsMouselooking, IsGamePadFreelookEnabled = nil, nil, nil
    hooks.OnUpdate(nil,.001)
    -- A target change is published on the very next frame too, and steps the target sequence even
    -- when the target moves between units without a number (Tab must see every hop at once).
    local seq=wire.targetSeq
    target=nil; event("PLAYER_TARGET_CHANGED"); hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.targetSeq==(seq+1)%256 and wire.flags==1 and wire[1].bits==1+8+16, "target change published at once")
    units.nameplate40={exists=true, hostile=false, reaction=5, friend=true}
    target="nameplate40"; event("PLAYER_TARGET_CHANGED"); hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.targetSeq==(seq+2)%256 and wire.flags==3, "unnumbered target still steps the sequence")
    units.nameplate41={exists=true, hostile=false, reaction=5, friend=true}
    target="nameplate41"; event("PLAYER_TARGET_CHANGED"); hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.targetSeq==(seq+3)%256 and wire.flags==3, "unnumbered to unnumbered hop is visible")
    for k=1,12 do assert(math.floor(wire[k].bits/2)%2==0) end
    units.nameplate40, units.nameplate41 = nil, nil
    target="nameplate2"; event("PLAYER_TARGET_CHANGED"); hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.targetSeq==(seq+4)%256 and wire[1].bits==1+2+8+16)
    -- The sequence wraps within its eight bits.
    for _=1,300 do event("PLAYER_TARGET_CHANGED") end; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.targetSeq==(seq+304)%256 and wire.targetSeq<256)
    -- Both version 4 fields travel together without touching each other or the hover state.
    local seqNow=wire.targetSeq
    IsUsingGamepad=function() return true end; IsMouselooking=function() return true end
    target="nameplate2"; event("PLAYER_TARGET_CHANGED"); hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.mode==1+2+4 and wire.targetSeq==(seqNow+1)%256, "mode and sequence coexist")
    assert(wire[1].hover==1 and wire[1].bits==1+2+8+16 and wire.flags==3, "v4 fields leave the trailer intact")
    IsUsingGamepad, IsMouselooking = nil, nil; hooks.OnUpdate(nil,.001)
    wire=enemyWords(); assert(wire.mode==0 and wire.targetSeq==(seqNow+1)%256)
    -- No change: the 33 ms throttle still holds.
    local before=cell(20); hooks.OnUpdate(nil,.001); assert(cell(20)==before, "no publish without a change")
    -- Numbers are sticky: the ticker never renumbers live units.
    hooks.OnUpdate(nil,.26); hooks.OnUpdate(nil,.26)
    wire=enemyWords(); assert(wire[1].bits==1+2+8+16 and wire[2].bits==1)
    -- The client still returns the old plate during REMOVED; the badge must go at once.
    event("NAME_PLATE_UNIT_REMOVED", "nameplate2")
    assert(not b1.shown and b1.parent==UIParent and not b1.scripts.OnUpdate)
    step(); wire=enemyWords(); assert(wire[1].bits==0)
    -- The same token comes back as another mob straight away: it gets a fresh number,
    -- #1 rests first so a flick aimed at the old #1 never lands on the newcomer.
    target=nil; units.nameplate2={exists=true, hostile=true, tap=true}
    event("NAME_PLATE_UNIT_ADDED", "nameplate2")
    local b5=badgeOn(p2)
    assert(b5 and b5.label.text=="5" and b5.alpha==.6)
    step(); wire=enemyWords(); assert(wire[1].bits==0 and wire[5].bits==1+4)
    -- After the rest period the smallest free number is handed out again.
    now=now+1
    local p6=plate(24); units.nameplate6={exists=true, hostile=true}; platesByUnit.nameplate6=p6
    event("NAME_PLATE_UNIT_ADDED", "nameplate6")
    assert(badgeOn(p6) and badgeOn(p6).label.text=="1")
    -- No more than twelve numbers; the thirteenth enemy waits for a free one.
    for u=31,38 do units["nameplate"..u]={exists=true, hostile=true}; platesByUnit["nameplate"..u]=plate(30+u) end
    hooks.OnUpdate(nil,.26)
    wire=enemyWords()
    for k=1,12 do assert(wire[k].bits%2==1, k) end
    assert(not badgeOn(platesByUnit.nameplate38))
    -- Death without an event is caught by the 0.25 s fallback ticker and frees its number.
    units.nameplate14.dead=true; now=now+1
    hooks.OnUpdate(nil,.26)
    assert(not badgeOn(p14))
    assert(badgeOn(platesByUnit.nameplate38) and badgeOn(platesByUnit.nameplate38).label.text=="2")
    -- Combat never reconfigures the secure buttons.
    event("UPDATE_BINDINGS"); step()
    -- Health-bar resolution: Plater's unitFrame.healthBar first, then the default UI's bars.
    local fhb=addonNs.findHealthBar
    do
        local a,b,c,d=frame("Frame"),frame("Frame"),frame("Frame"),frame("Frame")
        local pl=frame("Frame"); pl.unitFrame={healthBar=a}; pl.UnitFrame={healthBar=b}
        assert(fhb(pl)==a)
        local bz=frame("Frame"); bz.UnitFrame={healthBar=b, HealthBarsContainer=c}; assert(fhb(bz)==b)
        local hc=frame("Frame"); hc.UnitFrame={HealthBarsContainer=c}; assert(fhb(hc)==c)
        local uf=frame("Frame"); uf.unitFrame=d; assert(fhb(uf)==d)
        local bare=frame("Frame"); assert(fhb(bare)==bare)
    end
    -- Every mounted number has its own marker with the deterministic code.
    for k=1,12 do
        local colors=addonNs.markerColors(k); local want=expectedMarker(k)
        for i=1,5 do assert(sameColor(colors[i],want[i])) end
    end
    local seen=0
    for u=1,40 do
        local p=platesByUnit["nameplate"..u]
        local b=p and badgeOn(p)
        if b then
            seen=seen+1
            checkBadge(b, p); checkMarker(markerOn(p), tonumber(b.label.text), p)
            assert(markerOn(p).level < b.level, "badge above marker")
        end
    end
    assert(seen==12, seen)
    -- Blizzard plate: badge left of UnitFrame.healthBar, marker on its centre, above the bar.
    for u=31,38 do units["nameplate"..u]=nil end
    units.nameplate14=nil; units.nameplate23=nil; units.nameplate30=nil; units.nameplate6=nil; units.nameplate2=nil
    now=now+2; hooks.OnUpdate(nil,.26)
    local bp=plate(40); local blizzBar=frame("Frame"); blizzBar.level=44
    bp.UnitFrame={healthBar=blizzBar}
    units.nameplate7={exists=true, hostile=true}; platesByUnit.nameplate7=bp
    event("NAME_PLATE_UNIT_ADDED", "nameplate7")
    local bb=badgeOn(bp); assert(bb and bb.label.text=="1", bb and bb.label.text)
    checkBadge(bb, blizzBar); checkMarker(markerOn(bp), 1, blizzBar)
    assert(markerOn(bp).parent==blizzBar and bb.parent==bp, "marker lives on the bar, badge on the plate")
    assert(bb.level==44+20 and markerOn(bp).level==44+10 and bb.mouse==false)
    -- Default / unset host strata is below the minimap; both overlays rise to HIGH, not to DIALOG.
    assert(bb.strata=="HIGH" and markerOn(bp).strata=="HIGH")
    -- Plater creates plate.unitFrame.healthBar after NAME_PLATE_UNIT_ADDED: start on the plate,
    -- then follow the bar on the next scan tick.
    local pp=plate(50)
    units.nameplate8={exists=true, hostile=true}; platesByUnit.nameplate8=pp
    event("NAME_PLATE_UNIT_ADDED", "nameplate8")
    local pb=badgeOn(pp); assert(pb and pb.label.text=="2")
    checkBadge(pb, pp); checkMarker(markerOn(pp), 2, pp)
    local platerBar=frame("Frame"); platerBar.level=60; platerBar.strata="HIGH"
    pp.unitFrame={healthBar=platerBar}; pp.UnitFrame={healthBar=frame("Frame")}
    hooks.OnUpdate(nil,.26)
    assert(badgeOn(pp)==pb); checkBadge(pb, platerBar); checkMarker(markerOn(pp), 2, platerBar)
    assert(pb.level==80 and markerOn(pp).level==70)
    -- Plater's bar sits in another strata than the plate: badge and marker follow the bar, never under it.
    assert(markerOn(pp).parent==platerBar and markerOn(pp).strata=="HIGH" and pb.parent==pp)
    assert(pb.strata=="HIGH", "badge follows the raised Plater bar, not the raw plate")
    -- Removing the plate hides its marker with the badge.
    event("NAME_PLATE_UNIT_REMOVED", "nameplate8")
    assert(not badgeOn(pp) and not markerOn(pp))
    -- The current target's plate without a number (a friendly NPC here) carries marker 13 on its bar.
    local fp=plate(60); local friendBar=frame("Frame"); friendBar.level=58; fp.UnitFrame={healthBar=friendBar}
    units.nameplate20={exists=true, hostile=false, reaction=5, friend=true}; platesByUnit.nameplate20=fp
    event("NAME_PLATE_UNIT_ADDED","nameplate20")
    assert(not badgeOn(fp) and not markerOn(fp), "friendly plates get no number")
    target="nameplate20"; event("PLAYER_TARGET_CHANGED"); step()
    checkMarker(markerOn(fp), 13, friendBar)
    assert(markerOn(fp).parent==friendBar and markerOn(fp).level==60+10)
    local wire13=enemyWords(); assert(wire13.flags>=2)
    for k=1,12 do assert(math.floor(wire13[k].bits/2)%2==0, "no numbered target") end
    -- A numbered target needs no second marker: its number is relayed as the target.
    target="nameplate7"; event("PLAYER_TARGET_CHANGED"); step()
    assert(not markerOn(fp) and markersOn(bp)==1)
    wire13=enemyWords(); assert(math.floor(wire13[1].bits/2)%2==1)
    -- Back on the NPC, then its plate goes away: the marker goes at once, the client still answers for it.
    target="nameplate20"; event("PLAYER_TARGET_CHANGED"); step(); assert(markerOn(fp))
    event("NAME_PLATE_UNIT_REMOVED","nameplate20"); assert(not markerOn(fp))
    units.nameplate20=nil; platesByUnit.nameplate20=nil; hooks.OnUpdate(nil,.26); assert(not markerOn(fp))
    -- Targeting yourself never marks the personal resource plate; no target, no marker.
    local self=plate(70); platesByUnit.player=self
    target="player"; event("PLAYER_TARGET_CHANGED"); step(); assert(not markerOn(self))
    target=nil; event("PLAYER_TARGET_CHANGED"); step()
    for _,fr in ipairs(frames) do if fr.cells and fr.shown then assert(fr.parent~=fp and fr.parent~=self) end end
    now=now+2
    -- A BACKGROUND plate (WorldFrame nameplate) is covered by a MEDIUM minimap; Plater raises its
    -- own bar, so the badge and click marker must rise to HIGH on their own. Levels stay on the
    -- host because a lower-strata minimap cannot cover them. Mouse stays disabled.
    local lp=plate(20); lp.strata="BACKGROUND"
    local lowBar=frame("Frame"); lowBar.level=22; lowBar.strata="BACKGROUND"
    lp.UnitFrame={healthBar=lowBar}
    MinimapCluster=frame("Frame"); MinimapCluster.strata="MEDIUM"; MinimapCluster.level=80
    Minimap=frame("Frame"); Minimap.strata="MEDIUM"; Minimap.level=81
    units.nameplate9={exists=true, hostile=true}; platesByUnit.nameplate9=lp
    event("NAME_PLATE_UNIT_ADDED", "nameplate9")
    local lb=badgeOn(lp); assert(lb)
    local kLow=tonumber(lb.label.text); assert(kLow)
    checkBadge(lb, lowBar); checkMarker(markerOn(lp), kLow, lowBar)
    assert(lb.strata=="HIGH" and markerOn(lp).strata=="HIGH", "overlays clear the MEDIUM minimap")
    assert(lb.level==22+20 and markerOn(lp).level==22+10, "minimap level ignored in a lower strata")
    assert(lb.mouse==false and markerOn(lp).mouse==false and lb.click==false and markerOn(lp).click==false)
    -- A HIGH minimap shares the overlay strata: refresh on the next scan so both sit above it,
    -- including at the minimap edge where pixel sampling would otherwise hit the cluster.
    MinimapCluster.strata="HIGH"; MinimapCluster.level=100
    Minimap.strata="HIGH"; Minimap.level=90
    hooks.OnUpdate(nil,.26)
    assert(markerOn(lp).strata=="HIGH" and lb.strata=="HIGH")
    assert(markerOn(lp).level==100+10 and lb.level==100+20, "same-strata minimap is stacked under the overlays")
    -- Host already in DIALOG: follow it so the marker is not drawn under the bar. We never pick
    -- DIALOG or TOOLTIP on our own (the BACKGROUND plate above stayed at HIGH).
    local dp=plate(30); dp.strata="BACKGROUND"
    local dialogBar=frame("Frame"); dialogBar.level=40; dialogBar.strata="DIALOG"
    dp.unitFrame={healthBar=dialogBar}
    units.nameplate10={exists=true, hostile=true}; platesByUnit.nameplate10=dp
    event("NAME_PLATE_UNIT_ADDED", "nameplate10")
    local db=badgeOn(dp); assert(db)
    local kDialog=tonumber(db.label.text); assert(kDialog and kDialog~=kLow)
    checkBadge(db, dialogBar); checkMarker(markerOn(dp), kDialog, dialogBar)
    assert(db.strata=="DIALOG" and markerOn(dp).strata=="DIALOG", "overlays follow a higher host")
    assert(db.level==40+20 and markerOn(dp).level==40+10, "DIALOG is above the HIGH minimap, host level wins")
    -- Friendly target marker 13 uses the same raise, including above a HIGH minimap.
    local fp2=plate(12); fp2.strata="BACKGROUND"
    local friendLow=frame("Frame"); friendLow.level=8; friendLow.strata="BACKGROUND"
    fp2.UnitFrame={healthBar=friendLow}
    units.nameplate21={exists=true, hostile=false, reaction=5, friend=true}; platesByUnit.nameplate21=fp2
    event("NAME_PLATE_UNIT_ADDED","nameplate21")
    target="nameplate21"; event("PLAYER_TARGET_CHANGED"); step()
    checkMarker(markerOn(fp2), 13, friendLow)
    assert(markerOn(fp2).strata=="HIGH" and markerOn(fp2).level==100+10)
    MinimapCluster, Minimap = nil, nil
    print("Nameplate overlay strata passed: HIGH above the minimap, follow a higher Plater/DIALOG host, click marker included, no mouse.")
    print("Target nameplate marker passed for unnumbered (friendly) targets, numbered targets, plate removal, self-target and no target.")
    print("Enemy badge and marker passed for left-of-bar anchoring on Blizzard and lazily created Plater bars, deterministic 1..12 marker codes and mouse-transparent frames.")
    print("Enemy nameplate relay passed for the relayed target-nearest-enemy key, sticky compact numbers across high and neutral tokens, target highlight, removal, reuse delay and wire encoding.")
    return
end
if enemyFull then
    -- A full eight-bar + stance layout still binds every action on a distinct key, and with no
    -- Tab binding of its own the cycle key gets an override binding on a spare chord first.
    step()
    local used, cycle, actions = {}, nil, 0
    for key,cmd in pairs(aliases) do
        assert(not used[key]); used[key]=true
        if cmd=="TARGETNEARESTENEMY" then cycle=key
        elseif not cmd:match("^CLICK ") then actions=actions+1 end
    end
    assert(cycle, "cycle key bound")
    local s=L.enemyStart
    assert(cell(s)==0xE4A and cell(s+1)==5 and math.floor((cell(s+2)%2048)/4)>0)
    -- Stances beyond the two known forms report no key by design.
    for index=1,98 do assert(cell(23+(index-1)*7+1)>0, index) end
    print("Full layout binds all 106 actions plus the target-nearest-enemy key without collisions.")
    return
end
if barsMode then
    -- Slot 1 starts an 8 s cooldown in combat, slot 2 is ready, slot 3 still has a charge.
    perSlot[2]={start=0, duration=0}; perSlot[3]={start=1000, duration=12, charges=1}
    stanceStart, stanceDuration = 1000, 10
    combat, guarded, cdStart, cooldown = true, true, 1000, 8
    now=1002; event("SPELL_UPDATE_COOLDOWN"); step()
    assert(barsValid())
    assert(barMode(0)==1 and barMode(1)==1 and barMode(2)==1 and barMode(3)==1)
    assert(near(fill(0), .75) and fill(1)==0 and near(fill(3), .8))
    assert(cells[28]==0 and cells[29]==0)
    local file=arg[1] and assert(io.open(arg[1],"w"))
    local function frameLine(fills)
        dump(file); file:write("\n"); file:write(table.concat(fills, ",")); file:write("\n")
    end
    if file then frameLine({math.floor(fill(0)*4095+.5), 0, math.floor(fill(2)*4095+.5), math.floor(fill(3)*4095+.5)}) end
    -- Without StatusBar timers secret cooldowns fall back to the Cooldown swipe dial.
    noTimer=true; now=1004; event("SPELL_UPDATE_COOLDOWN"); step()
    assert(barsValid() and barMode(0)==3 and near(dialFill(0), .5) and barMode(3)==3 and near(dialFill(3), .6))
    if file then frameLine({math.floor(dialFill(0)*4095+.5), 0, math.floor(dialFill(2)*4095+.5), math.floor(dialFill(3)*4095+.5)}) end
    -- Readable numbers drive the strip directly and are flagged as authoritative.
    combat, guarded = false, false; event("PLAYER_REGEN_ENABLED"); step()
    assert(barsValid() and barMode(0)==2+8 and near(fill(0), .5) and barMode(2)==2+4+8)
    if file then file:close() end
    print("Cooldown bar relay passed for timer strips, swipe dials, readable fallback and charge suppression.")
    return
end
step(); assert(events.ACTIONBAR_PAGE_CHANGED and events.UPDATE_BINDINGS)
if stanceMode then
    assert(events.UPDATE_SHAPESHIFT_FORM and events.UPDATE_SHAPESHIFT_FORMS)
    assert(aliases["CTRL-SHIFT-B"]=="SHAPESHIFTBUTTON1")
    assert(cells[24]==97+4*128 and cells[25]>0 and cells[28]==20)
    assert(cells[31]==98 and cells[32]>0 and cells[35]==0)
    assert(cells[38]==106 and cells[39]==0)
    assert(barsValid() and barMode(0)==1+8 and near(fill(0), 2/3))
    clicks.WFP_ActionPreviewButton97(); assert(visible and shownStance==1 and not shownSlot)
    clicks.WFP_ActionPreviewButton0(); assert(not visible)
    if arg[1] then local file=assert(io.open(arg[1],'w')); dump(file, 23+7*#selected+2); file:close() end
    -- In combat the stance cooldown is secret: the strip keeps counting, numbers do not lie.
    combat, guarded = true, true; stanceStart, stanceDuration = 1000, 6
    now=1003; event("UPDATE_SHAPESHIFT_COOLDOWN"); step()
    assert(cells[28]==0 and barMode(0)==1 and near(fill(0), .5))
    combat, guarded = false, false; now=1000; stanceStart, stanceDuration = 999, 3
    forms=0; event("UPDATE_SHAPESHIFT_FORMS"); step()
    assert(cells[24]==97 and cells[25]==0 and barMode(0)==0)
    print("Stance relay checks passed for active state, cooldown, combat strip, empty slots, native tooltip and both info formats.")
    return
end
for _,slot in ipairs({1,61,49,25,37,145,157,169,180}) do assert(touched[slot],slot) end
assert(aliases['CTRL-SHIFT-B']=='MULTIACTIONBAR1BUTTON1' and not aliases['CTRL-SHIFT-A'])
assert(cells[31]==13+3*128)
assert(cells[22]==128+#selected and cells[23]>0 and cells[30]>0)
assert(aliases["CTRL-SHIFT-K"]=="CLICK WFP_ActionPreviewButton1:LeftButton")
clicks.WFP_ActionPreviewButton1(); assert(visible and shownSlot==1)
clicks.WFP_ActionPreviewButton0(); assert(not visible)
assert(cells[24]==1 and cells[25]==27 and cells[28]==200 and cells[29]==4095)
assert(barsValid() and barMode(0)==1+8 and near(fill(0), 1))
if arg and arg[1] then local file=assert(io.open(arg[1],'w')); dump(file, 23+7*#selected+2); file:close() end
-- Combat: numbers turn secret. The strip keeps the true progress and the stale cache is not sent.
combat=true; guarded=true; now=1003; event('UPDATE_BINDINGS'); step()
assert(cells[28]==0 and barMode(0)==1 and near(fill(0), .85))
-- A cooldown (or GCD) started in combat appears at once and keeps decaying.
cdStart, cooldown = 1003, 8; event('ACTIONBAR_UPDATE_COOLDOWN'); step()
assert(cells[28]==0 and near(fill(0), 1))
now=1007; step(); assert(near(fill(0), .5))
-- A reset in combat empties the strip instead of counting down cached data.
cooldown=0; event('SPELL_UPDATE_COOLDOWN'); step(); assert(cells[28]==0 and fill(0)==0)
-- Clients without secret-capable widgets keep the old out-of-combat cache.
noTimer, brokenCooldown = true, true; cdStart, cooldown, now = 1000, 20, 1003
combat=false; guarded=false; event('PLAYER_REGEN_ENABLED'); step(); assert(cells[28]==170)
combat=true; guarded=true; event("UPDATE_BINDINGS"); step(); assert(cells[28]==170 and barMode(0)==0)
ActionButton1.action=73; touched={}; event('UPDATE_BONUS_ACTIONBAR'); step(); assert(touched[73] and not touched[1]); assert(cells[28]==0)
clicks.WFP_ActionPreviewButton1(); assert(visible and shownSlot==73)
clicks.WFP_ActionPreviewButton0(); assert(not visible)
noTimer, brokenCooldown = false, false
combat=false; guarded=false; event('PLAYER_REGEN_ENABLED'); step(); assert(cells[28]==170)
charges=1; step(); assert(cells[28]==0 and cells[29]==0)
assert(barMode(0)==1+4+8)
charges=0; rate=2; step(); assert(cells[28]==70)
assert(cvars.GamePadOverlapMouseMs=="2000", "layouts without plate clicks leave the gamepad setting alone")
print('Relay checks passed for all eight bars, paging, keys, combat strips, in-combat starts and resets, charges and rate.')
