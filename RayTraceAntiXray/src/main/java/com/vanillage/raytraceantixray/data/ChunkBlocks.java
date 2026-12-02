package com.vanillage.raytraceantixray.data;

import com.google.common.annotations.VisibleForTesting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

/// The blocks hidden by Anti-Xray in one chunk packet.<br>
/// Instances are cached per packet and per player, so the chunk is only weakly referenced:
/// caching a {@link ChunkBlocks} must never keep an unloaded chunk (and its chunk holder) alive.
public class ChunkBlocks {

    private final Reference<LevelChunk> chunk;
    private final long key;
    private final ConcurrentMap<BlockPos, Boolean> blocks;
    private final AtomicBoolean dirty;

    public ChunkBlocks(LevelChunk chunk, Map<BlockPos, Boolean> blocks, boolean dirty) {
        this(new WeakReference<>(Objects.requireNonNull(chunk)), chunk.getPos().longKey(), blocks, dirty);
    }

    public ChunkBlocks(LevelChunk chunk, Map<BlockPos, Boolean> blocks) {
        this(chunk, blocks, true);
    }

    /// @param chunk a weak reference to the chunk, never a strong one
    /// @param key the coordinate key of the referenced chunk, captured while the chunk was still reachable
    @VisibleForTesting
    public ChunkBlocks(Reference<LevelChunk> chunk, long key, Map<BlockPos, Boolean> blocks, boolean dirty) {
        this.chunk = Objects.requireNonNull(chunk);
        this.key = key;
        this.blocks = new ConcurrentHashMap<>(blocks);
        this.dirty = new AtomicBoolean(dirty);
    }

    /// Returns the chunk, or null if it has been unloaded and garbage collected.<br>
    /// Resolve this once into a short-lived local variable and never store the result in a long-lived field.
    /// A non-null result may still be a chunk that has since been unloaded or replaced by a reload.
    public LevelChunk getChunk() {
        return chunk.get();
    }

    /// The coordinate key of the chunk (see {@link net.minecraft.world.level.ChunkPos#longKey()}), usable even after the chunk has been collected.
    /// It does not identify the world, a {@link WorldContext} is bound to a single world.
    public long getKey() {
        return key;
    }

    public ConcurrentMap<BlockPos, Boolean> getBlocks() {
        return blocks;
    }

    /// returns the dirty flag for this object
    public boolean isDirty() {
        return dirty.get();
    }

    /// sets the dirty flag of this object and returns the original value
    public boolean setDirty(boolean dirty) {
        return this.dirty.getAndSet(dirty);
    }

    /// copies data without transient values such as the dirty value
    public ChunkBlocks copyWithDataOnly() {
        // Share the reference instead of resolving it, so copying neither needs the chunk nor creates a strong edge to it.
        return new ChunkBlocks(chunk, key, blocks, true);
    }

}
