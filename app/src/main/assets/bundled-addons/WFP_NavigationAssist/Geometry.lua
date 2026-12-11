-- Pure geometry and start/stop decisions; no WoW dependencies. North = x, west = y.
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
function G.turnAngleDeg(a, b, c)
    if type(a) ~= "table" or type(b) ~= "table" or type(c) ~= "table"
        or not G.number(a.worldX) or not G.number(a.worldY)
        or not G.number(b.worldX) or not G.number(b.worldY)
        or not G.number(c.worldX) or not G.number(c.worldY) then return 0 end
    local ux, uy = b.worldX - a.worldX, b.worldY - a.worldY
    local vx, vy = c.worldX - b.worldX, c.worldY - b.worldY
    if (ux * ux + uy * uy) < 2.5e-3 or (vx * vx + vy * vy) < 2.5e-3 then return 0 end
    return math.abs(math.deg(G.wrap(atan2(vy, vx) - atan2(uy, ux))))
end
function G.predictedTurnRemaining(errDeg, turnDir, holdSec, nomRateDeg, latencySec)
    if not G.number(errDeg) or not G.number(turnDir) or turnDir == 0 then return 0, 0 end
    local rate = (G.number(nomRateDeg) and nomRateDeg > 0) and nomRateDeg or 180
    local lat = (G.number(latencySec) and latencySec >= 0) and latencySec or 0.085
    local dur = (G.number(holdSec) and holdSec > 0) and holdSec or 0
    local inflight = rate * math.min(dur, lat)
    return (errDeg * turnDir) - inflight, inflight
