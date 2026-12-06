package com.smartdrive.road;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 路网中的矩形道路段。
 * 第一版只支持同一 Y 层的轴对齐矩形。
 */
public class RoadSegment {

    private final UUID id;
    private String name;
    private int color;
    private double minX;
    private double minZ;
    private double maxX;
    private double maxZ;
    private int y;
    private boolean oneWay;
    private double laneWidth;
    private double medianWidth;
    /** 玩家覆盖的车道转向："direction:laneIndex" -> 位掩码。 */
    private final Map<String, Integer> laneManeuvers = new HashMap<>();
    /** 玩家覆盖的车道方向："side:laneIndex" -> ±1。 */
    private final Map<String, Integer> laneDirections = new HashMap<>();

    public RoadSegment(UUID id, String name, int color,
                       double minX, double minZ, double maxX, double maxZ,
                       int y, boolean oneWay, double laneWidth, double medianWidth) {
        this.id = id == null ? UUID.randomUUID() : id;
        this.name = name == null || name.isBlank() ? "道路" : name;
        this.color = color & 0xFFFFFF;
        this.minX = Math.min(minX, maxX);
        this.maxX = Math.max(minX, maxX);
        this.minZ = Math.min(minZ, maxZ);
        this.maxZ = Math.max(minZ, maxZ);
        this.y = y;
        this.oneWay = oneWay;
        this.laneWidth = Math.max(1.5, laneWidth);
        this.medianWidth = Math.max(0.0, medianWidth);
    }

    public UUID id() { return id; }
    public String name() { return name; }
    public int color() { return color; }
    public double minX() { return minX; }
    public double minZ() { return minZ; }
    public double maxX() { return maxX; }
    public double maxZ() { return maxZ; }
    public int y() { return y; }
    public boolean oneWay() { return oneWay; }
    public double laneWidth() { return laneWidth; }
    public double medianWidth() { return medianWidth; }

    public void setName(String name) {
        if (name != null && !name.isBlank()) this.name = name;
    }

    public void setColor(int color) { this.color = color & 0xFFFFFF; }
    public void setBounds(double minX, double minZ, double maxX, double maxZ) {
        this.minX = Math.min(minX, maxX);
        this.maxX = Math.max(minX, maxX);
        this.minZ = Math.min(minZ, maxZ);
        this.maxZ = Math.max(minZ, maxZ);
    }
    public void setOneWay(boolean oneWay) { this.oneWay = oneWay; }
    public void setLaneWidth(double laneWidth) { this.laneWidth = Math.max(1.5, laneWidth); }
    public void setMedianWidth(double medianWidth) { this.medianWidth = Math.max(0.0, medianWidth); }

    public int maneuvers(int direction, int laneIndex, int auto) {
        Integer value = laneManeuvers.get(direction + ":" + laneIndex);
        return value == null ? auto : value;
    }

    public boolean hasManeuverOverride(int direction, int laneIndex) {
        return laneManeuvers.containsKey(direction + ":" + laneIndex);
    }

    public void setManeuvers(int direction, int laneIndex, int mask) {
        laneManeuvers.put(direction + ":" + laneIndex, mask & 0x0F);
    }

    public void clearManeuvers(int direction, int laneIndex) {
        laneManeuvers.remove(direction + ":" + laneIndex);
    }

    public int laneDirection(int side, int laneIndex, int autoDirection) {
        Integer value = laneDirections.get(side + ":" + laneIndex);
        return value == null ? autoDirection : value;
    }

    public boolean hasLaneDirectionOverride(int side, int laneIndex) {
        return laneDirections.containsKey(side + ":" + laneIndex);
    }

    public void setLaneDirection(int side, int laneIndex, int direction) {
        laneDirections.put(side + ":" + laneIndex, direction < 0 ? -1 : 1);
    }

    public void clearLaneDirection(int side, int laneIndex) {
        laneDirections.remove(side + ":" + laneIndex);
    }

    public double widthX() { return maxX - minX; }
    public double widthZ() { return maxZ - minZ; }
    public boolean longAxisX() { return widthX() >= widthZ(); }
    public double length() { return longAxisX() ? widthX() : widthZ(); }
    public double width() { return longAxisX() ? widthZ() : widthX(); }
    public double centerX() { return (minX + maxX) * 0.5; }
    public double centerZ() { return (minZ + maxZ) * 0.5; }

    public boolean containsXZ(double x, double z, double margin) {
        return x >= minX - margin && x <= maxX + margin
                && z >= minZ - margin && z <= maxZ + margin;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("name", name);
        tag.putInt("color", color);
        tag.putDouble("minX", minX);
        tag.putDouble("minZ", minZ);
        tag.putDouble("maxX", maxX);
        tag.putDouble("maxZ", maxZ);
        tag.putInt("y", y);
        tag.putBoolean("oneWay", oneWay);
        tag.putDouble("laneWidth", laneWidth);
        tag.putDouble("medianWidth", medianWidth);
        ListTag maneuvers = new ListTag();
        for (Map.Entry<String, Integer> entry : laneManeuvers.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.putString("key", entry.getKey());
            item.putInt("mask", entry.getValue());
            maneuvers.add(item);
        }
        tag.put("laneManeuvers", maneuvers);

        ListTag directions = new ListTag();
        for (Map.Entry<String, Integer> entry : laneDirections.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.putString("key", entry.getKey());
            item.putInt("direction", entry.getValue());
            directions.add(item);
        }
        tag.put("laneDirections", directions);
        return tag;
    }

    public static RoadSegment load(CompoundTag tag) {
        RoadSegment road = new RoadSegment(
                tag.getUUID("id"),
                tag.getString("name"),
                tag.getInt("color"),
                tag.getDouble("minX"),
                tag.getDouble("minZ"),
                tag.getDouble("maxX"),
                tag.getDouble("maxZ"),
                tag.getInt("y"),
                tag.getBoolean("oneWay"),
                tag.getDouble("laneWidth"),
                tag.getDouble("medianWidth"));
        ListTag maneuvers = tag.getList("laneManeuvers", Tag.TAG_COMPOUND);
        for (int i = 0; i < maneuvers.size(); i++) {
            CompoundTag item = maneuvers.getCompound(i);
            if (item.contains("key")) {
                road.laneManeuvers.put(item.getString("key"), item.getInt("mask") & 0x0F);
            }
        }
        ListTag directions = tag.getList("laneDirections", Tag.TAG_COMPOUND);
        for (int i = 0; i < directions.size(); i++) {
            CompoundTag item = directions.getCompound(i);
            if (item.contains("key")) {
                road.laneDirections.put(item.getString("key"),
                        item.getInt("direction") < 0 ? -1 : 1);
            }
        }
        return road;
    }
}
