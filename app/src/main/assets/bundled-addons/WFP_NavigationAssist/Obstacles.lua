-- On-demand local obstacle map decoder & bounded 64x64 Octile A* detour planner.
-- Zero CPU/memory overhead at login or during smooth cruising: packs are only loaded
-- and micro-chunks decoded when Navigation.lua detects a stall / wall-slide.
local G = WFP_NavGeometry
local OBS = {}

local TILE_YD = 1600 / 3
local CELL_YD = 25 / 24
local INV_CELL = 0.96
local CELLS_PER_TILE = 512
local MICRO_PER_SIDE = 8
local MICRO_CELLS = 64

local MAX_REGIONS = 2
local MAX_CHUNKS = 8
local WIN_SIZE = 64
local WIN_HALF = 32
local ESCAPE_R = 3
local ESCAPE_PENALTY = 3.0
local REGION_RETRY_SEC = 5
local MAX_CONTACTS = 16
local DEFAULT_CONTACT_TTL = 14

local D1 = 1
local D2 = 1.41421356237
local HALO_PENALTY = 0.85

local ALPHA = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz+$"
local ALPHA_VAL = {}
for i = 1, #ALPHA do
    ALPHA_VAL[string.byte(ALPHA, i)] = i - 1
end

local SYM_BITS = {}
for v = 0, 63 do
    local t = {}
    local cur = v
    for b = 1, 6 do
        t[b] = (cur % 2) == 1
        cur = math.floor(cur / 2)
    end
    SYM_BITS[v] = t
end

local EMPTY_CHUNK = { all = 0 }
local FULL_CHUNK = { all = 1 }
local DIRS = {
    { 1, 0, D1 }, { -1, 0, D1 }, { 0, 1, D1 }, { 0, -1, D1 },
    { 1, 1, D2 }, { 1, -1, D2 }, { -1, 1, D2 }, { -1, -1, D2 },
}

local lruTick = 0
local regionCache = {}
local regionCount = 0
local regionStatus = {}
local chunkCache = {}
local chunkCount = 0
local contacts = {}

local function getNow()
    if type(GetTime) == "function" then
        local ok, t = pcall(GetTime)
        if ok and G.number(t) then return t end
    end
    if type(os) == "table" and type(os.clock) == "function" then
        return os.clock()
    end
    return 0
end

local function nextTick()
    lruTick = lruTick + 1
    return lruTick
end

local function worldToGrid(wx, wy)
    return math.floor(wx * INV_CELL), math.floor(wy * INV_CELL)
end

local function gridToWorld(gx, gy)
    return (gx + 0.5) * CELL_YD, (gy + 0.5) * CELL_YD
end

local function gridToTileChunkBit(gx, gy)
    local ty = 31 - math.floor(gx / CELLS_PER_TILE)
    local tx = 31 - math.floor(gy / CELLS_PER_TILE)
    if tx < 0 or tx > 63 or ty < 0 or ty > 63 then return nil end
    local lx = gx - (31 - ty) * CELLS_PER_TILE
    local ly = gy - (31 - tx) * CELLS_PER_TILE
    local rx = math.floor(tx / MICRO_PER_SIDE)
    local ry = math.floor(ty / MICRO_PER_SIDE)
    local tileKey = tx * 64 + ty
    local mx = math.floor(lx / MICRO_CELLS)
    local my = math.floor(ly / MICRO_CELLS)
    local chunkIdx = mx * MICRO_PER_SIDE + my
    local cx = lx % MICRO_CELLS
    local cy = ly % MICRO_CELLS
    local bitIdx = cx * MICRO_CELLS + cy
    return tx, ty, rx, ry, tileKey, chunkIdx, bitIdx
end

local function decodeChunkToken(tok)
    if tok == "" then return EMPTY_CHUNK end
    if tok == "*" then return FULL_CHUNK end
    local bits = {}
    local len = #tok
    local i = 1
    local w = 0
    while i <= len and w < 683 do
        local b = string.byte(tok, i)
        if b == 46 then -- '.' repeat of 0
            local c = string.byte(tok, i + 1)
            local cnt = (c and ALPHA_VAL[c] or 0) + 2
            w = w + cnt
            i = i + 2
        elseif b == 33 then -- '!' repeat of 63 ('$')
            local c = string.byte(tok, i + 1)
            local cnt = (c and ALPHA_VAL[c] or 0) + 2
            local endW = math.min(683, w + cnt)
            while w < endW do
                local base = w * 6
                for k = 0, 5 do
                    local bitIdx = base + k
                    if bitIdx < 4096 then bits[bitIdx + 1] = true end
                end
                w = w + 1
            end
            i = i + 2
        else
            local v = ALPHA_VAL[b] or 0
            if v > 0 then
                local sym = SYM_BITS[v]
                local base = w * 6
                for k = 0, 5 do
                    if sym[k + 1] then
                        local bitIdx = base + k
                        if bitIdx < 4096 then bits[bitIdx + 1] = true end
                    end
                end
            end
            w = w + 1
            i = i + 1
        end
    end
    return { bits = bits }
