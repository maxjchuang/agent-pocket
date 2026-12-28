package io.github.maxjchuang.agentpocket

import org.json.JSONArray
import org.json.JSONObject

/* ---------- org.json 的小工具：服务器会往 JSON 里塞 null / 数字 / 字符串混用 ---------- */

fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")

fun JSONObject.strOrNull(key: String): String? = if (isNull(key)) null else optString(key, "").ifEmpty { null }

fun JSONObject.long(key: String, def: Long = 0L): Long {
    if (isNull(key)) return def
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: def
        else -> def
    }
}

fun JSONObject.longOrNull(key: String): Long? {
    if (isNull(key)) return null
    return when (val v = opt(key)) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        else -> null
    }
}

fun JSONObject.dbl(key: String, def: Double = 0.0): Double {
    if (isNull(key)) return def
    return when (val v = opt(key)) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull() ?: def
        else -> def
    }
}

fun JSONObject.objOrNull(key: String): JSONObject? = if (isNull(key)) null else optJSONObject(key)

fun JSONObject.arr(key: String): JSONArray = if (isNull(key)) JSONArray() else optJSONArray(key) ?: JSONArray()

data class Question(val title: String = "", val options: List<String> = emptyList()) {
    companion object {
        fun parseArray(arr: JSONArray?): List<Question> {
            if (arr == null) return emptyList()
            val out = ArrayList<Question>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val opts = ArrayList<String>()
                val optsArr = o.optJSONArray("options")
                if (optsArr != null) for (j in 0 until optsArr.length()) {
                    val v = optsArr.opt(j)
                    val s = when (v) {
                        is String -> v
                        is JSONObject -> v.optString("label", v.optString("title", v.optString("value", v.optString("text", ""))))
                        null -> ""
                        else -> v.toString()
                    }
                    if (s.isNotBlank()) opts.add(s)
                }
                out.add(Question(o.str("title"), opts))
            }
            return out
        }
    }
}

data class LastAction(val label: String = "", val detail: String = "")

data class SessionItem(
    val id: String,
    val title: String,
    val project: String,
    val state: String,
    val model: String?,
    val cwd: String?,
    val updatedAt: Long,
    val recencyAt: Long,
    val pinned: Boolean,
    val activityAgeSec: Long?,
    val question: String?,
    val questions: List<Question>,
    val lastAction: LastAction?,
)

data class Counts(val total: Int = 0, val running: Int = 0, val waiting: Int = 0)

data class StateData(
    val counts: Counts = Counts(),
    val sessions: List<SessionItem> = emptyList(),
    val generatedAt: Long = 0,
)

data class FileChange(val path: String = "", val kind: String = "", val added: Int = 0, val deleted: Int = 0, val diff: String = "")

data class Changes(val files: List<FileChange> = emptyList(), val added: Int = 0, val deleted: Int = 0)

data class WorkEntry(
    val role: String = "",
    val label: String = "",
    val text: String = "",
    val count: Int = 1,
    val at: Double = 0.0,
    val changes: Changes? = null,
    val output: String = "",
    val status: String = "",
    val exitCode: Int? = null,
    val durationMs: Long? = null,
)

data class TranscriptEntry(
    val role: String,
    val at: Double = 0.0,
    val label: String = "",
    val text: String = "",
    val final: Boolean = false,
    val id: String? = null,
    val questions: List<Question> = emptyList(),
    val images: List<String> = emptyList(),
    val files: List<String> = emptyList(),
    val durationMs: Long? = null,
    val count: Int = 0,
    val entries: List<WorkEntry> = emptyList(),
    val changes: Changes? = null,
)

data class TurnInfo(val status: String = "", val startedAt: Long? = null, val durationMs: Long? = null)

data class Stats(
    val tokensUsed: Long = 0,
    val turns: Int = 0,
    val steps: Int = 0,
    val contextPercent: Double? = null,
    val cacheHitPercent: Double? = null,
)

