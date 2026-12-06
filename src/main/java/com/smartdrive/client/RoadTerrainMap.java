package com.smartdrive.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.smartdrive.SmartDrive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.util.HashMap;
import java.util.Map;

/**
 * 高分辨率地形底图。
 * 按世界方块采样并缓存颜色；平移回来时直接复用缓存，不再重新变糊。
 */
public final class RoadTerrainMap {

    private static final int TEX_W = 1024;
    private static final int TEX_H = 576;
    private static final int MAX_CACHE = 500_000;
    private static final int FALLBACK = 0xFFD8E0EA;
    private static final ResourceLocation TEXTURE_ID =
            new ResourceLocation(SmartDrive.MODID, "road_dashboard_terrain");

    private final DynamicTexture texture;
    private final NativeImage image;
    private final Map<Long, Integer> blockCache = new HashMap<>();
    private double lastCameraX = Double.NaN;
    private double lastCameraZ = Double.NaN;
    private double lastScale = Double.NaN;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private long lastUpdate;
    private boolean closed;
    private String lastDimension = "";

    public RoadTerrainMap() {
        image = new NativeImage(TEX_W, TEX_H, true);
        texture = new DynamicTexture(image);
        Minecraft.getInstance().getTextureManager().register(TEXTURE_ID, texture);
    }

    public ResourceLocation textureId() {
        return TEXTURE_ID;
    }

    public int width() {
        return TEX_W;
    }

    public int height() {
        return TEX_H;
    }

    public void clearCache() {
        blockCache.clear();
        lastCameraX = Double.NaN;
        lastCameraZ = Double.NaN;
        lastUpdate = 0L;
    }

    public void update(Minecraft minecraft, double cameraX, double cameraZ,
                       double scale, int mapWidth, int mapHeight) {
        long now = System.currentTimeMillis();
        boolean moved = Math.abs(cameraX - lastCameraX) > 0.35
                || Math.abs(cameraZ - lastCameraZ) > 0.35
                || Math.abs(scale - lastScale) > 0.01
                || mapWidth != lastWidth || mapHeight != lastHeight;
        if (!moved && now - lastUpdate < 500) return;
        if (now - lastUpdate < 120) return;

        lastCameraX = cameraX;
        lastCameraZ = cameraZ;
        lastScale = scale;
        lastWidth = mapWidth;
        lastHeight = mapHeight;
        lastUpdate = now;

        if (minecraft.level == null || scale <= 0.0) {
            fill(FALLBACK);
            texture.upload();
            return;
        }

        String dimension = minecraft.level.dimension().location().toString();
        if (!dimension.equals(lastDimension)) {
            lastDimension = dimension;
            blockCache.clear();
        }

        double worldSpanX = mapWidth / scale;
        double worldSpanZ = mapHeight / scale;
        double worldMinX = cameraX - worldSpanX * 0.5;
        double worldMinZ = cameraZ - worldSpanZ * 0.5;
        // 缩小时合并远处方块，避免一张地图要采样上百万个方块。
        int step = Math.max(1, (int) Math.ceil(Math.max(worldSpanX, worldSpanZ) / 700.0));
        int minBX = (int) Math.floor(worldMinX / step) * step - step;
        int maxBX = (int) Math.ceil((worldMinX + worldSpanX) / step) * step + step;
        int minBZ = (int) Math.floor(worldMinZ / step) * step - step;
        int maxBZ = (int) Math.ceil((worldMinZ + worldSpanZ) / step) * step + step;

        if (blockCache.size() > MAX_CACHE) blockCache.clear();
        fill(FALLBACK);

        for (int bx = minBX; bx <= maxBX; bx += step) {
            int px1 = (int) Math.floor((bx - worldMinX) / worldSpanX * TEX_W);
            int px2 = (int) Math.floor((bx + step - worldMinX) / worldSpanX * TEX_W);
            if (px2 < 0 || px1 >= TEX_W) continue;
            px1 = Math.max(0, px1);
            px2 = Math.min(TEX_W, Math.max(px1 + 1, px2));

            for (int bz = minBZ; bz <= maxBZ; bz += step) {
                int py1 = (int) Math.floor((bz - worldMinZ) / worldSpanZ * TEX_H);
                int py2 = (int) Math.floor((bz + step - worldMinZ) / worldSpanZ * TEX_H);
                if (py2 < 0 || py1 >= TEX_H) continue;
                py1 = Math.max(0, py1);
                py2 = Math.min(TEX_H, Math.max(py1 + 1, py2));
                int color = colorAt(minecraft, bx, bz);
                fillRect(px1, py1, px2, py2, color);
            }
        }
        texture.upload();
    }

    private int colorAt(Minecraft minecraft, int x, int z) {
        long key = ((long) x & 0xFFFFFFFFL) << 32 | ((long) z & 0xFFFFFFFFL);
        Integer cached = blockCache.get(key);
        if (cached != null) return cached;

        if (!minecraft.level.hasChunkAt(new BlockPos(x, 0, z))) {
            return FALLBACK;
        }
        int y = minecraft.level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        if (y <= minecraft.level.getMinBuildHeight()) {
            blockCache.put(key, FALLBACK);
            return FALLBACK;
        }
        BlockPos pos = new BlockPos(x, y - 1, z);
        BlockState state = minecraft.level.getBlockState(pos);
        if (state.isAir()) {
            blockCache.put(key, FALLBACK);
            return FALLBACK;
        }
        MapColor mapColor = state.getMapColor(minecraft.level, pos);
        int rgb = mapColor == null ? 0xD8E0EA : mapColor.col;
        int eastY = surfaceHeight(minecraft, x + 1, z, y);
        int southY = surfaceHeight(minecraft, x, z + 1, y);
        int slope = (y - eastY) + (y - southY);
        int brightness = Math.max(-22, Math.min(22, (y - 64) / 2))
                + Math.max(-12, Math.min(12, slope * 3));
        int r = clamp(((rgb >> 16) & 0xFF) + brightness);
        int g = clamp(((rgb >> 8) & 0xFF) + brightness);
        int b = clamp((rgb & 0xFF) + brightness);
        // NativeImage 的 RGBA 内存按小端序读取，这里写入 ABGR。
        int color = 0xFF000000 | (b << 16) | (g << 8) | r;
        blockCache.put(key, color);
        return color;
    }

    private static int surfaceHeight(Minecraft minecraft, int x, int z, int fallback) {
        if (!minecraft.level.hasChunkAt(new BlockPos(x, 0, z))) return fallback;
        return minecraft.level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private void fillRect(int x1, int y1, int x2, int y2, int color) {
        for (int y = y1; y < y2; y++) {
            for (int x = x1; x < x2; x++) {
                image.setPixelRGBA(x, y, color);
            }
        }
    }

    private void fill(int color) {
        for (int y = 0; y < TEX_H; y++) {
            for (int x = 0; x < TEX_W; x++) {
                image.setPixelRGBA(x, y, color);
            }
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        blockCache.clear();
        Minecraft.getInstance().getTextureManager().release(TEXTURE_ID);
    }
}

