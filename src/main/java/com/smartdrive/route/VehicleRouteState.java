package com.smartdrive.route;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;

/**
 * 一辆车与路线的绑定、精确进度和状态。
 * 会随 RouteSavedData 一起存档，重启世界后仍能继续。
 */
public class VehicleRouteState {

    public static final int STATUS_NOT_STARTED = 0;
    public static final int STATUS_DRIVING = 1;
    public static final int STATUS_COMPLETED = 2;
    public static final int STATUS_ABNORMAL = 3;

    public static final int DIRECTION_FORWARD = 0;
    public static final int DIRECTION_REVERSE = 1;

    private String routeName;
    /** 多路线随机：每次出发从这些路线中随机选一条。 */
    private final List<String> routeVariants = new ArrayList<>();
    private int status = STATUS_NOT_STARTED;
    private int direction = DIRECTION_FORWARD;
    /** 当前方向路线上的目标节点下标 */
    private int currentIndex = 0;
    /** 当前目标段的进度 0~1，仅用于精确恢复/显示 */
    private double segmentT = 0.0;

    public VehicleRouteState(String routeName) {
        this.routeName = routeName;
    }

    public String routeName() { return routeName; }
    public int status() { return status; }
    public List<String> routeVariants() { return routeVariants; }

    public void setRouteName(String routeName) {
        if (routeName != null && !routeName.isBlank()) this.routeName = routeName;
    }

    public void setRouteVariants(List<String> variants) {
        routeVariants.clear();
        if (variants != null) {
            for (String variant : variants) {
                if (variant != null && !variant.isBlank() && !routeVariants.contains(variant)) {
                    routeVariants.add(variant);
                }
            }
        }
    }
    public int direction() { return direction; }
    public int currentIndex() { return currentIndex; }
    public double segmentT() { return segmentT; }

    public void setStatus(int status) { this.status = status; }
    public void setDirection(int direction) { this.direction = direction; }
    public void setCurrentIndex(int currentIndex) { this.currentIndex = Math.max(0, currentIndex); }
    public void setSegmentT(double segmentT) {
        this.segmentT = Math.max(0.0, Math.min(1.0, segmentT));
    }

    public void toggleDirection() {
        direction = direction == DIRECTION_FORWARD ? DIRECTION_REVERSE : DIRECTION_FORWARD;
    }

    public boolean isCompleted() { return status == STATUS_COMPLETED; }
    public boolean isDriving() { return status == STATUS_DRIVING; }
    public boolean isAbnormal() { return status == STATUS_ABNORMAL; }

    public static String statusLabel(int status) {
        return switch (status) {
            case STATUS_DRIVING -> "行驶中";
            case STATUS_COMPLETED -> "已完成";
            case STATUS_ABNORMAL -> "异常";
            default -> "未开始";
        };
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("route", routeName == null ? "" : routeName);
        tag.putInt("status", status);
        tag.putInt("direction", direction);
        tag.putInt("index", currentIndex);
        tag.putDouble("t", segmentT);
        ListTag variants = new ListTag();
        for (String variant : routeVariants) {
            variants.add(StringTag.valueOf(variant));
        }
        tag.put("variants", variants);
        return tag;
    }

    public static VehicleRouteState load(CompoundTag tag) {
        VehicleRouteState state = new VehicleRouteState(tag.getString("route"));
        state.status = tag.getInt("status");
        state.direction = tag.getInt("direction");
        state.currentIndex = Math.max(0, tag.getInt("index"));
        state.segmentT = Math.max(0.0, Math.min(1.0, tag.getDouble("t")));
        ListTag variants = tag.getList("variants", Tag.TAG_STRING);
        for (int i = 0; i < variants.size(); i++) {
            state.routeVariants.add(variants.getString(i));
        }
        return state;
    }
}
