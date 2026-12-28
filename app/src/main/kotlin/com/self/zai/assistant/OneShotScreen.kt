package com.self.zai.assistant

import android.app.KeyguardManager
import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import com.self.zai.model.PromptImage
import com.self.zai.phone.ZaiAccessibilityService
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One ephemeral JPEG. Hide our window and IME, never touch the foreground task stack. */
internal object OneShotScreen {
    suspend fun capture(activity:Activity):PromptImage {
        fun safe() = !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus() &&
            !activity.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        check(safe()){"请先解锁并回到浮窗"}
        val svc=checkNotNull(ZaiAccessibilityService.instance){"请先开启 随行 AI 手机操控"}
        val w=activity.window
        val view=w.decorView
        val ime=WindowInsetsCompat.Type.ime()
        WindowCompat.getInsetsController(w,view).hide(ime)
        val until=SystemClock.uptimeMillis()+750
        delay(85)
        while(ViewCompat.getRootWindowInsets(view)?.isVisible(ime)==true && SystemClock.uptimeMillis()<until)delay(32)
        check(ViewCompat.getRootWindowInsets(view)?.isVisible(ime)!=true){"键盘还在显示，请收起后重试"}
        // A zero-alpha Window loses input focus on vivo. Only hide the content subtree.
        val content=checkNotNull(view.findViewById<android.view.View>(android.R.id.content)){"浮窗尚未就绪"}
        val saved=content.alpha
        val frame=try {
            content.alpha=0f
            content.invalidate()
            delay(150)
            check(ViewCompat.getRootWindowInsets(view)?.isVisible(ime)!=true){"键盘还在显示，请收起后重试"}
            check(safe()){"页面已切换，未发送"}
            checkNotNull(svc.captureBitmap()){"未能获取画面，请稍后再试"}
        } finally {
            if(!activity.isDestroyed)content.alpha=saved
        }
        return try {
            check(safe()){"页面已切换，未发送"}
            val image=withContext(Dispatchers.Default){encode(frame)}
            check(safe()){"页面已切换，未发送"}
            image
        } finally { frame.recycle() }
    }
    private fun encode(src:Bitmap):PromptImage{
        val size=maxOf(src.width,src.height)
        val scaled=if(size>2048) Bitmap.createScaledBitmap(src,src.width*2048/size,src.height*2048/size,true) else src
        return try {
            // Secure Android surfaces commonly return a black rectangle with system bars.
            val grid=(1..24).flatMap { y->(1..20).map{x->scaled.getPixel(x*scaled.width/21,y*scaled.height/25) and 0xffffff}}
            check(grid.count{it>0x101010}>=5 && grid.distinct().size>1){"画面为空或受系统保护，未发送"}
            val buf=ByteArrayOutputStream()
            check(scaled.compress(Bitmap.CompressFormat.JPEG,88,buf)){"截图编码失败"}
            PromptImage(Base64.encodeToString(buf.toByteArray(),Base64.NO_WRAP),"image/jpeg")
        }finally{if(scaled!==src)scaled.recycle()}
    }
}
