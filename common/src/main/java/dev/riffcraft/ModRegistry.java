package dev.riffcraft;

import dev.riffcraft.block.*;
import dev.riffcraft.item.*;
import dev.riffcraft.menu.PedalboardMenu;
import net.minecraft.core.component.DataComponentType;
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

import dev.riffcraft.platform.Platform;
import dev.riffcraft.platform.Reg;
import dev.riffcraft.platform.RegistryHelper;

import java.util.EnumMap;
import java.util.Map;

import static dev.riffcraft.RiffCraft.MODID;

public final class ModRegistry {
    private static final RegistryHelper R = Platform.get().registry();

    // ---------- 数据组件 ----------
    public static final Reg<DataComponentType<PedalSettings>> PEDAL_SETTINGS =
            R.component("pedal_settings", b -> b
                    .persistent(PedalSettings.CODEC).networkSynchronized(PedalSettings.STREAM_CODEC));
    /** 吉他的型号与配色（以后制琴时扩展木材等）。 */
    public static final Reg<DataComponentType<dev.riffcraft.catalog.GuitarSpec>> GUITAR_SPEC =
            R.component("guitar_spec", b -> b
                    .persistent(com.mojang.serialization.codecs.RecordCodecBuilder.<dev.riffcraft.catalog.GuitarSpec>create(i -> i.group(
                            com.mojang.serialization.Codec.STRING.fieldOf("model").forGetter(dev.riffcraft.catalog.GuitarSpec::modelId),
                            com.mojang.serialization.Codec.STRING.fieldOf("color").forGetter(dev.riffcraft.catalog.GuitarSpec::colorId)
                    ).apply(i, dev.riffcraft.catalog.GuitarSpec::new)))
                    .networkSynchronized(net.minecraft.network.codec.StreamCodec.composite(
                            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, dev.riffcraft.catalog.GuitarSpec::modelId,
                            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, dev.riffcraft.catalog.GuitarSpec::colorId,
                            dev.riffcraft.catalog.GuitarSpec::new)));
    /** 吉他的唯一 id：连接线插在"这一把"吉他上。 */
    public static final Reg<DataComponentType<java.util.UUID>> GUITAR_ID =
            R.component("guitar_id", b -> b
                    .persistent(net.minecraft.core.UUIDUtil.CODEC).networkSynchronized(net.minecraft.core.UUIDUtil.STREAM_CODEC));
    /** 吉他配对的无线接收器位置。 */
    public static final Reg<DataComponentType<net.minecraft.core.BlockPos>> WIRELESS_PAIR =
            R.component("wireless_pair", b -> b
                    .persistent(net.minecraft.core.BlockPos.CODEC).networkSynchronized(net.minecraft.core.BlockPos.STREAM_CODEC));

