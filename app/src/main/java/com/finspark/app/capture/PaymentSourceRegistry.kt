package com.finspark.app.capture

import com.finspark.app.data.local.prefs.AutoCaptureConfig

enum class PaymentSourceGroup(val displayName: String) {
    WECHAT("微信支付"),
    ALIPAY("支付宝"),
    UNIONPAY("云闪付"),
    BANK_AND_SMS("银行与短信"),
    ECOMMERCE_AND_LIFE("电商与生活服务"),
    CUSTOM("自定义来源"),
}

object PaymentSourceRegistry {
    const val PKG_WECHAT: String = "com.tencent.mm"
    const val PKG_ALIPAY: String = "com.eg.android.AlipayGphone"
    const val PKG_UNIONPAY: String = "com.unionpay"
    const val PKG_ANDROID_MMS: String = "com.android.mms"
    const val PKG_MEITUAN: String = "com.sankuai.meituan"
    const val PKG_SHELL: String = "com.android.shell"
    const val DEBUG_TEST_TAG_PREFIX: String = "finspark_test_"

    val BANK_AND_SMS_PACKAGES: Set<String> = setOf(
        PKG_ANDROID_MMS,
        "com.google.android.apps.messaging",
        "com.miui.mms",
        "com.samsung.android.messaging",
        "cmb.pb",
        "com.cmbchina.ccd.pluto.cmbActivity",
        "com.icbc",
        "com.icbc.elife",
        "com.chinamworld.main",
        "com.android.bankabc",
        "com.bankcomm.Bankcomm",
        "com.pingan.paces.ccms",
        "com.chinamworld.bocmbci",
        "com.cib.cibmb",
        "com.yitong.mbank.psbc",
        "com.ecitic.bank.mobile",
        "com.cebbank.mobile.cemb",
        "com.cgbchina.xpt",
        "cn.com.spdb.mobilebank.per",
        "cn.com.cmbc.newmbank",
        "com.hxb.mobile.client",
        "com.webank.wemoney",
        "com.mybank.android.phone",
        "com.csii.bj.ui",
        "com.nbbank",
    )

    val ECOMMERCE_AND_LIFE_PACKAGES: Set<String> = setOf(
        PKG_MEITUAN,
        "com.sankuai.meituan.takeoutnew",
        "com.dianping.v1",
        "com.jingdong.app.mall",
        "com.jd.jrapp",
        "com.xunmeng.pinduoduo",
        "com.ss.android.ugc.aweme",
        "com.taobao.taobao",
        "com.MobileTicket",
        "ctrip.android.view",
        "me.ele",
        "com.sdu.didi.psnger",
    )

    val ALL_BUILTIN_PACKAGES: Set<String> = setOf(
        PKG_WECHAT,
        PKG_ALIPAY,
        PKG_UNIONPAY,
    ) + BANK_AND_SMS_PACKAGES + ECOMMERCE_AND_LIFE_PACKAGES

    private val PACKAGE_LABELS: Map<String, String> = mapOf(
        PKG_WECHAT to "微信支付",
        PKG_ALIPAY to "支付宝",
        PKG_UNIONPAY to "云闪付",
        PKG_ANDROID_MMS to "短信/银行通知",
        "com.google.android.apps.messaging" to "短信/银行通知",
        "com.miui.mms" to "短信/银行通知",
        "com.samsung.android.messaging" to "短信/银行通知",
        "cmb.pb" to "招商银行",
        "com.cmbchina.ccd.pluto.cmbActivity" to "掌上生活",
        "com.icbc" to "工商银行",
        "com.icbc.elife" to "工银e生活",
        "com.chinamworld.main" to "建设银行",
        "com.android.bankabc" to "农业银行",
        "com.bankcomm.Bankcomm" to "交通银行",
        "com.pingan.paces.ccms" to "平安银行",
        "com.chinamworld.bocmbci" to "中国银行",
        "com.cib.cibmb" to "兴业银行",
        "com.yitong.mbank.psbc" to "邮储银行",
        "com.ecitic.bank.mobile" to "中信银行",
        "com.cebbank.mobile.cemb" to "光大银行",
        "com.cgbchina.xpt" to "广发银行",
        "cn.com.spdb.mobilebank.per" to "浦发银行",
        "cn.com.cmbc.newmbank" to "民生银行",
        "com.hxb.mobile.client" to "华夏银行",
        "com.webank.wemoney" to "微众银行",
        "com.mybank.android.phone" to "网商银行",
        "com.csii.bj.ui" to "北京银行",
        "com.nbbank" to "宁波银行",
        PKG_MEITUAN to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "com.dianping.v1" to "大众点评",
        "com.jingdong.app.mall" to "京东",
        "com.jd.jrapp" to "京东金融",
        "com.xunmeng.pinduoduo" to "拼多多",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.taobao.taobao" to "淘宝",
        "com.MobileTicket" to "铁路12306",
        "ctrip.android.view" to "携程旅行",
        "me.ele" to "饿了么",
        "com.sdu.didi.psnger" to "滴滴出行",
    )

