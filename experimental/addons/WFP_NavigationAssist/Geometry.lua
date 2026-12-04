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
WFP_NavGeometry = G
return G
