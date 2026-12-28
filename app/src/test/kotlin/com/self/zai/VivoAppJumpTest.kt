package com.self.zai

import com.self.zai.model.AppSettings
import com.self.zai.phone.AppJumpRequest
import org.junit.Test
import org.junit.Assert.*

class VivoAppJumpTest {
    private val ticket = AppJumpRequest("com.chaoxing.mobile", "学习通", 200L)
    private val labels = listOf("“随行 AI”想要打开“学习通”", "始终打开", "仅打开一次", "取消")
    private fun matches(text: List<String>, pkg: String = "com.vivo.appfilter", now: Long = 800L, unlocked: Boolean = true) =
        ticket.matches(pkg, text, now, unlocked)

    @Test fun explicitOptInAndRealPair() {
        assertFalse(AppSettings().alwaysOpenVivoJumps)
        assertTrue(matches(labels))
    }
    @Test fun otherSourceOrTargetStaysManual() {
        assertFalse(matches(labels.drop(1) + "“非Zai”想要打开“学习通”"))
        assertFalse(matches(labels.drop(1) + "“随行 AI”想要打开“微信”"))
        assertFalse(matches(labels, "org.suixingai.assistant"))
        assertFalse(matches(labels, "com.vivo.permissionmanager"))
        assertFalse(matches(labels, "com.android.packageinstaller"))
    }
    @Test fun noPartialOrAmbiguousDialogs() {
        for (item in labels) assertFalse(matches(labels - item))
        assertFalse(matches(labels + "始终打开"))
        assertFalse(matches(labels + "“随行 AI”想要打开“QQ”"))
        assertFalse(matches(listOf("授权本次安装","始终打开","仅打开一次","取消")))
    }
    @Test fun noStaleOrLockedActions() {
        assertFalse(matches(labels, now=199L))
        assertFalse(matches(labels, now=5201L))
        assertFalse(matches(labels, unlocked=false))
    }
    @Test fun rejectOtherConfirmationFlows() {
        val view = "android.intent.action.VIEW"
        assertTrue(AppJumpRequest.eligible("android.intent.action.MAIN", null))
        assertTrue(AppJumpRequest.eligible(view, "baidumap://map/direction"))
        assertFalse(AppJumpRequest.eligible("android.intent.action.CALL", "tel:123"))
        assertFalse(AppJumpRequest.eligible("android.settings.APPLICATION_DETAILS_SETTINGS", "package:example"))
        for (url in listOf("tel:123", "market://details", "content://local", "alipays://app", "https://host/pay",
            "https://host/oauth", "file:///app.apk", "sms:123")) assertFalse(AppJumpRequest.eligible(view, url))
    }

    @Test fun vivoButtonAndItsChildCountAsOneChoice() {
        val tree = listOf(
            Triple("com.vivo.appfilter:id/alertTitle", "“随行 AI”想要打开“学习通”", ""),
            Triple("android:id/button1", "", "始终打开"),
            Triple("com.vivo.appfilter:id/vbutton_title", "始终打开", ""),
            Triple("android:id/button3", "", "仅打开一次"),
            Triple("com.vivo.appfilter:id/vbutton_title", "仅打开一次", ""),
            Triple("android:id/button2", "", "取消"),
            Triple("com.vivo.appfilter:id/vbutton_title", "取消", "")
        )
        val actual = tree.mapNotNull { (id, text, description) -> AppJumpRequest.dialogLabel(id, text, description) }
        assertEquals(labels, actual)
        assertTrue(matches(actual))
        assertFalse(matches(actual + AppJumpRequest.ALWAYS))
        assertNull(AppJumpRequest.dialogLabel("android:id/button3", "", "始终打开"))
        assertNull(AppJumpRequest.dialogLabel("android:id/button1", "仅打开一次", "始终打开"))
        assertNull(AppJumpRequest.dialogLabel("other:id/button1", "始终打开", ""))
    }

    @Test fun sameRuleAcrossApps() {
        for (name in listOf("淘宝", "学习通", "Teams", "百度地图", "铁路12306", "QQ", "京东", "我的新应用")) {
            val anyApp = AppJumpRequest("pkg",name,200L)
            assertTrue(anyApp.matches("com.vivo.appfilter", listOf("“随行 AI”想要打开“$name”") + labels.drop(1),500,true))
        }
    }
}