data class StatusData(
    val id: String = "",
    val title: String = "",
    val project: String = "",
    val state: String = "",
    val model: String? = null,
    val reasoningEffort: String? = null,
    val cwd: String? = null,
    val questions: List<Question> = emptyList(),
    val transcript: List<TranscriptEntry> = emptyList(),
    val transcriptHasMore: Boolean = false,
    val transcriptBefore: String? = null,
    val dispatch: String = "direct",
    val locked: Boolean = false,
    val turn: TurnInfo? = null,
    val turnId: String? = null,
    val stats: Stats? = null,
)

data class MoreData(
    val entries: List<TranscriptEntry> = emptyList(),
    val hasMore: Boolean = false,
    val before: String? = null,
)

data class ModelInfo(
    val id: String,
    val name: String,
    val description: String = "",
    val default: Boolean = false,
    val defaultEffort: String? = null,
    val efforts: List<String> = emptyList(),
    val images: Boolean = false,
)

data class ModelCatalog(val models: List<ModelInfo> = emptyList(), val default: String? = null)

/* ---------- JSON → 模型 ---------- */

private fun parseChanges(o: JSONObject?): Changes? {
    if (o == null) return null
    val files = ArrayList<FileChange>()
    val arr = o.arr("files")
    for (i in 0 until arr.length()) {
        val f = arr.optJSONObject(i) ?: continue
        files.add(FileChange(f.str("path"), f.str("kind"), f.long("added").toInt(), f.long("deleted").toInt()))
    }
    if (files.isEmpty()) return null
    return Changes(files, o.long("added").toInt(), o.long("deleted").toInt())
}

fun parseWorkEntries(arr: JSONArray?): List<WorkEntry> {
    if (arr == null) return emptyList()
    val out = ArrayList<WorkEntry>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(
            WorkEntry(
                role = o.str("role"),
                label = o.str("label"),
                text = o.str("text"),
                count = o.long("count", 1).toInt(),
                at = o.dbl("at"),
                changes = parseChanges(o.objOrNull("changes")),
            )
        )
    }
    return out
}

fun parseTranscriptEntry(o: JSONObject): TranscriptEntry {
    val images = ArrayList<String>()
    val imgArr = o.arr("images")
    for (i in 0 until imgArr.length()) {
        val s = imgArr.optString(i, "")
        if (s.isNotEmpty()) images.add(s)
    }
    return TranscriptEntry(
        role = o.str("role"),
        at = o.dbl("at"),
        label = o.str("label"),
        text = o.str("text"),
        final = o.optBoolean("final", false),
        id = o.strOrNull("id"),
        questions = Question.parseArray(o.optJSONArray("questions")),
        images = images,
        durationMs = o.longOrNull("durationMs"),
        count = o.long("count").toInt(),
        entries = parseWorkEntries(o.optJSONArray("entries")),
        changes = parseChanges(o.objOrNull("changes")),
    )
}

fun parseTranscript(arr: JSONArray?): List<TranscriptEntry> {
    if (arr == null) return emptyList()
    val out = ArrayList<TranscriptEntry>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(parseTranscriptEntry(o))
    }
    return out
}

fun parseState(o: JSONObject): StateData {
    val counts = o.objOrNull("counts") ?: JSONObject()
    val arr = o.arr("sessions")
    val sessions = ArrayList<SessionItem>()
    for (i in 0 until arr.length()) {
        val s = arr.optJSONObject(i) ?: continue
        val la = s.objOrNull("lastAction")
        sessions.add(
            SessionItem(
                id = s.str("id"),
                title = s.str("title").ifBlank { "(无标题)" },
                project = s.str("project"),
                state = s.str("state"),
                model = s.strOrNull("model"),
                cwd = s.strOrNull("cwd"),
                updatedAt = s.long("updatedAt"),
                recencyAt = s.long("recencyAt"),
                pinned = s.optBoolean("pinned", false),
                activityAgeSec = s.longOrNull("activityAgeSec"),
                question = s.strOrNull("question"),
                questions = Question.parseArray(s.optJSONArray("questions")),
                lastAction = la?.let { LastAction(it.str("label"), it.str("detail")) },
            )
        )
    }
    return StateData(
        counts = Counts(counts.long("total").toInt(), counts.long("running").toInt(), counts.long("waiting").toInt()),
        sessions = sessions,
        generatedAt = o.long("generatedAt"),
    )
}

