package com.self.zai.phone.tools

import com.self.zai.data.AttachmentTextCodec
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.ArrayDeque
import java.util.PriorityQueue
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/** Paths are resolved again after a confirmation, never accepted as shell commands. */
internal class SharedFiles(private val base: File) {
    private val root = base.canonicalFile
    private val invalid = Regex("""[\p{Cc}\p{Cf}\\]""")
    private fun ordinary(name:String) = name.isNotBlank() && name!="." && name!=".." &&
        !invalid.containsMatchIn(name)
    fun resolve(path:String):File {
        val input = path.trimEnd('/')
        val rel = when {
            input == root.path || input == "/sdcard" || input == "." || input.isEmpty() -> ""
            input.startsWith(root.path+"/") -> input.removePrefix(root.path+"/")
            input.startsWith("/sdcard/") -> input.removePrefix("/sdcard/")
            else -> input
        }
        if(rel.isEmpty()) return root
        val parts=rel.split('/')
        require(parts.all { ordinary(it) }) { "路径无效，不能跨目录边界或使用控制字符" }
        if(parts.first().equals("Android",true)) {
            require(parts.size<2 || parts[1].equals("media",true)) { "无法访问应用私有目录" }
        }
        var file=root
        for(part in parts){
            file=File(file,part)
            require(!Files.isSymbolicLink(file.toPath())) { "不处理符号链接" }
        }
        require(file.canonicalFile==file && file.path.startsWith(root.path+File.separator)) { "路径不在共享存储内" }
        return file
    }
    private fun rel(file:File)=file.relativeTo(root).invariantSeparatorsPath
    private fun editable(file:File) = file.extension.lowercase() in setOf(
        "txt","md","markdown","csv","tsv","json","xml","html","srt","vtt","yml","yaml","log","tex","rst","py","js","css","kt","java","cpp","c","h","ini","toml")
    private fun readUtf8(file:File):String {
        require(file.length()<=2_097_152) { "文本超过 2 MiB，请先缩小文件" }
        val bytes=file.inputStream().use { it.readNBytes(2_097_153) }
        require(bytes.size<=2_097_152 && !bytes.contains(0)) { "文件过大或不是普通文本" }
        return bytes.decodeToString(throwOnInvalidSequence=true)
    }
    fun read(path:String,offset:Int):String {
        val f=resolve(path)
        require(f.isFile && f.canRead()) { "找不到该文件或无法读取" }
        val type=AttachmentTextCodec.officeDocumentType(f.name,null)
        val text=if(type!=null){
            require(f.length()<=10_485_760) { "Office 文件超过 10 MiB" }
            val data=f.inputStream().use { it.readNBytes(10_485_761) }
            require(data.size<=10_485_760)
            // Bound decompression before handing the same bytes to the existing Office parser.
            ZipInputStream(data.inputStream()).use { zip ->
                var count=0
                var total=0L
                val buf=ByteArray(16384)
                while(zip.nextEntry!=null){
                    require(++count<=3000) { "压缩项过多" }
                    while(true){
                        val n=zip.read(buf)
                        if(n<0) break
                        total+=n
                        require(total<=24_000_000L) { "文档解压后过大" }
                    }
                }
            }
            AttachmentTextCodec.extractOfficeXmlText(data,type,250000).let {
                it.first + if(it.second) "\n[仅提取前 25 万字]" else ""
            }
        } else {
            require(editable(f)||AttachmentTextCodec.isSupportedTextFile(f.name,null)) { "图片、PDF 请用 phone_view_file。其他二进制文件不作为文本读取" }
            readUtf8(f)
        }
        require(offset in 0..text.length) { "起点超出正文范围" }
        val end=minOf(offset+6000,text.length)
        return JSONObject().put("path",rel(f)).put("text",text.substring(offset,end))
            .put("nextOffset",if(end<text.length)end else -1).toString()
    }

