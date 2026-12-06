package com.smartdrive.client;

import com.smartdrive.net.RoadDashboardDataPacket;
import net.minecraft.client.Minecraft;

/** 客户端路网仪表盘入口。 */
public final class ClientRoadDashboard {

    private ClientRoadDashboard() {
    }

    public static void receive(RoadDashboardDataPacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (packet.openScreen) {
            minecraft.setScreen(new RoadDashboardScreen(packet));
            return;
        }
        if (minecraft.screen instanceof RoadDashboardScreen screen) {
            screen.updateData(packet);
        }
    }
}
