package com.keepdata.app;

import org.json.JSONException;
import org.json.JSONObject;

/** 一条「已卸载、数据保留」的记录。 */
public class RemovedRecord {

    public final String pkg;
    public final String label;
    public final String version;
    public final long time;
    public final boolean backedUp;

    public RemovedRecord(String pkg, String label, String version, boolean backedUp, long time) {
        this.pkg = pkg;
        this.label = label;
        this.version = version;
        this.backedUp = backedUp;
        this.time = time;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("pkg", pkg);
            o.put("label", label);
            o.put("version", version);
            o.put("backedUp", backedUp);
            o.put("time", time);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static RemovedRecord fromJson(JSONObject o) {
        return new RemovedRecord(
                o.optString("pkg", ""),
                o.optString("label", o.optString("pkg", "")),
                o.optString("version", ""),
                o.optBoolean("backedUp", false),
                o.optLong("time", 0L));
    }
}
