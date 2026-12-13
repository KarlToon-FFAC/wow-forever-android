-- From repository root: lua tools/tests/navigation_obstacles.lua
-- Black-box runtime simulation tests for Geometry.lua + Obstacles.lua + Navigation.lua.

local TILE_YD = 1600 / 3
local ORIGIN_YD = 32 * TILE_YD
local CELL_YD = 25 / 24
local INV_CELL = 0.96
local ALPHA = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz+$"

local function worldToCell(wx, wy)
    local gx = math.floor(wx * INV_CELL)
    local gy = math.floor(wy * INV_CELL)
    local ty = 31 - math.floor(gx / 512)
    local tx = 31 - math.floor(gy / 512)
    local rx = math.floor(tx / 8)
    local ry = math.floor(ty / 8)
    local lx = gx - (31 - ty) * 512
    local ly = gy - (31 - tx) * 512
    local mx = math.floor(lx / 64)
    local my = math.floor(ly / 64)
    local cx = lx % 64
    local cy = ly % 64
    return {
        gx = gx, gy = gy,
        tx = tx, ty = ty,
        rx = rx, ry = ry,
        tileKey = tx * 64 + ty,
        lx = lx, ly = ly,
        chunkIdx = mx * 8 + my,
        bitIdx = cx * 64 + cy,
    }
end

