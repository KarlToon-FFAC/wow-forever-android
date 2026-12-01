-- Run with Lua 5.1+ from the project root. Drive the real addon with WoW API fixtures.
local hooks, cells, events, aliases = {}, {}, {}, {}
local busy = { ["CTRL-SHIFT-A"]="OPENALLBAGS", ["1"]="ACTIONBUTTON1" }
local combat, now, cooldown, rate, charges, icon, guarded = false, 1000, 20, 1, 0, 135826, false
local secret = {}; function issecretvalue(v) return v == secret end
local function noop() end
local clicks, shownSlot, shownStance, visible = {}, nil, nil, false
local function frame(kind, name)
    local f = setmetatable({}, {__index=function() return noop end})
    function f:SetScript(k,fn)
        if kind=="Button" then clicks[name]=fn else hooks[k]=fn end
    end
    if kind=="GameTooltip" then
        function f:SetAction(slot) shownSlot=slot end
        function f:SetShapeshift(index) shownStance=index end
        function f:Show() visible=true end
        function f:Hide() visible=false end
    end
    function f:RegisterEvent(k) events[k]=true end
    function f:CreateTexture()
        local idx = #cells+1; cells[idx]=0
        return setmetatable({SetColorTexture=function(_,r,g,b) cells[idx]=math.floor(r*15+.5)*256+math.floor(g*15+.5)*16+math.floor(b*15+.5) end}, {__index=function() return noop end})
    end
    return f
end
CreateFrame=frame; UIParent=frame(); ActionButton1={action=1}
function GetPhysicalScreenSize() return 1152,1152 end
function InCombatLockdown() return combat end
function GetTime() return now end
function ClearOverrideBindings() assert(not combat); aliases={} end
function SetOverrideBinding(_,_,key,cmd) assert(not combat and not busy[key]); aliases[key]=cmd end
function SetOverrideBindingClick(owner,priority,key,name,button)
    SetOverrideBinding(owner,priority,key,"CLICK "..name..":"..button)
end
function GetBindingAction(key, overrides) return (overrides and aliases[key]) or busy[key] or "" end
function GetBindingKey(cmd) if cmd=="ACTIONBUTTON1" then return "1" end end
local touched={}
function GetActionTexture(slot) touched[slot]=true; return slot==1 and icon or icon+slot end
C_ActionBar={GetActionCooldown=function() if guarded then return {startTime=secret,duration=secret} end
    return {startTime=1000,duration=cooldown,isEnabled=true,modRate=rate} end,
    GetActionCharges=function() return {currentCharges=charges,maxCharges=2} end}
function IsActionInRange(slot) if slot==61 then return false elseif slot==1 then return secret end end
function IsUsableAction(slot) if slot==61 then return false,true end; return true,false end
local stanceMode = arg and arg[2]=="stance"
local selected = {1,13,25,37,49,61,73,85,96}
if stanceMode then selected={97,98,106} end
local surnameMode = arg and arg[2]=="surnames"
local emptyRealm = arg and arg[2]=="emptyrealm"
local characterMode = surnameMode or emptyRealm or (arg and arg[2]=="character")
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
function GetNumShapeshiftForms() return forms end
function GetShapeshiftFormInfo(i)
    if i==1 then return 135893,true,true,465 end
    return 135890,"Aura",false,true,7294
end
function GetShapeshiftFormCooldown(i) return 999,i==1 and 3 or 0,1,1 end
assert(loadfile('app/src/main/assets/actionbar/ActionBars.lua'))('WFP_ActionBars',{slots=selected})
local function step() hooks.OnUpdate(nil,.11) end
local function event(name) hooks.OnEvent(nil,name) end
if surnameMode then
    local function login(expected)
        event("PLAYER_ENTERING_WORLD")
        hooks.OnUpdate(nil,1)
        assert(cells[26]==0xBA8 and cells[27]==#expected and cells[28]==0, expected)
        for i=1,#expected do assert(cells[29+i]==expected:byte(i), expected) end
    end
    local file=assert(io.open(arg[1],"w"))
    login("鬼头 圣盾")
    file:write(table.concat(cells,","),"\n")
    event("PLAYER_LEAVING_WORLD")
    liveId="Player-123-0000ABCE"; secondPart="圣光"
    login("鬼头 圣光")
    file:write(table.concat(cells,","),"\n")
    event("PLAYER_LEAVING_WORLD"); GetUnitName=nil
    login("鬼头 圣光")
    event("PLAYER_LEAVING_WORLD"); GetUnitName=function() return firstPart end
    login("鬼头 圣光")
    event("PLAYER_LEAVING_WORLD")
    firstPart,secondPart="十方清风明月长安城","晨星暮雪山河万里春"
    login(firstPart.." "..secondPart)
    file:write(table.concat(cells,","),"\n"); file:close()
    print("Full-name relay passed for shared first names, tuple fallback and UTF-8 over 48 bytes.")
    return
end
if characterMode then
    event("PLAYER_ENTERING_WORLD")
    hooks.OnUpdate(nil,1)
    assert(cells[22]==128 and cells[23]==0 and next(aliases)==nil)
    assert(cells[26]==0xBA8 and cells[27]==#liveName and cells[28]==#liveRealm and cells[29]==#liveId)
    if arg[1] then local file=assert(io.open(arg[1],"w")); file:write(table.concat(cells,",")); file:close() end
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
step(); assert(events.ACTIONBAR_PAGE_CHANGED and events.UPDATE_BINDINGS)
if stanceMode then
    assert(events.UPDATE_SHAPESHIFT_FORM and events.UPDATE_SHAPESHIFT_FORMS)
    assert(aliases["CTRL-SHIFT-B"]=="SHAPESHIFTBUTTON1")
    assert(cells[24]==97+4*128 and cells[25]>0 and cells[28]==20)
    assert(cells[31]==98 and cells[32]>0 and cells[35]==0)
    assert(cells[38]==106 and cells[39]==0)
    clicks.WFP_ActionPreviewButton97(); assert(visible and shownStance==1 and not shownSlot)
    clicks.WFP_ActionPreviewButton0(); assert(not visible)
    if arg[1] then local file=assert(io.open(arg[1],'w')); file:write(table.concat(cells,',')); file:close() end
    forms=0; event("UPDATE_SHAPESHIFT_FORMS"); step()
    assert(cells[24]==97 and cells[25]==0)
    print("Stance relay checks passed for active state, cooldown, empty slots, native tooltip and both info formats.")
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
if arg and arg[1] then local file=assert(io.open(arg[1],'w')); file:write(table.concat(cells,',')); file:close() end
combat=true; guarded=true; now=1003; event('UPDATE_BINDINGS'); step(); assert(cells[28]==170)
ActionButton1.action=73; touched={}; event('UPDATE_BONUS_ACTIONBAR'); step(); assert(touched[73] and not touched[1]); assert(cells[28]==0)
clicks.WFP_ActionPreviewButton1(); assert(visible and shownSlot==73)
clicks.WFP_ActionPreviewButton0(); assert(not visible)
combat=false; guarded=false; event('PLAYER_REGEN_ENABLED'); step(); assert(cells[28]==170)
charges=1; step(); assert(cells[28]==0 and cells[29]==0)
charges=0; rate=2; step(); assert(cells[28]==70)
print('Relay checks passed for all eight bars, paging, existing and occupied keys, combat restrictions, charges and rate.')
