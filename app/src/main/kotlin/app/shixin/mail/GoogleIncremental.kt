package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject

/** Version of the incremental DOM edit payload accepted by the injected helper script. */
internal const val GOOGLE_INCREMENTAL_VERSION = 1

/** One replacement on a source TextNode; offsets are UTF-16 indices, end exclusive. */
internal data class GoogleNodeEdit(
    val node: Int,
    val start: Int,
    val end: Int,
    val replacement: String,
    val expect: String
)

internal data class GoogleIncrementalEdits(
    val nodeCount: Int,
    val edits: List<GoogleNodeEdit>
)

/**
 * Turns completed Google chunks into TextNode edits for the rendered mail DOM.
 *
 * Returns null when the plan has no writable HTML structure (plain bodies or malformed slices)
 * so the reader falls back to the existing full-page replacement. An empty edit list means
 * "show the original" (no completed chunks yet or a result that belongs to another plan).
 * Untranslated/failed pieces and literals never produce edits; cross-inline pieces write the
 * translation into their first slice and clear the remaining slices, matching [googleTranslatedHtml].
 */
internal fun googleIncrementalEdits(plan: GooglePlan?, result: GoogleResult?): GoogleIncrementalEdits? {
    if (plan == null || plan.nodeCount == null) return null
    val nodeCount = plan.nodeCount
    if (nodeCount < 0) return null
    for (piece in plan.body) if (!googlePieceSlicesValid(piece, nodeCount)) return null
    if (result == null || result.signature != googlePlanSignature(plan)) {
        return GoogleIncrementalEdits(nodeCount, emptyList())
    }
    val chunks = result.chunks
    var chunkIndex = plan.subject.count { it.translate }
    val edits = mutableListOf<GoogleNodeEdit>()
    for (piece in plan.body) {
        if (!piece.translate) continue
        val translation = chunks[chunkIndex++]
        if (translation.isNullOrBlank()) continue
        var offset = 0
        piece.slices.forEachIndexed { sliceIndex, slice ->
            val length = slice.end - slice.start
            edits += GoogleNodeEdit(
                node = slice.node,
                start = slice.start,
                end = slice.end,
                replacement = if (sliceIndex == 0) translation else "",
                expect = piece.text.substring(offset, offset + length)
            )
            offset += length
        }
    }
    val perNode = HashMap<Int, MutableList<GoogleNodeEdit>>()
    for (edit in edits) {
        val list = perNode[edit.node]
        if (list == null) perNode[edit.node] = mutableListOf(edit) else list += edit
    }
    for (list in perNode.values) {
        val ordered = list.sortedWith(compareBy<GoogleNodeEdit> { it.start }.thenBy { it.end })
        var limit = 0
        for (edit in ordered) {
            if (edit.start < limit) return null
            limit = edit.end
        }
    }
    return GoogleIncrementalEdits(nodeCount, edits)
}

private fun googlePieceSlicesValid(piece: GooglePiece, nodeCount: Int): Boolean {
    if (piece.slices.isEmpty()) return !piece.translate
    var total = 0
    var lastNode = -1
    var lastEnd = -1
    for (slice in piece.slices) {
        if (slice.node !in 0 until nodeCount) return false
        if (slice.node < lastNode) return false
        if (slice.node == lastNode && slice.start < lastEnd) return false
        if (slice.start < 0 || slice.end <= slice.start) return false
        total += slice.end - slice.start
        lastNode = slice.node
        lastEnd = slice.end
    }
    return total == piece.text.length
}

/**
 * JSON payload for the helper script. All strings go through JSONObject escaping and markup
 * characters are additionally unicode-escaped so the payload is safe to embed in JS/HTML logs.
 */
internal fun googleIncrementalPayload(edits: GoogleIncrementalEdits, revision: Int): String {
    val array = JSONArray()
    for (edit in edits.edits) {
        array.put(
            JSONObject()
                .put("n", edit.node)
                .put("s", edit.start)
                .put("e", edit.end)
                .put("r", edit.replacement)
                .put("x", edit.expect)
        )
    }
    val raw = JSONObject()
        .put("v", GOOGLE_INCREMENTAL_VERSION)
        .put("rev", revision)
        .put("nodes", edits.nodeCount)
        .put("edits", array)
        .toString()
    return escapeGoogleJson(raw)
}

private fun escapeGoogleJson(raw: String): String = buildString(raw.length + 16) {
    for (ch in raw) {
        when (ch) {
            '<' -> append("\\u003c")
            '>' -> append("\\u003e")
            '&' -> append("\\u0026")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> append(ch)
        }
    }
}

/**
 * Pure Kotlin mirror of the helper script's validation/application, used by checks and tests.
 * Returns null when the edits do not match the original text nodes (node count, range,
 * expected source slice, or overlapping ranges), which is the failure marker for fallback.
 */
internal fun googleApplyEdits(original: List<String>, edits: GoogleIncrementalEdits): List<String>? {
    if (edits.nodeCount != original.size) return null
    val perNode = arrayOfNulls<MutableList<GoogleNodeEdit>>(original.size)
    for (edit in edits.edits) {
        if (edit.node !in original.indices) return null
        val text = original[edit.node]
        if (edit.start < 0 || edit.end < edit.start || edit.end > text.length) return null
        if (text.substring(edit.start, edit.end) != edit.expect) return null
        var list = perNode[edit.node]
        if (list == null) {
            list = mutableListOf()
            perNode[edit.node] = list
        }
        list += edit
    }
    val out = original.toMutableList()
    for (index in original.indices) {
        val list = perNode[index] ?: continue
        val ordered = list.sortedWith(
            compareByDescending<GoogleNodeEdit> { it.start }.thenByDescending { it.end }
        )
        var text = original[index]
        var limit = text.length
        for (edit in ordered) {
            if (edit.end > limit) return null
            text = text.substring(0, edit.start) + edit.replacement + text.substring(edit.end)
            limit = edit.start
        }
        out[index] = text
    }
    return out
}

