package com.finspark.app.capture

import com.finspark.app.data.local.prefs.AutoCaptureConfig

enum class PaymentSourceGroup(val displayName: String) {
    WECHAT("微信支付"),
    ALIPAY("支付宝"),
    UNIONPAY("云闪付"),
    BANK_AND_SMS("银行与短信"),
}

object PaymentSourceRegistry {
    const val PKG_WECHAT: String = "com.tencent.mm"
    const val PKG_ALIPAY: String = "com.eg.android.AlipayGphone"
    const val PKG_UNIONPAY: String = "com.unionpay"
    const val PKG_ANDROID_MMS: String = "com.android.mms"
    const val PKG_SHELL: String = "com.android.shell"
    const val DEBUG_TEST_TAG_PREFIX: String = "finspark_test_"

    val BANK_AND_SMS_PACKAGES: Set<String> = setOf(
        PKG_ANDROID_MMS,
        "com.google.android.apps.messaging",
        "com.miui.mms",
        "com.samsung.android.messaging",
        "cmb.pb",
        "com.icbc",
        "com.chinamworld.main",
        "com.android.bankabc",
        "com.bankcomm.Bankcomm",
        "com.pingan.paces.ccms",
        "com.chinamworld.bocmbci",
        "com.cib.cibmb",
    )

    private val PACKAGE_LABELS: Map<String, String> = mapOf(
        PKG_WECHAT to "微信支付",
        PKG_ALIPAY to "支付宝",
        PKG_UNIONPAY to "云闪付",
        PKG_ANDROID_MMS to "短信/银行通知",
        "com.google.android.apps.messaging" to "短信/银行通知",
        "com.miui.mms" to "短信/银行通知",
        "com.samsung.android.messaging" to "短信/银行通知",
        "cmb.pb" to "招商银行",
        "com.icbc" to "工商银行",
        "com.chinamworld.main" to "建设银行",
        "com.android.bankabc" to "农业银行",
        "com.bankcomm.Bankcomm" to "交通银行",
        "com.pingan.paces.ccms" to "平安银行",
        "com.chinamworld.bocmbci" to "中国银行",
        "com.cib.cibmb" to "兴业银行",
    )

    /**
     * Maps a raw notification package to its effective source package.
     * Debug builds allow `com.android.shell` ONLY when `tag` starts with `finspark_test_`
     * so emulator E2E verification can exercise the real NotificationListenerService pipeline
     * with zero release-build exposure.
     */
    fun resolveEffectivePackage(
        rawPackage: String,
        tag: String?,
        isDebuggable: Boolean,
    ): String? {
        if (isDebuggable && rawPackage == PKG_SHELL && tag != null && tag.startsWith(DEBUG_TEST_TAG_PREFIX)) {
            return when {
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}wx") -> PKG_WECHAT
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}zfb") -> PKG_ALIPAY
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}yl") -> PKG_UNIONPAY
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}bank") -> PKG_ANDROID_MMS
                else -> null
            }
        }
        return rawPackage.takeIf { resolveSourceGroup(it) != null }
    }

    fun resolveSourceGroup(effectivePackage: String): PaymentSourceGroup? = when {
        effectivePackage == PKG_WECHAT -> PaymentSourceGroup.WECHAT
        effectivePackage == PKG_ALIPAY -> PaymentSourceGroup.ALIPAY
        effectivePackage == PKG_UNIONPAY -> PaymentSourceGroup.UNIONPAY
        effectivePackage in BANK_AND_SMS_PACKAGES -> PaymentSourceGroup.BANK_AND_SMS
        else -> null
    }

    fun isEnabled(group: PaymentSourceGroup, config: AutoCaptureConfig): Boolean {
        if (!config.enabled) return false
        return when (group) {
            PaymentSourceGroup.WECHAT -> config.enableWeChat
            PaymentSourceGroup.ALIPAY -> config.enableAlipay
            PaymentSourceGroup.UNIONPAY -> config.enableUnionPay
            PaymentSourceGroup.BANK_AND_SMS -> config.enableBankAndSms
        }
    }

    fun displayLabelFor(effectivePackage: String): String =
        PACKAGE_LABELS[effectivePackage]
            ?: resolveSourceGroup(effectivePackage)?.displayName
            ?: "自动捕获"
}
