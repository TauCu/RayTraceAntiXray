package com.vanillage.raytraceantixray.data;

import com.vanillage.raytraceantixray.testing.TestFixtures;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.Map;

import static com.vanillage.raytraceantixray.testing.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChunkBlocksTest {

    private static final BlockPos ORE = new BlockPos(8, 66, 8);

    @BeforeAll
    static void bootstrap() {
        TestFixtures.bootstrap();
    }

    @Test
    void keyIsCapturedWhileTheChunkIsReachableAndSurvivesClearing() {
        LevelChunk chunk = chunk(world("overworld"), 3, -7, blocks());
        WeakReference<LevelChunk> reference = new WeakReference<>(chunk);
        ChunkBlocks chunkBlocks = new ChunkBlocks(reference, ChunkPos.pack(3, -7), hidden(ORE), true);

        reference.clear();

        assertNull(chunkBlocks.getChunk());
        assertEquals(ChunkPos.pack(3, -7), chunkBlocks.getKey());
        assertEquals(Map.of(ORE, true), chunkBlocks.getBlocks());
    }

    @Test
    void publicConstructorReadsThePositionOnlyOnce() {
        LevelChunk chunk = chunk(world("overworld"), 3, -7, blocks());
        ChunkBlocks chunkBlocks = new ChunkBlocks(chunk, hidden(ORE));

        assertSame(chunk, chunkBlocks.getChunk());
        assertEquals(ChunkPos.pack(3, -7), chunkBlocks.getKey());
        chunkBlocks.copyWithDataOnly().getKey();
        verify(chunk, times(1)).getPos();
    }

    @Test
    void doesNotHoldTheChunkOrAnyWorldHandleStrongly() {
        // Structural guard against the leak: plugin.packetChunkBlocksCache -> ChunkBlocks.chunk -> LevelChunk -> NewChunkHolder.
        assertNoStrongWorldStateFields(ChunkBlocks.class);
        assertNoStrongWorldStateFields(Result.class);
        for (RecordComponent component : Result.class.getRecordComponents()) {
            assertFalse(holdsWorldState(component.getType()), component.toString());
        }

        LevelChunk chunk = chunk(world("overworld"), 0, 0, blocks());
        ChunkBlocks chunkBlocks = new ChunkBlocks(chunk, hidden(ORE));
        assertInstanceOf(WeakReference.class, getField(ChunkBlocks.class, chunkBlocks, "chunk"));
        assertInstanceOf(WeakReference.class, getField(ChunkBlocks.class, chunkBlocks.copyWithDataOnly(), "chunk"));
    }

    @Test
    void copySharesTheWeakReferenceAndCopiesData() {
        LevelChunk chunk = chunk(world("overworld"), 1, 2, blocks());
        WeakReference<LevelChunk> reference = new WeakReference<>(chunk);
        ChunkBlocks original = new ChunkBlocks(reference, ChunkPos.pack(1, 2), hidden(ORE), false);

        ChunkBlocks copy = original.copyWithDataOnly();

        assertNotSame(original, copy);
        assertSame(chunk, copy.getChunk());
        assertEquals(original.getKey(), copy.getKey());
        assertEquals(original.getBlocks(), copy.getBlocks());
        assertNotSame(original.getBlocks(), copy.getBlocks());

        // The copy is independent per player.
        copy.getBlocks().put(ORE, false);
        assertTrue(original.getBlocks().get(ORE));

        // Clearing the shared reference clears the copy too: the copy adds no strong edge of its own.
        reference.clear();
        assertNull(copy.getChunk());
        assertNull(original.getChunk());
        assertEquals(ChunkPos.pack(1, 2), copy.getKey());
        assertNull(copy.copyWithDataOnly().getChunk());
    }

    @Test
    void dirtyFlagSemantics() {
        LevelChunk chunk = chunk(world("overworld"), 0, 0, blocks());
        ChunkBlocks defaultDirty = new ChunkBlocks(chunk, hidden(ORE));
        assertTrue(defaultDirty.isDirty());

        ChunkBlocks clean = new ChunkBlocks(chunk, hidden(ORE), false);
        assertFalse(clean.isDirty());
        assertFalse(clean.setDirty(true));
        assertTrue(clean.setDirty(false));
        assertFalse(clean.isDirty());

        // Copies are always dirty and don't change the original's flag.
        assertTrue(clean.copyWithDataOnly().isDirty());
        assertFalse(clean.isDirty());
    }

    @Test
    void constructorCopiesTheBlocksMap() {
        Map<BlockPos, Boolean> blocks = hidden(ORE);
        ChunkBlocks chunkBlocks = new ChunkBlocks(chunk(world("overworld"), 0, 0, blocks()), blocks);
        blocks.put(ORE.above(), true);
        assertEquals(Map.of(ORE, true), chunkBlocks.getBlocks());
    }

    private static void assertNoStrongWorldStateFields(Class<?> type) {
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertFalse(holdsWorldState(field.getType()), "strong reference to world state: " + field);
        }
    }

    private static boolean holdsWorldState(Class<?> type) {
        return type == Object.class
                || net.minecraft.world.level.chunk.ChunkAccess.class.isAssignableFrom(type)
                || net.minecraft.world.level.Level.class.isAssignableFrom(type)
                || org.bukkit.World.class.isAssignableFrom(type)
                || org.bukkit.Chunk.class.isAssignableFrom(type)
                || type.getName().contains("ChunkHolder");
    }
}
