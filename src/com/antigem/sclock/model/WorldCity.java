package com.antigem.sclock.model;

public class WorldCity {
    public long id = -1;
    public String name = "";
    public String zoneId = "UTC";
    public int sortOrder = 0;

    public WorldCity() {}

    public WorldCity(long id, String name, String zoneId, int sortOrder) {
        this.id = id;
        this.name = name;
        this.zoneId = zoneId;
        this.sortOrder = sortOrder;
    }
}
