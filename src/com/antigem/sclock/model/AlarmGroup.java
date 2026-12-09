package com.antigem.sclock.model;

import org.json.JSONException;
import org.json.JSONObject;

public class AlarmGroup {
    public long id = -1;
    public String name = "";
    public boolean enabled = true;
    public boolean collapsed = false;
    public int sortOrder = 0;
    public long createdAt = 0;

    public JSONObject toJson(int alarmCount, int enabledCount) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("enabled", enabled);
        o.put("collapsed", collapsed);
        o.put("alarm_count", alarmCount);
        o.put("enabled_count", enabledCount);
        return o;
    }
}