end

local function splitTileSlices(tileStr)
    local slices = {}
    local pos = 1
    local len = #tileStr
    for idx = 0, 63 do
        if pos > len + 1 then
            slices[idx] = false
        else
            local semi = string.find(tileStr, ";", pos, true)
            if semi then
                if semi > pos then
                    slices[idx] = { pos, semi - 1 }
                else
                    slices[idx] = false
                end
                pos = semi + 1
            else
                if pos <= len then
                    slices[idx] = { pos, len }
                else
                    slices[idx] = false
                end
                pos = len + 2
            end
        end
    end
    return slices
end

local function evictOldest(cache)
    local oldestKey, oldestTick = nil, math.huge
    for k, entry in pairs(cache) do
        if entry.lastUsed < oldestTick then
            oldestTick = entry.lastUsed
            oldestKey = k
        end
    end
    if oldestKey ~= nil then
        cache[oldestKey] = nil
        return true
    end
    return false
end

local function ensureRegion(cont, rx, ry)
    if rx < 0 or rx > 7 or ry < 0 or ry > 7 then return nil end
    local regionKey = string.format("%d:%d:%d", cont, rx, ry)
    local now = getNow()
    local status = regionStatus[regionKey]
    if type(status) == "number" and now < status then return nil end
    local cached = regionCache[regionKey]
    if cached then
        cached.lastUsed = nextTick()
        regionStatus[regionKey] = nil
        return cached
    end
    local dataRoot = WFP_NavObsData
    local raw = type(dataRoot) == "table" and dataRoot[regionKey] or nil
    if type(raw) ~= "table" then
        local addonName = string.format("WFP_NavObs_%d_%d_%d", cont, rx, ry)
        local isLoaded = (C_AddOns and C_AddOns.IsAddOnLoaded) or IsAddOnLoaded
        local loader = (C_AddOns and C_AddOns.LoadAddOn) or LoadAddOn
        if type(isLoaded) == "function" then
            local okLoaded, loaded = pcall(isLoaded, addonName)
            if okLoaded and loaded then
                dataRoot = WFP_NavObsData
                raw = type(dataRoot) == "table" and dataRoot[regionKey] or nil
            end
        end
        if type(raw) ~= "table" and type(loader) == "function" then
            pcall(loader, addonName)
            dataRoot = WFP_NavObsData
            raw = type(dataRoot) == "table" and dataRoot[regionKey] or nil
        end
        if type(raw) ~= "table" then
            regionStatus[regionKey] = getNow() + REGION_RETRY_SEC
            return nil
        end
    end
    regionStatus[regionKey] = nil
    while regionCount >= MAX_REGIONS do
        if evictOldest(regionCache) then
            regionCount = regionCount - 1
        else
            break
        end
    end
    local entry = {
        key = regionKey,
        lastUsed = nextTick(),
        raw = raw,
        tiles = {},
    }
    regionCache[regionKey] = entry
    regionCount = regionCount + 1
    return entry
end

local function ensureChunk(cont, tx, ty, chunkIdx)
    if tx < 0 or tx > 63 or ty < 0 or ty > 63 then return EMPTY_CHUNK end
    local tileKey = tx * 64 + ty
    local chunkKey = string.format("%d:%d:%d", cont, tileKey, chunkIdx)
    local cached = chunkCache[chunkKey]
    if cached then
        cached.lastUsed = nextTick()
        return cached
    end
    local rx = math.floor(tx / MICRO_PER_SIDE)
    local ry = math.floor(ty / MICRO_PER_SIDE)
    local reg = ensureRegion(cont, rx, ry)
    if not reg then return nil end
    local tileStr = reg.raw[tileKey]
    if type(tileStr) ~= "string" then
        return EMPTY_CHUNK
    end
    local slices = reg.tiles[tileKey]
    if not slices then
        slices = splitTileSlices(tileStr)
        reg.tiles[tileKey] = slices
    end
    local span = slices[chunkIdx]
    local decoded
    if not span then
        decoded = EMPTY_CHUNK
    else
        local tok = string.sub(tileStr, span[1], span[2])
        decoded = decodeChunkToken(tok)
    end
    local stored = {
        key = chunkKey,
        lastUsed = nextTick(),
        all = decoded.all,
        bits = decoded.bits,
    }
    while chunkCount >= MAX_CHUNKS do
        if evictOldest(chunkCache) then
            chunkCount = chunkCount - 1
        else
            break
        end
    end
    chunkCache[chunkKey] = stored
    chunkCount = chunkCount + 1
    return stored
end

local function isChunkCellBlocked(chunk, bitIdx)
    if not chunk then return false end
    if chunk.all == 0 then return false end
    if chunk.all == 1 then return true end
    return chunk.bits[bitIdx + 1] == true
