package com.zero624.smpcore.enchant;

import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import com.zero624.smpcore.menu.MainMenuGui;
import com.zero624.smpcore.util.GuiReturnRegistry;
import com.zero624.smpcore.util.SoundHelper;
import com.zero624.smpcore.util.XpHelper;
import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

public class EnchantShopGui extends SimpleGui {
    private static final Random RANDOM = new Random();
    private static final int PAGE_SIZE = 36; // slots 9..44

    enum EnchantTier {
        COMMON("일반", ChatFormatting.WHITE, 0.90, 0.10, 500L, 150L),
        RARE("희귀", ChatFormatting.AQUA, 0.70, 0.10, 800L, 250L),
        EPIC("영웅", ChatFormatting.LIGHT_PURPLE, 0.50, 0.10, 1200L, 400L),
        LEGENDARY("전설", ChatFormatting.GOLD, 0.30, 0.0, 2500L, 0L),
        SPECIAL("특수", ChatFormatting.RED, 0.10, 0.0, 2500L, 2500L);

        final String label;
        final ChatFormatting color;
        final double level1Rate;
        final double rateDropPerLevel;
        final long baseCost;
        final long costPerLevel;

        EnchantTier(String label, ChatFormatting color, double level1Rate, double rateDropPerLevel, long baseCost, long costPerLevel) {
            this.label = label;
            this.color = color;
            this.level1Rate = level1Rate;
            this.rateDropPerLevel = rateDropPerLevel;
            this.baseCost = baseCost;
            this.costPerLevel = costPerLevel;
        }
    }

    record VanillaUpgradeDef(
            ResourceKey<Enchantment> key,
            String name,
            Item icon,
            int vanillaMax,
            EnchantTier tier,
            String requiredBookKey // non-null for soul_speed, swift_sneak, wind_burst
    ) {
        static VanillaUpgradeDef of(ResourceKey<Enchantment> key, String name, Item icon, int vanillaMax, EnchantTier tier) {
            return new VanillaUpgradeDef(key, name, icon, vanillaMax, tier, null);
        }

        static VanillaUpgradeDef specialBook(ResourceKey<Enchantment> key, String name, Item icon, int vanillaMax, String bookKey) {
            return new VanillaUpgradeDef(key, name, icon, vanillaMax, EnchantTier.SPECIAL, bookKey);
        }

        int maxLevel() {
            return vanillaMax > 1 ? vanillaMax * 2 : 1;
        }

        long costForNextLevel(int nextLevel) {
            if (key.equals(Enchantments.MENDING)) {
                return 3000L;
            }
            if (tier == EnchantTier.SPECIAL) {
                return 2500L * nextLevel;
            }
            return tier.baseCost + (long) (nextLevel - 1) * tier.costPerLevel;
        }

        double rateForNextLevel(int nextLevel) {
            if (requiredBookKey != null) {
                return 1.00; // 100% when consuming a Special Upgrade Book
            }
            if (nextLevel > vanillaMax) {
                return 0.05; // Fixed 5% for all transcendent (overcap) levels
            }
            if (key.equals(Enchantments.MENDING)) {
                return 0.10; // 10%
            }
            if (key.equals(Enchantments.FROST_WALKER)) {
                if (nextLevel == 1) return 0.20;
                return 0.10;
            }
            if (tier == EnchantTier.LEGENDARY) {
                return 0.30;
            }
            return Math.max(0.10, tier.level1Rate - (nextLevel - 1) * tier.rateDropPerLevel);
        }

        double curseMultiplier() {
            return key.equals(Enchantments.MENDING) ? 2.0 : 1.0;
        }
    }

