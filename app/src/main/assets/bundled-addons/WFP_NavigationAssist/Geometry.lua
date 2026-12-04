-- Pure geometry; no WoW dependencies. North = x, west = y.
local G = {}
function G.number(v)
    if type(issecretvalue) == "function" and issecretvalue(v) then return false end
    return type(v) == "number" and v == v and v ~= math.huge and v ~= -math.huge
end
function G.wrap(a)
    return (a + math.pi) % (2 * math.pi) - math.pi
end
local function atan2(y, x)
    if math.atan2 then return math.atan2(y, x) end
    if x > 0 then return math.atan(y / x) end
    if x < 0 then return math.atan(y / x) + (y >= 0 and math.pi or -math.pi) end
    if y > 0 then return math.pi / 2 end
    if y < 0 then return -math.pi / 2 end
    return 0
end
function G.distance(x, y, p, level)
    if type(p) ~= "table" or not G.number(p.level) or p.level ~= level
        or not G.number(x) or not G.number(y)
        or not G.number(p.worldX) or not G.number(p.worldY) then return nil end
    local dx, dy = p.worldX - x, p.worldY - y
    local d = math.sqrt(dx * dx + dy * dy)
    if not G.number(d) then return nil end
    return d
end
function G.heading(x, y, facing, p, level)
    if not G.number(facing) then return nil end
    local d = G.distance(x, y, p, level)
    if not d or d < 0.01 then return nil end
    return G.wrap(atan2(p.worldY - y, p.worldX - x) - facing), d
end
function G.nextPoint(g, x, y, level)
    if type(g) ~= "table" then return nil end
    local d = G.distance(x, y, g.point, level)
    if not d then return nil end
    if d >= 2 then return g.point end
    if type(g.waypoints) ~= "table" or not G.number(g.index)
        or g.index < 1 or g.index % 1 ~= 0 then return nil end
    for i = g.index + 1, math.min(#g.waypoints, 200) do
        local p = g.waypoints[i]
        local pd = G.distance(x, y, p, level)
        if not pd then return nil end -- Never look past another layer.
        if pd >= 2 then return p end
    end
    return nil
end
function G.validJourney(active, state, journey)
    if active ~= true then return false, "无活动路线" end
    if type(state) ~= "table" or state.busy or state.pending or state.settling or state.blocked then
        return false, "路线尚未就绪或已阻塞"
    end
    if type(journey) ~= "table" or journey.settling or type(journey.legs) ~= "table"
        or type(journey.legs[1]) ~= "table" or journey.legs[1].mode ~= "walk" then
        return false, "不是步行导航段"
    end
    return true, journey.legs[1]
end
function G.response(before, after, command)
    if not G.number(before) or not G.number(after) or not G.number(command)
        or math.abs(command) < 0.01 then return nil end
    local delta = math.deg(G.wrap(after - before))
    local ratio = delta / command
    if math.abs(ratio) < 0.45 or math.abs(ratio) > 1.55 then return nil end
    return ratio > 0 and 1 or -1, delta
end
-- Nil fields are "not checked yet". false means that check failed.
function G.startBlock(c)
    if type(c) ~= "table" then return "路线不可用" end
    if c.combat then return "战斗中" end
    if c.dead then return "死亡或灵魂状态" end
    if c.falling or c.swimming or c.flying or c.taxi then return "非地面步行状态" end
    if c.apiWhy then return c.apiWhy end
    if c.journeyWhy then return c.journeyWhy end
    if c.position == false then return "位置/方向不可读" end
    if c.map == false then return "地图不可读" end
    if c.speed == false then return "速度不可读" end
    if c.goal ~= nil and c.goal <= 7 then return "接近步行段终点，请手动停止" end
    if c.off ~= nil and c.off > 12 then return "偏离道路，请手动调整" end
    if c.point == false then return "无可用同层级前方路点" end
    if c.heading == false then return "路点不可用" end
    return nil
end
function G.followBlock(c)
    local why = G.startBlock(c)
    if why then return why end
    if c.gamepad == false then return "需要开启原生手柄支持" end
    return nil
end
-- "stop" releases autorun. nil means do not press autorun. "start" toggles it on.
function G.autorunAction(following, block)
    if following then return "stop" end
    if block then return nil end
    return "start"
end
function G.contextChanged(current, remembered)
    if type(current) ~= "table" or type(remembered) ~= "table" then return false end
    return current.level ~= remembered.level or current.cont ~= remembered.cont
        or current.map ~= remembered.map or current.mode ~= remembered.mode
end
function G.externalTurn(previous, facing, limitDeg)
    if not G.number(previous) or not G.number(facing) then return false end
    return math.abs(math.deg(G.wrap(facing - previous))) > (limitDeg or 8)
end
function G.stalled(movedSquared, now, lastProgress, limit)
    if not G.number(movedSquared) or not G.number(now) or not G.number(lastProgress) then return false end
    if movedSquared >= 4 then return false end
    return now - lastProgress > (limit or 2)
end
function G.followHalt(c)
    local why = G.followBlock(c)
    if why then return why end
    if c.mouselook then return "检测到鼠标视角接管" end
    if c.contextChanged then return "地图或手柄设置变化" end
    if c.speedValue ~= nil and c.speedValue < 1 and not c.inGrace then return "停止移动" end
    if c.externalTurn then return "检测到外部方向变化，请手动接管" end
    if c.stalled then return "移动进度不足" end
    return nil
end
function G.steerCommand(sign, errorDeg)
    if not G.number(errorDeg) or math.abs(errorDeg) <= 5 then return nil end
    local s = sign == -1 and -1 or 1
    return s * math.max(-15, math.min(15, errorDeg))
end
function G.acceptSign(known, observed)
    if observed ~= 1 and observed ~= -1 then return nil, "角色朝向未跟随镜头" end
    if known ~= 1 and known ~= -1 then return observed end
    if known ~= observed then return nil, "角色朝向响应与镜头命令不匹配" end
    return known
end
WFP_NavGeometry = G
return G
