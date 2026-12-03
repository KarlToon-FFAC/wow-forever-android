-- Gamepad Cursor Fix v1.5.0
-- For keypads with an analog stick (HORI, Azeron, etc.) that WoW detects as
-- a gamepad. Keeps analog movement, but stops the gamepad cursor from
-- grabbing/centering the mouse, and makes Esc work while moving with the stick.
--
-- 1.5.0: two opt-in experiments against the "cursor hides and jumps to the
-- center after stick movement" client bug (/padfix look, /padfix restore),
-- two more cursor settings forced off, and a watch mode that looks for the
-- real gamepad center point instead of the middle of the screen.

local ADDON = ...

local FORCED = {
    GamePadEnable                  = "1", -- keep analog stick movement
    GamePadCursorAutoEnable        = "0",
    GamePadCursorOnLogin           = "0",
    GamePadCursorCentering         = "0",
    GamePadCursorCenteredEmulation = "0",
    GamePadCursorForTargeting      = "0",
    GamePadCursorAutoDisableSticks = "0", -- don't hide/move the cursor when the stick moves
    CursorFreelookCentering        = "0", -- don't center the cursor during mouselook
    CursorStickyCentering          = "0", -- give the cursor back where it was after mouselook
}

local DEFAULTS = {
    escFix  = true,
    look    = false, -- experiment: release the mouselook the stick leaves behind
    restore = false, -- experiment: put the cursor back after the game centers it
}

local getCVar = (C_CVar and C_CVar.GetCVar) or GetCVar
local setCVar = (C_CVar and C_CVar.SetCVar) or SetCVar

local db = DEFAULTS -- replaced by the saved settings at login

local function inCombat()
    return InCombatLockdown and InCombatLockdown()
end

local function say(msg)
    DEFAULT_CHAT_FRAME:AddMessage("|cff66ccffGamepadCursorFix:|r " .. msg)
end

local function onOff(v) return v and "|cff00ff00ON|r" or "OFF" end

-- Cursor fix ---------------------------------------------------------------

local pending = false

local function releaseCursor()
    -- Only hand the mouse back if the gamepad actually took it: calling this
    -- when it's already off can itself snap the cursor to the center.
    if SetGamePadCursorControl and IsGamePadCursorControlEnabled
       and IsGamePadCursorControlEnabled() then
        pcall(SetGamePadCursorControl, false)
    end
end

local function apply()
    if inCombat() then
        pending = true
        return
    end
    pending = false
    for name, wanted in pairs(FORCED) do
        local ok, current = pcall(getCVar, name)
        if ok and current ~= nil and tostring(current) ~= wanted then
            pcall(setCVar, name, wanted)
        end
    end
    releaseCursor()
end

local events = CreateFrame("Frame")
for _, event in ipairs({ "PLAYER_LOGIN", "PLAYER_ENTERING_WORLD", "PLAYER_REGEN_ENABLED",
                         "CVAR_UPDATE", "GAME_PAD_ACTIVE_CHANGED", "GAME_PAD_CONNECTED",
                         "ADDON_ACTION_FORBIDDEN", "ADDON_ACTION_BLOCKED" }) do
    pcall(events.RegisterEvent, events, event)
end

events:SetScript("OnEvent", function(_, event, arg1, arg2)
    if event == "PLAYER_LOGIN" then
        GamepadCursorFixDB = GamepadCursorFixDB or {}
        db = GamepadCursorFixDB
        for k, v in pairs(DEFAULTS) do
            if db[k] == nil then db[k] = v end
        end
        apply()
    elseif event == "PLAYER_REGEN_ENABLED" then
        if pending then apply() end
    elseif event == "CVAR_UPDATE" then
        if arg1 == nil or FORCED[arg1] then apply() end
    elseif event == "GAME_PAD_ACTIVE_CHANGED" then
        releaseCursor()
    elseif event == "ADDON_ACTION_FORBIDDEN" or event == "ADDON_ACTION_BLOCKED" then
        -- The game refused one of the experiments: switch it off so it only happens once.
        if arg1 == ADDON and (db.look or db.restore) then
            local what = tostring(arg2)
            if what:find("Mouselook") then db.look = false
            elseif what:find("SetCursorPosition") then db.restore = false
            else db.look, db.restore = false, false end
            say("the game blocked " .. what .. ", so I turned that experiment off.")
        end
    else
        apply()
    end
end)

