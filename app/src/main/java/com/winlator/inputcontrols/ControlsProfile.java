package com.winlator.inputcontrols;

import android.content.Context;
import android.util.Log;
import android.util.AtomicFile;

import androidx.annotation.NonNull;

import com.winlator.core.FileUtils;
import com.winlator.widget.InputControlsView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

public class ControlsProfile implements Comparable<ControlsProfile> {
    public final int id;
    private String name;
    private float cursorSpeed = 1.0f;
    private final ArrayList<ControlElement> elements = new ArrayList<>();
    private final ArrayList<ExternalController> controllers = new ArrayList<>();
    private final ArrayList<RadialMenu> radialMenus = new ArrayList<>();
    private final List<ControlElement> immutableElements = Collections.unmodifiableList(elements);
    private boolean elementsLoaded = false;
    private boolean controllersLoaded = false;
    private boolean radialMenusLoaded = false;
    private String defaultRadialMenuId;
    private boolean virtualGamepad = false;
    private final Context context;
    private GamepadState gamepadState;

    public ControlsProfile(Context context, int id) {
        this.context = context;
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public float getCursorSpeed() {
        return cursorSpeed;
    }

    public void setCursorSpeed(float cursorSpeed) {
        this.cursorSpeed = cursorSpeed;
    }

    public boolean isVirtualGamepad() {
        return virtualGamepad;
    }

    public void setVirtualGamepad(boolean isVirtualGamepad) {
        virtualGamepad = isVirtualGamepad;
    }

    public GamepadState getGamepadState() {
        if (gamepadState == null) gamepadState = new GamepadState();
        return gamepadState;
    }

    public ExternalController addController(String id) {
        ExternalController controller = getController(id);
        if (controller == null) {
            controller = new ExternalController();
            controller.setId(id);
            controller.setName("Physical Controller");
            controllers.add(controller);
        }
        controllersLoaded = true;
        return controller;
    }

    public void removeController(ExternalController controller) {
        if (!controllersLoaded) loadControllers();
        controllers.remove(controller);
    }

    public ExternalController getController(String id) {
        if (!controllersLoaded) loadControllers();
        for (ExternalController controller : controllers) if (controller.getId().equals(id)) return controller;
        return null;
    }

    public ExternalController getController(int deviceId) {
        if (!controllersLoaded) loadControllers();

        // First try exact device ID match
        for (ExternalController controller : controllers) {
            if (controller.getDeviceId() == deviceId) return controller;
        }

        // Fall back to wildcard controller if no exact match
        for (ExternalController controller : controllers) {
            if (controller.getId().equals("*")) return controller;
        }

        return null;
    }

    public ArrayList<ExternalController> getControllers() {
        if (!controllersLoaded) loadControllers();
        return new ArrayList<>(controllers);
    }

    @NonNull
    @Override
    public String toString() {
        return name;
    }

    @Override
    public int compareTo(ControlsProfile o) {
        return Integer.compare(id, o.id);
    }

    public boolean isElementsLoaded() {
        return elementsLoaded;
    }

    private boolean editorDraft;

    /** Uses the original file for lazy reads while keeping editor autosaves in memory. */
    public ControlsProfile newEditorDraft() {
        ControlsProfile draft = new ControlsProfile(context, id);
        draft.name = name;
        draft.cursorSpeed = cursorSpeed;
        draft.editorDraft = true;
        return draft;
    }

    public void save() {
        if (!editorDraft) writeLayout(id, name);
    }

    public boolean commitLayout() {
        return writeLayout(id, name);
    }

    boolean writeLayout(int destinationId, String destinationName) {
        AtomicFile target = new AtomicFile(getProfileFile(context, destinationId));
        FileOutputStream stream = null;
        try {
            byte[] bytes = snapshot(destinationId, destinationName).toString().getBytes(StandardCharsets.UTF_8);
            stream = target.startWrite();
            stream.write(bytes);
            target.finishWrite(stream);
            app.gamenative.actionbar.ActionBarAddon.layoutSaved(context);
            return true;
        } catch (IOException | JSONException e) {
            if (stream != null) target.failWrite(stream);
            Log.e("ControlsProfile", "Cannot save layout " + destinationName, e);
            return false;
        }
    }

    private JSONObject snapshot(int destinationId, String destinationName) throws JSONException {
        File file = getProfileFile(context, id);
        JSONObject data = new JSONObject();
        data.put("id", destinationId);
        data.put("name", destinationName);
        data.put("cursorSpeed", Float.valueOf(cursorSpeed));

        JSONArray elementsJSONArray = new JSONArray();
        if (!elementsLoaded && file.isFile()) {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            elementsJSONArray = profileJSONObject.getJSONArray("elements");
        }
        else for (ControlElement element : elements) elementsJSONArray.put(element.toJSONObject());
        data.put("elements", elementsJSONArray);

        JSONArray controllersJSONArray = new JSONArray();
        if (!controllersLoaded && file.isFile()) {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            if (profileJSONObject.has("controllers")) controllersJSONArray = profileJSONObject.getJSONArray("controllers");
        }
        else {
            for (ExternalController controller : controllers) {
                JSONObject controllerJSONObject = controller.toJSONObject();
                if (controllerJSONObject != null) controllersJSONArray.put(controllerJSONObject);
            }
        }
        if (controllersJSONArray.length() > 0) data.put("controllers", controllersJSONArray);

        JSONArray radialMenusJSONArray = new JSONArray();
        if (!radialMenusLoaded && file.isFile()) {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            JSONArray storedRadialMenus = profileJSONObject.optJSONArray("radialMenus");
            if (storedRadialMenus != null) radialMenusJSONArray = storedRadialMenus;
            if (profileJSONObject.has("defaultRadialMenuId"))
                data.put("defaultRadialMenuId", profileJSONObject.getString("defaultRadialMenuId"));
        }
        else {
            if (!radialMenus.isEmpty()) data.put("defaultRadialMenuId", getDefaultRadialMenu().getId());
            for (RadialMenu menu : radialMenus) {
                JSONObject menuJSONObject = menu.toJSONObject();
                if (menuJSONObject != null) radialMenusJSONArray.put(menuJSONObject);
            }
        }
        if (radialMenusJSONArray.length() > 0) data.put("radialMenus", radialMenusJSONArray);

        return data;
    }

    public static File getProfileFile(Context context, int id) {
        return new File(InputControlsManager.getProfilesDir(context), "controls-"+id+".icp");
    }

    private final java.util.Map<String, List<ControlElement>> canvases = new java.util.HashMap<>();
    private boolean canvasIndexDirty = true;

    public List<ControlElement> canvasElements(String parentId) {
        if (canvasIndexDirty) {
            canvases.clear();
            for (ControlElement element : elements) {
                canvases.computeIfAbsent(element.getParentCanvasId(), k -> new ArrayList<>()).add(element);
            }
            canvasIndexDirty = false;
        }
        List<ControlElement> result = canvases.get(parentId);
        return result != null ? result : Collections.emptyList();
    }

    public void copyMenuChildren(ControlElement source, ControlElement target, InputControlsView view, int depth) {
        if (!source.isLayoutMenu() || depth > 2) return;
        target.createLayoutMenuId();
        for (ControlElement child : new ArrayList<>(canvasElements(source.getLayoutMenuId()))) {
            if (child.isLayoutMenu() && depth == 2) continue;
            ControlElement copy = child.copyForView(view);
            copy.setParentCanvasId(target.getLayoutMenuId());
            copyMenuChildren(child, copy, view, depth + 1);
            addElement(copy);
        }
    }

    public void addElement(ControlElement element) {
        elements.add(element);
        canvasIndexDirty = true;
        elementsLoaded = true;
    }

    public void removeElement(ControlElement element) {
        if (!elements.remove(element)) return;
        canvasIndexDirty = true;
        if (element.isLayoutMenu()) {
            for (ControlElement child : new ArrayList<>(canvasElements(element.getLayoutMenuId()))) removeElement(child);
        }
        elementsLoaded = true;
    }

    public List<ControlElement> getElements() {
        return immutableElements;
    }

    public RadialMenu getDefaultRadialMenu() {
        if (!radialMenusLoaded) loadRadialMenus();
        if (radialMenus.isEmpty()) {
            radialMenus.add(RadialMenu.createDefault());
            radialMenusLoaded = true;
        }
        return storedDefaultMenu();
    }

    private RadialMenu storedDefaultMenu() {
        for (RadialMenu menu : radialMenus) {
            if (menu.getId().equals(defaultRadialMenuId)) return menu;
        }
        return radialMenus.get(0);
    }

    public List<RadialMenu> getRadialMenus() {
        getDefaultRadialMenu();
        return Collections.unmodifiableList(radialMenus);
    }

    public RadialMenu getRadialMenu(String menuId) {
        RadialMenu defaultMenu = getDefaultRadialMenu();
        if (RadialMenu.DEFAULT_ID.equals(menuId)) return defaultMenu;
        for (RadialMenu menu : radialMenus) {
            if (menu.getId().equals(menuId)) return menu;
        }
        // A removed menu must never fire another menu's actions.
        return null;
    }

    public void setDefaultRadialMenu(RadialMenu menu) {
        int index = radialMenus.indexOf(getDefaultRadialMenu());
        RadialMenu replacement = menu != null ? menu : RadialMenu.createDefault();
        radialMenus.set(index, replacement);
        defaultRadialMenuId = replacement.getId();
        ensureDistinctMenuIds();
    }

    public void setRadialMenus(List<RadialMenu> menus) {
        setRadialMenus(menus, menus.isEmpty() ? RadialMenu.DEFAULT_ID : menus.get(0).getId());
    }

    public void setRadialMenus(List<RadialMenu> menus, String defaultId) {
        defaultRadialMenuId = defaultId;
        List<RadialMenu> replacement = new ArrayList<>(menus);
        radialMenus.clear();
        radialMenus.addAll(replacement);
        if (radialMenus.isEmpty()) radialMenus.add(RadialMenu.createDefault());
        ensureDistinctMenuIds();
        radialMenusLoaded = true;
    }

    /** Imported layouts can contain several older menus that all use the default ID. */
    private void ensureDistinctMenuIds() {
        if (radialMenus.size() < 2) return;
        HashSet<String> reserved = new HashSet<>();
        for (RadialMenu menu : radialMenus) reserved.add(menu.getId());
        HashSet<String> used = new HashSet<>();
        used.add(RadialMenu.DEFAULT_ID);
        RadialMenu defaultMenu = storedDefaultMenu();
        used.add(defaultMenu.getId());
        int suffix = 1;
        for (RadialMenu menu : radialMenus) {
            if (menu == defaultMenu) continue;
            if (used.add(menu.getId())) continue;
            String id;
            do { id = "menu-" + suffix++; } while (reserved.contains(id));
            menu.setId(id);
            used.add(id);
        }
    }

    public boolean isTemplate() {
        return name.toLowerCase(Locale.ENGLISH).contains("template");
    }

    public ArrayList<RadialMenu> loadRadialMenus() {
        radialMenus.clear();
        radialMenusLoaded = false;
        defaultRadialMenuId = null;

        File file = getProfileFile(context, id);
        if (!file.isFile()) {
            radialMenus.add(RadialMenu.createDefault());
            radialMenusLoaded = true;
            return radialMenus;
        }

        try {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            defaultRadialMenuId = profileJSONObject.optString("defaultRadialMenuId", "");
            JSONArray radialMenusJSONArray = profileJSONObject.optJSONArray("radialMenus");
            if (radialMenusJSONArray == null || radialMenusJSONArray.length() == 0) {
                radialMenus.add(RadialMenu.createDefault());
            }
            else {
                for (int i = 0; i < radialMenusJSONArray.length(); i++) {
                    JSONObject radialMenuJSONObject = radialMenusJSONArray.optJSONObject(i);
                    if (radialMenuJSONObject != null) radialMenus.add(RadialMenu.fromJSONObject(radialMenuJSONObject));
                }
                if (radialMenus.isEmpty()) radialMenus.add(RadialMenu.createDefault());
                ensureDistinctMenuIds();
            }
            radialMenusLoaded = true;
        }
        catch (JSONException e) {
            Log.e("ControlsProfile", "Failed to load radial menus for profile: " + name + " (ID: " + id + ")", e);
            radialMenus.add(RadialMenu.createDefault());
            radialMenusLoaded = true;
        }

        return radialMenus;
    }

    public ArrayList<ExternalController> loadControllers() {
        controllers.clear();
        controllersLoaded = false;

        File file = getProfileFile(context, id);
        Log.d("ControlsProfile", "Loading controllers for profile: " + name + " (ID: " + id + ") from " + file.getAbsolutePath());

        if (!file.isFile()) {
            Log.d("ControlsProfile", "Profile file does not exist: " + name);
            return controllers;
        }

        try {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            if (!profileJSONObject.has("controllers")) {
                Log.d("ControlsProfile", "No controllers section in profile: " + name);
                return controllers;
            }
            JSONArray controllersJSONArray = profileJSONObject.getJSONArray("controllers");
            for (int i = 0; i < controllersJSONArray.length(); i++) {
                JSONObject controllerJSONObject = controllersJSONArray.getJSONObject(i);
                String id = controllerJSONObject.getString("id");
                ExternalController controller = new ExternalController();
                controller.setId(id);
                controller.setName(controllerJSONObject.getString("name"));

                JSONArray controllerBindingsJSONArray = controllerJSONObject.getJSONArray("controllerBindings");
                for (int j = 0; j < controllerBindingsJSONArray.length(); j++) {
                    JSONObject controllerBindingJSONObject = controllerBindingsJSONArray.getJSONObject(j);
                    ExternalControllerBinding controllerBinding = new ExternalControllerBinding();
                    controllerBinding.setKeyCode(controllerBindingJSONObject.getInt("keyCode"));
                    if (controllerBindingJSONObject.has("bindings")) {
                        controllerBinding.setBindingCombo(BindingCombo.fromJsonValue(controllerBindingJSONObject));
                    }
                    else {
                        controllerBinding.setBinding(Binding.fromString(controllerBindingJSONObject.getString("binding")));
                    }
                    controller.addControllerBinding(controllerBinding);
                }
                controllers.add(controller);
            }
            controllersLoaded = true;
            Log.d("ControlsProfile", "Loaded " + controllers.size() + " controllers for profile: " + name);
        }
        catch (JSONException e) {
            Log.e("ControlsProfile", "Failed to load controllers for profile: " + name + " (ID: " + id + ")", e);
            e.printStackTrace();
        }
        return controllers;
    }

    public void loadElements(InputControlsView inputControlsView) {
        elements.clear();
        canvasIndexDirty = true;
        elementsLoaded = false;
        virtualGamepad = false;

        // Check if view has valid dimensions before loading
        if (inputControlsView.getMaxWidth() == 0 || inputControlsView.getMaxHeight() == 0) {
            Log.w("ControlsProfile", "Cannot load elements - view has no dimensions yet (width: " +
                inputControlsView.getWidth() + ", height: " + inputControlsView.getHeight() + ")");
            return;
        }

        File file = getProfileFile(context, id);
        Log.d("ControlsProfile", "Loading elements for profile: " + name + " (ID: " + id + ") from " + file.getAbsolutePath());

        if (!file.isFile()) {
            Log.d("ControlsProfile", "Profile file does not exist: " + name);
            return;
        }

        try {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            JSONArray elementsJSONArray = profileJSONObject.getJSONArray("elements");
            for (int i = 0; i < elementsJSONArray.length(); i++) {
                JSONObject elementJSONObject = elementsJSONArray.getJSONObject(i);
                ControlElement element = new ControlElement(inputControlsView);
                try {
                    element.setType(ControlElement.Type.valueOf(elementJSONObject.getString("type")));
                } catch (IllegalArgumentException e) {
                    Log.w("ControlsProfile", "Skipping element with unknown type: " + elementJSONObject.getString("type"));
                    continue;
                }
                JSONArray controlLayersArray = elementJSONObject.optJSONArray("controlLayers");
                if (controlLayersArray != null && controlLayersArray.length() > 0) {
                    java.util.EnumSet<ControlLayer> parsedLayers = java.util.EnumSet.noneOf(ControlLayer.class);
                    for (int j = 0; j < controlLayersArray.length(); j++) {
                        ControlLayer parsedLayer = ControlLayer.fromProfile(controlLayersArray.optString(j), null);
                        if (parsedLayer != null) parsedLayers.add(parsedLayer);
                    }
                    if (!parsedLayers.isEmpty()) {
                        element.setControlLayers(parsedLayers);
                    } else {
                        element.setControlLayer(ControlLayer.fromProfile(elementJSONObject.optString("controlLayer"), ControlLayer.SHARED));
                    }
                } else {
                    element.setControlLayer(ControlLayer.fromProfile(elementJSONObject.optString("controlLayer"), ControlLayer.SHARED));
                }
                element.setModeShiftTarget(ControlLayer.fromProfile(elementJSONObject.optString("modeShiftTarget"), ControlLayer.A));
                if (elementJSONObject.has("lookThrough")) {
                    element.setLookThroughSetting(elementJSONObject.getBoolean("lookThrough"));
                }
                else {
                    element.setLookThroughSetting(null);
                }
                element.readCanvas(elementJSONObject);
                element.setShape(ControlElement.Shape.valueOf(elementJSONObject.getString("shape")));
                element.setToggleSwitch(elementJSONObject.getBoolean("toggleSwitch"));
                element.setX((int)(elementJSONObject.getDouble("x") * inputControlsView.getMaxWidth()));
                if (element.getParentCanvasId().isEmpty()) {
                    element.setY(inputControlsView.fromLayoutY(elementJSONObject.getDouble("y")));
                } else {
                    element.setY((int)(elementJSONObject.getDouble("y") * inputControlsView.getMaxHeight()));
                }
                element.setScale((float)elementJSONObject.getDouble("scale"));
                element.setText(elementJSONObject.getString("text"));
                element.setIconId(elementJSONObject.getInt("iconId"));
                element.setActivateOnRelease(elementJSONObject.optBoolean("activateOnRelease", false));
                element.setAutoRepeatEnabled(elementJSONObject.optBoolean("autoRepeat", false));
                element.setAutoRepeatLockMode(ControlElement.AutoRepeatLockMode.fromJson(elementJSONObject.optString("autoRepeatLockMode", "")));
                element.setAutoRepeatIntervalMs(elementJSONObject.optInt("autoRepeatIntervalMs", ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS));
                element.setActionBarSlot(elementJSONObject.optInt("actionBarSlot"));
                element.setWowIconKey(elementJSONObject.optString("wowIconKey", ""));
                element.setShowIconLabel(elementJSONObject.optBoolean("showIconLabel", false));
                element.setIconLabelScale((float)elementJSONObject.optDouble("iconLabelScale", ControlElement.DEFAULT_ICON_LABEL_SCALE));
                if (element.getType() == ControlElement.Type.STICK) {
                    element.setStickDeadzones((float) elementJSONObject.optDouble("stickDeadzoneX", -1),
                            (float) elementJSONObject.optDouble("stickDeadzoneY", -1));
                    element.setStickSensitivity((float) elementJSONObject.optDouble("stickSensitivityX", 1.0),
                            (float) elementJSONObject.optDouble("stickSensitivityY", 1.0));
                }
                element.setTouchpadSensitivity((float)elementJSONObject.optDouble("touchpadSensitivity", 1.0));
                element.setRadialMenuId(elementJSONObject.optString("radialMenuId", RadialMenu.DEFAULT_ID));
                if (elementJSONObject.has("range")) element.setRange(ControlElement.Range.valueOf(elementJSONObject.getString("range")));
                if (elementJSONObject.has("orientation")) element.setOrientation((byte)elementJSONObject.getInt("orientation"));
                if (elementJSONObject.has("scrollLocked")) element.setScrollLocked(elementJSONObject.getBoolean("scrollLocked"));

                if (elementJSONObject.has("shooterMovementType")) element.setShooterMovementType(elementJSONObject.getString("shooterMovementType"));
                if (elementJSONObject.has("shooterLookType")) element.setShooterLookType(elementJSONObject.getString("shooterLookType"));
                if (elementJSONObject.has("shooterLookSensitivity")) element.setShooterLookSensitivity((float)elementJSONObject.getDouble("shooterLookSensitivity"));
                if (elementJSONObject.has("shooterJoystickSize")) element.setShooterJoystickSize((float)elementJSONObject.getDouble("shooterJoystickSize"));
                if (elementJSONObject.has("partyLayout")) element.setPartyMonitorLayout(elementJSONObject.optInt("partyLayout", 0));
                if (elementJSONObject.has("partyShowSelf")) element.setPartyMonitorShowSelf(elementJSONObject.optBoolean("partyShowSelf", true));
                if (elementJSONObject.has("enemyLayout")) element.setEnemyMonitorLayout(elementJSONObject.optInt("enemyLayout", 0));
                if (elementJSONObject.has("enemyMaxCount")) element.setEnemyMonitorMaxCount(elementJSONObject.optInt("enemyMaxCount", app.gamenative.actionbar.EnemyMonitorFace.DEFAULT_MAX_COUNT));
                if (elementJSONObject.has("buttonColor")) {
                    element.setButtonColor(ControlElement.parseRgbColor(elementJSONObject.get("buttonColor"), ControlElement.DEFAULT_BUTTON_COLOR));
                }
                if (elementJSONObject.has("buttonFillColor")) {
                    element.setButtonFillColor(ControlElement.parseRgbColor(elementJSONObject.get("buttonFillColor"), ControlElement.DEFAULT_BUTTON_FILL_COLOR));
                }
                if (elementJSONObject.has("buttonActiveColor")) {
                    element.setButtonActiveColor(ControlElement.parseRgbColor(elementJSONObject.get("buttonActiveColor"), ControlElement.DEFAULT_BUTTON_ACTIVE_COLOR), true);
                }
                if (elementJSONObject.has("buttonOpacity")) element.setButtonOpacity((float)elementJSONObject.getDouble("buttonOpacity"));
                if (elementJSONObject.has("buttonStrokeScale")) element.setButtonStrokeScale((float)elementJSONObject.getDouble("buttonStrokeScale"));
                if (elementJSONObject.has("shooterLookThrough")) element.setShooterLookThrough(elementJSONObject.getBoolean("shooterLookThrough"));

                boolean hasGamepadBinding = true;
                JSONArray bindingsJSONArray = elementJSONObject.getJSONArray("bindings");
                element.setBindingCount(Math.max(bindingsJSONArray.length(), 4));
                for (int j = 0; j < bindingsJSONArray.length(); j++) {
                    BindingCombo binding = BindingCombo.fromJsonValue(bindingsJSONArray.get(j));
                    element.setBindingComboAt(j, binding);
                    if (!binding.isGamepadOnly()) hasGamepadBinding = false;
                }

                if (!virtualGamepad && hasGamepadBinding) virtualGamepad = true;
                elements.add(element);
            }
            elementsLoaded = true;
            Log.d("ControlsProfile", "Loaded " + elements.size() + " elements for profile: " + name + " (virtualGamepad: " + virtualGamepad + ")");
        }
        catch (JSONException e) {
            Log.e("ControlsProfile", "Failed to load elements for profile: " + name + " (ID: " + id + ")", e);
            e.printStackTrace();
        }
    }
}
