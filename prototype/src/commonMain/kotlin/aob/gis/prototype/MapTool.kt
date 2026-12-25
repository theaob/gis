package aob.gis.prototype

/**
 * Something the user does on the map with the pointer, such as drawing. Only one tool is active at a time, which
 * [Demo.use] sees to. Without one, the pointer moves the map.
 */
interface MapTool {
    val isActive: Boolean

    /** Starts or ends the tool. Call [Demo.use] instead, which ends the others as well. */
    fun activate(on: Boolean)

    /** What it is doing, for the status line of the desktop window. */
    val status: String

    /**
     * The pointer is pressed at a pixel.
     *
     * @param touchRadius how exact the pointer is, in pixels of a screen with a pixel ratio of 1.
     * @return true if the drag that follows belongs to the tool, false to move the map with it.
     */
    fun down(x: Float, y: Float, touchRadius: Float): Boolean

    /** The pointer moved, pressed or not. */
    fun move(x: Float, y: Float)

    fun up(x: Float, y: Float)

    /** The pointer left the map without a press. */
    fun leave() = Unit

    /** The press turned into something else, such as a pinch. */
    fun cancelPointer()

    /** A right click. Returns false if there is nothing left to do for it, and [Demo.secondClick] ends the tool. */
    fun secondClick(x: Float, y: Float): Boolean = true

    /** A long press with a finger, which is too easy to do by accident to end anything. */
    fun removePoint(x: Float, y: Float) = Unit

    /** Returns false if the key does nothing now. [Demo.press] ends the tool if that key was [ToolKey.CANCEL]. */
    fun key(key: ToolKey): Boolean

    /** Called before each frame, whether the tool is active or not. */
    fun update() = Unit
}

/** What a key does in the active tool. */
enum class ToolKey { FINISH, CANCEL, REMOVE, UNDO, REDO }