-- Esc fix ------------------------------------------------------------------
-- While the stick is moving, WoW can drop Esc presses. If one is dropped,
-- do what Esc should have done. Off in combat and while typing.

local menuHandled = false
hooksecurefunc("ToggleGameMenu", function() menuHandled = true end)

local keys = CreateFrame("Frame")
keys:SetScript("OnKeyDown", function(_, key)
    if key ~= "ESCAPE" then return end
    menuHandled = false
    local typing = GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus()
    C_Timer.After(0, function()
        if not menuHandled and not typing and not inCombat() and db.escFix then
            ToggleGameMenu()
        end
    end)
end)

-- Only listen if keys are guaranteed to pass through to the game.
local listening = false
if keys.SetPropagateKeyboardInput and pcall(keys.SetPropagateKeyboardInput, keys, true)
   and (not keys.GetPropagateKeyboardInput or keys:GetPropagateKeyboardInput()) then
    keys:EnableKeyboard(true)
    listening = true
else
    keys:Hide()
end

-- Cursor tracker -------------------------------------------------------------
-- Runs every frame. It does three jobs:
--   1. /padfix look    - if the stick left the game stuck in mouselook (camera
--                        mode with a hidden cursor) and no mouse button is
--                        held, end the mouselook.
--   2. /padfix restore - notice the cursor being parked at the gamepad center
--                        point and, when the mouse takes over again, move it
--                        back to where it was.
--   3. /padfix watch   - report what was going on when either thing happens.

local watching = false
local lastPadActive, lastPadChange = nil, 0
local lastCVar, lastCVarTime = nil, 0

local watchEvents = CreateFrame("Frame")
pcall(watchEvents.RegisterEvent, watchEvents, "GAME_PAD_ACTIVE_CHANGED")
watchEvents:RegisterEvent("CVAR_UPDATE")
watchEvents:SetScript("OnEvent", function(_, event, a1, a2)
    if event == "GAME_PAD_ACTIVE_CHANGED" then
        lastPadActive, lastPadChange = a1, GetTime()
    else
        lastCVar, lastCVarTime = tostring(a1) .. "=" .. tostring(a2), GetTime()
    end
end)

local function call(fn)
    if not fn then return "n/a" end
    local ok, v = pcall(fn)
    return ok and tostring(v) or "error"
end

local function focusName()
    local f
    if GetMouseFoci then f = GetMouseFoci()[1] elseif GetMouseFocus then f = GetMouseFocus() end
    if not f then return "none" end
    if f == WorldFrame then return "game world" end
    return (f.GetName and f:GetName()) or "unnamed frame"
end

local function report(headline)
    local now = GetTime()
    say("|cffff4444" .. headline .. "|r")
    say("Under cursor: " .. focusName() ..
        (UnitExists("mouseover") and (" (mouseover: " .. (UnitName("mouseover") or "?") .. ")") or ""))
    say("Mouselook: " .. call(IsMouselooking) ..
        ", gamepad cursor: " .. call(IsGamePadCursorControlEnabled) ..
        ", free look: " .. call(IsGamePadFreelookEnabled) ..
        ", using gamepad: " .. call(IsUsingGamepad) ..
        ", using mouse: " .. call(IsUsingMouse) ..
        ", combat: " .. tostring(InCombatLockdown()))
    if lastPadActive ~= nil then
        say(string.format("Gamepad active=%s, changed %.1fs ago", tostring(lastPadActive), now - lastPadChange))
    end
    if lastCVar and now - lastCVarTime < 5 then
        say(string.format("Setting changed %.1fs ago: %s", now - lastCVarTime, lastCVar))
    end
end

local function screenSize()
    local s = UIParent:GetEffectiveScale()
    return UIParent:GetWidth() * s, UIParent:GetHeight() * s
end

-- The gamepad "center" is not the middle of the screen: its height comes from
-- the CursorCenteredYPos setting (0.6 by default). Check both spots.
local centerY, centerYAt = 0.5, -100
local function nearCenter(x, y)
    local now = GetTime()
    if now - centerYAt > 2 then
        local ok, v = pcall(getCVar, "CursorCenteredYPos")
        centerY, centerYAt = (ok and tonumber(v)) or 0.5, now
    end
    local w, h = screenSize()
    local cx = w / 2
    if math.abs(x - cx) > 3 then return false end
    if math.abs(y - h * centerY) <= 3 then return true, cx, h * centerY end
    if math.abs(y - h * 0.5) <= 3 then return true, cx, h * 0.5 end
    return false
end

