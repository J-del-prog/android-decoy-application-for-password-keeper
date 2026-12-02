package com.classic.puzzle2048

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.min

/**
 * Lightweight single-View Canvas renderer for the 4x4 2048 puzzle grid.
 * Pre-allocates Paint and RectF objects to avoid per-frame GC allocations.
 */
class GameBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val gridValues = IntArray(Game2048Engine.CELL_COUNT)
    private val mergedCells = BooleanArray(Game2048Engine.CELL_COUNT)
    private var spawnedCell = -1
    private var animProgress = 1f
    private var popAnimator: ValueAnimator? = null

    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_BOARD_BG
        style = Paint.Style.FILL
    }

    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private val boardRect = RectF()
    private val tileRect = RectF()
    private val density = resources.displayMetrics.density
    private val boardRadius = 12f * density
    private val tileRadius = 8f * density
    private val cellGap = 10f * density

    fun updateBoard(
        values: IntArray,
        spawnedIndex: Int = -1,
        mergedMask: BooleanArray? = null,
        animate: Boolean = false
    ) {
        require(values.size == Game2048Engine.CELL_COUNT)
        values.copyInto(gridValues)
        spawnedCell = spawnedIndex
        if (mergedMask != null && mergedMask.size == Game2048Engine.CELL_COUNT) {
            mergedMask.copyInto(mergedCells)
        } else {
            mergedCells.fill(false)
        }

        popAnimator?.cancel()
        if (animate && (spawnedIndex >= 0 || mergedCells.any { it })) {
            animProgress = 0f
            popAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ANIM_DURATION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener { animator ->
                    animProgress = animator.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = 1f
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)

        val side = when {
            widthMode == MeasureSpec.UNSPECIFIED && heightMode == MeasureSpec.UNSPECIFIED -> {
                (300f * density).toInt()
            }
            heightMode == MeasureSpec.UNSPECIFIED -> widthSize
            widthMode == MeasureSpec.UNSPECIFIED -> heightSize
            else -> min(widthSize, heightSize)
        }
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width, height).toFloat()
        if (side <= 0f) return

        val leftOffset = (width - side) / 2f
        val topOffset = (height - side) / 2f
        boardRect.set(leftOffset, topOffset, leftOffset + side, topOffset + side)
        canvas.drawRoundRect(boardRect, boardRadius, boardRadius, boardPaint)

        val gridSize = Game2048Engine.GRID_SIZE
        val totalSpacing = cellGap * (gridSize + 1)
        val cellSize = (side - totalSpacing) / gridSize
        if (cellSize <= 0f) return

        for (row in 0 until gridSize) {
            for (col in 0 until gridSize) {
                val index = row * gridSize + col
                val left = leftOffset + cellGap + col * (cellSize + cellGap)
                val top = topOffset + cellGap + row * (cellSize + cellGap)
                val right = left + cellSize
                val bottom = top + cellSize

                // Always draw empty cell slot underneath so animated tiles stay grounded
                tilePaint.color = COLOR_TILE_EMPTY
                tileRect.set(left, top, right, bottom)
                canvas.drawRoundRect(tileRect, tileRadius, tileRadius, tilePaint)

                val value = gridValues[index]
                if (value == 0) continue

                val scale = computeTileScale(index)
                if (scale != 1f) {
                    val halfScaled = (cellSize * scale) / 2f
                    val cx = (left + right) / 2f
                    val cy = (top + bottom) / 2f
                    tileRect.set(cx - halfScaled, cy - halfScaled, cx + halfScaled, cy + halfScaled)
                }

                tilePaint.color = tileBackgroundColor(value)
                canvas.drawRoundRect(tileRect, tileRadius, tileRadius, tilePaint)

                val label = tileLabel(value)
                textPaint.color = tileTextColor(value)
                textPaint.textSize = computeTextSize(cellSize * scale, label.length)
                val baseline = tileRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, tileRect.centerX(), baseline, textPaint)
            }
        }
    }

    override fun onDetachedFromWindow() {
        popAnimator?.cancel()
        popAnimator = null
        super.onDetachedFromWindow()
    }

    private fun computeTileScale(index: Int): Float {
        if (animProgress >= 1f) return 1f
        return when {
            index == spawnedCell -> 0.72f + (0.28f * animProgress)
            mergedCells[index] -> {
                // Quick pulse 1.0 -> 1.10 -> 1.0
                val pulse = if (animProgress < 0.5f) animProgress * 2f else (1f - animProgress) * 2f
                1f + (0.10f * pulse)
            }
            else -> 1f
        }
    }

    private fun computeTextSize(size: Float, digits: Int): Float {
        return when {
            digits <= 2 -> size * 0.43f
            digits == 3 -> size * 0.35f
            digits == 4 -> size * 0.28f
            else -> size * 0.22f
        }
    }

    private fun tileLabel(value: Int): String = when (value) {
        2 -> "2"
        4 -> "4"
        8 -> "8"
        16 -> "16"
        32 -> "32"
        64 -> "64"
        128 -> "128"
        256 -> "256"
        512 -> "512"
        1024 -> "1024"
        2048 -> "2048"
        4096 -> "4096"
        8192 -> "8192"
        else -> value.toString()
    }

    private fun tileBackgroundColor(value: Int): Int = when (value) {
        2 -> 0xFF2F3441.toInt()
        4 -> 0xFF3A4152.toInt()
        8 -> 0xFFD97706.toInt()
        16 -> 0xFFEA580C.toInt()
        32 -> 0xFFDC2626.toInt()
        64 -> 0xFFB91C1C.toInt()
        128 -> 0xFFCA8A04.toInt()
        256 -> 0xFFD99B08.toInt()
        512 -> 0xFFE5A90A.toInt()
        1024 -> 0xFFF59E0B.toInt()
        2048 -> 0xFFFACC15.toInt()
        else -> 0xFF10B981.toInt()
    }

    private fun tileTextColor(value: Int): Int = when (value) {
        2 -> 0xFFE5E7EB.toInt()
        4 -> 0xFFF3F4F6.toInt()
        512, 1024, 2048 -> 0xFF121316.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    companion object {
        private const val ANIM_DURATION_MS = 115L
        private const val COLOR_BOARD_BG = 0xFF1A1C21.toInt()
        private const val COLOR_TILE_EMPTY = 0xFF242730.toInt()
    }
}
