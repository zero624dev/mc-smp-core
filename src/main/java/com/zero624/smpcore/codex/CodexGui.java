package com.zero624.smpcore.codex;

import com.zero624.smpcore.config.SmpConfig;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import com.zero624.smpcore.util.SoundHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Set;

public class CodexGui extends SimpleGui {
    private final CodexService codex;
    private final SmpConfig config;
    private CodexCategory currentCategory = CodexCategory.CROPS;

    public CodexGui(ServerPlayer player, CodexService codex, SmpConfig config) {
        super(MenuType.GENERIC_9x6, player, false);
        this.codex = codex;
        this.config = config;
        refreshUi();
    }

    private void refreshUi() {
        Set<String> unlocked = codex.getUnlocked(player.getUUID());
        int pct = codex.getCompletionPercent(player.getUUID());
        this.setTitle(Component.literal("서버 도감 (" + unlocked.size() + "/" + codex.getTotalEntries() + " | " + pct + "%)")
                .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD));

        for (int i = 0; i < 54; i++) {
            this.clearSlot(i);
        }

        GuiElementBuilder filler = new GuiElementBuilder(Items.STAINED_GLASS_PANE.cyan())
                .setName(Component.empty());
        for (int i = 0; i < 9; i++) {
            this.setSlot(i, filler);
            this.setSlot(45 + i, filler);
        }

        // Category tabs (slots 1..4)
        CodexCategory[] cats = CodexCategory.values();
        for (int i = 0; i < cats.length; i++) {
            CodexCategory cat = cats[i];
            boolean sel = (cat == currentCategory);
            GuiElementBuilder tab = new GuiElementBuilder(cat.icon())
                    .setName(Component.literal((sel ? "▶ " : "") + cat.displayName())
                            .withStyle(cat.color(), sel ? ChatFormatting.BOLD : ChatFormatting.RESET))
                    .setCallback(() -> {
                        if (this.currentCategory != cat) {
                            this.currentCategory = cat;
                            SoundHelper.play(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.0f);
                            refreshUi();
                        }
                    });
            if (sel) tab.glow();
            this.setSlot(1 + i, tab);
        }

        // Close button (slot 8)
        this.setSlot(8, new GuiElementBuilder(Items.BARRIER)
                .setName(Component.literal("닫기").withStyle(ChatFormatting.RED))
                .setCallback(() -> this.close()));

        // Entries (slots 9..44)
        List<CodexEntryDef> list = codex.getByCategory(currentCategory);
        for (int i = 0; i < list.size() && i < 36; i++) {
            CodexEntryDef def = list.get(i);
            boolean has = unlocked.contains(def.id());
            GuiElementBuilder el;
            if (has) {
                el = new GuiElementBuilder(def.icon())
                        .glow()
                        .setName(Component.literal("✔ " + def.displayName()).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                        .addLoreLine(Component.literal("등록 완료!").withStyle(ChatFormatting.AQUA))
                        .addLoreLine(Component.literal("보상: " + config.formatMoney(def.rewardGold()) + " + " + def.rewardXp() + "XP")
                                .withStyle(ChatFormatting.GRAY));
            } else {
                el = new GuiElementBuilder(Items.DYE.gray())
                        .setName(Component.literal("??? (" + def.displayName() + ")").withStyle(ChatFormatting.GRAY))
                        .addLoreLine(Component.literal("미발견 — 최초 획득/처치 시 자동 등록").withStyle(ChatFormatting.DARK_GRAY))
                        .addLoreLine(Component.literal("보상: " + config.formatMoney(def.rewardGold()) + " + " + def.rewardXp() + "XP")
                                .withStyle(ChatFormatting.YELLOW));
            }
            this.setSlot(9 + i, el);
        }

        // Milestone buttons (bottom bar: slots 47, 49, 51)
        Set<String> claimed = codex.getClaimedMilestones(player.getUUID());
        int[] mSlots = {47, 49, 51};
        for (int i = 0; i < CodexService.MILESTONES.size() && i < mSlots.length; i++) {
            CodexService.MilestoneDef m = CodexService.MILESTONES.get(i);
            boolean isClaimed = claimed.contains(m.key());
            boolean canClaim = !isClaimed && pct >= m.percent();

            GuiElementBuilder btn = new GuiElementBuilder(isClaimed ? Items.MINECART : (canClaim ? Items.CHEST_MINECART : Items.PAPER))
                    .setName(Component.literal("달성률 " + m.percent() + "% 보상 [" + m.titleReward() + "]")
                            .withStyle(isClaimed ? ChatFormatting.GRAY : (canClaim ? ChatFormatting.GOLD : ChatFormatting.YELLOW), ChatFormatting.BOLD))
                    .addLoreLine(Component.literal("보상: " + config.formatMoney(m.rewardGold())).withStyle(ChatFormatting.GREEN))
                    .addLoreLine(Component.literal(isClaimed ? "✔ 수령 완료" : (canClaim ? "▶ 클릭하여 보상 수령!" : "현재 " + pct + "% / " + m.percent() + "%"))
                            .withStyle(isClaimed ? ChatFormatting.DARK_GRAY : (canClaim ? ChatFormatting.AQUA : ChatFormatting.RED)));
            if (canClaim) {
                btn.glow();
                btn.setCallback(() -> {
                    if (codex.claimMilestone(player, m)) {
                        refreshUi();
                    }
                });
            }
            this.setSlot(mSlots[i], btn);
        }
    }
}