    /**
     * Maps a raw notification package to its effective source package.
     * Debug builds allow `com.android.shell` ONLY when `tag` starts with `finspark_test_`
     * so emulator/device E2E verification can exercise the real NotificationListenerService pipeline
     * with zero release-build exposure.
     */
    fun resolveEffectivePackage(
        rawPackage: String,
        tag: String?,
        isDebuggable: Boolean,
        customPackages: Map<String, String> = emptyMap(),
    ): String? {
        if (isDebuggable && rawPackage == PKG_SHELL && tag != null && tag.startsWith(DEBUG_TEST_TAG_PREFIX)) {
            return when {
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}wx") -> PKG_WECHAT
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}zfb") -> PKG_ALIPAY
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}yl") -> PKG_UNIONPAY
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}bank") -> PKG_ANDROID_MMS
                tag.startsWith("${DEBUG_TEST_TAG_PREFIX}ec") -> PKG_MEITUAN
                else -> null
            }
        }
        return rawPackage.takeIf { resolveSourceGroup(it, customPackages) != null }
    }

    fun resolveSourceGroup(
        effectivePackage: String,
        customPackages: Map<String, String> = emptyMap(),
    ): PaymentSourceGroup? = when {
        effectivePackage == PKG_WECHAT -> PaymentSourceGroup.WECHAT
        effectivePackage == PKG_ALIPAY -> PaymentSourceGroup.ALIPAY
        effectivePackage == PKG_UNIONPAY -> PaymentSourceGroup.UNIONPAY
        effectivePackage in BANK_AND_SMS_PACKAGES -> PaymentSourceGroup.BANK_AND_SMS
        effectivePackage in ECOMMERCE_AND_LIFE_PACKAGES -> PaymentSourceGroup.ECOMMERCE_AND_LIFE
        effectivePackage in customPackages -> PaymentSourceGroup.CUSTOM
        else -> null
    }

    fun isEnabled(group: PaymentSourceGroup, config: AutoCaptureConfig): Boolean {
        if (!config.enabled) return false
        return when (group) {
            PaymentSourceGroup.WECHAT -> config.enableWeChat
            PaymentSourceGroup.ALIPAY -> config.enableAlipay
            PaymentSourceGroup.UNIONPAY -> config.enableUnionPay
            PaymentSourceGroup.BANK_AND_SMS -> config.enableBankAndSms
            PaymentSourceGroup.ECOMMERCE_AND_LIFE -> config.enableEcommerceAndLife
            PaymentSourceGroup.CUSTOM -> true
        }
    }

    fun displayLabelFor(
        effectivePackage: String,
        customPackages: Map<String, String> = emptyMap(),
    ): String =
        PACKAGE_LABELS[effectivePackage]
            ?: customPackages[effectivePackage]?.takeIf { it.isNotBlank() }
            ?: resolveSourceGroup(effectivePackage, customPackages)?.displayName
            ?: "自动捕获"
}
