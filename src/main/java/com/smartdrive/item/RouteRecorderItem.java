package com.smartdrive.item;

import com.smartdrive.SmartDriveCommands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 路线记录仪。
 *
 * 右键方块：把点击方块上方的中心点加入当前路线。
 * 潜行 + 右键方块：删除当前路线最后一个路径点。
 *
 * 当前路线由车辆管理器选择/新建；手持时显示全部路线。
 */
public class RouteRecorderItem extends Item {

    public RouteRecorderItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(context.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }

        BlockPos pos = context.getClickedPos();
        Vec3 nodePos = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);

        String message = player.isShiftKeyDown()
                ? SmartDriveCommands.removeLastRouteNode(player)
                : SmartDriveCommands.addRouteNode(player, nodePos);

        player.displayClientMessage(Component.literal(message), false);
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.smartdrive.route_recorder.tooltip"));
        tooltip.add(Component.translatable("item.smartdrive.route_recorder.tooltip_remove"));
        tooltip.add(Component.translatable("item.smartdrive.route_recorder.tooltip_select"));
    }
}
