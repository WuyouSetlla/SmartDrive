package com.smartdrive.client;

import com.smartdrive.net.Networking;
import net.minecraft.client.Minecraft;

/** 客户端 GUI 入口：接收服务端车辆列表并打开/刷新界面。 */
public final class ClientVehicleManager {

    private ClientVehicleManager() {
    }

    public static void receive(Networking.VehicleManagerDataPacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (packet.openScreen) {
            minecraft.setScreen(new VehicleManagerScreen(packet));
            return;
        }
        if (minecraft.screen instanceof VehicleManagerScreen screen) {
            screen.updateData(packet);
        }
    }
}
