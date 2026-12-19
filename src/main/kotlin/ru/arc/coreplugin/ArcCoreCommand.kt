package ru.arc.coreplugin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.observability.StructuredDebugLine
import ru.arc.paper.api.ArcDisplayPassengerService
import ru.arc.paper.api.ArcMetricsService
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.api.ArcRedisService
import ru.arc.paper.api.ArcSceneEntityInfoService
import ru.arc.paper.api.ArcSceneObservationService
import ru.arc.paper.api.ArcSchematicService
import ru.arc.paper.api.ArcSqlService
import ru.arc.paper.api.ArcVisualPacketBudget

internal class ArcCoreCommand(private val plugin: Plugin, private val legacyDialogs: () -> Boolean) : TabExecutor {
    private val debug = StructuredDebugLine("ARCCORE_DEBUG")

    private fun console(sender: CommandSender) = sender is ConsoleCommandSender && sender !is RemoteConsoleCommandSender
    private fun admin(sender: CommandSender) = console(sender) ||
        sender is Player && sender.isOnline && sender.hasPermission("arccore.admin")

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        if (args.size != 1 || !admin(sender)) return emptyList()
        return (if (console(sender)) listOf("admin", "debug") else listOf("admin")).filter { it.startsWith(args[0], true) }
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        val route = args.singleOrNull()?.lowercase()
        when {
            !admin(sender) || route == "debug" && !console(sender) ->
                sender.sendMessage(Component.text("У вас нет доступа к этому действию.", NamedTextColor.RED))
            route == "admin" || route == "debug" -> report(sender, route == "debug")
            else -> sender.sendMessage(if (console(sender)) "/arccore admin | debug" else "/arccore admin")
        }
        return true
    }

    private fun report(sender: CommandSender, detailed: Boolean) {
        val manager = plugin.server.servicesManager
        fun <T : Any> provider(type: Class<T>): T? = manager.getRegistration(type)?.takeIf { it.plugin === plugin }?.provider
        val host = provider(ArcCoreServices::class.java)
        val sql = provider(ArcSqlService::class.java)?.snapshot()
        val redis = provider(ArcRedisService::class.java)?.diagnostics()
        val schematics = provider(ArcSchematicService::class.java)?.diagnostics()?.takeUnless { it.closed }
        val visual = host?.visualPackets?.takeIf { provider(ArcVisualPacketBudget::class.java) === it }
        val metrics = provider(ArcMetricsService::class.java) != null
        val displays = provider(ArcDisplayPassengerService::class.java) != null
        val cleanup = provider(ArcNativeCleanupService::class.java) != null
        val scenes = provider(ArcSceneObservationService::class.java) != null
        val entities = provider(ArcSceneEntityInfoService::class.java) != null
        val ready = host?.isReady() == true && sql != null && redis != null && schematics != null &&
            visual != null && metrics && displays && cleanup && scenes && entities
        val connections = sql?.sumOf { it.openConnections }
        if (!detailed) {
            sender.sendMessage(if (ready) Component.text("ArcCore · общие службы доступны", NamedTextColor.GREEN)
                else Component.text("ArcCore · часть служб недоступна", NamedTextColor.YELLOW))
            sender.sendMessage(Component.text(connections?.let { "Открыто подключений SQL — $it" } ?: "SQL недоступен"))
            sender.sendMessage(Component.text(redis?.let { "Redis · подключено групп ${it.connectedGroups} из ${it.connectionGroups}" }
                ?: "Redis недоступен"))
            sender.sendMessage(Component.text(schematics?.let { "Обработка схем · запросов ${it.pendingRequests}" }
                ?: "Служба схем недоступна"))
            return
        }
        sender.sendMessage(debug.line("version" to plugin.pluginMeta.version, "ready" to ready, "host" to (host?.isReady() == true),
            "metrics" to metrics, "display_passengers" to displays, "native_cleanup" to cleanup,
            "scene_observation" to scenes, "scene_entity_info" to entities, "legacy_dialogs" to legacyDialogs()))
        sender.sendMessage(debug.line("sql" to (sql != null), "groups" to sql?.size, "connections" to connections,
            "borrowers" to sql?.sumOf { it.borrowers }, "pool_limit" to sql?.sumOf { it.maximumPoolSize },
            "in_flight" to sql?.sumOf { it.inFlightTasks }, "completion_tasks" to sql?.sumOf { it.inFlightCompletionTasks }))
        sender.sendMessage(debug.line("redis" to (redis != null), "groups" to redis?.connectionGroups,
            "connected" to redis?.connectedGroups, "leases" to redis?.activeLeases, "channels" to redis?.activeChannels))
        sender.sendMessage(debug.line("schematics" to (schematics != null), "libraries" to schematics?.activeLibraries,
            "pending" to schematics?.pendingRequests, "cached_entries" to schematics?.entries, "cached_bytes" to schematics?.cachedBytes))
        val packets = visual?.snapshot()
        val totals = packets?.totals
        sender.sendMessage(debug.line("visual_packets" to (packets?.closed == false), "server_mbps" to packets?.settings?.serverMbps,
            "viewer_mbps" to packets?.settings?.viewerMbps, "burst_ms" to packets?.settings?.burstMillis,
            "sources" to packets?.sources?.size, "viewer_buckets" to packets?.viewerBuckets, "admitted" to totals?.admitted,
            "sent_packets" to totals?.sentPackets, "sent_bytes" to totals?.sentBytes, "backpressure" to totals?.channelBackpressure,
            "viewer_rate" to totals?.viewerRate, "server_rate" to totals?.serverRate, "starting" to totals?.starting, "closed" to totals?.closed))
    }
}
