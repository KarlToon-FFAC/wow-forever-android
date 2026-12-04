-- Experimental, not installed by the launcher. No protected movement calls.
local G = WFP_NavGeometry
local period = 0.25
local state, qualified, pending = "OFF", nil, nil
local elapsed, lastLevel, lastContinent, lastMap, lastMode = 0, nil, nil, nil, nil
local lastX, lastY, lastProgress, previousFacing = nil, nil, nil, nil
local hud = CreateFrame("Frame", "WFP_NavigationAssistHUD", UIParent, "BackdropTemplate")
hud:SetSize(270, 110)
hud:SetPoint("TOP", UIParent, "TOP", 0, -120)
hud:SetFrameStrata("HIGH")
hud:SetBackdrop({bgFile="Interface\\Buttons\\WHITE8X8"})
hud:SetBackdropColor(0.06, 0.08, 0.11, 0.88)
local label = hud:CreateFontString(nil,"OVERLAY","GameFontNormalLarge")
label:SetPoint("TOPLEFT", 12, -10)
label:SetPoint("TOPRIGHT", -12, -10)
label:SetJustifyH("LEFT")
local detail = hud:CreateFontString(nil,"OVERLAY","GameFontHighlightSmall")
detail:SetPoint("TOPLEFT", label, "BOTTOMLEFT", 0, -8)
detail:SetPoint("TOPRIGHT", label, "BOTTOMRIGHT", 0, -8)
detail:SetJustifyH("LEFT")
local function show(title, text)
    label:SetText(title)
    detail:SetText(text or "")
end
local function say(text) print("|cff63c5ffWFP GPS|r " .. text) end
local function stop(reason)
    local was = state == "ACTIVE" or state == "PROBE"
    pending, qualified = nil, nil
    previousFacing, lastProgress, lastX, lastY = nil, nil, nil, nil
    state = hud:IsShown() and "ADVISORY" or "OFF"
    if was then
        say("实验停止：" .. reason .. "；请手动停止自动奔跑。")
    end
    show("GPS 导航提示", reason)
end
local function apiTable()
    local root = AzerothGPS
    if type(root) ~= "table" or not G.number(root.version) or root.version < 24 then
        return nil, "需要 AzerothGPS API >=24"
    end
    local api = root.API or root
    for _, key in ipairs({"Active","JourneyState","Journey","Guidance","PlayerWorld","Facing","PlayerLevel"}) do
        if type(api[key]) ~= "function" then return nil, "缺少 API: " .. key end
    end
    return api
end
local function getSample()
    if InCombatLockdown() or UnitAffectingCombat("player") then return nil, "战斗中" end
    if UnitIsDeadOrGhost("player") or IsFalling() or IsSwimming()
        or IsFlying() or UnitOnTaxi("player") then return nil, "非地面步行状态" end
    local api, why = apiTable()
    if not api then return nil, why end
    local ok, leg = G.validJourney(api.Active(), api.JourneyState(), api.Journey())
    if not ok then return nil, leg end
    local x, y, cont = api.PlayerWorld()
    local facing, level = api.Facing(), api.PlayerLevel()
    if not G.number(x) or not G.number(y) or not G.number(cont)
        or not G.number(level) or not G.number(facing) then return nil, "位置/方向不可读" end
    local map = C_Map.GetBestMapForUnit("player")
    if not G.number(map) then return nil, "地图不可读" end
    local speed = GetUnitSpeed("player")
    if not G.number(speed) then return nil, "速度不可读" end
    local goalDistance = G.distance(x, y, leg.to, level)
    if goalDistance and goalDistance <= 7 then return nil, "接近步行段终点，请手动停止" end
    if type(api.OffRoute) == "function" then
        local off = api.OffRoute()
        if type(off) == "table" and G.number(off.yards) and off.yards > 12 then
            return nil, "偏离道路，请手动调整"
        end
    end
    local point = G.nextPoint(api.Guidance(), x, y, level)
    if not point then return nil, "无可用同层级前方路点" end
    local err, distance = G.heading(x, y, facing, point, level)
    if not err then return nil, "路点不可用" end
    return {x=x,y=y,cont=cont,map=map,level=level,mode=GetCVar("GamePadTurnWithCamera"),
            facing=facing,speed=speed,error=math.deg(err),distance=distance}
end
local function sample()
    local ok, s, why = pcall(getSample)
    if not ok then return nil, "API 调用受限或异常" end
    return s, why
end
local function flip(angle)
    if type(FlipCameraYaw) ~= "function" then return false end
    return pcall(FlipCameraYaw, angle)
end
local function contextMatches(s)
    return s.level == lastLevel and s.cont == lastContinent and s.map == lastMap
        and s.mode == lastMode
end
local function remember(s)
    lastLevel, lastContinent, lastMap, lastMode = s.level, s.cont, s.map, s.mode
