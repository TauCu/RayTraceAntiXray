package com.vanillage.raytraceantixray.net;

import com.vanillage.raytraceantixray.RayTraceAntiXray;
import com.vanillage.raytraceantixray.data.ChunkBlocks;
import com.vanillage.raytraceantixray.data.PlayerData;
import com.vanillage.raytraceantixray.data.WorldContext;
import com.vanillage.raytraceantixray.testing.TestFixtures;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.Map;

import static com.vanillage.raytraceantixray.testing.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PacketHandlerTest {

    private static final BlockPos ORE = new BlockPos(8, 66, 8);
    private static final long KEY = ChunkPos.pack(0, 0);

    private RayTraceAntiXray plugin;
    private CraftWorld overworld;
    private CraftWorld nether;
    private CraftPlayer player;
    private PlayerData playerData;
    private PacketHandler handler;

    @BeforeAll
    static void bootstrap() {
        TestFixtures.bootstrap();
    }

    @BeforeEach
    void setUp() {
        plugin = plugin(new LogCapture());
        overworld = world("overworld");
        nether = world("nether");
        player = player(overworld, new EmbeddedChannel());
        playerData = new PlayerData(plugin, player);
        handler = playerData.getPacketHandler();
    }

    private boolean send(Object packet) {
        return handler.handle(null, packet, null);
    }

    @Test
    void validInFlightPacketAddsAPerPlayerCopy() {
        LevelChunk chunk = chunk(overworld, 0, 0, blocks());
        ChunkBlocks cached = new ChunkBlocks(chunk, hidden(ORE));
        WorldContext context = playerData.getContext();

        assertTrue(send(packet(plugin, cached)));

        ChunkBlocks tracked = context.getChunk(KEY);
        assertNotNull(tracked);
        assertNotSame(cached, tracked);
        assertSame(chunk, tracked.getChunk());
        assertEquals(Map.of(ORE, true), tracked.getBlocks());
        assertTrue(tracked.isDirty());
        assertTrue(context.areChunksDirty());
        assertSame(context, playerData.getContext());
        // The cache value stays untouched for other players receiving the same packet.
        assertEquals(Map.of(ORE, true), cached.getBlocks());
    }

    @Test
    void samePacketToTwoPlayersGivesIndependentCopies() {
        LevelChunk chunk = chunk(overworld, 0, 0, blocks());
        ClientboundLevelChunkWithLightPacket packet = packet(plugin, new ChunkBlocks(chunk, hidden(ORE)));
        PlayerData other = new PlayerData(plugin, player(overworld, new EmbeddedChannel()));

        send(packet);
        other.getPacketHandler().handle(null, packet, null);

        ChunkBlocks mine = playerData.getContext().getChunk(KEY);
        ChunkBlocks theirs = other.getContext().getChunk(KEY);
        assertNotSame(mine, theirs);
        mine.getBlocks().put(ORE, false);
        assertTrue(theirs.getBlocks().get(ORE));
    }

    @Test
    void clearedHandleIsIgnoredAndThePacketStillSent() {
        LevelChunk chunk = chunk(overworld, 0, 0, blocks());
        WeakReference<LevelChunk> reference = new WeakReference<>(chunk);
        ClientboundLevelChunkWithLightPacket packet = packet(plugin, new ChunkBlocks(reference, KEY, hidden(ORE), true));
        WorldContext context = playerData.getContext();
        context.setChunksDirty(false);
        reference.clear();

        assertTrue(send(packet));

        // Nothing is tracked, so nothing in this chunk can be revealed. The world can't be determined, so the context is kept.
        assertNull(context.getChunk(KEY));
        assertFalse(context.areChunksDirty());
        assertSame(context, playerData.getContext());
    }

    @Test
    void clearedHandleOfANewlySentChunkDoesNotTouchTheOldEntry() {
        LevelChunk loaded = chunk(overworld, 0, 0, blocks());
        send(packet(plugin, new ChunkBlocks(loaded, hidden(ORE))));
        ChunkBlocks tracked = playerData.getContext().getChunk(KEY);

        WeakReference<LevelChunk> reference = new WeakReference<>(chunk(overworld, 0, 0, blocks()));
        ClientboundLevelChunkWithLightPacket resend = packet(plugin, new ChunkBlocks(reference, KEY, hidden(ORE), true));
        reference.clear();
        send(resend);

        assertSame(tracked, playerData.getContext().getChunk(KEY));
    }

    @Test
    void packetWithoutAntiXrayDataPassesThrough() {
        assertTrue(send(mock(ClientboundLevelChunkWithLightPacket.class)));
        assertNull(playerData.getContext().getChunk(KEY));
    }

    @Test
    void sameCoordinatesInAnotherWorldRenewTheContext() {
        LevelChunk overworldChunk = chunk(overworld, 0, 0, blocks());
        LevelChunk netherChunk = chunk(nether, 0, 0, blocks());
        send(packet(plugin, new ChunkBlocks(overworldChunk, hidden(ORE))));
        WorldContext overworldContext = playerData.getContext();
        ChunkBlocks overworldEntry = overworldContext.getChunk(KEY);

        // The player changes to the nether and receives the chunk at the same coordinates there.
        when(player.getWorld()).thenReturn(nether);
        send(packet(plugin, new ChunkBlocks(netherChunk, hidden(ORE.above()))));

        WorldContext netherContext = playerData.getContext();
        assertNotSame(overworldContext, netherContext);
        assertSame(nether, netherContext.getWorld());
        assertSame(netherChunk, netherContext.getChunk(KEY).getChunk());
        assertEquals(Map.of(ORE.above(), true), netherContext.getChunk(KEY).getBlocks());
        assertEquals(1, netherContext.getChunks().size());
        // The overworld entry isn't mixed into the nether context.
        assertSame(overworldEntry, overworldContext.getChunk(KEY));
    }

    @Test
    void delayedPacketFromThePreviousWorldIsIgnored() {
        when(player.getWorld()).thenReturn(nether);
        send(packet(plugin, new ChunkBlocks(chunk(nether, 0, 0, blocks()), hidden(ORE))));
        WorldContext netherContext = playerData.getContext();
        ChunkBlocks netherEntry = netherContext.getChunk(KEY);

        // A delayed overworld chunk packet at the same coordinates arrives after the world change.
        assertTrue(send(packet(plugin, new ChunkBlocks(chunk(overworld, 0, 0, blocks()), hidden(ORE.below())))));

        assertSame(netherContext, playerData.getContext());
        assertSame(netherEntry, netherContext.getChunk(KEY));
    }

    @Test
    void delayedPacketFromAnIntermediateWorldIsIgnored() {
        CraftWorld end = world("end");
        WorldContext overworldContext = playerData.getContext();
        when(player.getWorld()).thenReturn(end);

        send(packet(plugin, new ChunkBlocks(chunk(nether, 0, 0, blocks()), hidden(ORE))));

        assertSame(overworldContext, playerData.getContext());
        assertNull(overworldContext.getChunk(KEY));
    }

    @Test
    void unloadAndReloadOfTheSameCoordinatesReplacesTheEntry() {
        LevelChunk beforeUnload = chunk(overworld, 0, 0, blocks());
        send(packet(plugin, new ChunkBlocks(beforeUnload, hidden(ORE))));
        WorldContext context = playerData.getContext();
        ChunkBlocks stale = context.getChunk(KEY);
        stale.getBlocks().put(ORE, false); // revealed before the unload

        send(new ClientboundForgetLevelChunkPacket(new ChunkPos(0, 0)));
        assertNull(context.getChunk(KEY));

        LevelChunk afterReload = chunk(overworld, 0, 0, blocks());
        send(packet(plugin, new ChunkBlocks(afterReload, hidden(ORE))));

        ChunkBlocks fresh = context.getChunk(KEY);
        assertNotSame(stale, fresh);
        assertSame(afterReload, fresh.getChunk());
        // Visibility computed for the old chunk isn't reused.
        assertTrue(fresh.getBlocks().get(ORE));
    }

    @Test
    void resendWithoutUnloadPacketReplacesTheEntry() {
        send(packet(plugin, new ChunkBlocks(chunk(overworld, 0, 0, blocks()), hidden(ORE))));
        ChunkBlocks first = playerData.getContext().getChunk(KEY);

        LevelChunk reloaded = chunk(overworld, 0, 0, blocks());
        send(packet(plugin, new ChunkBlocks(reloaded, hidden(ORE))));

        assertNotSame(first, playerData.getContext().getChunk(KEY));
        assertSame(reloaded, playerData.getContext().getChunk(KEY).getChunk());
    }

    @Test
    void respawnClearsTrackedChunks() {
        send(packet(plugin, new ChunkBlocks(chunk(overworld, 0, 0, blocks()), hidden(ORE))));
        send(mock(ClientboundRespawnPacket.class));
        assertTrue(playerData.getContext().getChunks().isEmpty());
    }
}
