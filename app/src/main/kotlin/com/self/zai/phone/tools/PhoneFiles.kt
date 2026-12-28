package com.self.zai.phone.tools

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.self.zai.data.AttachmentManager
import com.self.zai.pi.ToolExecutionResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object PhoneFiles {
    private val writes=Mutex()
    val names=setOf("phone_find_files","phone_read_file","phone_view_file","phone_edit_file","phone_delete_file")
    fun available() = android.os.Build.VERSION.SDK_INT>=30 && Environment.isExternalStorageManager()
    private fun ensure(context:Context) {
        check(available()) { "请在 随行 AI 设置 → MCP 工具 → 手机文件 中开启所有文件访问权限" }
        check(context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked==false) { "请先解锁手机" }
    }
    @Suppress("DEPRECATION")
    private fun store()=SharedFiles(Environment.getExternalStorageDirectory())

    fun tools(context:Context?):List<PhoneTool> = names.map { op ->
        object:PhoneTool {
            override val name=op
            override val interactsWithScreen=false
            override val requiresVision=op=="phone_view_file"
            override val label=when(op){
                "phone_find_files" -> "查找手机文件"
                "phone_read_file" -> "读取手机文档"
                "phone_view_file" -> "查看图片或 PDF"
                "phone_edit_file" -> "修改手机文件"
                else -> "删除手机文件"
            }
            override val description=when(op){
                "phone_find_files" -> "按文件名片段查找手机共享文件，默认在整个内部共享存储递归搜索、按最近修改排序。列目录请用 recursive=false。partial 为 true 时请缩小范围，不能声称已查全。"
                "phone_read_file" -> "按路径提取 UTF-8 文本及 docx、xlsx、pptx 正文，每次最多 6000 字。nextOffset 为 -1 表示结束。"
                "phone_view_file" -> "按用户指定的路径查看一张图片或一页 PDF。只用于用户要求查看的文件。"
                "phone_edit_file" -> "仅按用户明确要求修改单个文件，逐次确认。action 可用 create 新建 UTF-8 文本、append 追加、replace 精确替换唯一原文、move 移动或重命名普通文件。不能覆盖目标文件。"
                else -> "仅在用户明确要求删除指定文件时使用。永久删除单个普通文件，手机需确认，不执行目录或批量删除。"
            }
            override val requiredParams=when(op){
                "phone_find_files" -> emptyList()
                "phone_edit_file" -> listOf("path","action")
                else -> listOf("path")
            }
            override fun parametersSchema():JSONObject {
                val out=JSONObject()
                fun add(key:String,desc:String,type:String="string"){
                    out.put(key,JSONObject().put("type",type).put("description",desc))
                }
                add("path",if(op=="phone_find_files")"可选目录，如 Download、Documents、DCIM/Camera，默认根目录" else "从查找结果取准确相对路径，含文件名。不允许通配符或目录穿越")
                when(op){
                    "phone_find_files" -> {
                        add("query","文件名包含的文字，支持扩展名，如 .pdf。留空表示不限")
                        add("recursive","默认 true，false 时只列该层并包含子目录","boolean")
                        add("sort","recent 最近，size 最大，name 名称")
                        add("limit","1 到 40，默认 12","integer")
                    }
                    "phone_read_file" -> add("offset","从第几个字符开始，默认 0","integer")
                    "phone_view_file" -> add("page","PDF 页码，从 1 开始","integer")
                    "phone_edit_file" -> {
                        add("action","create、append、replace 或 move")
                        add("text","新建内容、追加内容或替换后的新片段")
                        add("old","replace 的原文片段，须唯一匹配")
                        add("destination","move 的目标完整路径，包含文件名并保留后缀")
                    }
                }
                return out
            }
            override suspend fun execute(ctx:PhoneToolContext,args:JSONObject)=withContext(Dispatchers.IO){
                try {
                    val app=checkNotNull(context)
                    ensure(app)
                    val fs=store()
                    val path=args.optString("path","")
                    val result=when(op){
                        "phone_find_files" -> ToolExecutionResult(fs.find(path,args.optString("query",""),args.optBoolean("recursive",true),args.optString("sort","recent"),args.optInt("limit",12)))
                        "phone_read_file" -> ToolExecutionResult(fs.read(path,args.optInt("offset",0)))
                        "phone_view_file" -> view(app,fs.resolve(path),args.optInt("page",1))
                        else -> writes.withLock {
                            val action=if(op=="phone_delete_file") "delete" else args.getString("action").also {
                                require(it in setOf("create","replace","append","move")) { "不支持此操作" }
                            }
                            fun field(key:String)=args.opt(key) as? String
                            ToolExecutionResult(fs.mutate(action,path,field("text"),field("old"),field("destination")) { title,info ->
                                ensure(app)
                                val accepted=ctx.confirmFileAction(title,info)
                                ensure(app)
                                accepted
                            })
                        }
                    }
                    result
                }catch(e:CancellationException){ throw e }
                catch(e:Exception){ ToolExecutionResult("文件操作未完成，"+(e.message?:e.javaClass.simpleName).take(280),isError=true) }
            }
        }
    }

    private suspend fun view(context:Context,file:File,page:Int):ToolExecutionResult {
        require(file.isFile && file.canRead() && file.length()<=40_000_000L) { "文件无法读取或超过 40 MB" }
        if(file.extension.equals("pdf",true)) {
            ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    require(page in 1..pdf.pageCount) { "请指定 1 到 "+pdf.pageCount+" 之间的页码" }
                    pdf.openPage(page-1).use { item ->
                        val scale=1440f/maxOf(item.width,item.height,1)
                        val bmp=Bitmap.createBitmap((item.width*scale).toInt().coerceIn(1,1440),(item.height*scale).toInt().coerceIn(1,1440),Bitmap.Config.ARGB_8888)
                        try{
                            Canvas(bmp).drawColor(Color.WHITE)
                            item.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val buf=ByteArrayOutputStream()
                            check(bmp.compress(Bitmap.CompressFormat.JPEG,86,buf))
                            return ToolExecutionResult("PDF 第 "+page+" 页，共 "+pdf.pageCount+" 页",imageBase64=Base64.encodeToString(buf.toByteArray(),Base64.NO_WRAP))
                        }finally{bmp.recycle()}
                    }
                }
            }
        }
        require(AttachmentManager.isImageFile(file.name,null)) { "仅支持图片或 PDF" }
        val img=AttachmentManager.importUri(context,Uri.fromFile(file),forcedName=file.name,forcedMime="image/*").getOrThrow()
        try {
            return ToolExecutionResult("图片已读取",imageBase64=img.promptImages.first().dataBase64)
        } finally { AttachmentManager.deleteAttachmentFiles(context,listOf(img.attachment)) }
    }

    // Only used by the local settings button. No paths or content are supplied by the model.
    suspend fun selfCheck(context:Context):String=withContext(Dispatchers.IO){
        try{
            ensure(context)
            val fs=store()
            val id="ZaiSample-"+UUID.randomUUID()
            val path="Download/"+id+".txt"
            val other="Download/"+id+"-2.txt"
            val a=fs.resolve(path)
            val b=fs.resolve(other)
            check(!a.exists()&&!b.exists())
            val seed=UUID.randomUUID().toString()
            val done=seed+" 完成"
            val allow:suspend(String,String)->Boolean={_,_->true}
            fs.mutate("create",path,seed,null,null,allow)
            try {
                check(JSONObject(fs.find("Download",id,false,"recent",2)).getInt("matched")==1)
                check(JSONObject(fs.read(path,0)).getString("text")==seed)
                check(runCatching { fs.mutate("delete",path,null,null,null){_,_->false} }.isFailure && a.exists())
                fs.mutate("replace",path,done,seed,null,allow)
                check(a.readText()==done)
                fs.mutate("move",path,null,null,other,allow)
                check(b.readText()==done && !a.exists())
                fs.mutate("delete",other,null,null,null,allow)
                check(!b.exists())
                "自检通过 · 新建、查找、读取、拒绝删除、修改、改名、删除，样本已清理"
            } finally {
                for(f in listOf(a,b)) if(f.isFile&&f.length()<256&&f.readText() in listOf(seed,done))f.delete()
            }
        }catch(e:Exception){ "自检未通过 · "+(e.message?:e.javaClass.simpleName).take(140) }
    }
}
