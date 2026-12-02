package com.classic.puzzle2048

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.classic.puzzle2048.databinding.ActivityMainBinding
import kotlin.math.abs

/**
 * Decoy 2048 puzzle activity.
 * Unlocks [VaultActivity] when the "SKOR" box is tapped 5 times within 2 seconds.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private val engine = Game2048Engine()
    private val boardSnapshot = IntArray(Game2048Engine.CELL_COUNT)

    private val tapHandler = Handler(Looper.getMainLooper())
    private var secretTapCount = 0
    private var firstTapElapsedMs = 0L

    private val tapResetRunnable = Runnable {
        resetSecretTapCounter()
    }

    private var downX = 0f
    private var downY = 0f
    private var swipeHandled = false
    private var swipeThresholdPx = 0f
    private var isOverlayBlocking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        swipeThresholdPx = resources.displayMetrics.density * SWIPE_THRESHOLD_DP

        engine.restoreState(prefs)
        renderGameState(animate = false)
        if (engine.isGameOver()) {
            showOverlay(won = false)
        }

        setupListeners()
    }

    override fun onStop() {
        super.onStop()
        resetSecretTapCounter()
        engine.saveState(prefs)
    }

    override fun onDestroy() {
        tapHandler.removeCallbacks(tapResetRunnable)
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!isOverlayBlocking) {
            val direction = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> Game2048Engine.Direction.UP
                KeyEvent.KEYCODE_DPAD_DOWN -> Game2048Engine.Direction.DOWN
                KeyEvent.KEYCODE_DPAD_LEFT -> Game2048Engine.Direction.LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> Game2048Engine.Direction.RIGHT
                else -> null
            }
            if (direction != null) {
                performMove(direction)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun applySystemBarInsets() {
        val basePadding = (BASE_PADDING_DP * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                basePadding + bars.left,
                basePadding + bars.top,
                basePadding + bars.right,
                basePadding + bars.bottom
            )
            insets
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.scoreBox.setOnClickListener {
            handleSecretScoreTap()
        }

        binding.btnRestart.setOnClickListener {
            restartGame()
        }

        binding.btnOverlayRestart.setOnClickListener {
            restartGame()
        }

        binding.btnOverlayContinue.setOnClickListener {
            hideOverlay()
        }

        binding.boardArea.setOnTouchListener { _, event ->
            handleBoardTouch(event)
        }
    }

    private fun handleBoardTouch(event: MotionEvent): Boolean {
        if (isOverlayBlocking) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                swipeHandled = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (swipeHandled) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dx) >= swipeThresholdPx || abs(dy) >= swipeThresholdPx) {
                    swipeHandled = true
                    val direction = if (abs(dx) > abs(dy)) {
                        if (dx > 0f) Game2048Engine.Direction.RIGHT else Game2048Engine.Direction.LEFT
                    } else {
                        if (dy > 0f) Game2048Engine.Direction.DOWN else Game2048Engine.Direction.UP
                    }
                    performMove(direction)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swipeHandled = false
                return true
            }
        }
        return false
    }

    private fun performMove(direction: Game2048Engine.Direction) {
        val outcome = engine.move(direction)
        if (!outcome.moved) return

        engine.saveState(prefs)
        renderGameState(
            spawnedIndex = outcome.spawnedIndex,
            mergedMask = outcome.mergedIndices,
            animate = true
        )

        when {
            outcome.isGameOver -> showOverlay(won = false)
            outcome.newlyWon -> showOverlay(won = true)
        }
    }

    private fun restartGame() {
        hideOverlay()
        engine.newGame()
        engine.saveState(prefs)
        renderGameState(animate = false)
    }

    private fun renderGameState(
        spawnedIndex: Int = -1,
        mergedMask: BooleanArray? = null,
        animate: Boolean
    ) {
        binding.tvScoreValue.text = engine.score.toString()
        binding.tvBestValue.text = engine.highScore.toString()
        engine.getBoardSnapshot(boardSnapshot)
        binding.gameBoard.updateBoard(
            values = boardSnapshot,
            spawnedIndex = spawnedIndex,
            mergedMask = mergedMask,
            animate = animate
        )
    }

    private fun showOverlay(won: Boolean) {
        isOverlayBlocking = true
        binding.overlayPanel.visibility = View.VISIBLE
        if (won) {
            binding.tvOverlayTitle.setText(R.string.game_won_title)
            binding.btnOverlayContinue.visibility = View.VISIBLE
        } else {
            binding.tvOverlayTitle.setText(R.string.game_over_title)
            binding.btnOverlayContinue.visibility = View.GONE
        }
    }

    private fun hideOverlay() {
        isOverlayBlocking = false
        binding.overlayPanel.visibility = View.GONE
    }

    private fun handleSecretScoreTap() {
        val now = SystemClock.elapsedRealtime()
        if (secretTapCount == 0 || now - firstTapElapsedMs > UNLOCK_WINDOW_MS) {
            secretTapCount = 1
            firstTapElapsedMs = now
        } else {
            secretTapCount++
        }

        tapHandler.removeCallbacks(tapResetRunnable)
        if (secretTapCount >= UNLOCK_TAP_THRESHOLD) {
            resetSecretTapCounter()
            startActivity(Intent(this, VaultActivity::class.java))
        } else {
            tapHandler.postDelayed(tapResetRunnable, UNLOCK_WINDOW_MS)
        }
    }

    private fun resetSecretTapCounter() {
        tapHandler.removeCallbacks(tapResetRunnable)
        secretTapCount = 0
        firstTapElapsedMs = 0L
    }

    companion object {
        private const val PREFS_NAME = "game_2048_prefs"
        private const val BASE_PADDING_DP = 20f
        private const val SWIPE_THRESHOLD_DP = 32f
        private const val UNLOCK_TAP_THRESHOLD = 5
        private const val UNLOCK_WINDOW_MS = 2000L
    }
}
