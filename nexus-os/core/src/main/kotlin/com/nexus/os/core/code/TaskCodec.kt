package com.nexus.os.core.code

import kotlinx.serialization.json.*

/** Guarda una tarea como texto. Un campo que falte toma su valor inicial, así que una versión nueva lee lo que escribió la anterior. */
object TaskCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(s: TaskState): String = buildJsonObject {
        put("goal", s.goal); put("mode", s.mode.name); put("status", s.status.name); strings("selected", s.selected); strings("plan", s.plan); strings("changed", s.changed); strings("pending", s.pending); strings("models", s.models)
        putJsonArray("steps") { s.steps.forEach { x -> addJsonObject { put("at", x.at); put("a", x.action); put("ok", x.ok); put("e", x.evidence) } } }
        putJsonArray("talk") { s.talk.forEach { x -> addJsonObject { put("r", x.role); put("t", x.text); put("s", x.short) } } }
        putJsonObject("seen") { s.seen.forEach { (k, v) -> put(k, v) } }; putJsonObject("retries") { s.retries.forEach { (k, v) -> put(k, v) } }
        put("calls", s.calls); put("in", s.tokensIn); put("out", s.tokensOut); put("cost", s.costUsd); put("unpriced", s.unpriced); put("context", s.contextTokens); put("full", s.fullTokens); put("summary", s.summary); put("problem", s.problem); put("checkpoint", s.checkpoint); put("tainted", s.tainted); put("branch", s.branch); put("reviewed", s.reviewed); put("pack", s.packTokens); put("project", s.projectTokens)
    }.toString()

    fun decode(t: String): TaskState? = runCatching {
        val o = json.parseToJsonElement(t).jsonObject
        fun str(k: String, x: JsonObject = o) = (x[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun num(k: String, x: JsonObject = o) = str(k, x).toDoubleOrNull() ?: 0.0
        fun list(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        fun objs(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        TaskState(str("goal"), CodeMode.valueOf(str("mode")), list("selected"), TaskStatus.valueOf(str("status")), list("plan"), objs("steps").map { StepLog(num("at", it).toLong(), str("a", it), str("ok", it) == "true", str("e", it)) }, objs("talk").map { Say(str("r", it), str("t", it), str("s", it)) },
            (o["seen"] as? JsonObject).orEmpty().mapValues { it.value.jsonPrimitive.content }, list("changed").toSet(), (o["retries"] as? JsonObject).orEmpty().mapValues { it.value.jsonPrimitive.int }, num("calls").toInt(), num("in").toInt(), num("out").toInt(), num("cost"), str("unpriced") == "true", num("context").toLong(), num("full").toLong(), num("pack").toInt(), num("project").toLong(),
            str("summary"), list("pending"), str("problem"), num("checkpoint").toLong(), str("tainted") == "true", str("branch"), list("models").toSet(), str("reviewed") == "true")
    }.getOrNull()

    private fun JsonObjectBuilder.strings(k: String, v: Collection<String>) = putJsonArray(k) { v.forEach { add(it) } }
}
