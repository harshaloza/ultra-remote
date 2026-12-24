package net.ultraremote.app.terminal

import kotlinx.coroutines.flow.StateFlow
import net.ultraremote.app.input.InputEvent

/** A Windows command line on the PC, which runs without using its screen. */
interface CommandLine {
    enum class Phase { NONE, OPENING, OPEN, ENDED }

    /** @param message why it ended. */
    data class State(val phase: Phase = Phase.NONE, val message: String = "")

    val state: StateFlow<State>

    /** The newest one; what it shows stays after it ended. */
    val terminal: StateFlow<Terminal>

    /** Counts up whenever the terminal shows something new. */
    val changes: StateFlow<Int>

    /** Counts up whenever the user types. */
    val typed: StateFlow<Int>

    /** Starts one, unless there is one already. */
    fun open(columns: Int, rows: Int)

    fun resize(columns: Int, rows: Int)

    /** Never blocks; order is kept. */
    fun type(event: InputEvent)

    fun paste(text: String)

    /** Ends it, and with it what runs in it. */
    fun close()
}
