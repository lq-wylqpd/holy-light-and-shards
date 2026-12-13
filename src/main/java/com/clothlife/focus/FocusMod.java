package com.clothlife.focus;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(FocusMod.ID)
public final class FocusMod {
    public static final String ID = "focus";
    private static final Logger LOGGER = LoggerFactory.getLogger(ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    private static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, ID);
    public static final RegistryObject<Item> FOCUS = ITEMS.register("focus", FocusMod::createFocusItem);
    public static final RegistryObject<EntityType<GlassShardProjectile>> GLASS_SHARD =
            ENTITIES.register("glass_shard", () -> EntityType.Builder.<GlassShardProjectile>of(GlassShardProjectile::new, MobCategory.MISC)
                    .sized(0.28f, 0.28f).clientTrackingRange(8).updateInterval(1).build("glass_shard"));
    public static final RegistryObject<RecipeSerializer<FocusRecipe>> FOCUS_RECIPE_SERIALIZER =
            RECIPE_SERIALIZERS.register("crafting_focus", FocusRecipe.Serializer::new);

    static boolean isWizardryLoaded() {
        return ModList.get().isLoaded("ebwizardry");
    }

    private static Item createFocusItem() {
        if (isWizardryLoaded()) {
            try {
                Class<?> cls = Class.forName("com.clothlife.focus.compat.WizardryFocusItem");
                Object item = cls.getDeclaredConstructor().newInstance();
                if (item instanceof Item created) {
                    LOGGER.info("Initialized Focus item with Electroblob's Wizardry Redux support");
                    return created;
                }
            } catch (Throwable t) {
                LOGGER.warn("Failed to initialize WizardryFocusItem, falling back to standalone FocusItem", t);
            }
        }
        return new FocusItem(new Item.Properties().stacksTo(1));
    }

    private static void registerWizardrySpellsIfLoaded(IEventBus modBus) {
        if (!isWizardryLoaded()) return;
        try {
            Class<?> cls = Class.forName("com.clothlife.focus.compat.WizardryFocusSpells");
            cls.getMethod("register", IEventBus.class).invoke(null, modBus);
            LOGGER.info("Registered Focus custom spells (focus:holy_light, focus:glass_shard) with Wizardry Redux");
        } catch (Throwable t) {
            LOGGER.warn("Failed to register WizardryFocusSpells; standalone spells remain active", t);
        }
    }

    private static void applyWizardryDefaultsIfLoaded(net.minecraft.world.item.ItemStack stack) {
        if (!isWizardryLoaded()) return;
        try {
            Class<?> cls = Class.forName("com.clothlife.focus.compat.WizardryFocusSpells");
            cls.getMethod("applyDefaultSpellsToStack", net.minecraft.world.item.ItemStack.class).invoke(null, stack);
        } catch (Throwable ignored) {
        }
    }

    public FocusMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, FocusConfig.SPEC, "focus-common.toml");
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register(modBus);
        ENTITIES.register(modBus);
        RECIPE_SERIALIZERS.register(modBus);
        registerWizardrySpellsIfLoaded(modBus);
        FocusNetwork.register();
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (!FocusConfig.isFocusItemEnabled()) return;
            if (event.getTabKey().equals(CreativeModeTabs.TOOLS_AND_UTILITIES)) {
                net.minecraft.world.item.ItemStack focusStack = new net.minecraft.world.item.ItemStack(FOCUS.get());
                applyWizardryDefaultsIfLoaded(focusStack);
                event.accept(focusStack);
            }
        });
        FocusCommand.init();
        if (!isWizardryLoaded()) {
            MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.event.TickEvent.ServerTickEvent event) -> {
                if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
                if (!FocusConfig.isFocusItemEnabled()) return;
                for (var player : event.getServer().getPlayerList().getPlayers()) FocusMana.tick(player);
            });
        }
        MinecraftForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                if (!isWizardryLoaded() && FocusConfig.isFocusItemEnabled()) FocusMana.sync(player);
                FocusStyles.sync(player);
                var data = player.getPersistentData();
                if (!data.getBoolean("focus_free_notice_shown")) {
                    data.putBoolean("focus_free_notice_shown", true);
                    player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                            "§e[圣光与碎片] §f免费开源作品（作者 §bLQ丶§f · github.com/lq-wylqpd）。花钱买的就是被倒卖狗坑了，别犹豫立刻去申请退款并差评！"));
                }
            }
        });
        MinecraftForge.EVENT_BUS.addListener((PlayerEvent.Clone event) ->
                FocusMana.copy(event.getOriginal().getUUID(), event.getEntity().getUUID()));
    }

    public static boolean isHoldingFocus(net.minecraft.world.entity.player.Player player) {
        if (player == null) return false;
        var main = player.getMainHandItem();
        if (main.is(FOCUS.get())) {
            return FocusConfig.isFocusItemEnabled();
        }
        return FocusWizardryBridge.isWizardryWand(main);
    }

    public static boolean isHoldingFocusOffhand(net.minecraft.world.entity.player.Player player) {
        if (player == null) return false;
        var off = player.getOffhandItem();
        if (off.is(FOCUS.get())) {
            return FocusConfig.isFocusItemEnabled();
        }
        return FocusWizardryBridge.isWizardryWand(off);
    }

    public static boolean isFloatingFocus(net.minecraft.world.entity.player.Player player) {
        return FocusConfig.isFocusItemEnabled()
                && isHoldingFocus(player)
                && !player.isPassenger()
                && !player.isSwimming()
                && !player.isFallFlying()
                && !player.onClimbable()
                && !player.isSleeping();
    }
}
