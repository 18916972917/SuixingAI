package com.self.zai
import com.self.zai.phone.tools.*
import com.self.zai.phone.SafetyGuard
import com.self.zai.model.AppSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class DraftIntegrationTest {
 @Test fun secondaryDisplayIsolation() {
   val policy = com.self.zai.agent.VirtualScreenPolicy
   assertTrue(policy.requested("请用副屏打开计算器"))
   assertTrue(policy.requested("Virtual screen test"))
   assertFalse(policy.requested("主屏打开计算器"))
   assertTrue(policy.accepts(true, "mcp__virtualscreen__ocr"))
   assertFalse(policy.accepts(false,"mcp__virtualscreen__click"))
   for (name in listOf("open_app","read_screen","press_key","wechat_draft","phone_delete_file","mcp__virtualscreen__click_2","mcp__other__click")) assertFalse(policy.accepts(true,name))
   assertFalse(policy.validArgs("press_key",JSONObject().put("key","power")))
   assertFalse(policy.validArgs("click",JSONObject().put("confirm_risk",true)))
   val one=com.self.zai.model.McpToolSummary("vd_info")
   val srv=com.self.zai.model.McpServerConfig("id","VirtualScreen",policy.URL,tools=List(10){one}+com.self.zai.model.McpToolSummary("ocr"))
   assertTrue(policy.ready(srv))
   assertFalse(policy.ready(srv.copy(enabled=false)))
   assertFalse(policy.ready(srv.copy(url="http://example.com")))
   assertEquals(2,com.self.zai.agent.AgentToolDispatcher.buildMcpBindings(listOf(srv)).size)
 }

 @Test fun storageRegistry(){
   val registry=PhoneToolRegistry.default()
   for(name in PhoneFiles.names){
     val tool=registry.get(name)!!
     assertFalse(tool.interactsWithScreen)
     assertTrue(name in com.self.zai.phone.PhoneController.PRIVATE_LOCKSCREEN_TOOLS)
     val props=tool.toSpecJson().getJSONObject("parameters").getJSONObject("properties")
     for(k in tool.requiredParams)assertTrue(props.has(k))
   }
   assertTrue(registry.get("phone_view_file")!!.requiresVision)
 }
 @Test fun storageActions()=runBlocking {
   val dir=java.nio.file.Files.createTempDirectory("zai-draft-files-").toFile()
   val fs=SharedFiles(dir)
   val yes:suspend(String,String)->Boolean={_,_->true}
   try {
     fs.mutate("create","学习.txt","初稿",null,null,yes)
     assertTrue(runCatching{fs.mutate("create","学习.txt","另一个",null,null,yes)}.isFailure)
     fs.mutate("append","学习.txt","一二三",null,null,yes)
     fs.mutate("replace","学习.txt","修改后","初稿",null,yes)
     assertEquals("修改后一二三",JSONObject(fs.read("学习.txt",0)).getString("text"))
     assertEquals(1,JSONObject(fs.find("","学习",true,"size",12)).getInt("matched"))
     assertTrue(runCatching{fs.mutate("delete","学习.txt",null,null,null){_,_->false}}.isFailure)
     assertTrue(fs.resolve("学习.txt").exists())
     fs.mutate("move","学习.txt",null,null,"新名字.txt",yes)
     assertFalse(fs.resolve("学习.txt").exists())
     fs.mutate("delete","新名字.txt",null,null,null,yes)
     assertFalse(fs.resolve("新名字.txt").exists())
   }finally{dir.deleteRecursively()}
 }
 @Test fun storageBoundaries()=runBlocking {
   val dir=java.nio.file.Files.createTempDirectory("zai-draft-guard-").toFile()
   val fs=SharedFiles(dir)
   val yes:suspend(String,String)->Boolean={_,_->true}
   try{
     for(path in listOf("../foo","/data/data/x","X/../../x","Android/data/secret","Android/obb/x","bad\nfile","x\u202Etxt","a\\b")){
       assertTrue(path,runCatching{fs.resolve(path)}.isFailure)
     }
     val f=fs.resolve("a.txt")
     f.writeText("abc abc")
     assertTrue(runCatching{fs.mutate("replace","a.txt","x","abc",null,yes)}.isFailure)
     assertTrue(runCatching{fs.mutate("delete","a.txt",null,null,null){_,_->f.writeText("new");true}}.isFailure)
     assertEquals("new",f.readText())
     fs.resolve("b.txt").writeText("keep")
     assertTrue(runCatching{fs.mutate("move","a.txt",null,null,"b.txt",yes)}.isFailure)
     assertEquals("keep",fs.resolve("b.txt").readText())
     fs.resolve("Folder").mkdir()
     assertTrue(runCatching{fs.mutate("delete","Folder",null,null,null,yes)}.isFailure)
     assertFalse(SafetyGuard(5L).confirmFile("test","timeout"))
   }finally{dir.deleteRecursively()}
 }

 @Test fun registry() {
   val all = PhoneToolRegistry.default()
   val tools = EmbeddedActions.tools()
   assertEquals(20,tools.size)
   assertEquals(20,tools.map{it.name}.toSet().size)
   for (tool in tools + WechatDraft) {
     assertNotNull(all.get(tool.name))
     assertTrue(tool.interactsWithScreen)
     val params=tool.toSpecJson().getJSONObject("parameters").getJSONObject("properties")
     for (k in tool.requiredParams) assertTrue(params.has(k))
   }
   assertEquals(listOf("destination","origin"),all.get("transit_between")!!.requiredParams)
 }
 @Test fun draftValidation() {
   assertFalse(DraftRules.valid("   "))
   assertFalse(DraftRules.valid("hi\n你好"))
   assertFalse(DraftRules.valid("a".repeat(501)))
   assertTrue(DraftRules.valid("明天一起看看？"))
   assertTrue(DraftRules.safeEditor(0x20001))
   for (type in listOf(0x81,0x91,0xe1,0x12)) assertFalse(DraftRules.safeEditor(type))
 }
 @Test fun limit() = runBlocking {
   val settings=AppSettings()
   assertEquals(100,settings.maxStepsPerRun)
   val guard=SafetyGuard()
   for (n in listOf(1,40,100,300,500)) {
     for (step in listOf(n, n+1)) {
       val v=guard.evaluate("id","read_screen",JSONObject(),"read",step,settings.copy(maxStepsPerRun=n),"com.tencent.mm","app",null)
       assertEquals(step>n,v?.block==true)
     }
   }
 }
}
