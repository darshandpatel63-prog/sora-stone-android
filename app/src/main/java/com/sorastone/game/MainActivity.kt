package com.sorastone.game

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager

class MainActivity : Activity() {
    private lateinit var game: Game
    private lateinit var view: GameView
    private val sfx = Sfx()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#F4F1EA")
        game = Game(this)
        view = GameView(this, game, sfx)
        setContentView(view)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!view.onBack()) super.onBackPressed()
    }

    override fun onPause() {
        view.onHostPause()
        game.save()
        super.onPause()
    }

    override fun onDestroy() {
        game.destroy()
        super.onDestroy()
    }
}
