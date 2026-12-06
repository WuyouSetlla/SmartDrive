package com.smartdrive.route;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;

/**
 * 一个路线路径点（世界方块坐标，可含小数值）。
 */
public final class RouteNode {
    public final double x;
    public final double y;
    public final double z;

    /** 限速（方块/tick，0 = 不限速）。1 方块/tick = 72 km/h。 */
    public double speedLimit;

    /** 到站等待秒数（0 = 不停车）。 */
    public double stopSeconds;

    public RouteNode(double x, double y, double z) {
        this(x, y, z, 0.0, 0.0);
    }

    public RouteNode(double x, double y, double z, double speedLimit, double stopSeconds) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.speedLimit = speedLimit;
        this.stopSeconds = stopSeconds;
    }

    public RouteNode(BlockPos pos) {
        this(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }

    public boolean hasSpeedLimit() {
        return speedLimit > 0.0;
    }

    public boolean hasStop() {
        return stopSeconds > 0.0;
    }

    /** 限速的 km/h 表示（用于指令与提示）。 */
    public double speedLimitKmh() {
        return speedLimit * 72.0;
    }

    public double distanceTo(double px, double py, double pz) {
        double dx = px - this.x;
        double dy = py - this.y;
        double dz = pz - this.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ---- NBT 序列化 ----
    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("x", x);
        tag.putDouble("y", y);
        tag.putDouble("z", z);
        if (speedLimit > 0.0) {
            tag.putDouble("speedLimit", speedLimit);
        }
        if (stopSeconds > 0.0) {
            tag.putDouble("stopSeconds", stopSeconds);
        }
        return tag;
    }

    public static RouteNode load(CompoundTag tag) {
        return new RouteNode(
                tag.getDouble("x"),
                tag.getDouble("y"),
                tag.getDouble("z"),
                tag.getDouble("speedLimit"),
                tag.getDouble("stopSeconds")
        );
    }

    @Override
    public String toString() {
        return String.format("RouteNode(%.2f, %.2f, %.2f, speed=%.1fkm/h, stop=%.1fs)",
                x, y, z, speedLimitKmh(), stopSeconds);
    }
}