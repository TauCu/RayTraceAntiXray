package com.vanillage.raytraceantixray.tasks;

import com.vanillage.raytraceantixray.RayTraceAntiXray;
import com.vanillage.raytraceantixray.data.ChunkBlocks;
import com.vanillage.raytraceantixray.data.Result;
import com.vanillage.raytraceantixray.data.VectorialLocation;
import com.vanillage.raytraceantixray.data.WorldContext;
import com.vanillage.raytraceantixray.testing.TestFixtures;
import com.vanillage.raytraceantixray.util.CachedSectionBlockOcclusionGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import static com.vanillage.raytraceantixray.testing.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RayTraceCallableTest {

    private static final BlockPos ORE = new BlockPos(8, 66, 8);
    private static final BlockPos EDGE_ORE = new BlockPos(15, 66, 8);
    private static final VectorialLocation FACING_ORE = new VectorialLocation(new Vector(8.5, 66.5, 3.5), new Vector(0, 0, 1));
    private static final VectorialLocation FACING_EDGE_ORE = new VectorialLocation(new Vector(20.5, 66.5, 8.5), new Vector(-1, 0, 0));

    private LogCapture log;
    private RayTraceAntiXray plugin;
    private CraftWorld world;
    private Map<BlockPos, BlockState> states;
    private WorldContext context;

    @BeforeAll
    static void bootstrap() {
        TestFixtures.bootstrap();
    }

    @BeforeEach
    void setUp() {
        log = new LogCapture();
        plugin = plugin(log);
        world = world("overworld");
        states = blocks();
        states.put(ORE, DIAMOND_ORE);
        states.put(EDGE_ORE, DIAMOND_ORE);
        context = new WorldContext(plugin, world);
    }

    private RayTraceCallable callable(boolean rehideBlocks) {
        return new RayTraceCallable(plugin, context, controller(32., rehideBlocks, 32.));
    }

    private List<Result> trace(RayTraceCallable callable, VectorialLocation location) {
        context.setLocations(new VectorialLocation[] { new VectorialLocation(location) });
        context.setLocationsDirty(true);
        callable.call();
        List<Result> results = new ArrayList<>(context.getResults());
        context.getResults().clear();
        assertTrue(log.records.stream().noneMatch(record -> record.getLevel() == Level.SEVERE), "errors logged");
        return results;
    }

    private ChunkBlocks track(LevelChunk chunk, Map<BlockPos, Boolean> blocks) {
        ChunkBlocks chunkBlocks = new ChunkBlocks(chunk, blocks);
        context.addChunk(chunkBlocks);
        return chunkBlocks;
    }

    @Test
    void visibleHiddenBlockIsRevealed() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(ORE));

        List<Result> results = trace(callable(true), FACING_ORE);

        assertEquals(List.of(new Result(tracked, ORE, true)), results);
        assertFalse(tracked.getBlocks().get(ORE));
    }

    @Test
    void visibleHiddenBlockIsRevealedAndForgottenWithoutRehide() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(ORE));

        assertEquals(List.of(new Result(tracked, ORE, true)), trace(callable(false), FACING_ORE));
        assertFalse(tracked.getBlocks().containsKey(ORE));
    }

    @Test
    void occludedBlockStaysHidden() {
        wallZ(states, 6, 0, 15);
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(ORE));

        assertEquals(List.of(), trace(callable(true), FACING_ORE));
        assertTrue(tracked.getBlocks().get(ORE));
    }

    @Test
    void revealedBlockIsHiddenAgainOnceOccluded() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(ORE));
        RayTraceCallable callable = callable(true);
        trace(callable, FACING_ORE);

        wallZ(states, 6, 0, 15);
        List<Result> results = trace(callable, FACING_ORE);

        assertEquals(List.of(new Result(tracked, ORE, false)), results);
        assertTrue(tracked.getBlocks().get(ORE));
    }

    @Test
    void clearedChunkIsSkippedWhileOtherChunksAreTraced() {
        // In range and in front of the player, so it would be traced if the chunk were still reachable.
        WeakReference<LevelChunk> reference = new WeakReference<>(chunk(world, 1, 0, states));
        BlockPos clearedOre = new BlockPos(20, 66, 8);
        ChunkBlocks cleared = new ChunkBlocks(reference, ChunkPos.pack(1, 0), hidden(clearedOre), true);
        context.addChunk(cleared);
        reference.clear();
        ChunkBlocks live = track(chunk(world, 0, 0, states), hidden(ORE));

        List<Result> results = trace(callable(true), FACING_ORE);

        assertEquals(List.of(new Result(live, ORE, true)), results);
        assertEquals(Map.of(clearedOre, true), cleared.getBlocks());
    }

    @Test
    void clearedChunkAtThePlayersPositionRevealsNothing() {
        WeakReference<LevelChunk> reference = new WeakReference<>(chunk(world, 0, 0, states));
        ChunkBlocks cleared = new ChunkBlocks(reference, ChunkPos.pack(0, 0), hidden(ORE), true);
        context.addChunk(cleared);
        reference.clear();

        assertEquals(List.of(), trace(callable(true), FACING_ORE));
        assertTrue(cleared.getBlocks().get(ORE));
    }

    @Test
    void liveNeighbourChunkLetsTheRayThrough() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(EDGE_ORE));
        track(chunk(world, 1, 0, states), hidden());

        assertEquals(List.of(new Result(tracked, EDGE_ORE, true)), trace(callable(true), FACING_EDGE_ORE));
    }

    @Test
    void clearedNeighbourChunkIsTreatedAsOccluding() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(EDGE_ORE));
        WeakReference<LevelChunk> neighbour = new WeakReference<>(chunk(world, 1, 0, states));
        context.addChunk(new ChunkBlocks(neighbour, ChunkPos.pack(1, 0), hidden(), true));
        neighbour.clear();

        assertEquals(List.of(), trace(callable(true), FACING_EDGE_ORE));
        assertTrue(tracked.getBlocks().get(EDGE_ORE));
    }

    @Test
    void untrackedNeighbourChunkIsTreatedAsOccluding() {
        ChunkBlocks tracked = track(chunk(world, 0, 0, states), hidden(EDGE_ORE));

        assertEquals(List.of(), trace(callable(true), FACING_EDGE_ORE));
        assertTrue(tracked.getBlocks().get(EDGE_ORE));
    }

    @Test
    void occlusionCacheIsReleasedAfterEachPass() {
        track(chunk(world, 0, 0, states), hidden(ORE));
        RayTraceCallable callable = callable(true);

        trace(callable, FACING_ORE);

        assertCacheReleased(callable);
    }

    @Test
    void occlusionCacheIsReleasedWhenAPassFails() {
        LevelChunk chunk = chunk(world, 0, 0, states);
        when(chunk.getSections()).thenThrow(new IllegalStateException("simulated failure"));
        track(chunk, hidden(ORE));
        RayTraceCallable callable = callable(true);
        context.setLocations(new VectorialLocation[] { new VectorialLocation(FACING_ORE) });

        callable.call();

        assertTrue(log.records.stream().anyMatch(record -> record.getLevel() == Level.SEVERE), "failure logged");
        assertCacheReleased(callable);
    }

    private static void assertCacheReleased(RayTraceCallable callable) {
        Object getter = getField(RayTraceCallable.class, callable, "cachedSectionBlockOcclusionGetter");
        assertNull(getField(CachedSectionBlockOcclusionGetter.class, getter, "cachedChunk"));
        assertNull(getField(CachedSectionBlockOcclusionGetter.class, getter, "cachedSection"));
    }
}