fun parseStatus(o: JSONObject): StatusData {
    val turnO = o.objOrNull("turn")
    val statsO = o.objOrNull("stats")
    return StatusData(
        id = o.str("id"),
        title = o.str("title").ifBlank { "(无标题)" },
        project = o.str("project"),
        state = o.str("state"),
        model = o.strOrNull("model"),
        reasoningEffort = o.strOrNull("reasoningEffort"),
        cwd = o.strOrNull("cwd"),
        questions = Question.parseArray(o.optJSONArray("questions")),
        transcript = parseTranscript(o.optJSONArray("transcript")),
        transcriptHasMore = o.optBoolean("transcriptHasMore", false),
        transcriptBefore = o.strOrNull("transcriptBefore"),
        dispatch = o.str("dispatch").ifBlank { "direct" },
        locked = o.optBoolean("locked", false),
        turn = turnO?.let { TurnInfo(it.str("status"), it.longOrNull("startedAt"), it.longOrNull("durationMs")) },
        stats = statsO?.let {
            Stats(
                tokensUsed = it.long("tokensUsed"),
                turns = it.long("turns").toInt(),
                steps = it.long("steps").toInt(),
                contextPercent = if (it.isNull("contextPercent")) null else it.optDouble("contextPercent"),
                cacheHitPercent = if (it.isNull("cacheHitPercent")) null else it.optDouble("cacheHitPercent"),
            )
        },
    )
}

fun parseMore(o: JSONObject): MoreData = MoreData(
    entries = parseTranscript(o.optJSONArray("entries")),
    hasMore = o.optBoolean("hasMore", false),
    before = o.strOrNull("before"),
)

fun parseModels(o: JSONObject): ModelCatalog {
    val arr = o.arr("models")
    val list = ArrayList<ModelInfo>()
    for (i in 0 until arr.length()) {
        val m = arr.optJSONObject(i) ?: continue
        val efforts = ArrayList<String>()
        val ea = m.arr("efforts")
        for (j in 0 until ea.length()) efforts.add(ea.optString(j, ""))
        list.add(
            ModelInfo(
                id = m.str("id"),
                name = m.str("name").ifBlank { m.str("id") },
                description = m.str("description"),
                default = m.optBoolean("default", false),
                defaultEffort = m.strOrNull("defaultEffort"),
                efforts = efforts,
                images = m.optBoolean("images", false),
            )
        )
    }
    return ModelCatalog(list, o.strOrNull("default"))
}

/* ---------- 状态 / 时间的中文标签 ---------- */

fun stateLabel(state: String): String = when (state) {
    "running" -> "正在跑"
    "waiting" -> "等你回答"
    "done" -> "已完成"
    "failed" -> "失败"
    "stopped" -> "已停下"
    "idle" -> "空闲"
    else -> state
}

fun effortLabel(e: String): String = when (e) {
    "none" -> "无"
    "minimal" -> "最低"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "很高"
    "max" -> "最大"
    "ultra" -> "最大"
    else -> e
}

fun formatAge(sec: Long?): String {
    if (sec == null || sec < 0) return ""
    return when {
        sec < 60 -> "刚刚"
        sec < 3600 -> "${sec / 60} 分钟前"
        sec < 86400 -> "${sec / 3600} 小时前"
        sec < 86400 * 30 -> "${sec / 86400} 天前"
        else -> "${sec / (86400 * 30)} 个月前"
    }
}

fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return ""
    val s = ms / 1000.0
    return if (s < 60) "${s.toInt()} 秒" else "${(s / 60).toInt()} 分 ${(s % 60).toInt()} 秒"
}

fun formatTokens(n: Long): String = when {
    n >= 1_000_000_000 -> String.format("%.1fB", n / 1_000_000_000.0)
    n >= 1_000_000 -> String.format("%.0fM", n / 1_000_000.0)
    n >= 1000 -> String.format("%.0fK", n / 1000.0)
    else -> n.toString()
}

fun epochToTime(sec: Double): String {
    if (sec <= 0) return ""
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = (sec * 1000).toLong()
    val now = java.util.Calendar.getInstance()
    val sameDay = cal.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) &&
        cal.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)
    return if (sameDay) String.format("%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    else String.format("%d月%d日 %02d:%02d", cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH),
        cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
}
