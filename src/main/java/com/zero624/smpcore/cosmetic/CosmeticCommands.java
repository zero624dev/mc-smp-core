package com.zero624.smpcore.cosmetic;

import com.mojang.brigadier.CommandDispatcher;
import com.zero624.smpcore.config.SmpConfig;
import com.zero624.smpcore.economy.EconomyService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

public final class CosmeticCommands {
    private CosmeticCommands() {}

    private static boolean canOpenGui(ServerPlayer sp, CommandSourceStack source) {
        if (!sp.isAlive() || sp.isSpectator()) {
            source.sendFailure(Component.literal("사망 또는 관전자 상태에서는 메뉴를 열 수 없습니다."));
            return false;
        }
        return true;
    }

    public static void register(
            CommandDispatcher<CommandSourceStack> dispatcher,
            CosmeticService cosmetics,
            EconomyService economy,
            SmpConfig config
    ) {
        var main = dispatcher.register(
                Commands.literal("cosmetic")
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            if (!canOpenGui(sp, ctx.getSource())) return 0;
                            new CosmeticGui(sp, cosmetics, economy, config).open();
                            return 1;
                        })
                        .then(Commands.literal("trails")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    if (!canOpenGui(sp, ctx.getSource())) return 0;
                                    new CosmeticGui(sp, cosmetics, economy, config, CosmeticCategory.TRAIL).open();
                                    return 1;
                                }))
                        .then(Commands.literal("preview")
                                .then(Commands.argument("id", StringArgument.word())
                                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            for (CosmeticDef d : CosmeticDef.byCategory(CosmeticCategory.TRAIL)) {
                                                if (d.id().startsWith(rem)) {
                                                    builder.suggest(d.id(), Component.literal("[" + d.tier().label() + "] " + d.displayName()));
                                                }
                                            }
                                            return builder.buildFuture();
                                        }))
                                        .executes(ctx -> {
                                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                            String id = StringArgument.getString(ctx, "id");
                                            CosmeticDef def = CosmeticDef.byId(id);
                                            if (def == null || def.category() != CosmeticCategory.TRAIL) {
                                                ctx.getSource().sendFailure(Component.literal("존재하지 않는 파티클 트레일 ID입니다: " + id));
                                                return 0;
                                            }
                                            cosmetics.startTrailPreview(sp, def);
                                            return 1;
                                        })))
                        .then(Commands.literal("trail")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    boolean on = cosmetics.toggleTrail(sp);
                                    ctx.getSource().sendSuccess(() -> Component.literal(on
                                            ? "[치장] 파티클 트레일을 켰습니다."
                                            : "[치장] 파티클 트레일을 껐습니다.")
                                            .withStyle(on ? ChatFormatting.GREEN : ChatFormatting.GRAY), false);
                                    return 1;
                                }))
                        .then(Commands.literal("grant")
                                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("id", StringArgument.word())
                                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                                    String rem = builder.getRemainingLowerCase();
                                                    for (CosmeticDef d : CosmeticDef.all()) {
                                                        if (d.id().startsWith(rem)) {
                                                            builder.suggest(d.id(), Component.literal("[" + d.tier().label() + "] " + d.displayName()));
                                                        }
                                                    }
                                                    return builder.buildFuture();
                                                }))
                                                .executes(ctx -> {
                                                    ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                                    String id = StringArgument.getString(ctx, "id");
                                                    CosmeticDef def = CosmeticDef.byId(id);
                                                    if (def == null) {
                                                        ctx.getSource().sendFailure(Component.literal("존재하지 않는 치장 ID입니다: " + id));
                                                        return 0;
                                                    }
                                                    cosmetics.grantFree(target.getUUID(), id);
                                                    ctx.getSource().sendSuccess(() -> Component.literal("[치장] " + target.getName().getString()
                                                            + "님에게 " + def.displayName() + " 치장을 지급했습니다.").withStyle(ChatFormatting.GREEN), true);
                                                    target.sendSystemMessage(Component.literal("✦ [치장] 관리자로부터 [" + def.tier().label() + "] "
                                                            + def.displayName() + " 치장을 받았습니다! (/cosmetic)").withStyle(ChatFormatting.GOLD));
                                                    return 1;
                                                }))))
        );

        dispatcher.register(Commands.literal("style").executes(ctx -> {
            ServerPlayer sp = ctx.getSource().getPlayerOrException();
            if (!canOpenGui(sp, ctx.getSource())) return 0;
            new CosmeticGui(sp, cosmetics, economy, config).open();
            return 1;
        }).redirect(main));
    }
}
