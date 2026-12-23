package com.sorastone.game

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.WindowManager

class MainActivity : Activity() {
    private lateinit var game: Game
    private lateinit var view: GameView
    private val sfx = Sfx()
    private lateinit var root: FrameLayout
    private var gl: R3View? = null

    /** The 3D surface exists only while Sora Runner is on screen, so other games pay nothing for it. */
    private val r3Host = object : R3Host {
        private var wanted = false
        private var quality = 1
        private var bottom = 0

        override fun show(bottomPx: Int, quality: Int) {
            this.quality = quality
            bottom = bottomPx
            gl?.setQuality(quality)
            if (wanted) return
            wanted = true
            // never change the view tree from inside onDraw
            root.post {
                if (!wanted || gl != null) return@post
                val v = R3View(this@MainActivity)
                v.setQuality(this.quality)
                val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                lp.bottomMargin = bottom
                root.addView(v, 0, lp)
                gl = v
            }
        }

        override fun submit(frame: R3Frame) {
            gl?.submit(frame)
        }

        override fun hide() {
            if (!wanted) return
            wanted = false
            root.post {
                if (wanted) return@post
                gl?.let { it.onPause(); root.removeView(it) }
                gl = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#F4F1EA")
        game = Game(this)
        view = GameView(this, game, sfx)
        root = FrameLayout(this)
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.r3 = r3Host
        setContentView(root)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!view.onBack()) super.onBackPressed()
    }

    override fun onPause() {
        view.onHostPause()
        gl?.onPause()
        game.save()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        gl?.onResume()
        view.invalidate()
    }

    override fun onDestroy() {
        game.destroy()
        super.onDestroy()
    }
}