    // All 41 non-curse vanilla enchantments categorized by the 5-tier system
    private static final List<VanillaUpgradeDef> VANILLA_UPGRADES = List.of(
            // [일반] 레벨1 90% (-10%/Lv) | 500G (+150G/Lv)
            VanillaUpgradeDef.of(Enchantments.EFFICIENCY, "효율 (Efficiency)", Items.GOLDEN_PICKAXE, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.UNBREAKING, "내구성 (Unbreaking)", Items.ANVIL, 3, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.SHARPNESS, "날카로움 (Sharpness)", Items.DIAMOND_SWORD, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.SMITE, "강타 (Smite)", Items.GOLDEN_SWORD, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.BANE_OF_ARTHROPODS, "살충 (Bane of Arthropods)", Items.SPIDER_EYE, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.POWER, "힘 (Power)", Items.BOW, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.IMPALING, "찌르기 (Impaling)", Items.NAUTILUS_SHELL, 5, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.PROTECTION, "보호 (Protection)", Items.IRON_CHESTPLATE, 4, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.FIRE_PROTECTION, "화염으로부터 보호", Items.MAGMA_CREAM, 4, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.BLAST_PROTECTION, "폭발로부터 보호", Items.TNT, 4, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.PROJECTILE_PROTECTION, "발사체로부터 보호", Items.SHIELD, 4, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.LUCK_OF_THE_SEA, "바다의 행운", Items.COD, 3, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.LURE, "미끼 (Lure)", Items.FISHING_ROD, 3, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.PIERCING, "관통 (Piercing)", Items.TIPPED_ARROW, 4, EnchantTier.COMMON),
            VanillaUpgradeDef.of(Enchantments.DENSITY, "육중 (Density)", Items.MACE, 5, EnchantTier.COMMON),

            // [희귀] 레벨1 70% (-10%/Lv) | 800G (+250G/Lv)
            VanillaUpgradeDef.of(Enchantments.KNOCKBACK, "밀치기 (Knockback)", Items.PISTON, 2, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.FIRE_ASPECT, "발화 (Fire Aspect)", Items.BLAZE_POWDER, 2, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.SWEEPING_EDGE, "휩쓸기 (Sweeping Edge)", Items.IRON_SWORD, 3, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.RESPIRATION, "호흡 (Respiration)", Items.TURTLE_HELMET, 3, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.LOYALTY, "충성 (Loyalty)", Items.TRIDENT, 3, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.RIPTIDE, "급류 (Riptide)", Items.WATER_BUCKET, 3, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.PUNCH, "밀어내기 (Punch)", Items.SLIME_BALL, 2, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.QUICK_CHARGE, "빠른 장전 (Quick Charge)", Items.CROSSBOW, 3, EnchantTier.RARE),
            VanillaUpgradeDef.of(Enchantments.DEPTH_STRIDER, "물갈퀴 (Depth Strider)", Items.PRISMARINE_SHARD, 3, EnchantTier.RARE),

            // [영웅] 레벨1 50% (-10%/Lv) | 1,200G (+400G/Lv)
            VanillaUpgradeDef.of(Enchantments.FORTUNE, "행운 (Fortune)", Items.DIAMOND, 3, EnchantTier.EPIC),
            VanillaUpgradeDef.of(Enchantments.LOOTING, "약탈 (Looting)", Items.EMERALD, 3, EnchantTier.EPIC),
            VanillaUpgradeDef.of(Enchantments.LUNGE, "돌진 (Lunge)", Items.IRON_SPEAR, 3, EnchantTier.EPIC),
            VanillaUpgradeDef.of(Enchantments.BREACH, "격파 (Breach)", Items.HEAVY_CORE, 4, EnchantTier.EPIC),
            VanillaUpgradeDef.of(Enchantments.THORNS, "가시 (Thorns)", Items.CACTUS, 3, EnchantTier.EPIC),
            VanillaUpgradeDef.of(Enchantments.FEATHER_FALLING, "가벼운 착지", Items.PHANTOM_MEMBRANE, 4, EnchantTier.EPIC),

            // [전설] 레벨1 30% | 2,500G
            VanillaUpgradeDef.of(Enchantments.SILK_TOUCH, "섬세한 손길", Items.FEATHER, 1, EnchantTier.LEGENDARY),
            VanillaUpgradeDef.of(Enchantments.AQUA_AFFINITY, "친수성", Items.HEART_OF_THE_SEA, 1, EnchantTier.LEGENDARY),
            VanillaUpgradeDef.of(Enchantments.FLAME, "화염 (Flame)", Items.FIRE_CHARGE, 1, EnchantTier.LEGENDARY),
            VanillaUpgradeDef.of(Enchantments.INFINITY, "무한 (Infinity)", Items.SPECTRAL_ARROW, 1, EnchantTier.LEGENDARY),
            VanillaUpgradeDef.of(Enchantments.CHANNELING, "집전 (Channeling)", Items.COPPER_INGOT, 1, EnchantTier.LEGENDARY),
            VanillaUpgradeDef.of(Enchantments.MULTISHOT, "다중 발사 (Multishot)", Items.ARROW, 1, EnchantTier.LEGENDARY),

            // [특수] 특수 확률 / 강화서 소모
            VanillaUpgradeDef.of(Enchantments.MENDING, "수선 (Mending)", Items.EXPERIENCE_BOTTLE, 1, EnchantTier.SPECIAL),
            VanillaUpgradeDef.of(Enchantments.FROST_WALKER, "차가운 걸음", Items.BLUE_ICE, 2, EnchantTier.SPECIAL),
            VanillaUpgradeDef.specialBook(Enchantments.SOUL_SPEED, "영혼 가속", Items.SOUL_SAND, 3, "minecraft:soul_speed"),
            VanillaUpgradeDef.specialBook(Enchantments.SWIFT_SNEAK, "신속한 잠행", Items.ECHO_SHARD, 3, "minecraft:swift_sneak"),
            VanillaUpgradeDef.specialBook(Enchantments.WIND_BURST, "돌풍 (Wind Burst)", Items.WIND_CHARGE, 3, "minecraft:wind_burst")
    );

    private static final Map<ResourceKey<Enchantment>, VanillaUpgradeDef> VANILLA_BY_KEY;
    static {
        Map<ResourceKey<Enchantment>, VanillaUpgradeDef> map = new HashMap<>();
        for (VanillaUpgradeDef def : VANILLA_UPGRADES) {
            map.put(def.key(), def);
        }
        VANILLA_BY_KEY = Map.copyOf(map);
    }

    static VanillaUpgradeDef findVanillaDef(Holder<Enchantment> holder) {
        if (holder == null) return null;
        return holder.unwrapKey().map(VANILLA_BY_KEY::get).orElse(null);
    }

    private static final long PURIFY_CONFIRM_DEBOUNCE_MS = 350L;

    private enum AttemptOutcome { NONE, SUCCESS, FAIL }

    private final EconomyService economy;
    private final SmpConfig config;
    private final SimpleContainer targetContainer;
    private final Runnable returnCallback;
    private boolean customTab = false;
    private int page = 0;
    private boolean refreshing = false;
    private boolean titleInitialized = false;
    private long cachedBalance = 0L;
    private AttemptOutcome lastOutcome = AttemptOutcome.NONE;
    private String lastOutcomeLabel = "";
    private int consecutiveFails = 0;
    private long consecutiveFailCost = 0L;
    private long purifyArmedAtMs = 0L;
    private long purifyConfirmUntilMs = 0L;
    private int tickCounter = 0;

