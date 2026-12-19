package ru.arc.coreplugin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.paper.api.ArcSchematicService
import ru.arc.paper.testing.MockBukkitTestRuntime

class ArcCoreCommandTest : StringSpec({
    "registered command distinguishes the admin summary from local aggregate diagnostics" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadPlugin(ArcCorePlugin::class.java)
            val command = requireNotNull(plugin.getCommand("arccore"))
            val manager = paper.server.servicesManager
            val host = requireNotNull(manager.load(ArcCoreServices::class.java))
            host.visualPackets.recordSent("example:private", 64, 2, false)
            val player = paper.addPlayer("Admin")
            player.addAttachment(plugin, "arccore.admin", true)
            command.tabComplete(player, "arccore", arrayOf("")) shouldBe listOf("admin")
            command.execute(player, "arccore", arrayOf("AdmIn")) shouldBe true
            val plain = PlainTextComponentSerializer.plainText()
            List(4) { plain.serialize(requireNotNull(player.nextComponentMessage())) } shouldBe listOf(
                "ArcCore · общие службы доступны", "Открыто подключений SQL — 0",
                "Redis · подключено групп 0 из 0", "Обработка схем · запросов 0")
            val lines = mutableListOf<String>()
            val summary = mutableListOf<Component>()
            val console = mockk<ConsoleCommandSender> {
                every { hasPermission(any<String>()) } returns true
                every { sendMessage(capture(lines)) } returns Unit
                every { sendMessage(capture(summary)) } returns Unit
            }
            command.tabComplete(console, "arccore", arrayOf("D")) shouldBe listOf("debug")
            command.execute(console, "arccore", arrayOf("DeBuG")) shouldBe true
            lines.size shouldBe 5
            lines.all { it.startsWith("ARCCORE_DEBUG ") && "private" !in it } shouldBe true
            ("version=${plugin.pluginMeta.version} ready=true" in lines[0]) shouldBe true
            ("sql=true groups=0 connections=0" in lines[1]) shouldBe true
            ("redis=true groups=0 connected=0" in lines[2]) shouldBe true
            ("schematics=true libraries=0 pending=0" in lines[3]) shouldBe true
            ("server_mbps=" in lines[4] && "sent_packets=2 sent_bytes=64" in lines[4]) shouldBe true
            manager.unregister(ArcSchematicService::class.java, requireNotNull(manager.load(ArcSchematicService::class.java)))
            command.execute(console, "arccore", arrayOf("admin")) shouldBe true
            summary.map(plain::serialize).last() shouldBe "Служба схем недоступна"
            lines.clear()
            command.execute(console, "arccore", arrayOf("debug"))
            ("ready=false" in lines[0]) shouldBe true
            ("schematics=false libraries=- pending=-" in lines[3]) shouldBe true
        }
    }

    "no hidden route, lookup or player-name fallback for other senders regardless of operator status" {
        val router = ArcCoreCommand(mockk<Plugin>()) { error("must not read any state") }
        val admin = mockk<Player>(relaxed = true) { every { isOnline } returns true }
        val user = mockk<Player>(relaxed = true) { every { isOnline } returns true }
        for (sender in listOf<CommandSender>(admin, user, mockk<Player>(relaxed = true),
            mockk<RemoteConsoleCommandSender>(relaxed = true), mockk<BlockCommandSender>(relaxed = true),
            mockk<CommandSender>(relaxed = true))) {
            every { sender.hasPermission(any<String>()) } returns (sender !== user)
            every { sender.isOp } returns (sender !== user)
            val messages = mutableListOf<String>()
            every { sender.sendMessage(capture(messages)) } returns Unit
            router.onTabComplete(sender, mockk(), "arccore", arrayOf("")) shouldBe
                if (sender === admin) listOf("admin") else emptyList()
            for (args in listOf(arrayOf("DEbug"), arrayOf("debug", ""), arrayOf("admin", "debug"), arrayOf("help"))) {
                router.onTabComplete(sender, mockk(), "arccore", args) shouldBe emptyList()
                router.onCommand(sender, mockk(), "arccore", args) shouldBe true
            }
            if (sender !== admin) router.onCommand(sender, mockk(), "arccore", arrayOf("admin")) shouldBe true
            messages.none { it.contains("debug", true) } shouldBe true
        }
    }
})
