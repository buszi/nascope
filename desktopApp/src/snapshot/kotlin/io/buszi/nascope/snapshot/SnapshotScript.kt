package io.buszi.nascope.snapshot

import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.dashboard.DashboardBrickKey
import io.buszi.nascope.domain.model.dashboard.DashboardLayout

/**
 * A snapshot script: one command per line, `#` starts a comment. Commands run in order; the first one that fails
 * stops the run (the shots taken so far stay).
 *
 * Setup (through the app's own use cases, before or after the app is shown):
 * - `demo on|off`: demo mode.
 * - `layout default` / `layout order=<key>,<key>,... hidden=<key>,...`: the stored dashboard layout (either part may
 *   be left out; brick keys as in `DashboardBrickId.key`).
 * - `server <id> <host> <port> <api 3|4|5> [<username> <password>]`: saves an HTTP server profile (the password in
 *   the in-memory secret store) and makes it the active one, e.g. a local Glances to see the real connection errors.
 *
 * App (the app is shown by `start`, or by the first command below):
 * - `start`: shows the app.
 * - `size <width> <height>`: the app's size in dp (Compact < 768, Medium < 1280, Expanded from 1280 with the rail).
 * - `wait <millis>`: lets real time pass while frames are drawn (data loads, polling, animations).
 * - `shot <name>`: writes `<out>/<name>.png`.
 * - `tree <name>`: writes the semantics tree (test tags, texts, states) to `<out>/<name>.txt`.
 * - `click <testTag>` / `clicktext <text>`: clicks the node with that test tag / containing that text.
 * - `type <testTag> <text>`: replaces the text of the field with that test tag (the rest of the line, spaces kept;
 *   printed with the command, so no real passwords).
 * - `scrollto <containerTag> <testTag>`: scrolls the container (e.g. `dashboard_grid`) until the node with that test
 *   tag is composed; lazy lists only compose what is on screen, so `click` and `tree` see nothing below the fold.
 * - `drag <testTag> <dx> <dy>`: drags with the mouse from the node's centre by dx / dy dp.
 * - `key <name>`: presses a key on the focused node (`tab`, `enter`, `space`, `escape`, `up`, `down`, `left`, `right`);
 *   an `alt+` prefix holds Alt down meanwhile (e.g. `alt+up`).
 */
internal object SnapshotScript {

    sealed interface Command {
        val line: Int
    }

    data class Demo(override val line: Int, val enabled: Boolean) : Command
    data class Layout(override val line: Int, val layout: DashboardLayout) : Command
    data class Server(
        override val line: Int,
        val id: String,
        val host: String,
        val port: Int,
        val apiVersion: GlancesApiVersion,
        val username: String?,
        val password: String?,
    ) : Command {
        /** Printed with each command run: never the password. */
        override fun toString(): String =
            "Server(line=$line, id=$id, host=$host, port=$port, api=${apiVersion.pathSegment}, username=$username)"
    }
    data class Start(override val line: Int) : Command
    data class Size(override val line: Int, val width: Int, val height: Int) : Command
    data class Wait(override val line: Int, val millis: Long) : Command
    data class Shot(override val line: Int, val name: String) : Command
    data class Tree(override val line: Int, val name: String) : Command
    data class Click(override val line: Int, val tag: String) : Command
    data class ClickText(override val line: Int, val text: String) : Command
    data class Type(override val line: Int, val tag: String, val text: String) : Command
    data class ScrollTo(override val line: Int, val containerTag: String, val tag: String) : Command
    data class Drag(override val line: Int, val tag: String, val dx: Float, val dy: Float) : Command
    data class Key(override val line: Int, val name: String, val alt: Boolean = false) : Command

    val KeyNames = setOf("tab", "enter", "space", "escape", "up", "down", "left", "right")
    private const val AltPrefix = "alt+"

    /** @throws IllegalArgumentException naming the first line that cannot be read. */
    fun parse(text: String): List<Command> = text.lines().mapIndexedNotNull { index, raw ->
        val line = index + 1
        val content = raw.substringBefore('#').trim()
        if (content.isEmpty()) return@mapIndexedNotNull null
        val words = content.split(Regex("\\s+"))
        val args = words.drop(1)
        fun arity(count: Int) = require(args.size == count) { "line $line: `${words[0]}` takes $count argument(s): $raw" }
        fun int(value: String) = requireNotNull(value.toIntOrNull()?.takeIf { it > 0 }) { "line $line: not a positive number: $value" }
        fun float(value: String) = requireNotNull(value.toFloatOrNull()) { "line $line: not a number: $value" }
        fun name(value: String) = value.also {
            require(it.matches(Regex("[A-Za-z0-9._-]+"))) { "line $line: names use letters, digits, '.', '_' and '-': $it" }
        }

        when (words[0]) {
            "demo" -> {
                arity(1)
                require(args[0] in setOf("on", "off")) { "line $line: demo on|off" }
                Demo(line, args[0] == "on")
            }
            "layout" -> Layout(line, parseLayout(line, args))
            "server" -> {
                require(args.size == 4 || args.size == 6) {
                    "line $line: server <id> <host> <port> <api> [<user> <password>]"
                }
                val version = requireNotNull(GlancesApiVersion.entries.firstOrNull { it.pathSegment == args[3] }) {
                    "line $line: api is 3, 4 or 5: ${args[3]}"
                }
                Server(line, name(args[0]), args[1], int(args[2]), version, args.getOrNull(4), args.getOrNull(5))
            }
            "start" -> Start(line).also { arity(0) }
            "size" -> {
                arity(2)
                Size(line, int(args[0]), int(args[1]))
            }
            "wait" -> {
                arity(1)
                Wait(line, int(args[0]).toLong())
            }
            "shot" -> {
                arity(1)
                Shot(line, name(args[0]))
            }
            "tree" -> {
                arity(1)
                Tree(line, name(args[0]))
            }
            "click" -> {
                arity(1)
                Click(line, args[0])
            }
            "clicktext" -> {
                require(args.isNotEmpty()) { "line $line: clicktext <text>" }
                ClickText(line, content.substringAfter(words[0]).trim())
            }
            "type" -> {
                require(args.isNotEmpty()) { "line $line: type <testTag> <text>" }
                Type(line, args[0], content.substringAfter(words[0]).trim().substringAfter(args[0]).trim())
            }
            "scrollto" -> {
                arity(2)
                ScrollTo(line, args[0], args[1])
            }
            "drag" -> {
                arity(3)
                Drag(line, args[0], float(args[1]), float(args[2]))
            }
            "key" -> {
                arity(1)
                val name = args[0].removePrefix(AltPrefix)
                require(name in KeyNames) { "line $line: keys are $KeyNames, optionally with `$AltPrefix`" }
                Key(line, name, alt = args[0].startsWith(AltPrefix))
            }
            else -> throw IllegalArgumentException("line $line: unknown command `${words[0]}`")
        }
    }

    private fun parseLayout(line: Int, args: List<String>): DashboardLayout {
        if (args == listOf("default")) return DashboardLayout.Default
        require(args.isNotEmpty()) { "line $line: layout default | layout order=<keys> hidden=<keys>" }
        val parts = args.associate { arg ->
            val key = arg.substringBefore('=', missingDelimiterValue = "")
            require(key == "order" || key == "hidden") { "line $line: expected order=... or hidden=..., got $arg" }
            key to arg.substringAfter('=').split(',').filter { it.isNotBlank() }.map(::DashboardBrickKey)
        }
        return DashboardLayout(order = parts["order"].orEmpty(), hidden = parts["hidden"].orEmpty().toSet())
    }
}