    public EnchantShopGui(ServerPlayer player, EconomyService economy, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.economy = economy;
        this.config = config;
        this.cachedBalance = economy.getBalance(player.getUUID());
        this.targetContainer = new SimpleContainer(1) {
            @Override
            public int getMaxStackSize() {
                return 1;
            }

            @Override
            public void setChanged() {
                super.setChanged();
                if (!refreshing) {
                    sanitizeTargetItem();
                    page = 0;
                    lastOutcome = AttemptOutcome.NONE;
                    lastOutcomeLabel = "";
                    consecutiveFails = 0;
                    consecutiveFailCost = 0L;
                    purifyArmedAtMs = 0L;
                    purifyConfirmUntilMs = 0L;
                    refreshUi(false);
                }
            }
        };
        this.returnCallback = () -> GuiReturnRegistry.returnContainerToPlayer(player, targetContainer);
        refreshUi(true);
    }

    private void sanitizeTargetItem() {
        ItemStack stack = targetContainer.getItem(0);
        if (stack.isEmpty()) return;
        if (!player.isCreative() && !player.isSpectator() && EnchantSecurityHelper.sanitizeStackInPlace(stack)) {
            EnchantSecurityHelper.notifyStripped(player);
        }
        EnchantValueHelper.syncValueLore(stack);
    }

    private static boolean isNormalClick(ClickType type) {
        return type == ClickType.MOUSE_LEFT
                || type == ClickType.MOUSE_RIGHT
                || type == ClickType.MOUSE_LEFT_SHIFT
                || type == ClickType.MOUSE_RIGHT_SHIFT;
    }

    @Override
    public boolean stillValid() {
        return player.isAlive() && !player.isRemoved();
    }

    @Override
    public boolean canSpectatorsClick() {
        return false;
    }

    @Override
    public boolean onAnyClick(int index, ClickType type, ContainerInput action) {
        if (!player.isAlive() || player.isRemoved()) {
            return false;
        }
        return super.onAnyClick(index, type, action);
    }

    @Override
    public void onOpen() {
        GuiReturnRegistry.track(player.getUUID(), returnCallback);
    }

    @Override
    public void onTick() {
        tickCounter++;
        if (purifyConfirmUntilMs > 0L && System.currentTimeMillis() > purifyConfirmUntilMs) {
            purifyConfirmUntilMs = 0L;
            purifyArmedAtMs = 0L;
            updateCursePurifySlot();
        }
        if (tickCounter % 60 == 0) {
            updateBalanceSlot();
            updateCursePurifySlot();
        }
    }

    private void cleanupOnClose() {
        GuiReturnRegistry.untrack(player.getUUID(), returnCallback);
        returnCallback.run();
    }

    @Override
    public void onManualClose() {
        cleanupOnClose();
    }

    @Override
    public void onRemoved() {
        cleanupOnClose();
    }

    private ItemStack getTargetItem() {
        return targetContainer.getItem(0);
    }

    private void refreshUi() {
        refreshUi(false);
    }

    private void refreshUi(boolean updateTitle) {
        refreshing = true;
        try {
            refreshUiInternal(updateTitle);
        } finally {
            refreshing = false;
        }
    }

    private void updateBalanceSlot() {
        cachedBalance = economy.getBalance(player.getUUID());
        double baseCursePct = config.enchantCurseChance * 100.0;
        double mendingCursePct = baseCursePct * 2.0;
        this.setSlot(7, new GuiElementBuilder(Items.GOLD_INGOT)
                .setName(Component.literal("보유 재화: " + config.formatMoney(cachedBalance))
                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("실패 시 장비는 파괴되지 않습니다!").withStyle(ChatFormatting.GREEN))
                .addLoreLine(Component.literal(String.format("저주 확률: 일반 %.2f%% / 수선 %.2f%%", baseCursePct, mendingCursePct))
                        .withStyle(ChatFormatting.RED)));
    }

    private void updateLastResultSlot() {
        if (lastOutcome == AttemptOutcome.NONE) return;
        if (lastOutcome == AttemptOutcome.SUCCESS) {
            this.setSlot(6, new GuiElementBuilder(Items.DYE.lime())
                    .glow()
                    .setName(Component.literal("✔ 최근 결과: 강화 성공!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(lastOutcomeLabel).withStyle(ChatFormatting.WHITE)));
        } else {
            GuiElementBuilder failIcon = new GuiElementBuilder(Items.DYE.red())
                    .setName(Component.literal("✘ 최근 결과: 강화 실패 (연속 " + consecutiveFails + "회)")
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("대상: " + lastOutcomeLabel).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("연속 실패 소모 비용: -" + config.formatMoney(consecutiveFailCost))
                            .withStyle(ChatFormatting.YELLOW))
                    .addLoreLine(Component.literal("장비는 안전하게 보존되었습니다.").withStyle(ChatFormatting.GREEN));
            this.setSlot(6, failIcon);
        }
    }

    private void refreshUiInternal(boolean updateTitle) {
        sanitizeTargetItem();

        for (int i = 0; i < 54; i++) {
            if (i == 4) continue;
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.purple())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            if (i == 4) continue;
            this.setSlot(i, filler);
        }
        for (int i = 45; i < 54; i++) {
            this.setSlot(i, filler);
        }

        // Tabs
        GuiElementBuilder tabVanilla = new GuiElementBuilder(Items.ANVIL)
                .setName(Component.literal((!customTab ? "▶ " : "") + "바닐라 인챈트 강화 (41종)")
                        .withStyle(style -> style.withColor(ChatFormatting.AQUA).withBold(!customTab).withItalic(false)))
                .addLoreLine(Component.literal("일반 / 희귀 / 영웅 / 전설 / 특수 5계급").withStyle(ChatFormatting.GRAY))
                .addLoreLine(Component.literal("※ 영혼 가속·신속한 잠행·돌풍은 [특수 강화서] 1권 소모 (100%)").withStyle(ChatFormatting.YELLOW))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    if (customTab) {
                        customTab = false;
                        page = 0;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi(true);
                    }
                });
        if (!customTab) tabVanilla.glow();
        this.setSlot(1, tabVanilla);

        GuiElementBuilder tabCustom = new GuiElementBuilder(Items.ENCHANTED_BOOK)
                .setName(Component.literal((customTab ? "▶ " : "") + "커스텀 인챈트 (4종)")
                        .withStyle(style -> style.withColor(ChatFormatting.LIGHT_PURPLE).withBold(customTab).withItalic(false)))
                .addLoreLine(Component.literal("3x3 채광, 자동 제련, 자동 재파종, 낚시 행운").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    if (!customTab) {
                        customTab = true;
                        page = 0;
                        SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                        refreshUi(true);
                    }
                });
        if (customTab) tabCustom.glow();
        this.setSlot(2, tabCustom);

