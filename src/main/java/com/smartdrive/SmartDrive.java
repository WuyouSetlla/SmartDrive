package com.smartdrive;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

@Mod(SmartDrive.MODID)
public class SmartDrive {
    public static final String MODID = "smartdrive";
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MODID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MODID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);

    public static final RegistryObject<Block> WAYPOINT_BLOCK = BLOCKS.register("waypoint_block",
            () -> new Block(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_YELLOW)));
    public static final RegistryObject<Item> WAYPOINT_BLOCK_ITEM = ITEMS.register("waypoint_block",
            () -> new BlockItem(WAYPOINT_BLOCK.get(), new Item.Properties()));

    /** 路线记录仪：右键方块记录路径点，潜行右键撤销最后一个点。 */
    public static final RegistryObject<Item> ROUTE_RECORDER = ITEMS.register("route_recorder",
            () -> new com.smartdrive.item.RouteRecorderItem(new Item.Properties()));

    /** 车辆管理器（车辆列表 GUI 完成前的物品入口）。 */
    public static final RegistryObject<Item> VEHICLE_MANAGER = ITEMS.register("vehicle_manager",
            () -> new com.smartdrive.item.VehicleManagerItem(new Item.Properties()));

    /** SmartDrive 独立创造模式物品栏。 */
    public static final RegistryObject<CreativeModeTab> SMARTDRIVE_TAB = CREATIVE_MODE_TABS.register("smartdrive",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.smartdrive"))
                    .icon(() -> new ItemStack(ROUTE_RECORDER.get()))
                    .displayItems((params, output) -> {
                        output.accept(ROUTE_RECORDER.get());
                        output.accept(VEHICLE_MANAGER.get());
                        output.accept(WAYPOINT_BLOCK_ITEM.get());
                    })
                    .build());

    public SmartDrive() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        modEventBus.addListener(this::commonSetup);
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        CREATIVE_MODE_TABS.register(modEventBus);

        MinecraftForge.EVENT_BUS.register(this);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        // 注册网络通道（服务端→客户端同步自动驾驶状态）
        com.smartdrive.net.Networking.register();
        LOGGER.info("SmartDrive common setup completed.");
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        LOGGER.info("SmartDrive server starting.");
    }

    /** 游戏事件：注册指令 + 每 tick 驱动自动驾驶 */
    @Mod.EventBusSubscriber(modid = MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static class ForgeEvents {
        /** 服务器启动时注册 /smartdrive 指令 */
        @SubscribeEvent
        public static void onRegisterCommands(RegisterCommandsEvent event) {
            SmartDriveCommands.register(event);
            LOGGER.info("SmartDrive commands registered.");
        }

        /**
         * 服务端 tick：
         * - START：在 MTS 更新车辆之前修复燃料错配，避免 PartEngine.update 崩服；
         * - END：驱动自动驾驶。
         */
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onServerTick(TickEvent.ServerTickEvent event) {
            if (event.phase == TickEvent.Phase.START) {
                for (net.minecraft.server.level.ServerLevel level : event.getServer().getAllLevels()) {
                    SmartDriveCommands.repairVehicleFuels(level);
                }
            } else if (event.phase == TickEvent.Phase.END) {
                SmartDriveCommands.tickAutopilot();
                SmartDriveCommands.tickRouteVisualization();
                for (net.minecraft.server.level.ServerLevel level : event.getServer().getAllLevels()) {
                    SmartDriveCommands.tickHeldRouteVisualization(level);
                }
            }
        }

        /** 客户端每 tick：先同步引擎/灯光，再推进轮子动画 */
        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.START) {
                com.smartdrive.iv.VehicleAnimationSync.applyClientState();
            } else if (event.phase == TickEvent.Phase.END) {
                com.smartdrive.iv.VehicleAnimationSync.tickClient();
            }
        }

        /** 服务器停止时清空所有世界状态（防止跨存档残留） */
        @SubscribeEvent
        public static void onServerStopping(ServerStoppingEvent event) {
            SmartDriveCommands.clearAll();
            LOGGER.info("SmartDrive cleared all world states (server stopping).");
        }

        /** 维度卸载时删除该世界状态 */
        @SubscribeEvent
        public static void onLevelUnload(LevelEvent.Unload event) {
            if (event.getLevel() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                SmartDriveCommands.removeState(serverLevel);
                LOGGER.info("SmartDrive cleared state for dimension: {}", serverLevel.dimension());
            }
        }
    }

    @Mod.EventBusSubscriber(modid = MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class ClientModEvents {
        // Client hooks will be added in later milestones (route visualisation etc.)
    }
}