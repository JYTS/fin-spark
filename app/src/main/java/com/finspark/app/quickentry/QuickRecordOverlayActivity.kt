package com.finspark.app.quickentry

import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Translucent half-screen quick-record overlay Activity.
 * Full Compose sheet, ACTION_SEND image share handling, and screenshot-token auto-parse
 * are completed in Milestone v0.2-B.
 */
class QuickRecordOverlayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