end

local function pruneContacts(now)
    local write = 1
    for i = 1, #contacts do
        local c = contacts[i]
        if c.expiresAt > now then
            contacts[write] = c
            write = write + 1
        end
    end
    for i = write, #contacts do
        contacts[i] = nil
    end
end

local function isContactBlocked(cont, gx, gy, now, excludeSx, excludeSy)
    if #contacts == 0 then return false end
    if excludeSx and gx == excludeSx and gy == excludeSy then return false end
    local wx, wy = gridToWorld(gx, gy)
    for i = 1, #contacts do
        local c = contacts[i]
        if c.cont == cont and c.expiresAt > now then
            if not (c.sx == gx and c.sy == gy) then
                local dx, dy = wx - c.cx, wy - c.cy
                if (dx * dx + dy * dy) <= c.r2 then
                    return true
                end
            end
        end
    end
    return false
end

local function isStaticBlocked(cont, gx, gy)
    local tx, ty, _, _, _, chunkIdx, bitIdx = gridToTileChunkBit(gx, gy)
    if not tx then return false end
    local chunk = ensureChunk(cont, tx, ty, chunkIdx)
    return isChunkCellBlocked(chunk, bitIdx)
end

local function segmentGridLOS(grid, x0, y0, x1, y1, allowStartCell)
    local cx, cy = x0, y0
    if not allowStartCell and grid[cy * WIN_SIZE + cx + 1] then
        return false
    end
    if cx == x1 and cy == y1 then return true end
    local dx, dy = x1 - x0, y1 - y0
    local stepX = dx > 0 and 1 or -1
    local stepY = dy > 0 and 1 or -1
    local adx, ady = math.abs(dx), math.abs(dy)
    local tDeltaX = adx > 0 and (1 / adx) or math.huge
    local tDeltaY = ady > 0 and (1 / ady) or math.huge
    local tMaxX = adx > 0 and (0.5 / adx) or math.huge
    local tMaxY = ady > 0 and (0.5 / ady) or math.huge
    local steps = 0
    local maxSteps = adx + ady + 4
    while (cx ~= x1 or cy ~= y1) and steps < maxSteps do
        steps = steps + 1
        if math.abs(tMaxX - tMaxY) < 1e-6 then
            local nx, ny = cx + stepX, cy + stepY
            if cx + stepX < 0 or cx + stepX >= WIN_SIZE or cy < 0 or cy >= WIN_SIZE then return false end
            if cx < 0 or cx >= WIN_SIZE or cy + stepY < 0 or cy + stepY >= WIN_SIZE then return false end
            if grid[cy * WIN_SIZE + (cx + stepX) + 1] or grid[(cy + stepY) * WIN_SIZE + cx + 1] then
                return false
            end
            cx, cy = nx, ny
            tMaxX = tMaxX + tDeltaX
            tMaxY = tMaxY + tDeltaY
        elseif tMaxX < tMaxY then
            cx = cx + stepX
            tMaxX = tMaxX + tDeltaX
        else
            cy = cy + stepY
            tMaxY = tMaxY + tDeltaY
        end
        if cx < 0 or cx >= WIN_SIZE or cy < 0 or cy >= WIN_SIZE then return false end
        if grid[cy * WIN_SIZE + cx + 1] then return false end
    end
    return cx == x1 and cy == y1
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
        if not G.distance(x, y, wps[i], level) then break end
        lastIdx = i
    end
    if lastIdx <= startIdx then return nil, nil end
    return startIdx, lastIdx
end

local function projectPolyline(wps, startIdx, lastIdx, x, y, indexHint)
    local hintIdx = (G.number(indexHint) and indexHint >= startIdx and indexHint % 1 == 0) and indexHint or startIdx
    local projLast = math.min(lastIdx - 1, hintIdx + 90)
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

local function clipSegmentToAABB(ax, ay, bx, by, minX, maxX, minY, maxY, tMinStart)
    local t0 = tMinStart or 0
    local t1 = 1
    local dx, dy = bx - ax, by - ay
    local p = { -dx, dx, -dy, dy }
    local q = { ax - minX, maxX - ax, ay - minY, maxY - ay }
    for i = 1, 4 do
        local pi, qi = p[i], q[i]
        if math.abs(pi) < 1e-12 then
            if qi < 0 then return nil end
        else
            local r = qi / pi
            if pi < 0 then
                if r > t1 then return nil end
                if r > t0 then t0 = r end
            else
                if r < t0 then return nil end
                if r < t1 then t1 = r end
            end
        end
    end
    if t0 > t1 then return nil end
    return t0, t1
end

local function findPassableNear(grid, ox, oy)
    for r = 0, 3 do
        for dy = -r, r do
            local ny = oy + dy
            if ny >= 0 and ny < WIN_SIZE then
                for dx = -r, r do
                    if math.abs(dx) == r or math.abs(dy) == r then
                        local nx = ox + dx
                        if nx >= 0 and nx < WIN_SIZE and not grid[ny * WIN_SIZE + nx + 1] then
                            return nx, ny
                        end
                    end
                end
            end
        end
    end
    return nil
