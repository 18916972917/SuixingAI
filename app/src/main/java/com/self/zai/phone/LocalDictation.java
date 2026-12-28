package com.self.zai.phone;
import android.accessibilityservice.*;
import android.view.accessibility.*;
import android.app.*;
import android.content.*;
import android.media.AudioManager;
import android.os.*;
import android.net.Uri;
import android.view.*;
import android.graphics.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;


/** Only our resumed Activity can start a dictation. Never sends by tapping a button. */
public final class LocalDictation extends ContextWrapper {
 private final AccessibilityService service;
 private final java.util.function.Consumer<String> callback;
 private final Handler ui=new Handler(Looper.getMainLooper());
 private final String ZAI;
 private final java.util.function.Supplier<String> focusedText;
 private static final String KEYBOARD="com.vivo.ai.ime.nex";
 // The current vivo keyboard toolbar is nested 20 levels below the IME window.
 private static final int MAX_NODE_DEPTH=48;
 private int launchId;
 public static volatile String phase="idle";
 private final Activity owner;
 private final boolean mainChat;
 private boolean focusRequested=false;
 private int dispatched=0;
 private long lastDispatch;
 public static boolean supports(Context c) {
    if (!OemSupport.isVivoFamily()) return false;
    return "com.vivo.ai.ime.nex/com.vivo.ai.ime.main.IMEService".equals(android.provider.Settings.Secure.getString(c.getContentResolver(),"default_input_method"));
 }
 private boolean closed;
 public LocalDictation(AccessibilityService active, Activity activity, boolean main, java.util.function.Consumer<String> onReady){
   this(active,activity,main,()->null,onReady);
 }
 public LocalDictation(AccessibilityService active, Activity activity, boolean main, java.util.function.Supplier<String> editor, java.util.function.Consumer<String> onReady){
   super(active); focusedText=editor; owner=activity;mainChat=main;service=active;ZAI=active.getPackageName();callback=onReady;
 }
 private boolean locked(){return getSystemService(KeyguardManager.class).isDeviceLocked()||!getSystemService(PowerManager.class).isInteractive();}
 private boolean valid(){return !closed && !owner.isFinishing() && !owner.isDestroyed() && !locked();}
 public void stop(){closed=true;++launchId;ui.removeCallbacksAndMessages(null);}
 private AccessibilityNodeInfo root(String pkg){
   AccessibilityNodeInfo r=service.getRootInActiveWindow();
   return valid() && r!=null && pkg.equals(String.valueOf(r.getPackageName()))?r:null;
 }
 private void micStatus(String status){phase=status;}
 boolean hasZaiMarker(AccessibilityNodeInfo n,int depth){
   if(n==null||depth>MAX_NODE_DEPTH)return false;
   if((mainChat?"添加图片或文件":"在 随行 AI 中打开").equals(String.valueOf(n.getContentDescription())))return true;
   for(int i=0;i<n.getChildCount();i++)if(hasZaiMarker(n.getChild(i),depth+1))return true;
   return false;
 }
 boolean dictating=false;
 static final int LISTEN=1, NORMAL=2, FINISH=4;
 int imeFlags(AccessibilityNodeInfo n,int level){
   if(n==null||level>MAX_NODE_DEPTH)return 0;
   String d=String.valueOf(n.getContentDescription());
   String v=n.getText()==null?"":n.getText().toString();
   String id=String.valueOf(n.getViewIdResourceName());
   int flags=0;
   if(n.isVisibleToUser()) {
   if("说完了".equals(v)||"说完了".equals(d)||"完成说话".equals(v)||"结束说话".equals(d))flags|=LISTEN|FINISH;
   if(v.contains("我在听")||d.contains("我在听")||v.equals("在线语音")||v.equals("普通话")||v.equals("语音输入")||id.matches(".*:id/.*(voice_panel|voice_wave|voice_input_view|voice_finish).*"))flags|=LISTEN;
   if(d.matches("语音输入|语音|麦克风|语音识别|开始语音输入")||id.matches(".*:id/(iv_voice|voice_input|voice_btn|btn_voice|toolbar_voice|tool_voice|iv_mic)"))flags|=NORMAL;
   }
   for(int i=0;i<n.getChildCount();i++)flags|=imeFlags(n.getChild(i),level+1);
   return flags;
 }
 int keyboardMode(){
   for(AccessibilityWindowInfo w:service.getWindows())if(w.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD){
     AccessibilityNodeInfo k=w.getRoot();
     if(k!=null&&KEYBOARD.contentEquals(k.getPackageName()))return imeFlags(k,0);
   }
   return -1;
 }
 void autoStart(int token,int wid){
   
   dictating=true;ui.postDelayed(new Dictation(token,wid),280);
 }
 final class Dictation implements Runnable{
   final int token,wid;final long start=SystemClock.elapsedRealtime();
   static final long STABLE_MS=1000L;
   long changed=start,left=0;
   boolean seen=false,voiceText=false;
   String previous="";
   Dictation(int t,int w){token=t;wid=w;}
   void end(String status){previous="";dictating=false;phase=status;}
   public void run(){
     if(token!=launchId||!valid())return;
     try{
       long now=SystemClock.elapsedRealtime();
       if(locked()||now-start>75000){end("cancelled");return;}
       AccessibilityNodeInfo r=root(ZAI);
       if(r==null||r.getWindowId()!=wid||!hasZaiMarker(r,0)||!owner.hasWindowFocus()){end("window-left");return;}
       // Compose owns this text. The accessibility cache may keep the initial empty editor.
       String live=focusedText.get();
       if(live==null){end("focus-left");return;}
       String content=live.trim();
       int mode=keyboardMode();
       boolean listening=mode>0&&(mode&LISTEN)!=0;
       if(listening){seen=true;left=0;}
       else if(seen&&left==0)left=now;
       if(!previous.equals(content)){
         if(content.isEmpty()||left!=0&&now-left>500){end("edited");return;}
         changed=now;previous=content;
       }
       if(seen&&!content.isEmpty()&&(listening||now-left<450))voiceText=true;
       phase="mic-"+mode+(seen?"-heard":"-wait")+(voiceText?"-text":"-empty");
       if(!seen&&now-start>4800||!voiceText&&now-start>12500||seen&&left!=0&&now-left>1400){end("no-dictation");return;}
       if(mode<0&&seen){end("ime-left");return;}
       boolean stable=voiceText&&!content.isEmpty()&&now-changed>=STABLE_MS;
       boolean done=left!=0&&mode==NORMAL&&now-left>500;
       if(stable&&(listening||done)){
         if(content.matches("(?i)[，。！？\\s]*(取消|算了|取消发送|不发了|停止听写|cancel)[，。！？\\s.!?]*")){end("cancel-word");return;}
         String latest=focusedText.get();
         if(!valid()||!owner.hasWindowFocus()||latest==null||!content.equals(latest.trim())){end("focus-left");return;}
         end("assistant-only stableMs="+(SystemClock.elapsedRealtime()-changed));callback.accept(content);return;
       }
       // Align the final check to the deadline without polling faster during speech.
       long remaining=STABLE_MS-(SystemClock.elapsedRealtime()-changed);
       ui.postDelayed(this,voiceText&&!stable?Math.max(10L,Math.min(215L,remaining)):215L);
     }catch(RuntimeException e){end("ime-ended");}
   }
 }
 public void afterLaunch(){
   dictating=false;
   phase="starting";
   if(locked()||!valid())return;
   final int token=++launchId;
   ui.postDelayed(()->tryMic(token,0,-1),90);
   
 }
 AccessibilityNodeInfo blankInput(AccessibilityNodeInfo r,int depth){
   if(r==null||depth>MAX_NODE_DEPTH)return null;
   if(r.isEditable()&&r.isEnabled()&&!r.isPassword()&&r.isVisibleToUser()&&
       (r.getText()==null||r.getText().length()==0)&&"android.widget.EditText".contentEquals(r.getClassName()))return r;
   for(int i=0;i<r.getChildCount();i++){
     AccessibilityNodeInfo a=blankInput(r.getChild(i),depth+1);if(a!=null)return a;
   }
   return null;
 }
 AccessibilityNodeInfo micButton(AccessibilityNodeInfo n,int depth){
   if(n==null||depth>MAX_NODE_DEPTH)return null;
   String label=String.valueOf(n.getContentDescription());
   String id=String.valueOf(n.getViewIdResourceName());
   if(KEYBOARD.equals(String.valueOf(n.getPackageName()))&&n.isVisibleToUser()&&n.isEnabled()&&
     (label.matches("语音输入|语音|麦克风|语音识别|开始语音输入")||id.matches(".*:id/(iv_voice|voice_input|voice_btn|btn_voice|toolbar_voice|tool_voice|iv_mic)")))return n;
   for(int i=0;i<n.getChildCount();i++){
     AccessibilityNodeInfo a=micButton(n.getChild(i),depth+1);if(a!=null)return a;
   }
   return null;
 }

