package com.vanillage.raytraceantixray.tasks;

import com.vanillage.raytraceantixray.RayTraceAntiXray;
import com.vanillage.raytraceantixray.antixray.ChunkPacketBlockControllerAntiXray;
import com.vanillage.raytraceantixray.data.ChunkBlocks;
import com.vanillage.raytraceantixray.data.Result;
import com.vanillage.raytraceantixray.data.VectorialLocation;
import com.vanillage.raytraceantixray.data.WorldContext;
import com.vanillage.raytraceantixray.util.BlockIterator;
import com.vanillage.raytraceantixray.util.BlockOcclusionCulling;
import com.vanillage.raytraceantixray.util.BlockStateUtil;
import com.vanillage.raytraceantixray.util.CachedSectionBlockOcclusionGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.bukkit.util.Vector;

import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.logging.Level;

public class RayTraceCallable implements Callable<Void> {
    private final RayTraceAntiXray plugin;
    private final WorldContext worldContext;
    private final double rayTraceDistance;
    private final double rayTraceDistanceSquared;
    private final boolean rehideBlocks;
    private final double rehideDistanceSquared;
    private final boolean[] raytraceHiddenGlobal;
    private final Set<Block> bypassRehideBlocks;
    private final CachedSectionBlockOcclusionGetter cachedSectionBlockOcclusionGetter;
    private final BlockOcclusionCulling blockOcclusionCulling;

    public RayTraceCallable(RayTraceAntiXray plugin, WorldContext worldContext, ChunkPacketBlockControllerAntiXray chunkPacketBlockControllerAntiXray) {
        this.plugin = plugin;
        this.worldContext = worldContext;

        rayTraceDistance = chunkPacketBlockControllerAntiXray.rayTraceDistance;
        rayTraceDistanceSquared = rayTraceDistance * rayTraceDistance;
        rehideBlocks = chunkPacketBlockControllerAntiXray.rehideBlocks;
        double rehideDistance = chunkPacketBlockControllerAntiXray.rehideDistance;
        rehideDistanceSquared = rehideDistance * rehideDistance;
        raytraceHiddenGlobal = chunkPacketBlockControllerAntiXray.traceGlobal;
        bypassRehideBlocks = chunkPacketBlockControllerAntiXray.bypassRehideBlocks;

        cachedSectionBlockOcclusionGetter = new CachedSectionBlockOcclusionGetter(worldContext, chunkPacketBlockControllerAntiXray.solidGlobal);
        blockOcclusionCulling = new BlockOcclusionCulling(new BlockIterator(0., 0., 0., 0., 0., 0.)::initializeNormalized, cachedSectionBlockOcclusionGetter, true);
    }

    @Override
    public Void call() {
        boolean locationsDirty = worldContext.setLocationsDirty(false);
        // possible that locations have changed since the above flag, but it doesn't matter
        VectorialLocation[] locations = worldContext.getLocations();
        if (locations.length == 0)
            return null; // shouldn't happen, but just in case

        boolean chunksDirty = worldContext.setChunksDirty(false);
        // only raytrace if locations and or chunks are dirty
        if (!locationsDirty && !chunksDirty)
            return null;

        try {
            rayTrace(locations, locationsDirty);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "An error occurred on the RayTraceAntiXray tick thread", t);
        } finally {
            // This callable lives as long as the world context, so the cache must not keep a chunk alive between ticks.
            cachedSectionBlockOcclusionGetter.clearCache();
        }