end
local function sameLevelSpan(wps, x, y, level, indexHint)
    if type(wps) ~= "table" or #wps < 2 then return nil, nil end
    local startIdx = nil
    if G.distance(x, y, wps[1], level) then
        startIdx = 1
    elseif G.number(indexHint) and indexHint >= 1 and indexHint % 1 == 0
        and G.distance(x, y, wps[indexHint], level) then
        startIdx = indexHint
        if startIdx > 1 and G.distance(x, y, wps[startIdx - 1], level) then
            startIdx = startIdx - 1
        end
    end
    if not startIdx then return nil, nil end
    local limit = math.min(#wps, startIdx + 199)
    local lastIdx = startIdx
    for i = startIdx + 1, limit do
        if not G.distance(x, y, wps[i], level) then break end -- Never look past another layer.
        lastIdx = i
    end
    if lastIdx <= startIdx then return nil, nil end
    return startIdx, lastIdx
end
local function projectPolyline(wps, startIdx, lastIdx, x, y, indexHint)
    local hintIdx = (G.number(indexHint) and indexHint >= startIdx and indexHint % 1 == 0) and indexHint or startIdx
    local projLast = math.min(lastIdx - 1, hintIdx + 40)
    local bestSeg, bestDistSq, bestRawT, bestX, bestY = startIdx, math.huge, 0, wps[startIdx].worldX, wps[startIdx].worldY
    for i = startIdx, projLast do
        local a, b = wps[i], wps[i + 1]
        local abx, aby = b.worldX - a.worldX, b.worldY - a.worldY
        local ab2 = abx * abx + aby * aby
        local rawT, t = 0, 0
        if ab2 > 1e-9 then
            rawT = ((x - a.worldX) * abx + (y - a.worldY) * aby) / ab2
            t = rawT < 0 and 0 or (rawT > 1 and 1 or rawT)
        end
        local px = a.worldX + abx * t
        local py = a.worldY + aby * t
        local dx, dy = x - px, y - py
        local d2 = dx * dx + dy * dy
        if d2 <= bestDistSq + 1e-6 then
            bestSeg, bestDistSq, bestRawT, bestX, bestY = i, d2, rawT, px, py
        end
    end
    return bestSeg, bestDistSq, bestRawT, bestX, bestY
end
-- Curvature-aware & cross-track-correcting target point along the active polyline.
-- Prevents corner-cutting across inside walls by holding sharp turn vertices until within
-- speed-scaled stopping lead distance, and interpolates along long string-pulled segments
-- so lateral drift pulls back onto the centerline instead of hugging walls.
function G.steerTarget(g, x, y, level, speed, inAlign)
    if type(g) ~= "table" then return nil end
    local effSpeed = (G.number(speed) and speed > 1) and speed or 7
    local startIdx, lastIdx = sameLevelSpan(g.waypoints, x, y, level, g.index)
    if startIdx and lastIdx then
        local wps = g.waypoints
        local bestSeg, bestDistSq, bestRawT, projX, projY = projectPolyline(wps, startIdx, lastIdx, x, y, g.index)
        if bestSeg == lastIdx - 1 and bestRawT > 1 then return nil end
        local cte = math.sqrt(bestDistSq)
        local baseLook = math.max(5.0, math.min(9.5, effSpeed * 0.72))
        local lookYd = math.max(2.6, baseLook / (1 + 0.55 * cte))
        local rawPass = math.max(1.15, math.min(2.6, effSpeed * 0.15))
        local passYd = inAlign and (rawPass + 0.45) or rawPass
        local sx, sy = projX, projY
        local rem, walked = lookYd, 0
        local firstCornerDeg, firstCornerDist = 0, nil
        for k = bestSeg, lastIdx - 1 do
            local b = wps[k + 1]
            local dx, dy = b.worldX - sx, b.worldY - sy
            local segLen = math.sqrt(dx * dx + dy * dy)
            if k + 1 < lastIdx then
                local prevPt, nextPt = nil, nil
                for pIdx = k, startIdx, -1 do
                    local cand = wps[pIdx]
                    local pdx, pdy = b.worldX - cand.worldX, b.worldY - cand.worldY
                    if (pdx * pdx + pdy * pdy) >= 2.5e-3 then prevPt = cand; break end
                end
                for nIdx = k + 2, lastIdx do
                    local cand = wps[nIdx]
                    local ndx, ndy = cand.worldX - b.worldX, cand.worldY - b.worldY
                    if (ndx * ndx + ndy * ndy) >= 2.5e-3 then nextPt = cand; break end
                end
                local ang = (prevPt and nextPt) and G.turnAngleDeg(prevPt, b, nextPt) or 0
                local distToCorner = walked + segLen
                if firstCornerDeg == 0 and ang >= 20 then
                    firstCornerDeg, firstCornerDist = ang, distToCorner
                end
                if rem > segLen and not (k == bestSeg and bestRawT >= 1) then
                    local holdDist = ang >= 38 and passYd or (ang >= 20 and math.max(passYd, 1.75) or 0)
                    if holdDist > 0 and distToCorner > holdDist then
                        local cd = G.distance(x, y, b, level)
                        if cd and cd >= 0.5 then
                            return { worldX = b.worldX, worldY = b.worldY, level = level }, {
                                cte = cte, cornerDeg = ang, cornerDist = distToCorner, locked = true,
                            }
                        end
                    end
                end
            end
            if segLen > 1e-5 and rem <= segLen then
                local u = rem / segLen
                local target = { worldX = sx + dx * u, worldY = sy + dy * u, level = level }
                local td = G.distance(x, y, target, level)
                if td and td >= 0.6 then
                    return target, {
                        cte = cte, cornerDeg = firstCornerDeg, cornerDist = firstCornerDist, locked = false,
                    }
                end
            end
            rem = math.max(0, rem - segLen)
            walked = walked + segLen
            sx, sy = b.worldX, b.worldY
        end
        local lastPt = wps[lastIdx]
        local ld = G.distance(x, y, lastPt, level)
        if ld and ld >= 1.2 then
            return { worldX = lastPt.worldX, worldY = lastPt.worldY, level = level }, {
                cte = cte, cornerDeg = firstCornerDeg, cornerDist = firstCornerDist, locked = false,
            }
        end
        return nil
    end
    local fallback = G.nextPoint(g, x, y, level, math.max(5.0, math.min(9.5, effSpeed * 0.72)))
    if not fallback then return nil end
    return fallback, { cte = 0, cornerDeg = 0, cornerDist = nil, locked = false }
end
function G.nextPoint(g, x, y, level, minDist)
    if type(g) ~= "table" then return nil end
    local need = G.number(minDist) and minDist or 2
    local startIdx, lastIdx = sameLevelSpan(g.waypoints, x, y, level, g.index)
    if startIdx and lastIdx then
        -- Project player onto the nearby same-level polyline so untrimmed waypoints behind
        -- the player never pull steering backwards into a circle.
        local bestSeg, _, bestRawT = projectPolyline(g.waypoints, startIdx, lastIdx, x, y, g.index)
        if bestSeg == lastIdx - 1 and bestRawT > 1 then
            return nil
        end
        local fallback = nil
        for i = bestSeg + 1, lastIdx do
            local p = g.waypoints[i]
            local pd = G.distance(x, y, p, level)
            if not pd then return fallback end
            if pd >= need then return p end
            if pd >= 2 then fallback = p end
        end
        return fallback
    end
    local d = G.distance(x, y, g.point, level)
    if not d then return nil end
    if d >= need then return g.point end
    if type(g.waypoints) ~= "table" or not G.number(g.index)
        or g.index < 1 or g.index % 1 ~= 0 then
        return d >= 2 and g.point or nil
    end
    local fallback = d >= 2 and g.point or nil
    for i = g.index + 1, math.min(#g.waypoints, 200) do
        local p = g.waypoints[i]
        local pd = G.distance(x, y, p, level)
        if not pd then return fallback end -- Never look past another layer.
        if pd >= need then return p end
        if pd >= 2 then fallback = p end
    end
    return fallback
end
-- AzerothGPS API 24: Active() is true when stops are set and routing is not paused.
-- JourneyState.blocked is "combat" or "corpse" (a genuine stop). busy, pending and
-- settling mean a background search or later stops still arriving; a walk leg that is
-- already present is usable, and "the legs can change once it settles".
-- Journey() itself may also have settling=true while legs[1] is already a walk.
function G.blockedJourney(state, allowCorpse, allowCombat)
    if type(state) ~= "table" or not state.blocked then return false end
    if allowCorpse and state.blocked == "corpse" then return false end
    if allowCombat and state.blocked == "combat" then return false end
    return true
end
function G.journeyInProgress(state, journey)
    if type(state) == "table" and (state.busy or state.pending or state.settling) then return true end
    return type(journey) == "table" and journey.settling == true
end
function G.walkLeg(journey)
    if type(journey) ~= "table" or type(journey.legs) ~= "table" then return nil end
    local leg = journey.legs[1]
    if type(leg) == "table" and leg.mode == "walk" then return leg end
    return nil
end
function G.validJourney(active, state, journey, allowCorpse, allowCombat)
    if active ~= true then return false, "无活动路线" end
    if G.blockedJourney(state, allowCorpse, allowCombat) then return false, "路线尚未就绪或已阻塞" end
    local leg = G.walkLeg(journey)
    if leg then return true, leg end
    if G.journeyInProgress(state, journey) or journey == nil then
        return false, "路线尚未就绪或已阻塞"
    end
    return false, "不是步行导航段"
end
function G.response(before, after, command)
    if not G.number(before) or not G.number(after) or not G.number(command)
        or math.abs(command) < 0.01 then return nil end
    local delta = math.deg(G.wrap(after - before))
    local ratio = delta / command
    if math.abs(ratio) < 0.45 or math.abs(ratio) > 1.55 then return nil end
    return ratio > 0 and 1 or -1, delta
end

-- Why a sample cannot be used. Nil means the walking route is readable.
-- Map changes are not in here: the new map can still be a valid route, and followAbort stops on the change itself.
function G.routeBlock(flags)
    if type(flags) ~= "table" then return "状态不可读" end
    if flags.combat then return "战斗中" end
    if flags.dead then return "死亡" end
    if flags.nonground then return "非地面步行状态" end
    if flags.noApi then return flags.apiWhy or "需要 AzerothGPS API >=24" end
    if flags.journeyWhy then return flags.journeyWhy end
    if flags.unreadable then return "位置/方向不可读" end
    if flags.mapUnreadable then return "地图不可读" end
    if flags.speedUnreadable then return "速度不可读" end
    if flags.nearGoal then return "接近步行段终点，请手动停止" end
    if flags.offRoute then return "偏离道路，请手动调整" end
    if flags.noWaypoint then return "无可用同层级前方路点" end
    if flags.badHeading then return "路点不可用" end
    return nil
end

-- Auto-run may start only when the route is usable. A missing gamepad API is not a block;
-- an API that reports the gamepad is off is, because camera yaw would not steer.
function G.mayStart(flags)
    local why = G.routeBlock(flags)
    if why then return false, why end
    if flags.gamepadOff then return false, "需要开启原生手柄支持" end
    return true
end

-- Extra reasons that end an active follow. speedLow is ignored for the first two seconds
-- so native auto-run has time to start moving.
function G.followAbort(flags, sinceStart)
    local why = G.routeBlock(flags)
    if why then return why end
    if type(flags) ~= "table" then return "状态不可读" end
    if flags.gamepadOff then return "需要开启原生手柄支持" end
    if flags.mapChanged then return "地图或层级变化" end
    if flags.modeChanged then return "手柄设置变化" end
    if flags.mouselook then return "检测到鼠标视角接管" end
    if flags.externalTurn then return "检测到外部方向变化，请手动接管" end
    if flags.noProgress then return "移动进度不足" end
    if flags.turnTooLarge then return "转弯过大，请手动调整" end
    if flags.speedLow and (not G.number(sinceStart) or sinceStart >= 2) then return "停止移动" end
    return nil
end

-- knownOn nil means the client has no readable auto-run flag, so a desired edge must toggle.
function G.shouldToggleAutorun(knownOn, wantOn)
    if type(wantOn) ~= "boolean" then return false end
    if knownOn == nil then return true end
    return knownOn ~= wantOn
end

WFP_NavGeometry = G
return G
