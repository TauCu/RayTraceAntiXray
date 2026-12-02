package com.vanillage.raytraceantixray.tasks;

import com.vanillage.raytraceantixray.RayTraceAntiXray;
import com.vanillage.raytraceantixray.data.ChunkBlocks;
import com.vanillage.raytraceantixray.data.PlayerData;
import com.vanillage.raytraceantixray.data.Result;
import com.vanillage.raytraceantixray.data.VectorialLocation;
import com.vanillage.raytraceantixray.data.WorldContext;
import com.vanillage.raytraceantixray.net.PacketHandler;
import com.vanillage.raytraceantixray.testing.TestFixtures;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.vanillage.raytraceantixray.testing.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UpdateBukkitRunnableTest {

    private static final BlockPos ORE = new BlockPos(8, 66, 8);
    private static final long KEY = ChunkPos.pack(0, 0);

    private RayTraceAntiXray plugin;
    private CraftWorld world;
    private ServerLevel level;
    private EmbeddedChannel channel;
    private CraftPlayer player;
    private PlayerData playerData;
    private WorldContext context;
    private Map<BlockPos, BlockState> states;

    @BeforeAll
    static void bootstrap() {
        TestFixtures.bootstrap();
    }

    @BeforeEach
    void setUp() {
        plugin = plugin(new LogCapture());
        world = world("overworld");
        level = level(world);
        channel = new EmbeddedChannel();
        player = player(world, channel);
        when(player.getEyeLocation()).thenReturn(new Location(world, 8.5, 66.5, 3.5, 0f, 0f));
        playerData = new PlayerData(plugin, player);
        context = playerData.getContext();
        states = blocks();
        states.put(ORE, DIAMOND_ORE);
        when(level.getBlockState(ORE)).thenAnswer(invocation -> states.getOrDefault(ORE, AIR));
    }

    private void load(LevelChunk chunk) {
        when(world.isChunkLoaded(0, 0)).thenReturn(chunk != null);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
    }

    private List<ClientboundBlockUpdatePacket> update() {
        playerData.getUpdateRunnable().update();
        channel.runPendingTasks();
        channel.flushOutbound();
        List<ClientboundBlockUpdatePacket> packets = new ArrayList<>();
        Object message;
        while ((message = channel.readOutbound()) != null) {
            packets.add((ClientboundBlockUpdatePacket) message);
        }
        return packets;
    }

    private ChunkBlocks track(LevelChunk chunk) {
        ChunkBlocks chunkBlocks = new ChunkBlocks(chunk, hidden(ORE));
        context.addChunk(chunkBlocks);
        return chunkBlocks;
    }

    private static void assertBlockUpdate(ClientboundBlockUpdatePacket packet, BlockPos pos, BlockState state) {
        assertEquals(pos, packet.getPos());
        assertSame(state, packet.getBlockState());
    }

    @Test
    void revealSendsTheRealBlockOfTheCurrentChunk() {
        LevelChunk chunk = chunk(world, 0, 0, states);
        load(chunk);
        context.getResults().add(new Result(track(chunk), ORE, true));

        List<ClientboundBlockUpdatePacket> packets = update();

        assertEquals(1, packets.size());
        assertBlockUpdate(packets.getFirst(), ORE, DIAMOND_ORE);
    }

    @Test
    void rehideSendsAReplacementBlock() {
        LevelChunk chunk = chunk(world, 0, 0, states);
        load(chunk);
        context.getResults().add(new Result(track(chunk), ORE, false));

        List<ClientboundBlockUpdatePacket> packets = update();

        assertEquals(1, packets.size());
        assertBlockUpdate(packets.getFirst(), ORE, STONE);
        verify(level, never()).getBlockState(any());
    }

    @Test
    void resultForAChunkReplacedByAReloadIsDropped() {
        LevelChunk traced = chunk(world, 0, 0, states);
        context.getResults().add(new Result(track(traced), ORE, true));
        load(chunk(world, 0, 0, states));

        assertEquals(List.of(), update());
        verify(level, never()).getBlockState(any());
    }

    @Test
    void resultForAClearedChunkIsDropped() {
        LevelChunk loaded = chunk(world, 0, 0, states);
        load(loaded);
        WeakReference<LevelChunk> reference = new WeakReference<>(loaded);
        ChunkBlocks cleared = new ChunkBlocks(reference, KEY, hidden(ORE), true);
        context.addChunk(cleared);
        context.getResults().add(new Result(cleared, ORE, true));
        reference.clear();

        assertEquals(List.of(), update());
        verify(level, never()).getBlockState(any());
    }

    @Test
    void resultForAnUnloadedChunkIsDropped() {
        LevelChunk traced = chunk(world, 0, 0, states);
        context.getResults().add(new Result(track(traced), ORE, true));
        load(null);

        assertEquals(List.of(), update());
        verify(level, never()).getBlockState(any());
    }

    @Test
    void resultForASupersededEntryIsDropped() {
        LevelChunk chunk = chunk(world, 0, 0, states);
        load(chunk);
        ChunkBlocks old = track(chunk);
        context.getResults().add(new Result(old, ORE, true));
        track(chunk);

        assertEquals(List.of(), update());
    }

    @Test
    void liveChunkCheckNeverLoadsChunks() {
        LevelChunk chunk = chunk(world, 0, 0, states);
        load(null);
        ChunkBlocks tracked = new ChunkBlocks(chunk, hidden(ORE));

        assertFalse(UpdateBukkitRunnable.isTracedChunkLoaded(level, tracked, 0, 0));
        load(chunk);
        assertTrue(UpdateBukkitRunnable.isTracedChunkLoaded(level, tracked, 0, 0));

        verify(level, never()).getChunk(anyInt(), anyInt());
        verify(level, never()).getChunkAt(any());
        verify(world, never()).getChunkAt(anyInt(), anyInt());
    }

    /// The chunk is unloaded and reloaded with different contents between ray tracing and sending the results.
    @Test
    void unloadAndReloadDuringProcessingDoesNotReuseStaleVisibility() {
        PacketHandler packetHandler = playerData.getPacketHandler();
        RayTraceCallable callable = new RayTraceCallable(plugin, context, controller(32., true, 32.));

        LevelChunk beforeUnload = chunk(world, 0, 0, states);
        load(beforeUnload);
        packetHandler.handle(null, packet(plugin, new ChunkBlocks(beforeUnload, hidden(ORE))), null);
        context.setLocations(new VectorialLocation[] { new VectorialLocation(new Location(world, 8.5, 66.5, 3.5, 0f, 0f)) });
        callable.call();
        assertEquals(1, context.getResults().size(), "ore was visible before the unload");

        // Unloaded and reloaded before the results are sent; the reloaded chunk has a wall in front of the ore.
        Map<BlockPos, BlockState> reloadedStates = blocks();
        reloadedStates.put(ORE, DIAMOND_ORE);
        wallZ(reloadedStates, 6, 0, 15);
        LevelChunk afterReload = chunk(world, 0, 0, reloadedStates);
        load(afterReload);

        assertEquals(List.of(), update(), "stale visibility must not reveal the ore");

        // The client is told to forget the chunk and receives the reloaded one.
        packetHandler.handle(null, new ClientboundForgetLevelChunkPacket(new ChunkPos(0, 0)), null);
        packetHandler.handle(null, packet(plugin, new ChunkBlocks(afterReload, hidden(ORE))), null);
        assertSame(afterReload, context.getChunk(KEY).getChunk());
        assertTrue(context.getChunk(KEY).getBlocks().get(ORE));

        callable.call();
        assertEquals(List.of(), update(), "ore is occluded in the reloaded chunk");

        // Mining the wall reveals it legitimately.
        reloadedStates.keySet().removeIf(pos -> pos.getZ() == 6);
        context.setLocationsDirty(true);
        callable.call();
        List<ClientboundBlockUpdatePacket> packets = update();
        assertEquals(1, packets.size());
        assertBlockUpdate(packets.getFirst(), ORE, DIAMOND_ORE);
    }
}
