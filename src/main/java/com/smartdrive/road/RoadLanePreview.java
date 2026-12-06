package com.smartdrive.road;

import java.util.UUID;

/** 自动生成的车道中心线预览。 */
public class RoadLanePreview {
    public static final int STRAIGHT = 1;
    public static final int LEFT = 2;
    public static final int RIGHT = 4;
    public static final int UTURN = 8;

    public final UUID roadId;
    public final int direction;
    public final int laneIndex;
    /** 车道在道路横断面上的物理侧别：-1 / +1；用于稳定识别车道。 */
    public final int side;
    public final int maneuvers;
    public final double x1;
    public final double z1;
    public final double x2;
    public final double z2;

    public RoadLanePreview(UUID roadId, int direction, int laneIndex, int side,
                           int maneuvers, double x1, double z1, double x2, double z2) {
        this.roadId = roadId;
        this.direction = direction;
        this.laneIndex = laneIndex;
        this.side = side;
        this.maneuvers = maneuvers;
        this.x1 = x1;
        this.z1 = z1;
        this.x2 = x2;
        this.z2 = z2;
    }
}