 private void again(int token,int step,int wid,String state) {
   phase=state;
   if(step>=33) {
      android.widget.Toast.makeText(owner,"未能启动听写，请点输入法工具栏的麦克风。",android.widget.Toast.LENGTH_SHORT).show();
      return;
   }
   ui.postDelayed(()->tryMic(token,step+1,wid),135);
 }
 private void tryMic(int token,int step,int wid) {
   if (token!=launchId || !valid() || !supports(this)) return;
   try {
     if(!owner.hasWindowFocus()){again(token,step,wid,"wait-focus");return;}
     AccessibilityNodeInfo r=root(ZAI);
     if(r==null || !hasZaiMarker(r,0)){again(token,step,wid,"wait-self");return;}
     final int winId=r.getWindowId();
     if(wid>=0&&winId!=wid){phase="window-changed";return;}
     AccessibilityNodeInfo e=blankInput(r,0);
     if(e==null){again(token,step,winId,"wait-blank");return;}
     if(!e.isFocused()) {
       if(!focusRequested || step==6 || step==14) {
          focusRequested=true;
          e.performAction(AccessibilityNodeInfo.ACTION_CLICK);
       }
       again(token,step,winId,"focus-editor");return;
     }
     Rect input=new Rect();e.getBoundsInScreen(input);
     Rect area=new Rect();AccessibilityNodeInfo keys=null;
     for(AccessibilityWindowInfo w:service.getWindows()) {
       if(w.getType()!=AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
       AccessibilityNodeInfo k=w.getRoot();
       if(k!=null&&KEYBOARD.equals(String.valueOf(k.getPackageName()))){
         keys=k;w.getBoundsInScreen(area);break;
       }
     }
     if(keys==null){
       if(step==3||step==9||step==17){
           View v=owner.getWindow().getDecorView();
           if(Build.VERSION.SDK_INT>=30 && v.getWindowInsetsController()!=null)
               v.getWindowInsetsController().show(WindowInsets.Type.ime());
           else e.performAction(AccessibilityNodeInfo.ACTION_CLICK);
       }
       again(token,step,winId,"wait-ime");return;
     }
     int mode=imeFlags(keys,0);
     if((mode&FINISH)!=0||((mode&LISTEN)!=0&&(mode&NORMAL)==0)){
         phase="ime-listening";
         if(!mainChat)autoStart(token,winId);
         return;
     }
     AccessibilityNodeInfo btn=micButton(keys,0);
     if(btn==null){again(token,step,winId,"wait-button");return;}
     Rect target=new Rect();btn.getBoundsInScreen(target);
     int x=target.centerX(), y=target.centerY();
     float dp=getResources().getDisplayMetrics().density;
     if(target.isEmpty()||!area.contains(x,y)||y<=input.bottom||y>input.bottom+145*dp||
        Math.abs(x-area.centerX())>area.width()*0.35f){
       again(token,step,winId,"wait-layout");return;
     }
     long now=SystemClock.elapsedRealtime();
     if(dispatched>0 && (now-lastDispatch<1150 || dispatched>=2)){
        again(token,step,winId,"confirm-mic");return;
     }
     if(!owner.hasWindowFocus()||!e.refresh()||!e.isFocused()||!e.isVisibleToUser()||
        e.isPassword()||e.getWindowId()!=winId||(e.getText()!=null&&e.getText().length()>0)||!btn.refresh()){
        again(token,step,winId,"recheck");return;
     }
     Rect fresh=new Rect();btn.getBoundsInScreen(fresh);
     if(!fresh.equals(target)||!KEYBOARD.equals(String.valueOf(btn.getPackageName()))||
        !btn.isVisibleToUser()||!btn.isEnabled()){again(token,step,winId,"settle");return;}
     if(dispatched==0 && step<3){again(token,step,winId,"settle-insets");return;}
     Path p=new Path();p.moveTo(x,y);
     boolean ok=dispatched==0&&service.dispatchGesture(new GestureDescription.Builder()
         .addStroke(new GestureDescription.StrokeDescription(p,0,85)).build(),null,null);
     if(!ok)ok=btn.performAction(AccessibilityNodeInfo.ACTION_CLICK);
     if(ok){dispatched++;lastDispatch=now;}
     again(token,step,winId,ok?"mic-pressed":"mic-click-failed");
   } catch(RuntimeException e){again(token,step,wid,"retry-"+e.getClass().getSimpleName());}
 }
}
