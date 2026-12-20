package dev.vanutp.tgbridge.fabric

import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.vanutp.tgbridge.common.TelegramBridge
import dev.vanutp.tgbridge.common.models.*
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.minecraft.commands.CommandPermissionLevels
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.network.chat.PlayerChatMessage
import net.minecraft.server.permissions.Permission
import net.minecraft.server.permissions.PermissionLevel
import java.util.function.Predicate


object EventManager {
    fun register() {
        registerChatMessageListener()
        registerPlayerDeathListener()
        registerPlayerJoinListener()
        registerPlayerLeaveListener()
        registerPlayerAdvancementListener()
        registerCommandHandlers()
    }

    private fun registerChatMessageListener() {
        ServerMessageEvents.CHAT_MESSAGE.register { message: PlayerChatMessage, sender, params ->
            if (TelegramBridge.INSTANCE.chatModule != null) {
                return@register
            }
            val messageContent = message.decoratedContent()
            FabricTelegramBridge.onChatMessage(
                TgbridgeMcChatMessageEvent(
                    sender.toTgbridge(),
                    messageContent.toAdventure(),
                    null,
                    FabricEventWrapper(
                        ServerMessageEvents.ChatMessage::class,
                        listOf(message, sender, params),
                    ),
                )
            )
        }
    }

    private fun registerPlayerDeathListener() {
        CustomEvents.PLAYER_DEATH_EVENT.register { player, damageSource ->
            val deathMessage = damageSource.getLocalizedDeathMessage(player)
            FabricTelegramBridge.onPlayerDeath(
                TgbridgeDeathEvent(
                    player.toTgbridge(),
                    deathMessage.toAdventure(),
                    FabricEventWrapper(
                        CustomEvents.PlayerDeath::class, listOf(player, damageSource)
                    ),
                )
            )
        }
    }

    private fun registerPlayerJoinListener() {
        CustomEvents.PLAYER_JOIN_EVENT.register { player, hasPlayedBefore ->
            FabricTelegramBridge.onPlayerJoin(
                TgbridgeJoinEvent(
                    player.toTgbridge(),
                    hasPlayedBefore,
                    FabricEventWrapper(
                        CustomEvents.PlayerJoin::class, listOf(player, hasPlayedBefore)
                    ),
                )
            )
        }
    }

    private fun registerPlayerLeaveListener() {
        CustomEvents.PLAYER_LEAVE_EVENT.register { player ->
            FabricTelegramBridge.onPlayerLeave(
                TgbridgeLeaveEvent(
                    player.toTgbridge(),
                    FabricEventWrapper(CustomEvents.PlayerLeave::class, listOf(player)),
                )
            )
        }
    }

    private fun registerPlayerAdvancementListener() {
        CustomEvents.ADVANCEMENT_EARN_EVENT.register { player, display ->
            if (!display.tgbridgeAnnounceToChat()) {
                return@register
            }
            val type = display.tgbridgeType()?.name?.lowercase() ?: return@register
            FabricTelegramBridge.onPlayerAdvancement(
                TgbridgeAdvancementEvent(
                    player.toTgbridge(),
                    type,
                    display.tgbridgeTitle().toAdventure(),
                    display.tgbridgeDescription().toAdventure(),
                    FabricEventWrapper(CustomEvents.AdvancementEarn::class, listOf(player, display)),
                )
            )
        }
    }

    private fun onReloadCommand(ctx: CommandContext<CommandSourceStack>): Int {
        val res = FabricTelegramBridge.onReloadCommand(ctx.toTgbridge())
        return if (res) 1 else -1
    }

    private fun onToggleMuteCommand(ctx: CommandContext<CommandSourceStack>): Int {
        val res = FabricTelegramBridge.onToggleMuteCommand(ctx.toTgbridge())
        return if (res) 1 else -1
    }

    private fun onSendCommand(ctx: CommandContext<CommandSourceStack>): Int {
        val format = ctx.nodes[2].node.name
        val chatName = StringArgumentType.getString(ctx, "chatName")
        val message = StringArgumentType.getString(ctx, "message")
        val res = FabricTelegramBridge.onSendCommand(ctx.toTgbridge(), format, chatName, message)
        return if (res) 1 else -1
    }

    private fun registerCommandHandlers() {
        val permissionPredicate: Predicate<CommandSourceStack> = if (VersionInfo.IS_264_PLUS)
            Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS)
        else
            Predicate { it: CommandSourceStack -> it.hasOwnerPermission() }
        val stringArgumentType: ArgumentType<String> = if (VersionInfo.IS_264_PLUS)
            StringArgument.string()
        else
            StringArgumentType.string()
        val greedyStringArgumentType: ArgumentType<String> = if (VersionInfo.IS_264_PLUS)
            StringArgument.greedyString()
        else
            StringArgumentType.greedyString()
        // TODO: get rid of code duplication between versions and loaders
        val appendSendArgs = { builder: ArgumentBuilder<CommandSourceStack, *> ->
            builder.then(
                Commands.argument("chatName", stringArgumentType).then(
                    Commands.argument("message", greedyStringArgumentType)
                        .executes(::onSendCommand)
                )
            )
        }
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("tgbridge")
                    .then(
                        Commands.literal("reload")
                            .requires(permissionPredicate)
                            .executes(::onReloadCommand)
                    )
                    .then(
                        Commands.literal("toggle")
                            .executes(::onToggleMuteCommand)
                    )
                    .then(
                        Commands.literal("send")
                            .requires(permissionPredicate)
                            .then(appendSendArgs(Commands.literal("plain")))
                            .then(appendSendArgs(Commands.literal("mm")))
                            .then(appendSendArgs(Commands.literal("html")))
                            .then(appendSendArgs(Commands.literal("json")))
                    )
            )
        }
    }

    private fun CommandSourceStack.hasOwnerPermission(): Boolean =
        permissions().hasPermission(Permission.HasCommandLevel(PermissionLevel.GAMEMASTERS))
}
