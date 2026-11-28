package org.lineageos.pcprint.core

enum class AppCommand {
    REFRESH,
    ADD_PRINTER,
    TEST_PAGE,
    REMOVE,
    PREVIEW,
    SCAN,
    SAVE,
    SHARE,
    DELETE_PAGE,
    MOVE_PAGE_BACK,
    MOVE_PAGE_FORWARD,
    ROTATE_PAGE,
    NEXT_DEVICE,
    PREVIOUS_DEVICE,
    SHORTCUTS,
    ESCAPE,
}

/** A key with its modifiers; [key] is the key's name ("N", "F5", "Left", "Delete"). */
data class KeyChord(val key: String, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false)

object Shortcuts {
    val COMMANDS: Map<KeyChord, AppCommand> = mapOf(
        KeyChord("F5") to AppCommand.REFRESH,
        KeyChord("R", ctrl = true) to AppCommand.REFRESH,
        KeyChord("N", ctrl = true) to AppCommand.ADD_PRINTER,
        KeyChord("P", ctrl = true) to AppCommand.TEST_PAGE,
        KeyChord("Delete", shift = true) to AppCommand.REMOVE,
        KeyChord("Enter", ctrl = true, shift = true) to AppCommand.PREVIEW,
        KeyChord("Enter", ctrl = true) to AppCommand.SCAN,
        KeyChord("S", ctrl = true) to AppCommand.SAVE,
        KeyChord("S", ctrl = true, shift = true) to AppCommand.SHARE,
        KeyChord("Delete") to AppCommand.DELETE_PAGE,
        KeyChord("Left", ctrl = true) to AppCommand.MOVE_PAGE_BACK,
        KeyChord("Right", ctrl = true) to AppCommand.MOVE_PAGE_FORWARD,
        KeyChord("R", ctrl = true, shift = true) to AppCommand.ROTATE_PAGE,
        KeyChord("Down", alt = true) to AppCommand.NEXT_DEVICE,
        KeyChord("Up", alt = true) to AppCommand.PREVIOUS_DEVICE,
        KeyChord("F1") to AppCommand.SHORTCUTS,
        KeyChord("Escape") to AppCommand.ESCAPE,
    )

    /** Keys without Ctrl or Alt that still act while a text field has the keyboard. */
    private val KEYS_WHILE_TYPING = setOf("Escape", "F5", "F1")

    /** Commands whose keys belong to the text field while typing. */
    private val EDITING = setOf(AppCommand.DELETE_PAGE, AppCommand.MOVE_PAGE_BACK, AppCommand.MOVE_PAGE_FORWARD)

    fun commandFor(chord: KeyChord, typing: Boolean = false): AppCommand? {
        val command = COMMANDS[chord] ?: return null
        if (typing && !((chord.ctrl || chord.alt || chord.key in KEYS_WHILE_TYPING) && command !in EDITING)) return null
        return command
    }

    /** The first chord of each command, for menus and the shortcuts window: "Ctrl+Shift+S". */
    fun labelFor(command: AppCommand): String? = COMMANDS.entries.firstOrNull { it.value == command }?.key?.let(::labelOf)

    fun labelOf(chord: KeyChord): String =
        listOfNotNull("Ctrl".takeIf { chord.ctrl }, "Shift".takeIf { chord.shift }, "Alt".takeIf { chord.alt }, chord.key).joinToString("+")
}

/** Sizes in decimal units with one digit ("1.2 MB"), for the size of saved scans. */
object ByteSizes {
    private val UNITS = listOf("kB", "MB", "GB")

    fun format(bytes: Long, locale: java.util.Locale): String {
        if (bytes < 1000) return "$bytes B"
        var value = bytes / 1000.0
        var unit = 0
        while (value >= 999.95 && unit < UNITS.lastIndex) {
            value /= 1000.0
            unit++
        }
        return String.format(locale, "%.1f %s", value, UNITS[unit])
    }
}