end

local function findFarthestForwardWaypoint(guidance, x, y, level)
    if type(guidance) ~= "table" then return nil end
    local wps = guidance.waypoints
    local startIdx, lastIdx = sameLevelSpan(wps, x, y, level, guidance.index)
    if startIdx and lastIdx then
        local bestSeg = projectPolyline(wps, startIdx, lastIdx, x, y, guidance.index)
        for i = lastIdx, math.max(bestSeg + 1, startIdx), -1 do
            local p = wps[i]
            if type(p) == "table" and G.number(p.worldX) and G.number(p.worldY) then
                local dx, dy = p.worldX - x, p.worldY - y
                if (dx * dx + dy * dy) >= 1.0 then
                    return p
                end
            end
        end
    end
    if type(guidance.point) == "table" and G.distance(x, y, guidance.point, level) then
        local dx, dy = guidance.point.worldX - x, guidance.point.worldY - y
        if (dx * dx + dy * dy) >= 1.0 then
            return guidance.point
        end
    end
    return nil
end

local function collectRejoinCandidates(guidance, x, y, level, gx0, gy0, grid)
    if type(guidance) ~= "table" then return {} end
    local wps = guidance.waypoints
    local startIdx, lastIdx = sameLevelSpan(wps, x, y, level, guidance.index)
    local synth = false
    if not startIdx or not lastIdx then
        if G.distance(x, y, guidance.point, level) then
            wps = { { worldX = x, worldY = y, level = level }, guidance.point }
            startIdx, lastIdx, synth = 1, 2, true
        else
            return {}
        end
    end
    local bestSeg, _, bestRawT, projX, projY
    if synth then
        bestSeg, bestRawT, projX, projY = 1, 0, x, y
    else
        bestSeg, _, bestRawT, projX, projY = projectPolyline(wps, startIdx, lastIdx, x, y, guidance.index)
        if bestSeg == lastIdx - 1 and bestRawT > 1 then return {} end
    end
    local wxMin, wxMax = (gx0 + 0.5) * CELL_YD, (gx0 + WIN_SIZE - 0.5) * CELL_YD
    local wyMin, wyMax = (gy0 + 0.5) * CELL_YD, (gy0 + WIN_SIZE - 0.5) * CELL_YD
    local byCell = {}
    local walked = 0
    local prevX, prevY = projX, projY
    for k = bestSeg, lastIdx - 1 do
        local a, b = wps[k], wps[k + 1]
        local tStart = (k == bestSeg) and math.max(0, math.min(1, bestRawT)) or 0
        local segDx, segDy = b.worldX - a.worldX, b.worldY - a.worldY
        local fullLen = math.sqrt(segDx * segDx + segDy * segDy)
        local c0, c1 = clipSegmentToAABB(a.worldX, a.worldY, b.worldX, b.worldY, wxMin, wxMax, wyMin, wyMax, tStart)
        if c0 and c1 and fullLen > 1e-6 then
            local subLen = (c1 - c0) * fullLen
            local steps = math.max(1, math.ceil(subLen / 2.0))
            for s = 0, steps do
                local t = c0 + (c1 - c0) * (s / steps)
                local wx = a.worldX + segDx * t
                local wy = a.worldY + segDy * t
                local rDist = walked + (t - tStart) * fullLen
                local dPlayer = math.sqrt((wx - x) * (wx - x) + (wy - y) * (wy - y))
                local isFinalGoal = (k == lastIdx - 1 and t >= 0.999)
                if (rDist >= 4.0 and dPlayer >= 3.5) or (isFinalGoal and dPlayer >= 1.5) then
                    local ox = math.floor(wx * INV_CELL) - gx0
                    local oy = math.floor(wy * INV_CELL) - gy0
                    local gox, goy = findPassableNear(grid, ox, oy)
                    if gox and not (gox == WIN_HALF and goy == WIN_HALF) then
                        local cwx, cwy = gridToWorld(gx0 + gox, gy0 + goy)
                        if gox == ox and goy == oy then
                            cwx, cwy = wx, wy
                        end
                        local cdx, cdy = cwx - x, cwy - y
                        local cd2 = cdx * cdx + cdy * cdy
                        if (cd2 >= 12.25) or (isFinalGoal and cd2 >= 2.25) then
                            local key = goy * WIN_SIZE + gox + 1
                            local prev = byCell[key]
                            if not prev or rDist > prev.routeDist then
                                byCell[key] = {
                                    ox = gox, oy = goy,
                                    wx = cwx, wy = cwy,
                                    routeDist = rDist,
                                    distPlayer = math.sqrt(cd2),
                                }
                            end
                        end
                    end
                end
            end
        end
        walked = walked + (1 - tStart) * fullLen
        prevX, prevY = b.worldX, b.worldY
        if walked > 140 then break end
    end
    local list = {}
    for _, cand in pairs(byCell) do
        list[#list + 1] = cand
    end
    table.sort(list, function(u, v) return u.routeDist > v.routeDist end)
    return list
end

local function buildLocalGrid(cont, gx0, gy0, sx, sy, now)
    local grid = {}
    local halo = {}
    -- Pre-fetch only the 1..4 micro-chunks intersecting the 48x48 window.
    local chunkMap = {}
    local ox = 0
    while ox < WIN_SIZE do
        local gx = gx0 + ox
        local nextOx = math.min(WIN_SIZE, (math.floor(gx / MICRO_CELLS) + 1) * MICRO_CELLS - gx0)
        local oy = 0
        while oy < WIN_SIZE do
            local gy = gy0 + oy
            local nextOy = math.min(WIN_SIZE, (math.floor(gy / MICRO_CELLS) + 1) * MICRO_CELLS - gy0)
            local tx, ty, _, _, _, chunkIdx = gridToTileChunkBit(gx, gy)
            local chunk = tx and ensureChunk(cont, tx, ty, chunkIdx) or EMPTY_CHUNK
            chunkMap[#chunkMap + 1] = {
                ox0 = ox, ox1 = nextOx - 1,
                oy0 = oy, oy1 = nextOy - 1,
                chunk = chunk,
            }
            oy = nextOy
        end
        ox = nextOx
    end
    for _, rect in ipairs(chunkMap) do
        local chunk = rect.chunk
        for cy = rect.oy0, rect.oy1 do
            local gy = gy0 + cy
            local rowOff = cy * WIN_SIZE + 1
            for cx = rect.ox0, rect.ox1 do
                local gx = gx0 + cx
                local blocked = false
                if chunk then
                    local _, _, _, _, _, _, bitIdx = gridToTileChunkBit(gx, gy)
                    if bitIdx and isChunkCellBlocked(chunk, bitIdx) then
                        blocked = true
                    end
                end
                if not blocked and isContactBlocked(cont, gx, gy, now, sx, sy) then
                    blocked = true
                end
                if blocked then
                    local idx = rowOff + cx
                    grid[idx] = true
                    for d = 1, 8 do
                        local nx = cx + DIRS[d][1]
                        local ny = cy + DIRS[d][2]
                        if nx >= 0 and nx < WIN_SIZE and ny >= 0 and ny < WIN_SIZE then
                            halo[ny * WIN_SIZE + nx + 1] = true
                        end
                    end
                end
            end
        end
    end
    return grid, halo
end

local function reconstructCellPath(cameFrom, targetIdx)
    local rev = {}
    local node = targetIdx
    while node do
        local z = node - 1
        rev[#rev + 1] = { z % WIN_SIZE, math.floor(z / WIN_SIZE) }
        node = cameFrom[node]
    end
    local path = {}
    for i = #rev, 1, -1 do
        path[#path + 1] = rev[i]
    end
    return path
end

local function astarWindow(grid, halo, lsx, lsy, gxGoal, gyGoal)
    local startIdx = lsy * WIN_SIZE + lsx + 1
    local goalIdx = gyGoal * WIN_SIZE + gxGoal + 1
    if startIdx == goalIdx then return { { lsx, lsy } }, nil end
    local gScore = {}
    local cameFrom = {}
    local closed = {}
    local heap = {}
    local heapF = {}
    local heapPos = {}
    local heapSize = 0
    local bestEdgeNode, bestEdgeH = nil, math.huge
    local bestAnyNode, bestAnyH = nil, math.huge

    local function h(ox, oy)
        local dx = math.abs(gxGoal - ox)
        local dy = math.abs(gyGoal - oy)
        local mn = dx < dy and dx or dy
        return D1 * (dx + dy) + (D2 - 2 * D1) * mn
    end

    local function pushOrUpdate(idx, fVal)
        local pos = heapPos[idx]
        if not pos then
            heapSize = heapSize + 1
            pos = heapSize
            heap[pos] = idx
            heapF[pos] = fVal
            heapPos[idx] = pos
        else
            if fVal >= heapF[pos] then return end
            heapF[pos] = fVal
        end
        while pos > 1 do
            local parent = math.floor(pos / 2)
            if heapF[parent] <= heapF[pos] then break end
            local pIdx = heap[parent]
            local cIdx = heap[pos]
            heap[parent], heap[pos] = cIdx, pIdx
            heapF[parent], heapF[pos] = heapF[pos], heapF[parent]
            heapPos[cIdx] = parent
            heapPos[pIdx] = pos
            pos = parent
        end
    end

    local function popMin()
        if heapSize == 0 then return nil end
        local top = heap[1]
        heapPos[top] = nil
        if heapSize == 1 then
            heap[1] = nil
            heapF[1] = nil
            heapSize = 0
            return top
        end
        local last = heap[heapSize]
        local lastF = heapF[heapSize]
        heap[heapSize] = nil
        heapF[heapSize] = nil
        heapSize = heapSize - 1
        heap[1] = last
        heapF[1] = lastF
        heapPos[last] = 1
        local pos = 1
        while true do
            local left = pos * 2
            if left > heapSize then break end
            local right = left + 1
            local smallest = left
            if right <= heapSize and heapF[right] < heapF[left] then
                smallest = right
            end
            if heapF[pos] <= heapF[smallest] then break end
            local sIdx = heap[smallest]
            local cIdx = heap[pos]
            heap[pos], heap[smallest] = sIdx, cIdx
            heapF[pos], heapF[smallest] = heapF[smallest], heapF[pos]
            heapPos[sIdx] = pos
            heapPos[cIdx] = smallest
            pos = smallest
        end
        return top
    end

    gScore[startIdx] = 0
    pushOrUpdate(startIdx, h(lsx, lsy))
    local expanded = 0
    local maxExpand = WIN_SIZE * WIN_SIZE
    while heapSize > 0 and expanded < maxExpand do
        local cur = popMin()
        if not cur then break end
        if cur == goalIdx then
            return reconstructCellPath(cameFrom, goalIdx), nil
        end
        closed[cur] = true
        expanded = expanded + 1
        local cz = cur - 1
        local cx = cz % WIN_SIZE
        local cy = math.floor(cz / WIN_SIZE)
        if not grid[cur] then
            local sdx, sdy = cx - lsx, cy - lsy
            if (sdx * sdx + sdy * sdy) >= 16 then
                local curH = h(cx, cy)
                local onEdge = (cx == 0 or cx == WIN_SIZE - 1 or cy == 0 or cy == WIN_SIZE - 1)
                if onEdge then
                    if curH < bestEdgeH then
                        bestEdgeH = curH
                        bestEdgeNode = cur
                    end
                end
                if curH < bestAnyH then
                    bestAnyH = curH
                    bestAnyNode = cur
                end
            end
        end
        local curG = gScore[cur]
        for d = 1, 8 do
            local dir = DIRS[d]
            local dx, dy, baseCost = dir[1], dir[2], dir[3]
            local nx, ny = cx + dx, cy + dy
            if nx >= 0 and nx < WIN_SIZE and ny >= 0 and ny < WIN_SIZE then
                local nIdx = ny * WIN_SIZE + nx + 1
                if not closed[nIdx] then
                    local nextBlocked = grid[nIdx] == true
                    local escDist = math.max(math.abs(nx - lsx), math.abs(ny - lsy))
                    local allow = (not nextBlocked) or (escDist <= ESCAPE_R)
                    if allow and dx ~= 0 and dy ~= 0 then
                        local c1 = grid[cy * WIN_SIZE + (cx + dx) + 1] == true
                        local c2 = grid[(cy + dy) * WIN_SIZE + cx + 1] == true
                        if c1 and c2 then
                            allow = false
                        elseif (c1 or c2) and escDist > ESCAPE_R then
                            allow = false
                        end
                    end
                    if allow then
                        local step = baseCost + (halo[nIdx] and HALO_PENALTY or 0) + (nextBlocked and ESCAPE_PENALTY or 0)
                        local tentG = curG + step
                        local prevG = gScore[nIdx]
                        if not prevG or tentG < prevG then
                            gScore[nIdx] = tentG
                            cameFrom[nIdx] = cur
                            pushOrUpdate(nIdx, tentG + h(nx, ny))
                        end
                    end
                end
            end
        end
    end
    local partialPick = bestEdgeNode or bestAnyNode
    if partialPick then
        return nil, reconstructCellPath(cameFrom, partialPick)
    end
    return nil, nil
end

local function stringPullPath(grid, path)
    if #path <= 2 then return path end
    local pulled = { path[1] }
    local i = 1
    while i < #path and grid[path[i][2] * WIN_SIZE + path[i][1] + 1] do
        i = i + 1
        pulled[#pulled + 1] = path[i]
    end
    while i < #path do
        local best = i + 1
        for j = #path, i + 2, -1 do
            if segmentGridLOS(grid, path[i][1], path[i][2], path[j][1], path[j][2], false) then
                best = j
                break
            end
        end
        pulled[#pulled + 1] = path[best]
        i = best
    end
    return pulled
end

function OBS.worldToCell(wx, wy)
    if not G.number(wx) or not G.number(wy) then return nil end
    local gx, gy = worldToGrid(wx, wy)
    local tx, ty, rx, ry, tileKey, chunkIdx, bitIdx = gridToTileChunkBit(gx, gy)
    return gx, gy, tx, ty, rx, ry, tileKey, chunkIdx, bitIdx
end

function OBS.cellToWorld(gx, gy)
    if not G.number(gx) or not G.number(gy) then return nil end
    return gridToWorld(gx, gy)
end

function OBS.clearContacts()
    contacts = {}
end

function OBS.stampContact(cont, x, y, facing, radiusYd, ttlSec)
    if not G.number(cont) or not G.number(x) or not G.number(y) or not G.number(facing) then
        return false
    end
    local now = getNow()
    pruneContacts(now)
    local r = (G.number(radiusYd) and radiusYd > 0) and radiusYd or 1.25
    local ahead = 1.35
    local cx = x + math.cos(facing) * ahead
    local cy = y + math.sin(facing) * ahead
    local sx, sy = worldToGrid(x, y)
    local ttl = (G.number(ttlSec) and ttlSec > 0) and ttlSec or DEFAULT_CONTACT_TTL
    for i = 1, #contacts do
        local c = contacts[i]
        if c.cont == cont then
            local dx, dy = c.cx - cx, c.cy - cy
            if (dx * dx + dy * dy) <= 0.36 then
                c.cx, c.cy, c.r2 = cx, cy, r * r
                c.sx, c.sy = sx, sy
                c.expiresAt = now + ttl
                return true
            end
        end
    end
    if #contacts >= MAX_CONTACTS then
        table.remove(contacts, 1)
    end
    contacts[#contacts + 1] = {
        cont = cont,
        cx = cx, cy = cy, r2 = r * r,
        sx = sx, sy = sy,
        expiresAt = now + ttl,
    }
    return true
end

function OBS.isBlocked(cont, wx, wy)
    if not G.number(cont) or not G.number(wx) or not G.number(wy) then return false end
    local now = getNow()
    pruneContacts(now)
    local gx, gy = worldToGrid(wx, wy)
    if isContactBlocked(cont, gx, gy, now) then return true end
    return isStaticBlocked(cont, gx, gy)
end

function OBS.hasLineOfSight(cont, x1, y1, x2, y2)
    if not G.number(cont) or not G.number(x1) or not G.number(y1)
        or not G.number(x2) or not G.number(y2) then
        return false
    end
    local now = getNow()
    pruneContacts(now)
    local gx1, gy1 = worldToGrid(x1, y1)
    local gx2, gy2 = worldToGrid(x2, y2)
    local dx, dy = gx2 - gx1, gy2 - gy1
    local steps = math.max(math.abs(dx), math.abs(dy))
    if steps == 0 then return true end
    if steps > WIN_SIZE then return false end
    local stepX = dx > 0 and 1 or -1
    local stepY = dy > 0 and 1 or -1
    local adx, ady = math.abs(dx), math.abs(dy)
    local tDeltaX = adx > 0 and (1 / adx) or math.huge
    local tDeltaY = ady > 0 and (1 / ady) or math.huge
    local tMaxX = adx > 0 and (0.5 / adx) or math.huge
    local tMaxY = ady > 0 and (0.5 / ady) or math.huge
    local cx, cy = gx1, gy1
    local count = 0
    while (cx ~= gx2 or cy ~= gy2) and count < 96 do
        count = count + 1
        if math.abs(tMaxX - tMaxY) < 1e-6 then
            if isStaticBlocked(cont, cx + stepX, cy) or isContactBlocked(cont, cx + stepX, cy, now, gx1, gy1)
                or isStaticBlocked(cont, cx, cy + stepY) or isContactBlocked(cont, cx, cy + stepY, now, gx1, gy1) then
                return false
            end
            cx, cy = cx + stepX, cy + stepY
            tMaxX = tMaxX + tDeltaX
            tMaxY = tMaxY + tDeltaY
        elseif tMaxX < tMaxY then
            cx = cx + stepX
            tMaxX = tMaxX + tDeltaX
        else
            cy = cy + stepY
            tMaxY = tMaxY + tDeltaY
        end
        if isStaticBlocked(cont, cx, cy) or isContactBlocked(cont, cx, cy, now, gx1, gy1) then
            return false
        end
    end
    return cx == gx2 and cy == gy2
end

local function buildPlanFromPath(grid, gx0, gy0, x, y, level, rawPath, routeDist, now, isPartial, endWx, endWy)
    local pulled = stringPullPath(grid, rawPath)
    local lastCell = pulled[#pulled]
    local rwx, rwy = endWx, endWy
    if not rwx or not rwy then
        rwx, rwy = gridToWorld(gx0 + lastCell[1], gy0 + lastCell[2])
    end
    local wps = { { worldX = x, worldY = y, level = level } }
    for k = 2, #pulled - 1 do
        local cell = pulled[k]
        local wx, wy = gridToWorld(gx0 + cell[1], gy0 + cell[2])
        wps[#wps + 1] = { worldX = wx, worldY = wy, level = level }
    end
    wps[#wps + 1] = { worldX = rwx, worldY = rwy, level = level }
    return {
        waypoints = wps,
        index = 2,
        point = wps[2],
        rejoinPt = wps[#wps],
        routeDist = routeDist or 0,
        createdAt = now,
        partial = isPartial and true or false,
    }
end

local function isValidPartialPath(grid, path)
    if type(path) ~= "table" or #path < 2 then return false end
    local last = path[#path]
    if grid[last[2] * WIN_SIZE + last[1] + 1] then return false end
    local dx, dy = last[1] - WIN_HALF, last[2] - WIN_HALF
    return (dx * dx + dy * dy) >= 16
end

function OBS.planDetour(cont, x, y, facing, guidance, level, opts)
    if not G.number(cont) or not G.number(x) or not G.number(y)
        or not G.number(facing) or not G.number(level) then
        return nil, "nocand"
    end
    local sx, sy = worldToGrid(x, y)
    local tx, ty, rx, ry = gridToTileChunkBit(sx, sy)
    if not tx then return nil, "noregion" end
    if not ensureRegion(cont, rx, ry) then
        return nil, "noregion"
    end
    local now = getNow()
    pruneContacts(now)
    if not opts or opts.stamp ~= false then
        OBS.stampContact(cont, x, y, facing, opts and opts.radiusYd)
    end
    local gx0, gy0 = sx - WIN_HALF, sy - WIN_HALF
    local grid, halo = buildLocalGrid(cont, gx0, gy0, sx, sy, now)
    local cands = collectRejoinCandidates(guidance, x, y, level, gx0, gy0, grid)
    if #cands > 0 then
        local blockedCands = {}
        for i = 1, #cands do
            local c = cands[i]
            if not segmentGridLOS(grid, WIN_HALF, WIN_HALF, c.ox, c.oy, true) then
                blockedCands[#blockedCands + 1] = c
            end
        end
        if #blockedCands > 0 then
            cands = blockedCands
        end
    end
    if #cands == 0 then
        local fwdPt = findFarthestForwardWaypoint(guidance, x, y, level)
        if not fwdPt then return nil, "nocand" end
        local dx = (fwdPt.worldX - x) * INV_CELL
        local dy = (fwdPt.worldY - y) * INV_CELL
        if math.abs(dx) < 1e-4 and math.abs(dy) < 1e-4 then
            return nil, "nocand"
        end
        local txEdge = dx > 0 and ((WIN_SIZE - 1 - WIN_HALF) / dx) or (dx < 0 and (-WIN_HALF / dx) or math.huge)
        local tyEdge = dy > 0 and ((WIN_SIZE - 1 - WIN_HALF) / dy) or (dy < 0 and (-WIN_HALF / dy) or math.huge)
        local tEdge = math.min(txEdge, tyEdge)
        local edgeOx = math.max(0, math.min(WIN_SIZE - 1, math.floor(WIN_HALF + dx * tEdge + 0.5)))
        local edgeOy = math.max(0, math.min(WIN_SIZE - 1, math.floor(WIN_HALF + dy * tEdge + 0.5)))
        local fullEdge, partEdge = astarWindow(grid, halo, WIN_HALF, WIN_HALF, edgeOx, edgeOy)
        local picked = fullEdge or partEdge
        if isValidPartialPath(grid, picked) then
            return buildPlanFromPath(grid, gx0, gy0, x, y, level, picked, 0, now, true, nil, nil), nil
        end
        return nil, "nopath"
    end
    local tryIndices = { 1 }
    if #cands >= 4 then
        tryIndices[2] = math.ceil(#cands / 3)
        tryIndices[3] = math.ceil(#cands * 2 / 3)
        tryIndices[4] = #cands
    elseif #cands == 3 then
        tryIndices[2] = 2
        tryIndices[3] = 3
    elseif #cands == 2 then
        tryIndices[2] = 2
    end
    local tried = {}
    local firstPartial = nil
    for _, ci in ipairs(tryIndices) do
        if not tried[ci] then
            tried[ci] = true
            local cand = cands[ci]
            local rawPath, partPath = astarWindow(grid, halo, WIN_HALF, WIN_HALF, cand.ox, cand.oy)
            if rawPath and #rawPath >= 2 then
                return buildPlanFromPath(grid, gx0, gy0, x, y, level, rawPath, cand.routeDist, now, false, cand.wx, cand.wy), nil
            end
            if not firstPartial and isValidPartialPath(grid, partPath) then
                firstPartial = partPath
            end
        end
    end
    if firstPartial then
        return buildPlanFromPath(grid, gx0, gy0, x, y, level, firstPartial, 0, now, true, nil, nil), nil
    end
    return nil, "nopath"
end

function OBS.getCacheStats()
    return {
        regions = regionCount,
        chunks = chunkCount,
        contacts = #contacts,
    }
end

function OBS.resetCaches()
    regionCache = {}
    regionCount = 0
    regionStatus = {}
    chunkCache = {}
    chunkCount = 0
    contacts = {}
    lruTick = 0
end

WFP_NavObstacles = OBS
return OBS