    private data class Hit(val file:File,val size:Long,val modified:Long)
    suspend fun find(path:String,query:String,recursive:Boolean,sort:String,limit:Int):String {
        val dir=resolve(path)
        require(dir.isDirectory && dir.canRead()) { "找不到目录或无法读取" }
        val cap=limit.coerceIn(1,40)
        val order=when(sort){
            "size" -> compareByDescending<Hit>{ it.size }
            "name" -> compareBy<Hit>{ it.file.name.lowercase() }
            else -> compareByDescending<Hit>{ it.modified }
        }.thenBy { it.file.path }
        val hits=PriorityQueue<Hit>(cap+1,order.reversed())
        val queue=ArrayDeque<File>()
        queue.add(dir)
        val start=System.nanoTime()
        var visited=0
        var matched=0
        var skipped=0
        var partial=false
        outer@while(queue.isNotEmpty()){
            currentCoroutineContext().ensureActive()
            val parent=queue.removeFirst()
            if(System.nanoTime()-start>7_000_000_000L){partial=true;break}
            val entries=parent.listFiles()
            if(entries==null){skipped++;continue}
            for(f in entries){
                if(++visited>60000 || System.nanoTime()-start>7_000_000_000L){partial=true;break@outer}
                if(visited%64==0) currentCoroutineContext().ensureActive()
                if(!ordinary(f.name)||f.name.startsWith(".")||
                   (parent.parentFile==root&&parent.name.equals("Android",true)&&!f.name.equals("media",true)))continue
                val attr=runCatching { Files.readAttributes(f.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS) }.getOrNull()
                if(attr==null){skipped++;continue}
                if(attr.isDirectory && recursive)queue.add(f)
                if(!attr.isRegularFile && !(attr.isDirectory&&!recursive))continue
                if(!f.name.contains(query,ignoreCase=true))continue
                matched++
                hits.add(Hit(f,if(attr.isDirectory)-1 else attr.size(),attr.lastModifiedTime().toMillis()))
                if(hits.size>cap)hits.remove()
            }
        }
        val list=JSONArray()
        for(h in hits.sortedWith(order))list.put(JSONObject().put("path",rel(h.file)).put("directory",h.size<0)
            .put("bytes",h.size.coerceAtLeast(0)).put("modifiedMs",h.modified))
        return JSONObject().put("items",list).put("matched",matched).put("partial",partial||skipped>0)
            .put("skipped",skipped).put("hiddenExcluded",true).toString()
    }

    private data class Stamp(val size:Long,val modified:Long,val key:String)
    private fun stamp(file:File):Stamp {
        val a=Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS)
        require(a.isRegularFile) { "仅操作单个普通文件，不能删除或改动目录" }
        return Stamp(a.size(),a.lastModifiedTime().toMillis(),a.fileKey()?.toString() ?: a.creationTime().toString())
    }
    private fun preview(value:String)=JSONObject.quote(value.take(150)) + if(value.length>150)"… 共"+value.length+"字" else ""
    suspend fun mutate(action:String,path:String,text:String?,old:String?,destination:String?,
                       confirm:suspend(String,String)->Boolean):String {
        require(path.isNotBlank() && !path.endsWith('/')) { "需要指定一个完整文件名" }
        val file=resolve(path)
        require(file!=root && file.parentFile?.isDirectory==true) { "上级目录不存在" }
        val create=action=="create"
        val initial=if(create)null else stamp(file)
        if(create)require(!file.exists()) { "文件已存在，不能覆盖" }
        val target=if(action=="move")resolve(requireNotNull(destination)) else null
        if(target!=null)require(!target.exists() && target.parentFile?.isDirectory==true && target.extension.equals(file.extension,true)) { "请使用不存在的目标文件，保留原扩展名，确认目标目录存在" }
        var before:String?=null
        var after:String?=null
        val detail=StringBuilder(rel(file))
        if(initial!=null)detail.append("\n原大小 ").append(initial.size).append(" 字节")
        val title=when(action){
            "delete" -> "永久删除此文件？无法撤销"
            "move" -> { detail.append("\n移至 ").append(rel(requireNotNull(target))); "移动或重命名文件？" }
            "create","append","replace" -> {
                require(editable(file)) { "仅支持修改 UTF-8 文本。照片、PDF 和 Office 文件可改名、移动、删除" }
                require(text!=null && text.length<=60000 && !text.contains('\u0000')) { "需提供不超过 6 万字的文本" }
                before=if(create)"" else readUtf8(file)
                val original=before
                after=if(action=="replace"){
                    require(!old.isNullOrEmpty() && original.indexOf(old)>=0 && original.indexOf(old)==original.lastIndexOf(old)) { "原文必须恰好出现一次" }
                    detail.append("\n替换原文 ").append(preview(old))
                    original.replaceFirst(old,text)
                } else original+text
                require(after!=original && after.toByteArray().size<=2_097_152) { "未产生修改或结果过大" }
                detail.append("\n写入 ").append(preview(text))
                when(action){ "create"->"新建文本文件？";"append"->"追加到文件末尾？";else->"替换这段文字？" }
            }
            else -> error("未知文件操作")
        }
        check(confirm(title,detail.toString())) { "用户未确认或已超时，未执行。请停止，不要重试或用界面绕过。" }
        currentCoroutineContext().ensureActive()
        check(resolve(path)==file && (if(create)!file.exists() else stamp(file)==initial)) { "文件已变动，已停止" }
        when(action){
            "delete" -> Files.delete(file.toPath())
            "move" -> {
                check(resolve(requireNotNull(destination))==target)
                Files.move(file.toPath(),requireNotNull(target).toPath())
            }
            "create" -> Files.write(file.toPath(),requireNotNull(after).toByteArray(),CREATE_NEW)
            else -> {
                val tmp=File.createTempFile(".zai-edit-", ".tmp",file.parentFile)
                try {
                    tmp.writeText(requireNotNull(after))
                    check(stamp(file)==initial && readUtf8(file)==before) { "原文已变动，停止修改" }
                    Files.move(tmp.toPath(),file.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
                } finally { tmp.delete() }
            }
        }
        return "已完成 "+action+" "+rel(target?:file)
    }
}