-- Moving the cursor back. Nothing documents which coordinates
-- SetCursorPosition expects, so try the likely ones and keep what works.
local MODES = {
    function(x, y, w, h) return x, y end,             -- same as GetCursorPosition
    function(x, y, w, h) return x / w, y / h end,     -- 0-1, from the bottom left
    function(x, y, w, h) return x, h - y end,         -- pixels, from the top left
    function(x, y, w, h) return x / w, 1 - y / h end, -- 0-1, from the top left
}
local verify -- { x, y, mode } of the move made on the previous frame

local function moveCursor(tx, ty, mode)
    local w, h = screenSize()
    tx = math.max(1, math.min(w - 1, tx))
    ty = math.max(1, math.min(h - 1, ty))
    mode = mode or db.restoreMode or 1
    pcall(SetCursorPosition, MODES[mode](tx, ty, w, h))
    verify = { x = tx, y = ty, mode = mode }
end

local function checkMove(x, y)
    local v = verify
    verify = nil
    local w, h = screenSize()
    if math.abs(x - v.x) + math.abs(y - v.y) <= 100 then
        -- Only remember the mode when a wrong one would have been obvious.
        if math.abs(h - 2 * v.y) > 250 and v.x > 150 and v.y > 150 then db.restoreMode = v.mode end
        if watching then say("Cursor put back (method " .. v.mode .. ").") end
    elseif db.restoreMode == nil and v.mode < #MODES then
        moveCursor(v.x, v.y, v.mode + 1)
    else
        db.restore, db.restoreMode = false, nil
        say("couldn't move the cursor back (the game re-centered it, or doesn't let addons do this). Turned |cffffff00/padfix restore|r off.")
    end
end

local prevX, prevY
local snapFrom, snapAt, snapCX, snapCY
local lastJumpReport = 0

local tracker = CreateFrame("Frame")
tracker:SetScript("OnUpdate", function()
    if not (db.look or db.restore or watching) then return end

    -- 1. Stuck mouselook
    if db.look and IsMouselooking and IsMouselooking()
       and not IsMouseButtonDown("LeftButton") and not IsMouseButtonDown("RightButton") then
        if watching then report("Stuck mouselook released.") end
        MouselookStop()
    end

    local x, y = GetCursorPosition()
    if verify then
        checkMove(x, y)
        x, y = GetCursorPosition()
        prevX, prevY = nil, nil
    end

    -- 2. Cursor parked at the center
    if prevX then
        local jump = math.abs(x - prevX) + math.abs(y - prevY)
        local atCenter, cx, cy = nearCenter(x, y)
        if snapFrom then
            if not atCenter then
                -- The mouse has taken over again. A real mouse flick doesn't sit
                -- on the exact center point, so require a short stay there.
                local stayed = GetTime() - snapAt
                local fromX, fromY = snapFrom.x, snapFrom.y
                local offX, offY = x - snapCX, y - snapCY
                snapFrom = nil
                if stayed >= 0.15 then
                    if watching then report(string.format("Cursor came back at the center after %.1fs.", stayed)) end
                    if db.restore and SetCursorPosition then
                        moveCursor(fromX + offX, fromY + offY)
                    end
                end
            end
        elseif atCenter and jump > 60 then
            snapFrom, snapAt, snapCX, snapCY = { x = prevX, y = prevY }, GetTime(), cx, cy
            if watching then report("Cursor snapped to the center!") end
        elseif watching and jump > 400 and GetTime() - lastJumpReport > 2
               and not IsMouseButtonDown("LeftButton") and not IsMouseButtonDown("RightButton") then
            lastJumpReport = GetTime()
            local w, h = screenSize()
            report(string.format("Cursor jumped to %d%%, %d%% of the screen in one frame.", x / w * 100, y / h * 100))
        end
    end
    prevX, prevY = x, y
end)