    /** 吉他上装的背带颜色（没有背带时不存在）。 */
    public static final Reg<DataComponentType<net.minecraft.world.item.DyeColor>> STRAP =
            R.component("strap", b -> b
                    .persistent(net.minecraft.world.item.DyeColor.CODEC).networkSynchronized(net.minecraft.world.item.DyeColor.STREAM_CODEC));
    /** 琴弦剩余寿命（演奏秒数）；没有 = 没上弦。 */
    public static final Reg<DataComponentType<Integer>> STRINGS =
            R.component("strings", b -> b
                    .persistent(com.mojang.serialization.Codec.intRange(0, StringRules.MAX_LIFE))
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT));
    /** 母带唱片的快照 id 与悬停摘要（J3）。 */
    public static final Reg<DataComponentType<dev.riffcraft.jam.disc.MasterDisc>> MASTER_DISC_DATA =
            R.component("master_disc", b -> b
                    .persistent(dev.riffcraft.jam.disc.MasterDisc.CODEC).networkSynchronized(dev.riffcraft.jam.disc.MasterDisc.STREAM_CODEC));
    /** 吉他琴弦（一套 6 根，铁制）。 */
    public static final Reg<StringsItem> GUITAR_STRINGS =
            R.item("guitar_strings", () -> new StringsItem(new Item.Properties().stacksTo(16)));
    /** 16 色背带物品：strap_<颜色>。 */
    public static final java.util.Map<net.minecraft.world.item.DyeColor, Reg<dev.riffcraft.item.StrapItem>> STRAPS = straps();

    private static java.util.Map<net.minecraft.world.item.DyeColor, Reg<dev.riffcraft.item.StrapItem>> straps() {
        var map = new java.util.EnumMap<net.minecraft.world.item.DyeColor, Reg<dev.riffcraft.item.StrapItem>>(net.minecraft.world.item.DyeColor.class);
        for (var c : net.minecraft.world.item.DyeColor.values()) {
            map.put(c, R.item("strap_" + c.getSerializedName(),
                    () -> new dev.riffcraft.item.StrapItem(new Item.Properties().stacksTo(16), c)));
        }
        return java.util.Collections.unmodifiableMap(map);
    }

    // ---------- 方块 ----------
    private static BlockBehaviour.Properties gear() {
        return BlockBehaviour.Properties.of().strength(1.2f).sound(SoundType.WOOL).noOcclusion();
    }

    public static final Reg<AmpHeadBlock> AMP_HEAD_BRIT =
            R.block("amp_head_brit", () -> new AmpHeadBlock(gear()));
    public static final Reg<CabinetBlock> CABINET_BRIT_412 =
            R.block("cabinet_brit_412", () -> new CabinetBlock(gear()));
    public static final Reg<AmpHeadBlock> AMP_HEAD_RECTO =
            R.block("amp_head_recto", () -> new AmpHeadBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.HIGH_GAIN));
    public static final Reg<AmpHeadBlock> AMP_HEAD_ROCKVAULT =
            R.block("amp_head_rockvault", () -> new AmpHeadBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.THICK));
    public static final Reg<CabinetBlock> CABINET_RECTO_412 =
            R.block("cabinet_recto_412", () -> new CabinetBlock(gear()));
    public static final Reg<ComboAmpBlock> AMP_COMBO_TWIN =
            R.block("amp_combo_twin", () -> new ComboAmpBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.CLEAN_US));
    public static final Reg<ComboAmpBlock> AMP_COMBO_AC =
            R.block("amp_combo_ac", () -> new ComboAmpBlock(gear(), dev.riffcraft.audio.dsp.AmpVoicing.CHIME));
    public static final Reg<PedalboardBlock> PEDALBOARD_SMALL = board("pedalboard_small", dev.riffcraft.signal.BoardSize.SMALL);
    public static final Reg<PedalboardBlock> PEDALBOARD_MEDIUM = board("pedalboard_medium", dev.riffcraft.signal.BoardSize.MEDIUM);
    public static final Reg<PedalboardBlock> PEDALBOARD_LARGE = board("pedalboard_large", dev.riffcraft.signal.BoardSize.LARGE);

    private static Reg<PedalboardBlock> board(String id, dev.riffcraft.signal.BoardSize size) {
        return R.block(id, () -> new PedalboardBlock(size,
                BlockBehaviour.Properties.of().strength(1.0f).sound(SoundType.METAL).noOcclusion()));
    }

    public static final Reg<BlockItem> AMP_HEAD_BRIT_ITEM = R.blockItem("amp_head_brit", AMP_HEAD_BRIT);
    public static final Reg<BlockItem> CABINET_BRIT_412_ITEM = R.blockItem("cabinet_brit_412", CABINET_BRIT_412);
    public static final Reg<BlockItem> AMP_HEAD_RECTO_ITEM = R.blockItem("amp_head_recto", AMP_HEAD_RECTO);
    public static final Reg<BlockItem> AMP_HEAD_ROCKVAULT_ITEM = R.blockItem("amp_head_rockvault", AMP_HEAD_ROCKVAULT);
    public static final Reg<BlockItem> CABINET_RECTO_412_ITEM = R.blockItem("cabinet_recto_412", CABINET_RECTO_412);
    public static final Reg<BlockItem> AMP_COMBO_TWIN_ITEM = R.blockItem("amp_combo_twin", AMP_COMBO_TWIN);
    public static final Reg<BlockItem> AMP_COMBO_AC_ITEM = R.blockItem("amp_combo_ac", AMP_COMBO_AC);
    public static final Reg<BlockItem> PEDALBOARD_SMALL_ITEM = R.blockItem("pedalboard_small", PEDALBOARD_SMALL);
    public static final Reg<BlockItem> PEDALBOARD_MEDIUM_ITEM = R.blockItem("pedalboard_medium", PEDALBOARD_MEDIUM);
    public static final Reg<BlockItem> PEDALBOARD_LARGE_ITEM = R.blockItem("pedalboard_large", PEDALBOARD_LARGE);

    // ---------- 物品 ----------
    // ---------- 旧版吉他（保留给旧存档，不在创造物品栏里；新吉他由 CatalogItems 按目录注册） ----------
    public static final Reg<GuitarItem> GUITAR_ST =
            R.item("guitar_st", () -> new GuitarItem(new Item.Properties().stacksTo(1), false));
    // ---------- 地上的效果器、无线接收器 ----------
    public static final Reg<dev.riffcraft.block.PedalBlock> PEDAL_BLOCK =
            R.block("pedal", () -> new dev.riffcraft.block.PedalBlock(BlockBehaviour.Properties.of().strength(0.8f).sound(SoundType.METAL).noOcclusion()));
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<dev.riffcraft.block.PedalBlockEntity>> PEDAL_BE =
            R.blockEntity("pedal", () -> BlockEntityType.Builder.of(dev.riffcraft.block.PedalBlockEntity::new, PEDAL_BLOCK.get()).build(null));
    public static final Reg<dev.riffcraft.block.WirelessReceiverBlock> WIRELESS_RECEIVER =
            R.block("wireless_receiver", () -> new dev.riffcraft.block.WirelessReceiverBlock(BlockBehaviour.Properties.of().strength(0.8f).sound(SoundType.METAL).noOcclusion()));
    // 吉他展示方块
    private static BlockBehaviour.Properties display(SoundType sound) {
        // 不能被活塞推动：展示柜上半格没有方块实体，被推走会让整个柜子消失、吉他掉出来
        return BlockBehaviour.Properties.of().strength(1.0f).sound(sound).noOcclusion()
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK);
    }
    public static final Reg<dev.riffcraft.block.GuitarStandBlock> GUITAR_STAND =
            R.block("guitar_stand", () -> new dev.riffcraft.block.GuitarStandBlock(display(SoundType.METAL)));
    public static final Reg<dev.riffcraft.block.GuitarWallHangerBlock> GUITAR_WALL_HANGER =
            R.block("guitar_wall_hanger", () -> new dev.riffcraft.block.GuitarWallHangerBlock(display(SoundType.WOOD)));
    public static final Reg<dev.riffcraft.block.GuitarDisplayCaseBlock> GUITAR_DISPLAY_CASE =
            R.block("guitar_display_case", () -> new dev.riffcraft.block.GuitarDisplayCaseBlock(display(SoundType.GLASS)));
    public static final Reg<BlockItem> GUITAR_STAND_ITEM = R.blockItem("guitar_stand", GUITAR_STAND);
    public static final Reg<BlockItem> GUITAR_WALL_HANGER_ITEM = R.blockItem("guitar_wall_hanger", GUITAR_WALL_HANGER);
    public static final Reg<BlockItem> GUITAR_DISPLAY_CASE_ITEM = R.blockItem("guitar_display_case", GUITAR_DISPLAY_CASE);
    public static final Reg<BlockEntityType<dev.riffcraft.block.GuitarDisplayBlockEntity>> GUITAR_DISPLAY_BE =
            R.blockEntity("guitar_display", () -> BlockEntityType.Builder.of(dev.riffcraft.block.GuitarDisplayBlockEntity::new,
                    GUITAR_STAND.get(), GUITAR_WALL_HANGER.get(), GUITAR_DISPLAY_CASE.get()).build(null));
    public static final Reg<BlockItem> WIRELESS_RECEIVER_ITEM = R.blockItem("wireless_receiver", WIRELESS_RECEIVER);
    // 四轨录音台（J2）：不能被活塞推动——推走会让歌和位置对不上
    public static final Reg<RecordingDeskBlock> RECORDING_DESK =
            R.block("recording_desk", () -> new RecordingDeskBlock(BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.METAL)
                    .noOcclusion().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));
    public static final Reg<BlockItem> RECORDING_DESK_ITEM = R.blockItem("recording_desk", RECORDING_DESK);
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<RecordingDeskBlockEntity>> RECORDING_DESK_BE =
            R.blockEntity("recording_desk", () -> BlockEntityType.Builder.of(RecordingDeskBlockEntity::new, RECORDING_DESK.get()).build(null));

    // 监听音箱（J3）：录音台主机的配套音箱，普通单格方块（配对逻辑由主机负责）
    public static final Reg<dev.riffcraft.block.MonitorSpeakerBlock> MONITOR_SPEAKER =
            R.block("monitor_speaker", () -> new dev.riffcraft.block.MonitorSpeakerBlock(BlockBehaviour.Properties.of()
                    .strength(1.5f).sound(SoundType.METAL).noOcclusion()));
    public static final Reg<BlockItem> MONITOR_SPEAKER_ITEM = R.blockItem("monitor_speaker", MONITOR_SPEAKER);

    // 唱机（J3）：Hi-Fi 柜 + 黑胶唱机，1 × 2 多方块（活塞推不动由多方块基类保证）
    public static final Reg<RecordPlayerBlock> RECORD_PLAYER =
            R.block("record_player", () -> new RecordPlayerBlock(BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.WOOD)
                    .noOcclusion()));
    public static final Reg<BlockItem> RECORD_PLAYER_ITEM = R.blockItem("record_player", RECORD_PLAYER);
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<RecordPlayerBlockEntity>> RECORD_PLAYER_BE =
            R.blockEntity("record_player", () -> BlockEntityType.Builder.of(RecordPlayerBlockEntity::new, RECORD_PLAYER.get()).build(null));

    // 唱片刻录机（J3）：机柜 + 刻纹车床，2 × 2 多方块；方块实体不存数据，只为挂 BER
    public static final Reg<dev.riffcraft.block.DiscBurnerBlock> DISC_BURNER =
            R.block("disc_burner", () -> new dev.riffcraft.block.DiscBurnerBlock(BlockBehaviour.Properties.of().strength(2.0f)
                    .sound(SoundType.METAL).noOcclusion()));
    public static final Reg<BlockItem> DISC_BURNER_ITEM = R.blockItem("disc_burner", DISC_BURNER);
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<dev.riffcraft.block.DiscBurnerBlockEntity>> DISC_BURNER_BE =
            R.blockEntity("disc_burner", () -> BlockEntityType.Builder.of(dev.riffcraft.block.DiscBurnerBlockEntity::new,
                    DISC_BURNER.get()).build(null));

    // 唱片（J3）：空白唱片可堆叠 16；母带唱片不可堆叠，每张对应一份快照
    public static final Reg<Item> BLANK_DISC =
            R.item("blank_disc", () -> new Item(new Item.Properties().stacksTo(16)));
    public static final Reg<MasterDiscItem> MASTER_DISC =
            R.item("master_disc", () -> new MasterDiscItem(new Item.Properties().stacksTo(1)));

    // ---------- 连接线 ----------
    public static final Reg<DataComponentType<dev.riffcraft.signal.CableEnd>> CABLE_START =
            R.component("cable_start", b -> b
                    .persistent(dev.riffcraft.entity.CableCodecs.END).networkSynchronized(dev.riffcraft.entity.CableCodecs.END_STREAM));
    public static final Reg<net.minecraft.world.entity.EntityType<dev.riffcraft.entity.CableEntity>> CABLE =
            R.entity("cable", () -> net.minecraft.world.entity.EntityType.Builder.<dev.riffcraft.entity.CableEntity>of(
                    dev.riffcraft.entity.CableEntity::new, net.minecraft.world.entity.MobCategory.MISC)
                    .sized(0.25f, 0.25f).clientTrackingRange(10).updateInterval(2).build("cable"));
    public static final java.util.Map<dev.riffcraft.signal.CableType, Reg<dev.riffcraft.item.CableItem>> CABLES =
            new java.util.EnumMap<>(dev.riffcraft.signal.CableType.class);
    static {
        for (dev.riffcraft.signal.CableType t : dev.riffcraft.signal.CableType.values()) {
            String id = switch (t) {
                case INSTRUMENT_3M -> "instrument_cable_3m";
                case INSTRUMENT_6M -> "instrument_cable_6m";
                case PATCH -> "patch_cable";
                case SPEAKER -> "speaker_cable";
            };
            CABLES.put(t, R.item(id, () -> new dev.riffcraft.item.CableItem(t, new Item.Properties().stacksTo(16))));
        }
    }

    public static Item cableItem(dev.riffcraft.signal.CableType t) { return CABLES.get(t).get(); }

    /** 旧版拨片（0.60 mm），保留给旧存档，不在创造物品栏里。 */
    public static final Reg<PickItem> PICK =
            R.item("pick", () -> new PickItem(new Item.Properties().stacksTo(16), 0.60f));
    /** 6 种厚度的拨片（Tortex 式按厚度配色）。 */
    public static final java.util.List<Reg<PickItem>> PICKS = PickGauges.ALL.stream()
            .map(g -> R.item(g.itemId(), () -> new PickItem(new Item.Properties().stacksTo(16), g.mm()))).toList();
    // 木吉他（带压电拾音器，同样可以插效果器板和箱头）
    public static final Reg<GuitarItem> GUITAR_MD28 =
            R.item("guitar_md28", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final Reg<GuitarItem> GUITAR_GJ200 =
            R.item("guitar_gj200", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final Reg<GuitarItem> GUITAR_T814CE =
            R.item("guitar_t814ce", () -> new GuitarItem(new Item.Properties().stacksTo(1), true));
    public static final java.util.List<Reg<GuitarItem>> LEGACY_GUITARS = java.util.List.of(GUITAR_ST, GUITAR_MD28, GUITAR_GJ200, GUITAR_T814CE);

    public static final Map<PedalType, Reg<PedalItem>> PEDALS = new EnumMap<>(PedalType.class);
    static {
        for (PedalType t : PedalType.values()) {
            PEDALS.put(t, R.item(t.itemId(), () -> new PedalItem(t, new Item.Properties().stacksTo(1))));
        }
    }

    // ---------- 方块实体 ----------
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<AmpHeadBlockEntity>> AMP_HEAD_BE =
            R.blockEntity("amp_head", () -> {
                java.util.List<Block> blocks = new java.util.ArrayList<>(java.util.List.of(AMP_HEAD_BRIT.get(), AMP_HEAD_RECTO.get(),
                        AMP_HEAD_ROCKVAULT.get(), AMP_COMBO_TWIN.get(), AMP_COMBO_AC.get()));
                dev.riffcraft.api.RiffCraftApi.sealAmpBlocks();
                for (var b : dev.riffcraft.api.RiffCraftApi.extraAmpBlocks()) blocks.add(b.get());   // 附属模组的箱头
                return BlockEntityType.Builder.of(AmpHeadBlockEntity::new, blocks.toArray(new Block[0])).build(null);
            });
    @SuppressWarnings("DataFlowIssue")
    public static final Reg<BlockEntityType<PedalboardBlockEntity>> PEDALBOARD_BE =
            R.blockEntity("pedalboard", () -> BlockEntityType.Builder.of(PedalboardBlockEntity::new, PEDALBOARD_SMALL.get(), PEDALBOARD_MEDIUM.get(), PEDALBOARD_LARGE.get()).build(null));

    // ---------- 界面 ----------
    public static final Reg<MenuType<PedalboardMenu>> PEDALBOARD_MENU =
            R.menuWithPos("pedalboard", PedalboardMenu::new);

    // ---------- 创造模式物品栏 ----------
    public static final Reg<CreativeModeTab> TAB = R.tab("main", () -> dev.riffcraft.platform.Platform.get().creativeTabBuilder()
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
                out.accept(RECORDING_DESK_ITEM.get());
                out.accept(MONITOR_SPEAKER_ITEM.get());
                out.accept(RECORD_PLAYER_ITEM.get());
                out.accept(DISC_BURNER_ITEM.get());
                out.accept(BLANK_DISC.get());
                out.accept(MASTER_DISC.get());
            }).build());

    /** 触发本类与吉他目录的静态注册（须在各加载器触发注册之前调用）。 */
    public static void register() {
        dev.riffcraft.item.CatalogItems.init();
        dev.riffcraft.guide.GuideTriggers.init();
    }

    private ModRegistry() {}
}