end
local function beginProbe()
    stop("重新诊断")
    local s, why = sample()
    if not s or s.speed < 1 then say(why or "请先手动开启奔跑"); return end
    if not C_GamePad or not C_GamePad.IsEnabled or not C_GamePad.IsEnabled() then
        say("需要开启原生手柄支持"); return
    end
    remember(s)
    state = "PROBE"
    pending = {before=s.facing, command=15, at=GetTime(), probe=true}
    if not flip(15) then stop("镜头 API 调用失败") end
    say("诊断中：请保持右摇杆不动；仍需自行控制奔跑。")
end
local function arm()
    local s, why = sample()
    if not qualified or not s or not contextMatches(s) or s.speed < 1 then
        say(why or "需要先完成本次会话的镜头耦合诊断并手动开始奔跑"); return
    end
    state = "ACTIVE"
    pending = nil
    previousFacing = s.facing
    lastX,lastY,lastProgress = s.x,s.y,GetTime()
    say("实验已开启；再次点击实验或 /wfpnav stop 解除，奔跑由你停止。")
end
local function update()
    local s, why = sample()
    if not s then
        if state == "ACTIVE" or state == "PROBE" or qualified then stop(why)
        else show("GPS 导航提示", why) end
        return
    end
    local direction = s.error > 3 and "左转" or s.error < -3 and "右转" or "直行"
    show(state == "ACTIVE" and "GPS 镜头实验（停止可用）" or "GPS 导航提示",
        string.format("%s %.0f° | 路点 %.0f码\n朝向 %.0f° | %s",
            direction, math.abs(s.error), s.distance, math.deg(s.facing),
            qualified and "已诊断" or "未诊断"))
    if state ~= "ACTIVE" and state ~= "PROBE" then return end
    if not contextMatches(s) or s.speed < 1 then stop("地图、手柄设置变化或停止移动"); return end
    if not C_GamePad or not C_GamePad.IsEnabled or not C_GamePad.IsEnabled() then stop("手柄关闭"); return end
    if type(IsMouselooking) == "function" and IsMouselooking() then stop("检测到鼠标视角接管"); return end
    local now = GetTime()
    if pending then
        if now - pending.at < 0.6 then return end
        local sign = G.response(pending.before, s.facing, pending.command)
        if not sign or (not pending.probe and sign ~= qualified) then
            stop("角色朝向响应与镜头命令不匹配"); return
        end
        local probe = pending.probe
        pending = nil
        previousFacing = s.facing
        if probe then
            qualified = sign
            state = "ADVISORY"
            say("单次耦合诊断通过，符号 " .. sign .. "；仍未开启实验。")
        end
        return
    end
    if state ~= "ACTIVE" then return end
    if previousFacing and math.abs(math.deg(G.wrap(s.facing-previousFacing))) > 8 then
        stop("检测到外部方向变化，请手动接管"); return
    end
    previousFacing = s.facing
    local dx,dy = s.x-lastX,s.y-lastY
    if dx*dx+dy*dy >= 4 then lastX,lastY,lastProgress=s.x,s.y,now
    elseif now-lastProgress > 2 then stop("移动进度不足"); return end
    if math.abs(s.error) > 55 then stop("转弯过大，请手动调整"); return end
    if math.abs(s.error) <= 5 then return end
    local cmd = qualified * math.max(-15, math.min(15, s.error))
    pending = {before=s.facing, command=cmd, at=now}
    if not flip(cmd) then stop("镜头 API 调用失败") end
end
local function button(text, x, fn)
    local b=CreateFrame("Button",nil,hud,"UIPanelButtonTemplate")
    b:SetSize(80,23); b:SetPoint("BOTTOMLEFT",x,6)
    b:SetText(text); b:SetScript("OnClick",fn)
end
button("诊断",8,beginProbe)
button("实验",95,function() if state=="ACTIVE" then stop("手动解除") else arm() end end)
button("停止",182,function() stop("手动解除") end)
hud:SetScript("OnUpdate",function(_,dt)
    elapsed=elapsed+dt
    if elapsed<period then return end
    elapsed=0
    local ok=pcall(update)
    if not ok then stop("更新异常") end
end)
hud:SetScript("OnHide",function() stop("HUD 已隐藏"); state="OFF" end)
hud:RegisterEvent("PLAYER_REGEN_DISABLED")
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:RegisterEvent("PLAYER_DEAD")
hud:SetScript("OnEvent",function(_,event)
    if state=="ACTIVE" or state=="PROBE" or qualified then stop(event) end
end)
SLASH_WFPNAV1="/wfpnav"
SlashCmdList.WFPNAV=function(msg)
    msg=(msg or ""):lower():match("^%s*(.-)%s*$")
    if msg=="stop" then stop("手动解除")
    elseif msg=="off" then stop("手动关闭"); hud:Hide()
    elseif msg=="probe" then hud:Show(); beginProbe()
    elseif msg=="arm" then hud:Show(); arm()
    elseif msg=="on" or msg=="" then
        if not hud:IsShown() then state="ADVISORY"; hud:Show() end
    else say("/wfpnav on | off | probe | arm | stop") end
end
hud:Hide()
