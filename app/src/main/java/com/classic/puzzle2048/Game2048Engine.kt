package com.classic.puzzle2048

import android.content.SharedPreferences
import kotlin.random.Random

/**
 * Pure Kotlin 4x4 2048 puzzle engine with zero external dependencies.
 */
class Game2048Engine {

    enum class Direction {
        UP, DOWN, LEFT, RIGHT
    }

    class MoveOutcome(
        val moved: Boolean,
        val pointsGained: Int,
        val spawnedIndex: Int,
        val mergedIndices: BooleanArray,
        val newlyWon: Boolean,
        val isGameOver: Boolean
    )

    private val grid = IntArray(CELL_COUNT)

    var score: Int = 0
        private set

    var highScore: Int = 0
        private set

    var hasWon: Boolean = false
        private set

    fun getBoardSnapshot(out: IntArray) {
        require(out.size == CELL_COUNT)
        grid.copyInto(out)
    }

    fun newGame() {
        grid.fill(0)
        score = 0
        hasWon = false
        spawnRandomTile()
        spawnRandomTile()
    }

    fun move(direction: Direction): MoveOutcome {
        var moved = false
        var pointsGained = 0
        val mergedIndices = BooleanArray(CELL_COUNT)

        val line = IntArray(GRID_SIZE)
        val mergedFlags = BooleanArray(GRID_SIZE)
        val processed = IntArray(GRID_SIZE)

        for (outer in 0 until GRID_SIZE) {
            for (inner in 0 until GRID_SIZE) {
                val cellIndex = mapLineIndex(direction, outer, inner)
                line[inner] = grid[cellIndex]
            }

            val linePoints = slideAndMergeLine(line, processed, mergedFlags)
            pointsGained += linePoints

            for (inner in 0 until GRID_SIZE) {
                val cellIndex = mapLineIndex(direction, outer, inner)
                if (grid[cellIndex] != processed[inner]) {
                    moved = true
                }
                grid[cellIndex] = processed[inner]
                mergedIndices[cellIndex] = mergedFlags[inner]
            }
        }

        var spawnedIndex = -1
        var newlyWon = false

        if (moved) {
            score += pointsGained
            if (score > highScore) {
                highScore = score
            }
            if (!hasWon && containsTargetTile()) {
                hasWon = true
                newlyWon = true
            }
            spawnedIndex = spawnRandomTile()
        }

        return MoveOutcome(
            moved = moved,
            pointsGained = pointsGained,
            spawnedIndex = spawnedIndex,
            mergedIndices = mergedIndices,
            newlyWon = newlyWon,
            isGameOver = isGameOver()
        )
    }

    fun isGameOver(): Boolean {
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                val current = grid[r * GRID_SIZE + c]
                if (current == 0) return false
                if (c + 1 < GRID_SIZE && current == grid[r * GRID_SIZE + (c + 1)]) return false
                if (r + 1 < GRID_SIZE && current == grid[(r + 1) * GRID_SIZE + c]) return false
            }
        }
        return true
    }

    fun saveState(prefs: SharedPreferences) {
        val boardSerialized = grid.joinToString(separator = ",")
        prefs.edit()
            .putInt(PREF_SCORE, score)
            .putInt(PREF_HIGH_SCORE, highScore)
            .putBoolean(PREF_HAS_WON, hasWon)
            .putString(PREF_BOARD, boardSerialized)
            .apply()
    }

    fun restoreState(prefs: SharedPreferences) {
        highScore = prefs.getInt(PREF_HIGH_SCORE, 0).coerceAtLeast(0)
        val savedBoard = prefs.getString(PREF_BOARD, null)
        if (savedBoard.isNullOrBlank()) {
            newGame()
            return
        }

        val tokens = savedBoard.split(",")
        if (tokens.size != CELL_COUNT) {
            newGame()
            return
        }

        var hasNonZero = false
        for (i in 0 until CELL_COUNT) {
            val value = tokens[i].toIntOrNull()
            if (value == null || value < 0 || (value != 0 && (value and (value - 1)) != 0)) {
                newGame()
                return
            }
            grid[i] = value
            if (value > 0) hasNonZero = true
        }

        if (!hasNonZero) {
            newGame()
            return
        }

        score = prefs.getInt(PREF_SCORE, 0).coerceAtLeast(0)
        if (score > highScore) {
            highScore = score
        }
        hasWon = prefs.getBoolean(PREF_HAS_WON, false) || containsTargetTile()
    }

    private fun mapLineIndex(direction: Direction, outer: Int, inner: Int): Int {
        return when (direction) {
            Direction.LEFT -> outer * GRID_SIZE + inner
            Direction.RIGHT -> outer * GRID_SIZE + (GRID_SIZE - 1 - inner)
            Direction.UP -> inner * GRID_SIZE + outer
            Direction.DOWN -> (GRID_SIZE - 1 - inner) * GRID_SIZE + outer
        }
    }

    private fun slideAndMergeLine(
        input: IntArray,
        output: IntArray,
        mergedFlags: BooleanArray
    ): Int {
        output.fill(0)
        mergedFlags.fill(false)

        val compressed = IntArray(GRID_SIZE)
        var compCount = 0
        for (i in 0 until GRID_SIZE) {
            val value = input[i]
            if (value != 0) {
                compressed[compCount++] = value
            }
        }

        var readIdx = 0
        var writeIdx = 0
        var points = 0
        while (readIdx < compCount) {
            if (readIdx + 1 < compCount && compressed[readIdx] == compressed[readIdx + 1]) {
                val mergedValue = compressed[readIdx] * 2
                output[writeIdx] = mergedValue
                mergedFlags[writeIdx] = true
                points += mergedValue
                readIdx += 2
            } else {
                output[writeIdx] = compressed[readIdx]
                readIdx += 1
            }
            writeIdx += 1
        }
        return points
    }

    private fun spawnRandomTile(): Int {
        val emptyIndices = IntArray(CELL_COUNT)
        var emptyCount = 0
        for (i in 0 until CELL_COUNT) {
            if (grid[i] == 0) {
                emptyIndices[emptyCount++] = i
            }
        }
        if (emptyCount == 0) return -1

        val chosenIndex = emptyIndices[Random.nextInt(emptyCount)]
        grid[chosenIndex] = if (Random.nextFloat() < PROBABILITY_TILE_TWO) 2 else 4
        return chosenIndex
    }

    private fun containsTargetTile(): Boolean {
        for (i in 0 until CELL_COUNT) {
            if (grid[i] >= TARGET_TILE) return true
        }
        return false
    }

    companion object {
        const val GRID_SIZE = 4
        const val CELL_COUNT = GRID_SIZE * GRID_SIZE
        private const val TARGET_TILE = 2048
        private const val PROBABILITY_TILE_TWO = 0.9f

        private const val PREF_SCORE = "score"
        private const val PREF_HIGH_SCORE = "high_score"
        private const val PREF_HAS_WON = "has_won"
        private const val PREF_BOARD = "board_state"
    }
}