/** Per-page random nonce for the helper script; mail markup itself never receives it. */
internal fun googleIncrementalNonce(): String =
    java.util.UUID.randomUUID().toString().replace("-", "")

internal fun googleIncrementalCsp(nonce: String): String =
    "default-src 'none';img-src data:;style-src 'unsafe-inline';script-src 'nonce-$nonce';base-uri 'none';form-action 'none'"

internal fun googleIncrementalHelperTag(nonce: String): String =
    "<script nonce=\"$nonce\">$GOOGLE_INCREMENTAL_HELPER_SCRIPT</script>"

internal fun googleIncrementalApplyScript(payload: String): String =
    "(function(){try{if(!window.__sxMail)return 'wait';return window.__sxMail.apply($payload);}catch(e){return 'fail';}})()"

internal fun googleIncrementalResetScript(revision: Int): String =
    "(function(){try{if(!window.__sxMail)return 'wait';return window.__sxMail.reset($revision);}catch(e){return 'fail';}})()"

/**
 * Fixed helper script injected with the page nonce. It only reads/writes TextNode.nodeValue;
 * translations are passed as JSON strings and never parsed as HTML.
 */
internal val GOOGLE_INCREMENTAL_HELPER_SCRIPT: String = """
(function(){
  if (window.__sxMail) return;
  var state = { nodes: null, orig: null, rev: -1 };
  function collect() {
    if (!document.body) return false;
    var out = [];
    function walk(node) {
      var kids = node.childNodes;
      for (var i = 0; i < kids.length; i++) {
        var child = kids[i];
        if (child.nodeType === 3) {
          out.push(child);
        } else if (child.nodeType === 1) {
          var tag = child.tagName ? String(child.tagName).toUpperCase() : "";
          if (tag === "STYLE" || tag === "SCRIPT" || tag === "NOSCRIPT" || tag === "TEMPLATE") continue;
          walk(child);
        }
      }
    }
    walk(document.body);
    state.nodes = out;
    state.orig = [];
    for (var i = 0; i < out.length; i++) state.orig.push(out[i].nodeValue);
    return true;
  }
  function apply(p) {
    try {
      if (!p || typeof p !== "object") return "fail";
      if (p.v !== 1) return "fail";
      if (typeof p.rev !== "number" || typeof p.nodes !== "number") return "fail";
      if (!state.nodes) {
        if (!document.body || document.readyState === "loading") return "wait";
        if (!collect()) return "wait";
      }
      if (p.nodes !== state.nodes.length) return "fail";
      if (p.rev < state.rev) return "stale";
      if (!Array.isArray(p.edits)) return "fail";
      var n = state.nodes.length;
      var byNode = new Array(n);
      for (var i = 0; i < p.edits.length; i++) {
        var e = p.edits[i];
        if (!e || typeof e !== "object") return "fail";
        if (typeof e.n !== "number" || typeof e.s !== "number" || typeof e.e !== "number") return "fail";
        if (typeof e.r !== "string" || typeof e.x !== "string") return "fail";
        if (e.n < 0 || e.n >= n || (e.n | 0) !== e.n) return "fail";
        var orig = state.orig[e.n];
        if (typeof orig !== "string") return "fail";
        if (e.s < 0 || e.e < e.s || e.e > orig.length || (e.s | 0) !== e.s || (e.e | 0) !== e.e) return "fail";
        if (orig.slice(e.s, e.e) !== e.x) return "fail";
        if (!byNode[e.n]) byNode[e.n] = [];
        byNode[e.n].push(e);
      }
      for (var i = 0; i < n; i++) {
        var arr = byNode[i];
        if (!arr) continue;
        arr.sort(function(a, b) { return (b.s - a.s) || (b.e - a.e); });
        var limit = state.orig[i].length;
        for (var j = 0; j < arr.length; j++) {
          if (arr[j].e > limit) return "fail";
          limit = arr[j].s;
        }
      }
      for (var i = 0; i < n; i++) {
        var text = state.orig[i];
        var arr = byNode[i];
        if (arr) {
          for (var j = 0; j < arr.length; j++) {
            var e = arr[j];
            text = text.slice(0, e.s) + e.r + text.slice(e.e);
          }
        }
        if (state.nodes[i].nodeValue !== text) state.nodes[i].nodeValue = text;
      }
      state.rev = p.rev;
      if (document.body) document.body.offsetHeight;
      return "ok";
    } catch (err) {
      return "fail";
    }
  }
  function reset(rev) {
    try {
      if (typeof rev !== "number") return "fail";
      if (rev < state.rev) return "stale";
      if (!state.nodes) { state.rev = rev; return "ok"; }
      for (var i = 0; i < state.nodes.length; i++) {
        if (state.nodes[i].nodeValue !== state.orig[i]) state.nodes[i].nodeValue = state.orig[i];
      }
      state.rev = rev;
      if (document.body) document.body.offsetHeight;
      return "ok";
    } catch (err) {
      return "fail";
    }
  }
  window.__sxMail = { version: 1, apply: apply, reset: reset };
})();
""".trimIndent()
