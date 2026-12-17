package xyz.jpenilla.squaremap.common.chunksnapshot;

import net.minecraft.world.level.chunk.storage.SerializableChunkData;

/**
 * Chunk NBT keys for which Minecraft does not expose constants.
 */
public final class ChunkDataKeys {
    public static final String RETROGEN = "retrogen";
    public static final String STATUS = SerializableChunkData.STATUS_TAG;
    public static final String SECTION_Y = "Y";
    public static final String BLOCK_STATES = "block_states";
    public static final String BIOMES = "biomes";

    private ChunkDataKeys() {
    }
}
