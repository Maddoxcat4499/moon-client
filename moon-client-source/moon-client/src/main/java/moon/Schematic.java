package moon;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Reads a .litematic file into positions relative to its lowest corner. */
public final class Schematic {
    public final String name;
    public final Map<BlockPos, BlockState> blocks;

    private Schematic(String name, Map<BlockPos, BlockState> blocks) {
        this.name = name;
        this.blocks = blocks;
    }

    public static Schematic load(Path file) throws IOException {
        NbtCompound root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
        NbtCompound regions = root.getCompoundOrEmpty("Regions");
        Map<BlockPos, BlockState> raw = new HashMap<>();
        for (String key : regions.getKeys()) {
            NbtCompound region = regions.getCompoundOrEmpty(key);
            NbtCompound position = region.getCompoundOrEmpty("Position");
            NbtCompound size = region.getCompoundOrEmpty("Size");
            int sx = size.getInt("x", 0), sy = size.getInt("y", 0), sz = size.getInt("z", 0);
            int ox = position.getInt("x", 0) + (sx < 0 ? sx + 1 : 0);
            int oy = position.getInt("y", 0) + (sy < 0 ? sy + 1 : 0);
            int oz = position.getInt("z", 0) + (sz < 0 ? sz + 1 : 0);
            sx = Math.abs(sx); sy = Math.abs(sy); sz = Math.abs(sz);
            long volume = (long) sx * sy * sz;
            if (volume > 2_000_000) throw new IOException("Schematic is too large");

            NbtList paletteTag = region.getListOrEmpty("BlockStatePalette");
            List<BlockState> palette = new ArrayList<>();
            for (int i = 0; i < paletteTag.size(); i++) palette.add(readState(paletteTag.getCompoundOrEmpty(i)));
            long[] data = region.getLongArray("BlockStates").orElse(new long[0]);
            int bits = BitUnpack.bitsFor(palette.size());
            if (data.length * 64L < volume * bits) throw new IOException("Damaged block data");

            for (long i = 0; i < volume; i++) {
                int id = BitUnpack.get(data, bits, i);
                if (id >= palette.size()) continue;
                BlockState state = palette.get(id);
                if (state.isAir()) continue;
                int x = (int) (i % sx);
                int z = (int) ((i / sx) % sz);
                int y = (int) (i / ((long) sx * sz));
                raw.put(new BlockPos(ox + x, oy + y, oz + z), state);
            }
        }
        if (raw.isEmpty()) throw new IOException("No blocks in this schematic");

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        for (BlockPos p : raw.keySet()) {
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
        }
        Map<BlockPos, BlockState> shifted = new HashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : raw.entrySet()) {
            shifted.put(e.getKey().add(-minX, -minY, -minZ), e.getValue());
        }
        return new Schematic(file.getFileName().toString(), shifted);
    }

    private static BlockState readState(NbtCompound tag) {
        Block block = Registries.BLOCK.get(Identifier.of(tag.getString("Name", "minecraft:air")));
        BlockState state = block.getDefaultState();
        NbtCompound properties = tag.getCompoundOrEmpty("Properties");
        for (String key : properties.getKeys()) {
            Property<?> property = block.getStateManager().getProperty(key);
            if (property != null) state = apply(state, property, properties.getString(key, ""));
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> property, String value) {
        Optional<T> parsed = property.parse(value);
        return parsed.isPresent() ? state.with(property, parsed.get()) : state;
    }
}
