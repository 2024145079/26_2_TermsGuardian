package com.termsguardian.data

/** 저장된 약관 원문에서 키워드를 찾는다 (오프라인, 대소문자 무시). */
object TextSearch {
    data class Hit(val start: Int, val end: Int, val before: String, val match: String, val after: String)

    fun search(text: String, query: String, context: Int = 40, limit: Int = 200): List<Hit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        var from = 0
        while (hits.size < limit) {
            val i = text.indexOf(q, from, ignoreCase = true)
            if (i < 0) break
            val e = i + q.length
            hits += Hit(
                i, e,
                text.substring(maxOf(0, i - context), i).replace('\n', ' '),
                text.substring(i, e),
                text.substring(e, minOf(text.length, e + context)).replace('\n', ' '),
            )
            from = e
        }
        return hits
    }

    /** 원문을 줄(문단) 단위로 나누고 각 줄의 시작 offset 을 함께 돌려준다. */
    fun paragraphs(text: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var pos = 0
        for (line in text.split('\n')) {
            out += pos to line
            pos += line.length + 1
        }
        return out
    }

    private val URL = Regex("""https?://[^\s<>"']+""")

    /** 공유된 텍스트에서 URL 을 찾는다. 텍스트가 사실상 URL 하나뿐이면 url 만, 아니면 둘 다. */
    fun splitShared(shared: String): Pair<String?, String?> {
        val url = URL.find(shared)?.value?.trimEnd('.', ',', ')')
        val rest = if (url != null) shared.replace(url, "").trim() else shared.trim()
        return url to rest.takeIf { it.length >= 200 }
    }
}
