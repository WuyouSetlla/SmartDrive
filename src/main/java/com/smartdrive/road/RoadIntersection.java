package com.smartdrive.road;

import java.util.List;
import java.util.UUID;

/** 自动检测出的交叉口范围。 */
public class RoadIntersection {
    public final double minX;
    public final double minZ;
    public final double maxX;
    public final double maxZ;
    public final int y;
    public final List<UUID> roadIds;

    public RoadIntersection(double minX, double minZ, double maxX, double maxZ,
                            int y, List<UUID> roadIds) {
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        this.y = y;
        this.roadIds = roadIds;
    }
}
