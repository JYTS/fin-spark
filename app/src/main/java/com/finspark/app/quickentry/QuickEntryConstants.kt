package com.finspark.app.quickentry

object QuickEntryConstants {
    // Disjoint notification IDs
    const val NOTIFICATION_ID_EVENING_REMINDER: Int = 60_010
    const val NOTIFICATION_ID_FALLBACK: Int = 60_020

    // Channels
    const val CHANNEL_EVENING_REMINDER: String = "finspark_evening_reminder_v1"
    const val CHANNEL_FALLBACK: String = "finspark_quick_entry_fallback_v1"

    // Actions & RemoteInput keys
    const val ACTION_QUICK_REPLY: String = "com.finspark.app.ACTION_QUICK_REPLY"
    const val ACTION_QUICK_SCREENSHOT: String = "com.finspark.app.ACTION_QUICK_SCREENSHOT"
    const val ACTION_EVENING_REMINDER: String = "com.finspark.app.ACTION_EVENING_REMINDER"
    const val KEY_QUICK_REPLY_TEXT: String = "finspark_quick_reply_text"

    // Extras
    const val EXTRA_SOURCE_NOTIFICATION_ID: String = "com.finspark.app.EXTRA_SOURCE_NOTIFICATION_ID"
    const val EXTRA_START_TAB: String = "com.finspark.app.EXTRA_START_TAB"
    const val EXTRA_PREFILL_TEXT: String = "com.finspark.app.EXTRA_PREFILL_TEXT"
    const val EXTRA_AUTO_LAUNCH_PICKER: String = "com.finspark.app.EXTRA_AUTO_LAUNCH_PICKER"
    const val EXTRA_SCREENSHOT_TOKEN: String = "com.finspark.app.EXTRA_SCREENSHOT_TOKEN"
    const val EXTRA_OPEN_ROUTE: String = "com.finspark.app.EXTRA_OPEN_ROUTE"

    const val TAB_MANUAL: String = "MANUAL"
    const val TAB_AI_TEXT: String = "AI_TEXT"
    const val TAB_AI_IMAGE: String = "AI_IMAGE"

    // Disjoint PendingIntent requestCodes (avoids AutoCaptureNotificationHelper ranges)
    const val REQUEST_CODE_OPEN_APP: Int = 1_900_000_001
    const val REQUEST_CODE_BAR_REPLY: Int = 1_900_000_002
    const val REQUEST_CODE_BAR_MANUAL: Int = 1_900_000_003
    const val REQUEST_CODE_BAR_IMAGE_PICK: Int = 1_900_000_004
    const val REQUEST_CODE_BAR_SCREENSHOT: Int = 1_900_000_005
    const val REQUEST_CODE_FALLBACK_OPEN: Int = 1_900_000_006
    const val REQUEST_CODE_MULTI_DRAFT_OPEN: Int = 1_900_000_007
    const val REQUEST_CODE_SCREENSHOT_NOTICE: Int = 1_900_000_008
    const val REQUEST_CODE_EVENING_ALARM: Int = 1_900_000_010
    const val REQUEST_CODE_EVENING_REPLY: Int = 1_900_000_011
    const val REQUEST_CODE_EVENING_OPEN: Int = 1_900_000_012
    const val REQUEST_CODE_TILE_LAUNCH: Int = 1_900_000_013
    const val REQUEST_CODE_BAR_TEXT_OVERLAY: Int = 1_900_000_014
}