        // Visual guides flanking the real item input slot (slot 4)
        this.setSlot(3, new GuiElementBuilder(Items.STAINED_GLASS_PANE.lime())
                .setName(Component.literal("강화할 장비를 오른쪽 슬롯에 넣으세요 ▶")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("클릭 또는 Shift+클릭으로 투입/회수").withStyle(ChatFormatting.GRAY)));
        if (this.getCustomSlot(4) == null) {
            Slot inputSlot = new Slot(targetContainer, 0, 0, 0, Slot.Section.INPUT);
            inputSlot.index = 4;
            this.setSlot(4, inputSlot);
        }
        this.setSlot(5, new GuiElementBuilder(Items.STAINED_GLASS_PANE.lime())
                .setName(Component.literal("◀ 강화할 장비를 왼쪽 슬롯에 넣으세요")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("창을 닫으면 장비는 자동으로 인벤토리에 반환됩니다.").withStyle(ChatFormatting.GRAY)));

        ItemStack held = getTargetItem();

        // Last enhancement result indicator (slot 6) & Balance info (slot 7)
        updateBalanceSlot();
        updateLastResultSlot();

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(type -> {
                    if (isNormalClick(type)) this.close();
                }));

        if (customTab) {
            renderCustomEnchants(held);
        } else {
            renderVanillaUpgrades(held);
        }

        // Back to Main Menu (slot 45)
        this.setSlot(45, new GuiElementBuilder(Items.COMPASS)
                .setName(Component.literal("◀ 통합 메뉴로 돌아가기").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                .addLoreLine(Component.literal("/menu 메인 허브로 이동").withStyle(ChatFormatting.GRAY))
                .setCallback(type -> {
                    if (!isNormalClick(type)) return;
                    SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                    cleanupOnClose();
                    MainMenuGui.openFor(player);
                }));

        // Curse Purification button (slot 53)
        updateCursePurifySlot();

        // Update title AFTER populating slots so forceUpdateAll sends fresh slots without 1-tick flash
        if (updateTitle || !titleInitialized) {
            titleInitialized = true;
            this.setTitle(Component.literal("인챈트 강화소 " + (customTab ? "[커스텀 인챈트]" : "[계급별 바닐라 강화]"))
                    .withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD));
        }
    }

    private void renderCustomEnchants(ItemStack held) {
        int[] slots = {20, 22, 24, 31};
        CustomEnchantType[] types = CustomEnchantType.values();
        for (int i = 0; i < types.length && i < slots.length; i++) {
            CustomEnchantType type = types[i];
            boolean alreadyHas = CustomEnchantHelper.hasEnchant(held, type);
            boolean compatible = type.canApplyTo(held);

            boolean canAfford = cachedBalance >= type.cost();
            GuiElementBuilder el = new GuiElementBuilder(type.icon())
                    .setName(Component.literal("✦ " + type.displayName())
                            .withStyle(type.color(), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal(type.description()).withStyle(ChatFormatting.GRAY))
                    .addLoreLine(Component.literal("적용 가능: " + type.requiredToolLabel()).withStyle(ChatFormatting.AQUA))
                    .addLoreLine(Component.empty())
                    .addLoreLine(Component.literal("비용: " + config.formatMoney(type.cost())
                            + (canAfford || alreadyHas ? "" : " (잔액 부족)"))
                            .withStyle(canAfford || alreadyHas ? ChatFormatting.YELLOW : ChatFormatting.RED))
                    .addLoreLine(Component.literal(String.format("성공 확률: %.0f%% (실패 시 장비 보존)", type.successRate() * 100))
                            .withStyle(ChatFormatting.GREEN));

            if (alreadyHas) {
                el.glow();
                el.addLoreLine(Component.literal("✔ 이미 부여된 인챈트입니다.").withStyle(ChatFormatting.GOLD));
            } else if (!compatible) {
                el.addLoreLine(Component.literal("✘ 현재 슬롯의 장비에는 적용 불가").withStyle(ChatFormatting.RED));
            } else {
                el.addLoreLine(Component.literal("▶ 클릭하여 강화 시도").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
                el.setCallback(click -> {
                    if (isNormalClick(click)) tryApplyCustomEnchant(type);
                });
            }

            this.setSlot(slots[i], el);
        }
    }

    private void tryApplyCustomEnchant(CustomEnchantType type) {
        ItemStack held = getTargetItem();
        if (!type.canApplyTo(held) || CustomEnchantHelper.hasEnchant(held, type)) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
            refreshUi();
            return;
        }

        boolean paid = economy.withdraw(player.getUUID(), player.getName().getString(), type.cost(), "ENCHANT_CUSTOM:" + type.key());
        if (!paid) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
            player.sendSystemMessage(Component.literal("[강화소] 잔액이 부족합니다. 필요: " + config.formatMoney(type.cost()))
                    .withStyle(ChatFormatting.RED));
            return;
        }
        if (com.zero624.smpcore.SmpCoreMod.getQuests() != null) {
            com.zero624.smpcore.SmpCoreMod.getQuests().onEnchantAttempted(player);
        }

        if (RANDOM.nextDouble() <= type.successRate()) {
            CustomEnchantHelper.applyEnchant(held, type);
            EnchantValueHelper.syncValueLore(held);
            lastOutcome = AttemptOutcome.SUCCESS;
            lastOutcomeLabel = "✦ " + type.displayName();
            consecutiveFails = 0;
            consecutiveFailCost = 0L;
            SoundHelper.play(player, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.2f);
            player.sendSystemMessage(Component.literal("[강화소] ")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                    .append(Component.literal("강화 성공! ").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal(type.displayName() + " 인챈트가 부여되었습니다!").withStyle(ChatFormatting.WHITE)));
        } else {
            lastOutcome = AttemptOutcome.FAIL;
            lastOutcomeLabel = "✦ " + type.displayName();
            consecutiveFails++;
            consecutiveFailCost += type.cost();
            if (com.zero624.smpcore.SmpCoreMod.getChallenges() != null) {
                com.zero624.smpcore.SmpCoreMod.getChallenges().onEnhanceFail(player, type.cost());
            }
            SoundHelper.play(player, SoundEvents.ANVIL_LAND, 0.6f, 0.7f);
            player.sendSystemMessage(Component.literal("[강화소] ")
                    .withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                    .append(Component.literal("강화 실패... ").withStyle(ChatFormatting.RED))
                    .append(Component.literal("장비는 안전하게 보존되었습니다. (-" + config.formatMoney(type.cost()) + ")")
                            .withStyle(ChatFormatting.GRAY)));
        }
        tryRollCurse(held, 1.0);
        refreshUi();
    }

    private void renderVanillaUpgrades(ItemStack held) {
        var registry = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);

        List<VanillaUpgradeDef> filtered = new ArrayList<>();
        for (VanillaUpgradeDef def : VANILLA_UPGRADES) {
            Optional<Holder.Reference<Enchantment>> holderOpt = registry.get(def.key());
            if (holderOpt.isEmpty()) continue;
            if (held.isEmpty() || holderOpt.get().value().canEnchant(held)) {
                filtered.add(def);
            }
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) filtered.size() / PAGE_SIZE));
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int start = page * PAGE_SIZE;
        int end = Math.min(filtered.size(), start + PAGE_SIZE);

        ItemEnchantments existingEnchants = held.isEmpty()
                ? ItemEnchantments.EMPTY
                : EnchantmentHelper.getEnchantmentsForCrafting(held);

        for (int idx = start; idx < end; idx++) {
            VanillaUpgradeDef def = filtered.get(idx);
            Holder<Enchantment> holder = registry.get(def.key()).orElseThrow();
            int currentLevel = held.isEmpty() ? 0 : EnchantmentHelper.getItemEnchantmentLevel(holder, held);
            int nextLevel = currentLevel + 1;
            boolean maxed = currentLevel >= def.maxLevel();
            boolean compatible = !held.isEmpty() && holder.value().canEnchant(held);
            boolean conflicts = !held.isEmpty() && currentLevel == 0 && hasConflict(existingEnchants, holder);

            long cost = def.costForNextLevel(nextLevel);
            double rate = def.rateForNextLevel(nextLevel);
            boolean isOvercap = nextLevel > def.vanillaMax();

            GuiElementBuilder el = new GuiElementBuilder(def.icon())
                    .setName(Component.literal("[" + def.tier().label + "] " + def.name()
                            + (currentLevel > 0 ? " (현재 Lv." + currentLevel + ")" : ""))
                            .withStyle(def.tier().color, ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("최대 레벨: Lv." + def.maxLevel()
                            + (def.vanillaMax() > 1 ? " (바닐라 2배 초월)" : "")).withStyle(ChatFormatting.GRAY));

            if (held.isEmpty()) {
                el.addLoreLine(Component.literal("1레벨 비용: " + config.formatMoney(def.costForNextLevel(1))).withStyle(ChatFormatting.YELLOW));
                el.addLoreLine(Component.literal(String.format("1레벨 성공 확률: %.0f%%", def.rateForNextLevel(1) * 100)).withStyle(ChatFormatting.GREEN));
                if (def.requiredBookKey() != null) {
                    el.addLoreLine(Component.literal("필요 재료: [특수 강화서] 1권 소모").withStyle(ChatFormatting.LIGHT_PURPLE));
                }
                el.addLoreLine(Component.literal("상단 가운데 슬롯에 장비를 넣어주세요.").withStyle(ChatFormatting.DARK_GRAY));
            } else if (maxed) {
                el.glow();
                el.addLoreLine(Component.literal("✔ 최대 레벨 달성!").withStyle(ChatFormatting.GOLD));
            } else if (conflicts) {
                el.addLoreLine(Component.literal("✘ 기존 부여된 인챈트와 호환 불가").withStyle(ChatFormatting.RED));
            } else if (!compatible) {
                el.addLoreLine(Component.literal("✘ 현재 슬롯의 장비에 적용 불가").withStyle(ChatFormatting.RED));
            } else {
                if (isOvercap) {
                    el.addLoreLine(Component.literal("★ 초월 강화 구간!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                }
                boolean canAfford = cachedBalance >= cost;
                el.addLoreLine(Component.literal("다음 단계: Lv." + nextLevel).withStyle(ChatFormatting.YELLOW));
                el.addLoreLine(Component.literal("비용: " + config.formatMoney(cost) + (canAfford ? "" : " (잔액 부족)"))
                        .withStyle(canAfford ? ChatFormatting.YELLOW : ChatFormatting.RED));
                el.addLoreLine(Component.literal(String.format("성공 확률: %.0f%% (실패 시 장비 보존)", rate * 100))
                        .withStyle(ChatFormatting.GREEN));
                if (def.curseMultiplier() > 1.0) {
                    el.addLoreLine(Component.literal(String.format("⚠ 저주 확률 2배 적용 (%.2f%%)", config.enchantCurseChance * def.curseMultiplier() * 100.0))
                            .withStyle(ChatFormatting.RED));
                }
                if (def.requiredBookKey() != null) {
                    int ownedBooks = EnchantSecurityHelper.countSpecialBooks(player, def.requiredBookKey());
                    el.addLoreLine(Component.literal("필요 재료: [특수 강화서] 1권 (보유: " + ownedBooks + "권)")
                            .withStyle(ownedBooks > 0 ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.RED));
                }
                el.addLoreLine(Component.literal("▶ 클릭하여 강화 시도").withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
                el.setCallback(click -> {
                    if (isNormalClick(click)) tryVanillaUpgrade(def, holder, currentLevel, nextLevel, cost, rate);
                });
            }

            this.setSlot(9 + (idx - start), el);
        }

        if (totalPages > 1) {
            if (page > 0) {
                this.setSlot(48, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("◀ 이전 페이지").withStyle(ChatFormatting.YELLOW))
                        .setCallback(() -> {
                            page--;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }));
            }
            this.setSlot(49, new GuiElementBuilder(Items.BOOK)
                    .setName(Component.literal("페이지 " + (page + 1) + " / " + totalPages)
                            .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD)));
            if (page < totalPages - 1) {
                this.setSlot(50, new GuiElementBuilder(Items.ARROW)
                        .setName(Component.literal("다음 페이지 ▶").withStyle(ChatFormatting.YELLOW))
                        .setCallback(() -> {
                            page++;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }));
            }
        }
    }

    private boolean hasConflict(ItemEnchantments existing, Holder<Enchantment> candidate) {
        for (Holder<Enchantment> h : existing.keySet()) {
            if (h.equals(candidate)) continue;
            // Allow Silk Touch and Fortune to coexist (Silk Touch only triggers while sneaking)
            boolean isSilkFortunePair = (h.is(Enchantments.SILK_TOUCH) && candidate.is(Enchantments.FORTUNE))
                    || (h.is(Enchantments.FORTUNE) && candidate.is(Enchantments.SILK_TOUCH));
            if (isSilkFortunePair) continue;
            if (!Enchantment.areCompatible(h, candidate)) {
                return true;
            }
        }
        return false;
    }

    private void tryVanillaUpgrade(
            VanillaUpgradeDef def,
            Holder<Enchantment> holder,
            int expectedLevel,
            int nextLevel,
            long cost,
            double rate
    ) {
        sanitizeTargetItem();
        ItemStack held = getTargetItem();
        if (held.isEmpty() || !holder.value().canEnchant(held)) {
            refreshUi();
            return;
        }
        int current = EnchantmentHelper.getItemEnchantmentLevel(holder, held);
        if (current != expectedLevel || current >= def.maxLevel()) {
            refreshUi();
            return;
        }
        if (current == 0 && hasConflict(EnchantmentHelper.getEnchantmentsForCrafting(held), holder)) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
            refreshUi();
            return;
        }

        // Check special book requirement before charging gold
        if (def.requiredBookKey() != null) {
            if (EnchantSecurityHelper.countSpecialBooks(player, def.requiredBookKey()) <= 0) {
                SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
                player.sendSystemMessage(Component.literal("[강화소] 인벤토리에 해당 [특수 강화서]가 필요합니다!")
                        .withStyle(ChatFormatting.RED));
                return;
            }
        }

        boolean paid = economy.withdraw(player.getUUID(), player.getName().getString(), cost, "ENCHANT_UPGRADE:" + def.name() + ":" + nextLevel);
        if (!paid) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
            player.sendSystemMessage(Component.literal("[강화소] 잔액이 부족합니다. 필요: " + config.formatMoney(cost))
                    .withStyle(ChatFormatting.RED));
            return;
        }
        if (com.zero624.smpcore.SmpCoreMod.getQuests() != null) {
            com.zero624.smpcore.SmpCoreMod.getQuests().onEnchantAttempted(player);
        }

        if (def.requiredBookKey() != null) {
            EnchantSecurityHelper.consumeSpecialBook(player, def.requiredBookKey());
        }

        if (RANDOM.nextDouble() <= rate) {
            EnchantmentHelper.updateEnchantments(held, mutable -> mutable.set(holder, nextLevel));
            EnchantSecurityHelper.approveVanillaEnchant(held, holder, nextLevel);
            EnchantValueHelper.syncValueLore(held);
            lastOutcome = AttemptOutcome.SUCCESS;
            lastOutcomeLabel = "[" + def.tier().label + "] " + def.name() + " Lv." + nextLevel;
            consecutiveFails = 0;
            consecutiveFailCost = 0L;
            SoundHelper.play(player, SoundEvents.ENCHANTMENT_TABLE_USE, 0.9f, 1.15f);
            player.sendSystemMessage(Component.literal("[강화소] ")
                    .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                    .append(Component.literal("강화 성공! ").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal("[" + def.tier().label + "] " + def.name() + " Lv." + nextLevel + " 달성!")
                            .withStyle(ChatFormatting.WHITE)));

            // Broadcast server-wide announcement when an overcap (transcendent) enchant succeeds
            if (nextLevel > def.vanillaMax() && player.level().getServer() != null) {
                String oddsText = rate >= 1.0
                        ? "님이 [특수 강화서]로 "
                        : String.format("님이 %.0f%% 확률을 뚫고 ", rate * 100.0);
                player.level().getServer().getPlayerList().broadcastSystemMessage(
                        Component.literal("★ [초월 강화 성공!] ")
                                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                                .append(Component.literal(player.getName().getString())
                                        .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                                .append(Component.literal(oddsText)
                                        .withStyle(ChatFormatting.WHITE))
                                .append(held.copy().getDisplayName())
                                .append(Component.literal("에 ")
                                        .withStyle(ChatFormatting.WHITE))
                                .append(Component.literal("[" + def.tier().label + "] " + def.name() + " Lv." + nextLevel)
                                        .withStyle(def.tier().color, ChatFormatting.BOLD))
                                .append(Component.literal(" 초월에 성공했습니다!!")
                                        .withStyle(ChatFormatting.GOLD)),
                        false
                );
            }
        } else {
            lastOutcome = AttemptOutcome.FAIL;
            lastOutcomeLabel = "[" + def.tier().label + "] " + def.name() + " Lv." + nextLevel;
            consecutiveFails++;
            consecutiveFailCost += cost;
            if (com.zero624.smpcore.SmpCoreMod.getChallenges() != null) {
                com.zero624.smpcore.SmpCoreMod.getChallenges().onEnhanceFail(player, cost);
            }
            SoundHelper.play(player, SoundEvents.ANVIL_LAND, 0.6f, 0.7f);
            if (rate <= 0.10) {
                // Avoid flooding chat during rapid low-odds/overcap attempts; GUI slot 6 also tracks full streak
                player.sendOverlayMessage(Component.literal("[강화소] 강화 실패 (연속 " + consecutiveFails
                        + "회 | -" + config.formatMoney(cost) + ") — 장비 보존")
                        .withStyle(ChatFormatting.RED));
            } else {
                player.sendSystemMessage(Component.literal("[강화소] ")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal("강화 실패... ").withStyle(ChatFormatting.RED))
                        .append(Component.literal("장비는 안전하게 보존되었습니다. (-" + config.formatMoney(cost) + ")")
                                .withStyle(ChatFormatting.GRAY)));
            }
        }
        tryRollCurse(held, def.curseMultiplier());
        refreshUi();
    }

    private void tryRollCurse(ItemStack held, double multiplier) {
        double chance = config.enchantCurseChance * multiplier;
        if (held.isEmpty() || chance <= 0.0) return;
        if (RANDOM.nextDouble() >= chance) return;

        var registry = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var bindingOpt = registry.get(Enchantments.BINDING_CURSE);
        var vanishingOpt = registry.get(Enchantments.VANISHING_CURSE);

        List<Holder<Enchantment>> candidates = new ArrayList<>();
        if (bindingOpt.isPresent()
                && bindingOpt.get().value().canEnchant(held)
                && EnchantmentHelper.getItemEnchantmentLevel(bindingOpt.get(), held) == 0) {
            candidates.add(bindingOpt.get());
        }
        if (vanishingOpt.isPresent()
                && vanishingOpt.get().value().canEnchant(held)
                && EnchantmentHelper.getItemEnchantmentLevel(vanishingOpt.get(), held) == 0) {
            candidates.add(vanishingOpt.get());
        }
        if (candidates.isEmpty()) return;

        Holder<Enchantment> curse = candidates.get(RANDOM.nextInt(candidates.size()));
        EnchantmentHelper.updateEnchantments(held, mutable -> mutable.set(curse, 1));
        EnchantSecurityHelper.approveVanillaEnchant(held, curse, 1);

        String curseName = curse.is(Enchantments.BINDING_CURSE) ? "귀속 저주" : "소실 저주";
        SoundHelper.play(player, SoundEvents.ELDER_GUARDIAN_CURSE, 1.0f, 0.8f);

        var server = player.level().getServer();
        if (server != null) {
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("☠ [저주 발동!!] ")
                            .withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD)
                            .append(Component.literal(String.format("%.2f%% 확률을 뚫고 ", chance * 100.0))
                                    .withStyle(ChatFormatting.RED))
                            .append(Component.literal(player.getName().getString())
                                    .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                            .append(Component.literal("님의 ")
                                    .withStyle(ChatFormatting.RED))
                            .append(held.copy().getDisplayName())
                            .append(Component.literal("에 ")
                                    .withStyle(ChatFormatting.RED))
                            .append(Component.literal("[" + curseName + "]")
                                    .withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD))
                            .append(Component.literal("가 깃들었습니다!!")
                                    .withStyle(ChatFormatting.RED)),
                    false
            );
        }
    }

    private List<Holder<Enchantment>> getCursesOnItem(ItemStack stack) {
        List<Holder<Enchantment>> curses = new ArrayList<>();
        if (stack.isEmpty()) return curses;
        ItemEnchantments existing = EnchantmentHelper.getEnchantmentsForCrafting(stack);
        for (Holder<Enchantment> holder : existing.keySet()) {
            if (holder.is(EnchantmentTags.CURSE)) {
                curses.add(holder);
            }
        }
        return curses;
    }

    private static String formatCurseName(Holder<Enchantment> curse) {
        if (curse.is(Enchantments.BINDING_CURSE)) return "귀속 저주";
        if (curse.is(Enchantments.VANISHING_CURSE)) return "소실 저주";
        return curse.value().description().getString();
    }

    private void updateCursePurifySlot() {
        ItemStack held = getTargetItem();
        List<Holder<Enchantment>> curses = getCursesOnItem(held);
        int reqLevels = Math.max(1, config.enchantCursePurifyLevels);
        int reqXp = XpHelper.xpForLevel(reqLevels);
        int currentXp = XpHelper.getTotalXpPoints(player);
        boolean enoughXp = currentXp >= reqXp;
        boolean confirming = purifyConfirmUntilMs > System.currentTimeMillis() && !curses.isEmpty();

        GuiElementBuilder btn = new GuiElementBuilder(confirming ? Items.NETHER_STAR : Items.MILK_BUCKET);
        if (confirming) {
            btn.glow();
            btn.setName(Component.literal("⚠ 한 번 더 클릭하여 저주 정화 확정!")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        } else {
            btn.setName(Component.literal("✦ 저주 정화 (Curse Purification)")
                    .withStyle(curses.isEmpty() ? ChatFormatting.GRAY : ChatFormatting.AQUA, ChatFormatting.BOLD));
        }

        btn.addLoreLine(Component.literal("대량의 경험치를 소모해 장비의 저주 1개를 100% 제거합니다.")
                .withStyle(ChatFormatting.GRAY));
        btn.addLoreLine(Component.literal(String.format("필요 경험치: Lv.%d 분량 (%,d XP)", reqLevels, reqXp))
                .withStyle(enoughXp ? ChatFormatting.YELLOW : ChatFormatting.RED));
        btn.addLoreLine(Component.literal(String.format("내 보유 경험치: Lv.%d (%,d XP)", player.experienceLevel, currentXp))
                .withStyle(enoughXp ? ChatFormatting.GREEN : ChatFormatting.RED));

        if (held.isEmpty()) {
            btn.addLoreLine(Component.empty());
            btn.addLoreLine(Component.literal("상단 가운데 슬롯에 저주받은 장비를 넣으세요.")
                    .withStyle(ChatFormatting.DARK_GRAY));
        } else if (curses.isEmpty()) {
            btn.addLoreLine(Component.empty());
            btn.addLoreLine(Component.literal("✔ 현재 장비에는 저주가 없습니다.")
                    .withStyle(ChatFormatting.GREEN));
        } else {
            StringBuilder curseList = new StringBuilder();
            for (int i = 0; i < curses.size(); i++) {
                if (i > 0) curseList.append(", ");
                curseList.append(formatCurseName(curses.get(i)));
            }
            String nextTarget = formatCurseName(curses.get(0));
            btn.addLoreLine(Component.empty());
            btn.addLoreLine(Component.literal("감지된 저주: " + curseList)
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            btn.addLoreLine(Component.literal("정화 대상: [" + nextTarget + "] (1회당 1개 제거)")
                    .withStyle(ChatFormatting.LIGHT_PURPLE));

            if (!enoughXp) {
                btn.addLoreLine(Component.literal("✘ 경험치가 부족합니다!").withStyle(ChatFormatting.RED));
            } else if (confirming) {
                btn.addLoreLine(Component.literal("▶ 5초 내 재클릭 시 -" + String.format("%,d XP", reqXp) + " 소모 후 즉시 정화!")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
            } else {
                btn.glow();
                btn.addLoreLine(Component.literal("▶ 클릭하여 저주 정화 (2회 클릭 확인)")
                        .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
            }

            btn.setCallback(click -> {
                if (isNormalClick(click)) tryPurifyCurse();
            });
        }

        this.setSlot(53, btn);
    }

    private void tryPurifyCurse() {
        ItemStack held = getTargetItem();
        if (held.isEmpty()) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        List<Holder<Enchantment>> curses = getCursesOnItem(held);
        if (curses.isEmpty()) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            updateCursePurifySlot();
            return;
        }

        int reqLevels = Math.max(1, config.enchantCursePurifyLevels);
        int reqXp = XpHelper.xpForLevel(reqLevels);
        if (XpHelper.getTotalXpPoints(player) < reqXp) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            player.sendSystemMessage(Component.literal(String.format(
                    "[강화소] 저주 정화에 필요한 경험치가 부족합니다! (필요: Lv.%d 분량 / %,d XP)", reqLevels, reqXp))
                    .withStyle(ChatFormatting.RED));
            updateCursePurifySlot();
            return;
        }

        long now = System.currentTimeMillis();
        if (purifyConfirmUntilMs <= now) {
            purifyArmedAtMs = now;
            purifyConfirmUntilMs = now + 5000L;
            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.2f);
            updateCursePurifySlot();
            return;
        }
        if (now - purifyArmedAtMs < PURIFY_CONFIRM_DEBOUNCE_MS) {
            return;
        }
        purifyArmedAtMs = 0L;
        purifyConfirmUntilMs = 0L;

        if (!XpHelper.consumeXpPoints(player, reqXp)) {
            SoundHelper.play(player, SoundEvents.VILLAGER_NO, 0.6f, 1.0f);
            updateCursePurifySlot();
            return;
        }

        Holder<Enchantment> targetCurse = curses.get(0);
        String curseName = formatCurseName(targetCurse);
        EnchantmentHelper.updateEnchantments(held, mutable -> mutable.removeIf(h -> h.equals(targetCurse)));
        EnchantSecurityHelper.revokeApprovedVanillaEnchant(held, targetCurse);

        lastOutcome = AttemptOutcome.SUCCESS;
        lastOutcomeLabel = "저주 정화 완료: [" + curseName + "] 제거";
        consecutiveFails = 0;
        consecutiveFailCost = 0L;

        SoundHelper.play(player, SoundEvents.BEACON_ACTIVATE, 0.9f, 1.2f);
        player.sendSystemMessage(Component.literal("✦ [강화소] ")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                .append(held.copy().getDisplayName())
                .append(Component.literal("의 ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("[" + curseName + "]").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
                .append(Component.literal("을(를) 정화했습니다! ").withStyle(ChatFormatting.GREEN))
                .append(Component.literal(String.format("(-%,d XP)", reqXp)).withStyle(ChatFormatting.YELLOW)));

        refreshUi();
    }
}
