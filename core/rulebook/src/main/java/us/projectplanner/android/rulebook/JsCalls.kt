package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Builds the JavaScript the engine evaluates, and reads its answer back. Plain Kotlin, so it is tested on the JVM.
 *
 * Each call is built like iOS `CanonicalBusinessEngine.callJSON`:
 * `ProjectPlannerCanonical[name].apply(null, args)`, then `JSON.stringify(result === undefined ? null : result)`.
 * Many calls go into one evaluation, so a screen crosses to the engine process once (about 0.2 ms a call instead of
 * about 1.2 ms, measured in the Phase 2 spike).
 */
internal object JsCalls {
    private const val MISSING = "missing"
    private const val THREW = "threw"

    /** One expression that evaluates to a JSON array with one element per call. */
    fun batch(calls: List<RuleCall>): String = calls.joinToString(",", "JSON.stringify([", "])") { one(it) }

    private fun one(call: RuleCall): String {
        val name = JsonPrimitive(call.function).toString()
        if (call.constant) {
            // An exported value, not a function: a function under that name is not a constant.
            return "(function(){try{if(!Object.prototype.hasOwnProperty.call(ProjectPlannerCanonical,$name))" +
                "return {$MISSING:true};var v=ProjectPlannerCanonical[$name];" +
                "if(typeof v==='function'||v===undefined)return {$MISSING:true};" +
                "return JSON.stringify(v);}catch(e){return {$THREW:String(e&&e.message||e)}}})()"
        }
        val args = call.args.toString()
        // Own exports only: "toString" or "constructor" must not count as rulebook functions.
        val head = "(function(){try{if(!Object.prototype.hasOwnProperty.call(ProjectPlannerCanonical,$name))" +
            "return {$MISSING:true};var f=ProjectPlannerCanonical[$name];" +
            "if(typeof f!=='function')return {$MISSING:true};"
        val tail = "return JSON.stringify(r===undefined?null:r);}catch(e){return {$THREW:String(e&&e.message||e)}}})()"
        if (call.sortWith) {
            // [RuleCall.sortWith]: a copy of the list sorted with the exported comparator, as iOS's `.sort(ProjectPlannerCanonical.<name>)`.
            return head + "var a=$args;if(!Array.isArray(a[0]))return {$THREW:'not a list'};var r=a[0].slice().sort(f);" + tail
        }
        if (call.dateArgs.isNotEmpty()) {
            // [RuleCall.dateArgs]: each named argument, an ISO-8601 instant, becomes `new Date(value)`, as iOS writes
            // `new Date(<iso>)` in its script. Not a string or not a valid instant: no answer (iOS returns nil).
            val idx = JsonArray(call.dateArgs.map { JsonPrimitive(it) }).toString()
            return head + "var a=$args;var d=$idx;for(var n=0;n<d.length;n++){var s=a[d[n]];" +
                "if(typeof s!=='string')return {$THREW:'not an instant'};var t=new Date(s);" +
                "if(isNaN(t.getTime()))return {$THREW:'not an instant'};a[d[n]]=t;}" +
                "var r=f.apply(null,a);" + tail
        }
        if (call.mapKeys.isEmpty()) return head + "var r=f.apply(null,$args);" + tail
        // iOS `CanonicalBusinessEngine.callJSON(_:input:mapKeys:)`: each named key of the input object whose value is a
        // plain object becomes `new Map(Object.entries(value))`; nothing else changes.
        val keys = JsonArray(call.mapKeys.map { JsonPrimitive(it) }).toString()
        return head + "var a=$args;var i=a[0];var k=$keys;" +
            "if(i&&typeof i==='object'&&!Array.isArray(i)){for(var n=0;n<k.length;n++){var v=i[k[n]];" +
            "if(v&&typeof v==='object'&&!Array.isArray(v))i[k[n]]=new Map(Object.entries(v));}}" +
            "var r=f.apply(null,a);" + tail
    }

    /**
     * Reads the evaluation's text. Each element is either the call's own JSON text (a string) or an object saying the
     * function was missing or threw; both of those become [RuleAnswer.NoAnswer].
     */
    fun parseBatch(text: String, calls: List<RuleCall>): List<RuleAnswer> {
        val items = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull()
        if (items == null || items.size != calls.size) {
            return calls.map { RuleAnswer.NoAnswer("engine returned an unreadable answer") }
        }
        return items.mapIndexed { i, item ->
            when (item) {
                is JsonPrimitive if item.isString -> runCatching { RuleAnswer.Value(Json.parseToJsonElement(item.content)) }
                    .getOrElse { RuleAnswer.NoAnswer("${calls[i].function} returned unreadable JSON") }
                is JsonObject if item.containsKey(MISSING) ->
                    RuleAnswer.NoAnswer("${calls[i].function} is not in the packed rulebook")
                is JsonObject if item.containsKey(THREW) ->
                    RuleAnswer.NoAnswer("${calls[i].function} threw: ${item[THREW]?.jsonPrimitive?.content}", threw = true)
                else -> RuleAnswer.NoAnswer("${calls[i].function} returned an unreadable answer")
            }
        }
    }

    /** The expression that loads the packed script and proves it defined the global. */
    fun load(source: String): String = "$source\n;typeof ProjectPlannerCanonical"

    fun memoKey(function: String, args: JsonArray): String = function + "\u0000" + args.toString()
}

/**
 * A least-recently-used cache for pure answers: at most [capacity] of them, whose questions and answers together are at most
 * [maxChars] characters of JSON, so many small answers stay and a few large ones cannot fill the memory. The newest is always
 * kept. Thread-safe.
 */
internal class AnswerMemo(private val capacity: Int, private val maxChars: Int = Int.MAX_VALUE) {
    private class Kept(val answer: RuleAnswer.Value, val chars: Int)

    private val map = LinkedHashMap<String, Kept>(16, 0.75f, true)
    private var chars = 0L

    @Synchronized fun get(key: String): RuleAnswer.Value? = map[key]?.answer

    fun put(key: String, value: RuleAnswer.Value) {
        val kept = Kept(value, key.length + value.json.toString().length)
        synchronized(this) {
            map.put(key, kept)?.let { chars -= it.chars }
            chars += kept.chars
            val oldestFirst = map.values.iterator()
            while ((map.size > capacity || chars > maxChars) && map.size > 1) {
                chars -= oldestFirst.next().chars
                oldestFirst.remove()
            }
        }
    }

    @Synchronized fun size(): Int = map.size
}
