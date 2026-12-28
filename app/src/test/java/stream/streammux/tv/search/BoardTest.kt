package stream.streammux.tv.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardTest {
    private val open = Room(lines = 21, hints = false, tags = 0, covers = 14)
    private val genre = open.copy(tags = 8, covers = 20)
    private val typing = Room(lines = 6, hints = true, tags = 0, covers = 10)

    private fun Board.go(room: Room, vararg ways: Way) = ways.fold(this) { at, way -> checkNotNull(at.move(way, room)) { "$at cannot go $way" } }

    @Test fun `the letters are a grid with two wide keys below`() {
        assertEquals(Board.SPACE, Board(key = 31).go(open, Way.DOWN).key)
        assertEquals(Board.DELETE, Board(key = 34).go(open, Way.DOWN).key)
        assertEquals(31, Board(key = Board.SPACE).go(open, Way.UP).key)
        assertEquals(34, Board(key = Board.DELETE).go(open, Way.UP).key)
        assertEquals(Zone.FIELD, Board(key = 3).go(open, Way.UP).zone)
        assertEquals(36, Board.LETTERS.length)
    }

    @Test fun `the left edge belongs to the menu`() {
        listOf(Board(key = 0), Board(key = 12), Board(key = Board.SPACE), Board(zone = Zone.FIELD), Board(zone = Zone.LIST, line = 3)).forEach { assertNull(it.move(Way.LEFT, open)) }
    }

    @Test fun `passing over a genre chooses it and folds the letters`() {
        val first = Board(key = Board.SPACE).go(open, Way.DOWN)
        assertEquals(0, first.genre)
        assertTrue(first.folded(open))
        val third = first.go(genre, Way.DOWN, Way.DOWN)
        assertEquals(2, third.genre)
        val letters = first.go(genre, Way.UP)
        assertEquals(Zone.KEYS, letters.zone)
        assertNull(letters.genre)
    }

    @Test fun `passing over a hint chooses nothing`() {
        val at = Board(key = Board.DELETE).go(typing, Way.DOWN, Way.DOWN)
        assertEquals(1, at.line)
        assertNull(at.genre)
        assertFalse(at.folded(typing))
    }

    @Test fun `the covers keep their place and give the genre back`() {
        val covers = Board(zone = Zone.LIST, line = 4, genre = 4).go(genre, Way.RIGHT, Way.RIGHT, Way.DOWN)
        assertEquals(5, covers.cover)
        val list = covers.go(genre, Way.LEFT, Way.LEFT)
        assertEquals(Zone.LIST, list.zone)
        assertEquals(4, list.line)
        assertEquals(4, list.go(genre, Way.RIGHT).cover)
    }

    @Test fun `another genre begins at its first theme and cover`() {
        val next = Board(zone = Zone.LIST, line = 4, genre = 4, tag = 3, cover = 9).go(genre, Way.DOWN)
        assertEquals(0, next.tag)
        assertEquals(0, next.cover)
    }

    @Test fun `up from the covers goes through the themes`() {
        assertEquals(Zone.TAGS, Board(zone = Zone.COVERS, genre = 1).go(genre, Way.UP).zone)
        assertEquals(Zone.KINDS, Board(zone = Zone.COVERS, genre = 1).go(genre, Way.UP, Way.UP).zone)
        assertEquals(Zone.KINDS, Board(zone = Zone.COVERS).go(open, Way.UP).zone)
    }

    @Test fun `a short last row is still reached`() {
        assertEquals(13, Board(zone = Zone.COVERS, cover = 11).go(open, Way.DOWN).cover)
        assertNull(Board(zone = Zone.COVERS, cover = 13).move(Way.DOWN, open))
        assertNull(Board(zone = Zone.COVERS, cover = 13).move(Way.RIGHT, open))
    }

    @Test fun `without covers nothing leads to them`() {
        val none = typing.copy(covers = 0, lines = 0)
        assertNull(Board(key = 5).move(Way.RIGHT, none))
        assertNull(Board(key = Board.SPACE).move(Way.DOWN, none))
        assertNull(Board(zone = Zone.KINDS).move(Way.DOWN, none))
    }

    @Test fun `without a microphone the field leads to the covers and is reached again`() {
        val silent = open.copy(mic = false)
        assertEquals(Zone.COVERS, Board(zone = Zone.FIELD).go(silent, Way.RIGHT).zone)
        assertEquals(Zone.FIELD, Board(zone = Zone.KINDS).go(silent, Way.LEFT).zone)
    }

    @Test fun `back always ends outside`() {
        val rooms = listOf(open, genre, typing, open.copy(covers = 0, mic = false))
        for (room in rooms) for (zone in Zone.entries) for (chosen in listOf(null, 5)) {
            var at: Board? = Board(zone = zone, cover = 9, line = 3, genre = chosen)
            repeat(5) { at = at?.back(room) }
            assertNull("$zone $chosen $room", at)
        }
    }

    @Test fun `every part of the page is within reach`() {
        for (room in listOf(open, genre, typing, open.copy(mic = false))) {
            val seen = mutableSetOf(Board())
            val ahead = ArrayDeque(seen)
            while (ahead.isNotEmpty()) {
                val at = ahead.removeFirst()
                Way.entries.mapNotNull { at.move(it, room) }.filter(seen::add).forEach(ahead::add)
            }
            assertEquals((0 until room.covers).toSet(), seen.filter { it.zone == Zone.COVERS }.map { it.cover }.toSet())
            assertEquals((0 until room.lines).toSet(), seen.filter { it.zone == Zone.LIST }.map { it.line }.toSet())
            assertEquals((0..Board.DELETE).toSet(), seen.filter { it.zone == Zone.KEYS }.map { it.key }.toSet())
            assertEquals((0 until room.tags).toSet(), seen.filter { it.zone == Zone.TAGS }.map { it.tag }.toSet())
            assertNotNull(seen.find { it.zone == Zone.KINDS && it.kind == 2 })
        }
    }
}
