package com.gtnewhorizons.angelica.compat.bop;

import biomesoplenty.client.fog.IBiomeFog;
import java.util.Arrays;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;

public final class FogColourGrid {

    public static final int NO_FOG = BopFogBlend.NO_FOG;

    private static final int SIZE = 128;
    private static final int MASK = SIZE - 1;
    private static final long EMPTY = Long.MIN_VALUE;
    private static final FogColourGrid INSTANCE = new FogColourGrid();

    private final long[] keys = new long[SIZE * SIZE];
    private final int[] colours = new int[SIZE * SIZE];
    private World gridWorld;
    private boolean lastCacheable;
    private boolean interiorValid;
    private int interiorX;
    private int interiorY;
    private int interiorZ;
    private int interiorDistance;
    private int interiorR;
    private int interiorG;
    private int interiorB;
    private int interiorWeight;

    private FogColourGrid() {
        reset();
    }

    public static void invalidate() {
        INSTANCE.reset();
    }

    private void reset() {
        Arrays.fill(keys, EMPTY);
        gridWorld = null;
        lastCacheable = false;
        interiorValid = false;
    }

    private void useWorld(World world) {
        FogBiomeCache.useWorld(world);
        if (world != gridWorld) {
            reset();
            gridWorld = world;
        }
    }

    public static int colour(World world, int x, int y, int z) {
        INSTANCE.useWorld(world);
        return INSTANCE.lookup(world, x, y, z);
    }

    static void accumulateInterior(World world, int x, int y, int z, int distance, float[] out) {
        INSTANCE.useWorld(world);
        if (!INSTANCE.interiorValid || INSTANCE.interiorY != y || INSTANCE.interiorDistance != distance) {
            INSTANCE.rebuildInterior(world, x, y, z, distance);
        } else if (INSTANCE.interiorX != x || INSTANCE.interiorZ != z) {
            INSTANCE.shiftInterior(world, x, y, z, distance);
        }
        out[0] = (float) INSTANCE.interiorR;
        out[1] = (float) INSTANCE.interiorG;
        out[2] = (float) INSTANCE.interiorB;
        out[3] = (float) INSTANCE.interiorWeight;
    }

    private void rebuildInterior(World world, int playerX, int playerY, int playerZ, int distance) {
        int r = 0, g = 0, b = 0, weight = 0;
        boolean cacheable = true;
        interiorValid = false;
        for (int x = -distance + 1; x <= distance - 1; ++x) {
            for (int z = -distance + 1; z <= distance - 1; ++z) {
                final int color = lookup(world, playerX + x, playerY, playerZ + z);
                cacheable &= lastCacheable;
                if (color == NO_FOG) continue;
                r += (color & 0xFF0000) >> 16;
                g += (color & 0x00FF00) >> 8;
                b += color & 0x0000FF;
                weight += 1;
            }
        }
        interiorR = r;
        interiorG = g;
        interiorB = b;
        interiorWeight = weight;
        interiorX = playerX;
        interiorY = playerY;
        interiorZ = playerZ;
        interiorDistance = distance;
        interiorValid = cacheable;
    }

    /** Move the interior square by one block at a time; only the entering/leaving rows or columns are sampled. */
    private void shiftInterior(World world, int targetX, int targetY, int targetZ, int distance) {
        boolean cacheable = true;
        while (interiorX != targetX) {
            final int dir = targetX > interiorX ? 1 : -1;
            final int removeX = dir > 0 ? interiorX - distance + 1 : interiorX + distance - 1;
            cacheable &= subtractLineX(world, removeX, interiorZ, targetY, distance);
            interiorX += dir;
            final int addX = dir > 0 ? interiorX + distance - 1 : interiorX - distance + 1;
            cacheable &= addLineX(world, addX, interiorZ, targetY, distance);
        }
        while (interiorZ != targetZ) {
            final int dir = targetZ > interiorZ ? 1 : -1;
            final int removeZ = dir > 0 ? interiorZ - distance + 1 : interiorZ + distance - 1;
            cacheable &= subtractLineZ(world, removeZ, interiorX, targetY, distance);
            interiorZ += dir;
            final int addZ = dir > 0 ? interiorZ + distance - 1 : interiorZ - distance + 1;
            cacheable &= addLineZ(world, addZ, interiorX, targetY, distance);
        }
        interiorValid = cacheable;
    }

