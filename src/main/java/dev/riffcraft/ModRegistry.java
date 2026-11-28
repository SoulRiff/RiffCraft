package dev.riffcraft;

import dev.riffcraft.block.*;
import dev.riffcraft.item.*;
import dev.riffcraft.menu.PedalboardMenu;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.Map;

import static dev.riffcraft.RiffCraft.MODID;

public final class ModRegistry {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, MODID);
    public static final DeferredRegister<DataComponentType<?>> COMPONENTS = DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, MODID);
    public static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);

    // ---------- 数据组件 ----------
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<PedalSettings>> PEDAL_SETTINGS =
            COMPONENTS.register("pedal_settings", () -> DataComponentType.<PedalSettings>builder()
                    .persistent(PedalSettings.CODEC).networkSynchronized(PedalSettings.STREAM_CODEC).build());
    /** 吉他的型号与配色（以后制琴时扩展木材等）。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<dev.riffcraft.catalog.GuitarSpec>> GUITAR_SPEC =
            COMPONENTS.register("guitar_spec", () -> DataComponentType.<dev.riffcraft.catalog.GuitarSpec>builder()
                    .persistent(com.mojang.serialization.codecs.RecordCodecBuilder.<dev.riffcraft.catalog.GuitarSpec>create(i -> i.group(
                            com.mojang.serialization.Codec.STRING.fieldOf("model").forGetter(dev.riffcraft.catalog.GuitarSpec::modelId),
                            com.mojang.serialization.Codec.STRING.fieldOf("color").forGetter(dev.riffcraft.catalog.GuitarSpec::colorId)
                    ).apply(i, dev.riffcraft.catalog.GuitarSpec::new)))
                    .networkSynchronized(net.minecraft.network.codec.StreamCodec.composite(
                            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, dev.riffcraft.catalog.GuitarSpec::modelId,
                            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, dev.riffcraft.catalog.GuitarSpec::colorId,
                            dev.riffcraft.catalog.GuitarSpec::new)).build());
    /** 吉他的唯一 id：连接线插在"这一把"吉他上。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<java.util.UUID>> GUITAR_ID =
            COMPONENTS.register("guitar_id", () -> DataComponentType.<java.util.UUID>builder()
                    .persistent(net.minecraft.core.UUIDUtil.CODEC).networkSynchronized(net.minecraft.core.UUIDUtil.STREAM_CODEC).build());
    /** 吉他配对的无线接收器位置。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<net.minecraft.core.BlockPos>> WIRELESS_PAIR =
            COMPONENTS.register("wireless_pair", () -> DataComponentType.<net.minecraft.core.BlockPos>builder()
                    .persistent(net.minecraft.core.BlockPos.CODEC).networkSynchronized(net.minecraft.core.BlockPos.STREAM_CODEC).build());

    /** 吉他上装的背带颜色（没有背带时不存在）。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<net.minecraft.world.item.DyeColor>> STRAP =
            COMPONENTS.register("strap", () -> DataComponentType.<net.minecraft.world.item.DyeColor>builder()
                    .persistent(net.minecraft.world.item.DyeColor.CODEC).networkSynchronized(net.minecraft.world.item.DyeColor.STREAM_CODEC).build());
    /** 琴弦剩余寿命（演奏秒数）；没有 = 没上弦。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> STRINGS =
            COMPONENTS.register("strings", () -> DataComponentType.<Integer>builder()
                    .persistent(com.mojang.serialization.Codec.intRange(0, StringRules.MAX_LIFE))
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT).build());
    /** 吉他琴弦（一套 6 根，铁制）。 */
    public static final DeferredItem<StringsItem> GUITAR_STRINGS =
            ITEMS.register("guitar_strings", () -> new StringsItem(new Item.Properties().stacksTo(16)));
    /** 16 色背带物品：strap_<颜色>。 */
    public static final java.util.Map<net.minecraft.world.item.DyeColor, DeferredItem<dev.riffcraft.item.StrapItem>> STRAPS = straps();

    private static java.util.Map<net.minecraft.world.item.DyeColor, DeferredItem<dev.riffcraft.item.StrapItem>> straps() {
        var map = new java.util.EnumMap<net.minecraft.world.item.DyeColor, DeferredItem<dev.riffcraft.item.StrapItem>>(net.minecraft.world.item.DyeColor.class);
        for (var c : net.minecraft.world.item.DyeColor.values()) {
            map.put(c, ITEMS.register("strap_" + c.getSerializedName(),
                    () -> new dev.riffcraft.item.StrapItem(new Item.Properties().stacksTo(16), c)));
        }
        return java.util.Collections.unmodifiableMap(map);
    }

    // ---------- 方块 ----------
    private static BlockBehaviour.Properties gear() {
        return BlockBehaviour.Properties.of().strength(1.2f).sound(SoundType.WOOL).noOcclusion();
    }

    public static final DeferredBlock<AmpHeadBlock> AMP_HEAD_BRIT =
            BLOCKS.register("amp_head_brit", () -> new AmpHeadBlock(gear()));
    public static final DeferredBlock<CabinetBlock> CABINET_BRIT_412 =
            BLOCKS.register("cabinet_brit_412", () -> new CabinetBlock(gear()));
    public static final DeferredBlock<AmpHeadBlock> AMP_HEAD_RECTO =
            BLOCKS.register("amp_head_recto", () -> new AmpHeadBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.HIGH_GAIN));
    public static final DeferredBlock<AmpHeadBlock> AMP_HEAD_ROCKVAULT =
            BLOCKS.register("amp_head_rockvault", () -> new AmpHeadBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.THICK));
    public static final DeferredBlock<CabinetBlock> CABINET_RECTO_412 =
            BLOCKS.register("cabinet_recto_412", () -> new CabinetBlock(gear()));
    public static final DeferredBlock<ComboAmpBlock> AMP_COMBO_TWIN =
            BLOCKS.register("amp_combo_twin", () -> new ComboAmpBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.CLEAN_US));
    public static final DeferredBlock<ComboAmpBlock> AMP_COMBO_AC =
            BLOCKS.register("amp_combo_ac", () -> new ComboAmpBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.CHIME));
    public static final DeferredBlock<PedalboardBlock> PEDALBOARD_SMALL = board("pedalboard_small", dev.riffcraft.signal.BoardSize.SMALL);
    public static final DeferredBlock<PedalboardBlock> PEDALBOARD_MEDIUM = board("pedalboard_medium", dev.riffcraft.signal.BoardSize.MEDIUM);
    public static final DeferredBlock<PedalboardBlock> PEDALBOARD_LARGE = board("pedalboard_large", dev.riffcraft.signal.BoardSize.LARGE);

    private static DeferredBlock<PedalboardBlock> board(String id, dev.riffcraft.signal.BoardSize size) {
        return BLOCKS.register(id, () -> new PedalboardBlock(size,
                BlockBehaviour.Properties.of().strength(1.0f).sound(SoundType.METAL).noOcclusion()));
    }

    public static final DeferredItem<BlockItem> AMP_HEAD_BRIT_ITEM = ITEMS.registerSimpleBlockItem("amp_head_brit", AMP_HEAD_BRIT);
    public static final DeferredItem<BlockItem> CABINET_BRIT_412_ITEM = ITEMS.registerSimpleBlockItem("cabinet_brit_412", CABINET_BRIT_412);
    public static final DeferredItem<BlockItem> AMP_HEAD_RECTO_ITEM = ITEMS.registerSimpleBlockItem("amp_head_recto", AMP_HEAD_RECTO);
    public static final DeferredItem<BlockItem> AMP_HEAD_ROCKVAULT_ITEM = ITEMS.registerSimpleBlockItem("amp_head_rockvault", AMP_HEAD_ROCKVAULT);
    public static final DeferredItem<BlockItem> CABINET_RECTO_412_ITEM = ITEMS.registerSimpleBlockItem("cabinet_recto_412", CABINET_RECTO_412);
    public static final DeferredItem<BlockItem> AMP_COMBO_TWIN_ITEM = ITEMS.registerSimpleBlockItem("amp_combo_twin", AMP_COMBO_TWIN);
    public static final DeferredItem<BlockItem> AMP_COMBO_AC_ITEM = ITEMS.registerSimpleBlockItem("amp_combo_ac", AMP_COMBO_AC);
    public static final DeferredItem<BlockItem> PEDALBOARD_SMALL_ITEM = ITEMS.registerSimpleBlockItem("pedalboard_small", PEDALBOARD_SMALL);
    public static final DeferredItem<BlockItem> PEDALBOARD_MEDIUM_ITEM = ITEMS.registerSimpleBlockItem("pedalboard_medium", PEDALBOARD_MEDIUM);
    public static final DeferredItem<BlockItem> PEDALBOARD_LARGE_ITEM = ITEMS.registerSimpleBlockItem("pedalboard_large", PEDALBOARD_LARGE);

    // ---------- 物品 ----------
    // ---------- 旧版吉他（保留给旧存档，不在创造物品栏里；新吉他由 CatalogItems 按目录注册） ----------
    public static final DeferredItem<GuitarItem> GUITAR_ST =
            ITEMS.register("guitar_st", () -> new GuitarItem(new Item.Properties().stacksTo(1), false));
    // ---------- 地上的效果器、无线接收器 ----------
    public static final DeferredBlock<dev.riffcraft.block.PedalBlock> PEDAL_BLOCK =
            BLOCKS.register("pedal", () -> new dev.riffcraft.block.PedalBlock(BlockBehaviour.Properties.of().strength(0.8f).sound(SoundType.METAL).noOcclusion()));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<dev.riffcraft.block.PedalBlockEntity>> PEDAL_BE =
            BLOCK_ENTITIES.register("pedal", () -> BlockEntityType.Builder.of(dev.riffcraft.block.PedalBlockEntity::new, PEDAL_BLOCK.get()).build(null));
    public static final DeferredBlock<dev.riffcraft.block.WirelessReceiverBlock> WIRELESS_RECEIVER =
            BLOCKS.register("wireless_receiver", () -> new dev.riffcraft.block.WirelessReceiverBlock(BlockBehaviour.Properties.of().strength(0.8f).sound(SoundType.METAL).noOcclusion()));
    // 吉他展示方块
    private static BlockBehaviour.Properties display(SoundType sound) {
        // 不能被活塞推动：展示柜上半格没有方块实体，被推走会让整个柜子消失、吉他掉出来
        return BlockBehaviour.Properties.of().strength(1.0f).sound(sound).noOcclusion()
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK);
    }
    public static final DeferredBlock<dev.riffcraft.block.GuitarStandBlock> GUITAR_STAND =
            BLOCKS.register("guitar_stand", () -> new dev.riffcraft.block.GuitarStandBlock(display(SoundType.METAL)));
    public static final DeferredBlock<dev.riffcraft.block.GuitarWallHangerBlock> GUITAR_WALL_HANGER =
            BLOCKS.register("guitar_wall_hanger", () -> new dev.riffcraft.block.GuitarWallHangerBlock(display(SoundType.WOOD)));
    public static final DeferredBlock<dev.riffcraft.block.GuitarDisplayCaseBlock> GUITAR_DISPLAY_CASE =
            BLOCKS.register("guitar_display_case", () -> new dev.riffcraft.block.GuitarDisplayCaseBlock(display(SoundType.GLASS)));
    public static final DeferredItem<BlockItem> GUITAR_STAND_ITEM = ITEMS.registerSimpleBlockItem("guitar_stand", GUITAR_STAND);
    public static final DeferredItem<BlockItem> GUITAR_WALL_HANGER_ITEM = ITEMS.registerSimpleBlockItem("guitar_wall_hanger", GUITAR_WALL_HANGER);
    public static final DeferredItem<BlockItem> GUITAR_DISPLAY_CASE_ITEM = ITEMS.registerSimpleBlockItem("guitar_display_case", GUITAR_DISPLAY_CASE);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<dev.riffcraft.block.GuitarDisplayBlockEntity>> GUITAR_DISPLAY_BE =
            BLOCK_ENTITIES.register("guitar_display", () -> BlockEntityType.Builder.of(dev.riffcraft.block.GuitarDisplayBlockEntity::new,
                    GUITAR_STAND.get(), GUITAR_WALL_HANGER.get(), GUITAR_DISPLAY_CASE.get()).build(null));
    public static final DeferredItem<BlockItem> WIRELESS_RECEIVER_ITEM = ITEMS.registerSimpleBlockItem("wireless_receiver", WIRELESS_RECEIVER);

    // ---------- 连接线 ----------
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<dev.riffcraft.signal.CableEnd>> CABLE_START =
            COMPONENTS.register("cable_start", () -> DataComponentType.<dev.riffcraft.signal.CableEnd>builder()
                    .persistent(dev.riffcraft.entity.CableCodecs.END).networkSynchronized(dev.riffcraft.entity.CableCodecs.END_STREAM).build());
    public static final DeferredHolder<net.minecraft.world.entity.EntityType<?>, net.minecraft.world.entity.EntityType<dev.riffcraft.entity.CableEntity>> CABLE =
            ENTITIES.register("cable", () -> net.minecraft.world.entity.EntityType.Builder.<dev.riffcraft.entity.CableEntity>of(
                    dev.riffcraft.entity.CableEntity::new, net.minecraft.world.entity.MobCategory.MISC)
                    .sized(0.25f, 0.25f).clientTrackingRange(10).updateInterval(2).build("cable"));
    public static final java.util.Map<dev.riffcraft.signal.CableType, DeferredItem<dev.riffcraft.item.CableItem>> CABLES =
            new java.util.EnumMap<>(dev.riffcraft.signal.CableType.class);
    static {
        for (dev.riffcraft.signal.CableType t : dev.riffcraft.signal.CableType.values()) {
            String id = switch (t) {
                case INSTRUMENT_3M -> "instrument_cable_3m";
                case INSTRUMENT_6M -> "instrument_cable_6m";
                case PATCH -> "patch_cable";
                case SPEAKER -> "speaker_cable";
            };
            CABLES.put(t, ITEMS.register(id, () -> new dev.riffcraft.item.CableItem(t, new Item.Properties().stacksTo(16))));
        }
    }

    public static Item cableItem(dev.riffcraft.signal.CableType t) { return CABLES.get(t).get(); }

    /** 旧版拨片（0.60 mm），保留给旧存档，不在创造物品栏里。 */
    public static final DeferredItem<PickItem> PICK =
            ITEMS.register("pick", () -> new PickItem(new Item.Properties().stacksTo(16), 0.60f));
    /** 6 种厚度的拨片（Tortex 式按厚度配色）。 */
    public static final java.util.List<DeferredItem<PickItem>> PICKS = PickGauges.ALL.stream()
            .map(g -> ITEMS.register(g.itemId(), () -> new PickItem(new Item.Properties().stacksTo(16), g.mm()))).toList();
    // 木吉他（带压电拾音器，同样可以插效果器板和箱头）
    public static final DeferredItem<GuitarItem> GUITAR_MD28 =
            ITEMS.register("guitar_md28", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final DeferredItem<GuitarItem> GUITAR_GJ200 =
            ITEMS.register("guitar_gj200", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final DeferredItem<GuitarItem> GUITAR_T814CE =
            ITEMS.register("guitar_t814ce", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final java.util.List<DeferredItem<GuitarItem>> LEGACY_GUITARS = java.util.List.of(GUITAR_ST, GUITAR_MD28, GUITAR_GJ200, GUITAR_T814CE);

    public static final Map<PedalType, DeferredItem<PedalItem>> PEDALS = new EnumMap<>(PedalType.class);
    static {
        for (PedalType t : PedalType.values()) {
            PEDALS.put(t, ITEMS.register(t.itemId(), () -> new PedalItem(t, new Item.Properties().stacksTo(1))));
        }
    }

    // ---------- 方块实体 ----------
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AmpHeadBlockEntity>> AMP_HEAD_BE =
            BLOCK_ENTITIES.register("amp_head", () -> {
                java.util.List<Block> blocks = new java.util.ArrayList<>(java.util.List.of(AMP_HEAD_BRIT.get(), AMP_HEAD_RECTO.get(),
                        AMP_HEAD_ROCKVAULT.get(), AMP_COMBO_TWIN.get(), AMP_COMBO_AC.get()));
                for (var b : dev.riffcraft.api.RiffCraftApi.extraAmpBlocks()) blocks.add(b.get());   // 附属模组的箱头
                return BlockEntityType.Builder.of(AmpHeadBlockEntity::new, blocks.toArray(new Block[0])).build(null);
            });
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PedalboardBlockEntity>> PEDALBOARD_BE =
            BLOCK_ENTITIES.register("pedalboard", () -> BlockEntityType.Builder.of(PedalboardBlockEntity::new, PEDALBOARD_SMALL.get(), PEDALBOARD_MEDIUM.get(), PEDALBOARD_LARGE.get()).build(null));

    // ---------- 界面 ----------
    public static final DeferredHolder<MenuType<?>, MenuType<PedalboardMenu>> PEDALBOARD_MENU =
            MENUS.register("pedalboard", () -> IMenuTypeExtension.create(
                    (id, inv, buf) -> new PedalboardMenu(id, inv, buf.readBlockPos(), buf.readVarInt())));

    // ---------- 创造模式物品栏 ----------
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.riffcraft"))
            .icon(() -> {
                var g = dev.riffcraft.item.CatalogItems.GUITARS.get("guitar_modern_t_eco_matte_black_gold");
                if (g == null) g = dev.riffcraft.item.CatalogItems.GUITARS.values().iterator().next();   // 目录改名后不崩溃
                return new ItemStack(g.get());
            })
            .displayItems((params, out) -> {
                for (var g : dev.riffcraft.item.CatalogItems.GUITARS.values()) {
                    ItemStack st = new ItemStack(g.get());           // 创造物品栏里的琴是上好弦的；合成出来的没上弦
                    st.set(STRINGS.get(), StringRules.MAX_LIFE);
                    out.accept(st);
                }
                out.accept(GUITAR_STRINGS.get());
                for (var p : PICKS) out.accept(p.get());
                for (var strap : STRAPS.values()) out.accept(strap.get());
                out.accept(GUITAR_STAND_ITEM.get());
                out.accept(GUITAR_WALL_HANGER_ITEM.get());
                out.accept(GUITAR_DISPLAY_CASE_ITEM.get());
                out.accept(WIRELESS_RECEIVER_ITEM.get());
                for (dev.riffcraft.signal.CableType t : dev.riffcraft.signal.CableType.values()) out.accept(cableItem(t));
                out.accept(AMP_HEAD_BRIT_ITEM.get());
                out.accept(CABINET_BRIT_412_ITEM.get());
                out.accept(AMP_HEAD_RECTO_ITEM.get());
                out.accept(CABINET_RECTO_412_ITEM.get());
                out.accept(AMP_HEAD_ROCKVAULT_ITEM.get());
                out.accept(AMP_COMBO_TWIN_ITEM.get());
                out.accept(AMP_COMBO_AC_ITEM.get());
                out.accept(PEDALBOARD_SMALL_ITEM.get());
                out.accept(PEDALBOARD_MEDIUM_ITEM.get());
                out.accept(PEDALBOARD_LARGE_ITEM.get());
                for (PedalType t : PedalType.values()) out.accept(PEDALS.get(t).get());
            }).build());

    public static void register(IEventBus bus) {
        dev.riffcraft.item.CatalogItems.init();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
        COMPONENTS.register(bus);
        TABS.register(bus);
    }

    private ModRegistry() {}
}
