package com.vanillage.raytraceantixray.testing;

import com.google.common.collect.MapMaker;
import com.vanillage.raytraceantixray.RayTraceAntiXray;
import com.vanillage.raytraceantixray.antixray.ChunkPacketBlockControllerAntiXray;
import com.vanillage.raytraceantixray.data.ChunkBlocks;
import io.netty.channel.embedded.EmbeddedChannel;
import io.papermc.paper.configuration.GlobalConfiguration;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.vanillage.raytraceantixray.util.BlockStateUtil.BLOCKSTATE_MAP;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/// Mock-backed worlds, chunks and players. Chunks have sections 3 and 4 (y 48 to 79) and are air unless set.
public final class TestFixtures {

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        installServer();
        installGlobalConfiguration();
    }

    public static final int MIN_SECTION_Y = 3;
    public static final int SECTION_COUNT = 3;
    public static final BlockState AIR = Blocks.AIR.defaultBlockState();
    public static final BlockState STONE = Blocks.STONE.defaultBlockState();
    public static final BlockState DIAMOND_ORE = Blocks.DIAMOND_ORE.defaultBlockState();

    private TestFixtures() {
    }

    /// Bootstraps Minecraft's registries (once), which most plugin classes need during class initialization.
    public static void bootstrap() {
    }

    /// BukkitUtil.IS_FOLIA needs a server. Its class loader can't see Folia's RegionizedServer, so tests take the Paper path.
    private static void installServer() {
        if (Bukkit.getServer() == null) {
            setStatic(Bukkit.class, "server", mock(Server.class));
        }
    }

    /// Connection's static initializer reads Paper's global configuration.
    private static void installGlobalConfiguration() {
        if (GlobalConfiguration.get() == null) {
            GlobalConfiguration configuration = mock(GlobalConfiguration.class);
            configuration.misc = mock(GlobalConfiguration.Misc.class);
            setStatic(GlobalConfiguration.class, "instance", configuration);
        }
    }

    public static CraftWorld world(String name) {
        CraftWorld world = mock(CraftWorld.class, withSettings().name(name));
        ServerLevel level = mock(ServerLevel.class, withSettings().name(name + "Level"));
        when(world.getHandle()).thenReturn(level);
        when(level.getWorld()).thenReturn(world);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getName()).thenReturn(name);
        return world;
    }

    public static ServerLevel level(CraftWorld world) {
        return world.getHandle();
    }

    /// A chunk object as it would exist while loaded. Each call creates a distinct object, like a reload of the same coordinates.
    public static LevelChunk chunk(CraftWorld world, int chunkX, int chunkZ, Map<BlockPos, BlockState> states) {
        LevelChunk chunk = mock(LevelChunk.class, withSettings().name("chunk[" + world.getName() + "," + chunkX + "," + chunkZ + "]"));
        LevelChunkSection[] sections = new LevelChunkSection[SECTION_COUNT];

        for (int i = 0; i < SECTION_COUNT; i++) {
            int minY = (MIN_SECTION_Y + i) << 4;
            LevelChunkSection section = mock(LevelChunkSection.class);
            when(section.hasOnlyAir()).thenReturn(false);
            when(section.getBlockState(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> states.getOrDefault(new BlockPos(
                    (chunkX << 4) + invocation.<Integer>getArgument(0),
                    minY + invocation.<Integer>getArgument(1),
                    (chunkZ << 4) + invocation.<Integer>getArgument(2)), AIR));
            sections[i] = section;
        }

        ServerLevel level = world.getHandle();
        when(chunk.getPos()).thenReturn(new ChunkPos(chunkX, chunkZ));
        when(chunk.getLevel()).thenReturn(level);
        when(chunk.getSections()).thenReturn(sections);
        when(chunk.getSectionsCount()).thenReturn(SECTION_COUNT);
        when(chunk.getMinSectionY()).thenReturn(MIN_SECTION_Y);
        when(chunk.getMaxSectionY()).thenReturn(MIN_SECTION_Y + SECTION_COUNT - 1);
        return chunk;
    }

    public static Map<BlockPos, BlockState> blocks() {
        return new HashMap<>();
    }

    public static Map<BlockPos, Boolean> hidden(BlockPos... positions) {
        Map<BlockPos, Boolean> blocks = new HashMap<>();
        for (BlockPos position : positions) {
            blocks.put(position, true);
        }
        return blocks;
    }

    /// A packet as produced by Anti-Xray: it's cached with the blocks Anti-Xray hid.
    public static ClientboundLevelChunkWithLightPacket packet(RayTraceAntiXray plugin, ChunkBlocks chunkBlocks) {
        ClientboundLevelChunkWithLightPacket packet = mock(ClientboundLevelChunkWithLightPacket.class);
        plugin.getPacketChunkBlocksCache().put(packet, chunkBlocks);
        return packet;
    }

    public static final class LogCapture extends Handler {
        public final List<LogRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    public static RayTraceAntiXray plugin(LogCapture logCapture) {
        RayTraceAntiXray plugin = mock(RayTraceAntiXray.class);
        ConcurrentMap<ClientboundLevelChunkWithLightPacket, ChunkBlocks> cache = new MapMaker().weakKeys().makeMap();
        when(plugin.getPacketChunkBlocksCache()).thenReturn(cache);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(logCapture);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.isRunning()).thenReturn(true);
        return plugin;
    }

    /// A player whose outgoing packets end up in the returned channel.
    public static CraftPlayer player(CraftWorld world, EmbeddedChannel channel) {
        CraftPlayer player = mock(CraftPlayer.class);
        when(player.getWorld()).thenReturn(world);

        Connection connection = mock(Connection.class);
        when(connection.isConnected()).thenReturn(true);
        connection.channel = channel;
        ServerGamePacketListenerImpl listener = mock(ServerGamePacketListenerImpl.class);
        setField(ServerCommonPacketListenerImpl.class, listener, "connection", connection);
        ServerPlayer serverPlayer = mock(ServerPlayer.class);
        serverPlayer.connection = listener;
        when(player.getHandle()).thenReturn(serverPlayer);
        return player;
    }

    /// A controller with only the fields RayTraceCallable reads, tracing diamond ore and treating stone as solid.
    public static ChunkPacketBlockControllerAntiXray controller(double rayTraceDistance, boolean rehideBlocks, double rehideDistance) {
        ChunkPacketBlockControllerAntiXray controller = mock(ChunkPacketBlockControllerAntiXray.class);
        boolean[] solid = new boolean[BLOCKSTATE_MAP.size()];
        boolean[] trace = new boolean[BLOCKSTATE_MAP.size()];
        Blocks.STONE.getStateDefinition().getPossibleStates().forEach(state -> solid[BLOCKSTATE_MAP.getId(state)] = true);
        Blocks.DIAMOND_ORE.getStateDefinition().getPossibleStates().forEach(state -> trace[BLOCKSTATE_MAP.getId(state)] = true);
        Class<?> type = ChunkPacketBlockControllerAntiXray.class;
        setField(type, controller, "rayTraceDistance", rayTraceDistance);
        setField(type, controller, "rehideBlocks", rehideBlocks);
        setField(type, controller, "rehideDistance", rehideDistance);
        setField(type, controller, "solidGlobal", solid);
        setField(type, controller, "traceGlobal", trace);
        setField(type, controller, "bypassRehideBlocks", null);
        return controller;
    }

    /// A stone wall in the plane z = wallZ, covering the given x range and all test section heights.
    public static void wallZ(Map<BlockPos, BlockState> states, int wallZ, int minX, int maxX) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = MIN_SECTION_Y << 4; y < (MIN_SECTION_Y + SECTION_COUNT) << 4; y++) {
                states.put(new BlockPos(x, y, wallZ), STONE);
            }
        }
    }

    public static ConcurrentMap<BlockPos, Boolean> snapshot(Map<BlockPos, Boolean> blocks) {
        return new ConcurrentHashMap<>(blocks);
    }

    public static Object getField(Class<?> type, Object target, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    public static void setField(Class<?> type, Object target, String name, Object value) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setStatic(Class<?> type, String name, Object value) {
        setField(type, null, name, value);
    }
}
