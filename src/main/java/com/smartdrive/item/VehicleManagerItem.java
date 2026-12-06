package com.smartdrive.item;

import com.smartdrive.SmartDriveCommands;
import com.smartdrive.road.RoadDashboardService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.InteractionResultHolder;

import java.util.List;

/**
 * 车辆管理器（GUI 完成前的物品入口）：
 * - 右键：把最近的空闲车辆绑定到当前路线并启动
 * - 潜行右键：停止最近的自动驾驶车辆
 */
public class VehicleManagerItem extends Item {

    public VehicleManagerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            apply(serverPlayer);
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        if (!context.getLevel().isClientSide && player instanceof ServerPlayer serverPlayer) {
            apply(serverPlayer);
        }
        return InteractionResult.SUCCESS;
    }

    private static void apply(ServerPlayer player) {
        if (player.isShiftKeyDown()) {
            String message = SmartDriveCommands.manageNearestVehicle(player, true);
            player.displayClientMessage(Component.literal(message), false);
        } else {
            RoadDashboardService.open(player);
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.smartdrive.vehicle_manager.tooltip"));
        tooltip.add(Component.translatable("item.smartdrive.vehicle_manager.tooltip_stop"));
    }
}