    private boolean subtractLineX(World world, int x, int centerZ, int y, int distance) {
        int r = 0, g = 0, b = 0, weight = 0;
        boolean cacheable = true;
        for (int z = centerZ - distance + 1; z <= centerZ + distance - 1; ++z) {
            final int color = lookup(world, x, y, z);
            cacheable &= lastCacheable;
            if (color == NO_FOG) continue;
            r += (color & 0xFF0000) >> 16;
            g += (color & 0x00FF00) >> 8;
            b += color & 0x0000FF;
            weight += 1;
        }
        interiorR -= r;
        interiorG -= g;
        interiorB -= b;
        interiorWeight -= weight;
        return cacheable;
    }

    private boolean addLineX(World world, int x, int centerZ, int y, int distance) {
        int r = 0, g = 0, b = 0, weight = 0;
        boolean cacheable = true;
        for (int z = centerZ - distance + 1; z <= centerZ + distance - 1; ++z) {
            final int color = lookup(world, x, y, z);
            cacheable &= lastCacheable;
            if (color == NO_FOG) continue;
            r += (color & 0xFF0000) >> 16;
            g += (color & 0x00FF00) >> 8;
            b += color & 0x0000FF;
            weight += 1;
        }
        interiorR += r;
        interiorG += g;
        interiorB += b;
        interiorWeight += weight;
        return cacheable;
    }

    private boolean subtractLineZ(World world, int z, int centerX, int y, int distance) {
        int r = 0, g = 0, b = 0, weight = 0;
        boolean cacheable = true;
        for (int x = centerX - distance + 1; x <= centerX + distance - 1; ++x) {
            final int color = lookup(world, x, y, z);
            cacheable &= lastCacheable;
            if (color == NO_FOG) continue;
            r += (color & 0xFF0000) >> 16;
            g += (color & 0x00FF00) >> 8;
            b += color & 0x0000FF;
            weight += 1;
        }
        interiorR -= r;
        interiorG -= g;
        interiorB -= b;
        interiorWeight -= weight;
        return cacheable;
    }

    private boolean addLineZ(World world, int z, int centerX, int y, int distance) {
        int r = 0, g = 0, b = 0, weight = 0;
        boolean cacheable = true;
        for (int x = centerX - distance + 1; x <= centerX + distance - 1; ++x) {
            final int color = lookup(world, x, y, z);
            cacheable &= lastCacheable;
            if (color == NO_FOG) continue;
            r += (color & 0xFF0000) >> 16;
            g += (color & 0x00FF00) >> 8;
            b += color & 0x0000FF;
            weight += 1;
        }
        interiorR += r;
        interiorG += g;
        interiorB += b;
        interiorWeight += weight;
        return cacheable;
    }

    private int lookup(World world, int x, int y, int z) {
        final long key = ((long) (x & 0x3FFFFFF) << 35) | ((long) (z & 0x3FFFFFF) << 9) | (y & 0x1FF);
        final int idx = ((x & MASK) << 7) | (z & MASK);

        if (keys[idx] == key) {
            lastCacheable = true;
            return colours[idx];
        }

        final BiomeGenBase biome = FogBiomeCache.get(world, x, z);
        final int result = (biome instanceof IBiomeFog fog) ? (fog.getFogColour(x, y, z) & 0xFFFFFF) : NO_FOG;
        lastCacheable = FogBiomeCache.lastWasCacheable();

        if (lastCacheable) {
            keys[idx] = key;
            colours[idx] = result;
        }

        return result;
    }
}
