package com.smartdrive.road;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

/** 路网地点：自动吸附到最近车道中心线。 */
public class RoadPlace {

    private final UUID id;
    private String name;
    private UUID roadId;
    private double x;
    private double z;
    private int y;
    private int direction;
    private int laneIndex;

    public RoadPlace(UUID id, String name, UUID roadId, double x, double z,
                     int y, int direction, int laneIndex) {
        this.id = id == null ? UUID.randomUUID() : id;
        this.name = name == null || name.isBlank() ? "地点" : name;
        this.roadId = roadId;
        this.x = x;
        this.z = z;
        this.y = y;
        this.direction = direction;
        this.laneIndex = laneIndex;
    }

    public UUID id() { return id; }
    public String name() { return name; }
    public UUID roadId() { return roadId; }
    public double x() { return x; }
    public double z() { return z; }
    public int y() { return y; }
    public int direction() { return direction; }
    public int laneIndex() { return laneIndex; }

    public void setName(String name) {
        if (name != null && !name.isBlank()) this.name = name;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("name", name);
        if (roadId != null) tag.putUUID("road", roadId);
        tag.putDouble("x", x);
        tag.putDouble("z", z);
        tag.putInt("y", y);
        tag.putInt("direction", direction);
        tag.putInt("laneIndex", laneIndex);
        return tag;
    }

    public static RoadPlace load(CompoundTag tag) {
        return new RoadPlace(
                tag.hasUUID("id") ? tag.getUUID("id") : UUID.randomUUID(),
                tag.getString("name"),
                tag.hasUUID("road") ? tag.getUUID("road") : null,
                tag.getDouble("x"), tag.getDouble("z"), tag.getInt("y"),
                tag.getInt("direction"), tag.getInt("laneIndex"));
    }
}
