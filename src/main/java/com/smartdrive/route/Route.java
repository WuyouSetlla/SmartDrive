package com.smartdrive.route;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条路线：有序路径点列表 + 名称。
 * M1 先存内存 + 简单 NBT 序列化。
 */
public class Route {
    private final String name;
    private final List<RouteNode> nodes = new ArrayList<>();
    private boolean loop;
    /** RGB 颜色，用于路线列表和粒子预览。 */
    private int color;
    /**
     * 成对的反向路线名。
     * 反向路线必须由正向地点反向重新规划，不能简单把点列表倒序，
     * 否则会沿对向车道行驶并在路口绕圈。
     */
    private String reverseRouteName = "";
    /** 路线生成器版本；旧的“路网”路线没有版本字段，必须重新规划。 */
    private int plannerVersion = 0;

    public Route(String name) {
        this.name = name;
        this.color = randomColor();
    }

    public String name() { return name; }
    public List<RouteNode> nodes() { return nodes; }
    public int size() { return nodes.size(); }

    public boolean loop() { return loop; }
    public void setLoop(boolean loop) { this.loop = loop; }

    public int color() { return color; }
    public void setColor(int color) { this.color = color & 0xFFFFFF; }

    public String reverseRouteName() {
        return reverseRouteName == null ? "" : reverseRouteName;
    }

    public void setReverseRouteName(String name) {
        this.reverseRouteName = name == null ? "" : name;
    }

    public int plannerVersion() {
        return plannerVersion;
    }

    public void setPlannerVersion(int plannerVersion) {
        this.plannerVersion = plannerVersion;
    }

    /** 随机生成较明亮的 RGB 颜色。 */
    public static int randomColor() {
        java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
        float hue = random.nextFloat();
        float saturation = 0.55f + random.nextFloat() * 0.35f;
        float value = 0.82f + random.nextFloat() * 0.18f;
        int sector = (int) (hue * 6.0f);
        float fraction = hue * 6.0f - sector;
        float p = value * (1.0f - saturation);
        float q = value * (1.0f - saturation * fraction);
        float t = value * (1.0f - saturation * (1.0f - fraction));
        float r;
        float g;
        float b;
        switch (sector % 6) {
            case 0 -> { r = value; g = t; b = p; }
            case 1 -> { r = q; g = value; b = p; }
            case 2 -> { r = p; g = value; b = t; }
            case 3 -> { r = p; g = q; b = value; }
            case 4 -> { r = t; g = p; b = value; }
            default -> { r = value; g = p; b = q; }
        }
        return ((int) (r * 255.0f) << 16) | ((int) (g * 255.0f) << 8) | (int) (b * 255.0f);
    }

    public void addNode(RouteNode node) { nodes.add(node); }
    public RouteNode get(int index) { return nodes.get(index); }

    /** 删除最后一个路径点 */
    public RouteNode removeLast() {
        if (nodes.isEmpty()) return null;
        return nodes.remove(nodes.size() - 1);
    }

    /** 删除指定下标的路径点 */
    public RouteNode removeAt(int index) {
        return nodes.remove(index);
    }

    /** 清空路线 */
    public void clear() {
        nodes.clear();
    }

    /** 生成反向路线（用于“已完成”后从终点跑回起点）。 */
    public Route reversedCopy() {
        Route reversed = new Route(name);
        reversed.setLoop(loop);
        reversed.setColor(color);
        for (int i = nodes.size() - 1; i >= 0; i--) {
            reversed.addNode(nodes.get(i));
        }
        return reversed;
    }

    // ---- NBT 序列化 ----
    public void saveToNBT(CompoundTag tag) {
        ListTag list = new ListTag();
        for (RouteNode n : nodes) {
            list.add(n.save());
        }
        tag.putString("name", name);
        tag.putBoolean("loop", loop);
        tag.putInt("color", color);
        tag.putString("reverseRoute", reverseRouteName);
        tag.putInt("plannerVersion", plannerVersion);
        tag.put("nodes", list);
    }

    public static Route loadFromNBT(CompoundTag tag) {
        Route route = new Route(tag.getString("name"));
        route.setLoop(tag.getBoolean("loop"));
        if (tag.contains("color")) {
            route.setColor(tag.getInt("color"));
        }
        route.setReverseRouteName(tag.getString("reverseRoute"));
        route.setPlannerVersion(tag.getInt("plannerVersion"));
        ListTag list = tag.getList("nodes", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            route.addNode(RouteNode.load(list.getCompound(i)));
        }
        return route;
    }

    @Override
    public String toString() {
        return "Route[" + name + " nodes=" + nodes.size() + " loop=" + loop + "]";
    }
}