        return null;
    }

    private void rayTrace(VectorialLocation[] locations, boolean forceRaytrace) {
        Vector playerVector = locations[0].position();
        double playerX = playerVector.getX();
        double playerY = playerVector.getY();
        double playerZ = playerVector.getZ();
        playerVector.setX(playerX - rayTraceDistance);
        playerVector.setZ(playerZ - rayTraceDistance);
        int chunkXMin = playerVector.getBlockX() >> 4;
        int chunkZMin = playerVector.getBlockZ() >> 4;
        playerVector.setX(playerX + rayTraceDistance);
        playerVector.setZ(playerZ + rayTraceDistance);
        int chunkXMax = playerVector.getBlockX() >> 4;
        int chunkZMax = playerVector.getBlockZ() >> 4;
        playerVector.setX(playerX);
        playerVector.setZ(playerZ);
        Queue<Result> results = worldContext.getResults();

        for (ChunkBlocks chunkBlocks : worldContext.getChunks()) {
            // only raytrace this chunk if locations have changed or if the chunk itself is dirty (not yet traced)
            if (!chunkBlocks.setDirty(false) && !forceRaytrace)
                continue; // nothing is dirty here

            long chunkKey = chunkBlocks.getKey();

            int chunkX = ChunkPos.getX(chunkKey);
            if (chunkX < chunkXMin || chunkX > chunkXMax) {
                continue;
            }

            int chunkZ = ChunkPos.getZ(chunkKey);
            if (chunkZ < chunkZMin || chunkZ > chunkZMax) {
                continue;
            }

            // Resolve the weakly referenced chunk once for this pass.
            // If it has been unloaded and collected, skip it: its blocks stay hidden and no results are produced.
            // The entry is removed by the chunk unload packet or replaced when the chunk is sent again.
            LevelChunk chunk = chunkBlocks.getChunk();
            if (chunk == null) {
                continue;
            }

            var iterator = chunkBlocks.getBlocks().entrySet().iterator();
            while (iterator.hasNext()) {
                var blockHidden = iterator.next();
                BlockPos block = blockHidden.getKey();
                boolean hidden = blockHidden.getValue();

                int x = block.getX();
                int y = block.getY();
                int z = block.getZ();
                double centerX = x + 0.5;
                double centerY = y + 0.5;
                double centerZ = z + 0.5;
                double differenceX = playerX - centerX;
                double differenceY = playerY - centerY;
                double differenceZ = playerZ - centerZ;
                double distanceSquared = differenceX * differenceX + differenceY * differenceY + differenceZ * differenceZ;

                if (!(distanceSquared <= rayTraceDistanceSquared)) {
                    continue;
                }

                boolean visible = false;

                if (distanceSquared < rehideDistanceSquared) {
                    int sectionY = y >> 4;

                    for (int i = 0; i < locations.length; i++) {
                        VectorialLocation location = locations[i];
                        Vector direction = location.direction();
                        double directionX = direction.getX();
                        double directionY = direction.getY();
                        double directionZ = direction.getZ();
                        cachedSectionBlockOcclusionGetter.initializeCache(chunk, chunkX, sectionY, chunkZ);

                        if (i == 0) {
                            if (blockOcclusionCulling.isVisible(x, y, z, centerX, centerY, centerZ, differenceX, differenceY, differenceZ, distanceSquared, directionX, directionY, directionZ)) {
                                visible = true;
                                break;
                            }
                        } else {
                            Vector vector = location.position();
                            double vectorDifferenceX = vector.getX() - centerX;
                            double vectorDifferenceY = vector.getY() - centerY;
                            double vectorDifferenceZ = vector.getZ() - centerZ;

                            if (blockOcclusionCulling.isVisible(x, y, z, centerX, centerY, centerZ, vectorDifferenceX, vectorDifferenceY, vectorDifferenceZ, vectorDifferenceX * vectorDifferenceX + vectorDifferenceY * vectorDifferenceY + vectorDifferenceZ * vectorDifferenceZ, directionX, directionY, directionZ)) {
                                visible = true;
                                break;
                            }
                        }
                    }
                }

                if (visible) {
                    if (hidden) {
                        results.add(new Result(chunkBlocks, block, true));

                        if (rehideBlocks) {
                            if (shouldRemoveRehide(chunk, x, y, z, true)) {
                                iterator.remove();
                            } else {
                                blockHidden.setValue(false);
                            }
                        } else {
                            iterator.remove();
                        }
                    }

                } else if (!hidden) {
                    if (rehideBlocks && shouldRemoveRehide(chunk, x, y, z, false)) {
                        // rehide blocks is enabled and the real block has since changed to something that shouldn't be hidden
                        iterator.remove();
                    } else {
                        results.add(new Result(chunkBlocks, block, false));
                        blockHidden.setValue(true);
                    }
                }

            }
        }
    }

    private boolean shouldRemoveRehide(LevelChunk chunk, int x, int y, int z, boolean checkBypassed) {
        LevelChunkSection section = chunk.getSections()[(y >> 4) - chunk.getMinSectionY()];
        if (section != null) {
            if (section.hasOnlyAir()) {
                return true;
            } else {
                BlockState current = BlockStateUtil.getBlockState(section, x, y, z);
                // has the block changed since it was hidden?
                return !raytraceHiddenGlobal[BlockStateUtil.BLOCKSTATE_PALETTE.idFor(current)]
                        // is it bypassed?
                        || checkBypassed && bypassRehideBlocks != null && bypassRehideBlocks.contains(current.getBlock());
            }
        }
        return false;
    }

}
