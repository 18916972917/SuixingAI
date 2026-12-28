package com.self.zai.phone.tools

import com.self.zai.phone.ZaiAccessibilityService
import com.self.zai.pi.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

object EmbeddedActions {
    val titles = linkedMapOf(
        "transit" to "公交地铁", "cycle" to "骑行", "taxi_preview" to "打车预览",
        "navigate_music" to "导航并续播", "music" to "音乐控制",
        "jd_food" to "京东外卖", "jd_instant" to "京东秒送", "jd_home" to "京东",
        "study" to "学习通", "study_courses" to "课程和作业", "wechat" to "微信", "qq" to "QQ",
        "note_create" to "新建原子笔记", "pdd_search" to "拼多多搜索", "pdd_home" to "拼多多",
        "taobao_home" to "淘宝", "rail_open" to "铁路 12306", "music_search" to "网易云搜索",
        "transit_between" to "两地公交", "calculator" to "计算器"
    )
    fun tools(): List<PhoneTool> {
        val specs = LocalActions.catalog()
        return List(specs.length()) { index ->
            val spec = specs.getJSONObject(index)
            val schema = spec.getJSONObject("inputSchema")
            val keys = schema.getJSONArray("required")
            object : PhoneTool {
                override val name = spec.getString("name")
                override val label = titles.getValue(name)
                override val description = spec.getString("description")
                override val requiredParams = List(keys.length()) { keys.getString(it) }
                override fun parametersSchema() = schema.getJSONObject("properties")
                override suspend fun execute(ctx: PhoneToolContext, args: JSONObject): ToolExecutionResult {
                    ctx.channel.ensureReady()
                    val result = call(name, args)
                    if (result.isError || name !in setOf("wechat","rail_open","study_courses","jd_food","jd_instant"))
                        return result
                    ctx.channel.waitForUiStable(minWaitMs=330L, maxWaitMs=1100L)
                    return ctx.observeScreen(prefix = result.text)
                }
            }
        }
    }
    suspend fun call(name: String, args: JSONObject): ToolExecutionResult {
        val svc = ZaiAccessibilityService.instance
            ?: return ToolExecutionResult("请启用 随行 AI的手机操控服务", isError=true)
        val out = runInterruptible(Dispatchers.IO) { svc.localActions.call(name,args) }
        return ToolExecutionResult(out.getJSONArray("content").getJSONObject(0).getString("text"), isError=out.optBoolean("isError"))
    }
}
