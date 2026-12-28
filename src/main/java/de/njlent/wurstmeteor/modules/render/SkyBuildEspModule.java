package de.njlent.wurstmeteor.modules.render;

import meteordevelopment.meteorclient.settings.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public class SkyBuildEspModule extends ChunkScanEspModule {
    private static final Set<String> NATURAL_BLOCKS = Set.of(
        "stone", "grass_block", "dirt", "coarse_dirt", "podzol", "mycelium", "gravel", "clay", "sand", "red_sand", "sandstone", "red_sandstone",
        "granite", "diorite", "andesite", "tuff", "calcite", "smooth_basalt", "deepslate", "cobbled_deepslate", "snow", "snow_block", "powder_snow",
        "ice", "packed_ice", "blue_ice", "water", "lava", "dripstone_block", "pointed_dripstone", "moss_block", "moss_carpet",
        "short_grass", "tall_grass", "fern", "large_fern", "dead_bush", "bamboo", "cactus", "sugar_cane", "vine",
        // Plants that also grow on mountains.
        "bush", "firefly_bush", "leaf_litter", "wildflowers", "pink_petals", "sweet_berry_bush", "dandelion", "poppy", "allium", "azure_bluet",
        "oxeye_daisy", "cornflower", "lily_of_the_valley", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "bee_nest"
    );
    private static final List<String> NATURAL_SUFFIXES = List.of("_ore", "_log", "_wood", "_leaves", "_sapling", "_stem", "_hyphae");
    private static final List<String> NATURAL_PARTS = List.of("mushroom", "azalea", "lichen", "vines", "roots");
    // End cities can be higher than the limit.
    private static final Set<String> END_CITY_BLOCKS = Set.of(
        "end_stone_bricks", "end_stone_brick_slab", "end_stone_brick_stairs", "end_stone_brick_wall", "end_rod",
        "magenta_stained_glass", "magenta_wall_banner"
    );

    private final Setting<Integer> yLimit = sgGeneral.add(new IntSetting.Builder()
        .name("y-limit")
        .description("Only blocks at or above this height are highlighted.")
        .defaultValue(200)
        .range(-64, 500)
        .sliderRange(200, 500)
        .onChanged(value -> rescan())
        .build()
    );

    private final Setting<List<Block>> ignoredOverworld = sgGeneral.add(new BlockListSetting.Builder()
        .name("ignored-overworld-blocks")
        .description("Blocks to ignore in the Overworld. By default these are the ones that generate naturally.")
        .defaultValue(findBlocks(SkyBuildEspModule::isNatural))
        .onChanged(value -> {
            ignoredInOverworld = toSet(value);
            rescan();
        })
        .build()
    );

    private final Setting<List<Block>> ignoredEnd = sgGeneral.add(new BlockListSetting.Builder()
        .name("ignored-end-blocks")
        .description("Blocks to ignore in the End. By default these are the ones that End cities are made of.")
        .defaultValue(findBlocks(path -> path.startsWith("purpur_") || END_CITY_BLOCKS.contains(path)))
        .onChanged(value -> {
            ignoredInEnd = toSet(value);
            rescan();
        })
        .build()
    );

    private Set<Block> ignoredInOverworld = toSet(ignoredOverworld.get());
    private Set<Block> ignoredInEnd = toSet(ignoredEnd.get());

    public SkyBuildEspModule() {
        super("sky-build-esp", "Finds player-made builds high up in the sky, in the Overworld and the End.");
    }

    private static List<Block> findBlocks(Predicate<String> predicate) {
        return BuiltInRegistries.BLOCK.stream()
            .filter(block -> !block.defaultBlockState().isAir() && predicate.test(BuiltInRegistries.BLOCK.getKey(block).getPath()))
            .toList();
    }

    private static boolean isNatural(String path) {
        return NATURAL_BLOCKS.contains(path) || NATURAL_SUFFIXES.stream().anyMatch(path::endsWith) || NATURAL_PARTS.stream().anyMatch(path::contains);
    }

    @Override
    protected boolean isSupportedDimension() {
        return mc.level.dimension() == Level.OVERWORLD || mc.level.dimension() == Level.END;
    }

    @Override
    protected int minScanY() {
        return yLimit.get();
    }

    @Override
    protected boolean matches(Block block, int y) {
        if (block == Blocks.VOID_AIR) return false;
        return !(mc.level.dimension() == Level.END ? ignoredInEnd : ignoredInOverworld).contains(block);
    }

    @Override
    protected String describeTargets() {
        return "blocks above Y=" + yLimit.get();
    }
}