-- Known setting names, used when the game can't list its settings itself
-- (WoW Forever doesn't have C_Console.GetAllCommands).
local KNOWN_SETTINGS = {
    "GamePadEnable", "GamePadAnalogMovement", "GamePadSingleActiveID", "GamePadOverlapMouseMs",
    "GamePadCursorAutoEnable", "GamePadCursorOnLogin", "GamePadCursorCentering",
    "GamePadCursorCenteredEmulation", "GamePadCursorForTargeting",
    "GamePadCursorAutoDisableSticks", "GamePadCursorAutoDisableJump",
    "GamePadCursorLeftClick", "GamePadCursorRightClick", "GamePadTouchCursorEnable",
    "GamePadCursorPushCamera",
    "GamePadFaceMovementMaxAngle", "GamePadFaceMovementMaxAngleCombat",
    "GamePadCameraYawSpeed", "GamePadCameraPitchSpeed",
    "GamePadEmulateShift", "GamePadEmulateCtrl", "GamePadEmulateAlt", "GamePadEmulateEsc",
    "CursorFreelookCentering", "CursorStickyCentering", "CursorCenteredYPos",
    "CursorFreelookStartDelta", "MouseUseLazyRepositioning", "rawMouseEnable",
    "SoftTargetInteract", "SoftTargetInteractArc", "SoftTargetInteractRange",
    "SoftTargetEnemy", "SoftTargetFriend", "SoftTargetTooltipInteract",
    "SoftTargetIconInteract", "SoftTargetIconGameObject",
}

local function listCursorSettings()
    local names = {}
    local all = (C_Console and C_Console.GetAllCommands) or ConsoleGetAllCommands
    if all then
        for _, c in ipairs(all()) do
            local n = c.command and c.command:lower()
            if n and (n:find("cursor") or n:find("gamepad") or n:find("softtarget") or n:find("mouse")) then
                names[#names + 1] = c.command
            end
        end
    else
        names = KNOWN_SETTINGS
    end
    local found = 0
    for _, n in ipairs(names) do
        local ok, v = pcall(getCVar, n)
        if ok and v ~= nil then
            say(n .. " = " .. tostring(v))
            found = found + 1
        end
    end
    say(found .. " settings found.")
end

-- What this game client offers (/padfix probe)
local function probe()
    local function has(name, fn) return name .. (fn and " |cff00ff00yes|r" or " |cffff4444no|r") end
    say("Game functions: " .. has("SetCursorPosition", SetCursorPosition) .. ", " ..
        has("MouselookStop", MouselookStop) .. ", " .. has("SetGamePadFreeLook", SetGamePadFreeLook) .. ", " ..
        has("IsUsingGamepad", IsUsingGamepad) .. ", " ..
        has("SetAllowHoverEventsWithFreeLook", C_GamePad and C_GamePad.SetAllowHoverEventsWithFreeLook))
    say("Right now: mouselook " .. call(IsMouselooking) .. ", gamepad cursor " .. call(IsGamePadCursorControlEnabled) ..
        ", free look " .. call(IsGamePadFreelookEnabled) .. ", using gamepad " .. call(IsUsingGamepad) ..
        ", using mouse " .. call(IsUsingMouse))
    local x, y = GetCursorPosition()
    local w, h = screenSize()
    say(string.format("Cursor at %d, %d of %d x %d. Gamepad center height: %s.", x, y, w, h,
        call(function() return getCVar("CursorCenteredYPos") end)))
end

-- /padfix ------------------------------------------------------------------

SLASH_GAMEPADCURSORFIX1 = "/padfix"
SlashCmdList.GAMEPADCURSORFIX = function(msg)
    msg = (msg or ""):lower():match("^%s*(.-)%s*$")
    if msg == "watch" then
        watching = not watching
        prevX, prevY, snapFrom = nil, nil, nil
        say("Watch mode " .. (watching and "|cff00ff00ON|r: play normally; I'll report what the cursor does." or "OFF"))
    elseif msg == "list" then
        listCursorSettings()
    elseif msg == "probe" then
        probe()
    elseif msg == "esc" then
        db.escFix = not db.escFix
        say("Esc fix " .. onOff(db.escFix))
    elseif msg == "look" then
        if not (MouselookStop and IsMouselooking) then
            say("this game client doesn't have the mouselook functions, so this can't work.")
            return
        end
        db.look = not db.look
        say("Mouselook release (experiment) " .. onOff(db.look))
    elseif msg == "restore" then
        if not SetCursorPosition then
            say("this game client doesn't have SetCursorPosition, so this can't work.")
            return
        end
        db.restore = not db.restore
        db.restoreMode = nil
        prevX, prevY, snapFrom = nil, nil, nil
        say("Cursor restore (experiment) " .. onOff(db.restore))
    else
        apply()
        say("Cursor settings applied. Esc fix " .. onOff(db.escFix and listening) ..
            ", mouselook release " .. onOff(db.look) .. ", cursor restore " .. onOff(db.restore) .. ".")
        say("Commands: esc, look, restore, watch, probe, list")
    end
end
