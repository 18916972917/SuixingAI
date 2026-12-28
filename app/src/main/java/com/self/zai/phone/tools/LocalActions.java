package com.self.zai.phone.tools;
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

/** In-process actions. No listening port, credentials or service of its own. */
public final class LocalActions extends ContextWrapper {
 private final AccessibilityService service;
 public LocalActions(AccessibilityService active) { super(active); service = active; }
 @Override public void startActivity(Intent intent) {
    com.self.zai.phone.VivoAppJump.launch(service, intent);
 }
 private final AtomicBoolean working=new AtomicBoolean();
 private String last;
  static final String MAP="com.baidu.BaiduMap",JD="com.jingdong.app.mall",CX="com.chaoxing.mobile",MUSIC="com.netease.cloudmusic";
 private static JSONObject tool(String name,String desc,String prop,String label,String... choices)throws Exception{
   JSONObject schema=new JSONObject().put("type","object").put("additionalProperties",false);
   JSONObject props=new JSONObject();JSONArray req=new JSONArray();
   if(prop!=null){JSONObject field=new JSONObject().put("type","string").put("description",label);if(choices.length>0)field.put("enum",new JSONArray(Arrays.asList(choices)));
     props.put(prop,field);if(!"course".equals(prop))req.put(prop);
   }
   return new JSONObject().put("name",name).put("description",desc).put("inputSchema",schema.put("properties",props).put("required",req));
 }
 public JSONArray tools()throws Exception{return catalog();}
 public static JSONArray catalog()throws Exception{
  JSONArray a=new JSONArray();
  a.put(tool("transit","默认出行工具。用户提到去某地、导航、看路线、公交、地铁或换乘时优先调用百度地图公共交通，不驾车。","destination","实际目的地，保留城市与入口。"));
  a.put(tool("cycle","百度地图自行车骑行路线规划。","destination","实际目的地"));
  a.put(tool("taxi_preview","打车或叫车需求，打开百度地图打车页面供用户查看预估价，不下单不代叫。","destination","实际目的地"));
  JSONObject both=tool("navigate_music","出行同时继续播放音乐，一次完成。默认公共交通。","destination","实际目的地");
  both.getJSONObject("inputSchema").getJSONObject("properties").put("mode",new JSONObject().put("type","string").put("enum",new JSONArray(Arrays.asList("transit","riding","taxi"))).put("description","默认 transit 公交地铁，riding 骑行，taxi 打车预览。"));
  a.put(both);
  a.put(tool("music","网易云音乐入口及当前媒体控制。打开、继续播放、暂停、下一首或上一首。","action","open打开网易云，其余作用于当前媒体","open","play","pause","next","previous"));
  a.put(tool("jd_food","京东点外卖、找吃的、餐饮外卖优先直接使用这个本机入口。仅打开外卖页面，不下单。",null,null));
  a.put(tool("jd_instant","打开京东秒送主页，适合即时零售、买日用品。",null,null));
  a.put(tool("jd_home","打开京东应用。",null,null));
  a.put(tool("study","打开学习通首页。",null,null));
  a.put(tool("study_courses","快速打开学习通课程列表。指定完整课程名时进入该课作业列表，不开始考试或提交。","course","可选，精确课程名，未指定请留空，不猜测。"));
  a.put(tool("wechat","直接打开微信，不读取消息、不发送。",null,null));
  a.put(tool("qq","直接打开手机 QQ，不读取消息、不发送。",null,null));
  a.put(tool("note_create","用于用户明确要求保存笔记或日程。直接向 vivo 原子笔记传递多行中文正文，第一行放简短标题。只新建一次，不查看旧笔记。若要上桌面，在该笔记更多中用生成挂件。","text","含换行的完整正文，1 至 4800 字。不传密钥或密码。"));
  a.put(tool("pdd_search","拼多多搜索商品。不购买不支付。","query","用户指定的商品关键词"));
  a.put(tool("pdd_home","启动或回到拼多多。",null,null));
  a.put(tool("taobao_home","打开淘宝。要找商品时从这个入口继续用手机工具点搜索框，输入用户指定关键词。遇验证停下。",null,null));
  a.put(tool("rail_open","打开铁路12306查票入口。继续用手机工具核对日期、起终点、二等座价格与余票，不能把起价当座席价。不预订。",null,null));
  a.put(tool("music_search","直达网易云音乐搜索框，按给定关键词搜索歌曲或歌手。不购买、不修改歌单。","query","歌名或歌手"));
  JSONObject route=tool("transit_between","在百度地图查询指定起点到终点的公共交通方案。不指定起点时用 transit。","destination","实际终点含城市和站名");
  route.getJSONObject("inputSchema").getJSONObject("properties").put("origin",new JSONObject().put("type","string").put("description","实际起点含城市和站名"));
  route.getJSONObject("inputSchema").getJSONArray("required").put("origin");a.put(route);
  a.put(tool("calculator","打开手机计算器。",null,null));return a;
 }
 static JSONObject reply(String s,boolean bad)throws Exception{return new JSONObject().put("isError",bad).put("content",new JSONArray().put(new JSONObject().put("type","text").put("text",s)));}
 boolean locked(){return getSystemService(KeyguardManager.class).isDeviceLocked()||!getSystemService(PowerManager.class).isInteractive();}
 String arg(JSONObject a,String k,boolean optional){
    String s=a.optString(k,"").trim();if(s.equals("null"))s="";if((!optional&&s.isEmpty())||s.length()>100||s.matches("(?s).*\\p{Cntrl}.*"))throw new IllegalArgumentException();return s;
 }
 public JSONObject call(String name,JSONObject args)throws Exception{
   if(locked())return reply("请先解锁手机。",true);
   if(!working.compareAndSet(false,true))return reply("上一项操作仍在进行，请稍候。",true);
   long start=SystemClock.elapsedRealtime();
   try{
     last="执行中  ·  "+name;String result;
     switch(name){
      case "transit": case "cycle": case "taxi_preview": case "navigate_music": result=nav(name.equals("cycle")?"riding":name.equals("taxi_preview")?"taxi":name.equals("navigate_music")?args.optString("mode","transit"):"transit",arg(args,"destination",false),name.equals("navigate_music"));break;
      case "music":result=music(arg(args,"action",false));break;
      case "jd_food": case "jd_instant":result=jd(name.equals("jd_food"));break;
      case "study_courses":result=course(arg(args,"course",true));break;
      case "jd_home":result=open(JD,"京东");break;
      case "study":result=open(CX,"学习通");break;
      case "wechat":result=open("com.tencent.mm","微信");break;
      case "qq":result=open("com.tencent.mobileqq","QQ");break;
      case "note_create":result=addNote(args);break;
      case "pdd_home":result=open(PDD,"拼多多");break;
      case "pdd_search":result=pddSearch(arg(args,"query",false));break;
      case "taobao_home":result=open("com.taobao.taobao","淘宝");break;
      case "rail_open":result=open("com.MobileTicket","铁路12306");break;
      case "music_search":result=songSearch(arg(args,"query",false));break;
      case "transit_between":result=between(arg(args,"origin",false),arg(args,"destination",false));break;
      case "calculator":result=open("com.android.bbkcalculator","计算器");break;
      default:throw new IllegalArgumentException();
     }
     last="最近调用  ·  "+name+"  "+(SystemClock.elapsedRealtime()-start)+" ms";
     return reply(result,result.startsWith("未能确认")||result.startsWith("未确认地图"));
   }catch(IllegalArgumentException e){last="请检查工具参数";return reply("缺少参数或参数无效，请确认后再试。",true);}
   catch(Exception e){last="操作未完成  ·  "+name;return reply("系统未允许操作或目标应用不可用，请检查前台及相关权限。",true);}
   finally{working.set(false);}
 }
 static final String NOTES="com.android.notes",PDD="com.xunmeng.pinduoduo";
 private int lastNoteCode;private long lastNoteTime;
 String addNote(JSONObject data)throws Exception{
   Object value=data.opt("text");
   if(!(value instanceof String))throw new IllegalArgumentException();
   String text=((String)value).trim().replace("\r\n","\n");
   if(text.length()==0||text.length()>4800||text.matches("(?s).*[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F].*"))throw new IllegalArgumentException();
   long now=SystemClock.elapsedRealtime();
   if(lastNoteTime!=0&&now-lastNoteTime<90000&&lastNoteCode==text.hashCode())return "相同内容刚已请求写入，不重复创建。请查看刚才的新笔记。";
   Intent i=new Intent(Intent.ACTION_SEND).setClassName(NOTES,NOTES+".EditWidget").setType("text/plain")
    .putExtra(Intent.EXTRA_TEXT,text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
   startActivity(i);lastNoteCode=text.hashCode();lastNoteTime=now;
   for(int j=0;j<16&&!locked();j++){
     Thread.sleep(235);AccessibilityNodeInfo r=root(NOTES);
     if(r==null)continue;
     AccessibilityNodeInfo done=match(r,"完成",null);
     if(done==null||!done.isClickable()||!done.isEnabled())continue;
     AccessibilityNodeInfo field=r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
     if(field==null||!field.isEditable()||field.isPassword()||!NOTES.contentEquals(field.getPackageName())||field.getWindowId()!=done.getWindowId())continue;
     Rect box=new Rect();done.getBoundsInScreen(box);
     if(box.centerX()<getResources().getDisplayMetrics().widthPixels*.65||box.centerY()>getResources().getDisplayMetrics().heightPixels*.26)continue;
     Thread.sleep(350);
     if(locked()||!done.refresh()||!done.isVisibleToUser()||!done.performAction(AccessibilityNodeInfo.ACTION_CLICK))break;
     Thread.sleep(550);
     AccessibilityNodeInfo end=root(NOTES);
     if(end!=null&&match(end,"更多",null)!=null&&match(end,"完成",null)==null)return "已新建原子笔记并点完成。用户若要求桌面挂件，仅在本次笔记用更多、生成挂件、添加，核验后报告。";
     break;
   }
   return "新笔记正文已传递，未能确认保存。请核对当前新笔记并点右上角完成，不要重复新建。若用户要桌面入口，再用更多、生成挂件。";
 }
 String pddSearch(String query){
   Uri u=new Uri.Builder().scheme("pinduoduo").authority("com.xunmeng.pinduoduo").appendPath("search_result.html").appendQueryParameter("search_key",query).build();
   startActivity(new Intent(Intent.ACTION_VIEW,u).setPackage(PDD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   return "已请求拼多多搜索。报价请核对实际规格，遇到登录或验证停下。";
 }
 String between(String from,String to){
   Uri u=new Uri.Builder().scheme("baidumap").authority("map").appendPath("direction").appendQueryParameter("origin",from).appendQueryParameter("destination",to).appendQueryParameter("mode","transit").appendQueryParameter("src",getPackageName()).build();
   startActivity(new Intent(Intent.ACTION_VIEW,u).setPackage(MAP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   return "已请求百度地图公交方案。若地名有多个候选请确认，时间请以地图实际显示为准。";
 }
 AccessibilityNodeInfo searchBox(AccessibilityNodeInfo n,int depth){
   if(n==null||depth>20)return null;
   if(n.isEditable()&&!n.isPassword()&&n.isVisibleToUser()&&n.isEnabled()&&MUSIC.contentEquals(n.getPackageName())){
      Rect b=new Rect();n.getBoundsInScreen(b);
      if(b.centerY()<getResources().getDisplayMetrics().heightPixels*.19)return n;
   }
   for(int k=0;k<n.getChildCount();k++){AccessibilityNodeInfo a=searchBox(n.getChild(k),depth+1);if(a!=null)return a;}
   return null;
 }
 String songSearch(String q)throws Exception{
   startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("orpheus://search")).setPackage(MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   for(int j=0;j<14&&!locked();j++){
     Thread.sleep(280);
     AccessibilityNodeInfo r=root(MUSIC),btn=match(r,"搜索",null);
     if(btn==null)continue;
     AccessibilityNodeInfo e=searchBox(r,0);if(e==null)continue;
     Rect b=new Rect();btn.getBoundsInScreen(b);
     if(b.centerX()<getResources().getDisplayMetrics().widthPixels*.67||b.centerY()>getResources().getDisplayMetrics().heightPixels*.19)continue;
     Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,q);
     if(!e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))break;
     Thread.sleep(440);
     if(locked()||!e.refresh()||!q.equals(String.valueOf(e.getText())))break;
     for(int i=0;i<3&&btn!=null;i++,btn=btn.getParent()){
       if(!MUSIC.contentEquals(btn.getPackageName())||btn.getWindowId()!=e.getWindowId()||!btn.isVisibleToUser())break;
       btn.getBoundsInScreen(b);if(b.width()>getResources().getDisplayMetrics().widthPixels*.36)break;
       if(btn.isClickable()&&btn.performAction(AccessibilityNodeInfo.ACTION_CLICK))return "已提交网易云音乐搜索。请从结果核对歌曲与歌手。";
     }
     break;
   }
   return "未能确认网易云音乐搜索是否提交，请在当前搜索框核对并继续。";
 }
 String open(String p,String label){
    Intent i=getPackageManager().getLaunchIntentForPackage(p);if(i==null)throw new IllegalStateException();
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    startActivity(i);return "已请求打开"+label+"，如系统出现跳转确认，请根据需要选择。";
 }
 String music(String action)throws Exception{
    if(action.equals("open"))return open(MUSIC,"网易云音乐");
    int code; switch(action){case "play":code=126;break;case "pause":code=127;break;case "next":code=87;break;case "previous":code=88;break;default:throw new IllegalArgumentException();}
    AudioManager m=getSystemService(AudioManager.class);
    if(!(code==126&&m.isMusicActive())){m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));}
    Thread.sleep(550);
    return "已向当前媒体会话发出 "+action+" 指令。"+(m.isMusicActive()?"系统检测到媒体正在播放。":"系统当前未检测到音乐播放。");
 }
 AccessibilityNodeInfo root(String pkg){
   if(locked())return null;AccessibilityNodeInfo r=service.getRootInActiveWindow();return r!=null&&pkg.contentEquals(r.getPackageName()==null?"":r.getPackageName())?r:null;
 }
 boolean has(AccessibilityNodeInfo r,String label){return match(r,label,null)!=null;}
 AccessibilityNodeInfo match(AccessibilityNodeInfo r,String label,String id){
   if(r==null||label.isEmpty())return null;
   List<AccessibilityNodeInfo> a=id==null?r.findAccessibilityNodeInfosByText(label):r.findAccessibilityNodeInfosByViewId(id);
   AccessibilityNodeInfo candidate=null;int count=0;
   for(AccessibilityNodeInfo n:a)if(n.isVisibleToUser()&&(label.equals(String.valueOf(n.getText()).trim())||label.equals(String.valueOf(n.getContentDescription()).trim()))){candidate=n;count++;if(id==null)return n;}
   return count==1?candidate:null;
 }
 boolean tap(AccessibilityNodeInfo n){
   if(n==null||locked())return false;
   CharSequence p=n.getPackageName();if(p==null||!(p.equals(MAP)||p.equals(CX)||p.equals(JD)))return false;
   for(int i=0;n!=null&&i<4;i++,n=n.getParent()){
    if(!p.equals(n.getPackageName())||!n.isVisibleToUser())return false;
    if(n.isClickable()&&n.isEnabled())return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
   }return false;
 }
 String nav(String mode,String dest,boolean resume)throws Exception{
    if(!Arrays.asList("transit","riding","taxi").contains(mode))throw new IllegalArgumentException();
    boolean taxi=mode.equals("taxi");
    String label=taxi?"打车":mode.equals("riding")?"骑行":"公共交通";
    Uri u=new Uri.Builder().scheme("baidumap").authority("map").appendPath("direction").appendQueryParameter("destination",dest).appendQueryParameter("mode",taxi?"driving":mode).appendQueryParameter("src",getPackageName()).build();
    startActivity(new Intent(Intent.ACTION_VIEW,u).setPackage(MAP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    String m=resume?music("play"):"";boolean picked=false,seen=false;
    String target=dest.equals("上海虹桥火车站")?"上海虹桥站":dest;
    Thread.sleep(900);
    for(int j=0;j<20;j++){Thread.sleep(370);AccessibilityNodeInfo r=root(MAP);if(r==null)continue;seen=true;
      String id=MAP+":id/route_search_list_";
      if(match(r,dest,id+"titlebar")!=null){
        if(!picked){AccessibilityNodeInfo n=match(r,target,id+"title_text");if(n!=null&&tap(n)){picked=true;continue;}}
        if(j>9)return "候选地点无法唯一确认，请用户选点。"+m;
        continue;
      }
      List<AccessibilityNodeInfo> end=r.findAccessibilityNodeInfosByViewId(MAP+":id/route_search_input_end_text");
      if(end.isEmpty()||end.get(0).getText()==null)continue;
      String actual=end.get(0).getText().toString().trim();
      if(!actual.equals(target)&&!actual.equals(dest)){if(j==6&&!locked())startActivity(new Intent(Intent.ACTION_VIEW,u.buildUpon().appendQueryParameter("src_scheme",getPackageName()).build()).setPackage(MAP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));continue;}
      if(taxi){
        AccessibilityNodeInfo tab=match(r,"打车",MAP+":id/route_tab_title");
        if(tab!=null&&tap(tab))return "已选择百度地图顶部打车标签，请自行核对预估价和上车点。未叫车。"+m;
      }else return "已打开到指定终点的"+label+"路线规划，具体方案见地图。"+m;
    }
    return (seen?"未能确认本次目的地，可能仍停留在旧路线。请明确提醒用户核对，不可宣称已成功。":"未确认地图已打开，请检查系统跳转提示。")+m;
 }
 String jd(boolean food)throws Exception{
   open(JD,"京东");String title=food?"外卖":"秒送";
   int clicks=0;long next=0;
   for(int i=0;i<22;i++){
     Thread.sleep(i==0?470:290);
     AccessibilityNodeInfo r=root(JD);if(r==null)continue;
     if(!food){
       if(tap(match(r,title,null)))return "已点击京东秒送入口。请用户自行选择，不要下单。";
       continue;
     }
     boolean main=has(r,"首页")&&has(r,"购物车");
     if(!main){
       if(has(r,"京东外卖")||has(r,"秒送外卖")||
         (!r.findAccessibilityNodeInfosByText("起送").isEmpty()&&
         (!r.findAccessibilityNodeInfosByText("餐").isEmpty()||!r.findAccessibilityNodeInfosByText("小吃").isEmpty()||!r.findAccessibilityNodeInfosByText("饭").isEmpty())))return "已检测到京东餐饮外卖页。不要下单。";
       continue;
     }
     if(clicks<2&&SystemClock.elapsedRealtime()>next&&tap(match(r,"外卖",null))){
       clicks++;next=SystemClock.elapsedRealtime()+1500;
     }
   }
   return "未能确认京东"+title+"页面，已停止。请核对页面，不要下单。";
 }
 String course(String course)throws Exception{
   open(CX,"学习通");boolean requested=false,selected=false;
   for(int i=0;i<26;i++){Thread.sleep(370);AccessibilityNodeInfo r=root(CX);if(r==null)continue;
    if(selected){if(tap(match(r,"作业/考试",null)))return "已请求查看该课作业列表，未进入考试或提交。";continue;}
    if((requested||!has(r,"首页"))&&has(r,"课程")){
      if(course.isEmpty())return "已进入学习通课程列表。";
      if(tap(match(r,course,null))){selected=true;continue;}
    }
    if(!requested&&has(r,"首页")&&has(r,"消息")){
      AccessibilityNodeInfo n=match(r,"我的课程",null);if(n==null)n=match(r,"课程",null);
      if(tap(n)){requested=true;Thread.sleep(500);}
    }
   }return "已请求打开学习通，无法确认目标课程页面。请核对课程名称和当前页面。";
 }
}