local function encodeChunk(bits)
    local allZero, allOne = true, true
    for i = 0, 4095 do
        if bits[i] then allZero = false else allOne = false end
    end
    if allZero then return "" end
    if allOne then return "*" end

    local syms = {}
    for w = 0, 682 do
        local val = 0
        local p = 1
        for b = 0, 5 do
            local bi = w * 6 + b
            if bi < 4096 and bits[bi] then
                val = val + p
            end
            p = p * 2
        end
        syms[#syms + 1] = val
    end

    local out = {}
    local i = 1
    while i <= #syms do
        local s = syms[i]
        if s == 0 or s == 63 then
            local run = 1
            while i + run <= #syms and syms[i + run] == s and run < 65 do
                run = run + 1
            end
            if run >= 2 then
                local prefix = (s == 0) and "." or "!"
                local ch = ALPHA:sub(run - 1, run - 1)
                out[#out + 1] = prefix .. ch
                i = i + run
            else
                out[#out + 1] = ALPHA:sub(s + 1, s + 1)
                i = i + 1
            end
        else
            out[#out + 1] = ALPHA:sub(s + 1, s + 1)
            i = i + 1
        end
    end
    local encoded = table.concat(out)
    assert(not encoded:find("-", 1, true), "encoded RLE must never contain '-'")
    return encoded
end

local function encodeTileFromChunks(chunkMap)
    local parts = {}
    for c = 0, 63 do
        local spec = chunkMap[c]
        if spec == nil then
            parts[#parts + 1] = ""
        elseif type(spec) == "string" then
            parts[#parts + 1] = spec
        else
            parts[#parts + 1] = encodeChunk(spec)
        end
    end
    return table.concat(parts, ";")
end

-- Helper: build a tile entry blocking a set of world cell coords (or grid gx, gy).
local function makeBlockedGrid()
    local blocked = {}
    local regions = {} -- [packName] = function() populates WFP_NavObsData end
    local tileChunks = {} -- [regionKey] = { [tileKey] = { [chunkIdx] = bitsTable|string } }

    local function key(gx, gy) return gx .. "," .. gy end

    local function blockWorld(wx, wy)
        local c = worldToCell(wx, wy)
        blocked[key(c.gx, c.gy)] = true
        local regKey = string.format("0:%d:%d", c.rx, c.ry)
        tileChunks[regKey] = tileChunks[regKey] or {}
        tileChunks[regKey][c.tileKey] = tileChunks[regKey][c.tileKey] or {}
        local ch = tileChunks[regKey][c.tileKey][c.chunkIdx]
        if type(ch) ~= "table" then
            ch = {}
            tileChunks[regKey][c.tileKey][c.chunkIdx] = ch
        end
        ch[c.bitIdx] = true
    end

    local function blockGrid(gx, gy)
        blockWorld((gx + 0.5) * CELL_YD, (gy + 0.5) * CELL_YD)
    end

    local function isBlockedWorld(wx, wy)
        local gx = math.floor(wx * INV_CELL)
        local gy = math.floor(wy * INV_CELL)
        return blocked[key(gx, gy)] == true
    end

    local function buildPackLoader(cont, rx, ry)
        local packName = string.format("WFP_NavObs_%d_%d_%d", cont, rx, ry)
        local regKey = string.format("%d:%d:%d", cont, rx, ry)
        regions[packName] = function()
            WFP_NavObsData = WFP_NavObsData or {}
            local t = {}
            local tiles = tileChunks[regKey] or {}
            for tileKey, chunks in pairs(tiles) do
                t[tileKey] = encodeTileFromChunks(chunks)
            end
            WFP_NavObsData[regKey] = t
        end
        return packName
    end

    return {
        blockWorld = blockWorld,
        blockGrid = blockGrid,
        isBlockedWorld = isBlockedWorld,
        tileChunks = tileChunks,
        buildPackLoader = buildPackLoader,
        regions = regions,
    }
end

-- =========================================================================
-- WoW Environment Mock
-- =========================================================================
local function createMockEnv()
    local now = 100.0
    local mockX, mockY, mockCont, mockLevel, mockMap = 100.5, 100.5, 0, 1, 1429
    local mockFacing = 0.0
    local mockSpeed = 0.0
    local mockAutorun = false
    local mockPlayerMoving = false
    local mockDead = false
    local mockActive = true
    local mockGuidance = {
        index = 1,
        point = { worldX = 220.5, worldY = 100.5, level = 1 },
        waypoints = {
            { worldX = 100.5, worldY = 100.5, level = 1 },
            { worldX = 220.5, worldY = 100.5, level = 1 },
        },
    }
    local mockJourney = { legs = { { mode = "walk", yards = 120, to = { worldX = 220.5, worldY = 100.5, level = 1 } } } }
    local mockJourneyState = {}
    local mockOffYards = 0

    local framesByName = {}
    local allFrames = {}
    local printed = {}
    local loadedAddons = {}
    local loadCalls = {}
    local packLoaders = {}
    local kindHistory = {}
    local lastStripKind = 0
    local stripCell5 = nil
    local jumpCount = 0

    local function decodeKindRgb(r, g, b)
        if r == 0 and g == 0 and b == 0 then return 0 end
        if r == 0 and g == 1 and b == 0 then return 1 end
        if r == 0 and g == 0 and b == 1 then return 2 end
        if r == 1 and g == 1 and b == 0 then return 3 end
        if r == 1 and g == 0 and b == 0 then return 4 end
        if r == 0 and g == 1 and b == 1 then return 5 end
        if r == 1 and g == 0 and b == 1 then return 6 end
        if r == 1 and g == 1 and b == 1 then return 7 end
        return 0
    end

    local function noop() end

    UIParent = {
        GetEffectiveScale = function() return 1 end,
    }
    Minimap = {
        GetWidth = function() return 140 end,
        GetCenter = function() return 100, 100 end,
        GetEffectiveScale = function() return 1 end,
    }

    function CreateFrame(kind, name, parent, template)
        local f = {
            kind = kind,
            name = name,
            parent = parent,
            template = template,
            shown = true,
            scripts = {},
            children = {},
            textures = {},
            fontStrings = {},
            text = nil,
        }
        if parent and parent.children then
            parent.children[#parent.children + 1] = f
        end
        function f:Show() f.shown = true end
        function f:Hide() f.shown = false end
        function f:IsShown() return f.shown end
        function f:SetShown(v) f.shown = not not v end
        function f:SetScript(ev, fn) f.scripts[ev] = fn end
        function f:SetText(t) f.text = t end
        function f:GetText() return f.text end
        function f:CreateTexture()
            local idx = #f.textures + 1
            local tex = { shown = true, idx = idx }
            function tex:SetPoint(_, _, _, x)
                if name == "WFP_NavAssistRequest" and x == 4 then
                    stripCell5 = tex
                end
            end
            function tex:SetColorTexture(r, g, b)
                if tex == stripCell5 then
                    local k = decodeKindRgb(r, g, b)
                    lastStripKind = k
                    kindHistory[#kindHistory + 1] = k
                    if k == 2 then
                        mockAutorun = not mockAutorun
                    elseif k == 7 then
                        jumpCount = jumpCount + 1
                    end
                end
            end
            function tex:Show() tex.shown = true end
            function tex:Hide() tex.shown = false end
            function tex:SetShown(v) tex.shown = not not v end
            setmetatable(tex, { __index = function(_, k) if k:match("^%u") then return noop end end })
            f.textures[idx] = tex
            return tex
        end
        function f:CreateFontString()
            local fs = { text = "" }
            function fs:SetText(t) fs.text = t or "" end
            function fs:GetText() return fs.text end
            setmetatable(fs, { __index = function(_, k) if k:match("^%u") then return noop end end })
            f.fontStrings[#f.fontStrings + 1] = fs
            return fs
        end
        setmetatable(f, { __index = function(_, k) if k:match("^%u") then return noop end end })
        allFrames[#allFrames + 1] = f
        if name then framesByName[name] = f end
        return f
    end

    function GetPhysicalScreenSize() return 1080, 1920 end
    function GetTime() return now end
    function InCombatLockdown() return false end
    function UnitAffectingCombat() return false end
    function UnitIsGhost() return false end
    function UnitIsDeadOrGhost() return mockDead end
    function IsFalling() return false end
    function IsSwimming() return false end
    function IsFlying() return false end
    function UnitOnTaxi() return false end
    function IsMouselooking() return false end
    function IsGamePadFreelookEnabled() return false end
    function IsUsingGamepad() return false end
    function IsMouseButtonDown() return false end
    function GetCurrentKeyBoardFocus() return nil end
    function GetBindingAction() return nil end
    function SetOverrideBindingClick() end
    function SetOverrideBinding() end
    function SetGamePadFreeLook() end
    function MouselookStop() end
    function IsAutoRunActive() return mockAutorun end
    function GetUnitSpeed() return mockSpeed end
    function IsPlayerMoving() return mockPlayerMoving end
    function GetMirrorTimerInfo() return nil end
    function GetCursorPosition() return 100, 100 end
    function issecretvalue() return false end
    C_Map = {
        GetBestMapForUnit = function() return mockMap end,
    }
    C_AddOns = {
        IsAddOnLoaded = function(name) return loadedAddons[name] == true end,
        LoadAddOn = function(name)
            loadCalls[#loadCalls + 1] = name
            if loadedAddons[name] then
                return true
            end
            local fn = packLoaders[name]
            if fn then
                loadedAddons[name] = true
                fn()
                return true
            end
            return false, "MISSING"
        end,
    }
    LoadAddOn = C_AddOns.LoadAddOn
    IsAddOnLoaded = C_AddOns.IsAddOnLoaded
    SlashCmdList = {}
    WFP_NavigationAssistDB = {}
    WFP_NavObsData = {}
    print = function(...)
        local t = {}
        for i = 1, select("#", ...) do t[i] = tostring(select(i, ...)) end
        printed[#printed + 1] = table.concat(t, "\t")
    end

    AzerothGPS = {
        version = 24,
        Active = function() return mockActive end,
        JourneyState = function() return mockJourneyState end,
        Journey = function() return mockJourney end,
        Guidance = function() return mockGuidance end,
        PlayerWorld = function() return mockX, mockY, mockCont end,
        Facing = function() return mockFacing end,
        PlayerLevel = function() return mockLevel end,
        OffRoute = function() return { yards = mockOffYards } end,
        OnRouteChanged = function() end,
    }

    local env = {}
    function env.setPos(x, y, f) mockX, mockY = x, y; if f then mockFacing = f end end
    function env.getPos() return mockX, mockY, mockFacing end
    function env.setSpeed(sp) mockSpeed = sp end
    function env.setPlayerMoving(v) mockPlayerMoving = v end
    function env.setAutorun(v) mockAutorun = v end
    function env.getAutorun() return mockAutorun end
    function env.setDead(v) mockDead = v end
    function env.setActive(v) mockActive = v end
    function env.setGuidance(g) mockGuidance = g end
    function env.setJourney(j) mockJourney = j end
    function env.setPackLoader(name, fn) packLoaders[name] = fn end
    function env.getLoadCalls() return loadCalls end
    function env.clearLoadCalls() loadCalls = {} end
    function env.getLastStripKind() return lastStripKind end
    function env.getJumpCount() return jumpCount end
    function env.resetJumpCount() jumpCount = 0 end
    function env.getPrinted() return printed end
    function env.advanceTime(dt) now = now + dt end
    function env.frame(name) return framesByName[name] end
    function env.step(dt)
        now = now + dt
        local driver = framesByName["WFP_NavAssistDriver"]
        if driver and driver.scripts.OnUpdate then
            driver.scripts.OnUpdate(driver, dt)
        end
    end
    function env.fireEvent(ev)
        local driver = framesByName["WFP_NavAssistDriver"]
        if driver and driver.scripts.OnEvent then
            driver.scripts.OnEvent(driver, ev)
        end
    end
    function env.findButton(label)
        local hud = framesByName["WFP_NavigationAssistHUD"]
        for _, child in ipairs(hud.children) do
            if child.text == label then return child end
        end
        return nil
    end
    return env
end

-- =========================================================================
-- Load modules into clean environment
-- =========================================================================
local realPrint = print
local env = createMockEnv()
dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Geometry.lua")
dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Obstacles.lua")
dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")

local G = assert(WFP_NavGeometry, "WFP_NavGeometry must be exported")
local OBS = assert(WFP_NavObstacles, "WFP_NavObstacles must be exported")

local function guidanceLine(x1, y1, x2, y2, level)
    return {
        index = 1,
        point = { worldX = x2, worldY = y2, level = level or 1 },
        waypoints = {
            { worldX = x1, worldY = y1, level = level or 1 },
            { worldX = x2, worldY = y2, level = level or 1 },
        },
    }
end

local function extractWaypoints(res)
    assert(type(res) == "table", "planDetour must return a table")
    local wps = res.waypoints or res
    assert(type(wps) == "table" and #wps >= 2, "detour must have >= 2 waypoints")
    return wps, res.rejoinPt or wps[#wps]
end

-- =========================================================================
-- Test 1: Zero cruise overhead (login, OFF, ADVISORY, smooth FOLLOW)
-- =========================================================================
do
    env.clearLoadCalls()
    env.fireEvent("PLAYER_ENTERING_WORLD")
    for _ = 1, 10 do env.step(0.35) end
    assert(#env.getLoadCalls() == 0, "must not call LoadAddOn at login or in OFF")

    SlashCmdList.WFPNAV("on")
    for _ = 1, 10 do env.step(0.35) end
    assert(#env.getLoadCalls() == 0, "must not call LoadAddOn in ADVISORY")

    -- Smooth cruising in FOLLOW along clear path
    env.setPos(100.5, 100.5, 0)
    env.setSpeed(7.0)
    env.setPlayerMoving(true)
    env.setGuidance(guidanceLine(100.5, 100.5, 220.5, 100.5))
    env.setJourney({ legs = { { mode = "walk", yards = 120, to = { worldX = 220.5, worldY = 100.5, level = 1 } } } })
    WFP_NavAssist_Toggle()
    for _ = 1, 40 do
        local x, y = env.getPos()
        env.setPos(x + 7.0 * 0.04, y, 0)
        env.step(0.04)
    end
    assert(#env.getLoadCalls() == 0, "must have zero LoadAddOn calls during smooth FOLLOW cruising")
    SlashCmdList.WFPNAV("stop")
    assert(not env.frame("WFP_NavigationAssistHUD"):IsShown(), "HUD must auto-hide on /wfpnav stop")
end

-- =========================================================================
-- Test 2: RLE decode ("" / "*" / "." / "!") & world-to-grid mapping
-- =========================================================================
do
    -- Verify RLE encoder produces no '-' and uses ".", "!", "" and "*"
    local grid = makeBlockedGrid()
    -- Build a solid wall at x in [110, 112], y in [95, 106] inside cont=0, tx=31, ty=31 (rx=3, ry=3)
    local cStart = worldToCell(100.5, 100.5)
    assert(cStart.tx == 31 and cStart.ty == 31 and cStart.rx == 3 and cStart.ry == 3)
    assert(cStart.lx == 96 and cStart.ly == 96 and cStart.chunkIdx == 9)

    for wx = 110.0, 112.5, 0.5 do
        for wy = 95.0, 106.0, 0.5 do
            grid.blockWorld(wx, wy)
        end
    end
    -- Also encode an entire neighboring micro-chunk (chunkIdx = 17: mx=2, my=1 -> lx=128..191, ly=64..127) as "*"
    local regKey = "0:3:3"
    grid.tileChunks[regKey][cStart.tileKey][17] = "*"
    local pack0 = grid.buildPackLoader(0, 3, 3)
    env.setPackLoader(pack0, grid.regions[pack0])

    env.clearLoadCalls()
    local g = guidanceLine(100.5, 100.5, 220.5, 100.5)
    local res = OBS.planDetour(0, 100.5, 100.5, 0, g, 1)
    local wps, rejoinPt = extractWaypoints(res)
    assert(#env.getLoadCalls() == 1 and env.getLoadCalls()[1] == "WFP_NavObs_0_3_3",
        "planDetour must LoadOnDemand WFP_NavObs_0_3_3")
    -- Verify path swings outside y in [95, 106] around x=110..112 and rejoins around x > 113
    local swungAround = false
    for _, wp in ipairs(wps) do
        assert(not grid.isBlockedWorld(wp.worldX, wp.worldY), "detour waypoint must not sit in blocked cell")
        if wp.worldX >= 108 and wp.worldX <= 115 and (wp.worldY < 95 or wp.worldY > 106) then
            swungAround = true
        end
    end
    assert(swungAround, "detour must swing around the RLE-decoded wall")
    assert(rejoinPt.worldX > 113, "rejoinPt must lie ahead of the wall along clipped Guidance segment")
end

-- =========================================================================
-- Test 3: Bounded LRU (MAX_REGIONS=2, MAX_CHUNKS=8) & Session Re-entry
-- =========================================================================
do
    -- Region A: 0:3:4 (ty=32..39 -> wx < 0). Put wall at wx = -100, wy = 100 (tx=31, ty=32, rx=3, ry=4).
    -- Region B: 0:3:5 (ty=40..47). Put wall at wx = -4400, wy = 100 (tx=31, ty=40, rx=3, ry=5).
    -- Region C: 0:3:6 (ty=48..55). Put wall at wx = -8600, wy = 100 (tx=31, ty=48, rx=3, ry=6).
    local grid = makeBlockedGrid()
    local function addWallAt(wx0, wy0)
        for dx = 9, 11 do
            for dy = -5, 5 do
                grid.blockWorld(wx0 + dx, wy0 + dy)
            end
        end
    end
    local ax, ay = -100.5, 100.5
    local bx, by = -4400.5, 100.5
    local cx, cy = -8600.5, 100.5
    addWallAt(ax, ay)
    addWallAt(bx, by)
    addWallAt(cx, cy)

    local ca, cb, cc = worldToCell(ax, ay), worldToCell(bx, by), worldToCell(cx, cy)
    assert(ca.rx == 3 and ca.ry == 4)
    assert(cb.rx == 3 and cb.ry == 5)
    assert(cc.rx == 3 and cc.ry == 6)

    for _, c in ipairs({ ca, cb, cc }) do
        local p = grid.buildPackLoader(0, c.rx, c.ry)
        env.setPackLoader(p, grid.regions[p])
    end

    -- Load A, then B, then C (evicts A from MAX_REGIONS=2 cache), then re-enter A.
    local ra1 = OBS.planDetour(0, ax, ay, 0, guidanceLine(ax, ay, ax + 100, ay), 1)
    extractWaypoints(ra1)
    local rb1 = OBS.planDetour(0, bx, by, 0, guidanceLine(bx, by, bx + 100, by), 1)
    extractWaypoints(rb1)
    local rc1 = OBS.planDetour(0, cx, cy, 0, guidanceLine(cx, cy, cx + 100, cy), 1)
    extractWaypoints(rc1)

    -- Re-entering A: C_AddOns.LoadAddOn is now a no-op (IsAddOnLoaded==true), yet A's obstacles must still be found!
    local ra2 = OBS.planDetour(0, ax, ay, 0, guidanceLine(ax, ay, ax + 100, ay), 1)
    local wpsA2 = extractWaypoints(ra2)
    local avoided = false
    for _, wp in ipairs(wpsA2) do
        if wp.worldX >= ax + 8 and wp.worldX <= ax + 13 and math.abs(wp.worldY - ay) > 4.5 then
            avoided = true
        end
    end
    assert(avoided, "session re-entry into evicted region A must still reconstruct index from WFP_NavObsData")

    -- Exercise > 8 micro-chunks (MAX_CHUNKS = 8) inside 0:3:4 and re-visit first chunk
    local gChunks = makeBlockedGrid()
    for i = 0, 9 do
        local px = -100.5 - i * 70.0 -- crosses 64-cell (66.67 yd) micro-chunk boundaries
        for dy = -3, 3 do
            gChunks.blockWorld(px + 8, 100.5 + dy)
        end
    end
    local p34 = gChunks.buildPackLoader(0, 3, 4)
    -- Update WFP_NavObsData["0:3:4"] directly for this synthetic chunk eviction test
    gChunks.regions[p34]()
    for i = 0, 9 do
        local px = -100.5 - i * 70.0
        local r = OBS.planDetour(0, px, 100.5, 0, guidanceLine(px, 100.5, px + 80, 100.5), 1)
        extractWaypoints(r)
    end
    local rBack = OBS.planDetour(0, -100.5, 100.5, 0, guidanceLine(-100.5, 100.5, -20.5, 100.5), 1)
    local wpsBack = extractWaypoints(rBack)
    for _, wp in ipairs(wpsBack) do
        assert(not gChunks.isBlockedWorld(wp.worldX, wp.worldY), "re-visiting evicted micro-chunk must still avoid obstacles")
    end
end

-- =========================================================================
-- Test 4: Blocked start cell escape, stampContact, no diagonal corner-cutting
-- =========================================================================
do
    local grid = makeBlockedGrid()
    local sx, sy = 200.5, 200.5
    local cs = worldToCell(sx, sy)
    -- Block the player's own start cell!
    grid.blockGrid(cs.gx, cs.gy)
    -- And place a diagonal corner-cutting trap ahead: block (gx+2, gy) and (gx+1, gy+1)
    grid.blockGrid(cs.gx + 2, cs.gy)
    grid.blockGrid(cs.gx + 1, cs.gy + 1)
    -- Update WFP_NavObsData["0:3:3"]
    local p = grid.buildPackLoader(0, 3, 3)
    grid.regions[p]()

    local res = OBS.planDetour(0, sx, sy, 0, guidanceLine(sx, sy, sx + 90, sy), 1)
    local wps = extractWaypoints(res)
    -- Verify no waypoint (after start) lands in blocked cells, and no segment cuts through the diagonal pinch
    for i = 2, #wps do
        assert(not grid.isBlockedWorld(wps[i].worldX, wps[i].worldY), "detour waypoint must be passable")
    end
    -- Check that no segment connects (gx+1, gy) directly to (gx+2, gy+1) across the pinch
    for i = 1, #wps - 1 do
        local a, b = worldToCell(wps[i].worldX, wps[i].worldY), worldToCell(wps[i + 1].worldX, wps[i + 1].worldY)
        local crossPinch = (a.gx == cs.gx + 1 and a.gy == cs.gy and b.gx == cs.gx + 2 and b.gy == cs.gy + 1)
            or (b.gx == cs.gx + 1 and b.gy == cs.gy and a.gx == cs.gx + 2 and a.gy == cs.gy + 1)
        assert(not crossPinch, "Octile A* must not corner-cut diagonally between blocked cardinal neighbors")
    end

    -- stampContact on an empty region must still plan a detour around the stamped contact ahead
    WFP_NavObsData["0:3:3"] = {}
    OBS.stampContact(0, 250.5, 250.5, 0, 1.3)
    local resContact = OBS.planDetour(0, 250.5, 250.5, 0, guidanceLine(250.5, 250.5, 340.5, 250.5), 1)
    local wpsContact = extractWaypoints(resContact)
    local deviates = false
    for _, wp in ipairs(wpsContact) do
        if math.abs(wp.worldY - 250.5) >= 1.0 then
            deviates = true
        end
    end
    assert(deviates, "stampContact ahead along facing must cause planDetour to route around contact")
end

-- =========================================================================
-- Test 5: Navigation.lua detour state machine & stall/rejoin/debounce race
-- =========================================================================
do
    -- Fresh environment for closed-loop Navigation.lua simulation
    local sim = createMockEnv()
    local grid = makeBlockedGrid()
    -- Wall at x in [110, 112], y in [95, 106]
    for wx = 110.0, 112.5, 0.5 do
        for wy = 95.0, 106.0, 0.5 do
            grid.blockWorld(wx, wy)
        end
    end
    local packName = grid.buildPackLoader(0, 3, 3)
    sim.setPackLoader(packName, grid.regions[packName])

    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Geometry.lua")
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Obstacles.lua")
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")

    local goalX, goalY = 220.5, 100.5
    local route = guidanceLine(90.5, 100.5, goalX, goalY)
    sim.setGuidance(route)
    sim.setJourney({ legs = { { mode = "walk", yards = 130, to = { worldX = goalX, worldY = goalY, level = 1 } } } })
    sim.setPos(90.5, 100.5, 0)
    sim.setSpeed(7.0)
    sim.setPlayerMoving(true)

    -- 5a. Start follow from x=90.5, cruise > 2.0s (past Geometry.followAbort's 2s speedLow grace) until hitting the wall at x=109.5
    WFP_NavAssist_Toggle()
    assert(sim.frame("WFP_NavigationAssistHUD"):IsShown(), "HUD must show when starting follow")

    local stalledAtWall = false
    for _ = 1, 100 do
        sim.step(0.04)
        local x, y, f = sim.getPos()
        if sim.getAutorun() then
            local nx = x + math.cos(f) * 7.0 * 0.04
            local ny = y + math.sin(f) * 7.0 * 0.04
            if nx >= 109.5 and nx <= 113.0 and ny >= 95.0 and ny <= 106.0 then
                stalledAtWall = true
                sim.setSpeed(0.0)
            else
                sim.setPos(nx, ny, f)
                sim.setSpeed(7.0)
            end
        end
        if stalledAtWall then break end
    end
    assert(stalledAtWall, "character must reach the wall")
    assert(#sim.getLoadCalls() == 0, "LoadAddOn must NOT be called before stall")

    -- 5b. Test SPEED_LOW_DEBOUNCE_SEC (0.45) vs stuckProbeSec (0.65) when IsPlayerMoving() == nil
    sim.setPlayerMoving(nil)
    sim.setSpeed(0.0)
    for _ = 1, 13 do -- 0.52s > SPEED_LOW_DEBOUNCE_SEC (0.45s), < stuckProbeSec (0.65s)
        sim.step(0.04)
        assert(sim.frame("WFP_NavigationAssistHUD"):IsShown(),
            "must NOT abort on speedLow at 0.52s when IsPlayerMoving() is nil")
    end

    -- 5c. Continue stalling past stuckProbeSec -> triggers LoadAddOn + planDetour
    local detourLoaded = false
    sim.resetJumpCount()
    for _ = 1, 15 do
        sim.step(0.04)
        if #sim.getLoadCalls() > 0 then
            detourLoaded = true
            break
        end
    end
    assert(detourLoaded, "stall past stuckProbeSec must load WFP_NavObs_0_3_3 and trigger detour")

    -- 5d. Follow detour around wall without unstuck jumping and rejoin Guidance()
    local rejoined = false
    local detourClearedWall = false
    for _ = 1, 200 do
        sim.step(0.04)
        local x, y, f = sim.getPos()
        local k = sim.getLastStripKind()
        if k == 3 then
            f = f + math.rad(180) * 0.04
        elseif k == 4 then
            f = f - math.rad(180) * 0.04
        end
        sim.setPos(x, y, f)
        if sim.getAutorun() then
            local nx = x + math.cos(f) * 7.0 * 0.04
            local ny = y + math.sin(f) * 7.0 * 0.04
            if not grid.isBlockedWorld(nx, ny) then
                sim.setPos(nx, ny, f)
                sim.setSpeed(7.0)
                if nx > 113.0 then detourClearedWall = true end
                if nx > 122.0 and math.abs(ny - 100.5) < 4.0 then
                    rejoined = true
                    break
                end
            else
                sim.setSpeed(0.0)
            end
        end
    end
    assert(detourClearedWall, "detour steering must navigate past the wall (x > 113)")
    assert(rejoined, "navigation must rejoin Guidance() corridor after clearing wall")
    assert(sim.getJumpCount() == 0, "updateUnstuck jumps must remain suspended while detour succeeds")

    -- =====================================================================
    -- Test 6: HUD Auto-Hide across all stop paths & manual toggle preserved
    -- =====================================================================
    local hud = sim.frame("WFP_NavigationAssistHUD")
    local function startFromIdle()
        sim.setDead(false)
        sim.setActive(true)
        sim.setPos(130.5, 100.5, 0)
        sim.setSpeed(7.0)
        sim.setAutorun(false)
        WFP_NavAssist_Toggle()
        sim.step(0.04)
        assert(hud:IsShown(), "HUD must show on startFollow")
    end

    -- 6a. onToggle stop
    WFP_NavAssist_Toggle()
    assert(not hud:IsShown(), "HUD must auto-hide on onToggle stop")

    -- 6b. Stop button ("停止")
    startFromIdle()
    local stopBtn = assert(sim.findButton("停止"), "停止 button must exist")
    stopBtn.scripts.OnClick()
    assert(not hud:IsShown(), "HUD must auto-hide on Stop button")

    -- 6c. Close button ("X" -> WFP_NavigationAssistClose)
    startFromIdle()
    local closeBtn = assert(sim.frame("WFP_NavigationAssistClose"), "Close button must exist")
    closeBtn.scripts.OnClick()
    assert(not hud:IsShown(), "HUD must auto-hide on Close button")

    -- 6d. /wfpnav stop
    startFromIdle()
    SlashCmdList.WFPNAV("stop")
    assert(not hud:IsShown(), "HUD must auto-hide on /wfpnav stop")

    -- 6e. Arrival (goal <= ARRIVE_YD)
    startFromIdle()
    sim.setPos(goalX - 5.0, goalY, 0)
    sim.step(0.04)
    assert(not hud:IsShown(), "HUD must auto-hide on arrival")

    -- 6f. PLAYER_DEAD event
    startFromIdle()
    sim.fireEvent("PLAYER_DEAD")
    assert(not hud:IsShown(), "HUD must auto-hide on PLAYER_DEAD")

    -- 6g. Manual standby HUD toggle via minimap left-click & /wfpnav on
    local mm = assert(sim.frame("WFP_NavAssistMinimapButton"), "Minimap button must exist")
    assert(not hud:IsShown())
    mm.scripts.OnClick(mm, "LeftButton")
    assert(hud:IsShown(), "Minimap left-click must open standby HUD")
    mm.scripts.OnClick(mm, "LeftButton")
    assert(not hud:IsShown(), "Minimap left-click again must hide standby HUD")
    SlashCmdList.WFPNAV("on")
    assert(hud:IsShown(), "/wfpnav on must open standby HUD")
    SlashCmdList.WFPNAV("off")
    assert(not hud:IsShown(), "/wfpnav off must hide HUD")
end

-- =========================================================================
-- Test 7: Concave V-corner apex escape when start + 4 cardinal neighbors are blocked
-- =========================================================================
do
    OBS.resetCaches()
    local grid = makeBlockedGrid()
    local sx, sy = 400.5, 400.5
    local cs = worldToCell(sx, sy)
    -- Two thick walls converging forward (+X) to an apex at cs.gx + 2, cs.gy
    for t = 0, 7 do
        grid.blockGrid(cs.gx - 4 + t, cs.gy + 6 - t)
        grid.blockGrid(cs.gx - 3 + t, cs.gy + 6 - t)
        grid.blockGrid(cs.gx - 4 + t, cs.gy - 6 + t)
        grid.blockGrid(cs.gx - 3 + t, cs.gy - 6 + t)
    end
    -- Also block the start cell AND all 4 orthogonal neighbors inside the V vertex
    grid.blockGrid(cs.gx, cs.gy)
    grid.blockGrid(cs.gx + 1, cs.gy)
    grid.blockGrid(cs.gx - 1, cs.gy)
    grid.blockGrid(cs.gx, cs.gy + 1)
    grid.blockGrid(cs.gx, cs.gy - 1)
    local p = grid.buildPackLoader(0, cs.rx, cs.ry)
    grid.regions[p]()

    local g = guidanceLine(sx, sy, sx + 120, sy)
    local res, why = OBS.planDetour(0, sx, sy, 0, g, 1)
    assert(res ~= nil, "concave V-corner must plan an escape detour, got why=" .. tostring(why))
    local wps, rejoinPt = extractWaypoints(res)
    for i = 2, #wps do
        -- Inside ESCAPE_R (=3), steps may cross the adjacent blocked layer, then must stay clear
        local c = worldToCell(wps[i].worldX, wps[i].worldY)
        if math.max(math.abs(c.gx - cs.gx), math.abs(c.gy - cs.gy)) > 3 then
            assert(not grid.isBlockedWorld(wps[i].worldX, wps[i].worldY),
                "detour waypoint beyond escape radius must not sit in blocked cell")
        end
    end
    assert(not grid.isBlockedWorld(wps[#wps].worldX, wps[#wps].worldY),
        "rejoin waypoint must not sit in blocked cell")
    assert(rejoinPt.worldX > sx + 5, "rejoinPt must clear past the V-corner vertex")
end

-- =========================================================================
-- Test 8: Wide steep-slope belt (partial edge detour + chained crossing via gap)
-- =========================================================================
do
    OBS.resetCaches()
    local grid = makeBlockedGrid()
    local sx, sy = 500.5, 500.5
    -- Perpendicular slope/wall at x in [514, 520], spanning y in [420, 543] (wider than 64x64 window),
    -- with the passable gap ~45 yd sideways at y >= 544.
    for wx = 514.0, 520.5, 0.5 do
        for wy = 420.0, 543.5, 0.5 do
            grid.blockWorld(wx, wy)
        end
    end
    local c = worldToCell(sx, sy)
    local p = grid.buildPackLoader(0, c.rx, c.ry)
    grid.regions[p]()

    local g = guidanceLine(sx, sy, sx + 150, sy)
    local plan1, why1 = OBS.planDetour(0, sx, sy, 0, g, 1, { stamp = false })
    assert(plan1 ~= nil, "wide steep slope must produce partial boundary detour, got why=" .. tostring(why1))
    assert(plan1.partial == true, "first plan across wider-than-window slope must set plan.partial=true")
    local lateral = math.abs(plan1.rejoinPt.worldY - sy)
    assert(lateral >= 20, "partial detour endpoint must shift laterally >= 20 yd, got " .. tostring(lateral))

    local plan2, why2 = OBS.planDetour(0, plan1.rejoinPt.worldX, plan1.rejoinPt.worldY, math.pi / 2, g, 1, { stamp = false })
    assert(plan2 ~= nil, "chained plan from partial endpoint must find the gap, got why=" .. tostring(why2))
    assert(plan2.rejoinPt.worldX >= 522, "chained detour must pass through gap across slope, got x=" .. tostring(plan2.rejoinPt.worldX))
end

-- =========================================================================
-- Test 9: Region LoadAddOn retry after cooldown (>5s)
-- =========================================================================
do
    OBS.resetCaches()
    WFP_NavObsData = {}
    local retryEnv = createMockEnv()
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Geometry.lua")
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Obstacles.lua")
    local R_OBS = assert(WFP_NavObstacles)

    local grid = makeBlockedGrid()
    for dy = -4, 4 do grid.blockWorld(110.5, 100.5 + dy) end
    local c = worldToCell(100.5, 100.5)
    local packName = grid.buildPackLoader(0, c.rx, c.ry)
    -- Initially omit pack loader so LoadAddOn fails
    local pFail, whyFail = R_OBS.planDetour(0, 100.5, 100.5, 0, guidanceLine(100.5, 100.5, 200.5, 100.5), 1, { stamp = false })
    assert(pFail == nil and whyFail == "noregion", "missing region must return nil, 'noregion'")

    -- Now make the pack available, advance clock > 5s, and retry
    retryEnv.setPackLoader(packName, grid.regions[packName])
    retryEnv.advanceTime(5.5)
    local pOk, whyOk = R_OBS.planDetour(0, 100.5, 100.5, 0, guidanceLine(100.5, 100.5, 200.5, 100.5), 1, { stamp = false })
    assert(pOk ~= nil, "region retry after >5s must load and succeed, got why=" .. tostring(whyOk))
    assert(#retryEnv.getLoadCalls() >= 2, "must re-invoke LoadAddOn after cooldown expires")
end

-- =========================================================================
-- Test 10: Wall-slide / +/-0.8 yd oscillation triggers LoadAddOn within ~2.5s
-- =========================================================================
do
    local oscEnv = createMockEnv()
    local grid = makeBlockedGrid()
    for dy = -5, 5 do grid.blockWorld(112.5, 100.5 + dy) end
    local packName = grid.buildPackLoader(0, 3, 3)
    oscEnv.setPackLoader(packName, grid.regions[packName])

    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Geometry.lua")
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Obstacles.lua")
    dofile("app/src/main/assets/bundled-addons/WFP_NavigationAssist/Navigation.lua")

    oscEnv.setGuidance(guidanceLine(100.5, 100.5, 220.5, 100.5))
    oscEnv.setJourney({ legs = { { mode = "walk", yards = 120, to = { worldX = 220.5, worldY = 100.5, level = 1 } } } })
    oscEnv.setPos(100.5, 100.5, 0)
    oscEnv.setSpeed(7.0)
    oscEnv.setPlayerMoving(true)

    WFP_NavAssist_Toggle()
    local loadedAtT = nil
    -- Oscillate +/-0.8 yd (1.6 yd peak-to-peak across Y) every ~0.32s with speed=7.0
    -- while making ~0 forward X progress -> resets movedYd>=1.10 anchor yet triggers UNSTUCK_SLIDE
    for tick = 1, 70 do
        local phase = tick % 16
        local yOff = (phase < 8) and 0.8 or -0.8
        oscEnv.setPos(100.5, 100.5 + yOff, 0)
        oscEnv.setSpeed(7.0)
        oscEnv.step(0.04)
        if #oscEnv.getLoadCalls() > 0 then
            loadedAtT = tick * 0.04
            break
        end
    end
    assert(loadedAtT ~= nil and loadedAtT <= 2.5,
        "oscillation/wall-slide must trigger LoadAddOn within 2.5s, got t=" .. tostring(loadedAtT))
end

realPrint("navigation_obstacles: PASS")
