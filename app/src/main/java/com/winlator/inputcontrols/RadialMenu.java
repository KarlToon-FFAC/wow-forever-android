package com.winlator.inputcontrols;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class RadialMenu {
    public static final int MAX_SLOTS = 12;
    public static final String DEFAULT_ID = "default";
    public static final int MAX_ENEMY_INDEX = 12;

    /** Party numbers: 1 is the player, 2..5 are party1..party4. */
    public static final int MAX_PARTY_INDEX = 5;

    /** Fallback label while a member's name is unknown: the player, then 队友1..4. */
    public static String partyLabel(int index) {
        return index == 1 ? "自己" : "队友" + (index - 1);
    }

    public static String layerLabel(ControlLayer layer) {
        if (layer == null) return "";
        switch (layer) {
            case BASE: return "基础层";
            case A: return "A 层";
            case B: return "B 层";
            case C: return "C 层";
            case D: return "D 层";
            case SHARED: return "共享层";
            default: return layer.name();
        }
    }

    public static String enemyLabel(int index) {
        return "敌方 #" + index;
    }

    /** Raid-target indices on a slot: 1..8 star..skull, 9 clear. Zero means unused. */
    public static final int RAID_MARK_CLEAR = 9;
    public static final int MAX_RAID_MARK = 9;

    /** Chinese labels for WoW's built-in raid target markers (and clear). */
    public static String raidMarkLabel(int mark) {
        switch (mark) {
            case 1: return "星星";
            case 2: return "圆形";
            case 3: return "菱形";
            case 4: return "三角";
            case 5: return "月亮";
            case 6: return "方块";
            case 7: return "十字";
            case 8: return "骷髅";
            case RAID_MARK_CLEAR: return "清除";
            default: return "";
        }
    }

    /** Maps a menu mark id to SetRaidTarget's index (0 clears). */
    public static int raidMarkApiIndex(int mark) {
        if (mark == RAID_MARK_CLEAR) return 0;
        return mark >= 1 && mark <= 8 ? mark : -1;
    }

    public enum Style { WHEEL, GRID }

    /**
     * Wheels get too cramped past this many cells, so they open as a grid instead.
     * Kept here so configuration UI and runtime layout share one limit.
     */
    public static final int AUTO_GRID_ABOVE = 8;

    private Style style = Style.WHEEL;
    private int sizePercent = 100;
    private boolean showIconLabels;
    /**
     * When set, the whole menu targets nearby non-friendly units (hostile and neutral): its
     * cells are rebuilt from the live nameplate numbers each time it opens, one per visible
     * unit, and the configured slots are ignored.
     */
    private boolean nearbyEnemies;
    public boolean isNearbyEnemies() { return nearbyEnemies; }
    public void setNearbyEnemies(boolean nearby) { nearbyEnemies = nearby; }
    /**
     * When set, the whole menu targets the player and the party members that exist right now: its
     * cells are rebuilt from the live roster each time it opens (one per member, named and coloured
     * by class), and the configured slots are ignored. Mutually exclusive with [nearbyEnemies].
     */
    private boolean nearbyParty;
    public boolean isNearbyParty() { return nearbyParty; }
    public void setNearbyParty(boolean nearby) { nearbyParty = nearby; }
    /**
     * When set, the whole menu assigns WoW raid-target markers on the current target: nine cells
     * (star..skull plus clear) replace the configured slots. Mutually exclusive with nearby
     * enemies / party.
     */
    private boolean raidMarkers;
    public boolean isRaidMarkers() { return raidMarkers; }
    public void setRaidMarkers(boolean marks) { raidMarkers = marks; }
    /**
     * When set, the whole menu switches the active control layer (Base / A / B / C / D): its
     * cells are built dynamically as layer switch targets and the configured slots are ignored.
     * Mutually exclusive with nearbyEnemies / nearbyParty / raidMarkers.
     */
    private boolean layerSwitch;
    public boolean isLayerSwitch() { return layerSwitch; }
    public void setLayerSwitch(boolean layerSwitch) { this.layerSwitch = layerSwitch; }
    /**
     * When set, the whole menu switches WoW's in-game chat channel (Say / Party / Guild / Raid /
     * dynamic recent whisper replies) and immediately opens the Android soft keyboard.
     * Mutually exclusive with nearbyEnemies / nearbyParty / raidMarkers / layerSwitch.
     */
    private boolean chatChannels;
    public boolean isChatChannels() { return chatChannels; }
    public void setChatChannels(boolean chatChannels) { this.chatChannels = chatChannels; }
    /**
     * Default threat background per UnitThreatSituation status 0..3: green (low threat, not tanking),
     * yellow (high threat, not tanking), orange (tanking insecurely), red (tanking securely). Units not
     * on the player's threat table keep the menu's own background.
     */
    public static final int[] DEFAULT_THREAT_COLORS = {0xFF22C55E, 0xFFFACC15, 0xFFF97316, 0xFFEF4444};
    /**
     * Enemy cells show the player's threat as their background, glow while the player attacks the unit
     * and name who the unit is attacking. On by default.
     */
    private boolean threatDisplay = true;
    private final int[] threatColors = DEFAULT_THREAT_COLORS.clone();
    public boolean isThreatDisplay() { return threatDisplay; }
    public void setThreatDisplay(boolean show) { threatDisplay = show; }
    /** Opaque ARGB background for threat status 0..3. */
    public int getThreatColor(int status) {
        return status >= 0 && status < threatColors.length ? threatColors[status] : DEFAULT_THREAT_COLORS[0];
    }
    public void setThreatColor(int status, int color) {
        if (status >= 0 && status < threatColors.length) threatColors[status] = color | 0xFF000000;
    }
    public int[] getThreatColors() { return threatColors.clone(); }
    /**
     * While the finger rests on an enemy cell, the phone draws a highlight over that unit's nameplate
     * (found by its health-bar marker). On by default.
     */
    private boolean nameplatePreview = true;
    public boolean isNameplatePreview() { return nameplatePreview; }
    public void setNameplatePreview(boolean preview) { nameplatePreview = preview; }
    /**
     * When true (default), enemy cells show level+name under the number and never the threat-holder
     * caption; aggro is only the cell background. When false, the holder caption wins when present
     * (pre-1085 behaviour).
     */
    private boolean enemyNameOnly = true;
    public boolean isEnemyNameOnly() { return enemyNameOnly; }
    public void setEnemyNameOnly(boolean only) { enemyNameOnly = only; }
    /** True when some cell of this menu targets an enemy number and shows threat on it. */
    public boolean usesThreat() {
        if (!threatDisplay) return false;
        if (nearbyEnemies) return true;
        for (Slot slot : slots) if (slot.getEnemyIndex() > 0) return true;
        return false;
    }
    /**
     * Fired on a light tap of the menu button (finger never left the center / never highlighted
     * a sector). Empty means a tap does nothing, matching older menus.
     */
    private BindingCombo tapBindingCombo = BindingCombo.none();
    public BindingCombo getTapBindingCombo() { return tapBindingCombo; }
    public void setTapBindingCombo(BindingCombo bindingCombo) {
        tapBindingCombo = bindingCombo != null ? bindingCombo : BindingCombo.none();
    }
    public Binding getTapBinding() { return tapBindingCombo.getPrimaryBinding(); }
    public void setTapBinding(Binding binding) { tapBindingCombo = BindingCombo.of(binding); }
    public int getSizePercent() { return sizePercent; }
    public void setSizePercent(int percent) { sizePercent = Math.max(50, Math.min(200, percent)); }
    public boolean getShowIconLabels() { return showIconLabels; }
    public void setShowIconLabels(boolean show) { showIconLabels = show; }

    private String id = DEFAULT_ID;
    private String name = "Radial Menu";
    private final ArrayList<Slot> slots = new ArrayList<>();
    private final List<Slot> immutableSlots = Collections.unmodifiableList(slots);

    public static class Slot {
        private String label = "";
        private String wowIconKey = "";
        private int actionBarSlot;
        public int getActionBarSlot() { return actionBarSlot; }
        public void setActionBarSlot(int slot) { actionBarSlot = app.gamenative.actionbar.ActionBarSlot.valid(slot); }
        /** Targets the enemy shown as nameplate badge 1..MAX_ENEMY_INDEX; zero when unused. */
        private int enemyIndex;
        public int getEnemyIndex() { return enemyIndex; }
        public void setEnemyIndex(int index) { enemyIndex = index >= 1 && index <= MAX_ENEMY_INDEX ? index : 0; }
        /** Targets the player (1) or party1..party4 (2..5) by name and class colour; zero when unused. */
        private int partyIndex;
        public int getPartyIndex() { return partyIndex; }
        public void setPartyIndex(int index) { partyIndex = index >= 1 && index <= MAX_PARTY_INDEX ? index : 0; }
        /** 1..8 star..skull, 9 clear; zero when unused. */
        private int raidMark;
        public int getRaidMark() { return raidMark; }
        public void setRaidMark(int mark) { raidMark = mark >= 1 && mark <= MAX_RAID_MARK ? mark : 0; }
        /** Non-null when this slot persistently switches the active control layer (BASE / A / B / C / D). */
        private ControlLayer targetLayer;
        public ControlLayer getTargetLayer() { return targetLayer; }
        public void setTargetLayer(ControlLayer layer) {
            targetLayer = (layer != null && layer.isSwitchable()) ? layer : null;
        }
        /** Non-empty when this slot opens WoW chat in a specific channel (e.g. "/s ", "/p ", "/w Name "). */
        private String chatCommand = "";
        public String getChatCommand() { return chatCommand; }
        public void setChatCommand(String command) { chatCommand = command != null ? command : ""; }
        private BindingCombo bindingCombo = BindingCombo.none();

        public String getWowIconKey() { return wowIconKey; }

        public void setWowIconKey(String key) {
            wowIconKey = key == null ? "" : key;
        }

        public Slot() {
        }

        public Slot(String label, Binding binding) {
            setLabel(label);
            setBinding(binding);
        }

        public Slot(String label, BindingCombo bindingCombo) {
            setLabel(label);
            setBindingCombo(bindingCombo);
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label != null ? label : "";
        }

        public Binding getBinding() {
            return bindingCombo.getPrimaryBinding();
        }

        public void setBinding(Binding binding) {
            this.bindingCombo = BindingCombo.of(binding);
        }

        public BindingCombo getBindingCombo() {
            return bindingCombo;
        }

        public void setBindingCombo(BindingCombo bindingCombo) {
            this.bindingCombo = bindingCombo != null ? bindingCombo : BindingCombo.none();
        }

        public boolean isEnabled() {
            return actionBarSlot > 0 || enemyIndex > 0 || partyIndex > 0 || raidMark > 0 || targetLayer != null || !chatCommand.isEmpty() || !bindingCombo.isEmpty();
        }

        public String getDisplayLabel() {
            if (!label.isEmpty()) return label;
            if (!chatCommand.isEmpty()) return app.gamenative.chat.ChatChannelPreset.defaultLabel(chatCommand);
            if (targetLayer != null) return layerLabel(targetLayer);
            if (raidMark > 0) return raidMarkLabel(raidMark);
            if (enemyIndex > 0) return enemyLabel(enemyIndex);
            if (partyIndex > 0) return partyLabel(partyIndex);
            if (actionBarSlot > 0) return app.gamenative.actionbar.ActionBarSlot.label(actionBarSlot);
            return bindingCombo.toString();
        }

        public JSONObject toJSONObject() throws JSONException {
            JSONObject object = new JSONObject();
            object.put("label", label);
            if (actionBarSlot != 0) object.put("actionBarSlot", actionBarSlot);
            if (enemyIndex != 0) object.put("enemyIndex", enemyIndex);
            if (partyIndex != 0) object.put("partyIndex", partyIndex);
            if (raidMark != 0) object.put("raidMark", raidMark);
            if (targetLayer != null) object.put("targetLayer", targetLayer.name());
            if (!chatCommand.isEmpty()) object.put("chatCommand", chatCommand);
            if (!wowIconKey.isEmpty()) object.put("wowIcon", wowIconKey);
            object.put("binding", getBinding().name());
            if (!bindingCombo.isSingleBinding()) {
                bindingCombo.writeToJsonObject(object);
            }
            return object;
        }

        public static Slot fromJSONObject(JSONObject object) {
            Slot slot = new Slot();
            slot.setActionBarSlot(object.optInt("actionBarSlot"));
            slot.setEnemyIndex(object.optInt("enemyIndex"));
            slot.setPartyIndex(object.optInt("partyIndex"));
            slot.setRaidMark(object.optInt("raidMark"));
            String targetLayerName = object.optString("targetLayer", "");
            if (!targetLayerName.isEmpty()) {
                ControlLayer parsedLayer = ControlLayer.fromProfile(targetLayerName, null);
                slot.setTargetLayer(parsedLayer);
            }
            slot.setChatCommand(object.optString("chatCommand", ""));
            slot.setWowIconKey(object.optString("wowIcon", ""));
            slot.setLabel(object.optString("label", ""));
            if (object.has("bindings")) {
                slot.setBindingCombo(BindingCombo.fromJsonValue(object));
            }
            else {
                slot.setBinding(Binding.fromString(object.optString("binding", Binding.NONE.name())));
            }
            return slot;
        }
    }

    public static RadialMenu createDefault() {
        RadialMenu menu = new RadialMenu();
        menu.addSlot(new Slot("Inventory", Binding.KEY_I));
        menu.addSlot(new Slot("Map", Binding.KEY_M));
        menu.addSlot(new Slot("Journal", Binding.KEY_J));
        menu.addSlot(new Slot("Quick Save", Binding.KEY_F5));
        menu.addSlot(new Slot("Quick Load", Binding.KEY_F9));
        menu.addSlot(new Slot("Escape", Binding.KEY_ESC));
        menu.addSlot(new Slot("Tab", Binding.KEY_TAB));
        menu.addSlot(new Slot("Keyboard", Binding.SHOW_KEYBOARD));
        return menu;
    }

    public Style getStyle() {
        return style;
    }

    public void setStyle(Style style) {
        this.style = style != null ? style : Style.WHEEL;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id != null && !id.isEmpty() ? id : DEFAULT_ID;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name != null && !name.isEmpty() ? name : "Radial Menu";
    }

    public List<Slot> getSlots() {
        return immutableSlots;
    }

    public List<Slot> getEnabledSlots() {
        ArrayList<Slot> enabled = new ArrayList<>();
        for (Slot slot : slots) {
            if (slot.isEnabled()) enabled.add(slot);
        }
        return enabled;
    }

    public List<Slot> getSelectionSlots() {
        // Grid cells and blank flick directions retain their configured positions.
        return style == Style.WHEEL ? getEnabledSlots() : getSlots();
    }

    public void addSlot(Slot slot) {
        if (slot != null && slots.size() < MAX_SLOTS) slots.add(slot);
    }

    public JSONObject toJSONObject() {
        try {
            JSONObject object = new JSONObject();
            object.put("id", id);
            object.put("name", name);
            object.put("sizePercent", sizePercent);
            object.put("showIconLabels", showIconLabels);
            if (style != Style.WHEEL) object.put("style", style.name());
            if (nearbyEnemies) object.put("nearbyEnemies", true);
            if (nearbyParty) object.put("nearbyParty", true);
            if (raidMarkers) object.put("raidMarkers", true);
            if (layerSwitch) object.put("layerSwitch", true);
            if (chatChannels) object.put("chatChannels", true);
            if (!tapBindingCombo.isEmpty()) object.put("tapBinding", tapBindingCombo.toJsonValue());
            if (!threatDisplay) object.put("threatDisplay", false);
            if (!nameplatePreview) object.put("nameplatePreview", false);
            if (!enemyNameOnly) object.put("enemyNameOnly", false);
            if (!java.util.Arrays.equals(threatColors, DEFAULT_THREAT_COLORS)) {
                JSONArray colors = new JSONArray();
                for (int color : threatColors) colors.put(String.format(java.util.Locale.ROOT, "#%08X", color));
                object.put("threatColors", colors);
            }

            JSONArray slotsJson = new JSONArray();
            for (Slot slot : slots) slotsJson.put(slot.toJSONObject());
            object.put("slots", slotsJson);
            return object;
        }
        catch (JSONException e) {
            return null;
        }
    }


    /**
     * Maps a persisted style name. Legacy "DIRECTIONAL" (and any unknown value)
     * falls back to a wheel so older profiles keep loading.
     */
    public static Style styleFromName(String name) {
        if (Style.GRID.name().equals(name)) return Style.GRID;
        return Style.WHEEL;
    }

    /** "#RRGGBB" / "#AARRGGBB" or a number; null for anything else. */
    static Integer parseColor(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        if (!(value instanceof String)) return null;
        String text = ((String) value).trim();
        if (text.startsWith("#")) text = text.substring(1);
        if (text.length() != 6 && text.length() != 8) return null;
        try {
            long parsed = Long.parseLong(text, 16);
            return (int) (text.length() == 6 ? parsed | 0xFF000000L : parsed);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static RadialMenu fromJSONObject(JSONObject object) {
        RadialMenu menu = new RadialMenu();
        if (object == null) return menu;

        menu.setId(object.optString("id", DEFAULT_ID));
        menu.setSizePercent(object.optInt("sizePercent", 100));
        menu.setShowIconLabels(object.optBoolean("showIconLabels", false));
        menu.setNearbyEnemies(object.optBoolean("nearbyEnemies", false));
        menu.setRaidMarkers(!menu.isNearbyEnemies() && object.optBoolean("raidMarkers", false));
        menu.setNearbyParty(!menu.isNearbyEnemies() && !menu.isRaidMarkers() && object.optBoolean("nearbyParty", false));
        menu.setLayerSwitch(!menu.isNearbyEnemies() && !menu.isRaidMarkers() && !menu.isNearbyParty() && object.optBoolean("layerSwitch", false));
        menu.setChatChannels(!menu.isNearbyEnemies() && !menu.isRaidMarkers() && !menu.isNearbyParty() && !menu.isLayerSwitch() && object.optBoolean("chatChannels", false));
        if (object.has("tapBinding")) {
            menu.setTapBindingCombo(BindingCombo.fromJsonValue(object.opt("tapBinding")));
        }
        menu.setStyle(styleFromName(object.optString("style", "")));
        menu.setThreatDisplay(object.optBoolean("threatDisplay", true));
        menu.setNameplatePreview(object.optBoolean("nameplatePreview", true));
        menu.setEnemyNameOnly(object.optBoolean("enemyNameOnly", true));
        JSONArray colors = object.optJSONArray("threatColors");
        if (colors != null) {
            for (int i = 0; i < colors.length() && i < DEFAULT_THREAT_COLORS.length; i++) {
                Integer color = parseColor(colors.opt(i));
                if (color != null) menu.setThreatColor(i, color);
            }
        }
        menu.setName(object.optString("name", "Radial Menu"));
        JSONArray slotsJson = object.optJSONArray("slots");
        if (slotsJson != null) {
            for (int i = 0; i < slotsJson.length() && i < MAX_SLOTS; i++) {
                JSONObject slotObject = slotsJson.optJSONObject(i);
                if (slotObject != null) menu.addSlot(Slot.fromJSONObject(slotObject));
            }
        }
        return menu;
    }
}
