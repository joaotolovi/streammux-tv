package stream.streammux.tv.search

/** The parts of the search page the remote moves between. */
internal enum class Zone { FIELD, MIC, KEYS, LIST, KINDS, TAGS, COVERS }

internal enum class Way { LEFT, RIGHT, UP, DOWN }

/** What the page has to offer at the moment. */
internal data class Room(
    /** The genres, or what the text may become. */
    val lines: Int,
    /** The list completes a text: passing over it chooses nothing, and the letters stay. */
    val hints: Boolean,
    val tags: Int,
    val covers: Int,
    val mic: Boolean = true
)

/**
 * Where the remote is, and where it was in each part. Moving is only arithmetic, so that nothing on the page is
 * ever out of reach or loses its place: the letters on the left, the genres below them, the covers on the right.
 */
internal data class Board(
    val zone: Zone = Zone.KEYS,
    val key: Int = 0,
    val line: Int = 0,
    val kind: Int = 0,
    val tag: Int = 0,
    val cover: Int = 0,
    /** The genre whose covers are up. */
    val genre: Int? = null
) {
    /** The letters fold away while one goes through the genres. */
    fun folded(room: Room): Boolean = !room.hints && genre != null

    /** Null when there is nothing further that way: the menu opens on the left, and elsewhere nothing happens. */
    fun move(way: Way, room: Room): Board? = when (zone) {
        Zone.FIELD -> when (way) {
            Way.RIGHT -> if (room.mic) copy(zone = Zone.MIC) else toCovers(room) ?: copy(zone = Zone.KINDS)
            Way.DOWN -> below(room)
            else -> null
        }
        Zone.MIC -> when (way) {
            Way.LEFT -> copy(zone = Zone.FIELD)
            Way.RIGHT -> copy(zone = Zone.KINDS)
            Way.DOWN -> below(room)
            Way.UP -> null
        }
        Zone.KEYS -> onKeys(way, room)
        Zone.LIST -> when (way) {
            Way.LEFT -> null
            Way.RIGHT -> toCovers(room)
            Way.DOWN -> if (line < room.lines - 1) onLine(line + 1, room) else null
            Way.UP -> if (line > 0) onLine(line - 1, room) else copy(zone = Zone.KEYS, key = SPACE, genre = null, tag = 0)
        }
        Zone.KINDS -> when (way) {
            Way.LEFT -> if (kind > 0) copy(kind = kind - 1) else copy(zone = if (room.mic) Zone.MIC else Zone.FIELD)
            Way.RIGHT -> if (kind < KINDS - 1) copy(kind = kind + 1) else null
            Way.DOWN -> if (room.tags > 0) copy(zone = Zone.TAGS) else toCovers(room)
            Way.UP -> null
        }
        Zone.TAGS -> when (way) {
            Way.LEFT -> if (tag > 0) copy(tag = tag - 1) else toPanel(room)
            Way.RIGHT -> if (tag < room.tags - 1) copy(tag = tag + 1) else null
            Way.DOWN -> toCovers(room)
            Way.UP -> copy(zone = Zone.KINDS)
        }
        Zone.COVERS -> when (way) {
            Way.LEFT -> if (cover % COLUMNS > 0) copy(cover = cover - 1) else toPanel(room)
            Way.RIGHT -> if (cover % COLUMNS < COLUMNS - 1 && cover < room.covers - 1) copy(cover = cover + 1) else null
            Way.UP -> if (cover >= COLUMNS) copy(cover = cover - COLUMNS) else copy(zone = if (room.tags > 0) Zone.TAGS else Zone.KINDS)
            Way.DOWN -> if (cover / COLUMNS < (room.covers - 1) / COLUMNS) copy(cover = minOf(cover + COLUMNS, room.covers - 1)) else null
        }
    }

    private fun onKeys(way: Way, room: Room): Board? {
        val row = if (key >= SPACE) LETTER_ROWS else key / KEY_COLUMNS
        val column = when { key == SPACE -> 1; key == DELETE -> 4; else -> key % KEY_COLUMNS }
        return when (way) {
            Way.LEFT -> if (key == DELETE) copy(key = SPACE) else if (key == SPACE || column == 0) null else copy(key = key - 1)
            Way.RIGHT -> if (key == SPACE) copy(key = DELETE) else if (key == DELETE || column == KEY_COLUMNS - 1) toCovers(room) else copy(key = key + 1)
            Way.UP -> if (row == 0) copy(zone = Zone.FIELD) else copy(key = (row - 1) * KEY_COLUMNS + column)
            Way.DOWN -> when {
                row < LETTER_ROWS - 1 -> copy(key = key + KEY_COLUMNS)
                row == LETTER_ROWS - 1 -> copy(key = if (column < KEY_COLUMNS / 2) SPACE else DELETE)
                room.lines > 0 -> onLine(0, room)
                else -> null
            }
        }
    }

    /** From the field down: the letters, or the genres while the letters are folded away. */
    private fun below(room: Room) = if (folded(room)) onLine(genre ?: 0, room) else copy(zone = Zone.KEYS)

    fun onLine(at: Int, room: Room): Board = if (room.hints) copy(zone = Zone.LIST, line = at) else
        copy(zone = Zone.LIST, line = at, genre = at, tag = if (at == genre) tag else 0, cover = if (at == genre) cover else 0)

    private fun toCovers(room: Room): Board? = if (room.covers > 0) copy(zone = Zone.COVERS, cover = cover.coerceIn(0, room.covers - 1)) else null

    /** Back to the left, where it was left. */
    fun toPanel(room: Room): Board = when {
        folded(room) -> copy(zone = Zone.LIST, line = genre ?: 0)
        zone == Zone.COVERS || zone == Zone.TAGS || zone == Zone.KINDS -> copy(zone = Zone.KEYS)
        else -> this
    }

    /** Back: one step out. Null when there is none left on this page. */
    fun back(room: Room): Board? = when (zone) {
        Zone.COVERS -> if (cover >= COLUMNS) copy(cover = 0) else toPanel(room)
        Zone.TAGS, Zone.KINDS -> toPanel(room)
        Zone.LIST -> copy(zone = Zone.KEYS, genre = null, tag = 0)
        else -> if (genre != null) copy(zone = Zone.KEYS, genre = null, tag = 0) else null
    }

    companion object {
        const val COLUMNS = 4
        const val KEY_COLUMNS = 6
        const val LETTERS = "abcdefghijklmnopqrstuvwxyz1234567890"
        const val LETTER_ROWS = 6
        const val SPACE = 36
        const val DELETE = 37
        const val KINDS = 3
    }
}
